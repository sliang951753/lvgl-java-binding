# lvgl-java-binding — Architecture Design (v0.1 draft)

## 1. Goals / Non-goals

**Goals**
- Java application code expresses *what* the UI is (state), never *how* LVGL renders it.
- One declarative contract between Java and C; LVGL is an implementation detail of the native renderer.
- Platform support (display, input, tick, threading, windowing) is added purely in C.
- LVGL-derived Java types (enums, flags, constants, style property descriptors) are generated from LVGL public headers, so upgrading LVGL is a re-generation + re-render task, not a hand-porting task.

**Non-goals**
- 1:1 wrapper of `lv_obj_*` / `lv_label_*` etc. (explicitly rejected).
- Exposing LVGL pointers, `lv_obj_t`, or LVGL event structs to Java.
- Supporting LVGL XML UI runtime (removed in LVGL 9.5; out of scope).

## 2. Layering

```
+----------------------------------------------------------+
| Java application                                         |
|   Widget tree (state)  ·  properties  ·  event listeners |
+----------------------------------------------------------+
| Java binding runtime                                     |
|   StateStore · diff/snapshot serializer · command queue  |
|   Generated types (enums/constants from LVGL headers)    |
+--------------------------- JNI --------------------------+
| C bridge (thin)                                          |
|   decode snapshot/diff · dispatch to applier             |
+----------------------------------------------------------+
| C renderer core (native/src/core)                        |
|   object registry (javaId -> lv_obj_t*)                  |
|   state applier: declarative props -> lv_* calls         |
|   event pump: lv events -> compact Java callbacks        |
+----------------------------------------------------------+
| C port layer (native/src/port, lvjb_port_* interface)    |
|   display flush · input read · tick · loop/thread model  |
|   backends: SDL (first), EGL/DRM, framebuffer            |
+----------------------------------------------------------+
| LVGL (vendored via CMake FetchContent)                   |
+----------------------------------------------------------+
```

## 3. State model (Java side)

- Every widget = a Java node with: stable `int id`, `type`, parent/children,
  property bag (typed key→value), style list, event subscriptions.
- Mutating a node marks it dirty. A frame tick collects dirty nodes into a
  **diff batch**: `CREATE / UPDATE(props) / DELETE / REPARENT / REORDER`.
- Batches are serialized into a compact binary buffer and handed to C in
  one JNI call: `NativeBridge.applyBatch(buffer, length)` (H1: explicit
  length read FROM the buffer's position; StateStore reuses one grow-only
  BatchWriter — steady-state frames are allocation-free AND copy-free.
  The returned buffer is valid only until the next `collectDiff()`).
- No per-property JNI calls in the hot path. JNI surface stays tiny and
  stable (target: < 10 native methods total).

### Threading rule
- Java UI/state thread is the only mutator of the tree.
- LVGL runs on the native render thread (port-owned). Batches are handed over
  via a mutex-protected bounded queue (H1: heap-owned slots, applied OUTSIDE
  the mutex; the mutex is intentional — slot lifetime stays trivial).
  LVGL API is only ever called from that thread.
- Events flow back as compact records `(nodeId, eventCode, payload)` POLLED
  by the state thread (zero C→Java upcalls); Java dispatches to listeners.

## 4. Renderer core (C side)

- **Registry:** `javaId -> lv_obj_t*` hash map; C owns object lifetime, Java
  DELETE removes the mapping and deletes the lv object.
- **Applier:** per widget-type vtable mapping declarative props to LVGL
  setters. Unknown props are logged, never crash.
- **Styles:** declarative style descriptors (selector + prop list) applied via
  `lv_obj_set_style_*`; generated property IDs keep Java/C in sync.
- **Reconciliation:** replay idempotence comes from the Java side: StateStore
  dedups equal values, and the single-producer FIFO queue guarantees order.
  The wire `seq` is diagnostic only — there is no per-node versioning and
  no stale-batch dropping in C (an earlier draft claimed otherwise).

## 5. Port layer (all platform code lives here)

`native/include/lvjb/lvjb_port.h` defines the port contract:

```c
typedef struct lvjb_port {
    int  (*init)(const lvjb_port_cfg *cfg);   /* display + input + tick */
    void (*run)(void);                        /* owns the loop/thread */
    void (*flush_ready)(void);                /* vsync/flush signalling */
    void (*deinit)(void);
} lvjb_port;
```

- Backend selection is C-side (`-DLVJB_PORT=sdl|egl|fb`), invisible to Java.
- SDL backend first for smoke tests (Termux:X11 = smoke only), real
  validation on aarch64 EGL/GLES.
- Tick: port provides `lv_tick_inc` source; Java never drives ticks.

## 6. Codegen (LVGL headers → Java)

Pipeline (`tools/codegen/`):
1. **Extract:** parse LVGL public headers for `enum`, `#define` constants
   (filtered allowlist: `LV_ALIGN_*`, `LV_DIR_*`, `LV_STATE_*`, `LV_PART_*`,
   `LV_EVENT_*`, style props, widget creation signatures).
2. **Model:** normalized JSON intermediate (`build/codegen/lvgl-api.json`)
   with LVGL version + header hashes for reproducibility.
3. **Emit:** Java sources into `java/.../generated/` — enums with native
   values, constant classes, property-descriptor tables shared with the C
   applier (single generated ID space).
4. **Verify:** CI regenerates and fails on drift; generated files are never
   hand-edited (and are git-ignored, rebuilt from the pinned LVGL version).

Parser strategy: lightweight C-header parser tuned for LVGL idioms (pycparser
with fake-libc includes as fallback); no full clang dependency required on
Termux.

## 7. Build

- CMake FetchContent pins LVGL **v9.6.1**; no apt/pkg libs.
- Targets: `lvjb_native` (shared lib incl. JNI), `lvjb_codegen`,
  `lvjb_java` (javac/jar), `lvjb_example_*`.
- JNI headers from local JDK; cross-build friendly for Timesys T507 aarch64.

### 7.1 Java platform constraints (HARD requirements)

- **Minimum JDK: 11.** All Java sources compile with `--release 11`.
- **Module dependency: `java.base` ONLY.** No `java.desktop` (AWT/Swing/
  BufferedImage), no `java.logging`, no third-party runtime deps.
  - Colors are plain packed-int ARGB (`io.lvjb.runtime.Color`), never
    `java.awt.Color`.
  - Logging via a tiny `java.base`-only facade, never `java.util.logging`.
  - Enforcement: CI/local check runs
    `jdeps --multi-release 11 -s <classes>` and fails if any dependency
    other than `java.base` appears (see `tools/check-base-only.sh`).
- Test-only deps (JUnit 5) live outside the shipped artifact and are
  excluded from the jdeps gate.

## 7.2 Batch wire format v1 (byte-level, little-endian)

Defined in `native/include/lvjb/lvjb_batch.h`; Java encoder
`io.lvjb.runtime.BatchWriter` must match byte-for-byte (unit-tested).

```
Header (16 B): magic 'LJB1' (u32 0x31424A4C) | version u16=1 | op_count u16
               | seq u32 | reserved u32=0
CREATE  (15 B): op u8=1 | id u32 | parent_id u32 | widget_type u16 | event_mask u32
UPDATE  (var) : op u8=2 | id u32 | prop_count u16
                then per prop: prop_id u16 | value_type u8 | value:
                  I32: i32   U32: u32   F32: f32(bits)
                  STR: len u16 + utf8 bytes
                  BLOB: len u32 + bytes
DELETE  (5 B) : op u8=3 | id u32
REPARENT(11 B): op u8=4 | id u32 | new_parent_id u32 | index u16
REORDER (7 B) : op u8=5 | id u32 | index u16
```

- `widget_type`: binding-level enum (`WidgetType`), NOT LVGL pointers.
- `prop_id`: binding-level property space (`PropId`); LVGL-derived constants
  (align/dir/state/part/event codes) come from codegen and are used as
  *values*, keeping the prop space stable across LVGL upgrades.
- `event_mask`: bit per subscribable event; bit index = generated
  `LvEvent` ordinal subset (codegen emits `mask()` helpers).

### 7.3 Font descriptors (M4d, wire v1 unchanged)

The font ENGINE is a platform decision (FreeType via LVGL's font manager
on this port). Java registers pure DATA — names, file paths, aliases,
ordered fallback chains — and never sees engine types.

- `FONT_SRC` (prop 32) / `FONT_ALIAS` (prop 33) ride in ordinary UPDATE
  ops on **pseudo node id 0** (no new opcode, no schema bump). One
  registration per UPDATE op; `FontRegistry.collectDiff()` orders
  removals → sources → aliases.
- `FONT` (prop 34) is a normal node prop: resolves the chain (aliases may
  be multi-hop), builds LVGL's comma family string, and asks
  `lv_font_manager_create_font` (reference-counted). LVGL appends
  `LV_FONT_DEFAULT` at the chain tail for symbol fallback.
- Blob formats (LE, u8 version=1 first): see `lvjb_fonts.h` /
  `FontRegistry.java` — mirrored byte-for-byte, unit-tested both sides.
- Lifecycle: one binding-held reference per node; released on FONT
  replace and on node delete (registry remove hook → `lvjb_fonts_forget`).
  `FONT_SRC` replace/unregister is refused by LVGL while any font still
  references the resource; delete/re-point users first.
- Names: 1..31 UTF-8 bytes, no ',' (LVGL family separator). Rejected
  registrations log and are skipped — they never kill the batch.

## 8. Milestones

- **M0 (done):** repo + skeleton + design doc.
- **M1 (done):** codegen extracts enums/constants from pinned LVGL v9.6.1 → generated Java compiles.
- **M2 (done):** C decoder + registry + applier + widget vtables render
  batches on a real headless LVGL display; CTest green on Termux aarch64.
- **M3 (done, headless track):** JNI bridge (4 methods then; 5 since getText — lesson 132) + render thread +
  SPSC event ring + batch queue; Java RuntimePump; cross-language wire test
  (Java-written batch applied by C, LVGL getters assert); HeadlessDemo
  end-to-end green on Termux aarch64.
- **M4 (done):** event trampolines (declarative masks, echo suppression,
  EVENT_MASK re-subscribe prop) + display-list compile/cache/ThorVG
  replay on DRAW_MAIN + matrix-only animation + style/layout descriptors
  (M4c: BG_GRAD/SHADOW/TEXT_STYLE/STYLE_EXT + flex/grid) + TTF fonts
  (M4d: FontRegistry names/aliases/fallback → LVGL font manager +
  FreeType, engine chosen by the platform).
- **SDL smoke (done):** real window port via LVGL's built-in SDL2 driver
  (`-DLVJB_PORT=sdl`, separate build tree `build/cm-sdl`). Two tracks in
  `tools/sdl-smoke.sh`: (1) SDL offscreen driver — no display server, CI
  friendly; (2) Xvfb + xdotool — REAL mouse clicks and knob drag arrive
  as CLICKED / VALUE_CHANGED records in Java listeners (verified:
  3 clicks, slider 20→75). Java code is byte-identical across ports.
- **M5:** aarch64 EGL port + real-device validation.

## 8.1 Extension design

Adding new widgets: see `docs/design-widget-extension.md` (3 tiers:
wrap existing LVGL widget / pure-Java composite / custom-drawn; append-only
wire IDs; per-type C vtable; facades stay state-only).

## 9. Known risks / open questions

- Binary batch schema versioning (Java/C skew) → embed schema version in batch header, hard-fail on mismatch.
- LVGL header parse coverage: style property enums are macro-generated in LVGL 9 → codegen may need a curated extraction list per LVGL minor version.
- Event upcall from render thread → must not call JNIEnv of another thread; use AttachCurrentThread once per render thread or a polled queue (prefer polled queue first).
- Text/fonts: font assets and glyph caching strategy deferred to M4 (avoid whole-label canvas fill; prefer LVGL label + cached fonts).

## 10. Implementation lessons (M2, verified on Termux aarch64)

1. **LVGL 9.6 config:** `LV_COLOR_DEPTH` is deprecated → use
   `LV_COLOR_FORMAT_DEFAULT`; `LV_USE_MATRIX` hard-requires `LV_USE_FLOAT 1`.
2. **Flush callback signature (9.6):**
   `void (lv_display_t*, const lv_area_t*, uint8_t*)` — older
   `(disp, px_map, px_size)` examples on the web are stale.
3. **Widget type identification must use EXACT class match**
   (`lv_obj_get_class(obj) == vt->class_p`), not `lv_obj_has_class`:
   slider extends bar, so base-class matching routes slider props to the
   bar vtable and silently drops them.
4. **Open-addressing registry deletion:** tombstone + cluster rehash can
   move entries to LOWER indices; any scan that deletes while iterating
   must rescan from the hole (classic backward-shift deletion trap).
5. **Subtree delete:** LVGL `lv_obj_delete` frees the whole subtree; the
   registry must drop ALL descendant mappings (walk parents), and must do
   so BEFORE the delete frees the objects.
6. **ASan is unusable on Termux** (crashes inside the Android linker);
   debug via staged printf probes or a real Linux host.
7. LVGL state toggling uses explicit `lv_obj_add_state/remove_state`
   (DEFAULT==0 trap), as already noted in the LVGL9 pitfalls.
8. **JNI direct buffers expose no position/limit** to native code — only
   base address + capacity. The Java pump must size-slice each batch into
   an exact-capacity direct buffer before `applyBatch` (RuntimePump.submit).
9. **CMake FindJNI fails on Termux/Android** (missing AWT NativeHelper);
   we only need headers: locate `jni.h` via JAVA_HOME/PREFIX include dirs.
10. **Static libs into a shared lib need `-fPIC`**
    (`CMAKE_POSITION_INDEPENDENT_CODE ON`) — aarch64 relocations against
    LVGL globals fail at link otherwise.
11. **SPSC overflow record ordering:** the consumer must NOT write into
    ring slots to prepend a synthetic OVERFLOW record (producer owns
    unwritten slots); emit it directly into the consumer's output buffer
    as a prefix instead.
12. **Vector replay hook:** `LV_EVENT_DRAW_MAIN` + `lv_event_get_layer`
    (the lv_chart pattern) is simpler and equally sanctioned vs
    DRAW_TASK_ADDED for whole-object custom drawing; no
    SEND_DRAW_TASK_EVENTS flag needed.
13. **Registry remove-callback re-entrancy:** the on-remove hook may call
    back into registry lookups; guard subtree-delete scans with an
    in-progress flag to avoid recursive deletion walks.
14. **SDL port (9.6): window ≠ input.** `lv_sdl_window_create` only makes
    the window; mouse/mousewheel/keyboard indevs must be created
    explicitly (`lv_sdl_mouse_create` etc.) and bound with
    `lv_indev_set_display`. Also set `LV_SDL_DIRECT_EXIT 0` so SDL's
    SDL_QUIT handler never calls exit() behind the binding's back.
15. **LVGL links SDL2 PRIVATE into its static lib** — the final shared
    link must carry SDL2 itself (`pkg_check_modules` + link on lvjb_port),
    otherwise undefined SDL_* symbols at .so link time.
16. **Synthetic slider drags must grab the knob**, not the track start:
    the default theme insets the track (padding + knob radius). Grab at
    the knob's rendered position and move in steps with delays so SDL
    delivers motion-while-pressed (xdotool one-shot warps miss it).
17. **LVGL cmake dependency gates are `CONFIG_LV_USE_*`**, derived from
    lv_conf.h only when `LV_BUILD_SET_CONFIG_OPTS` parses it. When
    enabling FreeType from the parent project, set
    `CONFIG_LV_USE_FREETYPE ON` explicitly or LVGL never adds the
    freetype include dirs (`ft2build.h not found`).
18. **freetype includes are PRIVATE to the lvgl target**, but
    `lvgl_examples`/`lvgl_demos` include `lv_freetype_private.h` without
    them → disable both (`CONFIG_LV_BUILD_EXAMPLES/DEMOS OFF`; note the
    gates are CONFIG_*, not LV_BUILD_*). Final binaries must link
    freetype themselves (same PRIVATE-static-lib rule as SDL2, lesson 15).
19. **Font manager name limit:** family chains are parsed into
    `char[LV_FONT_MANAGER_NAME_MAX_LEN]` per element — cap binding font
    names at 31 bytes and reject ',' on the Java side, or LVGL silently
    truncates the chain.
20. **Container-kind dispatch needs the recorded type:** TAB_PAGE/TILE
    materialize LVGL-internal objects whose class is plain `lv_obj_class`
    (tab pages) — exact-class vtable matching alone routes them to vt_obj
    and silently drops widget-specific props. The registry records the
    binding type at CREATE (`put_typed`); UPDATE dispatch prefers it.
