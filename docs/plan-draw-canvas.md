# Plan: Unified Draw Primitives + Canvas (D-batches)

Status: approved direction (user, 2026-12-19):
> 先把基础绘图补足，区分 lvgl 原生的绘制以及 vector 部分。便于将来在 Java 侧
> 直接自绘新的部件。canvas 属于带缓冲的画布，理论上应该复用所有绘图指令，
> 但是会多提供一个缓冲。缓冲可以作为图片再导入。

## Architecture: two command families, one replay engine

LVGL itself splits drawing into two families; the binding mirrors that split
instead of forcing everything through vector paths:

| Family | LVGL draw tasks | Strengths | Commands |
|--------|-----------------|-----------|----------|
| **VECTOR** (existing v1) | `lv_draw_vector` + ThorVG paths | beziers, affine transform, fill/stroke of arbitrary paths | PATH_BEGIN/MOVE_TO/LINE_TO/QUAD_TO/CUBIC_TO/CLOSE/FILL/STROKE/TRANSFORM (ops 1–9), FILL_GRAD (op 29) |
| **CLIP** (D1d, ops 10–11) | `lv_draw_layer_create` + `lv_draw_mask_rect` + `lv_draw_layer` | internal clip regions applying to BOTH families; nesting ≤ 8 | CLIP_BEGIN/CLIP_END |
| **NATIVE** (ops 16–28) | one wire op per public `lv_draw_*` entry point | rounded rects, gradients, shadows, text with font chain, image decode/transform — all the optimized widget-grade rasterizers | RECT/ARC/LINE/TEXT/IMAGE (16–20), FILL_RECT/BORDER/BOX_SHADOW/TRIANGLE/BLUR/MASK_RECT/TEXT_EXT/LINE_EXT (21–28) |

Both families live in the SAME display-list blob (`PropId.DISPLAY_LIST`),
version stays 1, op space is append-only: vector keeps 1–9, native starts at
16 (gap 10–15 was reserved for vector ops; D1d took 10–11 for CLIP_BEGIN/
CLIP_END, 12–15 stay reserved; D1e appended native ops 21–28 and put the
vector-family FILL_GRAD at 29 — append-only holds, op families need not be
contiguous).
One compile-once/replay engine (`lvjb_vector.c`) dispatches per op; content
hashing, DRAW_MAIN replay, transform handling all reused unchanged.

Java side: `DisplayList.Builder` gains native-draw methods next to the path
methods — one builder, one blob, explicit naming (`rect(...)`, `arcDraw(...)`,
`text(...)`, `imageDraw(...)` vs path ops). This is the foundation for
"自绘新部件": a custom Java widget = OBJ/VECTOR node + a display list mixing
both families, no C changes per widget.

## D1: native draw commands (wire ops 16–20) — DONE

Status: implemented + verified (Java 94/94, ctest 2/2 with draw-task-count
assertions, NativeDrawExample headless + real X11 render screenshot-checked).
Bonus fix: M4b vector paths were never submitted (missing lv_draw_vector
finalization) — caught by the new VECTOR task-count assertion, see design
lesson 29.

All coordinates object-local (same as vector ops). Colors ARGB u32.

```
RECT (op 16, 38B):   f32 x, y, w, h | i32 radius | u32 bg_argb |
                     u8 grad_dir (0 none,1 VER,2 HOR) | u32 grad_argb |
                     u32 border_argb | i32 border_w | u8 border_side_full(1)
                     -> lv_draw_rect_dsc_t (bg+grad+border+radius)
ARC  (op 17, 26B):   f32 cx, cy | i32 radius | f32 start_deg, end_deg |
                     i32 width | u32 argb | u8 rounded_caps
                     -> lv_draw_arc_dsc_t
LINE (op 18, 22B):   f32 x1, y1, x2, y2 | i32 width | u32 argb | u8 rounded
                     -> lv_draw_line_dsc_t (straight line; polylines stay
                        vector or W0 LINE widget)
TEXT (op 19, var):   f32 x, y | u8 font_size_id (montserrat 12..28) |
                     u8 align | u16 letter_space? NO — keep v1 minimal:
                     f32 x, y | u8 font_id | u8 pad | u16 len | u32 argb |
                     len bytes UTF-8 (no NUL)
                     -> lv_draw_label_dsc_t; text heap-copied at compile,
                        freed with compiled_dl (same discipline as points)
IMAGE (op 20, var):  f32 x, y | i32 zoom (256=100%) | i32 angle (0.1 deg) |
                     u16 len | len bytes fs path ("A:..." or "J:...")
                     -> lv_draw_image_dsc_t; src resolved via LVGL fs at
                        compile time; path heap-copied. Jar assets work
                        for free ('J:' driver).
```

