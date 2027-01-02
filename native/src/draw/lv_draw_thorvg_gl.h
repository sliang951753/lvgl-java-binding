/**
 * @file lv_draw_thorvg_gl.h
 * ThorVG GL draw unit: full GPU OpenGL ES 3.0 draw unit for LVGL 9.6.1
 * covering all 13 draw task types (standalone replacement with LV_USE_DRAW_SW=0).
 * Display layers stay GPU-resident (zero-copy FBO texture presentation),
 * transient sub-layers compose via Tvg_Scene without FBO readback, and CPU-backed
 * layers (lv_canvas / headless tests) use batched single-pass glReadPixels.
 */
#ifndef LV_DRAW_THORVG_GL_H
#define LV_DRAW_THORVG_GL_H

#ifdef __cplusplus
extern "C" {
#endif

#include "lvgl.h"

#if LV_USE_DRAW_THORVG_GL

/** Register the ThorVG GL draw unit. Call after lv_init() with a current EGL
 *  GLES3 context. Claims all 13 LVGL draw task types. */
void lv_draw_thorvg_gl_init(void);

/** Release all GPU FBOs, textures, shaders, ThorVG GL canvases, and LRU caches
 *  bound to the current EGL/GLES3 context. Call from the display port's deinit
 *  WHILE the context is still current (before eglDestroyContext / SDL_GL_DeleteContext). */
void lv_draw_thorvg_gl_release_context(void);

/* Zero-copy display: register the display's CPU draw_buf data pointer so the draw
 * unit keeps that layer GPU-resident (no readback). After rendering, query the
 * display layer's FBO texture and blit it to the presentable surface (GPU->GPU). */
void lv_draw_thorvg_gl_set_display_buf(const void * data);
unsigned int lv_draw_thorvg_gl_display_texture(int * w, int * h);
/* True (once) if the display FBO was redrawn since the last call. LVGL's flush_cb
 * can run BEFORE the draw unit's final display flush of a refresh, so the last
 * content would never reach the surface and an idle app stays blank. The port
 * polls this from its event timer to present that trailing flush. */
int lv_draw_thorvg_gl_display_dirty(void);

#endif /*LV_USE_DRAW_THORVG_GL*/

#ifdef __cplusplus
}
#endif

#endif /*LV_DRAW_THORVG_GL_H*/