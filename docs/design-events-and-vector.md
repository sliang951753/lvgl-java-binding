# Event Handling & Vector Drawing — State-Driven Design (v0.1, for review)

Status: **DRAFT — awaiting review before implementation.**
Companion to `design.md`. Grounded in LVGL **v9.6.1** headers
(`include/lvgl/core/lv_event.h`, `include/lvgl/draw/lv_draw_vector.h`).

---

## 1. Event handling

### 1.1 Principle

Events are **facts, not commands**. Native detects an input/render fact,
records a compact event record; Java consumes it, mutates state, and the
resulting state diff flows back down. Java listeners NEVER call LVGL —
they only mutate the Java state tree. This keeps one direction of truth:

```
input → C event record → Java queue → listener mutates state
      → dirty nodes → diff batch → C applier → LVGL render
```

### 1.2 Threading & transport (polled-first, no cross-thread upcalls)

- Render thread (port-owned) produces events into a **bounded SPSC ring**
  (fixed-size records, 32 bytes each, power-of-two capacity).
- Java state thread calls `NativeBridge.pollEvents(directBuffer)` once per
  tick (and immediately after input wake-up). Zero JNI upcalls from C →
  no AttachCurrentThread, no global-ref lifetime hazards, no deadlock if a
  Java listener blocks.
- Overflow policy: input events are **coalesced** (pointer move keeps latest;
  click/press/release never dropped). If the ring is full of coalescible
  events, drop-oldest-move; non-coalescible overflow sets a sticky
  `OVERFLOW` flag surfaced to Java as a synthetic event (app can resync).

### 1.3 Record layout (fixed 32 B, LE)

```
u16 record_type   // INPUT | VALUE | GESTURE | LIFECYCLE | OVERFLOW
u16 event_code    // generated LV_EVENT_* subset (CLICKED, PRESSED, VALUE_CHANGED…)
u32 node_id       // Java node id from registry (0 = screen/global)
u32 seq           // per-source monotonic, dedup/ordering
i32 payload0      // e.g. pointer x, new int value
i32 payload1      // e.g. pointer y, new float value (raw bits)
u64 timestamp_ms  // lv_tick based
```

- No pointers, no strings in records. String-ish data (key events, text
  changed) uses a side-channel: record carries `(blob_id, len)`; Java pulls
  bytes via a second polled buffer in the same tick. Keeps the hot ring POD.
- `event_code` values come from codegen (LVGL `lv_event_code_t`), so C and
  Java can never disagree.

### 1.4 Java API shape

```java
// subscription is STATE, not a native registration:
node.on(EventCode.CLICKED, e -> counter.setValue(counter.get() + 1));

// binding runtime dispatch loop (state thread):
while (running) {
    int n = NativeBridge.pollEvents(eventBuf);
    dispatch(eventBuf, n);      // listeners mutate state only
    ByteBuffer batch = stateStore.collectDiff();
    if (batch != null) NativeBridge.applyBatch(batch);
    parkUntilNextTickOrEvent();
}
```

- Listener exceptions are caught, logged, and the node marked error-dirty;
  one bad listener cannot kill the pump.
- **Value-change echo suppression:** when Java sets `slider.value=40` and the
  user hasn't touched it, the C applier updates LVGL with a
  `suppress_events` scope so the resulting `LV_EVENT_VALUE_CHANGED` is not
  echoed back (prevents feedback loops). Echoes from *real* user input are
  tagged `origin=USER` in the record; Java compares against node version.
- Async listener work (IO etc.) must hop to an app executor; the state
  thread is not a general worker pool.

### 1.5 Native side

- One generic `lv_obj_add_event_cb` trampoline per subscribed node, added
  by the applier when a CREATE/UPDATE carries a non-empty event mask
  (subscription itself is part of the batch → still declarative).
- Trampoline only encodes the record + pushes ring. Never allocates, never
  calls Java.

---

## 2. Vector drawing

### 2.1 What LVGL 9.6.1 actually offers (evidence)

- `LV_USE_VECTOR_GRAPHIC` + backend: ThorVG (internal, SW or VG-Lite/GLES
  paths) or NanoVG (`LV_USE_NANOVG`, requires `LV_USE_OPENGLES`).
  All disabled by default in `lv_conf_template.h` — we enable per-port.
- Public API: `lv_vector_path_*` (MOVE_TO/LINE_TO/QUAD_TO/CUBIC_TO/CLOSE),
  fill/stroke descriptors, gradients (linear/radial, spread modes), blend
  modes, `lv_matrix_*` transforms (`include/lvgl/draw/lv_draw_vector.h`).
- Custom-widget rendering hook: `LV_OBJ_FLAG_SEND_DRAW_TASK_EVENTS` +
  `LV_EVENT_DRAW_TASK_ADDED` (`include/lvgl/core/lv_event.h:77`) → the
  sanctioned way to inject vector draw tasks into the draw pipeline.