C: extend `lvjb_vector.c` compile/replay switch; new dsc types are stack
locals per replay (LVGL copies into draw tasks). TEXT/IMAGE strings owned by
compiled_dl, freed in `compiled_free`.

Java: `DisplayList.Builder.rect/arcDraw/lineDraw/text/imageDraw` + byte-level
tests. C tests: draw-task type counts + dsc field spot checks via
DRAW_MAIN capture (existing vector-test pattern).

Example: `NativeDrawExample` — one VECTOR node mixing RECT(rounded+gradient)
+ ARC + LINE + TEXT + IMAGE('J:' asset) + existing path ops.

## D1d: internal clip regions (ops 10–11) — DONE

CLIP_BEGIN/CLIP_END bracket a region of the list; BOTH families inside are
clipped to the rect (+ optional corner radius). C replay is recursive
(`replay_cmds(start, end, layer, ox, oy, depth)`), nesting ≤ 8, bracket
balance validated at compile (malformed lists rejected, old list retained).
Implementation uses only public draw APIs: `lv_draw_layer_create` (child
layer whose buffer IS the clip rect) + `lv_draw_mask_rect` (rounded mask) +
`lv_draw_layer` (blend back). Cost is area-proportional (~+10µs for a 60×30
rect region, ~+100µs for 190×90, vs ~56µs full-frame baseline) and paid only
on redraw — same mechanism as LVGL's own bar indicator. On a canvas target
(D2) the cost is one-shot: pixels stay in the buffer afterwards.

```
CLIP_BEGIN (op 10): opcode u8 + f32 x, y, w, h | i32 radius  (20B payload)
CLIP_END   (op 11): opcode only
```

## D1e: complete the draw family (ops 21–29) — DONE

One wire op per public `lv_draw_*` entry point, ordered by op id. All
object-local coords, colors ARGB u32, wire v1 unchanged. Sizes below are
payload bytes after the u8 opcode; `str` = u16 len + UTF-8 bytes; every
command starts with the u8 opcode. Verified by
`test_draw_family` (11 groups: draw-task type counts + headless pixel
readback) and `test_clip_ops` (5 groups); Java 112 tests byte-level;
`DrawFamilyExample` renders ops 1..29 in order in 5 rows (X11-checked).

