/**
 * @file lv_draw_thorvg_gl.c
 * ThorVG GL draw unit. Renders LVGL VECTOR tasks through ThorVG's OpenGL/ES
 * engine into an FBO, then reads the pixels back into the layer's CPU draw
 * buffer (single glReadPixels). This lets LVGL run vector graphics on the GPU
 * with LV_USE_THORVG=0 (no bundled SW ThorVG), and serves lv_canvas layers the
 * same way (the canvas draw_buf is filled by the readback).
 */
#include "lv_draw_thorvg_gl.h"

#if LV_USE_DRAW_THORVG_GL

#include "draw/lv_draw_private.h"
#include "image/lv_image_decoder_private.h"
#include "draw/lv_draw_vector_private.h"
#include "core/lv_refr_private.h"
#include "misc/lv_area_private.h"
#include <thorvg_capi.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <string.h>
#include <stdlib.h>
#include <math.h>
#include <time.h>
#include <stdio.h>
#ifdef _WIN32
#  ifndef WIN32_LEAN_AND_MEAN
#    define WIN32_LEAN_AND_MEAN
#  endif
#  include <windows.h>
#endif

#define THORVG_GL_UNIT_ID 3  /* uint8_t draw unit id (SW=1); must fit preferred_draw_unit_id */

typedef struct {
    lv_draw_unit_t base_unit;
    GLuint fbo;
    GLuint tex;
    int32_t fbo_w;
    int32_t fbo_h;
    uint8_t * readback;     /* RGBA8 staging for glReadPixels */
    size_t readback_cap;
    /* per-layer batching: one persistent canvas accumulates all tasks of a layer,
     * drawn + read back once at layer end (no per-task readback).
     * For transient sub-layers (no CPU draw_buf), tasks accumulate directly into
     * a Tvg_Scene (u->scene) instead of an offscreen FBO — zero glReadPixels! */
    Tvg_Canvas canvas;
    Tvg_Paint scene;
    int canvas_slot_idx;    /* >= 0 when canvas holds a double-buffered scene slot */
    lv_layer_t * current_layer;
    int32_t layer_w;
    int32_t layer_h;
} lv_draw_thorvg_gl_unit_t;

static lv_draw_thorvg_gl_unit_t * g_unit;

/* Zero-copy display: the display layer stays GPU-resident (no glReadPixels).
 * Its FBO texture is blitted to the presentable surface by the port. */
static const void * g_display_buf = NULL;
static GLuint g_display_tex = 0;
static int g_display_dirty = 0;

int lv_draw_thorvg_gl_display_dirty(void)
{
    int d = g_display_dirty;
    g_display_dirty = 0;
    return d;
}
static int32_t g_display_w = 0, g_display_h = 0;

void lv_draw_thorvg_gl_set_display_buf(const void * data){ g_display_buf = data; }

unsigned int lv_draw_thorvg_gl_display_texture(int * w, int * h)
{
    if(w) *w = g_display_w;
    if(h) *h = g_display_h;
    return g_display_tex;
}

/* ---- small helpers -------------------------------------------------------- */
typedef struct { float x, y, w, h; } tvg_rect_t;

/* Per-task clip. LVGL snapshots the layer clip into lv_draw_task_t::clip_area at
 * task creation and explicitly warns NOT to read layer->_clip_area while drawing
 * (it changes as later tasks are added, e.g. a child clipped to its parent). One
 * batch therefore carries tasks with DIFFERENT clips, so a single canvas viewport
 * cannot express them: attach a rectangular ThorVG clipper to each paint. */
static struct { float x, y, w, h; int active; } g_task_clip;

static void target_add(Tvg_Canvas cv, Tvg_Paint paint)
{
    if(!paint) return;
    if(g_unit && g_unit->scene) tvg_scene_add(g_unit->scene, paint);
    else tvg_canvas_add(cv, paint);
}

static void gl_add(Tvg_Canvas cv, Tvg_Paint paint)
{
    if(g_task_clip.active && paint) {
        Tvg_Paint cl = tvg_shape_new();
        tvg_shape_append_rect(cl, g_task_clip.x, g_task_clip.y,
                              g_task_clip.w, g_task_clip.h, 0, 0, true);
        tvg_paint_set_clip(paint, cl);
    }
    target_add(cv, paint);
}

static void area_to_rect(tvg_rect_t * r, const lv_area_t * a)
{
    r->x = a->x1; r->y = a->y1;
    r->w = lv_area_get_width(a); r->h = lv_area_get_height(a);
}

/* LVGL's image/layer transform, mirroring lv_draw_nanovg_image.c's
 * image_dsc_to_matrix(): translate to the destination, then rotate/scale about
 * the pivot. A GPU draw unit that only translates drops rotation and scale, so
 * transformed layers (rotated text, rotated/scaled shapes) land axis-aligned in
 * the wrong place and get clipped away. */
static void image_dsc_to_matrix(lv_matrix_t * m, int32_t x, int32_t y,
                                const lv_draw_image_dsc_t * dsc);

static void matrix_to_tvg(Tvg_Matrix * tm, const lv_matrix_t * m)
{
    tm->e11 = m->m[0][0]; tm->e12 = m->m[0][1]; tm->e13 = m->m[0][2];
    tm->e21 = m->m[1][0]; tm->e22 = m->m[1][1]; tm->e23 = m->m[1][2];
    tm->e31 = m->m[2][0]; tm->e32 = m->m[2][1]; tm->e33 = m->m[2][2];
}

static Tvg_Stroke_Cap cap_to_tvg(lv_vector_stroke_cap_t c)
{
    switch(c) {
        case LV_VECTOR_STROKE_CAP_ROUND: return TVG_STROKE_CAP_ROUND;
        case LV_VECTOR_STROKE_CAP_SQUARE: return TVG_STROKE_CAP_SQUARE;
        default: return TVG_STROKE_CAP_BUTT;
    }
}

static Tvg_Stroke_Join join_to_tvg(lv_vector_stroke_join_t j)
{
    switch(j) {
        case LV_VECTOR_STROKE_JOIN_ROUND: return TVG_STROKE_JOIN_ROUND;
        case LV_VECTOR_STROKE_JOIN_BEVEL: return TVG_STROKE_JOIN_BEVEL;
        default: return TVG_STROKE_JOIN_MITER;
    }
}

static Tvg_Stroke_Fill spread_to_tvg(lv_vector_gradient_spread_t s)
{
    switch(s) {
        case LV_VECTOR_GRADIENT_SPREAD_REPEAT: return TVG_STROKE_FILL_REPEAT;
        case LV_VECTOR_GRADIENT_SPREAD_REFLECT: return TVG_STROKE_FILL_REFLECT;
        default: return TVG_STROKE_FILL_PAD;
    }
}

static Tvg_Blend_Method blend_to_tvg(lv_vector_blend_t b)
{
    switch(b) {
        case LV_VECTOR_BLEND_SCREEN: return TVG_BLEND_METHOD_SCREEN;
        case LV_VECTOR_BLEND_MULTIPLY: return TVG_BLEND_METHOD_MULTIPLY;
        case LV_VECTOR_BLEND_ADDITIVE: return TVG_BLEND_METHOD_ADD;
        default: return TVG_BLEND_METHOD_NORMAL;
    }
}

/* ---- path ----------------------------------------------------------------- */
static void path_to_tvg(Tvg_Paint obj, const lv_vector_path_t * p)
{
    uint32_t pidx = 0;
    lv_vector_path_op_t * op = lv_array_front(&p->ops);
    uint32_t size = lv_array_size(&p->ops);
    for(uint32_t i = 0; i < size; i++) {
        switch(op[i]) {
            case LV_VECTOR_PATH_OP_MOVE_TO: {
                lv_fpoint_t * pt = lv_array_at(&p->points, pidx);
                tvg_shape_move_to(obj, pt->x, pt->y); pidx += 1; break;
            }
            case LV_VECTOR_PATH_OP_LINE_TO: {
                lv_fpoint_t * pt = lv_array_at(&p->points, pidx);
                tvg_shape_line_to(obj, pt->x, pt->y); pidx += 1; break;
            }
            case LV_VECTOR_PATH_OP_QUAD_TO: {
                lv_fpoint_t * p1 = lv_array_at(&p->points, pidx);
                lv_fpoint_t * p2 = lv_array_at(&p->points, pidx + 1);
                lv_fpoint_t * last = lv_array_at(&p->points, pidx - 1);
                float c0x = (last->x + 2 * p1->x) / 3.0f, c0y = (last->y + 2 * p1->y) / 3.0f;
                float c1x = (p2->x + 2 * p1->x) / 3.0f, c1y = (p2->y + 2 * p1->y) / 3.0f;
                tvg_shape_cubic_to(obj, c0x, c0y, c1x, c1y, p2->x, p2->y); pidx += 2; break;
            }
            case LV_VECTOR_PATH_OP_CUBIC_TO: {
                lv_fpoint_t * p1 = lv_array_at(&p->points, pidx);
                lv_fpoint_t * p2 = lv_array_at(&p->points, pidx + 1);
                lv_fpoint_t * p3 = lv_array_at(&p->points, pidx + 2);
                tvg_shape_cubic_to(obj, p1->x, p1->y, p2->x, p2->y, p3->x, p3->y); pidx += 3; break;
            }
            case LV_VECTOR_PATH_OP_CLOSE: tvg_shape_close(obj); break;
            default: break;
        }
    }
}

/* ---- gradient ------------------------------------------------------------- */
static void setup_gradient(Tvg_Gradient grad, const lv_vector_gradient_t * g, const lv_matrix_t * m)
{
    Tvg_Color_Stop stack_stops[16];
    Tvg_Color_Stop * stops = g->stops_count <= 16 ? stack_stops
        : malloc(sizeof(Tvg_Color_Stop) * g->stops_count);
    if(!stops) return;
    for(uint16_t i = 0; i < g->stops_count; i++) {
        const lv_grad_stop_t * s = &g->stops[i];
        stops[i].offset = s->frac / 255.0f;
        stops[i].r = s->color.red; stops[i].g = s->color.green;
        stops[i].b = s->color.blue; stops[i].a = s->opa;
    }
    tvg_gradient_set_color_stops(grad, stops, g->stops_count);
    tvg_gradient_set_spread(grad, spread_to_tvg(g->spread));
    Tvg_Matrix mtx; matrix_to_tvg(&mtx, m);
    tvg_gradient_set_transform(grad, &mtx);
    if(stops != stack_stops) free(stops);
}

static Tvg_Gradient make_gradient(const lv_vector_gradient_t * g, const lv_matrix_t * m)
{
    Tvg_Gradient grad;
    if(g->style == LV_VECTOR_GRADIENT_STYLE_RADIAL) {
        grad = tvg_radial_gradient_new();
        tvg_radial_gradient_set(grad, g->cx, g->cy, g->cr, g->cx, g->cy, 0);
    }
    else {
        grad = tvg_linear_gradient_new();
        tvg_linear_gradient_set(grad, g->x1, g->y1, g->x2, g->y2);
    }
    setup_gradient(grad, g, m);
    return grad;
}