### 2.2 State-driven contract: vector content is DATA, not calls

Java never invokes drawing functions. A vector widget's state contains a
**retained display list** — an immutable, versioned command buffer:

```java
VectorNode v = new VectorNode();
v.setDisplayList(DisplayList.build(b -> {
    b.path(p -> p.moveTo(0,0).lineTo(100,50).cubicTo(...).close());
    b.fill(Fill.solid(Color.of(0xFF3355)));
    b.stroke(Stroke.of(2.5f, Cap.ROUND, Join.ROUND));
    b.translate(10, 20);           // matrix ops are commands too
    b.fill(Fill.linearGradient(...));
}));
```

- `DisplayList` compiles to the same compact binary encoding as batches
  (op byte + operands, LE floats). Immutable + content-hashed → Java can
  skip re-sending unchanged lists; C caches by `(node_id, list_hash)`.
- UPDATE batch carries `PROP_DISPLAY_LIST = (hash, len, bytes)` inline for
  small lists, or a blob reference for large ones (same side-channel as
  string events, opposite direction).

### 2.3 C-side execution

- New widget type `LVJB_WIDGET_VECTOR` maps to a plain `lv_obj` with
  `SEND_DRAW_TASK_EVENTS` flag + our `DRAW_TASK_ADDED` callback.
- Callback: look up cached compiled display list → replay into
  `lv_vector_path_*` / `lv_draw_vector` on the current layer. All inside
  the render thread, inside LVGL's own draw pass → correct clipping,
  invalidation, partial-refresh for free.
- **Compile cache:** decoded lists are compiled once into
  `lv_vector_path_t*` + style descriptors keyed by hash; LRU eviction;
  paths rebuilt only on hash change. Per-frame cost ≈ replay, not parse.
- Transform/animation: node-level `transform` property (matrix) applied
  via `lv_matrix_*` at replay time; Java animates by updating the matrix
  property (state change), not by re-encoding paths.
- **D0 additions (shipped, see plan-declarative.md §2):**
  - DL ops 42/43 SAVE/RESTORE — transform scope stack; op 9 inside a
    scope CONCATENATES (Canvas.concat semantics), legacy no-scope lists
    keep global last-writer-wins. Node PROP_TRANSFORM lives in the node
    slot and survives DISPLAY_LIST recompiles.
  - TEXT/TEXT_EXT font byte 0x80 = the node's FONT-prop TTF binding
    (FontRegistry) — CJK/custom self-drawn text, zero new props.
  - EventMask bit14 SIZE_CHANGED (TYPE_SIZE=7 records, payload = current
    w/h; Java-set sizes echo-suppressed, layout truth delivered) and
    bit15 PRESSING (coalescible pointer stream) — the feedback channels
    a declarative Canvas/DragGesture layer needs.

### 2.4 Backend selection = port concern

- `lv_conf.h` per port: SDL smoke port → `LV_USE_THORVG_INTERNAL=1` (SW).
  aarch64 EGL port → NanoVG/GLES or VG-Lite where the GPU supports it.
- Java-visible behavior identical; capability differences (e.g. blend
  modes unsupported by a backend) reported once via a `CAPS` lifecycle
  event so Java can degrade gracefully.

### 2.5 Why NOT canvas-from-Java

Rejected alternative: Java rasterizes into an `lv_canvas` buffer.
Breaks state-driven purity (pixels are imperative output), costs
width×height×4 bytes per frame across JNI, loses resolution independence.
Retained display lists keep geometry declarative and let LVGL/GPU rasterize.

---

## 3. Impact on milestones

- M1 codegen: parse from **`include/lvgl/**`** (v9.6 relocated public
  headers; old `src/*.h` are deprecation shims). Must include
  `lv_event_code_t`, `lv_vector_*` enums, path op codes.
- M3: event ring + pollEvents + echo suppression.
- M4: display-list encoding + compile cache + ThorVG SW rendering of a
  vector demo (gauge/chart-like custom widget).
- M5: EGL port picks GPU vector backend.

## 4. Open questions (need your decision)

1. **Event delivery latency:** polled-per-tick (~16 ms worst case) vs.
   eventfd/pipe wake-up for immediate dispatch. Proposal: start polled,
   add wake-up in M4 if hand-feel requires it.
2. **Display list format:** custom compact binary (proposed) vs. adopting
   a subset of SVG path syntax as the interchange. Proposal: binary;
   optionally an SVG-path *parser helper* in Java for convenience.
3. **Vector scope for v1:** paths + solid/gradient fill + stroke + matrix
   (proposed) — defer patterns, masks, blend-mode exotica.
4. **LVGL version floor:** pin v9.6.1 (done in CMake). OK to require
   `LV_USE_VECTOR_GRAPHIC` always-on in our lv_conf, or keep it optional
   with a Java capability flag? Proposal: always-on for simplicity.