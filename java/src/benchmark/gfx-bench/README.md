# GfxBench — render-throughput benchmark app

A standalone app, parallel to the full-app demos (`java/src/demo`) and feature
examples (`java/src/examples`). It stresses the LVGL draw pipeline feature-by-feature
to compare draw backends (SW+ThorVG vs NanoVG/GPU) under animation load.

## Scenes (`bench.scene`)

| id | stresses |
|---|---|
| `grad` | linear / radial gradient fills (pixel-bound) |
| `pattern` | tiled vector pattern fills (many small ops) |
| `transform` | rotation + scale animation (matrix ops) |
| `text` | multi-size CJK+Latin text, rotated/scaled |
| `shadow` | drop shadows via `El.shadow` (blur; widget path, no canvas) |
| `mixed` | gradient + pattern + transform combined |

Every scene animates (per-frame rotation + sinusoidal scale) so each frame is a full
redraw. The submit loop has **no frame-rate cap** and uses backpressure (wait+retry when
the bridge queue is full); the native `LVJB_PERF=N` hook reports the true
`lv_timer_handler` render cost every N frames.

## Run

```bash
tools/run-java-tests.sh          # compile library + benchmark + tests (gate)
tools/run-benchmark.sh           # gate: BENCH_SELFTEST over every scene -> BENCHMARK OK
tools/run-benchmark.sh compare 20 1600 900 200   # all scenes, SW + NanoVG, ms/frame
tools/run-benchmark.sh run shadow 30 3840 2160 60 cm-nv   # single scene/backend
```

Backend is selected by the native lib on `java.library.path`:
- `build/cm` — SW + ThorVG (default headless preset).
- `build/cm-nv` — NanoVG/GPU: `cmake -S . -B build/cm-nv -DLVJB_HEADLESS_NANOVG=ON && cmake --build build/cm-nv`.

## Parameters (system properties)

`bench.scene` (mixed), `bench.count` grid side (14; objects = count²), `bench.width`
(1280), `bench.height` (720), `bench.frames` (400).

## Files

- `BenchConfig.java` — pure-Java config + scene registry (unit-tested, no native).
- `BenchScenes.java` — scene renderers (canvas DrawScope + shadow widget grid).
- `GfxBench.java` — app shell: HostPump, animated submit loop, self-test.
- Test: `java/src/test/java/io/lvjb/benchmark/GfxBenchConfigTest.java`.

See `docs/benchmark-nanovg-vs-sw.md` for measured results and the source-level analysis
of why NanoVG's advantage is limited (canvas GPU→CPU row-by-row readback dominates).