/* ---- fill / stroke -------------------------------------------------------- */
static void set_fill(void * container, int is_scene, Tvg_Paint obj, const lv_vector_fill_dsc_t * dsc, const lv_matrix_t * m, lv_opa_t opa)
{
    if(dsc->style == LV_VECTOR_DRAW_STYLE_SOLID) {
        tvg_shape_set_fill_color(obj, dsc->color.red, dsc->color.green, dsc->color.blue,
                                 LV_OPA_MIX2(dsc->color.alpha, dsc->opa));
    }
    else if(dsc->style == LV_VECTOR_DRAW_STYLE_GRADIENT) {
        /* Use the fill's OWN matrix, like set_stroke and like LVGL's SW vector
         * renderer (_set_paint_fill_gradient(obj, grad, &dsc->matrix)). The paint
         * already carries the combined scope matrix; passing that same matrix to
         * the gradient transforms it a SECOND time, shifting the ramp relative to
         * the shape (hard seam in the colour picker's svField). */
        Tvg_Gradient grad = make_gradient(&dsc->gradient, &dsc->matrix);
        tvg_shape_set_gradient(obj, grad);
    }
    else if(dsc->style == LV_VECTOR_DRAW_STYLE_PATTERN) {
        /* This ThorVG C API has no tvg_paint_set_composite_method (LVGL's bundled
         * ThorVG uses it with CLIP_PATH). Equivalent: tile the decoded image over
         * the shape's bounds into one picture, then clip it by a duplicate of the
         * path shape. The shape itself stays unfilled so only its stroke shows. */
        lv_image_decoder_dsc_t dd;
        lv_image_decoder_args_t args;
        memset(&args, 0, sizeof args);
        args.premultiply = 1;
        if(dsc->img_dsc.src &&
           lv_image_decoder_open(&dd, dsc->img_dsc.src, &args) == LV_RESULT_OK &&
           dd.decoded && dd.decoded->header.cf == LV_COLOR_FORMAT_ARGB8888) {
            const lv_image_header_t * ih = &dd.decoded->header;
            int32_t iw = (int32_t)ih->w, ihh = (int32_t)ih->h;
            float bx = 0, by = 0, bw = 0, bh = 0;
            tvg_paint_get_aabb(obj, &bx, &by, &bw, &bh);
            int32_t tw = (int32_t)(bw + 1), th = (int32_t)(bh + 1);
            if(iw > 0 && ihh > 0 && tw > 0 && th > 0 && tw <= 4096 && th <= 4096) {
                uint32_t * tile = malloc((size_t)tw * th * 4);
                if(tile) {
                    const uint8_t * sd = dd.decoded->data;
                    uint32_t ss = ih->stride;
                    for(int32_t y = 0; y < th; y++) {
                        const uint8_t * srow = sd + (size_t)(y % ihh) * ss;
                        for(int32_t x = 0; x < tw; x++) {
                            const uint8_t * sp = srow + (size_t)(x % iw) * 4;
                            tile[(size_t)y * tw + x] = ((uint32_t)sp[3] << 24) |
                                ((uint32_t)sp[2] << 16) | ((uint32_t)sp[1] << 8) | sp[0];
                        }
                    }
                    Tvg_Paint img = tvg_picture_new();
                    if(tvg_picture_load_raw(img, tile, tw, th, TVG_COLORSPACE_ARGB8888, true)
                       == TVG_RESULT_SUCCESS) {
                        tvg_picture_set_size(img, (float)tw, (float)th);
                        tvg_paint_translate(img, bx, by);
                        Tvg_Paint clip = tvg_paint_duplicate(obj);
                        if(clip) tvg_paint_set_clip(img, clip);
                        tvg_paint_set_opacity(img, LV_UDIV255(dsc->img_dsc.opa * opa));
                        if(is_scene) tvg_scene_add((Tvg_Paint)container, img);
                        else target_add((Tvg_Canvas)container, img);
                    } else tvg_paint_unref(img, true);
                    free(tile);
                }
            }
            lv_image_decoder_close(&dd);
        }
    }
    tvg_shape_set_fill_rule(obj, dsc->fill_rule == LV_VECTOR_FILL_EVENODD
                            ? TVG_FILL_RULE_EVEN_ODD : TVG_FILL_RULE_NON_ZERO);
    (void)opa;
}

static void set_stroke(Tvg_Paint obj, const lv_vector_stroke_dsc_t * dsc)
{
    if(dsc->width <= 0) return;
    if(dsc->style == LV_VECTOR_DRAW_STYLE_SOLID) {
        tvg_shape_set_stroke_color(obj, dsc->color.red, dsc->color.green, dsc->color.blue,
                                   LV_OPA_MIX2(dsc->color.alpha, dsc->opa));
    }
    else if(dsc->style == LV_VECTOR_DRAW_STYLE_GRADIENT) {
        Tvg_Gradient grad = make_gradient(&dsc->gradient, &dsc->matrix);
        tvg_shape_set_stroke_gradient(obj, grad);
    }
    tvg_shape_set_stroke_width(obj, dsc->width);
    tvg_shape_set_stroke_miterlimit(obj, dsc->miter_limit);
    tvg_shape_set_stroke_cap(obj, cap_to_tvg(dsc->cap));
    tvg_shape_set_stroke_join(obj, join_to_tvg(dsc->join));
    if(!lv_array_is_empty(&dsc->dash_pattern)) {
        float * dash = lv_array_front(&dsc->dash_pattern);
        tvg_shape_set_stroke_dash(obj, dash, dsc->dash_pattern.size, 0);
    }
}

/* ---- per-subtask callback ------------------------------------------------- */
typedef struct {
    void * container;       /* Tvg_Paint (scene) or Tvg_Canvas */
    int is_scene;
    int32_t translate_x, translate_y;
    lv_opa_t opa;
} draw_state_t;

static void vector_add(draw_state_t * st, Tvg_Paint paint)
{
    if(!paint) return;
    if(st->is_scene) tvg_scene_add((Tvg_Paint)st->container, paint);
    else gl_add((Tvg_Canvas)st->container, paint);
}

static void subtask_cb(void * ctx, const lv_vector_path_t * path, const lv_vector_path_ctx_t * dsc)
{
    draw_state_t * st = ctx;
    Tvg_Paint obj = tvg_shape_new();
    tvg_rect_t rc; area_to_rect(&rc, &dsc->scissor_area);

    if(!path) {  /* clear rect */
        tvg_shape_append_rect(obj, rc.x + st->translate_x, rc.y + st->translate_y, rc.w, rc.h, 0, 0, true);
        tvg_shape_set_fill_color(obj, dsc->fill_dsc.color.red, dsc->fill_dsc.color.green,
                                 dsc->fill_dsc.color.blue, dsc->fill_dsc.opa);
    }
    else {
        lv_matrix_t matrix; lv_matrix_identity(&matrix);
        lv_matrix_translate(&matrix, st->translate_x, st->translate_y);
        lv_matrix_multiply(&matrix, &dsc->matrix);
        Tvg_Matrix mtx; matrix_to_tvg(&mtx, &matrix);
        tvg_paint_set_transform(obj, &mtx);
        path_to_tvg(obj, path);
        set_fill(st->container, st->is_scene, obj, &dsc->fill_dsc, &matrix, st->opa);
        set_stroke(obj, &dsc->stroke_dsc);
        tvg_paint_set_blend_method(obj, blend_to_tvg(dsc->blend_mode));
    }
    tvg_paint_set_opacity(obj, st->opa);
    vector_add(st, obj);
}

