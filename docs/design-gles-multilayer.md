# Design: GLES-direct rendering with multi-layer buffering (route 1)

Status: design for approval. Question driving this: "路线一可行,但 canvas 是重要功能;
走 GLES 多层缓冲怎么做,不能缺失。"

## 0. CRITICAL CORRECTION — two different "canvas" APIs

Source verification corrected an earlier wrong premise:

- **`El.canvas()` = VECTOR node (wire 10)**, NOT `lv_canvas`. Its draw lambda compiles to a
  DISPLAY_LIST replayed on `LV_EVENT_DRAW_MAIN` via `lv_draw_vector`
  (`lvjb_widgets.c vector_draw_event_cb` → `lvjb_vector_draw`). Under NanoVG this is
  **already GPU-direct with NO readback**. GfxBench uses `El.canvas()`, so its canvas
  scenes were never bottlenecked by `lv_canvas` readback. The benchmark's remaining
  NanoVG gap is the **per-paint `glDrawArrays` flush** (inherent immediate-mode), and the
  earlier "transform 10.38→7.24 after readback fix" was **thermal noise** (SW also drifted
  3.30→5.11); the readback patch does not touch the VECTOR path.
- **`WidgetType.CANVAS` (wire 40) = `lv_canvas`** buffered draw target (`Canvas.buffer` +
  `DISPLAY_LIST` + `Canvas.export` → "C:<name>" image src; `CanvasExample`,
  `runtime/Canvas.java`). THIS is the path that calls `lv_canvas_finish_layer` →
  `on_layer_readback`. The step-1 single-`glReadPixels` patch benefits **this** path and
  `lv_snapshot`, not `El.canvas()`.

So "canvas GL path / Option B" really targets the **CANVAS(40) buffered canvas**: make its
display GPU-direct and defer readback to export/pixel-access. `El.canvas()` (VECTOR) needs
no change — it is already GPU-direct on both backends (SW renders the vector tasks to the
CPU display layer; NanoVG to the GPU display layer).

## 1. How LVGL + NanoVG do layers today (source-grounded)

LVGL offscreen rendering is built on `lv_layer_t` (`src/draw/lv_draw.c`
`lv_draw_layer_create`): each layer owns a CPU `lv_draw_buf_t` **and**, under NanoVG, a
GPU FBO cached in `lv_nanovg_fbo_cache` (`layer->user_data`, allocated on
`LV_EVENT_CHILD_CREATED` in `lv_draw_nanovg.c draw_event_cb`).

Two distinct layer consumers:

- **Transient compositing layers** — group opacity / blend / transform / clip subtrees.
  NanoVG renders them into their FBO and composites **GPU-to-GPU**:
  `lv_draw_nanovg_layer` takes the FBO's image handle
  (`lv_nanovg_fb_get_image_handle`) and draws it as an image quad
  (`lv_draw_nanovg_image`) with the layer's opa/blend/transform. **No CPU readback.**
  The binding's `DrawScope.withLayer` / `clipBegin(alpha<255)` compile to these offscreen
  sub-layers (D1d path); `lvjb_vector.c` explicitly keeps the offscreen-layer path for GPU
  backends ("GPU backends: keep the audited offscreen-layer path").

- **Canvas / snapshot layers** — expose CPU pixels. `lv_canvas_finish_layer`
  (`lv_canvas.c:443`) and `lv_snapshot.c:225` send `LV_EVENT_SCREEN_LOAD_START`, which
  triggers `on_layer_readback` (FBO → CPU `draw_buf`). The canvas then displays that CPU
  buffer as an image (`lv_image_set_src`). This readback is **inherent to exposing a CPU
  pixel buffer**, not to multi-layer compositing.

**Conclusion:** multi-layer buffering is *already* GPU-native (FBO stack + GPU
compositing) under NanoVG. Route 1 does not lose it. The only readback is the canvas /
snapshot CPU-exposure step — already optimized to a single `glReadPixels`
(`patches/lvgl-9.6.1-nanovg-readback.patch`).

