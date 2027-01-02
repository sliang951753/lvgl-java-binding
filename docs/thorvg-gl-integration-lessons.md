# ThorVG GL draw unit — integration problems and their root causes

Problems hit while replacing LVGL 9.6.1's SW draw unit with a ThorVG GL unit on
Adreno 750 (Termux aarch64), with the Java layer unchanged. Each entry is
**symptom → root cause → fix**, so the next person recognises the class instead of
re-debugging it. Code lives in `native/src/draw/lv_draw_thorvg_gl.c`; the vendored
LVGL tree is never patched.

Related: [`design-gl-draw-unit-selection.md`](design-gl-draw-unit-selection.md)
(engine choice), [`lvgl-bugs.md`](lvgl-bugs.md) (upstream LVGL defects).

---

## 1. Clipping is per TASK, never per layer

**Symptom.** Dragging the canvas erased the toolbar it passed over, and the erased
widgets never came back. Separately, a whole panel (Inspector) disappeared.

**Root cause.** The unit never read `lv_draw_task_t::clip_area`. LVGL snapshots the
clip when the task is created and its header explicitly warns that
`layer->_clip_area` **changes as later tasks are added**, so it must not be read
while drawing.

- Ignoring the clip: a background FILL whose geometry spans the layer paints the
  entire screen. LVGL only re-renders objects inside the dirty area, so everything
  outside is wiped and never redrawn.
- Setting one canvas viewport from `layer->_clip_area`: over-clips tasks whose own
  clip is larger, hiding whole panels.

**Fix.** Per task, intersect `t->clip_area` with `layer->buf_area`, convert to
layer-local coordinates, and attach a rectangular ThorVG clipper to **every**
paint (`tvg_paint_set_clip`; the clipper must be a Shape and belongs to one paint).
Route all `tvg_canvas_add` calls through one helper so no site is missed. The layer
background load in `start_layer` is not task-clipped.

**Gate.** `native/test/test_clip.c` — same source and assertions on the SW and GL
headless ports, 20 checks over rect / thick line / arc / vector circle / concave
star × solid / linear / radial fills, each straddling a canvas edge. Asserts both
directions: outside stays background (under-clip) and inside stays painted
(over-clip).

## 2. A GPU unit wants FULL render mode, not DIRECT

**Symptom.** A recurring family of clip, tile and blank-frame bugs.

**Root cause.** DIRECT means "redraw only the dirty area, keep the rest of the
buffer". A unit that keeps content in a never-cleared GPU FBO and never writes the
CPU buffer violates that contract; the mismatch is the common root of those bugs.

**Fix.** `LV_DISPLAY_RENDER_MODE_FULL` on the display ports: any invalidation
re-renders the whole screen and flushes once. Idle still costs nothing because
LVGL skips refresh when nothing is invalidated. Cost: a 1 Hz perf-overlay text
update now triggers a full-screen redraw (~2% CPU on a 2244×945 scene).

## 3. A gradient must not be transformed with the paint's matrix

**Symptom.** A hard horizontal seam across the colour picker's saturation/value
field, where three stacked round-rect gradients must composite smoothly.

**Root cause.** The subtask callback applies the combined scope matrix to the
paint, then passed that **same** matrix to the fill gradient. ThorVG composes the
gradient transform on top of the paint transform, so the ramp was transformed
twice and shifted relative to its shape.

**Fix.** Use the fill descriptor's own matrix, exactly as LVGL's SW vector renderer
does (`_set_paint_fill_gradient(obj, grad, &dsc->matrix)`) and as the stroke path
already did. Measured at 5% fuzz: picker 3.82% → 0.19%, polygon/gradient probe
1.41% → 0.28% — the same bug also degraded polygon gradients.

**Same class.** `make_fill_grad` computed endpoints from the absolute task area
while the shape was built in layer-local coordinates. Offset both by the same
origin, or any layer not rooted at (0,0) gets a shifted ramp.

## 4. A shared scratch buffer is not a layer background

**Symptom.** Text disappeared as soon as it was rotated.

**Root cause.** Rotated text is drawn into a transient sub-layer
(`lv_draw_layer_create` → `lv_draw_label` → `lv_draw_layer`). `start_layer` uploaded
`layer->draw_buf` into a **shared** readback scratch and then added it as a
background picture for every non-display layer. LVGL allocates a sub-layer's CPU
buffer lazily, so with `draw_buf == NULL` the upload was skipped and the sub-layer
received the **previous** layer's pixels — the whole display background — as an
opaque background.

Evidence: immediately after the sub-layer's own flush its FBO read back `FFFFFFFF`
at every probe point; after the fix it is transparent with only glyph pixels
non-zero (349 of 1298, mean alpha 40).

**Fix.** Gate the background on the upload actually happening for THIS layer.

## 5. Do not guard task rendering on `layer->draw_buf`

**Symptom.** Same vanished rotated text; the sub-layer's LABEL task never ran.

**Root cause.** `render_task` returned early when `layer->draw_buf` was NULL. The
GPU path renders into the layer FBO and never needs the CPU buffer, so that guard
silently discarded **every** task targeting a lazily-allocated layer.