/* ---- FBO management ------------------------------------------------------- */
static void ensure_fbo(lv_draw_thorvg_gl_unit_t * u, int32_t w, int32_t h)
{
    if(u->fbo && u->fbo_w == w && u->fbo_h == h) return;
    if(u->fbo) { glDeleteFramebuffers(1, &u->fbo); glDeleteTextures(1, &u->tex); }
    glGenTextures(1, &u->tex);
    glBindTexture(GL_TEXTURE_2D, u->tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glGenFramebuffers(1, &u->fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, u->fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, u->tex, 0);
    u->fbo_w = w; u->fbo_h = h;
}

/* ---- per-layer persistent FBO / scene + GPU compositing ------------------- */
typedef struct { GLuint fbo, tex; int32_t w, h; Tvg_Paint scene; } gl_fbo_t;

/* Canvas cache keyed by target FBO. A ThorVG GlRenderer compiles+links ~10 shader
 * programs in its constructor and deletes them in its destructor, so creating a
 * canvas per frame costs 20-30ms of pure shader relinking (measured: draw 20-32ms
 * for only 5 paints, sync 0.5ms). Reuse the canvas while its target is unchanged
 * and just drop the previous frame's paints. */
typedef struct {
    GLuint fbo;
    int32_t w, h;
    EGLContext ctx;
    Tvg_Canvas cv;
    /* Double-buffered frame scene handoff: prev_scene stays attached (hidden)
     * during tvg_canvas_update() so ThorVG's GlTextureMgr keeps refCnt >= 1 on
     * every cached label/image GPU texture across frames — eliminating per-frame
     * glGenTextures / glTexImage2D / glDeleteTextures churn! */
    Tvg_Paint prev_scene;
    Tvg_Paint cur_scene;
} canvas_slot_t;
#define GL_CANVAS_SLOTS 4
static canvas_slot_t g_canvas_slots[GL_CANVAS_SLOTS];
static int g_canvas_rr;

static void canvas_invalidate(GLuint fbo)
{
    if(!fbo) return;
    for(int i = 0; i < GL_CANVAS_SLOTS; i++) {
        if(g_canvas_slots[i].fbo == fbo && g_canvas_slots[i].cv) {
            /* Keep cv alive (retains its ~10 compiled GL shaders) and just
             * detach its FBO binding so the next transient layer reuses it
             * via tvg_glcanvas_set_target() with zero shader recompilation. */
            tvg_canvas_remove(g_canvas_slots[i].cv, NULL);
            g_canvas_slots[i].prev_scene = NULL;
            g_canvas_slots[i].cur_scene = NULL;
            g_canvas_slots[i].fbo = 0;
            g_canvas_slots[i].w = 0;
            g_canvas_slots[i].h = 0;
        }
    }
}

static Tvg_Canvas canvas_find(GLuint fbo, int32_t w, int32_t h)
{
    for(int i = 0; i < GL_CANVAS_SLOTS; i++) {
        canvas_slot_t * s = &g_canvas_slots[i];
        if(s->cv && s->fbo == fbo && s->w == w && s->h == h) return s->cv;
    }
    return NULL;
}

static int canvas_acquire_slot(GLuint fbo, int32_t w, int32_t h,
                               int32_t vx, int32_t vy, int32_t vw, int32_t vh,
                               int keep_prev)
{
    EGLContext cur_ctx = eglGetCurrentContext();
    for(int i = 0; i < GL_CANVAS_SLOTS; i++) {
        canvas_slot_t * s = &g_canvas_slots[i];
        if(s->cv && s->ctx == cur_ctx && s->fbo == fbo && s->w == w && s->h == h) {
            if(vw > 0 && vh > 0) tvg_canvas_set_viewport(s->cv, vx, vy, vw, vh);
            if(!keep_prev) {
                tvg_canvas_remove(s->cv, NULL);
                s->prev_scene = NULL;
                s->cur_scene = NULL;
            }
            return i;
        }
    }
    int idx = -1;
    /* Prefer a detached (fbo==0) already-created canvas on the SAME EGL context */
    for(int i = 0; i < GL_CANVAS_SLOTS; i++) {
        if(g_canvas_slots[i].cv && g_canvas_slots[i].ctx == cur_ctx && g_canvas_slots[i].fbo == 0) { idx = i; break; }
    }
    if(idx < 0) {
        for(int i = 0; i < GL_CANVAS_SLOTS; i++) if(!g_canvas_slots[i].cv) { idx = i; break; }
    }
    if(idx < 0) {
        idx = g_canvas_rr++ % GL_CANVAS_SLOTS;
        if(g_canvas_slots[idx].cv) {
            if(g_canvas_slots[idx].ctx != cur_ctx) {
                tvg_canvas_destroy(g_canvas_slots[idx].cv);
                g_canvas_slots[idx].cv = NULL;
            } else {
                tvg_canvas_remove(g_canvas_slots[idx].cv, NULL);
            }
        }
        g_canvas_slots[idx].prev_scene = NULL;
        g_canvas_slots[idx].cur_scene = NULL;
        g_canvas_slots[idx].fbo = 0;
    }
    Tvg_Canvas cv = g_canvas_slots[idx].cv;
    if(!cv) {
        cv = tvg_glcanvas_create(TVG_ENGINE_OPTION_DEFAULT);
        if(!cv) return -1;
        g_canvas_slots[idx].cv = cv;
    }
    /* NULL display/surface: use the already-current EGL context. */
    tvg_glcanvas_set_target(cv, NULL, NULL, cur_ctx, (int32_t)fbo, w, h,
                            TVG_COLORSPACE_ABGR8888S);
    if(vw > 0 && vh > 0) tvg_canvas_set_viewport(cv, vx, vy, vw, vh);
    g_canvas_slots[idx].ctx = cur_ctx;
    g_canvas_slots[idx].fbo = fbo; g_canvas_slots[idx].w = w;
    g_canvas_slots[idx].h = h;
    g_canvas_slots[idx].prev_scene = NULL;
    g_canvas_slots[idx].cur_scene = NULL;
    return idx;
}

/* Live FBO count: LVGL frees layers without notifying the draw unit, so every
 * transient layer (dropdown menu, shadow, transform) must have its GPU FBO
 * released at the point its content is consumed, else GPU memory is exhausted
 * and new FBOs come out incomplete -> blank screen / disappearing icons. */
static int g_live_fbos;
static int g_total_fbos;
/* per-frame phase timing (LVJB_GL_TIME=1) */
static double g_t_start, g_t_render, g_t_draw, g_t_read, g_t_sync, g_t_create;
static int g_n_tasks;
#ifdef _WIN32
static double gl_now_ms(void)
{
    static LARGE_INTEGER freq;
    LARGE_INTEGER cnt;
    if(!freq.QuadPart) QueryPerformanceFrequency(&freq);
    QueryPerformanceCounter(&cnt);
    return (double)cnt.QuadPart * 1000.0 / (double)freq.QuadPart;
}
#else
static double gl_now_ms(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return ts.tv_sec*1000.0+ts.tv_nsec/1e6; }
#endif
static void fbo_release(gl_fbo_t * f)
{
    if(!f) return;
    if(f->scene) { tvg_paint_unref(f->scene, true); f->scene = NULL; }
    if(f->fbo) {
        canvas_invalidate(f->fbo);
        glDeleteFramebuffers(1, &f->fbo); glDeleteTextures(1, &f->tex); g_live_fbos--;
    }
    free(f);
}

/* ONE FBO shared by every layer that renders into the display buffer. LVGL splits
 * large dirty areas into tile_layers: distinct lv_layer_t objects that all carry
 * buf_area = full screen and draw_buf = the display buffer. Keying the FBO on the
 * layer would give each tile its own full-screen FBO holding only that tile's
 * strip, and flush_layer would publish the LAST one as the display texture ->
 * everything outside that strip goes blank (white startup, vanishing icons,
 * empty Inspector). Key it on the display buffer instead. */
static gl_fbo_t g_disp_fbo;
static gl_fbo_t * display_fbo(int32_t w, int32_t h)
{
    gl_fbo_t * f = &g_disp_fbo;
    if(f->fbo && f->w == w && f->h == h) return f;
    if(f->fbo) {
        canvas_invalidate(f->fbo);
        glDeleteFramebuffers(1, &f->fbo); glDeleteTextures(1, &f->tex);
        f->fbo = f->tex = 0; g_live_fbos--;
    }
    glGenTextures(1, &f->tex);
    glBindTexture(GL_TEXTURE_2D, f->tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glGenFramebuffers(1, &f->fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, f->fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, f->tex, 0);
    glClearColor(0, 0, 0, 0); glClear(GL_COLOR_BUFFER_BIT);
    g_live_fbos++; g_total_fbos++;
    f->w = w; f->h = h;
    return f;
}

static gl_fbo_t * layer_fbo(lv_layer_t * layer, int32_t w, int32_t h)
{
    gl_fbo_t * f = (gl_fbo_t *)layer->user_data;
    if(f && f->w == w && f->h == h) return f;
    if(!f) { f = calloc(1, sizeof(gl_fbo_t)); layer->user_data = f; }
    if(f->fbo && (f->w != w || f->h != h)) {
        canvas_invalidate(f->fbo);
        glDeleteFramebuffers(1, &f->fbo); glDeleteTextures(1, &f->tex); f->fbo = f->tex = 0;
        g_live_fbos--;
    }
    if(!f->fbo) {
        glGenTextures(1, &f->tex);
        glBindTexture(GL_TEXTURE_2D, f->tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glGenFramebuffers(1, &f->fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, f->fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, f->tex, 0);
        glClearColor(0, 0, 0, 0); glClear(GL_COLOR_BUFFER_BIT);
        g_live_fbos++; g_total_fbos++;
    }
    f->w = w; f->h = h;
    return f;
}

/* ---- generic task canvas setup / teardown --------------------------------- */
/* Start a persistent canvas for a layer: load the current draw_buf as background
 * once, then accumulate all task paints until flush_layer(). */
static void start_layer(lv_draw_thorvg_gl_unit_t * u, lv_layer_t * layer)
{
    double _t0 = gl_now_ms();
    lv_draw_buf_t * db = layer->draw_buf;
    int32_t w = lv_area_get_width(&layer->buf_area);
    int32_t h = lv_area_get_height(&layer->buf_area);
    u->layer_w = w; u->layer_h = h; u->current_layer = layer;
    /* Zero-copy display layer: its FBO already holds the previous frame on GPU
     * (ThorVG GL does not clear the target), so skip the costly CPU swizzle +
     * re-upload of the whole draw_buf as background. */
    int is_display = (db && g_display_buf && db->data == g_display_buf);

    /* Transient sub-layers (rotated/scaled/alpha widgets with no CPU draw_buf):
     * accumulate their paints directly into a Tvg_Scene instead of allocating an
     * offscreen FBO. build_layer() then transforms and attaches the scene straight
     * into the parent canvas — zero FBOs, zero glReadPixels, 1 batched GPU pass. */
    if(!is_display && (!db || !db->data)) {
        gl_fbo_t * lf = (gl_fbo_t *)layer->user_data;
        if(!lf) { lf = calloc(1, sizeof(gl_fbo_t)); layer->user_data = lf; }
        if(!lf) return;
        if(!lf->scene) lf->scene = tvg_scene_new();
        lf->w = w; lf->h = h;
        u->scene = lf->scene;
        u->canvas = NULL;
        u->canvas_slot_idx = -1;
        g_t_start += gl_now_ms() - _t0;
        return;
    }

    u->scene = NULL;
    u->canvas_slot_idx = -1;
    gl_fbo_t * lf = is_display ? display_fbo(w, h) : layer_fbo(layer, w, h);
    glBindFramebuffer(GL_FRAMEBUFFER, lf->fbo);
    glViewport(0, 0, w, h);
    size_t need = (size_t)w * h * 4;
    if(need > u->readback_cap) { free(u->readback); u->readback = malloc(need); u->readback_cap = u->readback ? need : 0; }
    int bg_uploaded = 0;
    if(!is_display && u->readback && db && db->data) {
        bg_uploaded = 1;
        uint32_t stride = db->header.stride;
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * src = db->data + (size_t)y * stride;
            uint8_t * dst = u->readback + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++) {
                dst[x*4+0] = src[x*4+2]; dst[x*4+1] = src[x*4+1];
                dst[x*4+2] = src[x*4+0]; dst[x*4+3] = src[x*4+3];
            }
        }
    }
    double _tc = gl_now_ms();
    /* Full-target viewport: clipping is per task (see gl_add), because one batch
     * mixes tasks with different clip_areas. For the persistent display FBO, keep
     * prev_scene attached until flush_layer() so cached GPU textures stay resident. */
    int slot_idx = canvas_acquire_slot(lf->fbo, w, h, 0, 0, w, h, is_display);
    g_t_create += gl_now_ms() - _tc;
    if(slot_idx < 0) { u->canvas = NULL; return; }
    canvas_slot_t * slot = &g_canvas_slots[slot_idx];
    u->canvas = slot->cv;
    u->canvas_slot_idx = slot_idx;
    if(is_display) {
        if(slot->prev_scene) tvg_paint_set_visible(slot->prev_scene, false);
        slot->cur_scene = tvg_scene_new();
        tvg_canvas_add(slot->cv, slot->cur_scene);
        u->scene = slot->cur_scene;
    }
    if(bg_uploaded) {
        Tvg_Paint bg = tvg_picture_new();
        if(tvg_picture_load_raw(bg, (const uint32_t *)u->readback, w, h, TVG_COLORSPACE_ABGR8888S, true) == TVG_RESULT_SUCCESS) {
            tvg_picture_set_size(bg, (float)w, (float)h);
            target_add(u->canvas, bg);
        } else tvg_paint_unref(bg, true);
    }
    g_t_start += gl_now_ms() - _t0;
}

static uint32_t g_cache_frame;

/* Draw all accumulated paints once, read back once into the layer draw_buf. */
static void flush_layer(lv_draw_thorvg_gl_unit_t * u)
{
    if(u->scene && !u->canvas) {
        /* Scene-backed transient sub-layer: keep lf->scene alive in layer->user_data
         * for build_layer() to attach with transform/opacity into the parent canvas. */
        u->scene = NULL;
        u->current_layer = NULL;
        return;
    }
    if(!u->canvas || !u->current_layer) {
        u->canvas = NULL; u->scene = NULL; u->canvas_slot_idx = -1; u->current_layer = NULL;
        return;
    }
    lv_layer_t * layer = u->current_layer;
    int32_t w = u->layer_w, h = u->layer_h;
    canvas_slot_t * slot = (u->canvas_slot_idx >= 0) ? &g_canvas_slots[u->canvas_slot_idx] : NULL;
    double _td = gl_now_ms();
    if(slot && slot->cur_scene) {
        /* 1) Update cur_scene while prev_scene is still attached so ThorVG's
         *    GlTextureMgr hits refCnt>=1 for every reused image/label texture.
         * 2) Remove prev_scene: reused textures drop 2->1 (stay in VRAM),
         *    stale textures drop 1->0 (freed).
         * 3) Draw only cur_scene with zero texture re-uploads. */
        tvg_canvas_update(u->canvas);
        if(slot->prev_scene) {
            tvg_canvas_remove(u->canvas, slot->prev_scene);
            slot->prev_scene = NULL;
        }
        slot->prev_scene = slot->cur_scene;
        slot->cur_scene = NULL;
        u->scene = NULL;
    }
    int _ok = (tvg_canvas_draw(u->canvas, false) == TVG_RESULT_SUCCESS);
    g_t_draw += gl_now_ms() - _td;
    double _ts = gl_now_ms();
    if(_ok) tvg_canvas_sync(u->canvas);
    g_cache_frame++;
    g_t_sync += gl_now_ms() - _ts;
    u->canvas = NULL;
    u->scene = NULL;
    u->canvas_slot_idx = -1;
    lv_draw_buf_t * db = layer->draw_buf;
    int is_display = (db && g_display_buf && db->data == g_display_buf);
    /* Display-buffer layers (incl. LVGL tile_layers) all share ONE display FBO. */
    gl_fbo_t * lf = is_display ? &g_disp_fbo : (gl_fbo_t *)layer->user_data;
    /* Zero-copy: the display layer stays on GPU; expose its FBO texture for the
     * port to blit, skip the CPU readback entirely. */
    if(is_display && lf->fbo) {
        g_display_tex = lf->tex; g_display_w = w; g_display_h = h;
        g_display_dirty = 1;
        u->current_layer = NULL;
        if(getenv("LVJB_GL_FBO_DBG")) fprintf(stderr,"GLFBOS live=%d total=%d\n", g_live_fbos, g_total_fbos);
        if(getenv("LVJB_GL_TIME")) fprintf(stderr,"GLTIME tasks=%d create=%.1f start=%.1f render=%.1f draw=%.1f sync=%.1f read=%.1f\n",
            g_n_tasks, g_t_create, g_t_start, g_t_render, g_t_draw, g_t_sync, g_t_read);
        g_t_start=g_t_render=g_t_draw=g_t_read=g_t_sync=g_t_create=0; g_n_tasks=0;
        return;
    }
    if(db && db->data && u->readback) {
        double _tr = gl_now_ms();
        glBindFramebuffer(GL_FRAMEBUFFER, lf ? lf->fbo : 0);
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, u->readback);
        uint8_t * dst = db->data;
        uint32_t stride = db->header.stride;
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * src = u->readback + (size_t)(h - 1 - y) * w * 4;
            uint8_t * row = dst + (size_t)y * stride;
            for(int32_t x = 0; x < w; x++) {
                row[x*4+0] = src[x*4+2]; row[x*4+1] = src[x*4+1];
                row[x*4+2] = src[x*4+0]; row[x*4+3] = src[x*4+3];
            }
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        lv_draw_buf_flush_cache(db, NULL);
        /* Content now lives in the CPU draw_buf: release this transient layer's
         * GPU FBO (LVGL will free the layer without telling us). */
        fbo_release(lf);
        layer->user_data = NULL;
        g_t_read += gl_now_ms() - _tr;
    }
    u->current_layer = NULL;
}