## 2. Why the benchmark canvas scenes still pay readback

The binding renders every vector artboard through a top-level `lv_canvas`
(`lvjb_canvas.c canvas_render`: `lv_canvas_init_layer` → replay DisplayList →
`lv_canvas_finish_layer`). Even when the artboard is display-only, `finish_layer` reads
the FBO back to the canvas CPU buffer because `lv_canvas` is CPU-buffer-centric. The
inner `withLayer`/clip sub-layers composite on GPU without readback; only the final
canvas result reads back.

The binding's canvas pixel access is occasional, not per-frame: pixels are served via a
read-only fs driver (`c_read`) for image consumers, and `lv_canvas_get_image` for display.
There is **no per-frame Java canvas pixel-read API** (the port `get_pixel` reads the
*display*, not the canvas). So most canvas frames are display-only.

## 3. Design options (preserve canvas + multi-layer, cut readback)

### Option A — GPU-resident canvas, lazy readback (recommended)
Give `lv_canvas` a GPU-resident mode: back it with an FBO (NanoVG image handle) instead
of (or in addition to) a CPU `draw_buf`.
- Render the DisplayList into the canvas FBO; inner `withLayer`/clip use the existing FBO
  sub-layer stack (multi-layer preserved, GPU compositing).
- **Display the FBO texture directly** (`lv_draw_nanovg_image` with the FBO handle) — no
  per-frame readback for display-only frames.
- **Lazy readback**: populate the CPU `draw_buf` only when pixels are actually requested
  (`c_read` / `lv_canvas_get_image` data / snapshot). Cache a dirty flag; read back once
  per content change on first access, not every frame.
- Canvas API stays intact (pixel access still works); multi-layer stack unchanged.
- Cost: LVGL `lv_canvas` needs a GPU-backing mode + the binding sets image src to the FBO
  handle. Touches LVGL canvas (red-line exception, needs approval) + `lvjb_canvas.c`.

### Option B — binding bypasses lv_canvas for display-only artboards
Route 1 at the binding layer: artboards that don't need pixel access render the
DisplayList **directly into the display's GPU layer** (no `lv_canvas`, no readback);
inner `withLayer`/clip still create LVGL FBO sub-layers (multi-layer preserved).
Artboards that need pixel access keep `lv_canvas` + optimized readback.
- Pros: no LVGL canvas change; readback eliminated for the common display-only case.
- Cons: binding needs two artboard paths + a way to know if pixel access is required;
  the retained-buffer / fs-driver semantics of `lvjb_canvas` must be replicated for the
  GPU-direct path when pixels are later requested (fallback to canvas + readback).

### Option C — keep optimized CPU readback (status quo + step 1)
Multi-layer already GPU-native; canvas readback already single-`glReadPixels`. No further
change. Readback remains the inherent cost of CPU pixel exposure (≈ one GPU sync + memcpy
per canvas frame). Simplest, fully preserves canvas, but leaves the per-frame readback.

## 4. Multi-layer buffer management (common to A/B)

The FBO stack is managed by `lv_nanovg_fbo_cache` (size-keyed cache, RGBA textures):
- Layer create → `fbo_cache_get(w,h)` → bind FBO, render subtree.
- Layer composite → draw FBO texture as quad with opa/blend/transform → return to parent
  FBO (or display).
- Layer delete → `fbo_cache_release` (recycle).
Nested layers (withLayer inside withLayer) form a stack; each binds its own FBO, renders,
then composites back. This is exactly LVGL's existing layer lifecycle — route 1 reuses it
unchanged. The only new decision is whether the **top-level** artboard target is a CPU
canvas buffer (readback) or a GPU FBO/display (no readback).

## 5. Recommendation