```
FILL_RECT  (21, var): f32 x,y,w,h | i32 radius | u32 bg | u8 dir | u32 grad
                      [dir>=3: f32 gx1,gy1,gx2,gy2 | i32 grad_radius |
                       u8 n_stops | n x (u32 argb, u8 frac)]
                      -> lv_draw_fill; dir 0 none,1 VER,2 HOR (2-stop),
                         3 LINEAR,4 RADIAL (2..4 stops, LV_GRADIENT_MAX_STOPS=4)
BORDER     (22, 29B): f32 x,y,w,h | i32 radius, width | u32 argb | u8 sides
                      -> lv_draw_border; sides OR: BOTTOM1 TOP2 LEFT4 RIGHT8
BOX_SHADOW (23, 41B): f32 x,y,w,h | i32 radius,width,spread,ofs_x,ofs_y |
                      u32 argb | u8 bg_cover
                      -> lv_draw_box_shadow (draw BEFORE the covering rect)
TRIANGLE   (24, 33B): f32 x1,y1,x2,y2,x3,y3 | u32 argb | u8 dir | u32 grad
                      -> lv_draw_triangle; dir 0..2 ONLY (9.6 SW renderer
                         has no LINEAR/RADIAL triangle grad — rejected in
                         Java AND C, would silently degrade to solid)
BLUR       (25, 26B): f32 x,y,w,h | i32 blur_radius, corner_radius | u8 quality
                      -> lv_draw_blur (0 AUTO,1 SPEED,2 PRECISION); kernel
                         bleeds a few px past the nominal rect
MASK_RECT  (26, 21B): f32 x,y,w,h | i32 radius | u8 keep_outside
                      -> lv_draw_mask_rect on the CURRENT layer;
                         keep_outside=0 CLEARS to transparent (not backdrop)
TEXT_EXT   (27, var): f32 x,y,w,h (w/h<=0 auto) | u8 font_id, align |
                      u32 argb | i32 letter_space, line_space |
                      u8 decor (1 underline,2 strike) | u8 flags | str
                      -> lv_draw_label full options
LINE_EXT   (28, 30B): f32 x1,y1,x2,y2 | i32 width | u32 argb | u8 rounded |
                      i32 dash_width, dash_gap
                      -> lv_draw_line; dash phase is ABSOLUTE screen x:
                         x % (dash+gap) < dash_width
FILL_GRAD  (29, var): u8 dir (3 LINEAR,4 RADIAL) | u8 spread (0 PAD,
                      1 REPEAT,2 REFLECT) | f32 p1x,p1y,p2x,p2y | stops
                      -> vector dsc gradient fill for the closed path
                         (ThorVG; emitted after close(), like fill/stroke)
```