/* ---- fill gradient (lv_grad_dsc_t) ---------------------------------------- */
/* ox/oy map ABSOLUTE task coordinates into the layer-local space the shape is
 * built in. Without them the gradient stays in screen coordinates while the
 * shape is layer-local, so any layer whose origin is not (0,0) gets a shifted
 * gradient (observed as a hard horizontal seam in the colour picker's svField). */
static Tvg_Gradient make_fill_grad(const lv_grad_dsc_t * g, const lv_area_t * area,
                                   int32_t ox, int32_t oy)
{
    Tvg_Gradient grad = tvg_linear_gradient_new();
    float x1, y1, x2, y2;
    if(g->dir == LV_GRAD_DIR_VER) { x1 = area->x1; y1 = area->y1; x2 = area->x1; y2 = area->y2; }
    else if(g->dir == LV_GRAD_DIR_HOR) { x1 = area->x1; y1 = area->y1; x2 = area->x2; y2 = area->y1; }
    else {
        /* LV_GRAD_DIR_LINEAR start/end are rect-local (relative to area->x1, y1) */
        x1 = area->x1 + g->params.linear.start.x; y1 = area->y1 + g->params.linear.start.y;
        x2 = area->x1 + g->params.linear.end.x;   y2 = area->y1 + g->params.linear.end.y;
    }
    x1 += ox; y1 += oy; x2 += ox; y2 += oy;
    tvg_linear_gradient_set(grad, x1, y1, x2, y2);
    Tvg_Color_Stop stack_stops[16];
    Tvg_Color_Stop * stops = g->stops_count <= 16 ? stack_stops
        : malloc(sizeof(Tvg_Color_Stop) * g->stops_count);
    if(!stops) return grad;
    for(uint8_t i = 0; i < g->stops_count; i++) {
        stops[i].offset = g->stops[i].frac / 255.0f;
        stops[i].r = g->stops[i].color.red; stops[i].g = g->stops[i].color.green;
        stops[i].b = g->stops[i].color.blue; stops[i].a = g->stops[i].opa;
    }
    tvg_gradient_set_color_stops(grad, stops, g->stops_count);
    if(stops != stack_stops) free(stops);
    return grad;
}

/* ---- widget task builders ------------------------------------------------- */
static float clamp_radius(int32_t radius, float w, float h)
{
    if(radius <= 0) return 0.0f;
    float r = (float)radius;
    float max_r = (w < h ? w : h) * 0.5f;
    return r > max_r ? max_r : r;
}

static void build_fill(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_fill_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN) return;
    lv_area_t a = t->area;
    int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
    float w = (float)lv_area_get_width(&a), h = (float)lv_area_get_height(&a);
    float r = clamp_radius(dsc->radius, w, h);
    Tvg_Paint s = tvg_shape_new();
    tvg_shape_append_rect(s, a.x1 + ox, a.y1 + oy, w, h, r, r, true);
    if(dsc->grad.dir == LV_GRAD_DIR_NONE) {
        tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
    } else {
        tvg_shape_set_gradient(s, make_fill_grad(&dsc->grad, &a, ox, oy));
        tvg_paint_set_opacity(s, dsc->opa);
    }
    gl_add(cv, s);
}

static void build_triangle(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_triangle_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN) return;
    int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
    Tvg_Paint s = tvg_shape_new();
    tvg_shape_move_to(s, dsc->p[0].x + ox, dsc->p[0].y + oy);
    tvg_shape_line_to(s, dsc->p[1].x + ox, dsc->p[1].y + oy);
    tvg_shape_line_to(s, dsc->p[2].x + ox, dsc->p[2].y + oy);
    tvg_shape_close(s);
    if(dsc->grad.dir == LV_GRAD_DIR_NONE) {
        tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
    } else {
        lv_area_t a = t->area;
        tvg_shape_set_gradient(s, make_fill_grad(&dsc->grad, &a, ox, oy));
        tvg_paint_set_opacity(s, dsc->opa);
    }
    gl_add(cv, s);
}

static void build_border(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_border_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN || dsc->width <= 0 || dsc->side == LV_BORDER_SIDE_NONE) return;
    lv_area_t a = t->area;
    int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
    float x = (float)(a.x1 + ox), y = (float)(a.y1 + oy);
    float w = (float)lv_area_get_width(&a), h = (float)lv_area_get_height(&a);
    float bw = (float)dsc->width;
    if((dsc->side & LV_BORDER_SIDE_FULL) == LV_BORDER_SIDE_FULL) {
        Tvg_Paint s = tvg_shape_new();
        float hw = bw * 0.5f;
        float rw = w - bw, rh = h - bw;
        if(rw < 0) rw = 0;
        if(rh < 0) rh = 0;
        float r = clamp_radius(dsc->radius, w, h);
        if(r > hw) r -= hw; else r = 0;
        tvg_shape_append_rect(s, x + hw, y + hw, rw, rh, r, r, true);
        tvg_shape_set_stroke_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
        tvg_shape_set_stroke_width(s, bw);
        gl_add(cv, s);
        return;
    }
    /* Partial border sides (e.g. LV_BORDER_SIDE_BOTTOM on active TabView tab) */
    if(dsc->side & LV_BORDER_SIDE_TOP) {
        Tvg_Paint s = tvg_shape_new();
        tvg_shape_append_rect(s, x, y, w, bw, 0, 0, true);
        tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
        gl_add(cv, s);
    }
    if(dsc->side & LV_BORDER_SIDE_BOTTOM) {
        Tvg_Paint s = tvg_shape_new();
        tvg_shape_append_rect(s, x, y + h - bw, w, bw, 0, 0, true);
        tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
        gl_add(cv, s);
    }
    if(dsc->side & LV_BORDER_SIDE_LEFT) {
        Tvg_Paint s = tvg_shape_new();
        tvg_shape_append_rect(s, x, y, bw, h, 0, 0, true);
        tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
        gl_add(cv, s);
    }
    if(dsc->side & LV_BORDER_SIDE_RIGHT) {
        Tvg_Paint s = tvg_shape_new();
        tvg_shape_append_rect(s, x + w - bw, y, bw, h, 0, 0, true);
        tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
        gl_add(cv, s);
    }
}

static void build_box_shadow(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_box_shadow_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN || (dsc->width <= 0 && dsc->spread <= 0)) return;
    lv_area_t a = t->area;
    int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
    float spread = (float)dsc->spread;
    float x = (float)(a.x1 + ox + dsc->ofs_x) - spread;
    float y = (float)(a.y1 + oy + dsc->ofs_y) - spread;
    float w = (float)lv_area_get_width(&a) + spread * 2.0f;
    float h = (float)lv_area_get_height(&a) + spread * 2.0f;
    if(w <= 0 || h <= 0) return;
    float r = clamp_radius(dsc->radius + dsc->spread, w, h);
    Tvg_Paint s = tvg_shape_new();
    tvg_shape_append_rect(s, x, y, w, h, r, r, true);
    tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
    if(dsc->width > 0) {
        Tvg_Paint sc = tvg_scene_new();
        tvg_scene_add(sc, s);
        tvg_scene_add_effect_gaussian_blur(sc, dsc->width * 0.45, 0, 0, 40);
        gl_add(cv, sc);
    } else {
        gl_add(cv, s);
    }
}

