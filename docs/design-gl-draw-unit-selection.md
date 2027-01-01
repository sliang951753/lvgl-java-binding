# Design: a GL draw unit that fully replaces SW — engine selection

Goal: a GL implementation with **full feature parity** with the SW (ThorVG) path —
multi-stop & conic gradients, dashed stroke, cap/join, blend modes, clip, patterns,
shadow/blur — and competitive performance. This document discusses LVGL-internal
modification, including a new GL-based `lv_draw_unit_t`.

## Requirements (perfect SW replacement)
- All vector features the SW path renders via ThorVG: linear/radial/**conic** gradients
  with **N stops**, stroke **dash**/cap/join/miter/trim, fill rules, blend modes, clip,
  image/pattern fill, shadow/blur.
- Performance ≥ SW on op-heavy scenes, > SW on pixel-heavy.
- LVGL draw-unit interface (`evaluate_cb`/`dispatch_cb`/`delete_cb`/`wait_for_finish_cb`).
- Target: Adreno 750, **OpenGL ES 3.2** (GLES 3.0 minimum), Termux aarch64, CMake
  FetchContent (no system packages).

## Why NanoVG cannot be the answer (current GL path)
Source-verified gaps: `lv_nanovg_grad_to_paint` uses only 2 gradient stops (multi-stop
ignored), no conic/sweep style; `draw_stroke` ignores `dash_pattern` (vector dash → solid);
per-paint stencil multi-pass flush (`glnvg__fill` 3 passes) makes op-heavy scenes slower than
ThorVG CPU. NanoVG is immediate-mode, semi-maintained; patching it to full parity is large
work for an architecture that still flushes per paint.

## Candidates

| engine | feature parity | perf | GLES3 | dependency/build | effort | verdict |
|---|---|---|---|---|---|---|
| **ThorVG GL (1.1.x)** | **identical to SW (same engine)** | **1.59× Skia** (2.25× linear-grad) | yes (ES3.0) | upgrade bundled 0.15.3→1.1.x | medium | **recommended** |
| Skia (Ganesh/Graphite) | full | good but < ThorVG GL | yes | huge dep, hard aarch64 cross-build | high | overkill |
| Custom batched GL unit | full (if built) | tunable | yes | none, but reimplement rasterizer | very high | reinvent wheel |
| Extend NanoVG | partial→full (hard) | limited (per-paint flush) | yes | already present | high | inferior ceiling |
| Vello / WebGPU | full | excellent | **no** (needs compute/Vulkan) | Rust + wgpu | high | wrong API for Adreno GLES |

## Recommendation: ThorVG GL backend + new `lv_draw_thorvg_gl` draw unit

ThorVG is the engine LVGL already uses for SW vector. Its **GL rasterizer** (mature in
v1.1.x; the bundled 0.15.3 has only a stub `tvgGlCanvas.cpp` gated by
`THORVG_GL_RASTER_SUPPORT`) renders the **same scene graph** to an FBO. Choosing it gives
**perfect feature parity by construction** — every `tvg_shape_*` call the SW path makes
(multi-stop gradient, conic, dash, cap/join, blend) works identically on GL.

Evidence (thorvg.org / releases):
- Backends: CPU/SIMD, **OpenGL/ES**, WebGL, WebGPU. Primitives: linear/radial/**conic**
  gradients, stroke width/joins/caps/**dash**/trimming.
- v1.1 redesigned the GPU pipeline to **reduce driver overhead** (directly addresses the
  per-paint flush problem); v1.1.3 added conic gradients + motion blur; dashed-join accuracy
  fixes; "1.59× Skia throughput across 14 GL workloads, 2.25× on linear-gradient".
- GL requires OpenGL 3.3 / **OpenGL ES 3.0** — Adreno 750 (ES 3.2) qualifies.

C API (newer ThorVG, `src/bindings/capi`):
```c
Tvg_Canvas c = tvg_glcanvas_create(op);
tvg_glcanvas_set_target(c, eglDisplay, eglSurface, eglContext, fboId, w, h, cs);
/* same scene-building as SW: tvg_shape_append_path / set_stroke_dash /
   set_linear_gradient / set_radial_gradient / ... */
tvg_canvas_push(c, paint);
tvg_canvas_draw(c, clear);
tvg_canvas_sync(c);
```

### Implementation outline
1. **Upgrade ThorVG** 0.15.3 → 1.1.x as a FetchContent external lib with the GL engine
   enabled (`engines=gl` / `THORVG_GL_RASTER_SUPPORT`); re-apply LVGL's integration shim
   (`add_lvgl_if.sh`, `lvgl_public.h`). Migrate LVGL's ThorVG C-API usage to the 1.1 split
   (`tvg_swcanvas_create` / `tvg_glcanvas_create` vs old `tvg_canvas_gen`).
