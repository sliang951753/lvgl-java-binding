# lvgl-java-binding

Java ↔ LVGL binding with a **state-managed architecture** (NOT a 1:1 API mirror).

## Core principles

1. **Java owns state.** The widget tree, properties, layout intent and
   application logic live in Java objects. Java is the single source of truth.
2. **LVGL C owns rendering.** The native side receives declarative state
   snapshots / diffs and translates them into LVGL calls. It never exposes
   LVGL handles or LVGL semantics back to Java.
3. **All platform specifics live in the C layer.** Display drivers, input
   devices, tick sources, threading model, EGL/SDL/framebuffer backends —
   everything platform-dependent is adapted inside `native/` behind the
   `lvjb_port_*` interface. Java code is platform-agnostic.
4. **Java data structures are auto-generated from the LVGL public API.**
   `tools/codegen` parses the vendored LVGL public headers (`lv_conf.h`,
   `src/**/*.h`) and emits Java enums / constant classes / property descriptors.
   Hand-written Java data models for LVGL concepts are forbidden — regenerate
   instead (`cmake --build ... --target lvjb_codegen` or `tools/codegen/run.py`).

## Repository layout

```
native/            C implementation (renderer + port layer + JNI bridge)
  include/lvjb/    Public C API of the binding (the ONLY headers codegen reads
                 alongside LVGL headers)
  src/core/        State-diff applier, object registry, render scheduler
  src/port/        Platform adapters (SDL first; EGL/DRM later)
java/              Java side: state model, widget tree, generated types
tools/codegen/     LVGL header parser -> Java source generator
cmake/             Build modules (FetchContent for LVGL, JNI wiring)
docs/              Design documents
examples/          Sample applications
```

## Build (planned)

- CMake >= 3.20, LVGL fetched via FetchContent (no system packages).
- JDK for Java side + JNI headers.
- First milestone: SDL port on Linux/Termux-X11 for smoke tests; real
  validation on aarch64 EGL/GLES targets.

## Status

Scaffolding phase — see `docs/design.md`.