IMAGE (op 20) coordinate contract fixed in this batch: LVGL's
`lv_draw_image` treats coords as the UNSCALED source box and applies
scale/rotation around the pivot itself — passing a pre-scaled box
double-scales. C now passes the unscaled box, offset by the transformed
bbox (public `lv_point_transform`, same math as LVGL's private helper),
so Java `(x,y)` = visible top-left of the transformed image.

Not exposed (deliberate): `lv_draw_letter` (internal to label),
`lv_draw_layer` (used inside CLIP), `lv_draw_*_iterate` (draw-unit
internals). `lv_conf.h` enables LV_DRAW_SW_COMPLEX,
LV_USE_DRAW_SW_COMPLEX_GRADIENTS, LV_GRADIENT_MAX_STOPS=4.

Examples: `DrawFamilyExample` (5 rows, ops in ascending order) and
`ClipShowcaseExample` (partial fill over a full-width gradient — the
value-window use case; rounded crop; nested clips; mask-vs-clip contrast).

## D2: CANVAS widget (id 40) — buffered target, same commands — DONE

Status: implemented + verified (ctest 2/2 with test_canvas 8 groups,
Java 119/119, CanvasExample headless + X11 screenshot-checked).

```
WidgetType.CANVAS = 40 (append; last used 39 LOTTIE)
Props (append from 118; 114..116 D1b clip control, 117 D1c INVALIDATE_AREA):
  CANVAS_BUFFER = 118  BLOB 12B: ver u8 | cf u8 (0 ARGB8888) | pad u16 |
                       w i32 | h i32 (1..4096)
                       -> lv_draw_buf_create + lv_canvas_set_draw_buf,
                          cleared transparent, widget sized to the buffer,
                          retained list re-rendered. MUST precede DISPLAY_LIST.
  DISPLAY_LIST  = 21   (REUSED — same blob, same compile-once engine;
                        routed by the canvas vtable, not the generic path)
  CANVAS_CLEAR  = 119  U32 argb: lv_canvas_fill_bg + drop retained list
  CANVAS_EXPORT = 120  STR name: publish buffer as "C:<name>"; "" unregisters
```

Replay path: on DISPLAY_LIST set, C compiles once (shared cache with VECTOR
nodes), then `lv_canvas_init_layer` -> `lvjb_vector_draw_into(obj, layer,
0, 0)` -> `lv_canvas_finish_layer`. finish_layer explicitly dispatches
descendant sub-layers, so D1d CLIP regions work unchanged. One-shot: pixels
stay in the buffer; later screen refreshes are a plain image blit (the
canvas widget IS an lv_image subclass showing its own draw buf).

Buffer-as-image: `lv_canvas_get_image()` (public) returns the draw buf as
`lv_image_dsc_t*`. Export copies header+data-ptr into a heap dsc with a
refcount (table ref + one per open 'C:' fs cursor + one per live widget
src — VARIABLE srcs bypass the fs driver, so IMG_SRC setters acquire an
explicit widget ref, released on delete/src-replace). Deleting the canvas
unregisters the name; in-flight users keep the OLD pixels alive until
last release (ownership of the draw buf transfers to the export entry).
**The export is a SNAPSHOT**: after changing buffer contents, re-export
AND re-set IMG_SRC to publish (same value dedups in Node.set — vary or
re-set in a later batch).

Java: `Canvas` helper (buffer/clear/export/unexport/src) + CanvasTest
(7 tests: ids, blob encoding, U32 clear, STR export, guards, list reuse).
C tests: test_canvas 8 groups — list-before-buffer rejected, buffer alloc
+ transparent clear + bounds, native+clip render into buffer (pixel
readback via lv_draw_buf_goto_xy), screen blit, export -> IMAGE src
resolves + blits, clear drops list, re-render + re-export, delete
unregisters while the image keeps rendering old pixels.
Example: `CanvasExample` — canvas with gradient bar + clip + vector star,
export "C:thumb", IMAGE at 120% zoom (visible-box math: LVGL zooms around
the src CENTER, obj pos = desired visible top-left + (scaled-src)/2),
re-render 35%->80% + re-export, CANVAS_CLEAR card.

## D3: vector family completion (ops 30..41) — DONE

Status: implemented + verified (ctest 2/2 with test_vector_ext 11 groups,
Java 125/125, VectorExtExample headless + X11 screenshot-checked at 1.9x).

```
Ops (append from 30; wire v1 unchanged; all LE):
  ARC_TO        = 30  f32 rx ry rotDeg | u8 large | u8 cw | f32 x y
                      lv_vector_path_arc_to (SVG elliptical arc; needs open path)
  APPEND_RECT   = 31  6 x f32 x y w h rx ry   (closed subpath)
  APPEND_CIRCLE = 32  4 x f32 cx cy rx ry     (closed subpath)
  APPEND_ARC    = 33  5 x f32 cx cy r start sweep | u8 pie
  FILL_RULE     = 34  u8 rule (0 NONZERO,1 EVENODD) | u8 units (0 bbox,1 user)
                      persistent dsc state for later add_path
  FILL_IMAGE    = 35  u8 opa | u8 units | str src ("A:"/"J:"/"C:")
                      picture fill, flushes CURRENT path (emit before close)
  FILL_TRANS    = 36  6 x f32 affine — paint matrix for later fills
  STROKE_EXT    = 37  u16 miter | u8 n | n x f32 dash (n<=16, 0 clears)
  STROKE_GRAD   = 38  mirror of 29: u8 dir(3|4) | u8 spread | 4 f32 | stops
                      gradient stroke, flushes CURRENT path
  STROKE_TRANS  = 39  6 x f32 affine — transforms the stroke PAINT
                      (gradient ramp), NOT the path geometry
  BLEND_MODE    = 40  u8 mode (lv_vector_blend_t 0..8; SW implements
                      0/4/5/6/7, others fall back to NORMAL)
  CLEAR_AREA    = 41  4 x f32 x y w h — solid rect in CURRENT fill color
```

Builder discipline: path ops (30..33) need an open path; paint flushes
(35/38) emit BEFORE close() like fill()/stroke(); persistent state ops
(34/36/37/39/40) affect later paths. C CLOSE keeps the path pointer so
close-then-fill also works (raw streams).

9.6 SW quirks found + handled (lessons 42-44):
- FILL_TRANS is snapshotted per add_path; C folds the pending matrix into
  the FILL_IMAGE seed BEFORE the flush (have_fill_trans tracking).
- bbox units: SW adds the bounds translate in SCREEN space but applies
  the user matrix in PICTURE space — the origin compensation must be
  pre-divided by the matrix scale (ox/sx, oy/sy) or the picture lands
  scale-times too far away.
- stroke dash [10,10] renders SOLID (even-count internal duplication);
  odd-count patterns like [10,6] dash visibly. STROKE_TRANS moves the
  gradient ramp, not the stroke geometry.

Java: 12 Builder methods + CMD_ constants 30..41 + 6 DisplayListTest
tests (encoding, validation, hash). C: test_vector_ext 11 groups
(arc/append/evenodd/pie/dash/stroke-grad/picture-fill bbox+user/blend
additive/clear/fill-trans shift/C: canvas fill/malformed rejection).
Example: `VectorExtExample` — 4 rows in op order, light plates behind
picture fills (dark logo on dark card is invisible otherwise).

## D4: zero-copy clip fast path — DONE

Status: implemented + verified (ctest 2/2 with new test_clip_fast 6 groups,
Java 125/125 unchanged — pure C-side, wire untouched; examples 21/21;
ClipShowcase X11-checked at 1.9x; headless pixel probe byte-identical to
the d6b4173 reference build on the mask-vs-clip card).

User-approved exception to the public-API-only policy: task-creation-time
scoping of `lv_layer_t::_clip_area` (declared in the PUBLIC lv_draw.h;
comment explicitly sanctions "set before new draw tasks are added").
This is LVGL's own pattern (lv_refr.c lv_obj_redraw save→intersect→draw→
restore; lv_draw_image.c custom-decoder path). Every draw task snapshots
the clip at creation (lv_draw.c lv_draw_add_task), so restore-after-submit
is safe. ALL access isolated in `native/include/lvjb/lvjb_clip.h` with a
`#error` guard outside LVGL 9.6 — a version bump breaks ONE place loudly.