2. **New draw unit** `native/.../lv_draw_thorvg_gl.c` mirroring `lv_draw_sw_vector.c`:
   build the ThorVG scene from `lv_vector_*_dsc_t` (reuse the SW path's dsc→tvg translation,
   which already handles dash/gradients/cap/join), but target a GL FBO via
   `tvg_glcanvas_set_target`. Register `evaluate_cb` (claim VECTOR tasks at a score that wins
   over NanoVG/SW), `dispatch_cb`, `delete_cb`, `wait_for_finish_cb`.
3. **EGL/FBO integration**: share the LVGL display's EGL context; render each layer to an FBO
   (reuse the NanoVG `lv_nanovg_fbo_cache` pattern or LVGL layer FBO), composite GPU-to-GPU.
   No CPU readback for display; readback only for canvas(40)/snapshot (step-1 single-readback).
4. **Dispatch**: prefer ThorVG-GL for VECTOR tasks; keep SW as fallback (no EGL) and for
   non-vector tasks. Retire NanoVG for vector once parity is proven.
5. **Regression**: feature-parity tests (multi-stop gradient, conic, dashed stroke, cap/join,
   blend) asserting GL pixels match SW within tolerance; GfxBench perf comparison; existing
   C/Java gates green.

### Risks / open questions
- ThorVG 0.15→1.1 API migration surface in LVGL (C-API split, gradient/stroke signatures).
- EGL context sharing between ThorVG GL canvas and the LVGL display driver; FBO color space
  (GL_RGBA8) vs LVGL ARGB8888 swizzle.
- ThorVG GL maturity on Adreno specifically (validate on-device early).
- Build: ThorVG GL needs GLES headers/libs (already linked for NanoVG port).
- License: ThorVG MIT (compatible).

## ThorVG GL backend limitations (verified against ThorVG 1.2 C API + releases)

Feature parity: v1.0 officially declares WebGL/GL and WebGPU **production-ready with full
feature parity** with the CPU backend ("all ThorVG Canvas capabilities, same visual quality").
GL supports linear/radial/**conic** gradients (N stops), stroke **dash**/cap/join/miter/trim,
17 blend methods, 11 mask methods, clip, Gaussian/motion blur, drop shadow, tint/tritone,
text. **Every NanoVG gap is covered.** The SVG "unsupported" list (animation/interactivity/
multimedia) is engine-wide, not GL-specific.

GL-specific caveats (NOT feature gaps, but integration/perf differences vs SW):
1. **Color space restricted**: `tvg_glcanvas_set_target` "only allows `TVG_COLORSPACE_ABGR8888S`
   as `GL_RGBA8`" (straight alpha, BGRA byte order). SW supports ABGR8888/ARGB8888/ABGR8888S/
   ARGB8888S. LVGL uses ARGB8888 (premultiplied) → the draw unit must swizzle + premultiply
   on readback/composite. Manageable, but a real conversion step.
2. **No smart render**: `tvg_glcanvas_create` "does not support `TVG_ENGINE_OPTION_SMART_RENDER`
   (ignored)". SW partial redraw benefits static UI; GL full-redraws the canvas. Note LVGL has
   its own display-level invalidation/partial redraw, so ThorVG-level smart render is partly
   redundant — but within a single vector artboard GL redraws everything.
3. **Blending needs an intermediate target** (issue #1917): SW reads the destination buffer
   directly; GL composites via an extra render target/blit (v1.1.4 accelerated common blend
   modes; `EXT_shader_framebuffer_fetch` can avoid the extra pass where available).
4. **Maturity**: GL is production-ready (v1.0+) but SW is the reference implementation; GL
   quality fixes are ongoing (single-stop gradients, dashed joins, blur sampling). Validate
   on Adreno 750 early.
5. **WebGPU is the flagship** (full parity + ~1.8× GL throughput) but requires compute/Vulkan-
   class API — **not available via GLES** on Adreno, so GL is the GLES-compatible choice.

### Can GL perfectly replace SW?
- **Functionally: yes** — full feature parity (v1.0+), all vector features the binding uses.
- **Not a 100% drop-in**: color-space conversion (ABGR8888S↔ARGB8888), no ThorVG-level partial
  redraw, blending intermediate target. These are integration/perf caveats, not missing features.
- Net: GL can replace SW for the binding's vector rendering with a conversion shim + acceptance
  of full-artboard redraw; SW remains the fallback for no-EGL and as the quality reference.

## Conclusion

**ThorVG GL is the only candidate that delivers perfect SW feature parity by construction**
(same engine, GL rasterizer), with mature GPU performance that beats Skia and a GLES 3.0
requirement the Adreno 750 meets. The work is a ThorVG upgrade + a new `lv_draw_thorvg_gl`
draw unit mirroring the SW vector path, not a from-scratch renderer. Skia/custom/NanoVG-extend
are inferior on parity, effort, or performance ceiling; Vello/WebGPU need an API the target
GPU does not expose via GLES. The GL caveats (color space, no smart render, blending target)
are integration concerns to handle in the draw unit, not feature blockers.