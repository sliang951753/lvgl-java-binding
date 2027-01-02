#ifndef LVJB_LOTTIE_GL_H
#define LVJB_LOTTIE_GL_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * External ThorVG 1.1.4 Lottie widget backed by an lv_canvas, used when
 * LV_USE_DRAW_THORVG_GL=1 (where LVGL's internal ThorVG 0.15 is disabled).
 */
lv_obj_t *lvjb_lottie_gl_create(lv_obj_t *parent);
bool      lvjb_lottie_gl_set_size(lv_obj_t *o, int32_t w, int32_t h);
bool      lvjb_lottie_gl_set_src_file(lv_obj_t *o, const char *lv_fs_path);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_LOTTIE_GL_H */
