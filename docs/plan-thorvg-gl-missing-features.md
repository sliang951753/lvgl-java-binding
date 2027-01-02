# Plan: Missing ThorVG GL Draw Unit Features + Per-Feature GL vs SW Benchmark & CPU Gate

> **Design gate (`AGENTS.md` §7):** Please review and approve this plan (including the open
> questions in §5) before implementation begins. Each milestone lands as one self-contained
> batch: C implementation + headless GL conformance test (`test_bridge` / `test_clip` /
> `test_paint_gaps`) + `RenderBenchApp` benchmark suite + GL vs SW latency & CPU-usage
> comparison + `docs/design.md` lesson.

---

## 1. Current Baseline & Gap Inventory

On `win-headless-gl` (`LVJB_PORT=headless`, `LVJB_DRAW_THORVG_GL=ON`), `batch_applier`,
`clip_conformance` (20/20), `paint_gaps` (13/13), and `focus_group` all pass. `bridge_and_wire`
has **10 remaining failures**, mapping cleanly to 4 unimplemented GL draw-unit capabilities
(plus 1 Lottie config item and 1 timing check):

| # | Missing Capability | LVGL 9.6.1 Header Reference | Failing `test_bridge.c` Assertions | Priority |
|---|---|---|---|---|
| **M1** | `LV_DRAW_TASK_TYPE_MASK_RECTANGLE` | `include/lvgl/draw/lv_draw_mask.h:29-41` (`lv_draw_mask_rect_dsc_t`: `area`, `radius`, `keep_outside`) | `D4:2642`, `D1e:3793`, `D2:3910` (3 fails) | **P0** |
| **M2** | `LV_DRAW_TASK_TYPE_BLUR` | `include/lvgl/draw/lv_draw_blur.h:30-48` (`lv_draw_blur_dsc_t`: `blur_radius`, `corner_radius`, `quality`) | `D1e:3768, 3772, 3773` (3 fails) | **P0** |
| **M3** | `LV_VECTOR_DRAW_STYLE_PATTERN` matrix & spread | `include/lvgl/draw/lv_draw_vector.h:71-91`, `src/draw/lv_draw_vector_private.h` (`dsc->matrix`, `dsc->fill_units`, `dsc->img_dsc`) | `D3:4182, 4184` (2 fails) | **P1** |
| **M4** | Image recolor (`recolor_opa`), tiling (`tile`), & radial/conical fill gradients | `include/lvgl/draw/lv_draw_image.h:61-95` (`recolor`, `recolor_opa`, `tile`, `image_area`); `lv_grad_dsc_t` (`LV_GRAD_DIR_RADIAL`, `LV_GRAD_DIR_CONICAL`) | Visual parity with SW across widgets/themes | **P1** |
| **M5** | `LV_USE_LOTTIE` parity (or GL test gating) | `native/lv_conf_thorvg_gl.h:135` (`LV_USE_THORVG_INTERNAL=0`) | `W4:1763` (1 fail) | **P2** |
| **M6** | Process CPU usage + GPU/SW automated benchmark harness | `RenderBenchApp` + `bench_widgets` | Target: GL **faster** AND **lower CPU%** than SW on every suite | **Cross-cutting (M0 → M4)** |

*(Note: `W5d:5205` `lv_arc_get_value(arc) == 100` is an anim-timing check unrelated to drawing; we will verify it separately in M1.)*

---

## 2. Performance & CPU-Usage Benchmark Methodology (M0 — Prerequisite)

Before implementing M1–M4, add a lightweight, zero-overhead **CPU time + wall time** reporter
to `RenderBenchApp` and `bench_widgets` so every milestone verifies BOTH **frame latency (ms / FPS)**
AND **CPU utilization (%)**:

1. **Java (`RenderBenchApp`):**
   - Use `java.lang.management`? **NO** — `AGENTS.md` §1 enforces **`java.base` ONLY** (`jdeps` gate)!
   - Instead, measure CPU usage in the benchmark runner script (`tools/bench-compare.ps1` on Windows
     via `Get-Process` `.TotalProcessorTime` delta ÷ wall time ÷ logical cores, or native `PERF`
     + `GetProcessTimes` / `getrusage(RUSAGE_SELF)` printed when `LVJB_PERF=1` in `lvjb_bridge.c`).
   - Adding `cpu_ms` (`GetProcessTimes` on Win32, `getrusage` on POSIX) to the existing
     `LVJB_PERF=1` line in `lvjb_bridge.c` requires **zero JNI changes** and **zero Java deps**!
2. **Comparison table per milestone:**
   For every new feature suite (at `HIGH` density, 1280×720, 60 frames), record:
   - `GL native ms/frame` vs `SW native ms/frame` (target: **GL < SW**)
   - `GL process CPU ms/frame` vs `SW process CPU ms/frame` (target: **GL < SW**)
   - `GL FPS` vs `SW FPS` (uncapped `bench_*` + interactive `RenderBenchApp`)

