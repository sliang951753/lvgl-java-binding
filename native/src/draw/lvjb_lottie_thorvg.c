/**
 * @file lvjb_lottie_thorvg.c
 * External ThorVG 1.1.4 Lottie widget for LV_USE_DRAW_THORVG_GL=1 builds
 * (where LVGL's bundled ThorVG 0.15 / LV_USE_LOTTIE is disabled).
 * Uses ONLY public LVGL APIs (<lvgl.h>) + <thorvg_capi.h>.
 */
#include "lvjb/lvjb_lottie_gl.h"

#if defined(LV_USE_DRAW_THORVG_GL) && LV_USE_DRAW_THORVG_GL

#include <thorvg_capi.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    lv_obj_t       *obj;
    lv_draw_buf_t  *db;
    Tvg_Animation   anim;
    Tvg_Paint       pic;
    Tvg_Canvas      cv;
    int32_t         w, h;
    bool            loaded;
    int32_t         last_rendered_time;
} lottie_gl_t;

static void lottie_gl_render(lottie_gl_t *lt, int32_t frame)
{
    if (!lt || !lt->loaded || !lt->db || !lt->cv || !lt->anim) return;
    lv_draw_buf_clear(lt->db, NULL);
    const void *src = lv_image_get_src(lt->obj);
    if (src) lv_image_cache_drop(src);
    tvg_animation_set_frame(lt->anim, (float)frame);
    tvg_canvas_update(lt->cv);
    if (tvg_canvas_draw(lt->cv, true) == TVG_RESULT_SUCCESS) {
        tvg_canvas_sync(lt->cv);
    }
    lv_obj_invalidate(lt->obj);
}

static void lottie_gl_anim_cb(void *var, int32_t v)
{
    lottie_gl_t *lt = (lottie_gl_t *)var;
    if (!lt || !lt->obj) return;
    lv_anim_t *a = lv_anim_get(lt, lottie_gl_anim_cb);
    if (lv_obj_is_visible(lt->obj)) {
        lottie_gl_render(lt, v);
        if (a) lt->last_rendered_time = a->act_time;
    } else if (a) {
        a->act_time = lt->last_rendered_time;
    }
}

static void lottie_gl_delete_cb(lv_event_t *e)
{
    lottie_gl_t *lt = (lottie_gl_t *)lv_event_get_user_data(e);
    if (!lt) return;
    lv_anim_delete(lt, lottie_gl_anim_cb);
    const void *src = lv_image_get_src(lt->obj);
    if (src) lv_image_cache_drop(src);
    if (lt->cv) {
        tvg_canvas_remove(lt->cv, NULL);
        tvg_canvas_destroy(lt->cv);
    }
    if (lt->anim) tvg_animation_del(lt->anim);
    if (lt->db) lv_draw_buf_destroy(lt->db);
    free(lt);
}

static lottie_gl_t *lottie_gl_of(lv_obj_t *o)
{
    uint32_t cnt = lv_obj_get_event_count(o);
    for (uint32_t i = 0; i < cnt; i++) {
        lv_event_dsc_t *d = lv_obj_get_event_dsc(o, i);
        if (lv_event_dsc_get_cb(d) == lottie_gl_delete_cb)
            return (lottie_gl_t *)lv_event_dsc_get_user_data(d);
    }
    return NULL;
}

lv_obj_t *lvjb_lottie_gl_create(lv_obj_t *parent)
{
    tvg_engine_init(0);
    lv_obj_t *o = lv_canvas_create(parent);
    if (!o) return NULL;
    lottie_gl_t *lt = (lottie_gl_t *)calloc(1, sizeof *lt);
    if (!lt) { lv_obj_delete(o); return NULL; }
    lt->obj  = o;
    lt->anim = tvg_animation_new();
    lt->pic  = lt->anim ? tvg_animation_get_picture(lt->anim) : NULL;
    lt->cv   = tvg_swcanvas_create(TVG_ENGINE_OPTION_DEFAULT);
    if (lt->cv && lt->pic) tvg_canvas_add(lt->cv, lt->pic);
    lv_obj_add_event_cb(o, lottie_gl_delete_cb, LV_EVENT_DELETE, lt);
    return o;
}

