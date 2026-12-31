# GfxBench: NanoVG (GPU) vs SW+ThorVG (CPU) — why the GPU advantage is small

Standalone benchmark app: `java/src/benchmark/gfx-bench` (`io.lvjb.benchmark.GfxBench`),
parallel to `java/src/demo` and `java/src/examples`. Run `tools/run-benchmark.sh`.

## Measured results (Adreno 750, animated rotation+scale, no fps cap, mean ms/frame)

1600×900, 400 objects:

| scene | SW | NanoVG | winner |
|---|---|---|---|
| gradient | 5.62 | 3.31 | NanoVG 1.7× |
| pattern | 8.65 | 15.72 | SW 1.8× |
| transform | 3.30 | 10.38 | SW 3.1× |
| text | 1.24 | 3.53 | SW 2.8× |
| shadow | 36.45 | 16.13 | **NanoVG 2.3×** |
| mixed | 6.73 | 11.37 | SW 1.7× |

3840×2160 (4K), 2304 objects (pattern/shadow at 900 — see binding limit below):

| scene | SW | NanoVG | winner |
|---|---|---|---|
| gradient | 25.0 | 15.2 | NanoVG 1.6× |
| pattern | 20.5 | 16.0 | NanoVG 1.3× (flips vs 1600×900) |
| transform | 26.2 | 33.1 | SW 1.3× |
| text | 3.1 | 9.7 | SW 3.1× |
| shadow | 57.1 | 32.4 | **NanoVG 1.8×** |
| mixed | 23.8 | 34.1 | SW 1.4× |

## Root cause (source-grounded)

### 1. PRIMARY — canvas layers force a row-by-row GPU→CPU readback

Every vector scene except `shadow` draws through the binding's canvas
(`native/src/core/lvjb_canvas.c`): `lv_canvas_init_layer` → replay the DisplayList →
`lv_canvas_finish_layer`. `finish_layer` emits a `LV_DRAW_TASK_TYPE_LAYER` task. The
NanoVG draw unit handles it (`lv_draw_nanovg.c` `draw_dispatch`, case
`LV_DRAW_TASK_TYPE_LAYER`) by calling `on_layer_readback`, which copies the rendered
FBO back into the CPU `lv_draw_buf_t` **one row at a time**:

```c
/* lv_draw_nanovg.c, on_layer_readback */
for(int32_t y = 0; y < h; y++) {
    void * row = lv_draw_buf_goto_xy(draw_buf, 0, h - 1 - y); /* Y flip */
    glReadPixels(0, y, w, 1, format, type, row);              /* one GPU sync PER ROW */
}
```

At 4K that is **2160 `glReadPixels` calls per frame**, each a full GPU pipeline flush +
CPU wait. This fixed readback tax is added to *every* canvas scene and largely cancels
the GPU's faster rasterization. SW+ThorVG rasterizes **directly into the CPU buffer** —
no FBO, no readback, no GPU sync.

The `shadow` scene is the control: it uses `El` widgets with the `SHADOW` style prop,
**no canvas layer**, so it renders straight to the display FBO with no readback — and
there NanoVG shows its true advantage (1.8–2.3×). The contrast between shadow (widget)
and the canvas scenes is the evidence that readback, not rasterization, is the bottleneck.

Fix directions (LVGL-side, not binding): a single `glReadPixels(0,0,w,h)` + CPU Y-flip
(one sync instead of h); or keep canvas content on the GPU and composite without readback;
or PBO async readback. The binding could also avoid `lv_canvas` for full-screen vector
artboards and draw widgets directly.

### 2. Per-shape GL state overhead (op-heavy scenes)

`lv_draw_nanovg_vector.c` `task_draw_cb` runs per vector task:
`nvgBeginPath` → `lv_path_to_nvg` (CPU path conversion) → `nvgSave` →
`lv_nanovg_transform` (matrix upload) → fill/stroke (`nvgFillPaint`/`nvgFill`) → `nvgRestore`.
Each shape pays GL state save/restore + transform + a flush on paint change. For many
small shapes (transform/text/mixed) this driver overhead exceeds ThorVG's tight CPU
raster loop, so SW wins those scenes (2–3×). NanoVG batches paths internally but a paint
change (gradient/pattern) forces a flush.