**Option A** (GPU-resident canvas + lazy readback) best satisfies "走 GLES 且 canvas/多层
不缺失": multi-layer stays the existing FBO stack; canvas keeps its full pixel-access API;
display-only frames skip readback entirely; pixel access triggers a single cached
readback. It needs an LVGL `lv_canvas` GPU-backing mode (red-line exception — confirm) plus
`lvjb_canvas.c` adaptation. **Option B** is the lower-risk binding-only fallback if LVGL
canvas changes are not approved. Validate either with GfxBench (canvas scenes should
approach the widget-based `shadow` scene's NanoVG advantage, 1.8–2.3×).

## 6. Open questions for approval
1. Approve LVGL `lv_canvas` GPU-backing modification (Option A), or binding-only (Option B)?
2. Canvas pixel-access frequency in real apps — is lazy readback (A) worth the LVGL change,
   or is display-only bypass (B) sufficient?
3. Snapshot path (`lv_snapshot`) also reads back; keep optimized single-readback there.

## 7. Unifying SW and GL so the app is backend-agnostic

The app must not know whether SW (ThorVG/CPU) or NanoVG (GLES/GPU) renders. The
abstraction is layered, and most of it already exists:

```
Java app  (El / DrawScope / State)          <- backend-agnostic, never branches
   |  emits
DisplayList IR  (vector bytecode)           <- universal, backend-agnostic (exists)
   |  JNI batch
binding native render dispatch              <- THE abstraction boundary for route 1
   |  selects path by backend capability
   +-- SW path:  lv_canvas -> CPU layer, ThorVG rasterizes, NO readback (CPU native)
   +-- GL path:  GPU-direct FBO/display layer, NanoVG, lazy readback for pixel access
   |  both use
LVGL public API (lv_draw_vector / lv_draw_layer / lv_canvas)
   |  draw-unit dispatch (preference score)
SW draw unit (ThorVG)  /  NanoVG draw unit (GLES)
```

Key facts (source-grounded):
- The **DisplayList is already the universal IR**: the Java app emits the same vector
  bytecode regardless of backend. This is the primary unification — done.
- **LVGL dispatches widgets automatically**: `lv_conf_nanovg.h` enables BOTH
  `LV_USE_DRAW_SW=1` and `LV_USE_DRAW_NANOVG=1`; each draw task is claimed by the unit with
  the highest `preference_score` (SW 100, NanoVG 80). The binding's widget code uses LVGL
  public API and is already backend-agnostic.
- The binding **already branches on backend** for the clip fast-path
  (`lvjb_vector.c:877 #if !LV_USE_DRAW_SW` → GPU keeps the offscreen-layer path). So a
  backend-dispatched artboard path is consistent with existing design.
- Draw units expose a `name`/`idx` (`lv_draw_private.h`) and `lv_draw_get_unit_count()`
  exists — a **runtime capability query** is feasible (detect NanoVG unit + EGL context),
  so one binary can auto-select SW vs GL without the app knowing.

### Route-1 unification mechanism
`lvjb_canvas.c canvas_render` becomes backend-dispatched behind the unchanged
`El.canvas()` / DisplayList API:
1. **Capability query** at init: is a GPU draw unit (NanoVG) active with a valid EGL
   context? (runtime draw-unit query, or compile-time `LV_USE_DRAW_NANOVG` /
   `LVJB_HEADLESS_NANOVG` as today).
2. **GL available** → replay DisplayList into a GPU FBO / display layer (Option A/B);
   multi-layer `withLayer`/clip use LVGL FBO sub-layers; lazy readback only on pixel access.
3. **Else (SW)** → replay into `lv_canvas` CPU buffer (ThorVG); no readback (SW is CPU);
   multi-layer uses LVGL CPU sub-layers. Same canvas semantics.
4. Pixel access (`c_read` / `lv_canvas_get_image`) is the **unified lazy-readback trigger**
   on both paths: SW buffer is already CPU (zero cost); GL reads back once on demand.

The app writes one `El.canvas()` program; the binding picks SW-CPU or GL-FBO internally.
Multi-layer buffering is preserved on both (LVGL `lv_draw_layer` abstracts CPU vs FBO
sub-layers). Compile-time selection (build/cm vs build/cm-nv) already achieves app
transparency today; a runtime capability query makes a single binary auto-adapt.