bool lvjb_lottie_gl_set_size(lv_obj_t *o, int32_t w, int32_t h)
{
    lottie_gl_t *lt = lottie_gl_of(o);
    if (!lt || w <= 0 || h <= 0 || w > 4096 || h > 4096) return false;
    lv_draw_buf_t *db = lv_draw_buf_create((uint32_t)w, (uint32_t)h,
                                           LV_COLOR_FORMAT_ARGB8888_PREMULTIPLIED,
                                           LV_STRIDE_AUTO);
    if (!db) return false;
    lv_draw_buf_clear(db, NULL);
    if (lt->db) {
        const void *old_src = lv_image_get_src(o);
        if (old_src) lv_image_cache_drop(old_src);
        lv_draw_buf_destroy(lt->db);
    }
    lt->db = db;
    lt->w  = w;
    lt->h  = h;
    lv_canvas_set_draw_buf(o, db);
    if (lt->cv) {
        uint32_t stride_px = db->header.stride / 4u;
        tvg_swcanvas_set_target(lt->cv, (uint32_t *)db->data, stride_px,
                                (uint32_t)w, (uint32_t)h, TVG_COLORSPACE_ARGB8888);
    }
    if (lt->pic) tvg_picture_set_size(lt->pic, (float)w, (float)h);
    if (lt->loaded) lottie_gl_render(lt, 0);
    return true;
}

static char *read_lv_fs_all(const char *path, uint32_t *out_len)
{
    lv_fs_file_t f;
    if (lv_fs_open(&f, path, LV_FS_MODE_RD) != LV_FS_RES_OK) return NULL;
    uint32_t cap = 4096, len = 0;
    char *buf = (char *)malloc(cap);
    if (!buf) { lv_fs_close(&f); return NULL; }
    for (;;) {
        if (len + 4096 > cap) {
            cap *= 2;
            char *nb = (char *)realloc(buf, cap);
            if (!nb) { free(buf); lv_fs_close(&f); return NULL; }
            buf = nb;
        }
        uint32_t br = 0;
        lv_fs_res_t r = lv_fs_read(&f, buf + len, 4096, &br);
        if (r != LV_FS_RES_OK) { free(buf); lv_fs_close(&f); return NULL; }
        len += br;
        if (br < 4096) break;
    }
    lv_fs_close(&f);
    *out_len = len;
    return buf;
}

bool lvjb_lottie_gl_set_src_file(lv_obj_t *o, const char *lv_fs_path)
{
    lottie_gl_t *lt = lottie_gl_of(o);
    if (!lt || !lt->pic || !lv_fs_path || !*lv_fs_path) return false;
    uint32_t len = 0;
    char *data = read_lv_fs_all(lv_fs_path, &len);
    if (!data || len == 0) { free(data); return false; }

    Tvg_Result res = tvg_picture_load_data(lt->pic, data, len, "lottie", NULL, true);
    free(data);
    if (res != TVG_RESULT_SUCCESS) return false;

    lt->loaded = true;
    if (lt->w > 0 && lt->h > 0)
        tvg_picture_set_size(lt->pic, (float)lt->w, (float)lt->h);

    float total = 0.0f, dur = 0.0f;
    tvg_animation_get_total_frame(lt->anim, &total);
    tvg_animation_get_duration(lt->anim, &dur);
    lv_anim_delete(lt, lottie_gl_anim_cb);
    if (total > 1.0f && dur > 0.0f) {
        lv_anim_t a;
        lv_anim_init(&a);
        lv_anim_set_var(&a, lt);
        lv_anim_set_exec_cb(&a, lottie_gl_anim_cb);
        lv_anim_set_values(&a, 0, (int32_t)total);
        lv_anim_set_duration(&a, (uint32_t)(dur * 1000.0f + 0.5f));
        lv_anim_set_repeat_count(&a, LV_ANIM_REPEAT_INFINITE);
        lv_anim_start(&a);
    }
    lt->last_rendered_time = 0;
    lottie_gl_render(lt, 0);
    return true;
}

#endif /* LV_USE_DRAW_THORVG_GL */