static void build_arc(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    lv_draw_arc_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN) return;
    int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
    Tvg_Paint s = tvg_shape_new();
    float cx = dsc->center.x + ox, cy = dsc->center.y + oy;
    float r = dsc->radius;
    float start = dsc->start_angle, sweep = dsc->end_angle - dsc->start_angle;
    if(sweep < 0) sweep += 360;
    /* approximate arc with a path of line segments */
    int segs = (int)(sweep / 5) + 1;
    for(int i = 0; i <= segs; i++) {
        float ang = (start + sweep * i / segs) * 3.14159265f / 180.0f;
        float x = cx + r * cosf(ang), y = cy + r * sinf(ang);
        if(i == 0) tvg_shape_move_to(s, x, y); else tvg_shape_line_to(s, x, y);
    }
    tvg_shape_set_stroke_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
    tvg_shape_set_stroke_width(s, dsc->width);
    tvg_shape_set_stroke_cap(s, TVG_STROKE_CAP_ROUND);
    gl_add(cv, s);
}

static void build_line(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_line_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN) return;
    int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
    Tvg_Paint s = tvg_shape_new();
    if(dsc->points && dsc->point_cnt > 0) {
        bool pen_down = false;
        for(int32_t i = 0; i < dsc->point_cnt; i++) {
            float px = dsc->points[i].x, py = dsc->points[i].y;
            if(px == LV_DRAW_LINE_POINT_NONE || py == LV_DRAW_LINE_POINT_NONE) {
                pen_down = false;
                continue;
            }
            if(!pen_down) {
                tvg_shape_move_to(s, px + ox, py + oy);
                pen_down = true;
            } else {
                tvg_shape_line_to(s, px + ox, py + oy);
            }
        }
    } else {
        tvg_shape_move_to(s, dsc->p1.x + ox, dsc->p1.y + oy);
        tvg_shape_line_to(s, dsc->p2.x + ox, dsc->p2.y + oy);
    }
    tvg_shape_set_stroke_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
    tvg_shape_set_stroke_width(s, dsc->width);
    tvg_shape_set_stroke_cap(s, dsc->round_start ? TVG_STROKE_CAP_ROUND : TVG_STROKE_CAP_BUTT);
    if(dsc->dash_width > 0) {
        float dash[2] = {(float)dsc->dash_width, (float)dsc->dash_gap};
        float period = dash[0] + dash[1];
        float offset = 0.0f;
        if(!dsc->points && period > 0.0f) {
            float ax = fabsf(dsc->p2.x - dsc->p1.x) >= fabsf(dsc->p2.y - dsc->p1.y)
                       ? dsc->p1.x : dsc->p1.y;
            offset = fmodf(ax, period);
            if(offset < 0.0f) offset += period;
        }
        tvg_shape_set_stroke_dash(s, dash, 2, offset);
    }
    gl_add(cv, s);
}

/* ---- FNV-1a helper + GPU Picture caches (labels & static images) ---------- */
static uint64_t fnv1a_bytes(uint64_t h, const void * data, size_t len)
{
    const uint8_t * p = (const uint8_t *)data;
    for(size_t i = 0; i < len; i++) { h ^= p[i]; h *= 1099511628211ULL; }
    return h;
}

#define GL_LABEL_CACHE_SIZE 128
typedef struct {
    uint64_t key;
    int32_t bw, bh;
    uint32_t last_use;
    uint32_t last_frame;
    uint8_t * rgba;
    Tvg_Paint proto; /* Borrow-backed Picture prototype: duplicates share RawLoader & GPU texture */
} label_cache_entry_t;
static label_cache_entry_t g_label_cache[GL_LABEL_CACHE_SIZE];
static uint32_t g_cache_tick;

static Tvg_Paint label_cache_get(uint64_t key, int32_t bw, int32_t bh)
{
    for(int i = 0; i < GL_LABEL_CACHE_SIZE; i++) {
        if(g_label_cache[i].proto && g_label_cache[i].key == key &&
           g_label_cache[i].bw == bw && g_label_cache[i].bh == bh) {
            g_label_cache[i].last_use = ++g_cache_tick;
            g_label_cache[i].last_frame = g_cache_frame;
            return tvg_paint_duplicate(g_label_cache[i].proto);
        }
    }
    return NULL;
}

static Tvg_Paint label_cache_put(uint64_t key, int32_t bw, int32_t bh, uint8_t * rgba)
{
    int victim = -1;
    uint32_t oldest = 0xFFFFFFFFu;
    for(int i = 0; i < GL_LABEL_CACHE_SIZE; i++) {
        if(!g_label_cache[i].proto) { victim = i; break; }
        /* Never evict a buffer still referenced by cur_scene or prev_scene */
        if(g_label_cache[i].last_frame + 1 < g_cache_frame && g_label_cache[i].last_use < oldest) {
            oldest = g_label_cache[i].last_use;
            victim = i;
        }
    }
    if(victim < 0) return NULL;
    Tvg_Paint proto = tvg_picture_new();
    if(tvg_picture_load_pixels(proto, (const uint32_t *)rgba, bw, bw, bh,
                               TVG_COLORSPACE_ABGR8888, true) != TVG_RESULT_SUCCESS) {
        tvg_paint_unref(proto, true);
        return NULL;
    }
    tvg_picture_set_size(proto, (float)bw, (float)bh);
    Tvg_Paint dup = tvg_paint_duplicate(proto);
    if(!dup) {
        tvg_paint_unref(proto, true);
        return NULL;
    }
    if(g_label_cache[victim].proto) tvg_paint_unref(g_label_cache[victim].proto, true);
    free(g_label_cache[victim].rgba);
    g_label_cache[victim].key = key;
    g_label_cache[victim].bw = bw;
    g_label_cache[victim].bh = bh;
    g_label_cache[victim].last_use = ++g_cache_tick;
    g_label_cache[victim].last_frame = g_cache_frame;
    g_label_cache[victim].rgba = rgba;
    g_label_cache[victim].proto = proto;
    return dup;
}

#define GL_IMAGE_CACHE_SIZE 128
typedef struct {
    const void * data;
    int32_t w, h;
    uint8_t cf;
    uint64_t content_hash;
    uint32_t last_use;
    uint32_t last_frame;
    uint8_t * rgba;
    Tvg_Paint proto; /* Borrow-backed Picture prototype: duplicates share RawLoader & GPU texture */
} image_cache_entry_t;
static image_cache_entry_t g_image_cache[GL_IMAGE_CACHE_SIZE];

static uint64_t sample_pixel_hash(const uint8_t * data, size_t total_bytes)
{
    uint64_t h = 14695981039346656037ULL;
    h = fnv1a_bytes(h, &total_bytes, sizeof total_bytes);
    if(total_bytes <= 256) return fnv1a_bytes(h, data, total_bytes);
    /* Sample 8 evenly spaced 32-byte slices so localized GIF frame animations
     * never collide with the previous frame while keeping hashing O(1). */
    size_t span = total_bytes - 32;
    for(int s = 0; s < 8; s++) {
        size_t off = (span * (size_t)s) / 7;
        h = fnv1a_bytes(h, data + off, 32);
    }
    return h;
}

static Tvg_Paint image_cache_get(const void * data, int32_t w, int32_t h, uint8_t cf, uint64_t chash)
{
    for(int i = 0; i < GL_IMAGE_CACHE_SIZE; i++) {
        if(g_image_cache[i].proto &&
           g_image_cache[i].data == data && g_image_cache[i].w == w &&
           g_image_cache[i].h == h && g_image_cache[i].cf == cf &&
           g_image_cache[i].content_hash == chash) {
            g_image_cache[i].last_use = ++g_cache_tick;
            g_image_cache[i].last_frame = g_cache_frame;
            return tvg_paint_duplicate(g_image_cache[i].proto);
        }
    }
    return NULL;
}

static Tvg_Paint image_cache_put(const void * data, int32_t w, int32_t h, uint8_t cf, uint64_t chash, uint8_t * rgba)
{
    int victim = -1;
    uint32_t oldest = 0xFFFFFFFFu;
    for(int i = 0; i < GL_IMAGE_CACHE_SIZE; i++) {
        if(!g_image_cache[i].proto) { victim = i; break; }
        /* Never evict a buffer still referenced by cur_scene or prev_scene */
        if(g_image_cache[i].last_frame + 1 < g_cache_frame && g_image_cache[i].last_use < oldest) {
            oldest = g_image_cache[i].last_use;
            victim = i;
        }
    }
    if(victim < 0) return NULL;
    Tvg_Paint proto = tvg_picture_new();
    if(tvg_picture_load_pixels(proto, (const uint32_t *)rgba, w, w, h,
                               TVG_COLORSPACE_ABGR8888, true) != TVG_RESULT_SUCCESS) {
        tvg_paint_unref(proto, true);
        return NULL;
    }
    tvg_picture_set_size(proto, (float)w, (float)h);
    Tvg_Paint dup = tvg_paint_duplicate(proto);
    if(!dup) {
        tvg_paint_unref(proto, true);
        return NULL;
    }
    if(g_image_cache[victim].proto) tvg_paint_unref(g_image_cache[victim].proto, true);
    free(g_image_cache[victim].rgba);
    g_image_cache[victim].data = data;
    g_image_cache[victim].w = w;
    g_image_cache[victim].h = h;
    g_image_cache[victim].cf = cf;
    g_image_cache[victim].content_hash = chash;
    g_image_cache[victim].last_use = ++g_cache_tick;
    g_image_cache[victim].last_frame = g_cache_frame;
    g_image_cache[victim].rgba = rgba;
    g_image_cache[victim].proto = proto;
    return dup;
}

static void caches_clear(void)
{
    for(int i = 0; i < GL_LABEL_CACHE_SIZE; i++) {
        if(g_label_cache[i].proto) { tvg_paint_unref(g_label_cache[i].proto, true); g_label_cache[i].proto = NULL; }
        free(g_label_cache[i].rgba);
        g_label_cache[i].rgba = NULL;
    }
    for(int i = 0; i < GL_IMAGE_CACHE_SIZE; i++) {
        if(g_image_cache[i].proto) { tvg_paint_unref(g_image_cache[i].proto, true); g_image_cache[i].proto = NULL; }
        free(g_image_cache[i].rgba);
        g_image_cache[i].rgba = NULL;
    }
}

static inline uint8_t mul_div255(uint32_t c, uint32_t a)
{
    uint32_t t = c * a + 128u;
    return (uint8_t)((t + (t >> 8)) >> 8);
}

/* ---- label / letter: batch all glyphs of a label into ONE texture --------- */
#include "draw/lv_draw_label_private.h"
#include "image/lv_image_decoder_private.h"
static struct {
    Tvg_Canvas cv;
    int32_t ox, oy;
    /* When batch_buf != NULL, glyph_cb composites all glyphs of a label into
     * one clipped RGBA buffer instead of creating one GL texture per character. */
    uint8_t * batch_buf;
    int32_t bx, by, bw, bh;
    int dirty;
} g_label_ctx;