### 3. GPU only wins pixel-bound work

Gradient and shadow/blur are fill-rate bound; GPU parallelism wins even *with* the
readback tax (gradient 1.6×, shadow 1.8–2.3×). At higher resolution the pixel work grows
faster than the per-op overhead, so `pattern` flips from SW-win (1600×900) to NanoVG-win
(4K). Text and many-small-vector scenes stay op-bound → SW wins.

### 4. Headless port adds a glFinish

The NanoVG headless port calls `glFinish` in flush to make render timing fair vs SW;
this is another full GPU sync per frame (SW has none). On a real display with vsync this
would be hidden, but in the headless benchmark it adds to the measured cost.

## Binding complexity limit (found at 4K)

`lvjb_bridge_submit_batch` returns -1 when the queue is full (`BATCH_QUEUE_CAP`) or the
16 MiB pool (`BATCH_MAX_LEN`) is exhausted. At 2304 pattern/shadow objects the per-frame
batch exceeds these → `applyBatch failed: -1`. GfxBench adds backpressure (wait+retry on
queue-full) which fixes the queue case, but the pool ceiling still caps heavy scenes at
roughly 900 objects. This is a single-ByteBuffer-diff architecture limit, independent of
the draw backend.

## Implemented: single-shot layer readback (GLES acceleration, step 1)

`patches/lvgl-9.6.1-nanovg-readback.patch` (applied via FetchContent `PATCH_COMMAND`,
idempotent) replaces the per-row loop in `on_layer_readback` with **one**
`glReadPixels(0,0,w,h)` into a cached staging buffer (`u->readback_buf`, freed in
`draw_delete`) followed by a CPU Y-flip `memcpy` into the draw buffer (RGB888 keeps the
RGB→BGR swizzle). One GPU pipeline sync per layer instead of `h`.

Measured at a thermally-stable 1600×900, count=20 (mean ms/frame, active frames):

| scene | SW | NanoVG before | NanoVG after | note |
|---|---|---|---|---|
| transform | 5.11 | 10.38 | **7.24** | gap vs SW narrowed 3.1×→1.4× |
| mixed | 5.04 | 11.37 | **9.87** | modest |
| grad | 5.23 | 3.31 | **3.19** | NanoVG wins 1.6× (pixel-bound) |

Render correctness verified by vision (smooth gradients, correct orientation, no torn
rows). NOTE: sustained 4K runs thermally throttle the Adreno 750 and make per-frame A/B
noisy (active-frame windows swing 15→57 ms); use short bursts at ≤1600×900 with cool-down
for stable comparison. The remaining NanoVG gap on op-heavy scenes is the **per-paint
flush**: `nvgFill` -> `renderFill` -> `glDrawArrays` issues a GL draw call per vector task
(`nanovg_gl.h`), and each benchmark shape has a unique gradient/pattern paint so paths
cannot batch. The per-shape `nvgSave/Restore`, `nvgTransform`, `nvgScissor`,
`nvgGlobalCompositeOperation` are **pure CPU state updates** (no GL calls — verified in
`nanovg.c`), so de-duplicating them yields negligible gain. Closing the gap needs
order-safe paint batching (z-order risk for overlapping shapes) or a binding path that
renders artboards without `lv_canvas` (the widget-based `shadow` scene already shows
NanoVG winning 1.8-2.3x with no canvas readback).

## Takeaway

NanoVG is **not a drop-in win** for this binding today: the `lv_canvas` GPU→CPU row-by-row
readback dominates canvas scenes, and per-shape GL overhead hurts op-heavy scenes. GPU
wins clearly only for pixel-bound fills (gradient/shadow), especially at high resolution.
To realize GPU benefit broadly: eliminate the per-row readback (LVGL), reduce per-shape GL
state, and/or render full-screen vector artboards without `lv_canvas`.