---

## 3. Feature-by-Feature Implementation Plan

### Milestone 1: `LV_DRAW_TASK_TYPE_MASK_RECTANGLE` (GPU Rounded-Rect Clip & Clear-Outside)
- **Semantics (`lv_draw_mask.h:29-41`):**
  - `dsc->area`: mask rectangle in screen coordinates; `dsc->radius`: corner radius (clamped to `min(w,h)/2`).
  - `keep_outside == 0`: pixels **outside** the rounded rect are cleared to transparent (`RGBA = 0,0,0,0`), while pixels **inside** remain untouched (including rounded corners).
  - `keep_outside == 1`: pixels outside `dsc->area` are untouched; only the rounded-corner cutouts inside `dsc->area` are cleared.
- **GPU Implementation (zero CPU readback):**
  - **On scene-backed transient sub-layers (`u->scene && !u->canvas`):**
    Wrap the existing children of `u->scene` (or apply `tvg_paint_set_clip(u->scene, mask_shape)`) with a rounded-rect `Tvg_Paint` (`tvg_shape_append_rect` with `dsc->area` & `clamp_radius(dsc->radius, w, h)`). Because `u->scene` is composited directly onto the parent canvas, clipping `u->scene` clears outside pixels to transparent on GPU in **1 stencil pass, 0 FBOs, 0 `glReadPixels`**!
  - **On FBO-backed layers (`u->canvas != NULL`, e.g. display layer or `lv_canvas`):**
    Flush queued ThorVG paints into the FBO, then run a tiny **GLES 3.0 SDF rounded-rect mask shader** directly on the FBO (`glBlendFunc(GL_ZERO, GL_SRC_ALPHA)` multiplying destination alpha & RGB by the anti-aliased inside-SDF alpha, with `keep_outside` uniform).
    - Zero CPU readback, zero extra FBO allocation, sub-0.05 ms on GPU (vs SW's per-pixel software mask loop).
- **Verification & Benchmark:**
  - `test_bridge`: `D4:2642`, `D1e:3793`, `D2:3910` all turn **GREEN**.
  - `RenderBenchApp`: add rounded-mask clip cards + `MASK_RECT` overlays to `PRIMITIVES` / `TRANSFORMS` and compare GL vs SW latency & CPU%.

### Milestone 2: `LV_DRAW_TASK_TYPE_BLUR` (GPU Dual-Pass Separable Blur)
- **Semantics (`lv_draw_blur.h:30-48`):**
  - Blurs the **existing framebuffer contents** inside `t->area` (clipped by `t->clip_area`) with `blur_radius` and optional `corner_radius`, without modifying pixels outside `t->area`.
- **GPU Implementation (zero CPU readback):**
  - Flush queued ThorVG paints into the current FBO (for scene-backed sub-layers, materialize/render into an FBO or apply `tvg_scene_add_effect_gaussian_blur` when the blur covers the whole scene).
  - Run a **2-pass separable Kawase / Gaussian blur** in GLES 3.0 using a persistent ping-pong scratch texture (`g_blur_fbo` / `g_blur_tex`, allocated lazily and reused across frames — no per-frame texture churn!):
    1. **Pass 1 (Horizontal):** Sample the target FBO's texture inside the padded `t->area` (clamped to `t->area` edges so outside pixels don't bleed in) into `g_blur_fbo` (at half-res when `blur_radius >= 8` for 4× fewer fragment shader invocations!).
    2. **Pass 2 (Vertical + Rounded-Corner Composite):** Sample `g_blur_tex` vertically back into the target FBO inside `t->area` with SDF `corner_radius` edge AA.
  - **Expected perf:** GPU separable blur on a 300×200 glassmorphic card takes **~0.15–0.30 ms** and **~0% CPU**, whereas SW CPU box-blur takes **5–15 ms** at 100% single-core CPU (**20–50× GPU advantage**!).
- **Verification & Benchmark:**
  - `test_bridge`: `D1e:3768, 3772, 3773` all turn **GREEN**.
  - `RenderBenchApp`: add a **`BLUR_GLASS`** benchmark section/suite (frosted-glass cards with animated backdrop + `BLUR` + `MASK_RECT` + `BOX_SHADOW`) and compare GL vs SW latency & CPU%.

### Milestone 3: `LV_VECTOR_DRAW_STYLE_PATTERN` Transform (`dsc->matrix`) & GPU Texture Tiling
- **Semantics (`lv_draw_vector.h:71-91`):**
  - Currently `set_fill()` in `lv_draw_thorvg_gl.c:252-295` tiles the decoded image on **CPU** into a freshly `malloc`'d `tw × th` RGBA buffer every frame and **ignores `dsc->matrix`** (failing `D3:4182, 4184`).