static void glyph_cb(lv_draw_task_t * t, lv_draw_glyph_dsc_t * gd,
                     lv_draw_fill_dsc_t * fill_dsc, const lv_area_t * fill_area)
{
    LV_UNUSED(t);
    /* selection / underline background fill */
    if(fill_dsc && fill_area) {
        Tvg_Paint bg = tvg_shape_new();
        tvg_shape_append_rect(bg, fill_area->x1 + g_label_ctx.ox, fill_area->y1 + g_label_ctx.oy,
                              lv_area_get_width(fill_area), lv_area_get_height(fill_area), 0, 0, true);
        tvg_shape_set_fill_color(bg, fill_dsc->color.red, fill_dsc->color.green, fill_dsc->color.blue, fill_dsc->opa);
        gl_add(g_label_ctx.cv, bg);
    }
    if(!gd || !gd->letter_coords) return;
    if(gd->format != LV_FONT_GLYPH_FORMAT_A8 && gd->format != LV_FONT_GLYPH_FORMAT_A1 &&
       gd->format != LV_FONT_GLYPH_FORMAT_A2 && gd->format != LV_FONT_GLYPH_FORMAT_A4 &&
       gd->format != LV_FONT_GLYPH_FORMAT_IMAGE) return;
    const void * bmp = lv_font_get_glyph_bitmap(gd->g, gd->_draw_buf);
    /* The returned pointer is the lv_draw_buf_t holding the A8/ARGB glyph pixels.
     * FreeType IGNORES gd->_draw_buf and returns its cache node's draw_buf, so we
     * must read from the returned buffer, not gd->_draw_buf. */
    const lv_draw_buf_t * gdb = (const lv_draw_buf_t *)bmp;
    if(!gdb || !gdb->data) return;
    int32_t bw = gdb->header.w > 0 ? gdb->header.w : gd->g->box_w;
    int32_t bh = gdb->header.h > 0 ? gdb->header.h : gd->g->box_h;
    uint32_t stride = gdb->header.stride ? gdb->header.stride : (uint32_t)bw;
    if(bw <= 0 || bh <= 0) return;

    /* Fast path: composite glyph directly into the label's shared RGBA buffer */
    if(g_label_ctx.batch_buf) {
        int32_t dx0 = gd->letter_coords->x1 - g_label_ctx.bx;
        int32_t dy0 = gd->letter_coords->y1 - g_label_ctx.by;
        int32_t sx0 = dx0 < 0 ? -dx0 : 0;
        int32_t sy0 = dy0 < 0 ? -dy0 : 0;
        int32_t sx1 = dx0 + bw > g_label_ctx.bw ? g_label_ctx.bw - dx0 : bw;
        int32_t sy1 = dy0 + bh > g_label_ctx.bh ? g_label_ctx.bh - dy0 : bh;
        if(sx0 >= sx1 || sy0 >= sy1) return;
        g_label_ctx.dirty = 1;
        uint8_t * dst_base = g_label_ctx.batch_buf;
        int32_t dbw = g_label_ctx.bw;
        if(gdb->header.cf == LV_COLOR_FORMAT_A8) {
            const uint8_t * alpha = gdb->data;
            uint8_t cr = gd->color.red, cg = gd->color.green, cb = gd->color.blue;
            uint32_t gopa = gd->opa;
            for(int32_t y = sy0; y < sy1; y++) {
                const uint8_t * arow = alpha + (size_t)y * stride;
                uint8_t * drow = dst_base + ((size_t)(dy0 + y) * dbw + (dx0 + sx0)) * 4;
                for(int32_t x = sx0; x < sx1; x++, drow += 4) {
                    uint8_t sa = (uint8_t)((arow[x] * gopa) >> 8);
                    if(sa == 0) continue;
                    /* Store premultiplied ABGR8888 so ThorVG skips its GPU
                     * TextureMgr::flushPreprocess FBO pass entirely. */
                    uint8_t pr = (uint8_t)((cr * sa) / 255);
                    uint8_t pg = (uint8_t)((cg * sa) / 255);
                    uint8_t pb = (uint8_t)((cb * sa) / 255);
                    if(drow[3] == 0 || sa == 255) {
                        drow[0] = pr; drow[1] = pg; drow[2] = pb; drow[3] = sa;
                    } else {
                        uint32_t inv = 255 - sa;
                        drow[0] = (uint8_t)(pr + (drow[0] * inv) / 255);
                        drow[1] = (uint8_t)(pg + (drow[1] * inv) / 255);
                        drow[2] = (uint8_t)(pb + (drow[2] * inv) / 255);
                        drow[3] = (uint8_t)(sa + (drow[3] * inv) / 255);
                    }
                }
            }
        } else {
            const uint8_t * s = gdb->data;
            uint32_t gopa = gd->opa;
            for(int32_t y = sy0; y < sy1; y++) {
                const uint8_t * srow = s + (size_t)y * stride;
                uint8_t * drow = dst_base + ((size_t)(dy0 + y) * dbw + (dx0 + sx0)) * 4;
                for(int32_t x = sx0; x < sx1; x++, drow += 4) {
                    const uint8_t * q = srow + (size_t)x * 4;
                    uint8_t sa = (uint8_t)((q[3] * gopa) >> 8);
                    if(sa == 0) continue;
                    drow[0] = (uint8_t)((q[2] * sa) / 255);
                    drow[1] = (uint8_t)((q[1] * sa) / 255);
                    drow[2] = (uint8_t)((q[0] * sa) / 255);
                    drow[3] = sa;
                }
            }
        }
        return;
    }

    uint8_t * rgba = malloc((size_t)bw * bh * 4);
    if(!rgba) return;
    if(gdb->header.cf == LV_COLOR_FORMAT_A8) {
        const uint8_t * alpha = gdb->data;
        for(int32_t y = 0; y < bh; y++) {
            for(int32_t x = 0; x < bw; x++) {
                uint8_t sa = (uint8_t)((alpha[y * stride + x] * gd->opa) >> 8);
                uint8_t * p = rgba + ((size_t)y * bw + x) * 4;
                p[0] = (uint8_t)((gd->color.red * sa) / 255);
                p[1] = (uint8_t)((gd->color.green * sa) / 255);
                p[2] = (uint8_t)((gd->color.blue * sa) / 255);
                p[3] = sa;
            }
        }
    } else {
        /* ARGB8888 (e.g. color glyph): swap BGR->RGB + premultiply into ABGR8888 */
        const uint8_t * s = gdb->data;
        for(int32_t y = 0; y < bh; y++) {
            for(int32_t x = 0; x < bw; x++) {
                const uint8_t * q = s + (size_t)y * stride + (size_t)x * 4;
                uint8_t sa = (uint8_t)((q[3] * gd->opa) >> 8);
                uint8_t * p = rgba + ((size_t)y * bw + x) * 4;
                p[0] = (uint8_t)((q[2] * sa) / 255);
                p[1] = (uint8_t)((q[1] * sa) / 255);
                p[2] = (uint8_t)((q[0] * sa) / 255);
                p[3] = sa;
            }
        }
    }
    Tvg_Paint pic = tvg_picture_new();
    /* user_owned=false -> Ownership::Transfer: ThorVG takes the buffer (the old
     * code passed true=Borrow then freed it immediately, so the deferred canvas
     * draw sampled freed memory -> faint/garbled glyphs). Do NOT free on success. */
    if(tvg_picture_load_pixels(pic, (const uint32_t *)rgba, bw, bw, bh, TVG_COLORSPACE_ABGR8888, false) == TVG_RESULT_SUCCESS) {
        tvg_picture_set_size(pic, (float)bw, (float)bh);
        tvg_paint_translate(pic, gd->letter_coords->x1 + g_label_ctx.ox, gd->letter_coords->y1 + g_label_ctx.oy);
        gl_add(g_label_ctx.cv, pic);
    } else {
        tvg_paint_unref(pic, true);
        free(rgba);
    }
}

static void build_label(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_label_dsc_t * dsc = t->draw_dsc;
    g_label_ctx.cv = cv;
    g_label_ctx.ox = -layer->buf_area.x1;
    g_label_ctx.oy = -layer->buf_area.y1;
    g_label_ctx.batch_buf = NULL;
    g_label_ctx.dirty = 0;

    /* Batch all characters of this label into ONE clipped RGBA texture instead
     * of one GL texture + draw call per glyph (~15-20x fewer textures/frame). */
    lv_area_t bb = t->area;
    bb.x1 -= 4; bb.y1 -= 4; bb.x2 += 4; bb.y2 += 4;
    lv_area_t clip = t->clip_area;
    lv_area_intersect(&clip, &clip, &layer->buf_area);
    if(!lv_area_intersect(&bb, &bb, &clip)) return;
    int32_t bw = lv_area_get_width(&bb), bh = lv_area_get_height(&bb);
    if(bw > 0 && bh > 0 && (size_t)bw * (size_t)bh <= (size_t)2048 * 1024) {
        /* Label GPU-picture LRU cache: reuse premultiplied Tvg_Paint via
         * tvg_paint_duplicate() to skip CPU glyph blitting & texture upload. */
        int cacheable = (dsc->text && dsc->sel_start == dsc->sel_end && dsc->decor == LV_TEXT_DECOR_NONE);
        uint64_t lkey = 0;
        if(cacheable) {
            size_t slen = strlen(dsc->text);
            size_t tlen = (dsc->text_length < slen) ? (size_t)dsc->text_length : slen;
            int32_t rx = t->area.x1 - bb.x1, ry = t->area.y1 - bb.y1;
            int32_t aw = lv_area_get_width(&t->area), ah = lv_area_get_height(&t->area);
            lkey = 14695981039346656037ULL;
            lkey = fnv1a_bytes(lkey, dsc->text, tlen);
            lkey = fnv1a_bytes(lkey, &dsc->font, sizeof dsc->font);
            lkey = fnv1a_bytes(lkey, &dsc->color, sizeof dsc->color);
            lkey = fnv1a_bytes(lkey, &dsc->opa, sizeof dsc->opa);
            lkey = fnv1a_bytes(lkey, &dsc->letter_space, sizeof dsc->letter_space);
            lkey = fnv1a_bytes(lkey, &dsc->line_space, sizeof dsc->line_space);
            lkey = fnv1a_bytes(lkey, &dsc->align, sizeof dsc->align);
            lkey = fnv1a_bytes(lkey, &dsc->ofs_x, sizeof dsc->ofs_x);
            lkey = fnv1a_bytes(lkey, &dsc->ofs_y, sizeof dsc->ofs_y);
            lkey = fnv1a_bytes(lkey, &rx, sizeof rx);
            lkey = fnv1a_bytes(lkey, &ry, sizeof ry);
            lkey = fnv1a_bytes(lkey, &aw, sizeof aw);
            lkey = fnv1a_bytes(lkey, &ah, sizeof ah);
            Tvg_Paint cached = label_cache_get(lkey, bw, bh);
            if(cached) {
                tvg_paint_translate(cached, (float)(bb.x1 + g_label_ctx.ox),
                                    (float)(bb.y1 + g_label_ctx.oy));
                target_add(cv, cached);
                return;
            }
        }
        uint8_t * buf = calloc((size_t)bw * (size_t)bh, 4);
        if(buf) {
            g_label_ctx.batch_buf = buf;
            g_label_ctx.bx = bb.x1; g_label_ctx.by = bb.y1;
            g_label_ctx.bw = bw;    g_label_ctx.bh = bh;
            lv_draw_label_iterate_characters(t, dsc, &t->area, glyph_cb);
            g_label_ctx.batch_buf = NULL;
            if(g_label_ctx.dirty) {
                Tvg_Paint pic = cacheable ? label_cache_put(lkey, bw, bh, buf) : NULL;
                if(pic) {
                    tvg_paint_translate(pic, (float)(bb.x1 + g_label_ctx.ox),
                                        (float)(bb.y1 + g_label_ctx.oy));
                    target_add(cv, pic);
                    return;
                }
                pic = tvg_picture_new();
                if(tvg_picture_load_pixels(pic, (const uint32_t *)buf, bw, bw, bh,
                                           TVG_COLORSPACE_ABGR8888, false) == TVG_RESULT_SUCCESS) {
                    tvg_picture_set_size(pic, (float)bw, (float)bh);
                    tvg_paint_translate(pic, (float)(bb.x1 + g_label_ctx.ox),
                                        (float)(bb.y1 + g_label_ctx.oy));
                    /* Already clipped to bb = area ∩ clip_area: skip ThorVG stencil clip */
                    target_add(cv, pic);
                    return;
                }
                tvg_paint_unref(pic, true);
            }
            free(buf);
            return;
        }
    }
    lv_draw_label_iterate_characters(t, dsc, &t->area, glyph_cb);
}