Path selection per CLIP region (compile-time constant, scanned at replay):
- FAST (zero-copy): radius==0 AND no clearing MASK_RECT AND no BLUR inside
  AND LV_USE_DRAW_SW. Scope live clip → replay into parent → restore.
  Nesting = recursive scoping = automatic rect intersection (N levels,
  zero layers). Empty intersection skips the region entirely.
- SLOW (D1d offscreen layer, unchanged): rounded corners, clearing
  MASK_RECT / BLUR (they mutate composited pixels — on the fast path they
  would erase/blur content BENEATH the region), non-SW draw backends.

Vector-family trap handled: `lv_draw_vector_dsc_create` snapshots
`ctx->scissor_area` from the live clip ONCE; add_path intersects the live
clip with that snapshot. replay_cmds already creates one dsc per segment,
so a dsc created inside a scoped region picks up the new clip naturally.

Measured (headless 320x240, 200-frame means, 3 runs):
  60x30  region: fast +0.3us vs no-clip baseline (noise) | slow +4.5us
  190x90 region: fast +0.3us (noise)                     | slow +12us
Square-corner clip cost went from area-proportional to constant noise;
vector paths now clip for free too (impossible with the layer approach
without a public scissor setter, which 9.6 lacks).

Semantic delta (lesson 45): fast path blends each op against the parent
individually; slow path composites enclosed ops together first. Differs
only for translucent OVERLAPPING ops inside one region; opaque content
(the progress-bar use case) is pixel-identical — pinned by C tests.

## Out of scope (explicitly deferred)

- Clip-buffer pooling for the SLOW path (rounded corners) — only if
  profiling demands it; the fast path removed the main allocation source.
- Canvas pixel readback to Java (get_px upload) — event-channel design
  needed, separate batch if requested.
- W5 media leftovers (ffmpeg etc.) unchanged.

## Verification per batch (unchanged discipline)

C assertions + Java byte-level tests + one runnable example + README row +
design.md lessons; single commit per batch, all green before next.