- **GPU Implementation:**
  - Cache the source pattern image via `image_cache_get()` / `image_cache_put()` (reusing the persistent `TextureMgr` GPU texture!).
  - Apply `dsc->matrix` (composed with the shape's transform/bounds according to `dsc->fill_units`: `OBJECT_BOUNDING_BOX` vs `USER_SPACE_ON_USE`) via `tvg_paint_set_transform(img, &mtx)` instead of CPU pixel-by-pixel tiling!
  - For repeating patterns (`spread == REPEAT` / `REFLECT`), either tile small patterns into a cached `Tvg_Scene` of duplicated `proto` pictures (0 CPU pixel copies, 1 shared GPU texture) or use a GLES `GL_REPEAT` quad pass.
- **Verification & Benchmark:**
  - `test_bridge`: `D3:4182, 4184` turn **GREEN**.
  - `RenderBenchApp`: exercise transformed & animated vector pattern fills in `VECTOR` suite and compare GL vs SW latency & CPU%.

### Milestone 4: Image Recolor (`recolor_opa`), Tiling (`tile`), & Radial/Conical Fill Gradients
- **Semantics:**
  - `lv_draw_image_dsc_t::recolor` + `recolor_opa` (`lv_draw_image.h:61-65`): tint image RGB toward `recolor` by `recolor_opa` while preserving alpha (also colors `LV_COLOR_FORMAT_A8` masks).
  - `lv_draw_image_dsc_t::tile` (`lv_draw_image.h:82, 95`): repeat image across `dsc->image_area` using duplicated `proto` pictures (1 shared GPU texture).
  - `LV_GRAD_DIR_RADIAL` / `LV_GRAD_DIR_CONICAL` in `make_fill_grad()`: map `LV_GRAD_DIR_RADIAL` directly to `tvg_radial_gradient_new()` (zero CPU cost).
- **GPU Implementation:**
  - Include `(recolor, recolor_opa)` in `image_cache` key (or use ThorVG's `tvg_scene_add_effect_tint` / fast premul tint during cache population) and add `LV_COLOR_FORMAT_A8` support to `convert_image_to_premul_abgr()`.
  - Implement `dsc->tile` by emitting a `Tvg_Scene` of `tvg_paint_duplicate(proto)` tiles clipped to `t->area`.
- **Verification & Benchmark:**
  - Extend `IMAGES` and `PRIMITIVES` suites in `RenderBenchApp` with tinted/recolored icons, tiled backgrounds, and radial gradients; compare GL vs SW latency & CPU%.

### Milestone 5: `LV_USE_LOTTIE` Parity (`W4:1763`)
- Evaluate enabling ThorVG 1.1.4's external `lottie` loader (`-Dloaders=ttf,lottie` in `tools/build_thorvg_win.py` / `CMakeLists.txt`) vs wiring `lv_lottie` to external ThorVG CAPI, OR documenting `LV_USE_LOTTIE` as SW-only when `LV_USE_THORVG_INTERNAL=0` and gating `W4:1763` cleanly.

---

## 4. Execution Order & Definition of Done per Milestone
For **each** milestone (M0 → M1 → M2 → M3 → M4 → M5):
1. Implement in `native/src/draw/lv_draw_thorvg_gl.c` (keeping public-API-only LVGL in core/port/test, zero C→Java upcalls, zero extra JNI methods).
2. Rebuild **both** `build/win-headless-gl` and `build/win-sdl-egl`.
3. Verify `ctest --test-dir build/win-headless-gl -C Release` (watching `bridge_and_wire` failures drop milestone-by-milestone to **0**).
4. Add/extend benchmark case in `RenderBenchApp` + unit test in `RenderBenchTest`.
5. Run `tools/run-java-tests.ps1` (full JUnit 5 + `java.base` only) and `RenderBenchApp` GL vs SW comparison (recording frame ms, FPS, and CPU ms/frame).
6. Update `docs/design.md` + `docs/thorvg-gl-integration-lessons.md`, commit, and push to `se` and `origin`.

---

## 5. Open Questions for Approval
1. **Blur quality vs speed (M2):** For `LV_DRAW_TASK_TYPE_BLUR` when `blur_radius >= 8`, is a half-resolution 2-pass separable Gaussian/Kawase blur acceptable (4× faster on GPU, visually smooth, passes `D1e` interior average + outside preservation checks), or do you prefer full-resolution only?
2. **Lottie on GL builds (M5):** Do you want us to wire `lv_lottie` to external ThorVG 1.1.4 (`-Dloaders=ttf,lottie`), or keep Lottie disabled on `thorvg_gl` builds and gate `W4:1763` on `#if LV_USE_LOTTIE`?
3. **CPU measurement (M0):** Is printing `cpu=%.2f ms/frame` alongside `PERF avg=... ms/frame` in `lvjb_bridge.c` (via `GetProcessTimes` / `getrusage`, env-gated by `LVJB_PERF=1`, zero JNI changes) sufficient for the GL vs SW CPU usage comparison?
