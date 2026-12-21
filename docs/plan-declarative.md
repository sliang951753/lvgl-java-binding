# U1 — declarative layer + Canvas/DrawScope alignment (design, pre-implementation)

Status: DESIGN ONLY. No code landed. Supersedes the earlier U1 sketch by
folding in the second external review (Gemini, DisplayList vs Compose
Canvas / SwiftUI Canvas). User directive: align the drawing surface with
Compose/SwiftUI **before** building the upper layer.

External review source: https://share.gemini.google/EPjkVuqYmT9A
(extracted via the share GraphQL endpoint; full text archived locally).

---

## 0. Review verdict audit (claim-by-claim against source)

| # | Gemini claim | Verdict | Evidence |
|---|---|---|---|
| 1 | Primitives ~parity with DrawScope | **TRUE** | ops 1–41 cover path/fill/stroke/grad/blend/clip + native rect/arc/line/text/image/shadow/blur/triangle/mask |
| 2 | No transform STATE STACK; only clip stack | **TRUE** | compile keeps ONE global `dl->transform`; no save/restore ops; CLIP_BEGIN/END (10/11) is the only stack |
| 3 | TRANSFORM has no effect on rect/text/image | **TRUE but DOCUMENTED v1 SCOPE, not a bug** | `lvjb_vector.c` native_draw comment: "vector TRANSFORM op intentionally does NOT apply to native ops (v1)"; review calls it a bug — mischaracterisation |
| 4 | "Updating DISPLAY_LIST loses TRANSFORM" bug | **TRUE (real bug, different shape)** | `set_display_list` frees old compiled_dl and installs fresh one → node-level PROP_TRANSFORM (set earlier via prop 121-range TRANSFORM blob) is silently dropped. In-DL TRANSFORM survives (it's inside the blob). Fix: carry transform+has_transform across recompile |
| 5 | Java can't read layout-computed size | **TRUE, with nuance** | no SIZE_CHANGED bit; LVGL sends LV_EVENT_SIZE_CHANGED on every real size change (`lv_obj_pos.c:211`), payload = previous area. Our ALL-trampoline already receives it — just unmapped. BUT: Java-set sizes during apply are echo-suppressed; events must be emitted AFTER the suppression window (layout pass), see §2.1 |
| 6 | DisplayList text limited to montserrat ids; TTF not wired | **TRUE** | TEXT/TEXT_EXT font byte → `lvjb_style_font()` montserrat switch only; `lvjb_fonts` manager is reachable only via node FONT prop (34), style-level |
| 7 | No measureText | **TRUE** | C already calls `lv_text_get_size` internally for auto-size; nothing surfaces to Java |
| 8 | No state-driven redraw; manual build()+set() | **TRUE** | that's exactly U1's reason to exist |
| 9 | Full recompile + invalidate on every DISPLAY_LIST change | **PARTLY** | recompile: true. Full invalidate: false — same-hash blobs early-return (`set_display_list` hash check), and invalidate is object-scoped, not screen-wide. Missing piece is动静分离 (static/dynamic split), not "invalidates everything" |
| 10 | Only discrete pointer events, no continuous move | **TRUE** | LV_EVENT_PRESSING exists in LVGL indev loop (`lv_indev.c:920`), unmapped in our g_map. Ring already supports coalescible drop-newest (H1) — purpose-built for this |
| 11 | No vsync/frame callback for self-drawn animation | **TRUE** | A1' animates node props in C; no frame-tick upcall. Deliberately deferred: a frame callback is an upcall-shaped hole in the zero-upcall invariant; see §4 |

Overall: the review's direction is right and its "5 minimal steps" are
mostly cheap. One mischaracterisation (#3 documented scope ≠ bug), one
exaggeration (#9), one REAL bug it found in passing (#4).

---

## 1. Target experience (what "close to Compose/SwiftUI" means here)

Compose:
```kotlin
val progress = remember { mutableStateOf(0f) }
Canvas(Modifier.fillMaxSize()) {          // size from layout
    withTransform({ rotate(progress.value * 360f) }) {
        drawRect(brush, size = size)
    }
}
```
SwiftUI:
```swift
Canvas { ctx, size in                     // size from layout
    ctx.rotate(by: .degrees(angle))
    ctx.fill(Path(...), with: .color(.red))
}
```
U1 target (Java):
```java
State<Float> angle = State.of(0f);
El.canvas("dial")
  .draw((scope, size) -> {                // size = layout-measured, fed back via SIZE_CHANGED
      scope.save();
      scope.rotate(angle.get(), size.w/2f, size.h/2f);   // read → auto-subscribe
      scope.fillRoundRect(0, 0, size.w, size.h, 12, Brush.solid(RED));
      scope.restore();
  });
```
Invariants preserved: zero C→Java upcalls (draw lambda runs on the Java
thread during reconcile, NOT from C); single ByteBuffer diff; Java holds
no native handles; 4 JNI methods unchanged; append-only wire IDs.

The Compose "draw-phase-only invalidation" maps naturally: a State read
inside `draw()` marks ONLY that canvas element dirty → rebuild one blob
→ one UPDATE op. No tree reconcile, no layout pass. This falls out of
our architecture for free (C owns layout; Java never re-lays-out).

## 2. New wire/event surface (batch D0 — "Canvas enablement", C-side)

### 2.1 SIZE_CHANGED event bit (append bit 14)
- `EventMask.SIZE_CHANGED = 1 << 14`, g_map entry → LV_EVENT_SIZE_CHANGED,
  record_type = LVJB_REC_SIZE (=7, append).
- payload0 = new width, payload1 = new height (`lv_obj_get_width/height`
  at event time; previous-area param ignored — Java wants current truth).
- **Suppression subtlety (must-test):** Java-set W/H fire SIZE_CHANGED
  synchronously INSIDE the apply suppression window → dropped. That is
  CORRECT for echoes (Java already knows the size it set). Layout-derived
  sizes (flex/grid/content-size) fire during `lv_obj_update_layout` /
  refresh AFTER apply, unsuppressed → delivered. Spike must assert both:
  echo suppressed, flex-computed size delivered.
- Coalescible = true (intermediate sizes during animated layout may drop;
  final size always lands because ring drains every pump tick).

### 2.2 PRESSING event bit (append bit 15)
- → LV_EVENT_PRESSING, record_type = LVJB_REC_INPUT, payload = pointer
  x/y (same code path as PRESSED). Coalescible = true — H1's drop-newest
  ring is exactly the right substrate; losing intermediate moves is the
  documented contract.
- Java-side `DragGesture` helper (pure Java): PRESSED→PRESSING*→RELEASED
  state machine over the existing dispatcher; no new wire.

### 2.3 TRANSFORM survives DISPLAY_LIST update (bug fix, no wire change)
**IMPLEMENTED (D0).** The transform moved OUT of the compiled list into
the node slot (`node_dl.node_transform`), so recompiles can never free
it. Replay receives `slot->has_node_transform` / `&slot->node_transform`
directly (review P1: the earlier mirror-into-list + `transform_from_node`
flag dropped the node transform in two set orders — DL-then-transform,
and transform-then-DL-containing-op-9; direct pass-through is
order-independent and cannot double-apply). Legacy no-scope in-DL
TRANSFORM still overrides (last-writer-wins, wire v1). C regressions:
recompile persistence (§3) + BOTH set orders with scope lists (§5) in
test_d0_scope_transform.

### 2.4 DL text fonts via FontRegistry (TEXT/TEXT_EXT font byte extension)
- Keep u8 font field; reserve high bit: `0x80 | slot` = font-manager
  binding slot (see below), low values stay montserrat ids. Wire bytes
  of existing lists unchanged (append-only semantics preserved).
- New C API `lvjb_fonts_dl_bind(node_id, blob)` reusing the FONT prop
  blob shape: creates manager font, stores in the node's font_binding
  (already exists!). DL text with 0x80 flag resolves
  `bind_find(node_id)->font`. Zero new prop IDs: a VECTOR node may now
  ALSO carry prop FONT (34); applier already routes it to fonts_apply.
  fonts_apply currently sets style text font — harmless on VECTOR
  (styles removed) and the binding is what DL text reads.
- Cap: one manager font per node (existing binding table). Per-command
  multiple fonts in one DL = v2 (needs a per-node font array; document).

### 2.5 Transform state stack (append DL ops 42/43: SAVE / RESTORE)
**IMPLEMENTED (D0), semantics revised during implementation:**
- C compile: matrix stack (depth cap 15 + base), SAVE pushes current,
  RESTORE pops; per-op resolved snapshots baked at compile so replay
  stays allocation-free. Malformed stacks (underflow/overflow/unclosed)
  reject the whole blob — previous list stays attached.
- **Op 9 inside a scope CONCATENATES** (`lv_matrix_multiply`), it does
  NOT set. The original SET sketch was wrong for nesting: an inner
  translate would erase the outer one. Concat matches Canvas.concat /
  Compose withTransform; `has_scope` latches at the first SAVE so
  earlier TRANSFORMs in the same list also concat. Legacy (no SAVE)
  keeps global last-writer-wins — wire v1 lists render identically.
- **Replay uses ONE dsc per segment** — no mid-replay flush. LVGL 9.6
  `add_path` deep-copies fill/stroke/matrix per subtask
  (`_copy_draw_dsc`), so retargeting the live dsc is sufficient AND
  safe; flushing + deleting mid-replay leaves the submitted task with
  a freed ctx pointer (UAF — `lv_draw_vector` shallow-copies the dsc
  incl. ctx pointer; `dsc_delete` frees ctx; task cleanup never does).
  See design.md lesson 58.
- Java builder sugar: `save()/restore()/translate()/rotate()/scale()`
  (rotate/scale compose the affine in Java — no op 44 needed, as
  originally rejected). Native ops stay absolute in v1; DrawScope
  folds translation at encode time (§3).

### 2.6 measureText — deferred, NOT a synchronous query
A synchronous Java→C query breaks the one-way batch model (would need a
5th JNI method or a return channel). Options ranked:
1. **v1: don't.** Complex text → LABEL node (C measures, layout feeds
   back via SIZE_CHANGED). Self-drawn text = short labels at known size.
2. v2 if needed: MEASURE_REQUEST blob prop → C measures during apply →
   MEASURE_RESULT event record (async, fits the ring, zero new JNI).
Document option 1 as the v1 answer; option 2 sketch kept here.

## 3. Java DrawScope (batch U1-Canvas, pure Java over D0)

`io.lvjb.ui.draw.DrawScope` wraps DisplayList.Builder:
- `size()` — Size(w,h) from last SIZE_CHANGED (or explicit fallback).
- `save()/restore()` — emits SAVE/RESTORE **and** maintains a Java-side
  affine matrix + clip stack for native-op coordinate folding.
- `translate(dx,dy)`, `scale(sx,sy,pivot)`, `rotate(deg,pivot)`,
  `concat(Matrix)` — compose into current matrix; vector ops get
  SAVE/TRANSFORM pairs, native ops get folded coordinates (rotation of
  native rect/text unsupported → throws with clear message, or falls
  back to vector equivalents where one exists: rect→path fill).
- Strong types: `Brush` (Solid/LinearGradient/RadialGradient/Image),
  `Stroke(width, cap, join, dash)`, `PathBuilder` — semantic wrappers,
  no raw gradDir/cap integers in user code.
- `drawText(text, x, y, TextStyle)` — TextStyle carries font NAME +
  size (FontRegistry), align, color; encodes 0x80-flagged font byte.
- `drawWithCache` equivalent: `CanvasElement.staticLayer(fn)` +
  `dynamicLayer(fn)` → two stacked VECTOR nodes (C compile-once cache
  per node already gives cache-once semantics; static node's blob never
  re-sent). This is the honest 动静分离 without new C machinery.

## 4. What we deliberately do NOT copy
- **vsync upcall / TimelineView(.animation):** zero-upcall invariant
  wins. Frame-driven self-draw animation v1 = Java-side ticker
  (RuntimePump already ticks) mutating State → draw-phase invalidation.
  If pump cadence proves too coarse, revisit as its own batch with an
  explicit invariant amendment — not smuggled in here.
- **Hooks / remember:** U1a stays Elm-shaped (plain functions returning
  elements); per-component memory is v2.
- **Synchronous measureText:** see §2.6.

## 5. U1 core (unchanged from prior sketch, now consuming D0)
- `El(type, key)` immutable elements; keyed reconcile (React rules:
  key match by key, positional otherwise; duplicate/mixed keys throw).
- Reconcile = same-frame batch: all mutations in one frame land in one
  StateStore diff, one flush. No scheduler/fiber needed — single Java
  thread + frame boundary is the scheduler.
- `State<T>` read-tracked subscription; synchronous invalidation
  propagation, apply deferred to frame boundary; `derived` combinator.
- **Draw-phase split:** States read only inside `draw()` dirty just that
  canvas blob (one UPDATE), skipping reconcile — the Compose
  draw-phase-only fast path, structurally free in our split.
- Host keeps key→Node map; Node never enters element trees; escape
  hatch `host.node(key)`. Keyed reorder → Node.reorder → H1's signed
  i16 contract (already shipped).
- Transition interplay: element removed mid-animation → delete path
  runs forgetNode/on_registry_remove (H1) → C anim table zeroed. Must
  have an assertion test; if animation retargeting proves hairy, narrow
  the documented claim instead of over-promising.

### 5.1 U1a semantic contracts (third external review — pinned BEFORE code)

Six declarative-framework deep-water traps, verified against source and
pinned as binding contracts. Each gets a hard assert in the U1a suite.

**C1 — Controlled-input sync-before-dispatch (anti-jitter).**
Verified: events never write back into `Node.props` (dispatcher has no
store reference), so a controlled `Slider` would echo a stale-value
UPDATE mid-drag and yank the knob back. Contract: before the Host
invokes user callbacks for a value-bearing record (TYPE_VALUE →
PropId.VALUE payload0; CHECKED → 1; UNCHECKED → 0), it silently syncs
the reported value into `Node.props` WITHOUT dirty marking
(`Node.syncFromNative`, package-private). Then:
- callback accepts (state.set(75)) → reconcile diff 75==75 → zero wire
  traffic, zero jitter;
- callback clamps/rejects (set(50)) → 75!=50 → UPDATE(50) corrects C.
Standard React/Compose controlled-component semantics. Assert: accept
path emits NO batch; clamp path emits exactly UPDATE(VALUE=50).

**C2 — Prop removal ("from present to absent").**
Verified: no `unset` op exists on the wire. Two-tier policy:
- Props with a well-defined zero value get a Host-side DEFAULTS table;
  when a prop disappears from the new El, reconcile writes the default:
  HIDDEN=0, DISABLED=0, CHECKED=0, BORDER_WIDTH=0, RADIUS=0, PAD_ALL=0,
  OPA=255, EVENT_MASK=0, TRANSITION=count-0 blob (clears policies),
  OVERFLOW_VISIBLE=0, CLIP_CORNER=0, EXT_DRAW_SIZE=0.
- Theme-inherited styles (BG_COLOR, TEXT_COLOR, FONT, FLEX, …) have NO
  safe default in U1a: conditional styles MUST be written as explicit
  ternaries (`el.bgColor(err ? RED : NORMAL)`). A true reset-to-theme
  needs a wire VT_NULL/reset op — deferred, documented, not smuggled.
Assert: toggling a conditional DISABLED/BORDER_WIDTH off emits the
default-value UPDATEs; a removed BG_COLOR emits nothing (documented).

**C3 — Stable event forwarding proxies (anti stale-closure).**
Verified: Elm-style render rebuilds lambdas every frame; mount-only
registration goes stale, off/on per reconcile churns the dispatcher.
Contract: each mounted Host entry registers ONE stable proxy listener
per event bit at mount; the proxy reads `entry.handlers.get(bit)` at
dispatch time. Reconcile swaps handler references in place; only a
change in the SET of subscribed bits calls `node.setEvents(newMask)`.
Unmount → forgetNode (H1). Zero dispatcher churn, zero stale closures.
Assert: re-render with a new lambda capturing new state → old proxy
fires the NEW lambda; dispatcher registration count unchanged.

**C4 — derived: push-dirty, pull-on-read (anti-glitch).**
Diamond deps (b=derived(a), c=derived(a), d=derived(b+c)): `set()`
only marks dependents dirty (synchronous propagation); values recompute
lazily on `get()`. No eager recompute → no intermediate-state glitch,
no duplicate evaluation. ~50 lines, Preact-Signals shape.
Assert: diamond evaluates d exactly once per frame; d never sees
mixed-generation b/c.

**C4b — draw() closure-capture boundary.**
A draw lambda may capture render-phase locals (`Color c = isHot.get()
? RED : BLUE` outside, used inside). Both invalidation paths must
redraw: state read INSIDE draw → draw-only fast path (re-run current
lambda, re-collect its reads); state read in RENDER → tree reconcile,
and the Host MUST re-execute the (possibly new) draw lambda afterwards
and re-collect its internal State reads. Assert: changing isHot updates
the captured color without any direct draw-phase subscription to isHot.

**C5 — Canvas first-frame size gate.**
Flex-sized canvases don't know their size at CREATE. Contract: when no
explicit fixed size is set and no SIZE_CHANGED has arrived
(`size.w <= 0 || size.h <= 0`), the Host SKIPS the first draw() call;
first draw happens on the SIZE_CHANGED record. No zero-size geometry,
no division-by-zero NaN coordinates. Assert: draw call count is 0
before SIZE_CHANGED, 1 after.

**C6 — engineering notes.**
- Verified: `Node.reorder` does not exist; StateStore only emits
  REPARENT (BatchWriter.reorder + C op_reorder exist but are unused).
  U1b adds `Node.reorder(int)` emitting OP_REORDER (or routes through
  reparent — pick one, wire both already exist).
- DrawScope (U1c) leads with scoped lambdas: `withTransform(t -> …,
  () -> …)` and `withClip(x,y,w,h,r, () -> …)` internally try/finally
  restore — an early `return` or throw inside user code can never
  unbalance the SAVE/RESTORE stack (Java 11 has no receiver syntax;
  this is the Compose-shaped equivalent). Raw save()/restore() stay
  available but are the exception, not the idiom.

## 6. Batch order (each = one commit, all-green gate)
1. **D0 — SHIPPED.** transform-persist fix + SAVE/RESTORE ops 42/43
   (concat semantics, §2.5) + SIZE_CHANGED bit14 + PRESSING bit15 +
   DL font 0x80 binding. Spike ran FIRST and passed (§2.1 contract
   holds; R1 retired). Java: EventMask/EventRecord bits, DisplayList
   save/restore/translate/rotate/scale + FONT_BOUND. Tests:
   test_size_changed_spike, test_d0_scope_transform (pixel-level
   nesting/persistence/malformed), test_d0_dl_ttf (glyph coverage,
   binding identity, no-binding safety); Java 7 new byte-level tests.
   Example: DeclarativeFoundationExample (scope stack + CJK self-draw
   + SIZE_CHANGED-driven canvas redraw). CJK font: repo-local
   assets/fonts/NotoSansSC-subset.ttf (SIL OFL, pyftsubset of Noto
   Sans SC face 0).
2. **U1a (Java):** El + positional reconcile + State/derived +
   Counter/Todo examples. **SHIPPED** (contracts C1–C4 + key validation
   landed; C4b/C5 are U1c canvas contracts, C6 U1b/U1c):
   `io.lvjb.ui.El` (immutable copy-on-write, applyIf, key validation),
   `State<T>` (push-dirty to derived / frame-boundary notify to scopes,
   pull-on-read derived with per-eval dep re-collection + cycle guard),
   `Host` (positional reconcile, C1 sync-before-dispatch via
   `NodeSync`→`Node.syncFromNative`, C2 DEFAULTS table, C3 stable
   proxies). 16 contract tests (UiContractTest) incl. accept-zero-echo,
   clamp-correcting-UPDATE, defaults reset, stale-closure, diamond
   single-eval, 3-sets-1-batch. Example: DeclarativeCounterExample
   (controlled slider + derived title + counter, real JNI loop).
   Todo example deferred to U1b (needs keyed lists to be honest).
3. **U1b (Java):** keyed reconcile/reorder + host.node escape hatch +
   ShuffleList example. **SHIPPED**: `Node.reorder(int)` → OP_REORDER
   (signed i16, -1=end; StateStore emits it, reparent subsumes pending
   reorder); Host.updateKeyed (key match + type check, same-key-type-
   change remounts, keyed↔unkeyed switch remounts the child list);
   `host.node(key)` depth-first escape hatch. CRITICAL implementation
   note: reorder indices come from the PRE-reconcile sibling snapshot —
   Node.reorder edits the store list in place, so live index reads skip
   implicitly-shifted nodes (reverse needs c→0 AND a→2). C side: first
   OP_REORDER coverage (test_op_reorder: rotation, -1 append, unknown-id
   rejection). 8 Java tests (KeyedReconcileTest) incl. wire-replay model
   check. Example: KeyedShuffleExample (shuffle=reorder-only + id reuse
   + Todo add/remove exact op counts over real JNI).
4. **U1c (Java):** DrawScope + Brush/Stroke/TextStyle + static/dynamic
   layers + CanvasDial example (rotate-by-state, layout-fed size,
   drag via DragGesture) + Transition interplay asserts. **SHIPPED**
   (DragGesture helper + Transition interplay asserts deferred — see
   below): `io.lvjb.ui.draw.DrawScope` (withTransform/withClip scoped
   lambdas, try/finally — C6; vector shapes fill/stroke/grad/path/text;
   raw() escape hatch), `Brush` (Solid/Linear/Radial/Image), `Stroke`
   (Cap/Join enums → wire codes NOT ordinal: SQUARE=1 ROUND=2),
   `TextStyle` (builtin montserrat / bound TTF). `El.canvas()` →
   CanvasEl (draw/staticLayer/dynamicLayer/font); Host CanvasState:
   C5 size gate (explicit W/H draws immediately, flex waits for
   SIZE_CHANGED), C4b dual invalidation (draw-phase State flushes into
   per-canvas invalidators via State.flushPendingTo — skips tree
   reconcile; render-phase change re-runs the NEW lambda + re-collects
   reads), dual-layer = two stacked VECTOR nodes (static blob deduped
   by bytes, sent once). Wire-order lesson: fillGrad needs CLOSED path,
   fillImage needs OPEN — DrawScope.shape() branches (lesson 66).
   10 contract tests (CanvasContractTest). Example: CanvasDialExample
   (static face + rotating needle + drag highlight over real JNI).
   Deferred to next batch: DragGesture sugar (PRESSING state machine —
   raw bits already work, example uses them), element-delete-mid-
   animation assert (needs A1' Transition prop plumbed through El).
5. **U1d (SHIPPED): exit-animation deferral + docs close-out.**
   Removing an element whose TRANSITION policy has a non-zero duration
   no longer emits DELETE immediately: Host.unmount → beginExit marks
   the entry `exiting`, detaches it from the El tree (host.node(key)
   stops finding it), declares exit TARGETS as plain state (OPA=0,
   HEIGHT=0 — C converges per A1' policy), subscribes ANIM_READY /
   ANIM_CANCEL (existing ring, mask-gated, zero upcalls). The lifecycle
   record marks the entry done; sweepExiting() at the NEXT frame
   boundary hard-deletes (children-first, canvas layers included), so
   the DELETE rides that frame's diff. ANIM_CANCEL also releases (no
   pinned nodes on retarget/policy removal). Zero-duration or absent
   policy keeps U1a immediate-delete semantics. Re-adding the key while
   the old node exits mounts a FRESH node; the old READY deletes only
   the old id. Tests: ExitTransitionTest (5 pure-Java contracts incl.
   wire-level DELETE-absence + target bytes), ExitTransitionExample
   (real JNI: defer → mid-flight alive → READY release → fresh re-add).
   Docs close-out: lesson 67/68, README rows, this status list.
6. **Op 44 STROKE_OPEN + Demo polish (SHIPPED)**: open arcs/lines had a
   chord because compile baked `lv_vector_path_close` into the path
   before the stroke flush (ThorVG joins end caps of closed subpaths).
   OP_STROKE_OPEN (44, same 8-byte payload as STROKE) sets `path_open`;
   the matching CLOSE skips path-close. DrawScope.drawArc/drawLine and
   stroke-only drawPath use it; filled paths unchanged (lesson 66).
   Props 125 SCROLL_MODE / 126 SCROLLBAR_MODE (defaults 15/3, C2
   resettable) suppress default-theme scrollbars/white borders in demo
   containers. CJK subset regenerated (71 glyphs, 27KB) to cover the
   demo title. Demo runs at native logical resolution via
   -Dlvjb.demo.width (no SDL zoom). Regression: test_stroke_open
   (arc crown painted / chord region background), test_scroll_props,
   3 Java byte-contract tests. LVGL 9.6.1 bug write-up + workarounds:
   docs/lvgl-bugs.md (arc quadrant collapse → 0.001° nudge;
   set_stroke_dash on zeroed dsc → count=0 priming). Lesson 67.
7. **W5/W5b/W5c/W5d — widgets-demo parity (SHIPPED, this commit).**
   Full three-tab WidgetsDemo (java/src/demo, outside the library
   tree) against the original LVGL 9.6.1 demos/widgets at 1280×720.
   W5: arc angles 127–132, LABEL_LONG_MODE 133, scale text/sections/
   needles 134–140, CLICKABLE 138, CAL_PICK 139, STYLE_EXT 16–25.
   W5b: FLOATING 141 + Node.command (always-dirty trigger props).
   W5c: STYLE_CLEAR 142 (binding-part selector mapping — raw LVGL
   part bits wiped MAIN size styles), TAB_BAR_PAD_LEFT 143,
   SCROLL_CHAIN 144, owned LINE needle 145, FLEX_ITEM v2 new-track,
   STYLE_EXT 26–29 bg-grad. W5d (completion of shipped-but-partial
   families): SCROLLABLE 146 master switch (dir NONE ≠ disabled —
   lesson 70), SCROLL_TO 147 command blob (by-offset / into-view /
   recursive; keyboard reveal uses it), SCROLL_ON_FOCUS 148;
   SCALE_SECTIONS re-send REPLACES (park surplus at empty range);
   GRID v2 NULL tracks = subgrid inherit (chart wrapper);
   TRANSITION v2 rev_ms+repeat per entry + Transition.oscillate —
   the demo's three rings + needle now run their asymmetric infinite
   loops in C (zero Java tick batches; legend text mirrors the wave
   forms, lesson 71). Anim whitelist sparse tail: ARC_ANGLE_START/
   END, SCALE_NEEDLE_VALUE (last-driven-value readback). Also fixed
   five dropped-frame() batches in the demo (lesson 69). Tests:
   test_w5_parity / test_w5c_parity / test_w5d_completion (C),
   W5ContractTest (12 byte-level), demo headless assertions at
   480×640 + 1280×720. All DBG probes + private-header includes
   removed (public-API-only restored).

Sequencing note: D0 before U1 because U1c's DrawScope needs the wire
surface, and D0's bug fix (#4) should not wait behind Java batches.
A3a/A3b (theme/group) remain AFTER U1 per the agreed route; THEME/
GROUP props are orthogonal and can be consumed by U1 DSL in examples.

## 7. Risk register
- **R1 — RETIRED (spike passed):** Java-set sizes echo inside the apply
  window and are dropped; flex-computed sizes fire during
  lv_obj_update_layout AFTER apply and land. No fallback needed.
  (Two spike-test bugs found en route: 300 overflowed u8; theme default
  pad makes grow width 270, not 300 — assert ranges, not literals.)
- **R2 — RETIRED (asserted):** test_d0_dl_ttf pins binding pointer
  identity across DL re-sends; only FONT prop changes recreate.
- **R3:** native-op rotation folding — v1 throws for rotate+native-op;
  document, offer vector fallback. Don't silently mis-render.
- **R4:** PRESSING flood vs ring capacity — coalescible drop-newest
  handles it; assert final RELEASED coordinate always delivered
  (non-coalescible).

## 8. Test plan (hard asserts, beyond per-batch suites)
- State mutated 3× in one frame → exactly 1 apply (U1a).
- Keyed shuffle → Node ids reused, reorder byte order correct (U1b).
- Element deleted mid-animation → C anim count 0 (U1c, H1 hooks).
- DL update preserves node TRANSFORM (D0, the #4 bug).
- SIZE_CHANGED: flex child gets measured size; Java-set size echo
  suppressed (D0 spike).
- PRESSING drag: coalescible drops OK, RELEASED point exact (D0).
- DL text renders registered TTF (visual, X11 zoom) incl. CJK (D0).