21. **LVGL 9.6 deprecates lv_list/lv_menu/lv_win** ("build from flex
    column instead"). Expose them as T2 pure-Java composites, not T1
    wraps — no wire/C surface for deprecated machinery.
22. **Chart SERIES is a declarative full replace, not a stream:**
    `lv_chart_set_next_value` writes through a circular cursor
    (`start_point`) — feeding a full array through it rotates the data
    once the cursor wraps. Use `lv_chart_set_series_value_by_id`
    (index-addressed) and remove the previous series before re-adding.
23. **Cursor reads under clang 21 -O2 (Termux) miscompiled in one hot
    loop:** the same `d_u32(&c)` sequence that works everywhere else
    produced garbage values only inside the series decode loop
    (heap/stack/noinline/memcpy variants all failed; direct index math
    from the original blob pointer worked). Keep blob decoding as
    explicit `blob + offset` assembly when a length precheck already
    bounds every access — and always assert decoded VALUES in C tests,
    not just return codes.
24. **Wire blob headers must be byte-counted once, in one place:** the
    SERIES header was documented as "ver|axis|count|pad|argb" but first
    implemented as 12B (phantom extra u16) — Java allocated 24B for a
    22B payload and the C side read values 2 bytes off. The byte-level
    Java test caught the Java side; the C value assertions caught the
    C side. Header is 10B; both sides + tests now agree.
25. **Jar assets (W4 Plan A): bytes cross JNI once, as data.** Java reads
    its own classpath (`getResourceAsStream`) and registers name->bytes
    via ASSET_SRC on pseudo node 0; C serves them through a runtime-
    registered in-memory fs driver (`lv_fs_drv_register`, letter 'J').
    Zero upcalls. Buffers are refcounted: an open decoder cursor holds
    its own ref, so replace/unregister mid-decode is safe (old bytes die
    with the last cursor).
26. **lv_lottie_class is not declared in the 9.6.1 public header** (only
    defined in lv_lottie.c) — vtable users need an explicit extern.
27. **Non-tiled barcode needs a resolved object HEIGHT before update**:
    `barcode_fit` sizes the canvas buffer as bars_px x obj-height; with
    SIZE_CONTENT height 0 the render fails silently (draw buf stays
    NULL). Set HEIGHT explicitly (or use tiled mode) before BC_DATA.
28. **Test buffers must fit the biggest blob**: a 17KB gif asset in an
    8KB stack batch buffer smashed the stack (segfault far from the
    write, after the test "passed"). Use static/heap buffers sized to
    the fixture, and remember `blob_update`-style helpers may cap blob
    length at their internal tmp size.
29. **LVGL 9.6 vector API is two-phase: add_path only QUEUES** into
    `dsc->task_list`; `lv_draw_vector(dsc)` finalizes the draw task.
    M4b's replay called `dsc_delete` without `lv_draw_vector` — paths
    were silently dropped (the D1 draw-task-count assertion caught a
    bug that had been invisible since M4b: no test ever verified the
    vector task actually reached the renderer). Also: the Java builder
    emits close-then-fill/stroke, so FILL/STROKE must flush the still-
    open path pointer (CLOSE keeps it; add_path copies the path).
30. **DRAW_TASK_ADDED introspection needs three things**: `base.obj`
    set on EVERY dsc (including the vector dsc — its struct is private,
    include `draw/lv_draw_vector_private.h`), the obj opted in via
    `lv_obj_set_send_draw_task_events(obj, true)`, and the listener on
    DRAW_TASK_ADDED (not DRAW_MAIN — tasks added earlier in the same
    event may already be dispatched by the time DRAW_MAIN handlers
    run). Native-op dscs are stack locals; LVGL copies them into tasks.
31. **Two draw families, one display list (D1)**: vector ops 1–9 stay
    ThorVG paths; ops 16–20 (RECT/ARC/LINE/TEXT/IMAGE) dispatch to
    lv_draw_rect/arc/line/label/image — LVGL's widget-grade rasterizers
    (rounded rects, gradients, font chains, image decode). Op space is
    append-only with 10–15 reserved for future vector ops. Native ops
    are absolute object-local placement; the vector TRANSFORM does not
    apply to them. TEXT/IMAGE strings are heap-owned by the compiled
    list (text_local=0; the list outlives the draw tasks).
32. **Custom widgets are pure Java (CustomWidgetExample)**: recipe =
    VECTOR node + mixed display list + CLICKED listener that maps the
    event to new widget state and emits a new list. GaugeDial mixes
    native arcs with a vector needle/hub in ONE list; equal state =>
    Node.set no-op => zero diff (echo discipline holds for custom
    widgets too). Backdrop caveat: VECTOR strips all styles
    (`lv_obj_remove_style_all`), so a BG_COLOR-only backdrop must be
    an OBJ node, not VECTOR; on a dark screen prefer a full-size OBJ
    with just WIDTH/HEIGHT/BG_COLOR over restyling the screen.
33. **Clip control is node state, not draw-command state (D1b)**: LVGL
    clips EVERY draw task to `layer->_clip_area`, which `lv_obj_redraw`
    derives as (parent clip ∩ obj coords + ext_draw_size). The three
    Java knobs: EXT_DRAW_SIZE(115) widens the margin (glow / needle
    overshoot / stroke caps), OVERFLOW_VISIBLE(114) relaxes the CHILD
    clip to coords+ext, CLIP_CORNER(116) clips children to the rounded
    radius (needs RADIUS>0). The display list itself carries NO clip
    commands at the NODE level — the same oversized list re-clips
    instantly when a knob changes, because clipping happens at task
    dispatch, not compile. (D1d later added list-INTERNAL clip regions,
    ops 10–11, lesson 36 — a different mechanism for partial fills.)
    Caveats: ext growth is intersected with the parent clip (negative
    coords clamp at the screen edge); `lv_obj_get_ext_draw_size` lives
    in `core/lv_obj_draw_private.h` in 9.6.
34. **Partial redraw is invalidation, not replay scoping (D1c)**:
    INVALIDATE_AREA(117) = 16B object-local rect -> lv_obj_invalidate_area.
    LVGL still replays the FULL display list on refresh (DRAW_MAIN fires
    for any intersecting dirty area) but rasterizes only dirty pixels;
    flush areas stay inside the invalidated rect (headless flush-probe
    asserts this). DISPLAY_LIST changes self-invalidate the whole node —
    to keep redraws local, split hot geometry into a small VECTOR node.
    Clip/ext knobs do NOT self-invalidate: pair them with INVALIDATE_AREA.
    Node.set dedups blob content, so identical consecutive rects are
    no-ops (documented; vary the rect for pure re-invalidation).
35. **PUBLIC-API ONLY policy (user directive, upgrade safety)**: no
    *_private.h includes and no private struct fields anywhere — binding
    AND tests. Replacements found: (a) base.obj binding via public
    lv_obj_init_draw_*_dsc helpers (call first, then override every
    command-specified field incl. base.drop_shadow_opa=0); (b) vector dsc
    is opaque with NO public obj setter — accept that vector tasks emit
    no DRAW_TASK_ADDED, assert vector output via headless flush probe;
    (c) task introspection via lv_event_get_draw_task +
    lv_draw_task_get_type (public); (d) ext_draw_size asserted
    behaviorally (flush growth), not via private getter; (e) missing
    lv_lottie_class declaration solved by throwaway instance +
    lv_obj_get_class (lazy, no extern symbol). The headless port exposes
    a flush-area probe hook for pixel-level assertions.
36. **List-internal clips are layers, not scissors (D1d)**: CLIP_BEGIN/
    CLIP_END (ops 10–11) bracket a region applying to BOTH families.
    9.6 has NO public scissor setter on the (private) vector dsc, so the
    only public-API mechanism is lv_draw_layer_create (child layer whose
    buffer IS the clip rect) + lv_draw_mask_rect (rounded corners) +
    lv_draw_layer (blend back) — the same trick as LVGL's bar indicator.
    Replay is recursive replay_cmds(start,end,layer,ox,oy,depth); nesting
    ≤ 8; brackets validated at compile, malformed lists rejected with the
    old list retained. Cost is area-proportional (~+10µs @60×30, +100µs
    @190×90 vs ~56µs full-frame baseline) and only on redraw. Partial
    fills MUST clip, not draw a shorter rect: a gradient computed over
    the full 300px bar keeps its mapping when the window is 37% wide.
    On canvas (D2) lv_canvas_finish_layer explicitly dispatches
    descendant sub-layers, so clips work there too, one-shot.
37. **Draw-family completion quirks (D1e, ops 21–29)**: (a) TRIANGLE in
    the 9.6 SW renderer supports VER/HOR gradients ONLY — LINEAR/RADIAL
    silently degrade to solid, so dir>=3 is rejected in Java AND C;
    (b) LINE_EXT dash phase is ABSOLUTE screen x (x % (dash+gap) <
    dash_width), not relative to the line start; (c) MASK_RECT with
    keep_outside=0 clears to TRANSPARENT (buffer zeroed), not to the
    screen backdrop; (d) BLUR's downsample kernel bleeds a few px past
    the nominal rect — pixel assertions must stay ≥ radius inside;
    (e) ThorVG AA edges differ by 1 LSB — pixel assertions use per-
    channel tolerance ≤ 3; (f) BLOB length on the wire is u32, not u16.
38. **lv_draw_image coords are the UNSCALED source box**: the draw
    helper (lv_draw_image_normal_helper) applies scale/rotation around
    dsc->pivot ITSELF via the transformed-bbox computation. Passing a
    pre-scaled box double-scales the image (75% of 75%) and misplaces
    it — the DrawFamily logo truncation bug. Fix: pass the unscaled box
    offset by the transformed bbox so Java (x,y) = visible top-left.
    lv_image_buf_get_transformed_area is PRIVATE in 9.6; the bbox is
    recomputed with public lv_point_transform (declared in
    include/lvgl/core/lv_area.h — note 9.6 moved public declarations
    from src/misc/*.h to include/lvgl/**, grep both when hunting APIs).
39. **Canvas reuses the engine at origin (0,0) (D2)**: CANVAS(40) routes
    DISPLAY_LIST through its vtable to lv_canvas_init_layer ->
    lvjb_vector_draw_into(obj, layer, 0, 0) -> lv_canvas_finish_layer.
    The replay engine needed only an origin-parameterized entry point —
    clip sub-layers work because finish_layer dispatches descendants.
    CANVAS_BUFFER(118) must precede the list (rejected otherwise, batch
    survives — return true from set_prop to consume, false would fall
    through to the generic path and compile WITHOUT rendering).
    lv_canvas_set_draw_buf (heap lv_draw_buf_create) not set_buffer
    (static, alignment-sensitive). The canvas widget is an lv_image
    subclass: after rendering, screen refresh is a plain blit.
40. **Export lifetime: three ref kinds + snapshot semantics (D2)**:
    "C:name" exports copy header+data-ptr into a heap dsc; refs = table
    + open fs cursors + LIVE WIDGET SRCS (variable srcs bypass the fs
    driver entirely — an IMAGE holding the dsc never opens a cursor, so
    IMG_SRC must acquire an explicit widget ref, released on delete or
    src replacement; without it, canvas delete frees pixels under a
    live image). Export is a SNAPSHOT: re-render + re-export + re-set
    IMG_SRC to publish new pixels; old in-flight users keep old pixels
    (draw buf ownership transfers to the orphaned export entry).
41. **lv_image zoom anchors at the src CENTER**: visible top-left =
    obj_pos + (src_size - scaled_size)/2. To place a zoomed image's
    visible box at (X,Y): obj pos = (X,Y) + (scaled - src)/2. The
    CanvasExample 150% card overlapped its neighbor until this math was
    applied (120% = 307/256 of 140x90 -> 167x107, offset (-13,-8)).
42. **Vector paint flush order + per-add_path state snapshots (D3)**:
    FILL/STROKE/FILL_IMAGE/STROKE_GRAD flush the CURRENT path via
    add_path, which COPIES the path and SNAPSHOTS all dsc state. A
    FILL_TRANS set after the flush does not retro-apply; the binding
    tracks the pending matrix (have_fill_trans) and folds it into the
    FILL_IMAGE seed before flushing. CLOSE keeps the path pointer so
    close-then-fill re-adds with the new style (raw-stream compat).
43. **FILL_IMAGE bbox units: screen-space translate vs picture-space
    matrix (D3)**: SW's _set_paint_fill adds the path-bounds translate
    in SCREEN coordinates, then multiplies the user matrix which acts
    in PICTURE coordinates. With a scale s in the user matrix, the
    origin compensation must be -(ox/sx, oy/sy), not -(ox, oy) —
    otherwise the picture lands s-times too far from the path. Found
    via pixel-cluster analysis: colored blocks appeared at the wrong
    node's position until the pre-division was added.
44. **Stroke dash + stroke transform semantics (D3)**: even-count dash
    patterns ([10,10]) render SOLID in 9.6 SW/ThorVG (internal pattern
    duplication quirk); use odd counts ([10,6]) for visible dashes.
    STROKE_TRANS transforms the stroke PAINT (gradient ramp/pattern),
    NOT the path geometry — the stroke stays on the path and samples
    the shifted ramp; solid-color strokes are unaffected. Picture
    fills do NOT auto-fit: the source renders at 100% unless the paint
    matrix scales it, and dark logos need a light plate behind them.
45. **Zero-copy clip via _clip_area scoping (D4, user-approved exception)**:
    `lv_layer_t::_clip_area` is public-header declared and sanctioned for
    task-creation-time use ("set before new draw tasks are added"); LVGL
    itself scopes it in lv_obj_redraw. Tasks snapshot it at creation, so
    save→intersect→replay→restore is safe and gives square-corner clips
    (BOTH families, incl. vector paths) for ~0µs vs +4.5..12µs per
    offscreen layer. Trap: vector dsc snapshots scissor_area at CREATE —
    one dsc per clip segment is mandatory. Fast path blends ops against
    the parent individually vs the layer's composite-first: differs only
    for translucent overlapping ops in one region. Clearing MASK_RECT
    and BLUR must stay on the layer path (they mutate composited pixels
    and would hit content beneath the region). All access isolated in
    lvjb_clip.h with a 9.6-only #error guard.
46. **lv_area_intersect went private in 9.6**: the public lv_area.h keeps
    the type but the function moved to src/misc/lv_area_private.h. Inline
    the 4-line max/min intersection instead of including a private header.
47. **LAYER tasks don't emit DRAW_TASK_ADDED to the obj**: the blend-back
    image dsc has no base.obj (public-API policy), so slow-path presence
    can't be asserted via task counts — assert pixels instead. The fast
    path's ZERO layer-task count IS observable and meaningful.
48. **LVGL timeline pose clobber (A1')**: lv_anim_timeline_start
    early-applies the driver through anim_timeline_set_act_time BEFORE
    the driver registers as running, so entries posed while paused are
    overwritten by the driver's own start value. Keep entry
    early_apply=false, restore from-poses explicitly on STOPPED, and
    re-pose after start. Also: STOPPED when settled-at-end must be a
    no-op (end pose is valid state) or every replay snap-backs.
49. **Headless bridge had NO tick source**: the render loop called
    lv_timer_handler but nothing advanced lv_tick — SDL port installs
    SDL_GetTicks, headless installed nothing, so ALL timers/anims froze
    in headless JNI runs. Bridge now installs CLOCK_MONOTONIC when the
    port hasn't set a callback, and restores the previous callback on
    stop: C tests mix wall-clock bridge runs with manual lv_tick_inc
    pumps, and a leaked callback desyncs every later test.
50. **EventRecord.decode must not depend on buffer position**: relative
    getShort/getInt chains silently shift the record window when a
    caller has touched position (absolute get loops, flip). Decode now
    uses absolute offsets i*32. Fabricating multi-record buffers with
    relative puts needs position(i*32) per record: the wire record is
    32B (28B data + 4B pad) but the puts only advance 28B — a 4B drift
    per record that looks exactly like memory corruption.
51. **Ring pop clamp ordering**: clamp n to max BEFORE the overflow
    branch; the branch's take = n > max-1 ? max-1 : n must never see
    unclamped n. Regression: sticky OVERFLOW on an EMPTY ring with
    max=1 must return only the prefix and leave head==tail.
52. **Never key completion on a quantised progress equality (A1')**:
    the timeline poller required get_progress() == 0xFFFF to settle.
    get_progress is lv_map integer division, and anim_timer deletes the
    driver on the FIRST tick act_time overshoots playtime — under
    wall-clock scheduling the exact-end sample is routinely missed, so
    tracks with end_time == playtime never fired READY (live symptom:
    "x=1 y=0 tl=0"; deterministic 16ms anim_pump tests hid it because
    their step grid can land exactly on the boundary). Completion must
    key on lv_anim_get(tl, NULL) == NULL (driver gone; anim_timer has
    already clamped+exec'd the end pose) and settle ALL unfired tracks
    there. Mid-flight per-track READY from approximate progress is fine
    only for end_time < playtime. Regression test must run against the
    REAL bridge thread (wall clock), not anim_pump.
53. **SPSC means ONE writer per index (H1)**: the ring's coalescible
    overflow path had the producer advancing tail (drop-oldest) — a
    second writer on a consumer-owned field. Dormant while every emit
    passed coalescible=false; a data race the moment continuous events
    arrive. Full ring now drops the NEWEST record (producer-owned
    decision), and every cross-thread field (head/tail/seq/flags) is a
    real C11 _Atomic in the struct — casting atomic_uint* over a plain
    uint32_t is strict-aliasing UB even when it "works" on clang/aarch64.
54. **lv_obj_remove_event_cb_with_user_data removes ALL matches (H1)**:
    not the first. Per-code subscriptions sharing (trampoline, NULL)
    meant unsubscribing ONE bit tore down every event hook on the object
    while the mask still claimed the rest. Fix: ONE LV_EVENT_ALL hook
    per object, mask filtering inside the trampoline; unsubscribe is a
    pure mask write with zero LVGL event-list churn.
55. **Teardown must reuse the normal remove path (H1)**: registry
    deinit deleted objects in hash order — parent-first cascades the
    subtree and later slots lv_obj_delete dangling children (UAF), and
    skipping the remove callback leaks every side table across
    stop/start. lvjb_registry_remove(id, true) already handles
    descendants + callbacks + tombstones; deinit now loops it.
56. **volatile bool is not a threading primitive (H1)**: g_running/
    g_stop_req were volatile — no atomicity/ordering under C11 on
    aarch64. _Atomic bool. Also: a start() that returns before the
    render thread's port->init runs hides init failure from Java;
    a semaphore handshake makes start() return the real result.
57. **Encoder value types come from the VALUE, not a prop-id list
    (H1)**: BatchWriter distinguished U32 colors via 9 hardcoded
    PropIds — every new color prop was a silent I32 misencode waiting
    to happen. Color now stays a typed object in the props map and
    VT_U32 is derived from instanceof Color. Wire bytes unchanged.
58. **LVGL vector dsc ctx ownership: never flush+delete mid-replay
    (D0)**: `lv_draw_vector()` memcpy's the dsc INTO the task — but
    `ctx` is a POINTER, and `lv_draw_vector_dsc_delete()` frees it
    while task cleanup (`lv_draw_cleanup_task`) never does for VECTOR
    tasks. An early flush+delete therefore leaves the submitted task
    dereferencing freed ctx (UAF; symptoms: paths vanish or land at
    stale matrices). The correct pattern needs no mid-replay flush at
    all: `add_path` deep-copies fill/stroke/matrix per subtask
    (`_copy_draw_dsc`), so retargeting the live dsc between paths is
    safe — one dsc, one flush at segment end.
59. **Scope transforms must CONCAT; node truth is passed, never mirrored
    (D0)**: a SET-semantics op 9 inside SAVE/RESTORE erases the outer
    scope's matrix (nested translate lands at inner-only offsets).
    Concat (`lv_matrix_multiply`) matches Canvas.concat / Compose
    withTransform. The node-level PROP_TRANSFORM must NOT be copied
    into the compiled list: any mirror+flag scheme silently drops it
    for some set orders (DL-then-transform misses the flag; transform-
    then-DL-with-op-9 skips the seed). Pass `slot->has_node_transform`
    / `&slot->node_transform` straight into replay — order-independent
    by construction, and no double-apply is possible.
60. **Wire test op-counts are part of the test, not boilerplate (D0)**:
    every `dl_send(..., count)` literal must be recomputed when a
    helper's op shape changes (dl_vrect grew CLOSE: 3→4 ops). A stale
    count truncates the stream mid-op → compile rejects the blob →
    the PREVIOUS list keeps rendering, which reads exactly like a
    rendering bug ("rect disappeared"). When pixels vanish, check
    stderr for `bad display list` BEFORE touching the renderer.
61. **Detach queue spans INSIDE the lock (H1 review P0)**: advancing
    the consumer index under the mutex but reading the slots after
    unlock lets a wrap-around producer overwrite the in-flight slot
    (leak + double free) once CAP batches queue up. Copy (data,len)
    pairs to a stack-local array and clear the slots before unlocking;
    apply/free outside the lock on the local copies only.
62. **JNI has no GetDirectBufferPosition**: to honor a reused buffer's
    position, read the `java.nio.Buffer.position` field via
    GetFieldID("position","I") (java.base, stable). And a reused
    encoder buffer changes the ownership contract: callers must submit
    or snapshot before the next collectDiff() — tests/examples that
    hold two batches simultaneously must copy the first.
63. **Controlled inputs need sync-before-dispatch (U1a C1)**: native
    VALUE_CHANGED must be adopted into Node.props WITHOUT dirty marking
    BEFORE the user callback runs. Accept → equal diff → zero echo (no
    drag jitter); clamp → normal set() → correcting UPDATE. The seam is
    NodeSync (runtime package) → Node.syncFromNative, package-private;
    app code never calls it. Also: scope notification is deferred to the
    frame boundary while DERIVED dirt pushes synchronously — a plain
    cell's set() must invalidate derived dependents immediately (they
    re-pull lazily) but must not force a render when the value converges
    back to the synced truth.
64. **Java: a class cannot implement its own nested interface**
    (`class State implements State.Dependent` = cyclic inheritance).
    Extract the interface to a top-level package-private file.
65. **Keyed reorder indices need a pre-move snapshot (U1b)**: the
    runtime sibling list is edited in place by each Node.reorder, so
    comparing live indices against target positions skips nodes that
    shifted implicitly — [a,b,c]→[c,b,a] then emits only c→0 and leaves
    a/b swapped. Snapshot the sibling order BEFORE the move loop and
    compare against that. Verify by REPLAYING the emitted op sequence
    on a model list, not by eyeballing op counts.
66. **Vector paint flush order is brush-dependent (U1c)**: fillGrad
    (op 29) requires a CLOSED path, fillImage (op 35) requires an OPEN
    one; fill/stroke work either way (C keeps the path pointer across
    CLOSE). A generic shape helper must branch on the brush type, not
    pick one canonical order. Also: draw-phase State subscriptions need
    their own deferred-dirt flush at the frame boundary
    (State.flushPendingTo) — flushing only render subscriptions leaves
    canvases asleep when no render scope reads the cell.
67. **Open strokes must skip path-close at COMPILE time (op 44)**:
    ThorVG's solid-stroke pipeline joins the end caps of a subpath whose
    data contains a Close command — a "CLOSE then STROKE" wire order
    renders a chord across an open arc no matter what the replay does,
    because `lv_vector_path_close` is baked into the copied path data
    before the stroke flush. OP_STROKE_OPEN (44, payload identical to
    STROKE 8) sets a compile-time `path_open` flag; the matching CLOSE
    then skips `lv_vector_path_close`, keeping the exported outline
    open (end caps, no chord). DrawScope routes drawArc/drawLine and
    stroke-only drawPath through op 44; filled paths keep close-then-
    fill (lesson 66). Two adjacent LVGL 9.6.1 bugs found while chasing
    this (arc quadrant collapse at 90° multiples; set_stroke_dash
    silently failing on a zeroed dsc) are documented with workarounds
    in docs/lvgl-bugs.md. Also: default-theme scrollbars/borders leak
    into styled containers — Props 125 SCROLL_MODE / 126 SCROLLBAR_MODE
    (defaults 15/3 mirroring the theme) make them resettable (C2).
68. **Exit animations are deferred DELETEs, not delete hooks (U1d)**:
    the state-driven way to animate an element out is to keep the node
    alive after reconcile removes it, declare exit TARGETS as plain
    props (OPA=0, HEIGHT=0 — the installed TRANSITION policy converges
    them in C), and let the EXISTING ANIM_READY/ANIM_CANCEL ring records
    release the hard DELETE at the next frame boundary. No new wire op,
    no upcall. Traps: (a) ANIM_CANCEL must also release, or a retarget/
    policy-clear pins the node forever; (b) the exiting entry must leave
    the El tree immediately (host.node(key) returns null) so a re-add
    mounts a FRESH node — the old READY then deletes only the old id;
    (c) zero-duration policies must NOT defer (nothing to converge —
    C reports READY synchronously inside applyBatch, before Java can
    subscribe); (d) sweep AFTER record dispatch but BEFORE render so
    the DELETE rides the same frame's diff.
69. **frame() and submit() are ONE transaction (W5 demo bug)**:
    `host.frame(...)` internally calls `collectDiff()`, which CLEARS the
    dirty marks. Dropping the returned batch loses those ops forever —
    the store believes they shipped. The widgets demo called
    `host.frame(...)` bare in five handlers (tab switch, slider accept,
    birthday focus, calendar pick, palette click) and the birthday
    TEXT write-back silently vanished while headless event-injection
    assertions stayed green (they inject records, not real batches).
    Rule: every `frame()` result goes to `submit()` in the same breath;
    real-machine assertions must exercise the write-back path, not just
    the injected-record path. Normative app-facing rules:
    `docs/usage-manual.md`.
70. **scroll_dir is NOT scrollable (W5d)**: LVGL has two independent
    scroll knobs — `LV_OBJ_FLAG_SCROLLABLE` (may indev scroll this obj
    at all) and `scroll_dir` (which directions). Sending dir NONE to
    "disable scrolling" leaves the flag ON but zeroes every direction
    bit, so `lv_indev_find_scroll_obj`'s up/down tests fail on that obj
    AND the chain climbs through it into ancestors that also had dir 0
    — the whole page stops scrolling with no error anywhere. The
    binding now exposes the master switch as prop 146 SCROLLABLE;
    containers that must not scroll send `scrollable(false)`, never
    `scrollMode(0)`. SCROLL_TO (147, command-shaped blob) covers
    scroll_by / scroll_to_view(_recursive) for keyboard reveal flows.
71. **Oscillating gauges belong in C (W5d TRANSITION v2)**: the original
    demo's rings run asymmetric infinite forward+playback anims
    (4100/2700 ms etc.). Driving them from a Java tick loop burns a
    batch per frame and drifts from the render clock. TRANSITION v2
    appends rev_ms + repeat per entry (v1 blobs unchanged);
    `Transition.oscillate(prop, fwd, rev, curve)` installs the loop and
    ONE target declaration starts it — zero further batches. The start
    pose must reach C BEFORE the policy+target records: mounting and
    policy installation may share one pump window, but the mount diff
    must be SUBMITTED before the policy diff is collected (the writer
    buffer is reused — an unsubmitted diff is silently overwritten).
    Otherwise the reverse leg returns to the widget default instead of
    the declared start. The anim whitelist grew a sparse tail (ARC_ANGLE_START/END,
    SCALE_NEEDLE_VALUE); needle readback uses the last driven value
    (LVGL has no getter). SCALE_SECTIONS re-send now REPLACES (park
    surplus sections at an empty range — no remove API); GRID v2
    accepts NULL tracks (subgrid inherit).
72. **REORDER replay needs the prefix invariant (review-4 U1)**:
    OP_REORDER replays on C as remove+insert (`lv_obj_move_to_index`).
    The ONLY safe schedule is ascending target index over the FULL
    child list whenever ANY node moved — Host marks every target slot,
    not just the ones whose snapshot index differs. Two shortcuts both
    break: descending order displaces already-finished high slots;
    skipping "already in place" nodes leaves an unmarked squatter below
    the next target (e.g. [1,2,3,4]->[4,1,3,2]: k3 looks unchanged but
    sits at slot 2 when k2 must land at 3). Extra no-op moves are free
    on C. Contract: 24-permutation replay test in ReviewFixesTest.
73. **Commands are triggers, not state (review-4)**: Node.command()
    writes ONLY dirtyProps, never the persistent props map — CAL_PICK /
    SCROLL_TO must not survive in a node snapshot or they would re-fire
    on any future full-state replay. `El.ref(Consumer<Node>)` delivers
    the Node on mount/update and null on unmount; `El.command(...)`
    queues a trigger applied after props in the same UPDATE op. These
    replace the `Host[] hostRef` escape-hatch pattern in demo code.
74. **Internal event bits live outside the user mask (review-4 U1)**:
    flex-sized canvases need SIZE_CHANGED internally; reconcile's
    installHandlers must OR the user mask with Entry.internalMask, and
    canvas unload must release the internal bit only if no user handler
    subscribes it. Similarly beginExit may defer DELETE only when the
    policy actually animates OPA or HEIGHT (the exit targets) — an
    X/BG_COLOR policy would pin the node forever waiting for a READY
    that never comes. Exiting nodes also get CLICKABLE=0 so a fading
    node cannot eat input.
75. **Registry reverse lookup is a hash, not a scan (review-4 P1)**:
    animation exec callbacks (e.g. needle value) run at 60fps and need
    obj->node_id. lvjb_registry now keeps an open-addressed obj->id
    side table maintained in lockstep with the primary table
    (put/tombstone/deinit); tombstone rehash re-inserts in place —
    calling the public put path there could trigger grow recursion.
    Also from review-4: SCALE sections replacement must validate and
    allocate BEFORE mutating live state (the old cleanup loop used the
    historical max count against a smaller styles array — heap
    overflow; error paths left sections pointing at freed styles —
    UAF); needle length re-send re-poses with the LAST driven value,
    not 0; STYLE_CLEAR shares the STYLE_EXT selector decode so a
    non-zero stateMask clears exactly that state (mask 0 keeps the
    LV_STATE_ANY fan-out that theme clearing needs).

76. **The default theme is ALWAYS active — the binding just can't
    steer it (W5d parity)**: `lv_display_create` auto-inits the default
    theme (`lv_display.c:132-139`, BLUE/RED + `LV_FONT_DEFAULT`). So
    every widget already carries theme styles; "no theme in the
    binding" is wrong — the gap is that `lv_theme_default_init` is not
    exposed. The C widgets demo calls it with `font_normal`
    (`components.c:116`), re-baking EVERY theme style at 16px. Three
    consequences cost a full debugging session:
    (a) **tabview truncates font inheritance.** The theme attaches
        `styles.scr` to the tabview itself (`lv_theme_default.c:1215`)
        and scr SETS `text_font`. `get_selector_style_prop`
        (`lv_obj_style.c:1577`) stops the parent walk as soon as an
        ancestor has the prop set — so a font declared on the demo
        root never reaches the pages. Re-declare it on the tabview.
    (b) **A plain box is NOT transparent.** `lv_obj_create` gets
        `styles.card` (`:808`): opaque white bg + border + radius +
        PAD_DEF. `borderWidth(0).padAll(0)` overrides two fields and
        leaves the white background painting over the page. Layout
        wrappers need `STYLE_CLEAR(SELECTOR_ALL)` first — the C demo
        either lays out directly on the tab page or calls
        `lv_obj_remove_style(wrapper, NULL, LV_PART_MAIN)`
        (`analytics.c:559`). This one wrapper bug accounted for 86% of
        the residual pixel diff.
    (c) **Grid gaps come from the container that owns the grid.** The
        source sets grid_main on the TAB PAGE (`profile.c:184`), so the
        row gap is the page's `pad_normal` = PAD_DEF (20). Wrapping it
        in an extra box inherits the card's PAD_SMALL (11) and loses
        9px per gap.
77. **DPX is dpi 130, and LV_OPA_50 is 127 (W5d parity)**: no lv_conf
    overrides `LV_DPI_DEF`, so `LV_DPX_CALC(130, n) = (130*n+80)/160`
    — not the 160-dpi mental math the demo first used. All card pads /
    radii / FAB sizes were off until a `dpx()` helper replaced the
    hardcoded numbers. Separately `LV_OPA_50 = 127` (`lv_color.h:47`),
    not 128: using 128 shifts every blended muted-text pixel by one
    level (145 -> 144) across the whole page.
78. **align_to uses the object box, not the ink bbox (W5d parity)**:
    the header title/subtitle are positioned with
    `align_to(label, logo, OUT_RIGHT_TOP/BOTTOM, 10, 0)`
    (`lv_demo_widgets.c:92,98`). The logo OBJECT is 42x42 at (25,16) so
    its right/bottom edges are 67/58, while the rendered ink is inset
    1px. Deriving coordinates from a screenshot's ink bbox lands 1-2px
    off. Also: a symbol drawn via `bg_image_src` renders at
    `bg_image_symbol_font` == the theme's font_normal (16), NOT
    font_large (24) — the FAB tint glyph is 16px.
79. **Verify the window is alive before trusting a pixel diff**: killed
    demo processes leave their X11 windows mapped, and `import` on a
    dead window returns an all-black or stale image. Two conclusions
    this session were briefly wrong because of it. Always check the
    screenshot's colour count / a known pixel before diffing, and kill
    stale PIDs so only one window matches the title.
80. **A theme op is worth more than a hundred local-style ops**: the
    default theme is auto-inited at display create with `LV_FONT_DEFAULT`
    (14) and BLUE/RED. Every "mystery" pixel delta in W5d traced back to
    that uncontrollable theme. `OP_THEME_SET` (op 6, 12-byte payload)
    re-bakes it via `lv_theme_default_init`, which internally calls
    `lv_obj_report_style_change(NULL)` — so a full re-skin costs ONE op
    and zero per-node UPDATEs. It must be emitted FIRST in the frame so
    every CREATE below is themed with the new values, and it must be
    idempotent BY VALUE or a declarative frame re-sends it every tick.
    Also set font_normal on the active screen: nodes outside the tabview
    inherit from there (`components.c:122`).
81. **Hand-written wire fixtures are little-endian — write the bytes
    backwards**: `0xFF00FF00` on the wire is `00 FF 00 FF`, not
    `FF 00 FF 00`. Two "implementation bugs" this session (a truncated
    batch and a wrong palette) were both fixture-authoring bugs: the
    length must count the op byte (13 payload + 16 header = 29), and the
    u32s must be byte-reversed. When a C assertion on a fresh op fails,
    decode the fixture by hand BEFORE touching the implementation —
    and prefer a Java-written fixture (`BatchWriter`) over hand bytes.
82. **A shared style makes re-skinning O(styles), not O(nodes)**: every
    pre-S1 style write went through `lv_obj_set_local_style_prop`, which
    allocates a PRIVATE `lv_style_t` per (node, selector). `lv_obj_add_style`
    stores only a POINTER, so 20 cards sharing a look cost one style object,
    and rewriting it plus `lv_obj_report_style_change` refreshes all 20 with
    ONE op (measured: `SharedStyleExample`, 20 cards / 2 slots / 2 ops).
    Three rules make it safe, all source-verified:
    (a) never `lv_style_reset` a live shared style — `remove_style_core`
        (`lv_obj_style.c:1659`) resets+frees anything flagged `is_local`, and
        a running transition may be reading the value array. Overwrite in
        place with `lv_style_set_prop`; remove only the props a new
        declaration dropped.
    (b) bind by DIFF, never full re-bind — `lv_obj_add_style` calls
        `remove_trans_styles` (`:130`) then `lv_obj_remove_style` (`:133`),
        so re-adding an attached style silently kills its transitions.
    (c) `STYLE_DEL` must unbind every user BEFORE freeing, and must be
        emitted AFTER node deletes in the same frame.
    The `lv_grad_dsc_t` lifetime worry was unfounded: `LV_STYLE_BG_GRAD` has
    flag 0 and `lv_obj_draw.c:83-88` reads the scalar grad props, so the
    existing STYLE_EXT 26-29 ids carry gradients with no embedded pointer.
83. **`style_cnt` is a 6-bit field with no public getter**: LVGL 9.6 keeps it
    in `lv_obj_private.h` and `lv_obj_add_style` silently returns past 63.
    Since this project never includes private headers, bound what we own
    (the sheet refuses >63 shared bindings per node, Java throws too) rather
    than reaching into the struct. Necessary-not-sufficient: theme and local
    styles also consume slots.
84. **A C test that reuses node ids from an earlier fixture fails for the
    wrong reason**: `op_create` rejects duplicate ids by design, so a second
    fixture starting at id 1 looked like an S1 decoder bug. Give each
    fixture-driven test its own core+port context. Diagnose by decoding the
    Java-written bytes first (a 20-line Python LE walk settled it in one
    step) — the bytes were correct all along.
85. **A theme op makes hand-copied theme values redundant — delete them**:
    migrating WidgetsDemo to `setTheme` + shared slots cut a palette switch
    to **4 ops** for the whole tree (1 THEME_SET + 1 STYLE_DEF + 2 chart
    SERIES). The 5 original per-node UPDATEs were not all legitimate:
    the FAB's `bgColor(primary)` duplicated what the theme already paints
    (deleted), and two tinted icons needed primary text which labels do NOT
    inherit (`styles.scr` sets `color_text`, dark grey) — those became one
    shared slot. The 2 survivors are chart SERIES blobs: a series carries
    its colour INSIDE the data payload, so it is node data, not styling,
    and cannot ride a style. Measure the op histogram, then decide which
    ops are real; asserting "0 per-node ops" was wrong twice here.
86. **The X11 surface can disappear mid-session while the server lives**:
    `xdotool getdisplaygeometry` still returned 2240x945 and the termux-x11
    process was alive, but every window failed to map and `import -window
    root` returned a ONE-COLOUR image. Symptom to check BEFORE any pixel
    claim: root screenshot colour count > 1 AND the expected window title
    is listed. Also: two stale `ref_demo` processes were running at once,
    which made an unrelated `applyBatch failed: -1` look like an S3
    regression. Always `pgrep` for leftovers first.
87. **width/height ARE style props — STYLE_CLEAR erases them**: the Shop
    product rows declared `.width(PCT(100)).height(CONTENT)` BEFORE
    `.prop(STYLE_CLEAR, SELECTOR_ALL)`, so the clear wiped the size and the
    row collapsed to content width (~130px), crushing the 3-column grid
    into name/price overlap. The C demo orders it correctly
    (`remove_style_all` THEN `set_size`, shop.c:221-222). Diagnosis that
    worked: paint one row yellow and measure the bbox — 130px wide proved
    size loss; a `PAD_ALL=0` probe changed NOTHING (13007 px identical),
    ruling padding out. After the reorder: bbox 569px wide, prices
    right-aligned, overlap gone. The wrap() comment already knew this rule
    ("STYLE_CLEAR must be declared BEFORE any local prop") — audit every
    STYLE_CLEAR call site against it, not just the one you're debugging.
    Note the arc's part-scoped clear (selector(2,0), KNOB part) does NOT
    touch MAIN-part width/height and is safe as-is.
88. **Occluded-window screenshots lie in BOTH directions**: on Xvfb (no
    backing store) `import -window <id>` of a covered window returns stale
    or black content. This produced two false conclusions: ref_demo
    "renders orange #F39621" (actually a stale capture — it was the Java
    window's old pixels; R/B-swap theory was wrong) and identical diffs
    for all three tabs (all captured Profile). Rule: `windowmove X Y` to
    put the target on top — `windowraise` does NOT change pointer routing
    on this WM (getmouselocation still lands on the other window), and
    `windowactivate` errors out (no _NET_ACTIVE_WINDOW). Then capture
    `-window root` and CROP the window's known geometry. Chain xdotool
    actions race SDL's event queue: split click into move/down/up with
    sleeps. Assert the tab underline x-position before trusting any diff.
89. **PCT(100) height collapses to 0 inside a CONTENT-height track**:
    Shop's cards declare height PCT(100) + max-height 300 in C (renders
    ~294px); the binding's PCT(100) there resolves to 0 and the cards
    vanish entirely. Kept fixed 300 (6px delta vs ref, documented at the
    call site). Real binding limitation, not a demo bug — file under
    pct-in-content-track when layout work resumes. Also: Analytics diff
    (20.1%) is entirely the known DRAW_TASK_ADDED debt (gradient area
    fill / bar gradients, analytics.c:600-680); Shop chart diff is
    lv_rand() data vs our fixed data — not comparable, not a regression.
    Profile is diff=0 after S3. The earlier 1396px switch delta was
    state pollution from stray test clicks — restart the demo before
    any parity run.
90. **LVGL's style list is priority-DESCENDING and add_style inserts at
    the FRONT**: lv_obj_add_style splices the new style in BEFORE the
    first normal style (lv_obj_style.c:137-152) and get_prop_core
    returns the FIRST match — so the most-recently-ADDED style wins.
    "Later declared entries cascade on top" therefore means add in
    declaration order (last added = highest). Two plausible-but-wrong
    models were tried first (set-diff+append: order-blind; reverse-add:
    inverted) and only pixel/getter measurement settled it. Also: local
    styles (lv_obj_set_style_*) sit ABOVE all shared styles in the same
    list — a test asserting shared-style values must
    lv_obj_remove_style(obj, NULL, ANY|ANY) first or the theme/local
    value masks every assertion. And a rejected PROP_STYLES must FAIL
    the batch, not log-and-skip: silence makes Java believe a binding C
    never applied (forward-compat skip is for UNKNOWN props only).
91. **A single "pending" boolean cannot serve multiple consumers**:
    State.flushPendingTo cleared the flag only when no OTHER scope
    dependent remained — two canvases sharing a draw-phase cell each
    saw "someone else still pending" and redrew every frame forever.
    Per-consumer marks (Set<Dependent>) make each flush remove exactly
    its own target. Repro lesson: assert the DRAW COUNT, not a null
    batch — unrelated ops in the same frame are legitimate; the bug is
    the redraw. And verify the repro is RED on the pre-fix code (git
    stash the fix, run, pop) before claiming a regression test.
    Related: STYLES bindings must reject duplicate (id, selector)
    pairs on BOTH sides — LVGL dedups on add but our diff table would
    keep the duplicate, and a later prefix-keep shrink would remove a
    style still live in the kept prefix.
92. **Copy-on-write builders can be copy-on-SHARE without API change**:
    an El freshly returned by a factory is exclusively owned by the
    builder chain — nobody else can observe it — so builder calls may
    mutate in place; only ESCAPE (children(), applyIf handing `this`
    to user code) needs to freeze. Two traps: freezing must be
    RECURSIVE through the subtree (a grandchild stays reachable through
    a stale chain tip otherwise), and the frozen-copy path must upgrade
    ALL mutable containers (props, handlers, commands, blobCommands),
    not just the one being written — appending a command to a frozen
    El would otherwise mutate the shared list. 10-prop chain: 10 maps
    + 10 Els → 1 El + 1 map.
93. **Incremental dirty registries must preserve the old emission
    ORDER, not just the op set**: switching collectDiff from a full
    nodes.values() scan to a first-dirty-ordered set changes wire byte
    order whenever nodes are dirtied out of id order (e.g. reverse).
    The wire contract is byte-pinned by tests, so the structural and
    update passes sort their (small) candidate lists by id; creates
    need no sort because create() registers immediately and ids are
    monotonic. Also: a scope/subscription re-run whose read set SHRINKS
    must unsubscribe through the same removeDependent path that clears
    pending marks — otherwise a stale pending entry on a dropped cell
    re-dirties the scope forever (same family as lesson 91).
94. **HashMap silently destroys DECLARATION order in prop maps**: props
    whose semantics depend on send order (STYLE_CLEAR before STYLE_EXT,
    TRANSITION policy before its target) break the moment iteration order
    is hash order. El prop maps must be LinkedHashMap; the perf batch's
    HashMap swap produced a 79% parity regression that looked like a
    rendering bug. Byte-level wire diff (first differing offset + node
    prop sequence) identified it in one pass — measure bytes before
    theorising about pixels.
95. **children() REPLACES, it does not append**: two children() calls on
    the same El silently drop the first list. Compose-style builders
    differ here; document at the call site when a node's children are
    assembled in pieces (chart + scale + overlay must ride ONE call).
96. **A pull that forces layout inside the echo-suppression window eats
    FIRST-settle SIZE records**: CHART_GET_POINTS calls
    lv_obj_update_layout while suppression is on; subscribed siblings
    settle for the first time exactly there, their SIZE_CHANGED records
    are dropped as "echo", and coords never change again — canvases stay
    stuck at creation defaults forever. Explicitly-requested layout
    feedback is NOT an echo: pop/push suppression around the layout pass
    only. Control assertion: ordinary W/H UPDATE echoes stay suppressed.
97. **An event-mirrored sibling decoration can never stay in sync with
    self-drawn content**: lv_chart draws its line from live
    coords+scroll EVERY frame; a sibling canvas rebuilt from mirrored
    Java state updates a beat late (and coalescible records drop frames).
    The fix is architectural, not offset tuning: make the decoration a
    declarative style of the series (CHART_AREA_FILL, prop 152) drawn in
    the chart's OWN DRAW_TASK_ADDED pass from the live points array —
    the official demo's shape, SwiftUI AreaMark / Compose drawBehind
    equivalent. One geometry source, one clock: desync impossible.
98. **lv_obj_remove_style(obj, NULL, part) wipes the LOCAL style too**:
    geometry (x/y/w/h) and part styles (ITEMS line width/opa) set before
    it are gone; a chart whose ITEMS line width fell to 0 stops emitting
    line draw tasks entirely (init_draw_line_dsc early-returns), so a
    DRAW_TASK_ADDED observer sees only MAIN-part tasks and "nothing
    happens". In fixtures: remove styles FIRST, then set geometry and
    explicitly restore line width/opa.
99. **Hand-built wire fixtures: three silent truncation traps** (all
    cost a debug cycle this round): CREATE id/parent are u32 LE (a u8
    write truncates 290→34 and the node lands under the wrong id);
    UPDATE prop count lives at offset 35 (not 36 — 36 is inside the
    first prop id); SERIES v2 header is SIX bytes (ver|nser|count u16|
    pad u16) — omitting the pad makes the length precheck reject the
    blob and the batch logs "unknown prop ignored" while returning 0.
    Fourth trap, same family: the DL header op-count must equal the
    ACTUAL op count — an overstated count makes compile read past the
    blob into garbage ("bad display list", has()=0, all-white pixels
    with apply_batch still returning 0).
100. **Two draw families, two dispatch clocks — declaration order was
    silently inverted**: in replay_cmds the native family (TEXT/RECT/
    IMAGE…) creates draw tasks IMMEDIATELY while vector paths only
    queue in the ThorVG dsc until the segment-end lv_draw_vector()
    flush. So every vector op painted OVER every native op of the same
    segment regardless of DL order — a value bubble (vector round-rect)
    erased its own white digits (native TEXT); reordering the DL did
    not help. Fix: flush pending vector work BEFORE each native op
    (flush-only is safe — lv_draw_vector submits task_list and NULLs
    it, dsc/ctx stay live; the documented UAF needs flush+DELETE).
    Same pattern CLIP_BEGIN already used. Pixel regression: white
    digits inside a blue bubble must survive, AND a later vector shape
    must still legitimately cover earlier text (order honored both
    ways). General bug: any canvas mixing vector shapes with native
    text/images was affected, not just the demo bubble.
101. **Screen-level overlays belong at the ROOT, not inside a tab page**:
    the on-screen keyboard and the birthday calendar (with its modal
    scrim) must mount as FLOATING siblings of the tabview in the root
    render. Inside a tab page the keyboard aligns to the bottom of the
    SCROLLABLE content (below the fold — invisible), and the calendar
    loses its backdrop. Mirror the original exactly: kb on
    lv_screen_active(), calendar on lv_layer_top() behind a 50% grey
    scrim (profile.c:407-409). The scrim is a plain full-screen box:
    bgColor(grey) + OPA(LV_OPA_50) + CLICKABLE(1) (swallow taps like the
    top layer); LV_STYLE_OPA scales the layer opa (lv_refr.c:528) so it
    dims everything below — pixel-verified (white card 255 -> ~206 under
    50% grey). On textarea focus the TABVIEW height shrinks by the kb
    height (original ta_event_cb:378) so the keyboard always fits;
    SCROLL_TO(recursive) reveals the focused field. The scrim mounts and
    unmounts WITH the calendar (selftest asserts both). Debug trap: an
    interactive demo launched before a recompile keeps the OLD classes —
    a "fix not working" that a clean relaunch resolves.
102. **Review round 4 correctness batch (six verified findings)**:
    (a) Nested scopes: a scope may directly return another scope, so
    topNode must RECURSE through shells (one-level unwrap returned null
    → rootNode()/keyed reorder NPE), and updateScope must match via
    slotMatches + take nodes via topNode (the child may be a shell with
    node==null; direct c.node access NPE'd on scope↔plain switches).
    (b) Same-frame double render: when root render and scope dirt coincide,
    render() re-runs the scope via update(), but the shell stayed in
    host.scopeDirty so the scope pass ran it AGAIN. runScope now removes
    the shell from scopeDirty, and the pass guards on shell.scopeDirty.
    (c) chart_pressed_cb missed LV_EVENT_PRESS_LOST (scroll takeover /
    drag-out emits it instead of RELEASED) → last_pressed stuck, bubble
    lingered; treat PRESS_LOST exactly like RELEASED (idx=-1).
    (d) CHART_AREA_FILL mask=0 left send_draw_task_events ON → LVGL kept
    emitting DRAW_TASK_ADDED for every task each frame (wasted work);
    gate delivery on mask!=0 (cb stays installed, gated by fill_mask).
    Assert the OBSERVABLE effect (count DRAW_TASK_ADDED deliveries), not
    the private obj field — lv_obj_t is opaque here (Public-API-Only).
    (e) El.scope is now a STATIC factory (El.scope(fn)/El.scope(key,fn)):
    the old instance form let users attach props to a placeholder the
    Host ignores, and the Javadoc falsely claimed those props applied.
    (f) Copy-on-share named-reuse trap: children(base.text("A"),
    base.text("B")) mutates the SAME owned base in place (Java evaluates
    args before children() freezes them) → silent "B","B". validateKeys
    now rejects reference-identity duplicates among siblings (fail fast,
    message points at El.copy()); El.copy() gives a fresh owned instance
    for legitimate template reuse.
103. **Component-local state (Remember) rides the existing tracking**:
    a Composition slot table lives on the Host root and on each scope
    shell Entry; Remember.enter(comp) wraps the root renderFn and each
    runScope, so remember() resolves to the CURRENT boundary's table.
    Remembered State cells read in the boundary are collected by the
    normal State.track path into renderSubs/scopeSubs — no parallel
    subscription machinery, so a scope-local cell dirties only its
    component. Lifecycle is free: hardUnmount(shell) clears the table
    (state dies with the component), root remount clears rootComposition.
    Positional remember keys by call order (cursor reset per enter);
    keyed remember is stable across conditional calls. Single-threaded
    static current mirrors State.currentReader (no ThreadLocal). Trap
    found via the example: POSITIONAL reconcile does not emit REORDER on
    a mid-list remount, so runtime child order can diverge from Entry
    order — use keyed siblings when navigation relies on stable order
    (the keyed path reorders; positional does not).
104. **Implicit context (CompositionLocal/ThemeScope) snapshots propagate
    to scopes**: provide(value, supplier) runs the supplier INLINE (push
    value on a static active map, run, pop) so reads subscribe the
    enclosing render scope — a provider does NOT isolate (unlike scope).
    The active map is snapshotted onto the produced El via attachContext,
    which RECURSES into children (copying frozen ones, respecting
    copy-on-share) so descendant scope Els carry the context; a child with
    its own snapshot (nested provider) keeps it. Host swaps the active map
    around the root render (empty) and each runScope (from shell.el.context)
    so scopes — which run later during reconcile — inherit the value in
    effect when built. Trap: attaching the snapshot only to the produced
    ROOT El left descendant scopes reading the default; the recursive
    propagation is what makes scope inheritance work. Theme tokens are
    immutable values (Theme LIGHT/DARK), not view-layer side effects.
105. **Host split into package-private collaborators (pure refactor)**:
    Host.java fell from 845 to 586 lines by extracting two cohesive
    subsystems, behavior byte-identical (all tests + examples green, parity
    unchanged: profile 0.000% / analytics 11.308% / shop 7.237%).
    CanvasRuntime owns the U1c draw runtime (CanvasState, layer nodes, C5
    size gating, draw-phase subscriptions, C4b draw-only fast path); Host
    delegates mount/update/unmount/find/onSize/flushSubs/flush. ExitController
    owns the U1d exit state machine (exiting list, beginExit/exitAnimates/
    sweep); the final tree teardown hardUnmount stays in Host and is passed
    as a Consumer<Entry> hook. Entry was widened from private to
    package-private so the collaborators can read its fields; CanvasState
    moved into CanvasRuntime (Entry.canvas is now CanvasRuntime.CanvasState).
    Rule: extract by cohesion, keep the reconcile tree in Host, verify a
    refactor with the FULL gate set + parity (not just compilation).
106. **Embedded C runtime: grow-only batch pool + blocking poll (perf 4/5)**:
    (a) lvjb_bridge submit malloc'd+free'd a copy per batch — steady-state
    same-sized frames churn the allocator. A bounded grow-only pool
    (POOL_CAP 32) reuses buffers whose capacity fits; batch_slot carries
    `cap` so the consumer returns the right size. Ownership stays H1-clean
    (buffer in exactly one of pool/queue/consumer; queue transfers under
    g_q_mutex). Wire bytes byte-identical — allocation-only change.
    (b) Blocking poll: the SPSC ring stays lock-free; a condvar +
    atomic g_ev_waiting gate lets an idle consumer sleep. emit_event locks
    the mutex ONLY when a consumer waits. The wait loop re-checks emptiness
    UNDER the mutex after arming the flag and uses timedwait, so no lost
    wakeup can deadlock. JNI pollEvents (5 methods total since getText — lesson 132, same signature)
    calls the wait variant with a 16ms timeout → ~0% idle CPU, unchanged
    interactive latency (events wake at once). The plain C poll_events stays
    non-blocking for unit tests. RGB565 canvas option remains deferred: the
    draw + pixel-read path assumes ARGB8888/BGRA and needs format-aware
    rework + its own test (default stays ARGB8888, parity safe). Verify C
    threading changes with ctest + SDL smoke (input round-trip) + parity,
    not just ctest.
107. **DSL thickening is sugar over the SAME wire blobs**: El.row/column/
    rowWrap/columnWrap/stack/spacer factories and mainAlign/crossAlign/
    trackAlign/gap/flexGrow/align modifiers emit exactly Layout.flexContainer
    / flexItem bytes — no new protocol, El.of/El.prop stay the escape hatch.
    The align/gap modifiers read the current FLEX blob (flexBase, defaulting
    to ROW when absent), clone it, patch the one field and re-emit, so flow
    and gap survive chained edits (El.column(5).mainAlign(CENTER) keeps
    both). stack() is a plain box (LV_LAYOUT_NONE) — overlays position via
    align(); spacer() is a box with FLEX_ITEM grow=1. Keep DSL additions
    byte-compatible with the runtime Layout helpers and pin them with wire
    -blob assertions (DslTest), not just visual checks.
108. **Lifecycle effects need a COMMIT phase, not inline-at-render**:
    Effects (LaunchedEffect/DisposableEffect) ride the same per-boundary
    Composition as Remember, but a two-phase model: declareEffect collects
    declarations during render; commitEffects runs AFTER reconcile (Host
    render end, mountScopeChild, updateScope) so bodies can touch runtime
    nodes. Running them inline during render would fire before nodes exist.
    commitEffects disposes committed effects whose slot vanished from this
    render's pending set, disposes+re-runs on key change (Objects.equals),
    and skips unchanged keys (no re-run on stable re-render). clear()
    (unmount / root remount) disposes all in declaration order (LinkedHashMap).
    Effects reads Remember.currentComposition() so it piggybacks the existing
    enter/exit wiring; enter resets effectCursor. launchedEffect is
    disposableEffect with a null cleanup (single-threaded, synchronous at
    commit — no coroutine runtime imposed). Pin the lifecycle with counters:
    enter setup, stable re-render no-op, key change dispose+rerun, leave and
    scope-unmount cleanup (EffectsTest).
109. **Responsive small-screen layout via a viewport-derived compact flag**:
    Win11ExplorerApp computes `compact = vw < 600 || vh < 380` (480x272
    hits; 640x480 / 800x480 / 1000x700 do not) and threads it through the
    chrome / file-view builders as overloads whose compact==false branch
    reproduces the EXACT desktop dimensions, so larger resolutions are
    byte-identical (selftest asserts sidebar present desktop / absent
    compact, top tab strip present desktop / absent compact, side rail
    present compact). Compact collapses the 210px navigation sidebar AND
    moves the tabs out of the top strip into a collapsible vertical side
    rail (ExplorerChrome.tabRail: 40px open with folder-icon tab buttons +
    add + theme toggle, 24px collapsed expand stub; state.tabRailOpen), so
    the top tab-strip height is reclaimed for content (4 visible rows vs 3).
    It also shrinks the remaining bar heights (addr 48->34, cmd 50->38,
    status 30->22), drops the secondary Details columns (Date/Type/Size) to
    Name+Menu, and reduces row height 44->34 / badges / fonts; the selection
    bar keeps only essential actions (full set stays via the per-row Action
    Sheet). Trap: the compact main pane is a ROW child beside the rail, so
    flexGrow(1) gives it width — an explicit width(pct100) there would
    overflow past the rail. Gate both paths headless (run-examples runs the
    explorer selftest at default AND 480x272). Finding: Win11SettingsApp's
    exit-fade selftest passes on SDL but fails headless (update-leave
    cleanup) — a pre-existing upstream headless anim-timing gap, separate
    from this work.
110. **An exit transition must INTERRUPT any in-flight enter animation**:
    the headless exit-fade stall (update-leave / climate-leave cleanup never
    running) was caused by a PLAYING enter timeline (ANIM_PLAY=PLAYING +
    ANIM_TIMELINE) continuing to drive OPA/Y while ExitController.beginExit
    retargeted OPA=0 — the two anims fought, the exit never converged, and
    ANIM_READY never fired so the node stayed alive forever (cleanup only
    ran at HostPump.close). Fix: beginExit sets ANIM_PLAY=PAUSED BEFORE the
    exit targets, freezing the enter timeline's pose so the exit fade runs
    alone (no-op for nodes without a timeline; pause emits no premature
    CANCEL). Diagnosed by instrumenting hardUnmount/Composition.clear: the
    scope WAS cleared but only after the 1s selftest deadline. Also widen
    the exit-fade selftest deadlines (SmartHome 450ms, Settings 1s) to 3s:
    under sequential gate load the render thread is starved and a tight
    deadline flakes even though the exit converges in ~180ms idle. Pin via
    the demo selftests headless (run-examples), not a pure-Java unit test —
    ANIM_READY comes from C.
111. **Settings/Explorer layout & alignment review fixes**: (a) equal-height
    Bento cards need a DEFINITE row height for pct(100) children to resolve
    against — a content-sized row collapses pct-height children to 0 (cards
    vanished); give home-bento1 height(210) and both cards pct(100). (b) LVGL
    9.6 tables have FIXED column widths with no auto-fill sentinel, so a
    pct(100) table whose columns sum short leaves an empty right strip and
    truncated separators; thread the content-pane width into the page and
    size the first column to absorb the remainder (contentW - bodyPad56 -
    cardPad32 - fixedCols). (c) right-align trailing chevrons with a flex
    row (label flexGrow + pinned chevron), not "label + '  >'" text. (d) keep
    a CONSTANT border width on theme swatches (inactive border blends into
    bg) so the selected border doesn't shift the inner content box / label
    baseline. (e) Explorer compact dialogs: modalShell derives compact from
    vw/vh, caps card width to vw-24 and height to vh-24 with a SCROLLABLE
    content area + pinned footer so tall Action Sheet / Move-to / Properties
    never overflow 480x272; shrink sheet rows / preset list in compact.
    The modal title is a PINNED header: the content column is non-scrolling
    and holds [title, innerBody]; only innerBody (flexGrow(1)) scrolls, with
    the footer pinned below — so the heading never scrolls away/clips while
    the body scrolls (sticky header + sticky footer + scrolling middle).
    Trap: a keyed spacer among unkeyed siblings trips El.validateKeys
    ("mixed keyed/unkeyed siblings") — keep sibling keying consistent (the
    pinned-title innerBody must be unkeyed to match the unkeyed title).
112. **Pausing an enter timeline must DELETE its anims, not just freeze it**:
    the residual headless exit-fade flake (~1/3 of runs) survived the Java
    beginExit ANIM_PLAY=PAUSED fix because lv_anim_timeline_pause only stops
    the timeline advancing — its DRIVER anim stays registered and re-poses
    every track each tick, fighting the exit transition retargeting the same
    prop (OPA). The exit OPA never converged, ANIM_READY never fired, and the
    scope cleanup (update-leave / climate-leave) stalled. Fix in C
    lvjb_anim_play_set case 2 (PAUSED): after pausing + recording seek,
    lv_anim_delete(obj, NULL) drops the driver + spawned entry anims; the obj
    keeps its frozen style pose and the subsequent exit transition owns the
    prop alone (timeline object stays valid for a later PLAYING resume).
    Diagnosed by instrumenting beginExit/exit-done: failing runs logged
    beginExit for the page but never exit-done. Settings 5/5 + SmartHome 3/3
    headless after the fix; ctest 2/2 + SDL smoke unchanged.
113. **Edge-style vertical tabs (compact)**: the small-screen tab rail is a
    narrow (40px) icon strip that is ALWAYS visible (favicons + add + theme);
    the expand toggle slides out a named-tab panel that OVERLAYS the content
    (does not resize it). Implementation: compact workspace becomes a stack
    [base row (icon rail + full-width mainPane), tabRailOverlay]; the overlay
    is El.when(tabRailExpanded) -> stack [dismiss scrim, FLOATING panel
    align TOP_LEFT width 180 with ANIM_RAIL_ENTER timeline (WIDTH 40->180 +
    OPA fade, 180ms)]. Panel rows show icon + tab.title(); selecting a tab or
    tapping the scrim collapses back to the icon rail. tabRailOpen renamed
    tabRailExpanded (default false = collapsed). Selftest pins: panel absent
    by default, present (with named active-tab row) when expanded, absent
    after collapse. Verified the slide-out mid-frame (~155px between 40 and
    180) to confirm the width animation actually plays. The expanded panel is
    itself sticky-header / sticky-footer: a pinned "Tabs" collapse header +
    a scrollable named-tab list (flexGrow(1), the only scrolling region) + a
    pinned theme footer, so the collapse key and Dark Mode never scroll with
    the tabs. Dark Mode uses a self-drawn vector icon (ExplorerIcons.
    themeIconCanvas: crescent moon in light mode, rayed sun in dark mode) —
    LVGL's built-in symbol font has no moon/sun glyph, and CanvasEl positions
    via .prop(PropId.ALIGN, ...) (it has no fluent .align()). The desktop
    top-tab-strip toggle (exp-theme-btn) uses the same icon + label (built
    inline, since actionPill's icon slot only takes a symbol string), so all
    resolutions share one moon/sun affordance.
114. **Narrow-desktop Details columns adapt to pane width**: the compact
    breakpoint (vw<600 || vh<380) only switches the whole chrome to the icon
    rail; a viewport like 640x480 stays DESKTOP (sidebar + top tab strip) yet
    is too slim for the fixed secondary Details columns (Date 142 + Type 106
    + Size 80 + Menu 40 = 368px). With the sidebar taking 210px, the Name
    flexGrow column collapsed to a single letter "N". Fix: thread the pane
    content width (vw - 211, i.e. minus sidebar 210 + divider 1) into
    mainPane/detailsPane and gate the secondary columns on
    showCols = !compact && contentW >= 560 — below that, desktop drops to
    Name + Menu (keeping desktop padding/fonts), exactly like compact but
    without collapsing the sidebar. Verified 640x480 shows full readable
    names (Name + Menu) and 1000x640 keeps all five columns. Selftest pins
    both sides via the keyed exp-det-date-hdr node. Trap (lesson 111 again):
    keying ONLY the Date header among unkeyed sibling header cells trips
    El.validateKeys "mixed keyed/unkeyed siblings" — key ALL header cells
    (name/date/type/size/menu) consistently.
115. **Batch-buffer pool: single-buf ceiling + best-fit (review r5)**: the
    grow-only submit pool (lvjb_bridge.c) had two embedded-memory hazards.
    (a) pool_release returned EVERY freed buffer to the pool (up to POOL_CAP
    count) with no byte ceiling, so a one-off 200 KiB asset batch pinned a
    huge block for the process lifetime. Fix: POOL_MAX_BUF (64 KiB); any
    single buffer above it is free()d straight back to the OS on release.
    (b) pool_acquire was first-fit, so a few-dozen-byte frame could grab and
    keep the largest pooled block. Fix: best-fit within a 4x size band —
    pick the SMALLEST buffer with len <= cap <= len*4, else malloc a
    right-sized one (guard len*4 against u32 overflow). Wire bytes unchanged
    (pure allocation policy). Public diagnostic hooks lvjb_bridge_pool_count
    / pool_max_cap added; test_pool_policy asserts an oversized batch never
    lingers (pool_max_cap <= 64 KiB) and small-frame reuse is unaffected.
    Phase 0 Batch 0.1 (same review): root-type switch must NOT clear
    rootComposition (it owns the renderFn's Remember/Effect state; stale
    slots prune via commitEffects/touchedSlots); updatePositional type
    replacement must topNode(fresh).reorder(i) (mount appends at end);
    Host.dispose() must ExitController.cancelAll() to drain orphaned exiting
    roots that cancelSubtree(newRoot) cannot reach. ReviewR5FixTest pins all
    three (note: a disposed node leaves the store map only on the next
    collectDiff, so the test drains before asserting nodeCount==0).
116. **Navigator stack + CompositionLocal capture-during-render**: the
    declarative Navigator (io.lvjb.ui.Navigator) holds a State<List<RouteEntry>>
    and renders each page as an El.scope keyed by route id, so Remember state
    and DisposableEffect cleanups follow the route lifecycle (pop unmounts →
    LIFO cleanup). Default mounts only the top route (embedded memory); a
    keepAlive route stays mounted HIDDEN below the top so its state survives.
    push/pop/replace/popToRoot mutate the State; the tree reconciles. The
    Navigator is provided via a CompositionLocal<Navigator>. PITFALL:
    CompositionLocal.current() is only valid DURING render (provide sets the
    active context, restored after). An event handler runs outside render, so
    Navigator.current() inside onClicked returns the default (null). The
    idiomatic fix (Compose pattern): capture `Navigator n = Navigator.current()`
    in the page builder (runs during render) and close over n in the handler.
    NavigatorExample proves push/pop via captured current(), keepAlive state
    preservation across a round trip, and DisposableEffect cleanup on pop.
    Batch 1.1 dumpTree()/scopeSkipCount are the metrics Phase 2 virtualization
    asserts against (mounted node count = visible + 2*overscan; memo skips).
117. **LazyColumn fixed-height virtualization (pure Java)**: El.lazyColumn /
    LazyList.column mount only the visible window + overscan rows. Content is
    topSpacer(first*h) + keyed memo item scopes + bottomSpacer((count-1-last)*h)
    so total scroll height stays count*h (native scrollbar ratio + inertia
    preserved). Reuses EventMask.SCROLL (TYPE_SCROLL scroll_x/y, code 15),
    SIZE_CHANGED (TYPE_SIZE w/h, code 56) and PropId.SCROLL_TO (147) — no C/wire
    change. The scroll handler writes the window State ONLY on a row-boundary
    crossing; pixel micro-scrolls reconcile nothing (renderCount flat). Items
    are El.scope(key, depKey, fn) so surviving rows memo-skip (scopeSkipCount).
    PITFALLS: (a) spacer + item siblings must ALL be keyed (lazy-top / lazy-item
    -<k> / lazy-bottom) or El.validateKeys "mixed keyed/unkeyed" trips; (b) the
    window/viewportH States live on the LazyListController (not Remember) so
    scrollToIndex can set the window directly — in headless, lv_obj_scroll_by
    via SCROLL_TO does not reliably emit a timely SCROLL event, so scrollToIndex
    mounts the target window via State AND issues the scroll command for the
    native scrollbar. LazyListTest drives synthetic TYPE_SIZE/TYPE_SCROLL records
    (10000 rows) asserting bounded mounted nodes, window-only mounting, middle
    memo-skip, and micro-scroll no-reconcile; LazyListExample scrolls far + back.
118. **Declarative lv_group (A3b, append-only Wire 153-155)**: FOCUS_GROUP(153)
    >0 joins a lazily-created lv_group by id / 0 leaves; FOCUS_DEFAULT(154) binds
    the group to every KEYPAD+ENCODER indev (lv_indev_set_group) / 0 unbinds;
    FOCUS_REQUEST(155) is an incrementing single-shot trigger calling
    lv_group_focus_obj. lvjb_focus.c tracks groups (id->lv_group_t + member
    count) and node membership; a group is recycled (unbind indevs FIRST, then
    lv_group_delete) when its last member leaves OR the node is deleted
    (lvjb_focus_forget in the registry remove hook, while obj is still valid ->
    UAF-safe). lvjb_focus_reset on bridge_stop recycles all. PITFALLS: (a) the
    event trampoline suppressed ALL events during apply (echo guard), which
    swallowed FOCUS_REQUEST-triggered FOCUSED — focus/key feedback is interaction
    state OWNED by LVGL (Java never sets focus directly), so FOCUSED/DEFOCUSED/
    KEY are exempt from suppression; (b) lv_group_add_obj AUTO-FOCUSES the first
    member, so a FOCUS_REQUEST on that same obj is a no-op (no second FOCUSED) —
    tests must drain the auto-focus event first. test_focus drives the wire
    (CREATE/UPDATE/DELETE) asserting lazy create/recycle, move-between-groups,
    delete UAF + indev unbind, and FOCUSED/DEFOCUSED record pairs.
119. **FocusGroupScope reactive modal isolation (pure Java)**: provide(groupId,
    content) supplies the ambient group via CompositionLocal AND pushes groupId
    on a runtime active-stack (DisposableEffect setup), setting a shared
    State<Integer> ACTIVE to the top; cleanup pops and restores the previous.
    El.focusable() joins FocusGroupScope.current() (default 1) and carries
    FOCUS_DEFAULT = (ACTIVE.get()==gid ? 1 : 0) REACTIVELY — so when a modal
    scope (group 2) mounts, every page focusable re-renders FOCUS_DEFAULT 0
    (unbind page group) and the modal's bind group 2; on dismiss the page
    re-renders FOCUS_DEFAULT 1 (rebind). No imperative focus RPC and no anchor
    node: activation rides the real focusable children. C unbind is targeted
    (only indevs pointing at the deleted group), so delete-vs-update batch order
    cannot strand the indevs. El.autoFocus(trigger) is an incrementing
    FOCUS_REQUEST hint. PITFALLS: (a) sibling scopes must be uniformly keyed —
    wrapping one provide() in El.scope("slot") while another is bare trips
    "mixed keyed/unkeyed siblings"; (b) FOCUS_GROUP must precede FOCUS_DEFAULT
    on the wire (LinkedHashMap insertion order guarantees it) so the node is in
    its group before default binds. FocusGroupTest (4) + KeypadFocusExample
    (autoFocus form, modal isolation + page restore, FOCUSED/DEFOCUSED feedback).
120. **Feature adoption: examples + manual + demos**: the three Plan v2 features
    are documented (usage-manual §6h Navigator / §6i LazyColumn / §6j FocusGroup
    / §6k dumpTree + case study §8.9) and applied in demos. HmiConsoleApp is the
    combined industrial-HMI reference (Navigator keepAlive stack + 500-row
    LazyColumn + FocusGroupScope modal isolation, DEMO_SELFTEST contract, in the
    examples gate). Win11SettingsApp adopts FocusGroupScope additively (group 1
    shell / group 2 FluentDialog, focusable nav + dialog buttons) without
    regressing its elaborate selftest (3/3 stable). PITFALLS when wiring features
    into real trees: (a) every sibling under a container must be uniformly keyed
    — adding El.lazyColumn / FocusGroupScope.provide next to keyed boxes trips
    "mixed keyed/unkeyed siblings" until ALL siblings (title bars, info labels,
    action rows, modal titles) carry keys; (b) a fresh LazyColumn needs a few
    pump ticks after mount for layout to resolve + SIZE_CHANGED to fire before
    its window mounts (mounted==0 immediately after the first tick is expected);
    (c) autoFocus FOCUSED feedback is dispatched on the NEXT pump tick after the
    modal-mount apply, so selftests must tick again before asserting focus state.
    NavigatorExample now also exercises replace/popToRoot; LazyListExample asserts
    scopeSkipCount grows on a one-row boundary scroll.
121. **LazyColumn in a real app (Win11ExplorerApp file list)**: the Details view
    now virtualizes via LazyList.column — a 1200-file directory mounts only ~8
    rows (visible + overscan) instead of 1200, so open/scroll cost is O(viewport).
    Three things made it correct: (a) SELECTION REACTIVITY — ExplorerTab is an
    immutable snapshot, so selection is not a State read inside rows; a memo dep
    of just the path would skip re-render and leave the highlight stale. Added a
    LazyList.column overload with a separate depFn: keyFn=path (stable identity),
    depFn=path+"|"+selectedPath+"|"+cutTarget (content version) — selection/cut
    changes re-render visible rows, pure scrolling still memo-skips. (b) REUSED
    VIEWPORT — SIZE_CHANGED fires only on an actual size change; navigating to a
    new dir reuses the same-height viewport, so a fresh controller (viewportH=0)
    would never mount. Fix: ONE shared controller per viewport (Remember keyed by
    a constant), LazyListController.bindView(tabId|dir) resets scroll+window on
    tab/dir change but KEEPS viewportH, and the LazyList scope self-initializes
    the window from viewportH when it is known but the window is uninitialized.
    (c) fixed row stride = rowH+3 bakes in the old 3px column gap so the scrollbar
    ratio stays exact. Selftest step 9 creates 1200 files, asserts bounded mounted
    rows + that selecting a row changes its STYLES (proves the memo dep re-renders).
    PITFALL: a selftest that earlier switched viewMode to TILES must reset DETAILS
    before asserting on the Details list, else mainPane returns tilesPane.
122. **LazyList structural containers must be neutralized**: raw El.column/El.box
    carry LVGL default obj styling (border + padding + bg), so the lazy viewport /
    content / spacers / per-item wrapper painted nested rounded frames, deep left
    indentation and a tall empty top band around the rows — the host's flat row
    styles assume an edge-to-edge container. Fix: a neutral() helper applies
    bgColor(0x00000000).borderWidth(0).padAll(0).radius(0) to every structural
    container. KEY: the BG_COLOR wire prop extracts the ARGB alpha into bg_opa
    (lvjb_style.c), so bgColor with alpha 0 makes a container transparent without
    a dedicated BG_OPA local prop. The Explorer item wrapper gets the same neutral
    treatment. Verified visually at 1000x640 + fullscreen 2240x945: flat table,
    correct ~44px rows, selection highlight + scroll virtualization intact.
123. **El.lazyColumn must Remember its controller (keepAlive refresh bug)**: the
    convenience El.lazyColumn originally did `new LazyListController()` on EVERY
    render. A keepAlive Navigator page is re-rendered on push (hidden) and pop
    (shown); each render built a FRESH controller (window={0,-1}, viewportH=0)
    with a new identityHashCode, so the keyed window-scope unmounted/remounted
    empty. Because the viewport size does not change on hide/show, SIZE_CHANGED
    never re-fires to re-initialize the window -> the list stays BLANK after
    returning from a detail page (the page node is mounted, but zero rows). Fix:
    create the controller via Remember.remember("lazyColumn:"+count+":"+h+":"+over,
    LazyListController::new) so it survives re-renders. Explorer was unaffected
    (it already used a Remember'd controller + bindView). HmiConsole selftest now
    asserts mounted rows > 0 after pop, not just page-node presence.
124. **Structural containers need explicit scroll/padding neutralization**: raw
    LVGL obj defaults (theme padding + SCROLLABLE flag) leak into layout. Three
    fixes: (a) Navigator nav-stack must be scrollable(false).padAll(0).borderWidth(0)
    — default padding offset every page ~18px (white strips top/left) and the
    default SCROLLABLE flag sprang stray horizontal/header scrollbars. (b) A
    vertical LazyList viewport sets scrollMode(LV_DIR_VER=12) (no horizontal
    scrollbar) and scrollOnFocus(false); rows also scrollOnFocus(false) so the
    SDL keypad/encoder indev focusing a row does not scroll-jump the viewport on
    mount (list was landing at Node ~76 instead of 0). (c) A modal overlay must
    be a SIBLING in a stack (detail page = stack[body column, modal]), not a flex
    child of a column (which flows it below the content and clips it); the modal
    stack/scrim/card need padAll(0).borderWidth(0) so the scrim fills the window
    and the card aligns CENTER. Demo containers (title bar, list box, action rows)
    likewise scrollable(false) + neutral bg/border to avoid stray chrome.
125. **Variable-height virtualization via a blocked prefix-sum (Batch 4.1)**: the
    fixed-height MVP maps scrollY->index with O(1) division; variable heights need
    a prefix-sum. Compose/SwiftUI keep an anchor (firstVisibleItemIndex + intra-row
    offset) + a measured cache + an estimate, accepting an approximate scrollbar.
    For data-driven heights (known up front) we instead keep it EXACT with a
    HeightIndex: a blocked prefix-sum (BLOCK=256) storing only per-block totals
    (O(n/256) longs, ~3KB/100k rows), re-querying per-item heights from the
    HeightModel on demand (<=256 linear scan inside the located block). Uniform
    models take an O(1) fast path so fixed-height perf is unchanged. LazyList now
    routes both fixed and variable through HeightModel/HeightIndex; spacers are
    prefixHeight(first) and totalHeight-prefixHeight(last+1). Controller gains
    Compose-style firstVisibleIndex()/firstVisibleItemScrollOffset() + windowRange();
    scrollToIndex uses prefixHeight for an exact pixel target. El.lazyColumn keeps
    its Remember'd controller (lesson 123) for the variable overload too. The
    estimate-and-converge route (unknown heights, measured on layout) is Batch 4.2.
    Gate: HeightIndexTest 5/5 + LazyVariableHeightTest 4/4 + LazyVariableHeightExample
    (5000 rows 30/50/70px, mounted 11/13). Java 330/330.
126. **Charts virtualize in the DATA domain, not the view domain (Batch 4.4)**: a
    list virtualizes by mounting only visible item VIEWS; a chart virtualizes by
    loading/decimating only the visible DATA WINDOW into a fixed-resolution plot.
    Decimator (pure Java, io.lvjb.ui) renders ~O(pixel width) points regardless of
    whether the window spans 100 or 100M samples — the Vico / SwiftUI Charts /
    TradingView pattern. minMax (min/max per bucket, ≤2*buckets pts) preserves
    spikes/transients (industrial default); lttb (exactly buckets pts) preserves
    smooth shape. Each Result keeps sourceIndex per output point so a cursor
    reading maps back to the original sample/timestamp. LVGL SERIES blob caps at
    512 points, so buckets ≤ 256. Real-time trends need NO virtualization (bounded
    ring buffer, periodic refresh). Gate: DecimatorTest 7/7.
127. **TrendApp + chart-pressed cursor bridge (Batch 4.5)**: El.onChartPressed
    sets CHART_PRESSED(151) and routes a sentinel handler bit (1<<20) through
    Host.installHandlers to EventDispatcher.onChart(TYPE_CHART_PRESSED) — kept OUT
    of the LVGL event mask (it is a synthetic chart record, not an LvEventCode).
    payload0 = data-domain point index, payload1 = first-series value. CURSOR
    STICKINESS: LVGL emits the index on PRESSED then -1 on RELEASED; a quick click
    would set-then-clear the readout, so the demo ignores the -1 (release) and keeps
    the last cursor (pan/zoom reset it). Layout lesson: a flex ROW header with a
    flexGrow label ballooned vertically and pushed the chart off-screen; a plain
    label header + explicit control-row height fixed it (mirror the working pane).
    LVGL chart default bg is white — set bgColor dark for a dark theme. Default
    Montserrat lacks ·/◀▶/−/° glyphs (tofu) — use ASCII in demo labels. Gate:
    TrendApp selftest 480x320/640x480/1024x768/1920x1080; Java 337/337; SDL visual
    (realtime stream, historical decimation+spikes, green cursor readout, range query).
128. **Draggable chart cursor + live-follow historical (Batch 4.3 finish)**: LVGL's
    chart computes pressed_point_id ONLY on LV_EVENT_PRESSED (lv_chart.c:935), never
    on PRESSING — so reading it back freezes the cursor at the initial press and a
    drag does nothing. Fix: in chart_pressed_cb, on PRESSED/PRESSING recompute the
    nearest point from the LIVE indev pointer (lv_indev_get_point - coords.x1 -
    pad_left + scroll_left, then the LINE/CURVE formula (x*(cnt-1)+w/2)/w, BAR
    x*cnt/w) using only public API. The cursor now follows a drag; RELEASED still
    emits -1 (demo keeps it sticky). Historical live-follow: a growable buffer +
    histLive State — liveTick appends samples and, while following, slides the window
    to the tail; any pan/zoom/query/cursor interaction pauses following (freezes the
    view, data still accumulates); a Live button resumes. UI scaling: default demo
    1600x900, buttons height 56 / pad 16 / font 20 (valid Montserrat sizes are
    12/14/16/18/20/24/28 — 22/26 throw), chart scrollable(false) so a drag is not
    stolen by scroll takeover. Gate: ctest 3/3 (test_chart_cursor), Java 337/337,
    examples ALL OK; SDL drag verified (cursor tracks pointer to release point).

129. **Cursor style + pixel-drag swipe-to-pan (Batch 4.3 polish)**: (a) LVGL draws the
    chart cursor line + point marker from the LV_PART_CURSOR part styles
    (lv_chart.c draw_cursors: line dsc + rect dsc + point size = part width/2), but
    overrides their COLOUR with cursor->color. So expose CHART_CURSOR_STYLE(159,
    BLOB 28B: line_width/line_opa/dash_width/dash_gap/point_size/point_radius/
    point_opa) writing those part styles via lv_obj_set_style_*; colour stays from
    CHART_CURSOR(156). dash_width 0 = solid. (b) Swipe-to-pan must NOT rely on LVGL's
    velocity-gated LV_EVENT_GESTURE — it needs a fast flick (gesture_min_velocity)
    that synthetic/slow input never reaches, and it fights cursor-drag on the same
    surface. Instead carry the plot-relative PIXEL X in the pressed feedback
    (CHART_PRESSED payload1 = x, replacing the unused series value; dedupe on
    (index,x) so a pan that keeps the same decimated index still emits). Java model
    A: a DRAG always pans by Δwin = -(x-startX)*winSpan/plotWidth (data follows
    finger, stable because it uses the fixed start anchor, not the shifting
    decimated index — no oscillation); a TAP (<8px travel) places/moves the cursor
    on release. An earlier model B grabbed the cursor when a drag started within ±3
    decimated points of it, but that invisible boundary caused mis-operation, so it
    was removed — drag=pan / tap=cursor has no ambiguous zone. Pan pauses live-follow
    and clears the cursor. CRITICAL: winStart must clamp to [0, histSize-winSpan]
    (NOT histSize-1) — otherwise panning to the right edge shrinks the visible
    window (looks like zoom). Panning translates the window; the time width
    (winSpan) is invariant, only +/- zoom changes it. STABLE POINTS (the TradingView /
    SwiftUI Charts / Vico principle: immutable data model + continuous viewport
    transform, never re-sample per frame): render ALWAYS from ONE absolute-grid LOD
    (level-of-detail) decimation, for both normal viewing AND panning. Bucket step =
    ceil(span/(buckets-2)) is fixed by ZOOM; boundaries align to absolute multiples of
    step; the LOD covers [s-span, s+2span] and is rebuilt only when zoom changes or the
    window leaves coverage. Panning just slides a rigid sourceIndex slice
    (Decimator.slice) — no re-sampling, no jump, reversible. CRITICAL: an earlier
    version used window-relative query() for normal render and a separate frozen
    decimation for drag, so the representation SWITCHED at drag onset and the points
    jumped the instant you dragged; unifying them removes that discontinuity. y range
    auto-fits the visible slice normally and is held fixed during a drag (captured at
    onset from the current slice, so no vertical jump either). On RELEASE, bump a
    panRev State the pane reads: dragMode/dragYSet are plain fields, so without a
    State change the chart would not recompose and the y re-fit would be deferred to
    the next drag's onset (the "y jumps at the start of the second drag" bug). Guard the slice to
    1..512 (SERIES cap) or the chart throws. CHART_GESTURE(160)+El.onChartGesture remain as an optional
    flick alternative. Gate: ctest 3/3, Java 337/337, base-only OK, examples ALL OK;
    SDL verified tap-places-cursor / drag-always-pans / rigid translation at span
    20000 AND 1000 + selftest asserts no drag-onset discontinuity.

130. Trend chart axes: independent per-axis Y control, labeled time/value axes,
    dual-unit independent Y axes. (a) PER-AXIS Y: each axis has its OWN auto/fix
    toggle (y1Auto/y1FixLo/y1FixHi for the primary left axis, y2Auto/y2FixLo/y2FixHi
    for the secondary right axis) — "either unified or independent, not one auto and
    one controllable". Switching an axis Auto->Fixed captures THAT axis's current
    visible range (no jump); viewResult honors the primary lock and secondaryRange()
    honors the secondary lock, both held during a pan drag (dragYMin/Max +
    dragY2Min/Max captured at onset) and re-fit on release (panRev bump). Toggling one
    axis must not affect the other. (b) AXIS
    LABELS: LVGL 9.6 charts have NO built-in tick labels (no lv_chart_set_axis_tick),
    so render them as Java-positioned El.label widgets around the chart — left Y =
    primary value+unit, right Y = secondary value+unit, bottom X = timeOf(sample)
    across [winStart, winStart+winSpan]. Use a plain El.box (absolute layout, x/y)
    with the chart inset by leftW/rightW/bottomH; set chart padAll(0) so plot==size
    and label fractions map exactly; pass the inset chartW as the pan plotW. Size X
    labels wide enough for the full "MM-dd HH:mm" string (100px @font14) or minutes
    clip. (c) DUAL-UNIT INDEPENDENT Y: LVGL natively supports a SECONDARY Y axis —
    lv_chart_add_series(color, axis) binds a series to an axis and each series maps
    through its own axis range (chart->ymin[y_axis_sec]). The binding already wires
    this: SERIES v2 carries a per-series axis byte and CHART_AXIS(72) sets a per-axis
    range (mirrored to chart_ent.ymin/ymax[0/1]). To set BOTH axis ranges on one
    chart use the append-only COMMAND path (.command(PropId.CHART_AXIS, blob) twice)
    — El.prop is a Map keyed by propId so two .prop(CHART_AXIS) would collide, but
    Node.command supports repeated propIds in one frame. Keep the two channels
    x-aligned by sampling the secondary at the PRIMARY slice's sourceIndex
    (secondaryValues), so they share decimated x positions with independent Y
    ranges/units (temperature C left, pressure kPa right). Gate: ctest 3/3, Java
    337/337, base-only OK, examples ALL OK; SDL verified two series + left C / right
    kPa labels + full time X labels + cursor readout in both units + Y:Auto/Fix.

131. Two post-upgrade regressions: focus-group test isolation + lazy-scroll commanded
    offset. (a) FOCUS-GROUP ORDER DEPENDENCE: FocusGroupScope.ACTIVE/STACK are global
    static State; provide() pushes on mount and pops via DisposableEffect cleanup on
    UNMOUNT. A test that abandons its Host without dispose() leaves the group mounted,
    leaking ACTIVE into later tests — FocusGroupTest.focusableWithoutScope (asserts
    activeGroup()==0) passed isolated but failed in the full scan after ComposeBatch2Test's
    dialog left group 1 active. Fix: dispose hosts (@AfterEach in FocusGroupTest /
    FrameworkUpgradeTest; host.dispose() at the end of the dialog test) so the cleanups
    run — NOT weakening the assertion. A standalone textField is focusable (ed86293) and
    leaks too if undisposed. (b) LAZY ONE-ROW SCROLL: scrollToIndex computed its relative
    scroll_by delta from ctl.scrollY (async SCROLL feedback). The first scroll after mount
    fires before the viewport SCROLL handler is wired, so scrollY stays 0; the next
    scrollToIndex(5001) deltas from 0 and over-scrolls to the bottom (window jumps to
    [9986,9999]). Fix: track commandedY (the absolute offset last commanded), use it for
    the delta, and resync it from SCROLL events + bindView reset. Gate: Java 359/359,
    base-only OK, examples ALL OK, ctest 3/3.

132. Framework upgrade (07c2c69 + follow-ups): transforms, controlled textField,
    anchored popovers, local pointer, pattern brush, TTF drawText — all within the
    red lines (zero upcalls, append-only wire 161–169, public LVGL API, JNI < 10).
    (a) WIDGET TRANSFORMS: El.translate/translateX/translateY (TRANSLATE_X/Y 161/162,
    visual offset that PRESERVES layout X/Y — Compose offset), El.rotate (163, 0.1-deg
    units), El.scale (164/165, 256=1.0x), El.pivot (166/167). AnimTimeline.fadeSlideY
    targets TRANSLATE_Y, not Y, so a slide does not clobber the layout position.
    (b) CONTROLLED textField: El.textField(State<String>) = textArea().oneLine(true)
    .focusable().onTextChanged(text::set); joins the active focus group (focusDefault
    when none). Two-way sync is C1: native VALUE_CHANGED arrives via pollEvents, Host
    adopts native truth (NativeBridge.getText pull, lv_lock-guarded) BEFORE the user
    callback, and an accepted edit produces ZERO echo UPDATE batch. getText is the 5th
    JNI method (Java→C pull, NOT an upcall); JNI surface target is < 10 (design §3).
    (c) ANCHORED POPOVER / ALIGN_TO: El.alignTo(anchorNode, lvAlign, ofsX, ofsY, clamp)
    emits ALIGN_TO(168) 16B blob; C DEFERS it to the END of lvjb_apply_batch (after all
    nodes are created/positioned) so the anchor exists and is laid out — bounded
    g_pending_align queue. El.popover(open, anchor, align, ofs, onDismiss, content)
    returns null when closed, else a full-screen dismiss scrim + floating card clamped
    to the viewport (Compose Popup / SwiftUI .popover). (d) POINTER_LOCAL(169):
    El.pointerLocal(true) reports PRESSED/PRESSING/RELEASED/CLICKED in widget-local
    coords (Paint canvas hit-testing). (e) DRAW: Brush.pattern(Pattern, scale, fg, bg)
    pattern brush; TextStyle.ttf(sizePx, argb, fontNames...) vs builtin(sizeId, argb);
    DrawScope.drawText/withTransform/withBlendMode stay stateless (emit strokeExt(0)
    to clear dash between strokes). Gate: FrameworkUpgradeTest + Java 359/359,
    base-only OK, examples ALL OK, ctest 3/3.

133. Variable-height ESTIMATED route (Batch 4.2): unknown row heights, measure-and-
    converge (Compose LazyColumn / SwiftUI List), complementing the exact route (4.1).
    HeightModel.estimated(initialEstimate[, contentTypeFn]) selects EstimatedHeightIndex,
    which implements the new HeightMap interface alongside the exact HeightIndex (so
    LazyList / LazyListController work identically for both). Mechanism: a bounded LRU
    LinkedHashMap<index,height> (DEFAULT_CAPACITY 64, O(viewport) memory, NOT O(n)) plus a
    running mean over ALL measurements seeds the estimate for unmeasured rows;
    totalHeight = cachedSum + (count-cached)*estimate; prefixHeight(i) = i*estimate +
    Σ_{cached h<i}(measured[h]-estimate); indexAtOffset ≈ y/estimate refined against cached
    heights. Measurement is PURE JAVA via per-row EventMask.SIZE_CHANGED (no new JNI pull,
    no upcall): LazyList.column attaches a SIZE_CHANGED handler to each estimated row that
    calls recordMeasurement and bumps a measureRev State — a plain-field mutation alone
    would not recompose the spacers (same lesson as TrendApp panRev / lesson 131).
    contentType keeps a per-type running mean (faster convergence) + estimateForType. The
    scrollbar approximates then converges (the accepted Compose/SwiftUI trade-off: no O(n)
    full measurement for a "perfect" scrollbar). Gate: EstimatedHeightIndexTest 6/6 +
    LazyEstimatedHeightTest 4/4 + LazyEstimatedHeightExample (5000 unknown-height rows,
    estimate 30→130 converged, bounded mounted 17/8); Java 369/369, base-only OK,
    examples ALL OK, ctest 3/3.

134. ALIGN_TO popup position must be committed (fix): lv_obj_align_to() only sets
    style_align + pos and marks layout dirty — it does NOT recompute obj->coords.
    apply_align_to_now now calls lv_obj_update_layout(obj) UNCONDITIONALLY after
    lv_obj_align_to so the popup renders beside its anchor, not at the container origin.
    The clamp path already updated layout, but only when clamp != 0; clamp == 0 popups
    were left with stale coords (origin). Symptom in Paint: Blend Mode / dropdown flyouts
    pinned to the top-left instead of the Inspector anchor. NOTE: the first observed
    occurrence was a STALE build/cm-sdl .so predating the batch-end ALIGN_TO deferral
    (2982083) — after a framework pull, rebuild BOTH C trees before judging a positioning
    regression (agent-rules gate). Regression: test_batch.c
    test_align_to_positions_popup_beside_anchor (clamp=0, no extra screen layout pass;
    red without the fix, green with it). Gate: ctest 3/3, Java 369/369, base-only OK,
    examples ALL OK.

135. Paint comprehensive functional test (PaintComprehensiveExample): exercises EVERY
    shape primitive (15 tools: 8 geometry + LINE/POLYLINE/BEZIER/ARC + BRUSH/MARKER + TEXT)
    x 4 FillStyle x 8 PatternType x 4 StrokeStyle x widths x rotation sweep (0/30/45/90/
    135/180/-45 on RECT+STAR) x 7 ZOOM_STEPS x 3 BlendMode x opacity. Two-tier verification:
    (1) draw-list precision — capture the DisplayList the real PaintCanvasView draw lambda
    produces (via the new CanvasEl.drawFunction() accessor + a DrawScope over a
    DisplayList.Builder) and assert cmd_count (wire bytes[2..3]) grows per shape and
    contentHash differs per fill/pattern/stroke/width/rotation/zoom/blend/opacity, proving
    each parameter changes the rendered vector output; (2) native end-to-end — load an
    8-shape matrix via the new PaintStore.loadShapes(List) helper, mount the canvas in a
    Host, render through headless LVGL, assert shapeCount + paint-canvas mounted + no error.
    49 checks; SDL visual-hold mode (-Dpaint.visual.hold) for screenshot inspection.
    Gate: Java 369/369, base-only OK, examples ALL OK (incl. PaintComprehensiveExample),
    ctest 3/3.

136. Paint vector fidelity + correctness (Batch A): (1) TRUE-CURVE ellipse/sector —
    replace the 36/32-gon polygon approximation with native SVG elliptical arcs
    (DrawScope.PathBuilder.arcTo): ellipse = two semicircle arcs, sector = center ->
    arc start -> elliptical arc (largeArc = sweep>180) -> center. Smooth at any zoom,
    far fewer draw commands. Regression: PaintComprehensiveExample Phase 8 asserts
    ellipse/sector cmd_count < 25 (a 36-gon emits 48; red with polygon, green with arcs).
    (2) exportSvg writes under user.home, not java.io.tmpdir (Termux /tmp unwritable).
    (3) BlendMode expanded 3 -> 5 (ADDITIVE/SUBTRACTIVE) mapping to the framework's
    LvVectorBlend (which has 9; Paint still subsets). (4) CJK font subset regenerated
    from full NotoSansSC (variable -> instantiate wght=400 -> subset): 71 -> 3777 glyphs
    (GB2312 level-1 common + demo chars + drawing vocab), ~1.1MB; fixes tofu for 矢量 etc.
    Removed dead buildEllipsePoly/buildSectorPoly/buildCirclePoly. Gate: Java 369/369,
    base-only OK, examples ALL OK (51 checks), ctest 3/3.

137. Paint stroke cap/join + gradient direction selectable (Batch B): ShapeItem gains
    immutable cap (Stroke.Cap), join (Stroke.Join), gradientDeg (NaN = auto bbox diagonal)
    via a 26-arg canonical constructor (the 23-arg one delegates with ROUND/ROUND/NaN, so
    all existing factories/presets keep working). ALL copy methods (translated/resized/
    withNodeMoved/withArcAngles/withRotation/withStyle) propagate the three fields, plus new
    withCapJoin/withGradientDeg. makeStroke uses s.cap/s.join (was hardcoded ROUND); makeFill
    rotates the linear gradient by gradientDeg. UiState + Builder + syncFromDoc carry
    strokeCap/strokeJoin/gradientDeg; new Store commands selectStrokeCap/selectStrokeJoin/
    adjustGradientDeg apply to the selected shape; buildShape + nodePath apply them to new
    shapes. Inspector: a Cap/Join cycling row (Stroke) + a Gradient Angle stepper (Fill,
    shown for GRADIENT). Regression: PaintComprehensiveExample Phases 9-11 (cap/join hashes
    differ — red with hardcoded ROUND; gradient 0/45/90/135 differ; cap/join/gradient survive
    translate/rotate/resize). Gate: Java 369/369, base-only OK, examples ALL OK (57 checks),
    ctest 3/3.

138. DrawScope vector primitives — Compose parity (framework, Java-only): fillOval/
    drawOval (true ellipse via two arcTo, no polygon facets), drawPoints (filled dots
    from interleaved xy), and Brush.sweep + fillSweep (conical gradient). LVGL 9.6's
    VECTOR API exposes only linear/radial gradients (lv_vector_gradient_style_t has no
    CONICAL; the conical lv_grad_dsc_t is widget-rect-only), so fillSweep approximates a
    conical ramp as a fan of 72 solid-color pie wedges sampling the stops (sampleStops
    lerps ARGB by frac 0..255). paint() rejects a Sweep brush with guidance to fillSweep.
    No C/wire change (Public-API-Only preserved). Test: DrawScopePrimitivesTest (8 cases:
    oval arcs > rect, points scale, sweep wedge fan, stop sampling endpoints/midpoint/
    clamp, sweep validation). Gate: Java 377/377, base-only OK, examples ALL OK, ctest 3/3.

139. Paint sweep (conical) fill expansion — Fluent UI + animation-test root cause:
    PaintModel.FillStyle gains SWEEP; renderShape draws a central fillSweepForShape
    (circle = pie fan, ellipse = fan scaled about center via TransformScope.scale(sx,sy,
    px,py), other shapes = fan clipped to bbox) then the per-tool path adds only stroke
    (makeFill returns null for SWEEP). Inspector follows the existing Fluent style: the
    segmented Fill control auto-gains a 5th "Sweep" segment (iterates FillStyle.values());
    the angle stepper shows for GRADIENT ("Gradient Angle") or SWEEP ("Sweep Angle"),
    reusing adjustGradientDeg as the conical start angle. Verified visually: vivid
    red->blue / green->yellow / purple->cyan conical fills on circle/rect/ellipse (color
    wheel about center). Regression: PaintComprehensiveExample Phase 12 (sweep wedge fan
    cmds>100, sweep != solid, start angles 0/90/180 differ; red with fillSweepForShape
    disabled). ALSO fixed a systemic flaky-animation ROOT CAUSE: TransitionExample.run()
    and SmartHomeApp's exit-fade wait busy-spun pump.tick() with NO sleep, starving the
    native lv_tick/animation timer thread and losing ANIM_READY/ANIM_CANCEL events. Fix:
    Thread.sleep(2) between ticks yields CPU; SmartHomeApp additionally re-arms the exit
    navigation up to 4x under heavy sequential CI load (assertion unchanged — not masking).
    Both 10/10 isolated + full gate stable across repeated runs. Gate: Java 377/377,
    base-only OK, ALL EXAMPLES OK (61 checks), ctest 3/3.

140. Framework layer group-opacity (clip-region alpha) — batch 1 of Paint layers:
    CLIP_BEGIN DL op gains an alpha i32 (cmd->i[1], default 255); DisplayList.clipBegin
    gains a 6-arg overload (5-arg delegates alpha=255, backward compatible). C clip_region
    forces the offscreen SLOW path when alpha<255 (fast = radius<=0 && alpha>=255) and
    blends the flattened sub-layer back at blend.opa=alpha (was hardcoded LV_OPA_COVER).
    Semantics: the group flattens to ONE image THEN applies opacity (correct group-opacity,
    not per-op alpha — overlapping opaque ops inside a translucent layer don't double-blend).
    Java DrawScope.withLayer(alpha,[blend,]x,y,w,h,body) wraps clipBegin(alpha)+body+clipEnd,
    exception-safe; callers pass the content BBOX (not the whole canvas) to keep the
    offscreen ARGB8888 buffer small (perf: full-canvas layer ~2.3MB/frame; bbox-bounded
    sparse layers far cheaper; opaque layers stay zero-copy fast path; static scenes pay
    only on edit frames). C test test_clip_layer_alpha pins: alpha255 fast (0 layer tasks),
    alpha128 ~50% mix, GROUP-OPACITY overlap (green-then-alpha not green-over-red), alpha0
    invisible; RED by ignoring alpha in fast eligibility (4 pixel FAILURES). Java tests:
    clipLayerAlphaEncoding + withLayer{EmitsClipWithAlpha,ClosesOnThrow,AlphaChangesOutput}.
    Continued flaky-animation hygiene (lesson 139 root cause): Win11SettingsApp exit-fade
    wait + TransitionExample row1 busy-spun / lost ANIM_READY under heavy CI load; added
    Thread.sleep(2) + re-arm retry (assertions unchanged — not masking). Gate: Java 381/381,
    base-only OK, ALL EXAMPLES OK, ctest 3/3.

141. Paint layers — model + Fluent panel + grouped rendering (batch 2 of layers):
    PaintModel.Layer (id/name/visible/opacityPct/blendMode, immutable with* copies);
    ShapeItem gains layerId (27th canonical param, 23/26-arg delegates default 0; ALL copy
    methods propagate it; withLayer copy). DrawingDoc gains ordered layers (bottom-to-top,
    never empty — base layer always present) + activeLayerId, propagated through every copy
    method; layer ops addLayer/selectLayer/updateLayer/moveLayer/removeLayer (orphans reassigned
    to base)/moveShapeToLayer/layerById. PaintStore.UiState mirrors layers+activeLayerId;
    commands add/select/delete/toggleVisible/setOpacity/move/moveSelectedToLayer/rename;
    buildShape stamps new shapes with the active layer; loadDoc test entry. PaintCanvasView
    renders shapes grouped by layer bottom-to-top: each visible layer wraps its shapes in
    DrawScope.withLayer(alpha,blend,bbox) where bbox = union of rotation-safe shape bounds
    (center ± half-diagonal) clamped to canvas — NOT the whole canvas (perf); opaque normal
    layers skip the offscreen path (zero-copy). Fluent Layers section in the Inspector
    (layer cards: eye visibility, active accent border+check, up/down reorder, trash,
    'Move here', Opacity stepper; '+' add in header; new IC_EYE/EYE_OFF/UP/DOWN/LAYERS
    FontAwesome glyphs). Regression: PaintComprehensiveExample Phase 13 (layerId survives
    translate/rotate/resize; 2-layer translucent doc differs + adds clip cmds; visibility,
    opacity 30/60/100, reorder all change output; removeLayer reassigns orphans) — RED by
    forcing alpha=255. 71 checks. GUI verified: Fluent panel renders, addLayer adds active
    Layer 2, gallery loads. Gate: Java 381/381, base-only OK, ALL EXAMPLES OK, ctest 3/3.

142. RichEdit B1 — editable rich-text extending native spangroup (code-editor foundation):
    Plan A (docs/plan-richedit.md): Java owns editor logic; C provides per-span styled display.
    KEY DECISION: true C struct subclassing needs lv_obj_class_private.h, which the binding's
    public-API-only red line forbids ("No *_private.h includes anywhere"). So RichEdit is a T1
    wrap, NOT a struct subclass: lv_spangroup_create + instance lv_obj_add_event_cb (LV_EVENT_DELETE
    cleanup) + a small side table (g_re[16]) for per-obj family + acquired-font refs. Functionally
    "inherits the native span", zero LVGL source edits, zero private headers. instance_size=0 would
    inherit spangroup's; event_cb=NULL inherits spangroup draw — but the wrap avoids needing either.
    Wire: RichEdit refactored IN PLACE onto the existing SPAN widget (30) + SPANS prop (85)
    (user directive: the old color-only span was unused, so NO V2 parallel kept). SPANS blob =
    ver|pad|count u16|count*(argb u32|fontSize u16|flags u16|len u16|utf8); flags bit0=bold
    bit1=italic bit2=underline. FONT_FAMILY=175 (STR, default "mono", genuinely new). C vt_span
    repointed to lvjb_vt_richedit; old span_set/lvjb_display_spans removed. Display.spans upgraded
    to (texts,argbs,sizes,flags); El.richEdit()→SPAN.wire, El.spans(). C lvjb_richedit.c: replace =
    release old fonts + delete spans + add span +
    set_text + style text_color/opa/font/decor; font via lvjb_fonts_acquire_family — prefer registered
    real variant ("<base>-bold/-italic/-bolditalic"), else base + FreeType style synthesis; fonts
    ref-counted, released on replace/delete. Built-in default font: Maple Mono v7.9 (Regular/Bold/
    Italic/BoldItalic TTFs in assets/fonts, downloaded from subframe7536/maple-font); app-replaceable
    via FontRegistry.register. LVGL 9.6: lv_spangroup_set_mode deprecated → width controls wrapping;
    style getters are lv_style_get_prop (union .color/.ptr), NOT lv_style_get_text_*; lv_color_t
    {blue,green,red}. Java: WidgetType/PropId/Display.spansV2/El.richEdit().spansV2().fontFamily().
    Test: C test_richedit_spans_v2 (span count/text/color, font line_height, bold glyph box differs
    from regular via lv_font_get_glyph_dsc, pixel presence of each color, replace/delete lifecycle);
    RED by forcing white text (4 FAILURES). PITFALL found: manual batch i32 values >255 must be
    encoded little-endian across bytes (b[o++]=280 truncates to 24! width collapsed → only span 0
    laid out); font manager does NOT cache single-name fonts (pointers differ per acquire, so
    pointer-inequality is a weak bold check — use glyph box). Java tests updated (spansBytes new
    format + richEditWireRefactoredInPlace). RichEditShowcase example (Maple Mono syntax-highlight
    snippet) + visual hold; screenshot verified monospace + per-span color/bold/italic, no tofu
    (re-verified after the in-place refactor). Gate: Java 382/382, base-only OK, ALL EXAMPLES OK, ctest 3/3.

143. RichEdit B2 — incremental span editing (no full rebuild): SPAN_SET_AT(176) BLOB
    index u16|argb u32|fontSize u16|flags u16|len u16|utf8 replaces the span at index in place
    (index==count appends; index>count is a no-op); SPAN_DELETE_AT(177) I32 index deletes + shifts.
    KEY: font tracking refactored from a flat append-list to a PARALLEL array fonts[i] per span i
    (NULL if no font), invariant nfonts==span_count. re_style_span() helper sets color/opa/decor +
    acquires font into fonts[index]; replace releases fonts[index] before re-acquire; delete releases
    + shifts the array down + NULLs the stale tail. re_release_fonts now NULL-safe (parallel array
    has NULL holes). Decor reset to NONE when underline flag cleared (else stale underline persists
    on replace). Out-of-range ops return false from set_prop → core log-and-skip (apply==0, forward
    compat) with NO effect; assert count/text unchanged, NOT apply!=0 (only PROP_STYLES fails the
    batch on rejection). Java Display.spanAt(index,argb,size,flags,text) + El.spanAt()/spanDeleteAt().
    C test_richedit_incremental (replace/append/delete/shift/no-op + per-span color/font); RED by
    forcing SET_AT to always append (count/text FAILURES). Java +3 (spanAtBytes/RejectBadIndex/
    incrementalSpanWireAppended). RichEditShowcase extended with an incremental phase. PITFALL
    (recurred from B1): after restoring a TEMP-RED fix, rebuild BOTH build/cm AND build/cm-sdl before
    the final gate — rebuilding only cm-sdl leaves build/cm/test_bridge stale (red binary) and ctest
    fails spuriously. Gate: Java 385/385, base-only OK, ALL EXAMPLES OK, ctest 3/3.

144. RichEdit B3 — physical-keyboard input surface (KEY events): the generic KEY path
    ALREADY existed (EventMask bit5 → LV_EVENT_KEY trampoline → payload0 = lv_indev_get_key;
    El.onKey(IntHandler); focus groups FOCUS_GROUP/DEFAULT/REQUEST=153/154/155; KeyCode mirrors
    lv_key_t; SDL port has lv_sdl_keyboard_create). B3's NEW work: (1) richedit_create adds
    LV_OBJ_FLAG_CLICK_FOCUSABLE so the RichEdit is a click-to-focus input target; (2) C
    test_richedit_key proves a focused RichEdit in a default group receives KEY from a synthetic
    KEYPAD indev (printable 'A'/BACKSPACE/ENTER/LEFT all deliver; RED by zeroing payload0).
    LVGL indev_keypad_proc sends printable+BACKSPACE+ENTER+navigation via lv_group_send_data →
    LV_EVENT_KEY to the focused obj; only NEXT/PREV(Tab) move focus instead. Modifiers(ctrl/alt)+
    IME are OUT OF SCOPE (LVGL keypad is navigation-oriented; deferred). (3) Java
    RichEditInputExample: Host + El.richEdit().focusable().onKey() + State<String> buffer;
    printable appends, BACKSPACE deletes, ENTER newline; synthetic KEY records through the Host
    drive the edit loop headlessly. BUG FOUND+FIXED: host.frame(KEY) returns a diff that MUST be
    submitted — ignoring it advances the Host shadow state so C never gets the SPANS update
    (body stayed blank though the Java buffer assertion passed). Fix: submit every frame diff;
    added a headless assertion that an edit frame emits a non-null diff. Visual: synthetic edit
    renders green 'H' (Maple Mono). PHYSICAL-KEYBOARD VISUAL LIMITATION: xdotool synthetic X11
    keys do NOT reach SDL under termux-x11 (neither SDL_KEYDOWN nor SDL_TEXTINPUT) — printable
    chars need SDL_TEXTINPUT (real hardware), and even control keys via xdotool didn't register.
    This is an environment/synthetic-input limitation, NOT a framework defect: the KEY path is
    proven by the synthetic-indev C test + the Host edit loop; a real keyboard flows through
    lv_sdl_keyboard_handler. Also: killing a background bash wrapper ORPHANS the java child —
    kill the actual java pid (two same-named SDL windows confused screenshots). Gate: Java 385/385,
    base-only OK, ALL EXAMPLES OK, ctest 3/3.

145. RichEdit B4 — cursor/selection overlay + Java EditorModel (PERFORMANCE-focused):
    Architecture: Java owns editor STATE (EditorModel T2: line buffer/cursor/selection/undo/
    tokenizer); C draws the caret/selection overlay from real font metrics. New props (append-only
    >177): CURSOR_POS=178 (BLOB 8B line|col|flags bit0=visible|fontSize), SELECTION_RECTS=179
    (BLOB count|count*(line|c0|c1)). C lvjb_richedit.c: re_state gains cursor/selection/metric_font;
    a LV_EVENT_DRAW_POST cb (re_draw_cb) draws selection rects (bg 0x45475A@60) + a 2px caret
    (0xA6E3A1) using lv_font_get_glyph_dsc('M').adv_w + font->line_height + content coords - scroll,
    clipped to the content box (re_clip). Metric font cached per (family,size), released on DELETE.
    KEY PERFORMANCE WIN: a cursor move emits ONLY CURSOR_POS (8B) + lv_obj_invalidate — NO SPANS
    rebuild (no span reconstruction, no per-span font acquire). Selection emits only SELECTION_RECTS.
    C test_richedit_cursor: caret green present(visible)/absent(hidden), selection highlights an
    empty region, span count UNCHANGED after cursor/selection ops; RED by disabling caret draw.
    Java EditorModel (io.lvjb.ui): ArrayList<StringBuilder> lines, delta moveCursor, selectionRects,
    coalesced snapshot undo/redo, per-line tokenizer with CONTENT-CACHED tokens (unchanged lines are
    cache hits even after index shifts; tokenizeCalls counter proves only the edited line re-tokenizes).
    Display.cursorPos/selectionRects + El.cursorPos/selectionRects. CodeEditorExample asserts the
    perf contract headlessly (cursor-move diff contains CURSOR_POS but NOT SPANS) + edit/undo/selection;
    SDL visual verified (syntax highlight + caret + selection band + Undo, no tofu).
    GOTCHA: EditorModel is a plain mutable object, NOT a State — mutating it does NOT mark the Host
    renderDirty, so the render lambda won't re-run. Fix: a State<Integer> revision bumped after each
    edit; the render lambda reads rev.get() to subscribe. (DeclarativeCounterExample works because
    count IS a State.) Also moveCursor is DELTA-based (arrow keys), not absolute — tests must use
    deltas. Undo is coalesced line-list snapshots (simple/correct; the render+tokenize hot paths are
    where incrementalism matters). Gate: Java 395/395, base-only OK, ALL EXAMPLES OK, ctest 3/3.

146. RichEdit B5 — virtualized scrolling line-numbered editor (CodeEditorDemo):
    PERFORMANCE: only the VISIBLE window of lines is rendered into the spangroup — a
    279-line file renders ~22 lines (same cost as a screenful). Java RichEditView (T2)
    computes the window from scrollLine + lineHeight; scrolling re-renders the window;
    cursor/selection are sent as window-RELATIVE line indices (C draws from metrics);
    a line-number gutter shows visible line numbers; auto-scroll keeps the cursor visible
    (scrollToCursor). FONT_METRICS pull (prop 180, I32 fontSize) -> C emits REC_FONT_METRICS
    (record_type 11, payload0=advance, payload1=line_height, code=size) so Java gets the
    monospace grid (FontMetrics.fromRecords). C test_richedit_metrics: pull returns
    advance>0 + line_height>=size; RED by skipping the emit. Java +5 RichEditViewTest
    (visibleCount/clampScroll/scrollToCursor/FontMetrics decode). CodeEditorDemo:
    -Dcodeeditor.width/height (default 960x640), 279-line sample, keys arrows/HOME/END/
    type/backspace/enter, PgUp/PgDn/Undo/Redo buttons; headless asserts metrics pull +
    virtualization (window<lineCount) + END/HOME auto-scroll + edit.
    GOTCHAS: (1) lvjb_bridge_poll_events returns RECORD COUNT (not bytes) — iterate
    k<n at k*LVJB_EVENT_SIZE(32); the metrics test first failed treating it as bytes.
    (2) The metrics record is consumed by whichever pump reads it first — do NOT pre-pump
    before pollMetrics or the record is lost (demo first failed: pull null). (3) visibleCount
    guards lineHeight<=0 -> 1. (4) RichEditView must add .focusable()+onKey or KEY never
    dispatches. (5) plain EditorModel still needs the revision State to re-render (B4).
    Gate: Java 400/400, base-only OK, ALL EXAMPLES OK, ctest 3/3.

147. RichEdit B5 FIX — native scroll (wheel/drag/scrollbar), user-reported: B5's first
    version was Java-driven scrollLine re-render only; the spangroup content was just the
    visible window (no overflow) so LVGL native scroll had nothing to scroll and wheel/drag
    did nothing (only the PgUp/PgDn buttons, which set scrollLine, worked). FIX mirrors the
    proven LazyList pattern: RichEditView now renders a natively-scrollable viewport
    (El.column scrollable(true).scrollMode(DIR_VER=12).scrollOnFocus(false)) over a content
    column = topSpacer(first*lh) + visible RichEdit + bottomSpacer((lineCount-last)*lh), so
    total content height = full document -> LVGL wheel/drag/scrollbar/inertia work. SCROLL
    feedback (El.onValue(EventMask.SCROLL,(sx,sy)->...)) derives scrollLine = round(sy/lh),
    re-rendering only when a line boundary is crossed. New RichEditController (mirrors
    LazyListController): captures viewport via El.ref, tracks commandedY, scrollToLine/
    scrollByLines issue a relative SCROLL_TO command (12B blob x|y|flags, positive y=scroll
    up) so buttons/auto-scroll position the native scrollbar too. Cursor stays window-
    relative (the RichEdit itself doesn't scroll; the viewport does). Verified live 1280x800:
    PgDn -> top 28 (thumb moves), drag content up -> top 35 (native scroll + SCROLL sync).
    xdotool synthetic WHEEL doesn't reach SDL under termux-x11 (like keyboard) but drag
    confirms native scroll works for real input. No C/wire change (SCROLL/SCROLL_TO existed).
    Gate: Java 400/400, base-only OK, ALL EXAMPLES OK, ctest 3/3.

148. RichEdit B5 FIX — edge flicker (user-reported: top/bottom edges flicker while scrolling).
    Root cause: the virtualized window snaps to line boundaries (scrollLine = round(sy/lh))
    but native scroll is CONTINUOUS, so the partial line at the viewport's top/bottom edge
    fell in the blank spacer region (not rendered) -> blank strips flickering as scroll
    crossed line boundaries. FIX: overscan — render 2 extra lines above AND below the
    snapped window (renderFirst = max(0, first-2), renderLast = min(lineCount, last+2));
    topSpacer = renderFirst*lh, bottomSpacer = (lineCount-renderLast)*lh, RichEdit height =
    renderCount*lh; cursor/selection are relative to renderFirst (not first). The gutter
    still shows the snapped visible window [first,last). Verified live: deep-scroll top edge
    shows a rendered partial '}' (text present, clipped by border), bottom edge a rendered
    line — no blank strips. Java-only (RichEditView), no C/wire change. Gate: Java 400/400,
    base-only OK, ALL EXAMPLES OK, ctest 3/3.

149. RichEdit B5 FIX — fast-scroll flicker + a real C bug. Overscan (148) still flickered on
    FAST flings: virtualization re-renders the window ASYNC via the frame pump, so native
    scroll outruns the rendered window -> blank areas. Robust fix: render the FULL document
    in the RichEdit and let IT scroll natively; span content is static during scroll so there
    is NO Java re-render on scroll (pure LVGL bit-blit, like IntelliJ's copyArea) -> never
    flickers. Cursor/selection switched to ABSOLUTE line indices (C subtracts the RichEdit's
    own scroll_y; off-screen rects clipped). This exposed a latent C bug: re_release_fonts
    looped i<nfonts over a FIXED fonts[256] array, but nfonts==span count; a full doc (>256
    spans) read/wrote out of bounds -> SEGFAULT on replace/delete. Fix: fonts[] is now a
    dynamic realloc'd array (re_ensure_font_cap grows to span count; release frees it).
    Regression test_richedit_many_spans (300 spans apply/replace/delete). Note: test helper
    blob_update() truncates blobs to 512B — use big_blob_update() for large SPANS. Gate:
    Java 400, ctest 3/3, demo headless OK (was segfault before the C fix).

150. RichEdit B5 — hybrid lazy loading for huge files (user: full render needs lazy load for
    very large files; compare IntelliJ IDEA). RichEditView now: lineCount <= FULL_RENDER_MAX
    (1500) -> full render (smooth, lesson 149); above -> LAZY virtualization (viewport +
    topSpacer + visible-window RichEdit + bottomSpacer, overscan=max(vc,8), cursor window-
    relative) so memory/layout stay bounded regardless of file size. Contract test
    hybridFullVsLazyVirtualization inspects the El tree: small doc renders all lines; 2000-line
    doc renders a bounded window (3-child content = spacers+re). IntelliJ parallels: viewport
    painting (only visible lines, synchronous in paint), copyArea bit-blit on scroll + repaint
    only the exposed strip (== our static-content native scroll), restartable single-int-state
    lexer relexing only changed regions (== our per-line tokenizer cache, though ours is
    per-line not offset-checkpointed), ImmutableText rope + LineSet offset index for O(log n)
    edits, and large-file degradation (drop heavy PSI analysis above a size threshold == our
    FULL_RENDER_MAX split). Key difference: IntelliJ renders synchronously in the EDT paint
    coupled to scroll; our Java->C diff is async, so huge-file virtualization trades some
    smoothness for bounded memory. Gate: Java 401, base-only OK, ALL EXAMPLES OK, ctest 3/3.

151. RichEdit B5 FIX — full-render mode didn't scroll (user: content stuck again). Making the
    spangroup ITSELF the scroll obj with a fixed height=viewportH does NOT scroll its content
    (LVGL spangroup height behaviour). Fix: wrap the full-height RichEdit (height=lineCount*lh,
    static, NOT self-scrollable) inside a natively-scrollable viewport column (the proven
    LazyList pattern); the viewport scrolls over the full-height content. Content stays static
    during scroll -> still no flicker (lesson 149 preserved). Cursor absolute (C uses the
    RichEdit's own scroll_y=0; the viewport positions it). Both hybrid modes now use a viewport
    as the scroll obj (full: viewport>re; lazy: viewport>content>[spacer,re,spacer]). Demo/test
    node navigation updated to editor.children[1].children[0]. Verified live: drag -> top 12,
    thumb moves. Gate: Java 401, ALL EXAMPLES OK, ctest 3/3.

152. RichEdit B5 FIX — the flicker was a BACKGROUND white->dark flash, not text lag (user
    clarified: text appearing late is fine). Root cause: the default LVGL theme is LIGHT, and
    the virtualized spacers/content column had NO bgColor -> theme-white showed during
    re-render/scroll before dark styles applied. Fix: (1) demo sets a DARK theme via
    store.setTheme(primary, secondary, true, fontSize) so screen/default backgrounds are dark;
    (2) explicit dark bgColor on topSpacer/bottomSpacer/content column. Also made the demo
    node navigation mode-aware (full: viewport>re; virtualized: viewport>content>[spacer,re,
    spacer]) and added -Dcodeeditor.lines=N to exercise huge files. Verified live 3000-line
    virtualized file: aggressive flings (top 15/18/79) uniformly dark, NO white flash, no blank
    text-lag. Gate: Java 401, ALL EXAMPLES OK, ctest 3/3.

153. RichEdit B5 — pointer interaction: tap places cursor, long-press+drag selects (user:
    cursor didn't follow touch, no selection). The framework already forwards pointer coords
    (PRESSED/PRESSING/CLICKED payload0/1 = pointer minus obj top-left, local_coords). Added:
    EditorModel.setCursor(line,col,extend) absolute placement (anchor-based selection);
    RichEditView.pointerToPosition(ctl,m,viewportH,x,y) -> {line,col} (renderFirst + y/lh,
    round(x/advance), clamped); RichEditController.advance + selecting State + onTap/
    onLongPress/onPressing/onReleased PointHandlers. render attaches CLICKED/LONG_PRESSED/
    PRESSING/RELEASED to the RichEdit and sets viewport.scrollable(!selecting) so a selection
    drag doesn't scroll. Demo wires: tap=collapse+place; long-press=anchor+selecting=true;
    pressing=extend; released=selecting=false. Normal drag still scrolls (selecting=false).
    Tests: setCursorAbsoluteAndSelection, pointerToPositionFullMode; demo synthesizes CLICKED
    (tap 3,5) + LONG_PRESSED/PRESSING (selection) headless. Verified live: tap -> caret at
    Ln8/Col17; long-press drag -> selection band behind 'private int count = 0;'. Gate: Java
    403, ALL EXAMPLES OK, base-only OK, ctest 3/3.

154. RichEdit B5 — tap-after-scroll landed on the wrong line (user). Root cause: the RichEdit
    El never set pointerLocal(true), so POINTER_LOCAL(169) was absent and the C trampoline
    reported ABSOLUTE screen pointer coords (local_coords=0). pointerToPosition then computed
    line = absolute_y/lineHeight, ignoring both the widget origin and the scroll offset — taps
    after scrolling landed ~scrollLine lines too high (and on blank lines col clamped to 0,
    masking the x error). Fix: add .pointerLocal(true) to the RichEdit El so payload = pointer
    minus obj->coords (which reflect ancestor scroll); the existing renderFirst + y/lh math is
    then correct in both full and virtualized modes. Verified live: scroll to top15, tap near
    viewport top -> Ln17 (=top+2). Regression: assert POINTER_LOCAL==1 on the rendered RichEdit
    (full + virtualized) + pointerToPositionVirtualizedScrolled (renderFirst offset).
    WORKFLOW LESSON (costly): tools/run-examples.sh only RUNS examples — it does NOT compile.
    tools/run-java-tests.sh is what compiles main->build/classes, examples->build/example-classes,
    demos, tests. Editing Java then running only run-examples.sh executes STALE classes; the
    pointerLocal fix appeared to "not work" purely because it was never compiled. Always run
    run-java-tests.sh after Java edits before visual verification. Gate: Java 404, ALL EXAMPLES
    OK, base-only OK, ctest 3/3.

155. RichEdit B6 — native virtual keyboard (方案 B) + read-only mode + optional keyboard.
    User chose LVGL's built-in lv_keyboard over a hand-built Java key grid. Implementation
    (public-API-only, NO LVGL source edits, zero C->Java upcall): lvjb_widgets.c attaches an
    EXTRA event cb (kb_route_cb) beside lv_keyboard's default cb; on LV_EVENT_VALUE_CHANGED it
    reads lv_keyboard_get_selected_button + get_button_text, maps to a key code (printable->ASCII,
    LV_SYMBOL_BACKSPACE->8, NEW_LINE/Enter->10, LEFT/RIGHT->20/19, CLOSE/KEYBOARD/OK->27 ESC,
    space->32; mode buttons "abc"/"ABC"/"1#" skipped) and emits LVJB_REC_INPUT/LV_EVENT_KEY to the
    KB_TARGET(181) editor node via lvjb_bridge_emit_event. The default cb keeps native layer
    switching (lower/upper/special) because it switches mode BEFORE its `if(ta==NULL) return;`,
    so NO textarea is required. Java VirtualKeyboard is a thin El.keyboard() wrapper (visible +
    mode States); El.kbTarget/kbMode helpers; EditorModel.setReadOnly blocks insert/delete/newline/
    deleteSelection but allows navigation; demo has Kbd (optional show/hide) + Read-only/Edit
    toggles, ESC hides the tray.
    CRITICAL rendering lesson: a keyboard placed as an absolute x/y child renders an EMPTY panel
    (buttonmatrix not laid out). It MUST be .floating(true).align(LvAlign.BOTTOM_MID) — the proven
    WidgetsDemo configuration — to draw its keys. Also give it .fontSize(16) (Montserrat 14 is not
    built; 16 is) so the internal buttons inherit a valid text font. Verified live: native QWERTY
    renders 4 rows centered; clicking q/w advanced Col 3->5; Read-only kept Col 5 + showed
    READ-ONLY. C test_keyboard_routing asserts q/space/backspace->KEY, ABC switches layer with no
    KEY, upper Q->'Q'. Gate: ctest 3/3, Java 409, ALL EXAMPLES OK, base-only OK.

156. Framework/app extraction + VSCode code-editor demo (5-language highlighting).
    Review found the generic editor polluted with app domain logic: EditorModel baked a
    hardcoded Java tokenizer (KEYWORDS/TYPES/Catppuccin colors) into io.lvjb.ui, and
    RichEditView hardcoded the dark palette. Extraction (Plan A):
    - New io.lvjb.ui.SyntaxHighlighter interface (per-line, stateless: List<Span>
      highlight(String)); EditorModel is now language-agnostic — it takes a highlighter
      (default SyntaxHighlighter.PLAIN = one neutral span) and keeps only buffer/cursor/
      selection/undo/readOnly + the content-cached lineSpans. of(src) -> plain;
      of(src, highlighter) -> colored.
    - RichEditView colors moved to RichEditController palette fields (bg/gutterBg/text/
      gutterText, defaults preserve the old look); added ctl.editorNode captured via
      El.ref so hosts get the display node WITHOUT fragile children().get(n) navigation.
    - New io.lvjb.syntax library (domain, built ON the interface): DarkPlus palette
      (VSCode Dark+), KeywordHighlighter base (comments/strings/numbers/keywords/
      preproc/$vars/@decorators) + JavaHighlighter, CppHighlighter (# preproc), ShellHighlighter
      (# comments, $vars), PythonHighlighter (# comments, @decorators), HtmlHighlighter
      (tags/attrs/strings/comments). Per-line stateless: multi-line block comments color
      only within their opening line (documented limitation).
    - New demo io.lvjb.demo.editor.CodeEditorApp: VSCode layout (title bar / activity bar /
      explorer side bar / tab bar / RichEdit / blue status bar), one sample file per
      language, click-to-switch swaps buffer + highlighter, optional native keyboard +
      read-only toggles in the status bar. DEMO_SELFTEST exercises all 5 highlighters,
      file switch, edit, read-only, keyboard show/ESC-hide.
    Lessons: label fontSize must be a BUILT-IN Montserrat size (12/16/18/20/24/28; 14 is
    unbuilt) or lvjb_style_text throws "font size N"; arbitrary px needs a TTF fontFamily.
    Chrome glyphs must be ASCII/Font-Awesome — em-dash/middot/triangle render as tofu in
    Montserrat. Gate: Java 416 (410 + 6 highlighter contracts), ALL EXAMPLES OK (incl.
    CodeEditorApp selftest), base-only OK, ctest 3/3 (no C change). Verified live: VSCode
    layout, Java + Python highlighting, file switch, native keyboard, clean ASCII glyphs.

157. VSCode chrome fidelity pass on CodeEditorApp (user: "界面还是有点和VSCode不一致").
    Rebuilt the chrome to match real VSCode Dark+, region by region:
    - FontAwesome icons: register "fa" -> assets/fonts/fa-solid-900.ttf; icon labels use
      El.font(FontSpec.of("fa", px, FontSpec.NORMAL)) (arbitrary px via the font manager).
      Activity bar (files/search/git/run/ext), file rows, tab file icon + close x, status
      branch/error/warning, title window controls all render as real glyphs (no tofu).
    - Activity bar: active item = bright icon + a 2px white LEFT indicator line, NO filled
      background; each icon sits in a 48x48 cell top-aligned.
    - Tab bar: bar bg #252526; active tab #1E1E1E with a 2px blue (#007ACC) TOP border line,
      file icon + filename + close x (language moved to the status bar).
    - Status bar: LEFT = git branch + error/warning counts; RIGHT = Ln/Col, Spaces, UTF-8,
      language (+ the demo's Keyboard / Read-only toggles). Matches VSCode left/right split.
    - Title bar: menu items left (File Edit Selection View Go Run Terminal Help), centered
      "file - workspace - Visual Studio Code" title, window controls (min/max/close) right.
    - Side bar: EXPLORER header + ellipsis overflow, collapsible LVJB-EDITOR section with
      chevron, file rows with icons + selected-row highlight.
    CRITICAL align lesson: El.align -> lv_obj_set_align is relative to the PARENT, and x/y
    are OFFSETS from that aligned position. So align(CENTER)+x(W-90) centers in the parent
    THEN shifts by W-90 (off-screen); align(CENTER)+y(i*48) stacks icons around the vertical
    middle. To center a glyph in a cell, wrap it in a positioned box (default TOP_LEFT + x/y)
    and align(CENTER) the child WITHIN that box. For absolute placement use default TOP_LEFT
    + x/y; to vertical-center in a bar use align(LEFT_MID) + x offset. Gate: Java 416,
    ALL EXAMPLES OK (CodeEditorApp selftest), base-only OK, ctest 3/3 (no C change).

158. CodeEditorApp rebuilt as a pure MVI app + multi-document + functional menus/buttons
    (user: "菜单和按钮都没实现…编辑窗口需要多文档…设计模式遵循MVI"). Follows
    docs/ui-architecture-guideline.md (UDF/MVI, Rules 1–6), mirroring the Schneider
    ConfigStore/ConfigState/ConfigIntent trio:
    - EditorState: immutable snapshot + Builder (toBuilder/build), unmodifiable docs list;
      carries every observable field (open docs, active tab, openMenu, activity, sidebar/
      keyboard/readOnly/selecting toggles, per-doc cursor/scroll/editSeq projections).
    - EditorIntent: typed Java 11 interface hierarchy (OpenFile/ActivateTab/CloseTab/Key/
      SetCursor/StartSelect/EndSelect/ToggleMenu/MenuAction/SetActivity/Toggle*/ScrollBy/
      Undo/Redo/MetricsReady).
    - EditorStore implements Store<EditorState,EditorIntent>: private State cell, ReadState
      exposure, single dispatch reducer owning all invariants + cross-cutting policies
      (editing/navigation dismiss the open menu; multi-doc open/activate/close; read-only
      gating). The performant EditorModel buffers + RichEditController scroll handles are
      domain objects owned by the Store; the snapshot carries their projections.
    - EditorView: pure render(state, dispatch, W, H, files) — zero State.set, zero revision
      bump, zero I/O. Functional drop-down menus (File/Edit/Selection/View/Go/Run/Terminal/
      Help), multi-tab bar (activate + close x), activity-bar view switching, window
      controls, status-bar toggles — every interaction dispatches a named intent.
    Recomposition: State.set dedupes by Objects.equals; EditorState uses reference identity
    (no equals override) so each dispatch's new snapshot notifies — no manual rev bump in
    the view (Rule 4). Shared mono FONT_METRICS applied to all docs via Store.setFontMetrics.
    Added RichEditController.visibleCount() public getter (cross-package reducer access).
    Tests: 14 pure JUnit MVI contracts (no native) — run-java-tests.sh extended to compile
    and run tests against build/demo-classes. Gate: Java 430, ALL EXAMPLES OK (MVI selftest:
    multi-doc tabs, menu open/action-dismiss, read-only, keyboard, activity, close-tab),
    base-only OK, ctest 3/3. Verified live: 3 tabs, File dropdown, Close Tab action switches
    active doc + status-bar language.

159. Functional menus completed + Save/Go-to-Line/About/Run-Terminal (user: "按顺序继续完成"
    item 1). All title-bar menus now do real work:
    - FileOps side-effect port (guideline Rule 5): interface FileOps.save(name,content) +
      InMemoryFileOps double injected into EditorStore (constructor). menuAction("save")
      persists via the port and sets a transient status toast "Saved <name>"; editing/
      navigation clears the toast. A real app supplies disk/remote I/O without touching
      the reducer.
    - Go to Line: a pure-MVI numeric-keypad modal (no LVGL textarea text readback, which
      would need a forbidden C->Java upcall). State gotoLineVisible/gotoLineText; intents
      GotoLineInput(digit|"back")/GotoLineConfirm/DismissDialog. Confirm parses+clamps the
      line, moves the cursor, scrolls, toasts "Ln N". Keypad buttons sized 64px on a 73px
      pitch inside a 240px dialog (15px symmetric margins) to avoid right-edge clipping.
    - About modal (aboutVisible) + Run/Terminal bottom panels (bottomPanel "output"/
      "terminal", panelText). Run generates simulated per-language build/run output; the
      panel docks above the status bar and shrinks the editor viewport (panelH=150).
      TogglePanel/menuAction run|terminal toggle; a close x dismisses.
    - Modal shell: full-screen transparent container + dim backdrop button (click
      dismisses) + centered dialog on top (later sibling renders above). centeredLabel
      wraps text in a full-width box + align(CENTER) (lesson 157 parent-relative align).
    Glyphs: keypad backspace uses "Del" (not U+232B), About uses ASCII "-" (Montserrat has
    no em-dash) to avoid tofu. Tests: +5 pure JUnit contracts (435 total); demo selftest
    renders the keypad/About/output-panel frames. Gate: Java 435, ALL EXAMPLES OK,
    base-only OK, ctest 3/3 (no C change). Verified live: Save toast, Go to Line 12 jump
    (Ln 12 Col 1), About dialog, OUTPUT panel with monospace simulated javac/java output.

160. Reactive snapshot purified to a true value object (user item 2; guideline Rule 4 /
    §5 "no manual *Version bump counters"). Removed the EditorState.rev counter and every
    `b.rev = s.rev + 1` bump in the reducer. EditorState + Doc now implement equals/hashCode
    over their OBSERVABLE fields only; State.set already dedupes by Objects.equals, so an
    intent that changes nothing observable yields an equal snapshot and triggers no
    recomposition — recomposition is driven purely by value change, no manual invalidation.
    The performant mutable EditorModel buffers + RichEditController scroll handles remain
    Store-owned RENDER CACHES excluded from identity; Doc.editSeq is the faithful content
    version (bumped on every buffer mutation) that participates in equality, so equal
    projections imply equal rendered content without copying the buffer (preserves the
    zero-copy large-file path). The shared monospace grid (fontLineHeight/fontAdvance) was
    moved INTO the snapshot so setFontMetrics produces a distinct snapshot that recomposes
    (metrics are plain ctl fields, otherwise invisible to reactivity). Scroll recomposition
    is unaffected: Host subscribes to every State.get() read during render, including
    ctl.scrollLine inside RichEditView, so native scroll still re-renders the gutter without
    a dispatch. Tests: replaced the rev test with 4 value-semantics contracts (no-op dedup
    assertSame, distinct snapshots unequal, equal projections equal across independent
    stores, unmodifiable docs) — 438 total. Gate: Java 438, ALL EXAMPLES OK, base-only OK,
    ctest 3/3. Verified live: Go to Line places cursor + correct line spacing (short files
    fit the viewport so no scroll is needed — correct scrollToCursor behavior).

161. Framework/app boundary corrected (user: "lvjb是UI框架，syntax是code editor独有的，
    EditorModel也是特定的类。UI框架只要包含基础部件和能力就可以了，其他部分放到app里面去").
    The io.lvjb.ui FRAMEWORK must contain only basic widgets + generic capabilities; the
    code-editor composite is APP code. Moved out of the framework into io.lvjb.demo.editor:
    EditorModel, SyntaxHighlighter, RichEditView, RichEditController; and io.lvjb.syntax.*
    -> io.lvjb.demo.editor.syntax.* (DarkPlus + Keyword/Java/C++/Shell/Python/HTML). The
    editor examples CodeEditorExample/CodeEditorDemo moved from io.lvjb.examples into the
    demo app tree (run via the demo gate). The framework KEEPS the generic rich-text WIDGET
    capability: El.richEdit() + spans/cursorPos/selectionRects/fontMetrics props (LVGL
    spangroup), demonstrated by the RichEditShowcase/RichEditInputExample framework examples
    (which use only those primitives, no EditorModel). VirtualKeyboard stays framework (a
    thin generic El.keyboard wrapper). io.lvjb.ui now has zero editor/syntax/richedit classes.
    Mechanics: git mv (history preserved) + bulk FQN rewrite (io.lvjb.syntax ->
    io.lvjb.demo.editor.syntax; io.lvjb.ui.{EditorModel,SyntaxHighlighter,RichEditView,
    RichEditController} -> io.lvjb.demo.editor.*); moved view/controller gained
    import io.lvjb.ui.{El,State}. RichEditViewTest stays in io.lvjb.ui (white-box inspection
    of package-private El.children/props) and tests the app RichEditView via public API +
    RichEditController.scrollLineState(); EditorModelTest/SyntaxHighlighterTest moved with
    their subjects. run-examples.sh: dropped the two from the examples list, added bounded
    demo-gate invocations. Gate: Java 457, ALL EXAMPLES OK, base-only OK (framework
    java.base only), ctest 3/3 (no C change). Docs: lesson 161, repo-map package table,
    manual 8.11 boundary note, SyntaxHighlighter javadoc.

162. Cross-line block-comment highlighting (user item 3). The per-line stateless contract
    could only color a block comment within its opening line. Added a stateful contract:
    SyntaxHighlighter.Highlighted{spans, carry} + default highlightStateful(line, carryIn)
    (carry 0=normal, 1=inside an unterminated block comment). KeywordHighlighter overrides
    it: a line opening inside a block consumes text up to blockEnd as comment then resumes
    normal scanning; a block opened-but-not-closed yields carry=1 for the next line.
    HtmlHighlighter does the same for <!-- -->. Shell/Python (no block comments) keep carry 0.
    EditorModel maintains the carry chain: CachedLine gains carryIn/carryOut; a carryFrontier
    marks the highest line with valid carry; ensureComputed(line) advances from the frontier,
    re-tokenizing only lines whose text OR carry-in changed (preserves the incremental hot
    path — editing a line propagates carry forward until it stabilizes). invalidate/
    invalidateFrom/restore reset the frontier. highlight(line) delegates to
    highlightStateful(line,0).spans (backward compat). Tests: BlockCommentTest (7) — Java/HTML
    multi-line carry, single-line no-carry, model colors every block line, editing propagates,
    shell no-carry, stateless compat. Gate: Java 466, ALL EXAMPLES OK, base-only OK, ctest 3/3.

163. Editor internals: current-line highlight + active line number + minimap (user item 4).
    RichEditController gains showCurrentLine/gutterActive/currentLineOpa + showMinimap/
    minimapWidth. RichEditView: (1) the gutter colors the cursor's line number gutterActive
    (VSCode app sets white for clear contrast); (2) a viewport-relative translucent white band
    (opa currentLineOpa, clickable(false) so taps pass through) overlays the cursor line and
    repositions on scroll re-render; (3) an optional minimap reserves minimapWidth from the
    text area and renders sampled colored line blocks (pitch capped at 3px so short files show
    dense tiny lines, huge files scale to fit) + a translucent viewport slider; clicking the
    minimap (pointerLocal) jumps via scrollToLine. The text-area width shrinks to editorW =
    contentW - minimapWidth; outer children order gutter/scrollRegion/band/minimap keeps the
    white-box structure tests' indices stable. Tests: +2 RichEditViewTest (band Y/opa + active
    gutter color via Color.argb; minimap toggle/width/blocks). Gate: Java 466, ALL EXAMPLES OK,
    base-only OK, ctest 3/3. Verified live: minimap thin lines + slider, white active line
    number, current-line band. Docs: lessons 162/163, manual 8.14.

164. CodeEditorApp Fluent UI 2 overhaul (Dark & Light dual theme + full RichEdit showcase):
    Fixed standalone fat-JAR startup crash (CodeEditorApp previously hardcoded relative
    assets/fonts paths, causing FreeType load failure and FONT_METRICS pull AssertionError when
    launched outside the repo root; FluentTokens.initFonts now resolves -Dlvjb.maple.dir ->
    JAR classpath /assets/fonts/* temp cache -> local assets/fonts/*). Rebuilt the demo to
    Microsoft Fluent UI 2 across both Dark Mode (#202020/#1C1C1C/#2B2B2B) and Light Mode
    (#F3F3F3/#FFFFFF/#F9F9F9) with paired Dark+/Light+ SyntaxPalette and live StateStore.setTheme
    sync. Modularized pure MVI views (TitleBarView 38px + Command Center, ActivityBarView 48px
    with 3x16px accent pill + dirty badge, SideBarView with Explorer inline rename/context menu +
    cross-file Search + Source Control commit + Run/Extensions, EditorPaneView with Dirty dot +
    side-by-side Split Right, BottomPanelView with PROBLEMS/OUTPUT/TERMINAL/DEBUG Pivot tabs,
    StatusBarView with brand branch pill + amber Read-only warning + Flyouts, OverlaysView with
    Command Palette, Find & Replace case/word/regex, and IntelliSense + side Docs card). Fixed
    RichEditView stray LVGL theme borders (.borderWidth(0).radius(0)), selection replacement on
    typing/backspace, and added 2000-line LargeBenchmark.java for hybrid virtualization demo.
    Real data sources + critical live-tested input fixes: replaced mock workspace/git/problems/
    intellisense with LocalFileOps (real local folders & single-file->parent-dir launch + Open
    Folder/File browser modal + Welcome screen when 0 tabs open), async daemon-thread Git
    branch/status (prevents 3s startup white screen), DocumentAnalyzer (real bracket/TODO/long-
    line problems), and document-symbol IntelliSense. Fixed 4 live-reproduced bugs: (1) wrapped
    EditorView/CommandPalette in FocusGroupScope.provide(1/2) so Win32 physical keyboard binds
    to RichEdit; (2) LVGL keypad LV_KEY_ENTER synthesizes LV_EVENT_PRESSED with indev point (0,0)
    -> negative local coords, which previously reset cursor to (0,0) after newline — guarded
    onPress/onPressing with px<0||py<0; (3) removed onTap/onLongPress (0,0) anchor reset + added
    SCROLL_CHAIN=0 for true desktop press+drag text selection; (4) unified pollEvents+metrics
    tick so REC_FONT_METRICS is never swallowed when opening files lazily from Welcome screen.
    Zero C/LVGL changes, zero new JNI, java.base only. Gate: 461/461 JUnit 5, base-only OK,
    CodeEditorApp DEMO_SELFTEST=1 OK, 10/10 live Win32 Use Cases visually verified. Docs: lesson
    164, manual 8.15.

165. CodeEditorApp usability & Fluent polish pass (8 user-reported fixes):
    (1) Responsive maximize/resize: CodeEditorApp now reads host.viewportWidth()/viewportHeight()
    inside the render lambda so maximizing/resizing the Win32 window scales the full UI live.
    (2) Scrollable left file tree: SideBarView Explorer wrapped in a vertically scrollable
    El.column(2) (DIR_VER) instead of truncating at viewport height.
    (3) Scroll vs Text Select mode toggle: added EditorState.selectMode + 1-click Scroll/Select
    pills in StatusBarView and EditorPaneView (Scroll mode = drag scrolls + tap places cursor;
    Select mode = SCROLL_CHAIN=0 + press/drag selects text cleanly, zero conflict).
    (4) New File dialog with file-type selector: OverlaysView.newFileModal lets users pick
    Java/C++/Python/HTML/Shell/Plain Text, auto-updating extension and starter template.
    (5) Real interactive Terminal: BottomPanelView TERMINAL tab now has a scrollable output log
    plus a live "<cwd> $ [input] [Run]" prompt executing real OS commands asynchronously via
    LocalFileOps.runCommand (plus built-in cd/clear).
    (6) Workspace root lock: separated EditorState.workspaceRoot from workspaceDir; NavigateUpDir
    and the Explorer ".." row strictly prevent escaping above workspaceRoot.
    (7) Fluent UI 2 Light Mode MenuFlyout: pure white #FFFFFF card with soft elevation shadow,
    section dividers, 30px rounded rows, and distinct white-pill active TitleBar menu button.
    (8) Floating Virtual Keyboard: removed kbH subtraction from EditorView.editorH so the
    floating keyboard overlays cleanly without shrinking or reflowing the editor pane.
    Gate: 465/465 JUnit 5, java.base only OK, DEMO_SELFTEST=1 OK, 6/6 live Win32 screenshots
    visually verified (incl. 1878x1218 maximized window).

166. CodeEditorApp polish pass 2 (5 user-reported fixes):
    (1) Scroll-after-Select bug: omitting PropId.SCROLL_CHAIN in RichEditView when leaving
    Select mode left LV_OBJ_FLAG_SCROLL_CHAIN cleared at 0 in LVGL, breaking drag-scroll
    after text selection. Fix: RichEditView always emits PropId.SCROLL_CHAIN explicitly
    (0 in Select mode, 1 in Scroll mode).
    (2) Scrollable Open Folder/File browser list: OverlaysView.fileBrowserModal now renders
    ".." + directory entries inside a vertically scrollable El.column(2) (DIR_VER) instead
    of truncating at dialog height.
    (3) Windows-Terminal-style direct-typing Terminal: removed the separate bottom textArea
    and Run button in BottomPanelView TERMINAL; the console surface itself is now clickable,
    focusable (autoFocus via EditorState.terminalFocusSeq), and vertically scrollable, with
    inline "PS <cwd>> <input>_" rendering and EditorIntent.TerminalKey handling printable
    chars, Backspace, Enter execution, and Up/Down command history.
    (4) Removed redundant custom window controls (min/max/close) from TitleBarView since the
    app runs inside a native OS window frame.
    (5) Scaled up typography & chrome spacing across all views (editor default 18px, TITLE_H
    44, ACT_W 54, TAB_H 42, STATUS_H 30, sidebarWidth 270, panelHeight 220, gutter 60,
    13-14px UI labels and 32px list rows).
    Tests: +2 JUnit 5 contracts in EditorStoreTest (terminalDirectKeyTypingAndHistory,
    selectToScrollRestoresDragSelectAndExplicitScrollChain). Gate: 467/467 JUnit 5,
    java.base only OK, DEMO_SELFTEST=1 OK, live Win32 visual check verified all 5 items.

167. CodeEditorApp draggable floating virtual keyboard (touch & mouse drag):
    Wrapped El.keyboard() inside a movable Fluent flyout container card in EditorView
    (keeping El.keyboard() as .floating(true).align(BOTTOM_MID) inside the card so LVGL
    buttonmatrix layout from lesson 155 stays intact) with a 30px top drag handle bar +
    close button. Pointer PRESSED/PRESSING/RELEASED on the drag handle use absolute screen
    coords (default local_coords=0) -> StartDragKeyboard/MoveKeyboard/EndDragKeyboard in
    EditorStore compute zero-jitter clamped (kbX, kbY) in EditorState. Works identically
    for both mouse drag and touch drag, clamped inside viewport bounds on resize.
    Tests: +1 JUnit 5 contract (draggableVirtualKeyboardMovesAndClampsPosition).
    Gate: 468/468 JUnit 5, java.base only OK, DEMO_SELFTEST=1 OK, live Win32 drag
    visually verified moving (423,520) -> (73,205).

168. CodeEditorApp virtual keyboard focus-aware routing (Find/Replace, Sidebar Search, Modals,
    Terminal, Editor):
    Previously El.keyboard().kbTarget(...) was hardcoded to activeDoc.ctl.editorNode.id(), so
    tapping virtual keyboard keys while Find, Sidebar Search, Command Palette, New File, Open
    Folder, Rename, or Terminal was focused typed into the code editor (or nowhere when on the
    Welcome screen). Fix (zero C/LVGL edits): EditorView captures the root El.box() node id
    (null-safe on unmount!) as the permanent kbTarget + attaches .onKey(VirtualKey), and places
    the draggable keyboard card AFTER OverlaysView.appendOverlays so it floats above modals/find.
    EditorStore tracks inputFocus ("editor"|"find"|"replace"|"sidebarSearch"|"terminal", updated
    via SetInputFocus on textArea focus and panel/find/activity transitions) and routes
    EditorIntent.VirtualKey to the active modal, Find/Replace, Sidebar Search, Terminal, or
    RichEdit with live query/match updates.
    Tests: +1 JUnit 5 contract (virtualKeyboardRoutesToFocusedFindReplaceSidebarPaletteAndEditor).
    Gate: 469/469 JUnit 5, java.base only OK, DEMO_SELFTEST=1 OK, live Win32 visual check
    verified tapping virtual keyboard keys types into Find ("fir" -> 1/3) and Sidebar Search
    ("hc" -> 25 results) without touching editor content.

169. CodeEditorApp polish pass 3 (5 user-reported details):
    (1) Auto-indent on newline: EditorStore.computeNewlineIndent copies leading whitespace up to
    the cursor and adds one extra indent level (spaces/tab) when the trimmed line before cursor
    ends with '{', ':', or '(', placing the cursor at the indented column after Enter.
    (2) Zero-offset current-line highlight & gutter during smooth scroll: RichEditController adds
    scrollYState (exact native pixel scrollY); RichEditView positions both the current-line band
    (curLine*lh - scrollPx, clipped to viewport) and gutter labels at exact pixel offsets instead
    of snapped integer line multiples.
    (3) Markdown syntax highlighting + IntelliSense: new stateful MarkdownHighlighter (fenced code
    blocks carry=1, ATX headings, blockquotes, lists/checklists, inline code, bold/italic, links,
    tables, HR), .md/.markdown/.mdx detection in WorkspaceItem, Dark+/Light+ palette integration,
    New File & Status Bar Language flyout entries, and Markdown IntelliSense snippets + document
    heading completions (auto-triggered on '#' and '[').
    (4) Search candidate highlighting: RichEditView filters extraHighlights to the visible window
    so in-editor Find matches stay highlighted past the 64-rect cap; SideBarView renders a
    scrollable Search results list with left accent bar, active hit border/tint, and highlighted
    matched-query pill badges; Command Palette selected candidate has an explicit accent border.
    (5) Full popup/modal position audit (OverlaysView): intelliSensePopup now takes H, computes
    exact pixel cursorY, flips above cursor when overflowing bottom, and uses full-height wrapper
    (replacing hardcoded 440/600); menuDropdown, explorerContextMenu, commandPalette, statusFlyout,
    fileBrowserModal, newFileModal, gotoLineModal, and aboutModal are all clamped inside
    [TITLE_H, H - STATUS_H].
    Tests: +3 JUnit 5 contracts (newlinePreservesIndentAndAddsExtraIndentAfterOpenBrace,
    markdownHighlighterAndIntelliSenseWorkEndToEnd, currentLineBandTracksSubLineScrollOffset).
    Gate: 472/472 JUnit 5, java.base only OK, DEMO_SELFTEST=1 OK, live Win32 visual check OK.

170. CodeEditorApp scrollable IntelliSense completion & documentation popup:
    OverlaysView.intelliSensePopup previously truncated completions to 6 items and set
    scrollable(false). Converted listCard to a vertically scrollable El.column(2) (DIR_VER,
    capped at 6 visible rows) rendering all s.intelliSenseItems, and enabled vertical scroll
    on docCard as well. Gate: 472/472 JUnit 5, java.base only OK, DEMO_SELFTEST=1 OK,
    live Win32 drag-scroll verified scrolling from document headings to Markdown snippets.

171. CodeEditorApp flat Fluent UI 2 buttons & menus (Light/Dark parity):
    LVGL's default Light theme attaches a 3D drop shadow to every lv_button, making Light-mode
    toolbar buttons, menu items, Welcome buttons, and status pills look raised/muddy. Added
    FluentTokens.flatButton() (El.button().shadow(NO_SHADOW) with 0 width/opa) across all 8
    editor views (65 button sites) and removed the drop-shadow backdrop box from
    OverlaysView.menuDropdown so Light mode renders crisp flat Fluent UI 2 surfaces with
    clean 1px borders. Gate: 472/472 JUnit 5, java.base only OK, DEMO_SELFTEST=1 OK, live
    Win32 Light Mode screenshots visually verified completely flat.

172. CodeEditorApp right-aligned gutter line numbers & exact StatusBar flyout alignment:
    - RichEditView: gutter line-number labels now use StyleDescriptor.text(16,
      LvTextAlign.ALIGN_RIGHT, 0, 0) with x=0, width=gutterW-10 so 1-digit and multi-digit
      line numbers align cleanly on the right edge of the gutter.
    - OverlaysView.statusFlyout: replaced stale hardcoded W-440/W-360 offsets with the exact
      right-to-left StatusBarView pill coordinate formula (roX/langX/encX/indX) so INDENTATION,
      FILE ENCODING, LANGUAGE MODE, and WRITE PROTECTION flyouts center directly above their
      corresponding StatusBar buttons at any window width.
    Gate: 472/472 JUnit 5, java.base only OK, DEMO_SELFTEST=1 OK; end-to-end live Win32 test
    against M:\TestCodeEditor verified creating .py/.md files, editing, smooth scrolling,
    right-aligned 1..63 line numbers, centered StatusBar flyout, and Find & Replace All
    ("Replaced 61 match(es)").

173. Framework UX Enhancements (7 items from docs/plan-framework-ux-enhancements.md) + Cross-Demo
    Migration & Full Regression Gate:
    - Item 1 (KB_TARGET_FOCUSED = -1): lvjb_widgets.c removes LV_OBJ_FLAG_CLICK_FOCUSABLE +
      lv_group_remove_obj on lv_keyboard so tapping virtual keys never steals focus; tracks last
      focused key/text input via lvjb_events_note_key_target / lvjb_events_last_key_target (safe
      cleanup in lvjb_events_forget) so clicking toolbar buttons never hijacks focus; routes
      printable/backspace/left/right directly into focused lv_textarea in C and LV_EVENT_KEY to
      RichEdit/Terminal. Java: PropId.KB_TARGET_FOCUSED, El.kbTargetFocused(), VirtualKeyboard.renderFocused().
    - Item 2 (Draggable floating VirtualKeyboard): VirtualKeyboard.renderDraggable(...) in io.lvjb.ui
      provides reusable touch/mouse-draggable clamped floating keyboard with CursorShape.MOVE handle.
    - Item 3 (Keypad Enter synthetic PRESSED filter): lvjb_events.c suppresses non-POINTER indev
      PRESSED/PRESSING/RELEASED/CLICKED when local_coords==true (regular buttons keep Enter CLICKED).
    - Item 4 (Native C current-line highlight): appended LVJB_PROP_CURRENT_LINE_BG = 182 (packed ARGB)
      drawn inside lvjb_richedit.c re_draw_cb at 60fps with zero Java overlay box or scroll lag.
    - Item 5 (Desktop Hover & OS Cursor Shape): appended LVJB_PROP_CURSOR_SHAPE = 183 (CursorShape
      DEFAULT..NOT_ALLOWED) hooked on LV_EVENT_HOVER_OVER/HOVER_LEAVE in lvjb_core.c ->
      lvjb_port_set_cursor() in Win32 (LoadCursorA/SetClassLongPtrA), SDL (SDL_CreateSystemCursor),
      and headless (no-op). Added El.hoveredTextColor/hoveredBorderColor/cursor().
    - Item 6 (First-class TYPE_FONT_METRICS): EventDispatcher.onFontMetrics + Host.installHandlers +
      El.onFontMetrics(PointHandler) so HostPump.tick() never drops font metrics.
    - Item 7 (Anchored StatusBar popovers): StatusBarView captures live Node anchors + OverlaysView
      uses El.popover(anchor, OUT_TOP_*, ...) with native ALIGN_TO clamping.
    - Cross-demo migration & regression: migrated CodeEditorApp (removed tickUnified, uses
      kbTargetFocused, native currentLineBg, El.popover StatusBar flyouts, CursorShape.POINTER/TEXT/MOVE)
      and Win11PaintApp (CursorShape.CROSSHAIR on vector canvas). Rebuilt lvjb_native.dll + all 9
      demo JARs. Gate: PUBLIC-API-ONLY audit clean, 476/476 JUnit 5, java.base only OK, 9/9 demo
      JARs verified (8/8 bounded exit 0 + WidgetsDemo alive), live Win32 screenshots verified.

174. Win11ExplorerApp on-screen keyboard Z-order above modal dialog scrim:
    Win11ExplorerApp previously mounted ExplorerKeyboard in Scaffold.snackbar(...), which
    renders underneath Scaffold.dialog(...), causing the Create New Folder / Rename modal
    scrim to cover and block the touch keyboard. Fix: wrapped Scaffold (keyed "exp-scaffold"
    to satisfy El.validateKeys sibling parity with "exp-kb-dock") and ExplorerKeyboard in a
    top-level El.stack() so the keyboard always renders above the modal scrim.
    Gate: Win11ExplorerApp DEMO_SELFTEST=1 OK, 476/476 JUnit 5, live Win32 screenshot verified.

175. Virtual keyboard maximum keycap / dock dimensions on wide screens:
    Added MAX_DOCK_W = 720 and MAX_DOCK_H = 220 to io.lvjb.ui.VirtualKeyboard (clamped in
    render / renderFocused / renderDraggable) and MAX_KEY_W = 64, MAX_KEY_H = 42 (MAX_DOCK_W
    = 718) to ExplorerKeyboard, plus applied the same cap in CodeEditorApp (EditorView) and
    WidgetsDemo so virtual keyboards stay compact, ergonomic, and centered on wide/ultrawide
    monitors instead of stretching full screen width.
    Tests: +1 FrameworkUxTest (virtualKeyboardCapsMaxWidthAndHeightOnUltrawideScreens).
    Gate: 477/477 JUnit 5, java.base only OK, Win11ExplorerApp & CodeEditorApp selftest OK,
    live Win32 screenshot verified compact 718px centered keyboard dock.

176. Windows GLES 3.0 port via SDL2 + ANGLE + ThorVG GL (`win-sdl-egl`):
    Reused `LVJB_PORT=sdl_egl` (`native/src/port/lvjb_port_sdl_egl.c`) and the ThorVG v1.1.4 GL
    draw unit (`native/src/draw/lv_draw_thorvg_gl.c`) on Windows x64 without duplicating the
    display driver:
    - Dependencies & build (`CMakeLists.txt`, `CMakePresets.json`, `tools/build_thorvg_win.py`,
      `tools/apply_lvgl_patches.py`): prebuilt SDL2 VC x64 (`2.32.10`) and ANGLE x64 (`libEGL.dll`,
      `libGLESv2.dll`, `d3dcompiler_47.dll`, Khronos headers) are auto-fetched or reused from
      `build/deps/`; ThorVG v1.1.4 (`-Dengines=cpu,gl -Dextra=opengl_es -Dbindings=capi -Dstrip=false`)
      is built with MSVC + Meson + VS Ninja via `tools/build_thorvg_win.py` (ThorVG's `tvgGl.cpp`
      loads `libGLESv2.dll` dynamically on `_WIN32`). Runtime DLLs are copied next to `lvjb_native.dll`
      and test binaries. Added `win-sdl-egl` configure/build/workflow presets.
    - Portability fixes: added `lvjb_os_now_ns()` to `lvjb_os.h` (`lvjb_os_win32.c` / `lvjb_os_posix.c`)
      to remove POSIX `clock_gettime` from `lvjb_bridge.c`; ported `gl_now_ms()` and dropped the 5
      deprecated `#warning` LVGL `src/draw/lv_draw_*.h` stub includes in `lv_draw_thorvg_gl.c`
      (MSVC C1021); ported `sdl_egl_smoke.c`, `bench_widgets.c`, and `test_canvas_image.c` off `<unistd.h>`.
    - `lvjb_port_sdl_egl.c`: defined `SDL_MAIN_HANDLED`, set `SDL_HINT_OPENGL_ES_DRIVER=1` on `_WIN32`
      so SDL2 creates an ANGLE EGL/GLES 3.0 context, switched to `LV_DISPLAY_RENDER_MODE_FULL` with
      trailing-flush presentation (`lv_draw_thorvg_gl_display_dirty()`), used `SDL_GL_GetDrawableSize`
      for HiDPI viewport, and fixed `blit_texture()` vertical orientation (zero-copy GPU FBO texture is
      already GL-oriented: flip Y only on the CPU-upload fallback path).
    - JDK 11 `msvcp140.dll` ABI fix: BellSoft JDK 11 bundles `msvcp140.dll` `14.31` while MSVC 19.44
      uses a `constexpr std::mutex` constructor requiring `>= 14.40`, causing `0xC0000005` inside
      `tvg_engine_init(0)` when loaded by `java.exe` (manifesting as a black screen). Fixed by adding
      `-D_DISABLE_CONSTEXPR_MUTEX_CONSTRUCTOR` to `tools/build_thorvg_win.py` and `CMakeLists.txt` (MSVC).
    - GL vs SW visual parity across all 9 `dist/demos/*.jar` apps (fixed in `lv_draw_thorvg_gl.c`):
      (1) clamped `build_fill`/`build_border` corner radius to `min(w, h)/2` so `LV_RADIUS_CIRCLE`
      bars/sliders render as rounded pills rather than ellipses; (2) implemented partial `border_side`
      (`LV_BORDER_SIDE_BOTTOM/TOP/LEFT/RIGHT/NONE`) so active TabView tabs show bottom-only borders;
      (3) implemented `LV_DRAW_TASK_TYPE_TRIANGLE` for chart area fills (`TrendApp` now live at ~73 FPS);
      (4) fixed `build_line` polyline mode to use `dsc->points` exclusively (handling `LV_DRAW_LINE_POINT_NONE`
      gaps) instead of connecting `(0,0)` from unused `dsc->p1`/`p2`.
    - Verified on Windows x64 (`ANGLE Intel(R) Iris(R) Xe Graphics Direct3D11`): all 9/9 `dist/demos/*.jar`
      apps visually match `win-win32` SW; `tools/run-java-tests.ps1` 482/482 JUnit 5 + `java.base` only OK;
      `win-win32-release` builds cleanly (added missing `lvjb_port_headless_*` stubs in `lvjb_port_win32.c`).

177. ThorVG GL draw unit performance optimization (4–11× speedup, beating SW on live chart workload):
    Profiling `native/src/draw/lv_draw_thorvg_gl.c` with `LVJB_GL_TIME=1` and `LVJB_PERF` on Windows
    ANGLE (Intel Iris Xe D3D11) exposed five root-cause bottlenecks, all fixed in `lv_draw_thorvg_gl.c`:
    1. **Layer-end flush (`layer->all_tasks_added`)**: `dispatch_cb` previously flushed (`tvg_canvas_draw`
       + `tvg_canvas_sync`) whenever `lv_draw_get_available_task` returned NULL mid-frame (7–50 full
       GPU flushes per frame). Gating flush on `u->current_layer == layer && layer->all_tasks_added`
       (while still flushing on layer switches) batches the entire frame into one GPU pass.
    2. **Clip elision**: `render_task` attached a ThorVG stencil clipper (`tvg_paint_set_clip`) to every
       task whenever `clip_area < layer`, even when `t->area` lay completely inside `clip_area` (~90%
       of tasks). Skipping the clipper when bounded tasks (`FILL`/`BORDER`/`LABEL`/`LETTER`/`TRIANGLE`)
       do not overflow `clip_area` eliminates ~90% of per-paint stencil passes.
    3. **Per-label glyph batching**: `build_label` previously created one `malloc` + `tvg_picture_new()`
       + `GL_TEXTURE_2D` upload/delete per character (300–800 textures/frame). Now composites all
       glyphs of a label into ONE clipped RGBA buffer (`bb = area ∩ clip_area`, 15–20× fewer GL
       textures and draw calls, and skips ThorVG stencil clip).
    4. **Single clipped `Tvg_Scene` per `VECTOR` task + stack-allocated gradient stops**: groups vector
       subtasks under one shared clipper instead of one per shape, removes redundant per-subtask
       `tvg_canvas_set_viewport`, and avoids `malloc`/`free` for `<= 16` gradient stops.
    5. **Retain compiled `Tvg_Canvas` shaders across transient layer FBO releases**: `canvas_invalidate`
       now detaches `slot->fbo = 0` + `tvg_canvas_remove` instead of `tvg_canvas_destroy`, so
       `canvas_acquire` reuses the ~10 compiled GL shaders via `tvg_glcanvas_set_target()`.
    Measured on Windows x64 (`ANGLE Intel Iris Xe D3D11`):
    - `bench_widgets` (800×480): `41.7 FPS` → **`475.0 FPS`** (**11.4×**, `draw=1.7ms sync=0.2ms`).
    - `TrendApp` (1600×900 live chart): `29 ms` (`2.39–2.77 ms` avg) → **`7 ms`** (`0.29–0.36 ms` avg,
      **4× faster than SW `1.19 ms`**, CPU `21% → 4%`).
    - `WidgetsDemo` (1280×720): `63 ms` → **`12 ms`** (**5.2×**, CPU `25% → 2%`).
    - `CodeEditorApp` (1280×720): `111 ms` → **`23 ms`** (**4.8×**, CPU `44% → 9%`).
    - `Win11ExplorerApp` (1280×720): `173 ms` → **`24 ms`** (**7.2×**, CPU `69% → 10%`).
    Visual parity re-verified on `WidgetsDemo`, `CodeEditorApp`, `TrendApp`, `Win11ExplorerApp`.

178. Zero-readback transient sub-layers via `Tvg_Scene` (`lv_draw_thorvg_gl.c`):
    Transient sub-layers (rotated/scaled/alpha widgets where `!is_display && (!db || !db->data)`)
    previously allocated an offscreen GL FBO per sub-layer, rasterized it, called `glReadPixels`,
    Y-flipped on CPU, and re-uploaded via `tvg_picture_load_pixels` in `build_layer()`.
    Replaced that path with a `Tvg_Scene` (`gl_fbo_t::scene`) stored on `layer->user_data`:
    - `start_layer()` opens `u->scene` with zero GL calls/FBOs; `target_add()` routes all child
      paints directly into `u->scene`; `flush_layer()` detaches `u->scene` without flushing GPU.
    - `build_layer()` transfers ownership of `cf->scene`, applies `image_dsc_to_matrix()` +
      `dsc->opa` via `tvg_paint_set_transform` / `tvg_paint_set_opacity`, and attaches the scene
      directly into the parent canvas/scene (supporting nested sub-layers in one batched GPU pass).
    - CPU-backed `lv_canvas` layers (`db && db->data`) keep the existing FBO readback path
      (verified with `test_canvas_image`).
    Verified on Windows x64 (`ANGLE Intel Iris Xe D3D11`): `LVJB_GL_FBO_DBG=1` confirms
    `GLFBOS live=1 total=1` and `read=0.0` across `GfxBench text` (256 rotated text items:
    `45.8 ms → 16.3 ms/frame`, **2.8× faster**), `GfxBench mixed` (`53.8 ms → 46.5 ms`).

179. ThorVG GL persistent GPU texture handoff, image/GIF/label caching, GPU box shadow, VAO/VBO present, & `RenderBenchApp`:
    - `lv_draw_thorvg_gl.c` + `lv_conf_thorvg_gl.h`:
      (1) Switched batched labels, single glyphs, and images from straight-alpha `TVG_COLORSPACE_ABGR8888S`
      to premultiplied `TVG_COLORSPACE_ABGR8888`, skipping ThorVG's extra GPU `TextureMgr::flushPreprocess()`
      FBO pass on every texture.
      (2) Added Borrow-backed premultiplied `Tvg_Paint` prototype LRU caches (`GL_LABEL_CACHE_SIZE=128`,
      `GL_IMAGE_CACHE_SIZE=128`) with `tvg_paint_duplicate()` + double-buffered display-canvas scene handoff
      (`prev_scene` hidden while `tvg_canvas_update()` runs on `cur_scene`, then `tvg_canvas_remove(prev_scene)`),
      so ThorVG's `GlTextureMgr` keeps `refCnt >= 1` across frames — eliminating per-frame `glGenTextures` /
      `glTexImage2D` / `glDeleteTextures` churn. Guarded eviction with `last_frame + 1 < g_cache_frame`,
      clamped `dsc->text_length` against `strlen`, and used 8-slice pixel hashing for mutating GIF buffers.
      (3) Enabled `LV_CACHE_DEF_SIZE (8 * 1024 * 1024)` and `LV_IMAGE_HEADER_CACHE_DEF_CNT 64` in
      `lv_conf_thorvg_gl.h` and keyed `image_cache` on decoded pixel buffer `(data, w, h, cf, chash)` (not
      widget-local `strdup`'d `dsc->src` pointers) so repeated/batch-swapped PNGs skip `lodepng` decode and hit
      the persistent GPU texture cache across widgets.
      (4) Added image stencil-clip elision (exact 4-corner rotated/scaled AABB check), fast division-free
      `mul_div255` + opaque/transparent fast paths, and multi-format support (`ARGB8888`, `ARGB8888_PREMULTIPLIED`,
      `XRGB8888`, `RGB888`, `RGB565`).
      (5) Implemented `LV_DRAW_TASK_TYPE_BOX_SHADOW` using `tvg_scene_add_effect_gaussian_blur()` and removed
      unused `g_comp_prog` / `composite_fbo()` dead code.
    - `lvjb_port_sdl_egl.c`: added a dedicated GLES 3.0 `g_vao` + static `g_vbo` (avoiding client-side
      vertex uploads in ANGLE and preventing VAO state leakage into ThorVG) and cached drawable size on
      `SDL_WINDOWEVENT_SIZE_CHANGED`.
    - New MVI benchmark & visual-conformance demo `RenderBenchApp` (`java/src/demo/render-bench/io/lvjb/demo/bench/`,
      wired into `gradle/lvjb-demos/build.gradle.kts` → `dist/demos/RenderBenchApp.jar`) with 7 suites
      (`PRIMITIVES`, `VECTOR`, `TYPOGRAPHY`, `TRANSFORMS`, `CANVAS_IMG`, `IMAGES` [animated GIFs + AnimImg +
      rotated/zoomed images + batch `IMG_SRC` swaps using pure `java.base` procedural PNG/GIF89a generator
      `BenchAssets`], `ALL_STRESS`), 3 density levels, static/dynamic cache toggle, live stats, `DEMO_SELFTEST=1`,
      and pure JUnit 5 `RenderBenchTest` (+6 tests). Added `El.gif()` and `El.animImg()` factories in `El.java`.
    - Benchmarks (Windows x64 ANGLE Intel Iris Xe D3D11 vs `win-win32` SW):
      `bench_widgets` (800×480): **`498+ FPS`** (12× vs original 41.7 FPS);
      `RenderBenchApp` `IMAGES` (`HIGH` density, 70 images/frame incl. 9 GIFs, 24 rotated/zoomed, 36 batch-swapping):
      GL native dropped **`12.3 ms → 1.67–2.21 ms`** (`render 3.0→0.1 ms`, `draw 3.2→0.6 ms`, `sync 4.7→0.4 ms`,
      **~6.5× speedup**, **~5–6× faster than SW** `9.9–14.3 ms`);
      `TRANSFORMS` GL `0.73 ms` vs SW `1.35–1.68 ms` (**2.1× faster**);
      `CANVAS_IMG` GL `0.69–1.03 ms` vs SW `1.69–2.64 ms` (**2.4× faster**).
    - Gate: `win-sdl-egl-release` OK, `RenderBenchApp` `DEMO_SELFTEST=1` `EXAMPLE OK` on GL & SW,
      `tools/run-java-tests.ps1` 488/488 JUnit 5 + `java.base` only OK.

180. GL headless build & conformance fixes (`win-headless-gl`):
    - `CMakeLists.txt`: extended Windows ANGLE EGL/GLES lookup from `LVJB_PORT STREQUAL "sdl_egl"`
      to `OR (WIN32 AND LVJB_DRAW_THORVG_GL)` so `LVJB_PORT=headless` + `LVJB_DRAW_THORVG_GL=ON`
      resolves `EGL/egl.h` and links ANGLE on Windows.
    - `native/test/test_paint_gaps.c`: replaced GCC-only `__attribute__((aligned(64)))` with a
      portable `ALIGN64` macro (`__declspec(align(64))` on MSVC).
    - `native/src/port/lvjb_port_headless.c` + `native/src/draw/lv_draw_thorvg_gl.c`:
      (1) Reused `g_egl_ctx` across `hl_init()`/`hl_deinit()` restarts (`eglMakeCurrent(...,
      EGL_NO_CONTEXT)` on deinit), made `lv_draw_thorvg_gl_init()` idempotent (`if(g_unit) return;`),
      and tracked `EGLContext ctx` in `canvas_slot_t` (fixes 143 multi-restart failures in `test_bridge`).
      (2) Fixed scene-backed transient sub-layer clip regression (`u->scene && !u->canvas` has no
      FBO boundary, so overflowing tasks must still clip even when `clip_area == buf_area`).
      (3) Fixed rect-local `LV_GRAD_DIR_LINEAR` coordinates (`area->x1/y1 + start/end`) and
      absolute primary-axis dash phase offset in `build_line()`.
    - Gate (`build/win-headless-gl`): `batch_applier`, `clip_conformance` (20/20), `paint_gaps`
      (13/13), `focus_group` all PASSED; `bridge_and_wire` dropped from 143 → 10 failures (all
      pre-existing unimplemented GL features tracked in `docs/plan-thorvg-gl-missing-features.md`).

181. ThorVG GL feature completion (M0–M5: CPU/FPS perf, `MASK_RECTANGLE`, `BLUR`, `PATTERN` matrix, image recolor/tile/radial/SDF shadows, & external ThorVG Lottie):
    - **M0 (CPU + FPS in `LVJB_PERF`):** Added `lvjb_os_cpu_ns()` to `lvjb_os.h` (`GetProcessTimes` on Win32,
      `CLOCK_PROCESS_CPUTIME_ID` on POSIX) and reported `avg`, `cpu`, `fps`, `cpu%` in `lvjb_bridge.c` (`LVJB_PERF=N`).
    - **M1 (`LV_DRAW_TASK_TYPE_MASK_RECTANGLE`):** Scene-backed transient sub-layers wrap `lf->scene` with a
      rounded-rect ThorVG clip (handling both `keep_outside=0` and `covers_layer` `keep_outside=1`, zero readback);
      FBO-backed layers flush mid-layer and run a GLES 3.0 SDF rounded-rect mask shader (`GL_ZERO, GL_SRC_ALPHA`).
      Fixes `D4:2642`, `D1e:3793`, `D2:3910`.
    - **M2 (`LV_DRAW_TASK_TYPE_BLUR`):** Persistent ping-pong scratch FBO (`g_blur_fbo`/`g_blur_tex`) running a
      2-pass separable 9-tap Gaussian blur in GLES 3.0 (half-res when `blur_radius >= 8`) + SDF `corner_radius`
      composite. Fixes `D1e:3768, 3772, 3773`. Added `DrawScope.blur()` + `RenderBenchApp` `BLUR_GLASS` suite:
      GL `17.23 ms (58.0 FPS, 42.6% CPU)` vs SW `27.12 ms (36.9 FPS, 155–183% CPU)`.
    - **M3 (`LV_VECTOR_DRAW_STYLE_PATTERN`):** Replaced per-frame CPU pixel tiling with shared GPU-cached
      `load_cached_image_paint()` + `dsc->matrix` & `fill_units` matching LVGL SW. Fixes `D3:4182, 4184`.
    - **M4 (Image recolor/A8/tile, `LV_GRAD_DIR_RADIAL`, & GPU-cached SDF box shadows):** Added `recolor_opa`
      + `LV_COLOR_FORMAT_A8` to `image_cache`, `dsc->tile` via duplicated `proto` scene, `tvg_radial_gradient_new()`
      in `make_fill_grad()`, and half-res cached analytical SDF rounded-rect shadows in `build_box_shadow()`
      (`PRIMITIVES` HIGH 18 shadowed cards + 6 `MASK_RECT`: `18.1 ms → 4.1 ms`, **4.4× faster**).
    - **M5 (External ThorVG 1.1.4 Lottie):** Enabled `-Dloaders=ttf,lottie` in `tools/build_thorvg_win.py` and
      `CMakeLists.txt`, added public-API-only `native/src/draw/lvjb_lottie_thorvg.c` + `lvjb_lottie_gl.h` wired
      into `vt_lottie` in `lvjb_widgets.c`. Fixes `W4:1763`.
    - **Frame pacing (`HostPump.runLoop` + `LVJB_VSYNC=1`):** Added monotonic `LockSupport.parkNanos`
      deadline pacing in `HostPump.runLoop(targetFps, running, onFrameMs)` (e.g. `-Dbench.fps=60` →
      steady `16.66–16.73 ms / 60.0 FPS`) plus `lvjb_bridge_notify_frame_presented()` waking `pollEvents`
      immediately after `SDL_GL_SwapWindow` (`LVJB_VSYNC=1` enables `SDL_GL_SetSwapInterval(1)`).
    - Gates: `win-sdl-egl` CTest **3/3 PASSED (100%)**, `bench_widgets` **584.1 FPS (14.0×)**, `win-headless-gl`
      `batch_applier`/`clip_conformance`/`paint_gaps`/`focus_group` PASSED (`bridge_and_wire` 143 → 1 timing check),
      `tools/run-java-tests.ps1` **488/488 JUnit 5** + `java.base`-only OK, `RenderBenchApp` `DEMO_SELFTEST=1`
      **EXAMPLE OK** (8 suites) on GL & SW.

182. ThorVG GL vs LVGL SW draw-unit production audit, parity hardening, & 13-task conformance suite:
    Audited `native/src/draw/lv_draw_thorvg_gl.c` against LVGL 9.6.1's 13 SW draw task handlers
    (`lv_draw_sw.c:426-470`) to verify full standalone replacement (`LV_USE_DRAW_SW=0`):
    - **Unified `EGLContext` lifecycle (`lv_draw_thorvg_gl_release_context()` + `ensure_gl_context()`):**
      `g_disp_fbo` and the Borrow-backed `Tvg_Paint` caches (`g_label_cache`, `g_image_cache`) previously
      did not invalidate on same-resolution `NativeBridge.stop()` → `start()` context recreation. Added
      `lv_draw_thorvg_gl_release_context()` (called in `sdl_egl_deinit` and `tgui_deinit` while the
      outgoing `EGLContext` is still current) plus `ensure_gl_context()` in `start_layer()` to drop stale
      GL handles without issuing `glDelete*` against a replaced context.
    - **Gradient parity (`make_fill_grad`):** Applied `lv_pct_to_px` across `LV_GRAD_DIR_LINEAR`,
      `LV_GRAD_DIR_RADIAL`, and `LV_GRAD_DIR_CONICAL` (so `LV_GRAD_CENTER` / `LV_PCT(...)` work like SW),
      and implemented native GPU `LV_GRAD_DIR_CONICAL` via ThorVG 1.1.4's `tvg_conic_gradient_new()` +
      `tvg_conic_gradient_set()` (including partial-sweep stop scaling).
    - **`ARC` / `LINE` / `LETTER` / `LABEL` / `IMAGE` / `BLUR` / `VECTOR` edge cases:**
      (1) `build_arc`: early-return on 0° empty sweep (fixes stray round-cap dot), outer-radius centerline
      `r = radius - width * 0.5f` matching `lv_draw_sw_arc.c:80-86`, `dsc->rounded` (`ROUND` vs `BUTT` cap),
      and analytical `tvg_shape_append_circle` for 360° rings;
      (2) `build_line`: `round_start || round_end` cap + `TVG_STROKE_JOIN_ROUND`;
      (3) `glyph_cb` & `build_label`: explicit `A8` / `ARGB8888(_PREMULTIPLIED)` format guard (preventing
      4 Bpp over-read on sub-byte glyph formats) and per-glyph baseline pivot rotation (`gd->pivot.x - ofs_x`,
      `box_h + ofs_y`, matching `lv_draw_sw_letter.c:190-193`) for rotated `LETTER` (`lv_arclabel`) and
      rotated `LABEL`;
      (4) `image_dsc_to_matrix` + `build_image`/`build_layer`: added `skew_x`/`skew_y` (`lv_matrix_skew`),
      `blend_mode` (`ADDITIVE`, `MULTIPLY`, `DIFFERENCE`), and 4-corner matrix AABB clip detection;
      (5) `build_blur`: added `tvg_scene_add_effect_gaussian_blur` when inside a transient `Tvg_Scene` sub-layer;
      (6) `subtask_cb`: added per-subtask `dsc->scissor_area` clipping and moved mid-file `#include`s to top.
    - **New 13-task SW-vs-GL conformance unit test (`native/test/test_gl_conformance.c`, CTest `gl_conformance`):**
      Public-API-only headless suite running 56 pixel & lifecycle assertions identically against both
      `build/win-headless-gl` (`LV_USE_DRAW_SW=0`) and `build/win-native` (`LV_USE_DRAW_SW=1`): **56/56 PASSED**
      on both backends alongside `clip_conformance` (20/20), `paint_gaps` (13/13), `win-sdl-egl` CTest (3/3),
      488/488 JUnit 5, and `RenderBenchApp` `DEMO_SELFTEST=1`.






