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
- Batches are serialized into a compact binary buffer (single direct
  ByteBuffer reused per frame) and handed to C in one JNI call:
  `NativeBridge.applyBatch(buffer)`.
- No per-property JNI calls in the hot path. JNI surface stays tiny and
  stable (target: < 10 native methods total).

### Threading rule
- Java UI/state thread is the only mutator of the tree.
- LVGL runs on the native render thread (port-owned). Batches are handed over
  via a lock-free queue; LVGL API is only ever called from that thread.
- Events flow back as compact records `(nodeId, eventCode, payload)` polled or
  pushed via one upcall; Java dispatches to listeners on the state thread.

## 4. Renderer core (C side)

- **Registry:** `javaId -> lv_obj_t*` hash map; C owns object lifetime, Java
  DELETE removes the mapping and deletes the lv object.
- **Applier:** per widget-type vtable mapping declarative props to LVGL
  setters. Unknown props are logged, never crash.
- **Styles:** declarative style descriptors (selector + prop list) applied via
  `lv_obj_set_style_*`; generated property IDs keep Java/C in sync.
- **Reconciliation:** applying a batch is idempotent per node version; stale
  batches (older node version) are dropped.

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

- CMake FetchContent pins LVGL (release/v9.x tag); no apt/pkg libs.
- Targets: `lvjb_native` (shared lib incl. JNI), `lvjb_codegen`,
  `lvjb_java` (javac/jar), `lvjb_example_*`.
- JNI headers from local JDK; cross-build friendly for Timesys T507 aarch64.

## 8. Milestones

- **M0 (done):** repo + skeleton + design doc.
- **M1:** codegen extracts enums/constants from pinned LVGL → generated Java compiles.
- **M2:** C port SDL + core applier renders a static widget tree from one hardcoded batch.
- **M3:** Java StateStore + diff batches + JNI bridge; counter/button demo end-to-end.
- **M4:** events back-channel, styles, layout (flex/grid descriptors).
- **M5:** aarch64 EGL port + real-device validation.

## 9. Known risks / open questions

- Binary batch schema versioning (Java/C skew) → embed schema version in batch header, hard-fail on mismatch.
- LVGL header parse coverage: style property enums are macro-generated in LVGL 9 → codegen may need a curated extraction list per LVGL minor version.
- Event upcall from render thread → must not call JNIEnv of another thread; use AttachCurrentThread once per render thread or a polled queue (prefer polled queue first).
- Text/fonts: font assets and glyph caching strategy deferred to M4 (avoid whole-label canvas fill; prefer LVGL label + cached fonts).