**Fix.** Drop the `draw_buf` condition.

## 6. Rasterize a child layer before reading its FBO

**Symptom.** Compositing a sub-layer produced stale content.

**Root cause.** Paints are only **queued** in a ThorVG canvas until
`tvg_canvas_draw` + `tvg_canvas_sync`. LVGL can composite a layer before flushing
it, so reading its FBO first returns whatever the (possibly recycled) FBO handle
held.

**Fix.** Keep a lookup-only canvas finder — the acquire path clears queued paints —
and draw+sync the child before `glReadPixels`.

## 7. Apply image/layer transforms, not just translation

**Symptom.** Rotated or scaled shapes/text landed axis-aligned in the wrong place
and were then clipped away. A whole-screen scale rendered black.

**Root cause.** `build_image` and `build_layer` only called
`tvg_paint_translate`, dropping `rotation`, `scale_x/y` and `pivot`.

**Fix.** Mirror LVGL's own `lv_draw_nanovg_image.c::image_dsc_to_matrix()`:
translate to the destination, translate by pivot, rotate (`rotation` is in 0.1°
units), scale by `scale / LV_SCALE_NONE`, translate back by −pivot.

## 8. PATTERN fill without a composite API

**Symptom.** Pattern-filled shapes rendered with no fill at all.

**Root cause.** `set_fill` had no `LV_VECTOR_DRAW_STYLE_PATTERN` branch. LVGL's SW
renderer implements it with `tvg_paint_set_composite_method(img, shape,
CLIP_PATH)` — **which this ThorVG C API version does not expose**.

