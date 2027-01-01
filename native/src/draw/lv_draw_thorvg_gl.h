/**
 * @file lv_draw_thorvg_gl.h
 * ThorVG GL draw unit: renders LVGL VECTOR tasks via ThorVG's OpenGL/ES engine
 * into an FBO, then reads back into the layer's CPU draw buffer. Lets LVGL drop
 * the SW/ThorVG vector path (LV_USE_THORVG=0) while keeping GPU vector rendering.
 */
#ifndef LV_DRAW_THORVG_GL_H
#define LV_DRAW_THORVG_GL_H

#ifdef __cplusplus
extern "C" {
#endif

#include "lvgl.h"

#if LV_USE_DRAW_THORVG_GL

/** Register the ThorVG GL draw unit. Call after lv_init() with a current EGL
 *  GLES3 context. Claims LV_DRAW_TASK_TYPE_VECTOR tasks. */
void lv_draw_thorvg_gl_init(void);

/* Zero-copy display: register the display's CPU draw_buf data pointer so the draw
 * unit keeps that layer GPU-resident (no readback). After rendering, query the
 * display layer's FBO texture and blit it to the presentable surface (GPU->GPU). */
void lv_draw_thorvg_gl_set_display_buf(const void * data);
unsigned int lv_draw_thorvg_gl_display_texture(int * w, int * h);

#endif /*LV_USE_DRAW_THORVG_GL*/

#ifdef __cplusplus
}
#endif

#endif /*LV_DRAW_THORVG_GL_H*/