/* ---- letter: a single glyph (LVGL emits LETTER tasks for styled letters) ---- */
static void build_letter(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_letter_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN) return;
    g_label_ctx.cv = cv;
    g_label_ctx.ox = -layer->buf_area.x1;
    g_label_ctx.oy = -layer->buf_area.y1;
    g_label_ctx.batch_buf = NULL;
    g_label_ctx.dirty = 0;
    lv_draw_glyph_dsc_t gd;
    lv_draw_glyph_dsc_init(&gd);
    gd.opa = dsc->opa;
    gd.bg_coords = NULL;
    gd.color = dsc->color;
    gd.rotation = dsc->rotation;
    gd.pivot = dsc->pivot;
    lv_point_t pos = { t->area.x1, t->area.y1 };
    lv_draw_unit_draw_letter_internal(t, &gd, &pos, dsc->font, dsc->unicode, glyph_cb);
    if(gd._draw_buf) { lv_draw_buf_destroy(gd._draw_buf); gd._draw_buf = NULL; }
}

/* ---- image: decoded pixels -> picture ------------------------------------- */
static void image_dsc_to_matrix(lv_matrix_t * m, int32_t x, int32_t y,
                                const lv_draw_image_dsc_t * dsc)
{
    lv_matrix_identity(m);
    lv_matrix_translate(m, (float)x, (float)y);
    if(dsc->rotation != 0 || dsc->scale_x != LV_SCALE_NONE || dsc->scale_y != LV_SCALE_NONE) {
        lv_point_t pivot = dsc->pivot;
        lv_matrix_translate(m, (float)pivot.x, (float)pivot.y);
        if(dsc->rotation != 0) lv_matrix_rotate(m, dsc->rotation * 0.1f);
        if(dsc->scale_x != LV_SCALE_NONE || dsc->scale_y != LV_SCALE_NONE) {
            lv_matrix_scale(m, (float)dsc->scale_x / LV_SCALE_NONE,
                               (float)dsc->scale_y / LV_SCALE_NONE);
        }
        lv_matrix_translate(m, (float)-pivot.x, (float)-pivot.y);
    }
}

static int convert_image_to_premul_abgr(const lv_draw_buf_t * dec_buf, uint8_t cf,
                                        int32_t w, int32_t h, uint8_t * rgba)
{
    uint32_t stride = dec_buf->header.stride;
    if(cf == LV_COLOR_FORMAT_ARGB8888) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 4, d += 4) {
                uint8_t a = s[3];
                if(a == 255) {
                    d[0] = s[2]; d[1] = s[1]; d[2] = s[0]; d[3] = 255;
                } else if(a == 0) {
                    d[0] = 0; d[1] = 0; d[2] = 0; d[3] = 0;
                } else {
                    d[0] = mul_div255(s[2], a);
                    d[1] = mul_div255(s[1], a);
                    d[2] = mul_div255(s[0], a);
                    d[3] = a;
                }
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_ARGB8888_PREMULTIPLIED) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 4, d += 4) {
                d[0] = s[2]; d[1] = s[1]; d[2] = s[0]; d[3] = s[3];
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_XRGB8888) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 4, d += 4) {
                d[0] = s[2]; d[1] = s[1]; d[2] = s[0]; d[3] = 255;
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_RGB888) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 3, d += 4) {
                d[0] = s[2]; d[1] = s[1]; d[2] = s[0]; d[3] = 255;
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_RGB565) {
        for(int32_t y = 0; y < h; y++) {
            const uint16_t * s = (const uint16_t *)(dec_buf->data + (size_t)y * stride);
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, d += 4) {
                uint16_t p = s[x];
                uint8_t r = (uint8_t)((p >> 11) & 0x1F);
                uint8_t g = (uint8_t)((p >> 5) & 0x3F);
                uint8_t b = (uint8_t)(p & 0x1F);
                d[0] = (uint8_t)((r << 3) | (r >> 2));
                d[1] = (uint8_t)((g << 2) | (g >> 4));
                d[2] = (uint8_t)((b << 3) | (b >> 2));
                d[3] = 255;
            }
        }
        return 1;
    }
    return 0;
}

static void build_image(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_image_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN) return;
    lv_image_decoder_dsc_t dec;
    if(lv_image_decoder_open(&dec, dsc->src, NULL) != LV_RESULT_OK) return;
    if(dec.decoded && dec.decoded->data) {
        int32_t w = dec.header.w, h = dec.header.h;
        uint8_t cf = (uint8_t)dec.decoded->header.cf;
        uint32_t stride = dec.decoded->header.stride;
        size_t total_bytes = (size_t)h * stride;
        uint64_t chash = sample_pixel_hash(dec.decoded->data, total_bytes);
        Tvg_Paint pic = image_cache_get(dec.decoded->data, w, h, cf, chash);
        if(!pic) {
            uint8_t * rgba = malloc((size_t)w * h * 4);
            if(rgba) {
                if(convert_image_to_premul_abgr(dec.decoded, cf, w, h, rgba)) {
                    pic = image_cache_put(dec.decoded->data, w, h, cf, chash, rgba);
                    if(!pic) {
                        pic = tvg_picture_new();
                        if(tvg_picture_load_pixels(pic, (const uint32_t *)rgba, w, w, h,
                                                   TVG_COLORSPACE_ABGR8888, false) == TVG_RESULT_SUCCESS) {
                            tvg_picture_set_size(pic, (float)w, (float)h);
                        } else {
                            tvg_paint_unref(pic, true);
                            pic = NULL;
                            free(rgba);
                        }
                    }
                } else {
                    free(rgba);
                }
            }
        }
        if(pic) {
            tvg_paint_set_opacity(pic, dsc->opa);
            lv_matrix_t im;
            image_dsc_to_matrix(&im, t->area.x1 - layer->buf_area.x1,
                                t->area.y1 - layer->buf_area.y1, dsc);
            Tvg_Matrix itm; matrix_to_tvg(&itm, &im);
            tvg_paint_set_transform(pic, &itm);
            gl_add(cv, pic);
        }
    }
    lv_image_decoder_close(&dec);
}