**Fix.** Tile the decoded image over the shape's AABB into one picture, then
`tvg_paint_set_clip(img, tvg_paint_duplicate(shape))`. Leave the shape itself
unfilled so only its stroke shows. Note `tvg_picture_load_raw` takes a colorspace
argument in this version (LVGL's bundled ThorVG does not); LVGL ARGB8888 with
`args.premultiply = 1` maps to `TVG_COLORSPACE_ARGB8888`.

## 9. Glyph bitmap source, stride and ownership

**Symptom.** Faint, garbled or missing text; colour glyphs rotated 90°.

**Root causes, three distinct ones.**
- `lv_font_get_glyph_bitmap` expands A1/A2/A4 into A8 and returns a
  `lv_draw_buf_t`. The stride must come from `_draw_buf->header.stride`, not the
  font's packed stride, and the size from `header.w/h` (`box_w` can be an advance).
- FreeType ignores the passed `_draw_buf` and returns its cache node's buffer, so
  read from the **returned** buffer. Its format is `LV_FONT_GLYPH_FORMAT_IMAGE`,
  which must be accepted alongside the A* formats.
- `tvg_picture_load_pixels(..., user_owned)` — passing Borrow and then freeing the
  buffer means the deferred canvas draw samples freed memory. Pass Transfer and do
  not free on success.

## 10. Layer FBOs leak unless the unit releases them

**Symptom.** GPU memory grew per frame.

**Root cause.** LVGL frees layers without notifying the draw unit, so an FBO stashed
in `layer->user_data` is never released.

**Fix.** Release at the points where the content is consumed (`flush_layer`, and
`build_layer` when compositing a child). Verify with a live counter, not by
eyeballing memory: steady state must be `live=1` while `total` grows.

## 11. Never destroy and recreate the renderer canvas per frame

**Symptom.** 36 FPS / 184 ms per frame for a scene with only a handful of paints.

**Root cause.** A ThorVG `GlRenderer` compiles and links ~10 shader programs when a
canvas is created. Doing that every frame cost 20–32 ms of draw for 5 paints.

**Fix.** Cache canvases keyed by target FBO and only
`tvg_canvas_remove(cv, NULL)` to drop the previous frame's paints.
Measured **36 FPS / 184 ms → ~98 FPS / 3 ms** on the same scene.

## 12. Key the display FBO on the display BUFFER, not the layer

**Symptom.** Only a strip of the frame reached the screen.

**Root cause.** With tiled rendering, `tile_layers` share the display buffer.
Keying on the layer pointer creates one FBO per tile and publishes the last tile's
strip as the display texture.

## 13. Present trailing flushes from the port

**Symptom.** An app that went idle right after mount showed a blank frame; content
appeared only after a manual interaction.

**Root cause.** LVGL's `flush_cb` can run before the draw unit's final display
flush, so the last content never reaches the screen.

**Fix.** The port presents from its event timer when the display is marked dirty.

## 14. Pixel format and orientation

**Symptom.** All-black output; later, a vertically mirrored image with inverted
colours.

**Root cause / fix.** `GL_BGRA_EXT` upload is not usable here; swizzle R/B on the
CPU and flip Y for the GL origin. The zero-copy display path blits the FBO texture
directly and skips the CPU round trip; only CPU boundaries read back.

## 15. Config gates that break the build or the goldens

- `LV_USE_PERF_MONITOR_LOG_MODE` and `_POS` must sit in the **same** `#ifdef`
  branch as `LV_USE_PERF_MONITOR`, or a headless build trips LVGL's Kconfig
  dependency `#error`.
- The perf overlay draws an extra label and **perturbs pixel goldens**; enable it
  only for display ports via a CMake flag. LOG_MODE 1 (stderr logs) and 0
  (on-screen overlay) are mutually exclusive.
- `LV_USE_LOTTIE` requires LVGL's internal ThorVG, which conflicts with
  `LV_USE_THORVG 0`. Solved in M5 (`native/src/draw/lvjb_lottie_thorvg.c`): external
  ThorVG 1.1.4 builds with `-Dloaders=ttf,lottie` and drives `Tvg_Animation` directly
  into an `lv_canvas` widget behind `vt_lottie` (public LVGL API only).

## 16. Measurement and reproduction hygiene

These cost more time than the bugs themselves.

- **Compare at native resolution.** Downscaling makes text look faint/broken and
  invites a wrong root-cause hunt (glyph stride) when the glyphs are fine.
- **Compare the same kind of frame.** An idle SW frame reports render = 0 and is
  not comparable to a GL redraw frame.
- **Isolated C fixtures may not reproduce app bugs.** Polygon gradient, rotated
  label and alpha gradient all passed on both ports in a hand-written fixture
  while the app was visibly broken. Drive the **real** draw lambdas:
  `PaintGapsProbe` / `PaintPickerProbe` mount the actual Paint views, and
  `tools/run-paint-probe.sh` pixel-diffs the two ports.
- **A hand-built `lv_image_dsc_t` does not reach LVGL's SW vector PATTERN path**,
  so it cannot serve as a same-assertions baseline; pattern is gated by the probe.
- **Dump timing.** A seconds-based dump misses frames when the app goes idle after
  self-test; use a presentation-count trigger, or dump every flush and keep the last.
- **Intermittent headless-GPU test failures are usually contention.** A live
  interactive app holding the Adreno EGL context makes headless GL tests fail
  intermittently; the suite is stable once no GUI app runs. Do not write this off
  as a stale or mid-relink binary — kill the GUI app by exact PID and re-run
  repeatedly before attributing the flake.

## 17. Production parity status (`LV_USE_DRAW_SW=0`) & documented minor exclusions

`lv_draw_thorvg_gl.c` now implements **all 13 LVGL 9.6.1 draw task types** natively
on OpenGL ES 3.0 with `LV_USE_DRAW_SW=0` (verified by `native/test/test_gl_conformance.c`
running 56 identical assertions across SW headless and GL headless):
- `FILL` (solid, rounded pill, `HOR`/`VER`/`LINEAR`/`RADIAL`/`CONICAL` + `lv_pct_to_px`),
  `BORDER` (full & partial sides), `BOX_SHADOW` (half-res GPU-cached analytical SDF),
  `ARC` (0° empty guard, outer-radius centerline, `rounded` cap, 360° ring),
  `LINE` (dashed phase, polyline pen-up gaps), `TRIANGLE`, `LABEL` (batched & GPU-cached),
  `LETTER` (incl. per-glyph baseline pivot rotation), `IMAGE` (`ARGB8888`, `PREMUL`,
  `XRGB8888`, `RGB888`, `RGB565`, `A8`+`recolor_opa`, `tile`, `rotation`/`scale`/`skew`,
  `ADDITIVE`/`MULTIPLY`/`DIFFERENCE`), `MASK_RECTANGLE` (scene clip + GLES SDF mask shader),
  `BLUR` (2-pass separable GLES Gaussian blur + sub-layer scene blur),
  `LAYER` (zero-readback `Tvg_Scene` transient sub-layers + FBO readback for `lv_canvas`),
  and `VECTOR` (paths, even-odd, linear/radial gradients, GPU-cached `PATTERN`, blends,
  and per-subtask `scissor_area`).

Intentional minor exclusions (rare legacy SW descriptor fields unused by modern UI / binding):
- `lv_draw_image_dsc_t::colorkey` & `bitmap_mask_src` (use `ARGB8888`/`A8` alpha or `MASK_RECTANGLE`)
- `lv_draw_arc_dsc_t::img_src` (image-textured arc stroke)
- `lv_draw_image_dsc_t::clip_radius` & `sup` (use container `clip_corner` / `MASK_RECTANGLE`)
- `LV_BLEND_MODE_SUBTRACTIVE` (ThorVG supports `NORMAL`, `ADD`, `MULTIPLY`, `SCREEN`, `DIFFERENCE`)
- Sub-byte unexpanded bitmap fonts (`A1`/`A2`/`A4` raw non-A8 buffers; FreeType and LVGL
  standard `Montserrat` fonts deliver `A8` bitmaps)
- `lv_canvas` → `lv_image` still performs one CPU readback at `lv_canvas_finish_layer`
  because `lv_canvas` owns a CPU `lv_draw_buf_t` and ThorVG's C API has no external
  `GLuint` texture import entry point.
- SW-side note: a rotated polygon with a gradient fill degrades to solid on SW while GL
  renders the true transformed gradient. Do not "fix" GL to match that.