/* ---- LAYER: composite a child layer (GPU FBO) into the current canvas ------ */
static void build_layer(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_image_dsc_t * dsc = t->draw_dsc;
    lv_layer_t * child = (lv_layer_t *)dsc->src;
    if(!child) return;
    int32_t cw = lv_area_get_width(&child->buf_area);
    int32_t ch = lv_area_get_height(&child->buf_area);
    if(cw <= 0 || ch <= 0) return;
    gl_fbo_t * cf = (gl_fbo_t *)child->user_data;

    /* Zero-readback fast path: transient sub-layers captured as a Tvg_Scene are
     * transformed and attached directly into the parent canvas/scene! */
    if(cf && cf->scene) {
        Tvg_Paint sc = cf->scene;
        cf->scene = NULL;
        free(cf);
        child->user_data = NULL;
        tvg_paint_set_opacity(sc, dsc->opa);
        lv_matrix_t im;
        image_dsc_to_matrix(&im, t->area.x1 - layer->buf_area.x1,
                            t->area.y1 - layer->buf_area.y1, dsc);
        Tvg_Matrix itm; matrix_to_tvg(&itm, &im);
        tvg_paint_set_transform(sc, &itm);
        gl_add(cv, sc);
        return;
    }

    uint8_t * rgba = malloc((size_t)cw * ch * 4);
    if(!rgba) return;
    /* Prefer the live GPU FBO: it holds the child's content even when the child
     * has not been flushed yet. Only fall back to the CPU draw_buf once
     * flush_layer has read it back (and released the FBO). Reading the CPU buf
     * first blanks layers that are composited before their flush. */
    if(cf && cf->fbo) {
        glBindFramebuffer(GL_FRAMEBUFFER, cf->fbo);
        glViewport(0, 0, cw, ch);
        /* The child's paints are only QUEUED in its canvas until it is drawn.
         * LVGL can composite a layer before flushing it, so rasterize here or
         * the readback returns whatever the (possibly recycled) FBO held. */
        Tvg_Canvas ccv = canvas_find(cf->fbo, cw, ch);
        if(ccv) {
            if(tvg_canvas_draw(ccv, false) == TVG_RESULT_SUCCESS) tvg_canvas_sync(ccv);
        }
        glReadPixels(0, 0, cw, ch, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        uint8_t * tmp = malloc((size_t)cw * 4);
        for(int32_t y = 0; y < ch / 2; y++) {
            uint8_t * a = rgba + (size_t)y * cw * 4;
            uint8_t * b = rgba + (size_t)(ch - 1 - y) * cw * 4;
            memcpy(tmp, a, (size_t)cw * 4); memcpy(a, b, (size_t)cw * 4); memcpy(b, tmp, (size_t)cw * 4);
        }
        free(tmp);
        fbo_release(cf); child->user_data = NULL;
    } else if(child->draw_buf && child->draw_buf->data) {
        uint32_t stride = child->draw_buf->header.stride;
        for(int32_t y = 0; y < ch; y++) {
            const uint8_t * s = child->draw_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * cw * 4;
            for(int32_t x = 0; x < cw; x++) { d[x*4]=s[x*4+2]; d[x*4+1]=s[x*4+1]; d[x*4+2]=s[x*4]; d[x*4+3]=s[x*4+3]; }
        }
        if(cf) { fbo_release(cf); child->user_data = NULL; }
    } else { free(rgba); return; }
    Tvg_Paint pic = tvg_picture_new();
    if(tvg_picture_load_pixels(pic, (const uint32_t *)rgba, cw, cw, ch, TVG_COLORSPACE_ABGR8888S, false) == TVG_RESULT_SUCCESS) {
        tvg_picture_set_size(pic, (float)cw, (float)ch);
        tvg_paint_set_opacity(pic, dsc->opa);
        lv_matrix_t im;
        image_dsc_to_matrix(&im, t->area.x1 - layer->buf_area.x1,
                            t->area.y1 - layer->buf_area.y1, dsc);
        Tvg_Matrix itm; matrix_to_tvg(&itm, &im);
        tvg_paint_set_transform(pic, &itm);
        gl_add(cv, pic);
    } else { tvg_paint_unref(pic, true); free(rgba); }
}

/* ---- add a task's paints to the persistent layer canvas (no draw/readback) - */
static void render_task(lv_draw_thorvg_gl_unit_t * u, lv_draw_task_t * t)
{
    lv_layer_t * layer = t->target_layer;
    /* No draw_buf requirement: LVGL allocates a transient layer's CPU buffer
     * lazily, and the GPU path renders into the layer FBO, never the CPU buffer.
     * Requiring it silently dropped every task targeting such a layer (rotated
     * text is drawn into a sub-layer, so it vanished). */
    if(!layer || (!u->canvas && !u->scene)) return;
    Tvg_Canvas cv = u->canvas;

    /* Use the task's OWN clip snapshot, not layer->_clip_area (LVGL changes the
     * latter as further tasks are added). Skip the ThorVG stencil clipper when
     * the task's geometry is already completely inside clip_area (eliminates
     * ~90% of per-paint stencil passes while keeping identical pixels). */
    {
        int32_t lw = lv_area_get_width(&layer->buf_area);
        int32_t lh = lv_area_get_height(&layer->buf_area);
        lv_area_t c = t->clip_area;
        lv_area_intersect(&c, &c, &layer->buf_area);
        int is_bounded = (t->type == LV_DRAW_TASK_TYPE_FILL ||
                          t->type == LV_DRAW_TASK_TYPE_BORDER ||
                          t->type == LV_DRAW_TASK_TYPE_LABEL ||
                          t->type == LV_DRAW_TASK_TYPE_LETTER ||
                          t->type == LV_DRAW_TASK_TYPE_TRIANGLE);
        int overflows;
        if(t->type == LV_DRAW_TASK_TYPE_IMAGE) {
            lv_draw_image_dsc_t * idsc = t->draw_dsc;
            if(idsc->rotation == 0 && idsc->scale_x == LV_SCALE_NONE && idsc->scale_y == LV_SCALE_NONE) {
                overflows = (t->area.x1 < c.x1 || t->area.y1 < c.y1 ||
                             t->area.x2 > c.x2 || t->area.y2 > c.y2);
            } else {
                /* Compute exact transformed 4-corner AABB in screen coords */
                float iw = (float)lv_area_get_width(&t->area);
                float ih = (float)lv_area_get_height(&t->area);
                float px = (float)idsc->pivot.x, py = (float)idsc->pivot.y;
                float sx = (float)idsc->scale_x / (float)LV_SCALE_NONE;
                float sy = (float)idsc->scale_y / (float)LV_SCALE_NONE;
                float rad = (idsc->rotation * 0.1f) * 3.14159265f / 180.0f;
                float cs = cosf(rad), sn = sinf(rad);
                float cx0 = (float)t->area.x1 + px, cy0 = (float)t->area.y1 + py;
                float xs[2] = { -px * sx, (iw - px) * sx };
                float ys[2] = { -py * sy, (ih - py) * sy };
                float minx = 1e9f, miny = 1e9f, maxx = -1e9f, maxy = -1e9f;
                for(int ix = 0; ix < 2; ix++) {
                    for(int iy = 0; iy < 2; iy++) {
                        float rx = cx0 + xs[ix] * cs - ys[iy] * sn;
                        float ry = cy0 + xs[ix] * sn + ys[iy] * cs;
                        if(rx < minx) minx = rx; if(rx > maxx) maxx = rx;
                        if(ry < miny) miny = ry; if(ry > maxy) maxy = ry;
                    }
                }
                overflows = (minx < (float)c.x1 || miny < (float)c.y1 ||
                             maxx > (float)(c.x2 + 1) || maxy > (float)(c.y2 + 1));
            }
        } else {
            overflows = !is_bounded ||
                        t->area.x1 < c.x1 || t->area.y1 < c.y1 ||
                        t->area.x2 > c.x2 || t->area.y2 > c.y2;
        }
        g_task_clip.x = (float)(c.x1 - layer->buf_area.x1);
        g_task_clip.y = (float)(c.y1 - layer->buf_area.y1);
        g_task_clip.w = (float)lv_area_get_width(&c);
        g_task_clip.h = (float)lv_area_get_height(&c);
        /* Scene-backed transient sub-layers have no FBO boundary, so any task
         * overflowing clip_area MUST be clipped even when clip_area == buf_area. */
        int is_sublayer_scene = (u->scene != NULL && u->canvas == NULL);
        g_task_clip.active = (overflows && g_task_clip.w > 0 && g_task_clip.h > 0 &&
                              (is_sublayer_scene ||
                               g_task_clip.w < lw || g_task_clip.h < lh ||
                               g_task_clip.x > 0 || g_task_clip.y > 0));
    }

    if(t->type == LV_DRAW_TASK_TYPE_VECTOR) {
        lv_draw_vector_dsc_t * dsc = t->draw_dsc;
        if(dsc->task_list) {
            if(g_task_clip.active) {
                /* Group all vector subtasks into ONE scene with ONE shared clip
                 * instead of attaching a separate stencil clipper per shape
                 * (e.g. 1 stencil pass instead of 256 on vector-heavy canvases). */
                Tvg_Paint scene = tvg_scene_new();
                draw_state_t st = { scene, 1, -layer->buf_area.x1, -layer->buf_area.y1, t->opa };
                lv_vector_for_each_destroy_tasks(dsc->task_list, subtask_cb, &st);
                dsc->task_list = NULL;
                gl_add(cv, scene);
            } else {
                draw_state_t st = { u->scene ? (void *)u->scene : (void *)cv,
                                    u->scene ? 1 : 0,
                                    -layer->buf_area.x1, -layer->buf_area.y1, t->opa };
                lv_vector_for_each_destroy_tasks(dsc->task_list, subtask_cb, &st);
                dsc->task_list = NULL;
            }
        }
    }
    else if(t->type == LV_DRAW_TASK_TYPE_FILL) build_fill(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_TRIANGLE) build_triangle(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_BORDER) build_border(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_BOX_SHADOW) build_box_shadow(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_ARC) build_arc(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_LINE) build_line(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_LABEL) build_label(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_LETTER) build_letter(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_IMAGE) build_image(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_LAYER) build_layer(u, cv, t, layer);
}

/* ---- draw unit callbacks -------------------------------------------------- */
static int32_t evaluate_cb(lv_draw_unit_t * unit, lv_draw_task_t * task)
{
    LV_UNUSED(unit);
    switch(task->type) {
        case LV_DRAW_TASK_TYPE_VECTOR:
        case LV_DRAW_TASK_TYPE_FILL:
        case LV_DRAW_TASK_TYPE_TRIANGLE:
        case LV_DRAW_TASK_TYPE_BORDER:
        case LV_DRAW_TASK_TYPE_BOX_SHADOW:
        case LV_DRAW_TASK_TYPE_ARC:
        case LV_DRAW_TASK_TYPE_LINE:
        case LV_DRAW_TASK_TYPE_IMAGE:
        case LV_DRAW_TASK_TYPE_LABEL:
        case LV_DRAW_TASK_TYPE_LETTER:
        case LV_DRAW_TASK_TYPE_LAYER:
            task->preference_score = 100;
            task->preferred_draw_unit_id = THORVG_GL_UNIT_ID;
            break;
        default:
            return 0;
    }
    return 1;
}

static int32_t dispatch_cb(lv_draw_unit_t * unit, lv_layer_t * layer)
{
    lv_draw_thorvg_gl_unit_t * u = (lv_draw_thorvg_gl_unit_t *)unit;
    lv_draw_task_t * t = lv_draw_get_available_task(layer, NULL, THORVG_GL_UNIT_ID);
    if(!t || t->preferred_draw_unit_id != THORVG_GL_UNIT_ID) {
        /* Flush only once LVGL has finished adding all tasks to this layer
         * (all_tasks_added). Flushing on every mid-frame dispatch_cb call
         * triggered 7-50 separate tvg_canvas_draw + tvg_canvas_sync stalls per
         * frame instead of one batched GPU pass. */
        if(u->current_layer == layer && layer->all_tasks_added) {
            flush_layer(u);
        }
        return LV_DRAW_UNIT_IDLE;
    }
    if(u->current_layer != layer) {
        flush_layer(u);          /* flush previous layer before switching */
        start_layer(u, layer);
    }
    t->state = LV_DRAW_TASK_STATE_IN_PROGRESS;
    double _tr2 = gl_now_ms();
    render_task(u, t);
    g_t_render += gl_now_ms() - _tr2; g_n_tasks++;
    t->state = LV_DRAW_TASK_STATE_FINISHED;
    lv_draw_dispatch_request();
    return 1;
}

static int32_t delete_cb(lv_draw_unit_t * unit)
{
    lv_draw_thorvg_gl_unit_t * u = (lv_draw_thorvg_gl_unit_t *)unit;
    /* Destroy all canvases (and their prev_scene/cur_scene duplicates) BEFORE
     * clearing Borrow-backed label/image caches so no RawLoader outlives rgba. */
    for(int i = 0; i < GL_CANVAS_SLOTS; i++) {
        if(g_canvas_slots[i].cv) { tvg_canvas_destroy(g_canvas_slots[i].cv); g_canvas_slots[i].cv = NULL; }
        g_canvas_slots[i].prev_scene = NULL;
        g_canvas_slots[i].cur_scene = NULL;
        g_canvas_slots[i].fbo = 0;
    }
    caches_clear();
    if(g_disp_fbo.fbo) {
        glDeleteFramebuffers(1, &g_disp_fbo.fbo); glDeleteTextures(1, &g_disp_fbo.tex);
        g_disp_fbo.fbo = g_disp_fbo.tex = 0;
    }
    if(u->fbo) { glDeleteFramebuffers(1, &u->fbo); glDeleteTextures(1, &u->tex); }
    free(u->readback);
    if(g_unit == u) g_unit = NULL;
    return 0;
}

void lv_draw_thorvg_gl_init(void)
{
    if(g_unit) return;
    tvg_engine_init(0);
    g_unit = lv_draw_create_unit(sizeof(lv_draw_thorvg_gl_unit_t));
    g_unit->canvas_slot_idx = -1;
    g_unit->base_unit.dispatch_cb = dispatch_cb;
    g_unit->base_unit.evaluate_cb = evaluate_cb;
    g_unit->base_unit.delete_cb = delete_cb;
    g_unit->base_unit.name = "thorvg_gl";
    LV_LOG_INFO("thorvg_gl draw unit registered");
}

#endif /*LV_USE_DRAW_THORVG_GL*/