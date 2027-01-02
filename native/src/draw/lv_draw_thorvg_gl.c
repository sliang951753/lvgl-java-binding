/**
 * @file lv_draw_thorvg_gl.c
 * ThorVG GL draw unit: standalone OpenGL ES 3.0 GPU draw unit for LVGL 9.6.1.
 * Implements all 13 LVGL draw task types (FILL, BORDER, BOX_SHADOW, LETTER,
 * LABEL, IMAGE, ARC, LINE, BLUR, TRIANGLE, LAYER, MASK_RECTANGLE, VECTOR) with
 * LV_USE_DRAW_SW=0 and LV_USE_THORVG=0.
 *  - Display layer: persistent zero-copy GPU FBO + double-buffered scene handoff.
 *  - Transient sub-layers: zero-FBO Tvg_Scene composition directly on parent.
 *  - CPU-backed layers (lv_canvas / headless): single batched glReadPixels.
 */
#include "lv_draw_thorvg_gl.h"

#if LV_USE_DRAW_THORVG_GL

#include "draw/lv_draw_private.h"
#include "draw/lv_draw_label_private.h"
#include "draw/lv_draw_vector_private.h"
#include "image/lv_image_decoder_private.h"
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

static Tvg_Blend_Method image_blend_to_tvg(lv_blend_mode_t b)
{
    switch(b) {
        case LV_BLEND_MODE_ADDITIVE: return TVG_BLEND_METHOD_ADD;
        case LV_BLEND_MODE_MULTIPLY: return TVG_BLEND_METHOD_MULTIPLY;
        case LV_BLEND_MODE_DIFFERENCE: return TVG_BLEND_METHOD_DIFFERENCE;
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

/* Forward declaration: GPU-cached premultiplied image loader (shared by
 * LV_DRAW_TASK_TYPE_IMAGE and LV_VECTOR_DRAW_STYLE_PATTERN). */
static Tvg_Paint load_cached_image_paint(const lv_draw_buf_t * dec_buf, int32_t w, int32_t h,
                                         lv_color_t recolor, lv_opa_t recolor_opa);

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
        lv_image_decoder_dsc_t dd;
        lv_image_decoder_args_t args;
        memset(&args, 0, sizeof args);
        args.premultiply = 1;
        if(dsc->img_dsc.src &&
           lv_image_decoder_open(&dd, dsc->img_dsc.src, &args) == LV_RESULT_OK &&
           dd.decoded && dd.decoded->data) {
            int32_t iw = (int32_t)dd.decoded->header.w;
            int32_t ihh = (int32_t)dd.decoded->header.h;
            Tvg_Paint img = load_cached_image_paint(dd.decoded, iw, ihh,
                                                    dsc->img_dsc.recolor, dsc->img_dsc.recolor_opa);
            if(img) {
                lv_matrix_t imx = *m;
                if(dsc->fill_units == LV_VECTOR_FILL_UNITS_OBJECT_BOUNDING_BOX) {
                    /* Match LVGL SW: translate by path's untransformed local origin */
                    Tvg_Matrix id = {1,0,0, 0,1,0, 0,0,1};
                    Tvg_Matrix saved; matrix_to_tvg(&saved, m);
                    tvg_paint_set_transform(obj, &id);
                    float bx = 0, by = 0, bw = 0, bh = 0;
                    tvg_paint_get_aabb(obj, &bx, &by, &bw, &bh);
                    tvg_paint_set_transform(obj, &saved);
                    lv_matrix_translate(&imx, bx, by);
                }
                lv_matrix_multiply(&imx, &dsc->matrix);
                Tvg_Matrix imtx; matrix_to_tvg(&imtx, &imx);
                tvg_paint_set_transform(img, &imtx);
                Tvg_Paint clip = tvg_paint_duplicate(obj);
                if(clip) tvg_paint_set_clip(img, clip);
                tvg_paint_set_opacity(img, LV_UDIV255(dsc->img_dsc.opa * opa));
                if(is_scene) tvg_scene_add((Tvg_Paint)container, img);
                else target_add((Tvg_Canvas)container, img);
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
    lv_area_t task_clip;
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
    tvg_rect_t rc; area_to_rect(&rc, &dsc->scissor_area);

    if(!path) {  /* clear rect */
        Tvg_Paint obj = tvg_shape_new();
        tvg_shape_append_rect(obj, rc.x + st->translate_x, rc.y + st->translate_y, rc.w, rc.h, 0, 0, true);
        tvg_shape_set_fill_color(obj, dsc->fill_dsc.color.red, dsc->fill_dsc.color.green,
                                 dsc->fill_dsc.color.blue, dsc->fill_dsc.opa);
        tvg_paint_set_opacity(obj, st->opa);
        vector_add(st, obj);
        return;
    }

    int has_scissor = (dsc->scissor_area.x1 > st->task_clip.x1 ||
                       dsc->scissor_area.y1 > st->task_clip.y1 ||
                       dsc->scissor_area.x2 < st->task_clip.x2 ||
                       dsc->scissor_area.y2 < st->task_clip.y2);
    lv_area_t sc = dsc->scissor_area;
    if(has_scissor && !lv_area_intersect(&sc, &sc, &st->task_clip)) return;

    Tvg_Paint obj = tvg_shape_new();
    lv_matrix_t matrix; lv_matrix_identity(&matrix);
    lv_matrix_translate(&matrix, st->translate_x, st->translate_y);
    lv_matrix_multiply(&matrix, &dsc->matrix);
    Tvg_Matrix mtx; matrix_to_tvg(&mtx, &matrix);
    tvg_paint_set_transform(obj, &mtx);
    path_to_tvg(obj, path);

    void * target_container = st->container;
    int target_is_scene = st->is_scene;
    Tvg_Paint sc_group = NULL;
    if(has_scissor) {
        sc_group = tvg_scene_new();
        target_container = sc_group;
        target_is_scene = 1;
    }
    set_fill(target_container, target_is_scene, obj, &dsc->fill_dsc, &matrix, st->opa);
    set_stroke(obj, &dsc->stroke_dsc);
    tvg_paint_set_blend_method(obj, blend_to_tvg(dsc->blend_mode));
    tvg_paint_set_opacity(obj, st->opa);

    if(sc_group) {
        tvg_scene_add(sc_group, obj);
        Tvg_Paint cl = tvg_shape_new();
        tvg_shape_append_rect(cl, (float)(sc.x1 + st->translate_x), (float)(sc.y1 + st->translate_y),
                              (float)lv_area_get_width(&sc), (float)lv_area_get_height(&sc), 0, 0, true);
        tvg_paint_set_clip(sc_group, cl);
        vector_add(st, sc_group);
    } else {
        vector_add(st, obj);
    }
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
static EGLContext g_active_ctx;
static void ensure_gl_context(lv_draw_thorvg_gl_unit_t * u);

/* Start a persistent canvas for a layer: load the current draw_buf as background
 * once, then accumulate all task paints until flush_layer(). */
static void start_layer(lv_draw_thorvg_gl_unit_t * u, lv_layer_t * layer)
{
    double _t0 = gl_now_ms();
    ensure_gl_context(u);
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
    Tvg_Gradient grad;
    int32_t wdt = lv_area_get_width(area);
    int32_t hgt = lv_area_get_height(area);
    float conic_sweep_ratio = 1.0f;

    if(g->dir == LV_GRAD_DIR_RADIAL) {
        grad = tvg_radial_gradient_new();
        int32_t fx0 = lv_pct_to_px(g->params.radial.focal.x, wdt);
        int32_t fy0 = lv_pct_to_px(g->params.radial.focal.y, hgt);
        int32_t ex0 = lv_pct_to_px(g->params.radial.end.x, wdt);
        int32_t ey0 = lv_pct_to_px(g->params.radial.end.y, hgt);
        int32_t fex = lv_pct_to_px(g->params.radial.focal_extent.x, wdt);
        int32_t fey = lv_pct_to_px(g->params.radial.focal_extent.y, hgt);
        int32_t eex = lv_pct_to_px(g->params.radial.end_extent.x, wdt);
        int32_t eey = lv_pct_to_px(g->params.radial.end_extent.y, hgt);
        float fx = (float)(area->x1 + fx0 + ox);
        float fy = (float)(area->y1 + fy0 + oy);
        float ex = (float)(area->x1 + ex0 + ox);
        float ey = (float)(area->y1 + ey0 + oy);
        float dfx = (float)(fex - fx0), dfy = (float)(fey - fy0);
        float dex = (float)(eex - ex0), dey = (float)(eey - ey0);
        tvg_radial_gradient_set(grad, ex, ey, sqrtf(dex * dex + dey * dey),
                                fx, fy, sqrtf(dfx * dfx + dfy * dfy));
    } else if(g->dir == LV_GRAD_DIR_CONICAL) {
        grad = tvg_conic_gradient_new();
        float cx = (float)(area->x1 + lv_pct_to_px(g->params.conical.center.x, wdt) + ox);
        float cy = (float)(area->y1 + lv_pct_to_px(g->params.conical.center.y, hgt) + oy);
        int32_t alpha = g->params.conical.start_angle % 360;
        if(alpha < 0) alpha += 360;
        int32_t beta = g->params.conical.end_angle % 360;
        if(beta < 0) beta += 360;
        if(beta <= alpha) beta += 360;
        conic_sweep_ratio = (float)(beta - alpha) / 360.0f;
        tvg_conic_gradient_set(grad, cx, cy, (float)alpha);
    } else {
        grad = tvg_linear_gradient_new();
        float x1, y1, x2, y2;
        if(g->dir == LV_GRAD_DIR_VER) { x1 = (float)area->x1; y1 = (float)area->y1; x2 = (float)area->x1; y2 = (float)area->y2; }
        else if(g->dir == LV_GRAD_DIR_HOR) { x1 = (float)area->x1; y1 = (float)area->y1; x2 = (float)area->x2; y2 = (float)area->y1; }
        else {
            /* LV_GRAD_DIR_LINEAR start/end are rect-local and may be LV_PCT(...) */
            x1 = (float)(area->x1 + lv_pct_to_px(g->params.linear.start.x, wdt));
            y1 = (float)(area->y1 + lv_pct_to_px(g->params.linear.start.y, hgt));
            x2 = (float)(area->x1 + lv_pct_to_px(g->params.linear.end.x, wdt));
            y2 = (float)(area->y1 + lv_pct_to_px(g->params.linear.end.y, hgt));
        }
        x1 += ox; y1 += oy; x2 += ox; y2 += oy;
        tvg_linear_gradient_set(grad, x1, y1, x2, y2);
    }
    uint32_t extra = (g->dir == LV_GRAD_DIR_CONICAL && g->stops_count > 0 && conic_sweep_ratio < 0.999f) ? 1u : 0u;
    uint32_t total_stops = (uint32_t)g->stops_count + extra;
    Tvg_Color_Stop stack_stops[18];
    Tvg_Color_Stop * stops = total_stops <= 18 ? stack_stops
        : malloc(sizeof(Tvg_Color_Stop) * total_stops);
    if(!stops) return grad;
    for(uint8_t i = 0; i < g->stops_count; i++) {
        stops[i].offset = (g->stops[i].frac / 255.0f) * conic_sweep_ratio;
        stops[i].r = g->stops[i].color.red; stops[i].g = g->stops[i].color.green;
        stops[i].b = g->stops[i].color.blue; stops[i].a = g->stops[i].opa;
    }
    if(extra) {
        stops[g->stops_count] = stops[g->stops_count - 1];
        stops[g->stops_count].offset = 1.0f;
    }
    tvg_gradient_set_color_stops(grad, stops, total_stops);
    tvg_gradient_set_spread(grad, g->extend == LV_GRAD_EXTEND_REPEAT ? TVG_STROKE_FILL_REPEAT
                                : g->extend == LV_GRAD_EXTEND_REFLECT ? TVG_STROKE_FILL_REFLECT
                                : TVG_STROKE_FILL_PAD);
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

static Tvg_Paint shadow_cache_get_or_build(float w, float h, float r, float blur_w,
                                           lv_color_t color, lv_opa_t opa);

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
    if(dsc->width > 0) {
        float pad = (float)dsc->width;
        Tvg_Paint pic = shadow_cache_get_or_build(w, h, r, pad, dsc->color, dsc->opa);
        if(pic) {
            tvg_picture_set_size(pic, w + pad * 2.0f, h + pad * 2.0f);
            tvg_paint_translate(pic, x - pad, y - pad);
            gl_add(cv, pic);
            return;
        }
    }
    Tvg_Paint s = tvg_shape_new();
    tvg_shape_append_rect(s, x, y, w, h, r, r, true);
    tvg_shape_set_fill_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
    gl_add(cv, s);
}

static void build_arc(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_arc_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN || dsc->width <= 0 || dsc->radius <= 0) return;
    if(fabsf((float)(dsc->end_angle - dsc->start_angle)) < 0.01f) return;

    int32_t width = dsc->width > dsc->radius ? dsc->radius : dsc->width;
    int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
    float cx = (float)(dsc->center.x + ox), cy = (float)(dsc->center.y + oy);
    /* LVGL dsc->radius is the OUTER radius (inner = radius - width); stroke centerline is radius - width/2 */
    float r = (float)dsc->radius - (float)width * 0.5f;
    if(r < 0.5f) r = 0.5f;

    Tvg_Paint s = tvg_shape_new();
    float raw_diff = fabsf((float)(dsc->end_angle - dsc->start_angle));
    if(raw_diff >= 360.0f) {
        tvg_shape_append_circle(s, cx, cy, r, r, true);
    } else {
        float start = (float)dsc->start_angle;
        float end = (float)dsc->end_angle;
        while(start >= 360.0f) start -= 360.0f;
        while(start < 0.0f) start += 360.0f;
        while(end >= 360.0f) end -= 360.0f;
        while(end < 0.0f) end += 360.0f;
        if(fabsf(end - start) < 0.01f) { tvg_paint_unref(s, true); return; }
        float sweep = end - start;
        if(sweep < 0.0f) sweep += 360.0f;
        int segs = (int)(sweep / 3.0f) + 2;
        for(int i = 0; i <= segs; i++) {
            float ang = (start + sweep * (float)i / (float)segs) * 3.14159265f / 180.0f;
            float x = cx + r * cosf(ang), y = cy + r * sinf(ang);
            if(i == 0) tvg_shape_move_to(s, x, y); else tvg_shape_line_to(s, x, y);
        }
    }
    tvg_shape_set_stroke_color(s, dsc->color.red, dsc->color.green, dsc->color.blue, dsc->opa);
    tvg_shape_set_stroke_width(s, (float)width);
    tvg_shape_set_stroke_cap(s, dsc->rounded ? TVG_STROKE_CAP_ROUND : TVG_STROKE_CAP_BUTT);
    tvg_shape_set_stroke_join(s, TVG_STROKE_JOIN_ROUND);
    gl_add(cv, s);
}

static void build_line(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_line_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN || dsc->width <= 0) return;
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
    tvg_shape_set_stroke_cap(s, (dsc->round_start || dsc->round_end) ? TVG_STROKE_CAP_ROUND : TVG_STROKE_CAP_BUTT);
    tvg_shape_set_stroke_join(s, TVG_STROKE_JOIN_ROUND);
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
    int is_a8 = (gdb->header.cf == LV_COLOR_FORMAT_A8);
    int is_argb32 = (gdb->header.cf == LV_COLOR_FORMAT_ARGB8888 ||
                     gdb->header.cf == LV_COLOR_FORMAT_ARGB8888_PREMULTIPLIED);
    if(!is_a8 && !is_argb32) return;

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
        if(is_a8) {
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
    if(is_a8) {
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
    /* user_owned=false -> Ownership::Transfer: ThorVG takes the buffer. */
    if(tvg_picture_load_pixels(pic, (const uint32_t *)rgba, bw, bw, bh, TVG_COLORSPACE_ABGR8888, false) == TVG_RESULT_SUCCESS) {
        tvg_picture_set_size(pic, (float)bw, (float)bh);
        float gx = (float)(gd->letter_coords->x1 + g_label_ctx.ox);
        float gy = (float)(gd->letter_coords->y1 + g_label_ctx.oy);
        if(gd->rotation % 3600 != 0 && gd->g) {
            /* Match lv_draw_sw_letter.c:190-193 glyph pivot formula */
            float px = (float)(gd->pivot.x - gd->g->ofs_x);
            float py = (float)(gd->g->box_h + gd->g->ofs_y);
            lv_matrix_t m;
            lv_matrix_identity(&m);
            lv_matrix_translate(&m, gx + px, gy + py);
            lv_matrix_rotate(&m, gd->rotation * 0.1f);
            lv_matrix_translate(&m, -px, -py);
            Tvg_Matrix tm; matrix_to_tvg(&tm, &m);
            tvg_paint_set_transform(pic, &tm);
        } else {
            tvg_paint_translate(pic, gx, gy);
        }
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
    if(dsc->opa <= LV_OPA_MIN) return;
    g_label_ctx.cv = cv;
    g_label_ctx.ox = -layer->buf_area.x1;
    g_label_ctx.oy = -layer->buf_area.y1;
    g_label_ctx.batch_buf = NULL;
    g_label_ctx.dirty = 0;

    /* Per-glyph rotation (dsc->rotation != 0) transforms each character around its
     * baseline pivot; dispatch directly through glyph_cb's matrix path. */
    if(dsc->rotation % 3600 != 0) {
        lv_draw_label_iterate_characters(t, dsc, &t->area, glyph_cb);
        return;
    }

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
    if(dsc->rotation != 0 || dsc->scale_x != LV_SCALE_NONE || dsc->scale_y != LV_SCALE_NONE ||
       dsc->skew_x != 0 || dsc->skew_y != 0) {
        lv_point_t pivot = dsc->pivot;
        lv_matrix_translate(m, (float)pivot.x, (float)pivot.y);
        if(dsc->rotation != 0) lv_matrix_rotate(m, dsc->rotation * 0.1f);
        if(dsc->scale_x != LV_SCALE_NONE || dsc->scale_y != LV_SCALE_NONE) {
            lv_matrix_scale(m, (float)dsc->scale_x / LV_SCALE_NONE,
                               (float)dsc->scale_y / LV_SCALE_NONE);
        }
        if(dsc->skew_x != 0 || dsc->skew_y != 0) {
            lv_matrix_skew(m, dsc->skew_x * 0.1f, dsc->skew_y * 0.1f);
        }
        lv_matrix_translate(m, (float)-pivot.x, (float)-pivot.y);
    }
}

static int convert_image_to_premul_abgr(const lv_draw_buf_t * dec_buf, uint8_t cf,
                                        int32_t w, int32_t h, uint8_t * rgba,
                                        lv_color_t recolor, lv_opa_t recolor_opa)
{
    uint32_t stride = dec_buf->header.stride;
    int do_recolor = (recolor_opa > LV_OPA_MIN);
    uint32_t rc_a = recolor_opa, rc_inv = 255u - rc_a;
    uint32_t rc_r = recolor.red, rc_g = recolor.green, rc_b = recolor.blue;

    if(cf == LV_COLOR_FORMAT_A8) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, d += 4) {
                uint8_t a = s[x];
                d[0] = mul_div255(rc_r, a);
                d[1] = mul_div255(rc_g, a);
                d[2] = mul_div255(rc_b, a);
                d[3] = a;
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_ARGB8888) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 4, d += 4) {
                uint8_t a = s[3];
                if(a == 0) { d[0] = 0; d[1] = 0; d[2] = 0; d[3] = 0; continue; }
                uint8_t r = s[2], g = s[1], b = s[0];
                if(do_recolor) {
                    r = (uint8_t)((r * rc_inv + rc_r * rc_a + 128u) >> 8);
                    g = (uint8_t)((g * rc_inv + rc_g * rc_a + 128u) >> 8);
                    b = (uint8_t)((b * rc_inv + rc_b * rc_a + 128u) >> 8);
                }
                if(a == 255) { d[0] = r; d[1] = g; d[2] = b; d[3] = 255; }
                else { d[0] = mul_div255(r, a); d[1] = mul_div255(g, a); d[2] = mul_div255(b, a); d[3] = a; }
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_ARGB8888_PREMULTIPLIED) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 4, d += 4) {
                uint8_t a = s[3], r = s[2], g = s[1], b = s[0];
                if(do_recolor && a > 0) {
                    r = (uint8_t)((r * rc_inv + mul_div255(rc_r, a) * rc_a + 128u) >> 8);
                    g = (uint8_t)((g * rc_inv + mul_div255(rc_g, a) * rc_a + 128u) >> 8);
                    b = (uint8_t)((b * rc_inv + mul_div255(rc_b, a) * rc_a + 128u) >> 8);
                }
                d[0] = r; d[1] = g; d[2] = b; d[3] = a;
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_XRGB8888) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 4, d += 4) {
                uint8_t r = s[2], g = s[1], b = s[0];
                if(do_recolor) {
                    r = (uint8_t)((r * rc_inv + rc_r * rc_a + 128u) >> 8);
                    g = (uint8_t)((g * rc_inv + rc_g * rc_a + 128u) >> 8);
                    b = (uint8_t)((b * rc_inv + rc_b * rc_a + 128u) >> 8);
                }
                d[0] = r; d[1] = g; d[2] = b; d[3] = 255;
            }
        }
        return 1;
    }
    if(cf == LV_COLOR_FORMAT_RGB888) {
        for(int32_t y = 0; y < h; y++) {
            const uint8_t * s = dec_buf->data + (size_t)y * stride;
            uint8_t * d = rgba + (size_t)y * w * 4;
            for(int32_t x = 0; x < w; x++, s += 3, d += 4) {
                uint8_t r = s[2], g = s[1], b = s[0];
                if(do_recolor) {
                    r = (uint8_t)((r * rc_inv + rc_r * rc_a + 128u) >> 8);
                    g = (uint8_t)((g * rc_inv + rc_g * rc_a + 128u) >> 8);
                    b = (uint8_t)((b * rc_inv + rc_b * rc_a + 128u) >> 8);
                }
                d[0] = r; d[1] = g; d[2] = b; d[3] = 255;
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
                uint8_t r = (uint8_t)((((p >> 11) & 0x1F) << 3) | (((p >> 11) & 0x1F) >> 2));
                uint8_t g = (uint8_t)((((p >> 5) & 0x3F) << 2) | (((p >> 5) & 0x3F) >> 4));
                uint8_t b = (uint8_t)(((p & 0x1F) << 3) | ((p & 0x1F) >> 2));
                if(do_recolor) {
                    r = (uint8_t)((r * rc_inv + rc_r * rc_a + 128u) >> 8);
                    g = (uint8_t)((g * rc_inv + rc_g * rc_a + 128u) >> 8);
                    b = (uint8_t)((b * rc_inv + rc_b * rc_a + 128u) >> 8);
                }
                d[0] = r; d[1] = g; d[2] = b; d[3] = 255;
            }
        }
        return 1;
    }
    return 0;
}

static Tvg_Paint shadow_cache_get_or_build(float w, float h, float r, float blur_w,
                                           lv_color_t color, lv_opa_t opa)
{
    int32_t full_w = (int32_t)ceilf(w + blur_w * 2.0f);
    int32_t full_h = (int32_t)ceilf(h + blur_w * 2.0f);
    if(full_w <= 0 || full_h <= 0 || full_w > 4096 || full_h > 4096) return NULL;
    int32_t sw = (full_w + 1) / 2;
    int32_t sh = (full_h + 1) / 2;
    if(sw < 2) sw = 2; if(sh < 2) sh = 2;

    uint32_t key_vals[6] = {
        (uint32_t)(int32_t)(w * 2.0f), (uint32_t)(int32_t)(h * 2.0f),
        (uint32_t)(int32_t)(r * 2.0f), (uint32_t)(int32_t)(blur_w * 2.0f),
        ((uint32_t)color.red << 16) | ((uint32_t)color.green << 8) | color.blue,
        (uint32_t)opa
    };
    uint64_t chash = fnv1a_bytes(14695981039346656037ULL, key_vals, sizeof key_vals);
    const void * tag = (const void *)(uintptr_t)0x5BAD0001u;
    Tvg_Paint pic = image_cache_get(tag, sw, sh, 0xFE, chash);
    if(pic) return pic;

    uint8_t * rgba = malloc((size_t)sw * sh * 4);
    if(!rgba) return NULL;
    float cx = (float)sw * 0.5f, cy = (float)sh * 0.5f;
    float hsx = (w * 0.5f) * 0.5f, hsy = (h * 0.5f) * 0.5f;
    float hr = r * 0.5f;
    float sigma = (blur_w * 0.5f) * 0.45f;
    if(sigma < 0.5f) sigma = 0.5f;
    float k = 1.7f / sigma;
    uint32_t cr = color.red, cg = color.green, cb = color.blue, max_a = opa;
    for(int32_t y = 0; y < sh; y++) {
        float py = fabsf(((float)y + 0.5f) - cy) - (hsy - hr);
        uint8_t * d = rgba + (size_t)y * sw * 4;
        for(int32_t x = 0; x < sw; x++, d += 4) {
            float px = fabsf(((float)x + 0.5f) - cx) - (hsx - hr);
            float qx = px > 0.0f ? px : 0.0f;
            float qy = py > 0.0f ? py : 0.0f;
            float m = px > py ? px : py;
            float dist = sqrtf(qx * qx + qy * qy) + (m < 0.0f ? m : 0.0f) - hr;
            float z = dist * k;
            float falloff = (z > 8.0f) ? 0.0f : (z < -8.0f) ? 1.0f : (1.0f / (1.0f + expf(z)));
            uint8_t a = (uint8_t)(falloff * (float)max_a + 0.5f);
            d[0] = mul_div255(cr, a);
            d[1] = mul_div255(cg, a);
            d[2] = mul_div255(cb, a);
            d[3] = a;
        }
    }
    pic = image_cache_put(tag, sw, sh, 0xFE, chash, rgba);
    if(pic) return pic;
    pic = tvg_picture_new();
    if(tvg_picture_load_pixels(pic, (const uint32_t *)rgba, sw, sw, sh,
                               TVG_COLORSPACE_ABGR8888, false) == TVG_RESULT_SUCCESS) {
        tvg_picture_set_size(pic, (float)sw, (float)sh);
        return pic;
    }
    tvg_paint_unref(pic, true);
    free(rgba);
    return NULL;
}

static Tvg_Paint load_cached_image_paint(const lv_draw_buf_t * dec_buf, int32_t w, int32_t h,
                                         lv_color_t recolor, lv_opa_t recolor_opa)
{
    if(!dec_buf || !dec_buf->data || w <= 0 || h <= 0) return NULL;
    uint8_t cf = (uint8_t)dec_buf->header.cf;
    uint32_t stride = dec_buf->header.stride;
    size_t total_bytes = (size_t)h * stride;
    uint64_t chash = sample_pixel_hash(dec_buf->data, total_bytes);
    if(recolor_opa > LV_OPA_MIN || cf == LV_COLOR_FORMAT_A8) {
        uint32_t rck = ((uint32_t)recolor_opa << 24) | ((uint32_t)recolor.red << 16) |
                       ((uint32_t)recolor.green << 8) | recolor.blue;
        chash = fnv1a_bytes(chash, &rck, sizeof rck);
    }
    Tvg_Paint pic = image_cache_get(dec_buf->data, w, h, cf, chash);
    if(pic) return pic;
    uint8_t * rgba = malloc((size_t)w * h * 4);
    if(!rgba) return NULL;
    if(convert_image_to_premul_abgr(dec_buf, cf, w, h, rgba, recolor, recolor_opa)) {
        pic = image_cache_put(dec_buf->data, w, h, cf, chash, rgba);
        if(pic) return pic;
        pic = tvg_picture_new();
        if(tvg_picture_load_pixels(pic, (const uint32_t *)rgba, w, w, h,
                                   TVG_COLORSPACE_ABGR8888, false) == TVG_RESULT_SUCCESS) {
            tvg_picture_set_size(pic, (float)w, (float)h);
            return pic;
        }
        tvg_paint_unref(pic, true);
    }
    free(rgba);
    return NULL;
}

static void build_image(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    LV_UNUSED(u);
    lv_draw_image_dsc_t * dsc = t->draw_dsc;
    if(dsc->opa <= LV_OPA_MIN) return;
    lv_image_decoder_dsc_t dec;
    if(lv_image_decoder_open(&dec, dsc->src, NULL) != LV_RESULT_OK) return;
    if(dec.decoded && dec.decoded->data) {
        int32_t iw = dec.header.w, ih = dec.header.h;
        if(dsc->tile && iw > 0 && ih > 0) {
            lv_area_t ia = dsc->image_area;
            int32_t aw = lv_area_get_width(&ia), ah = lv_area_get_height(&ia);
            if(aw > 0 && ah > 0) {
                Tvg_Paint sc = tvg_scene_new();
                int32_t ox = -layer->buf_area.x1, oy = -layer->buf_area.y1;
                for(int32_t ty = ia.y1; ty <= ia.y2; ty += ih) {
                    for(int32_t tx = ia.x1; tx <= ia.x2; tx += iw) {
                        Tvg_Paint tile_pic = load_cached_image_paint(dec.decoded, iw, ih,
                                                                     dsc->recolor, dsc->recolor_opa);
                        if(tile_pic) {
                            tvg_paint_translate(tile_pic, (float)(tx + ox), (float)(ty + oy));
                            tvg_scene_add(sc, tile_pic);
                        }
                    }
                }
                Tvg_Paint cl = tvg_shape_new();
                tvg_shape_append_rect(cl, (float)(ia.x1 + ox), (float)(ia.y1 + oy),
                                      (float)aw, (float)ah, 0, 0, true);
                tvg_paint_set_clip(sc, cl);
                tvg_paint_set_opacity(sc, dsc->opa);
                if(dsc->blend_mode != LV_BLEND_MODE_NORMAL) {
                    tvg_paint_set_blend_method(sc, image_blend_to_tvg(dsc->blend_mode));
                }
                gl_add(cv, sc);
            }
        } else {
            Tvg_Paint pic = load_cached_image_paint(dec.decoded, iw, ih,
                                                    dsc->recolor, dsc->recolor_opa);
            if(pic) {
                tvg_paint_set_opacity(pic, dsc->opa);
                if(dsc->blend_mode != LV_BLEND_MODE_NORMAL) {
                    tvg_paint_set_blend_method(pic, image_blend_to_tvg(dsc->blend_mode));
                }
                lv_matrix_t im;
                image_dsc_to_matrix(&im, t->area.x1 - layer->buf_area.x1,
                                    t->area.y1 - layer->buf_area.y1, dsc);
                Tvg_Matrix itm; matrix_to_tvg(&itm, &im);
                tvg_paint_set_transform(pic, &itm);
                gl_add(cv, pic);
            }
        }
    }
    lv_image_decoder_close(&dec);
}

/* ---- GPU SDF rounded-rect mask shader (LV_DRAW_TASK_TYPE_MASK_RECTANGLE) -- */
static GLuint g_mask_prog, g_mask_vao, g_mask_vbo;
static EGLContext g_mask_ctx;
static GLint g_mask_u_rect, g_mask_u_lsize, g_mask_u_radius, g_mask_u_keep;

static GLuint gl_compile_prog(const char * vsrc, const char * fsrc)
{
    GLuint vs = glCreateShader(GL_VERTEX_SHADER);
    glShaderSource(vs, 1, &vsrc, NULL); glCompileShader(vs);
    GLint ok = 0; glGetShaderiv(vs, GL_COMPILE_STATUS, &ok);
    if(!ok) { glDeleteShader(vs); return 0; }
    GLuint fs = glCreateShader(GL_FRAGMENT_SHADER);
    glShaderSource(fs, 1, &fsrc, NULL); glCompileShader(fs);
    glGetShaderiv(fs, GL_COMPILE_STATUS, &ok);
    if(!ok) { glDeleteShader(vs); glDeleteShader(fs); return 0; }
    GLuint p = glCreateProgram();
    glAttachShader(p, vs); glAttachShader(p, fs); glLinkProgram(p);
    glDeleteShader(vs); glDeleteShader(fs);
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if(!ok) { glDeleteProgram(p); return 0; }
    return p;
}

static int mask_shader_init(void)
{
    EGLContext cur = eglGetCurrentContext();
    if(g_mask_prog && g_mask_ctx == cur) return 1;
    if(g_mask_prog) {
        if(g_mask_ctx == cur) {
            glDeleteProgram(g_mask_prog);
            if(g_mask_vao) glDeleteVertexArrays(1, &g_mask_vao);
            if(g_mask_vbo) glDeleteBuffers(1, &g_mask_vbo);
        }
        g_mask_prog = g_mask_vao = g_mask_vbo = 0;
    }
    static const char * VS =
        "#version 300 es\n"
        "layout(location=0) in vec2 aPos;\n"
        "void main(){ gl_Position = vec4(aPos, 0.0, 1.0); }\n";
    static const char * FS =
        "#version 300 es\n"
        "precision highp float;\n"
        "uniform vec4 uRect;\n"
        "uniform vec2 uLayerSize;\n"
        "uniform float uRadius;\n"
        "uniform int uKeepOutside;\n"
        "out vec4 FragColor;\n"
        "void main(){\n"
        "  vec2 p = vec2(gl_FragCoord.x, uLayerSize.y - gl_FragCoord.y);\n"
        "  vec2 c = uRect.xy + uRect.zw * 0.5;\n"
        "  vec2 hs = uRect.zw * 0.5;\n"
        "  vec2 q = abs(p - c) - (hs - vec2(uRadius));\n"
        "  float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;\n"
        "  float inside = clamp(0.5 - d, 0.0, 1.0);\n"
        "  if(uKeepOutside != 0){\n"
        "    if(p.x < uRect.x || p.x > uRect.x + uRect.z ||\n"
        "       p.y < uRect.y || p.y > uRect.y + uRect.w) inside = 1.0;\n"
        "  }\n"
        "  FragColor = vec4(0.0, 0.0, 0.0, inside);\n"
        "}\n";
    g_mask_prog = gl_compile_prog(VS, FS);
    if(!g_mask_prog) return 0;
    g_mask_u_rect   = glGetUniformLocation(g_mask_prog, "uRect");
    g_mask_u_lsize  = glGetUniformLocation(g_mask_prog, "uLayerSize");
    g_mask_u_radius = glGetUniformLocation(g_mask_prog, "uRadius");
    g_mask_u_keep   = glGetUniformLocation(g_mask_prog, "uKeepOutside");
    static const float QUAD[8] = { -1.f,-1.f, 1.f,-1.f, -1.f,1.f, 1.f,1.f };
    glGenVertexArrays(1, &g_mask_vao);
    glGenBuffers(1, &g_mask_vbo);
    glBindVertexArray(g_mask_vao);
    glBindBuffer(GL_ARRAY_BUFFER, g_mask_vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof QUAD, QUAD, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, (const void *)0);
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    g_mask_ctx = cur;
    return 1;
}

/* Flush queued ThorVG paints into the current FBO mid-layer so a direct GLES
 * post-process pass (MASK_RECTANGLE / BLUR) sees everything drawn before it. */
static void flush_mid_layer_to_fbo(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv)
{
    canvas_slot_t * slot = (u->canvas_slot_idx >= 0) ? &g_canvas_slots[u->canvas_slot_idx] : NULL;
    if(slot && slot->cur_scene) {
        tvg_canvas_update(cv);
        if(slot->prev_scene) {
            tvg_canvas_remove(cv, slot->prev_scene);
            slot->prev_scene = NULL;
        }
        slot->prev_scene = slot->cur_scene;
        slot->cur_scene = NULL;
        if(tvg_canvas_draw(cv, false) == TVG_RESULT_SUCCESS) tvg_canvas_sync(cv);
        tvg_paint_set_visible(slot->prev_scene, false);
        slot->cur_scene = tvg_scene_new();
        tvg_canvas_add(cv, slot->cur_scene);
        u->scene = slot->cur_scene;
    } else {
        if(tvg_canvas_draw(cv, false) == TVG_RESULT_SUCCESS) tvg_canvas_sync(cv);
        tvg_canvas_remove(cv, NULL);
    }
}

static void build_mask_rect(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    lv_draw_mask_rect_dsc_t * dsc = t->draw_dsc;
    float mx = (float)(dsc->area.x1 - layer->buf_area.x1);
    float my = (float)(dsc->area.y1 - layer->buf_area.y1);
    float mw = (float)lv_area_get_width(&dsc->area);
    float mh = (float)lv_area_get_height(&dsc->area);
    if(mw <= 0 || mh <= 0) return;
    float mr = clamp_radius(dsc->radius, mw, mh);

    /* Fast path: scene-backed transient sub-layer (zero FBO, zero readback).
     * Clip everything drawn so far in lf->scene by the rounded rect and wrap
     * it in a fresh outer scene so later tasks remain unclipped. */
    if(u->scene && !u->canvas) {
        gl_fbo_t * lf = (gl_fbo_t *)layer->user_data;
        int covers_layer = (dsc->area.x1 <= layer->buf_area.x1 && dsc->area.y1 <= layer->buf_area.y1 &&
                            dsc->area.x2 >= layer->buf_area.x2 && dsc->area.y2 >= layer->buf_area.y2);
        if(lf && lf->scene && (!dsc->keep_outside || covers_layer)) {
            Tvg_Paint old_sc = lf->scene;
            Tvg_Paint cl = tvg_shape_new();
            tvg_shape_append_rect(cl, mx, my, mw, mh, mr, mr, true);
            tvg_paint_set_clip(old_sc, cl);
            Tvg_Paint new_sc = tvg_scene_new();
            tvg_scene_add(new_sc, old_sc);
            lf->scene = new_sc;
            u->scene = new_sc;
        }
        return;
    }
    if(!cv) return;

    /* FBO-backed layer (display FBO, lv_canvas, or headless readback FBO):
     * flush queued paints to the FBO, then apply GPU SDF rounded-rect mask. */
    flush_mid_layer_to_fbo(u, cv);
    if(!mask_shader_init()) return;

    lv_draw_buf_t * db = layer->draw_buf;
    int is_display = (db && g_display_buf && db->data == g_display_buf);
    gl_fbo_t * lf = is_display ? &g_disp_fbo : (gl_fbo_t *)layer->user_data;
    if(!lf || !lf->fbo) return;

    glBindFramebuffer(GL_FRAMEBUFFER, lf->fbo);
    glViewport(0, 0, u->layer_w, u->layer_h);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    if(g_task_clip.active) {
        glEnable(GL_SCISSOR_TEST);
        GLint sx = (GLint)g_task_clip.x;
        GLint sy = (GLint)(u->layer_h - (g_task_clip.y + g_task_clip.h));
        glScissor(sx, sy, (GLsizei)g_task_clip.w, (GLsizei)g_task_clip.h);
    } else {
        glDisable(GL_SCISSOR_TEST);
    }
    glEnable(GL_BLEND);
    glBlendFunc(GL_ZERO, GL_SRC_ALPHA);
    glUseProgram(g_mask_prog);
    glUniform4f(g_mask_u_rect, mx, my, mw, mh);
    glUniform2f(g_mask_u_lsize, (float)u->layer_w, (float)u->layer_h);
    glUniform1f(g_mask_u_radius, mr);
    glUniform1i(g_mask_u_keep, dsc->keep_outside ? 1 : 0);
    glBindVertexArray(g_mask_vao);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    glUseProgram(0);
    glDisable(GL_SCISSOR_TEST);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
}

/* ---- GPU 2-pass separable blur shader (LV_DRAW_TASK_TYPE_BLUR) ------------ */
static GLuint g_blur_prog, g_blur_fbo, g_blur_tex;
static int32_t g_blur_cap_w, g_blur_cap_h;
static EGLContext g_blur_ctx;
static GLint g_blur_u_tex, g_blur_u_uv_rect, g_blur_u_step, g_blur_u_rect, g_blur_u_lsize, g_blur_u_cr, g_blur_u_pass;

static int blur_shader_init(int32_t sw, int32_t sh)
{
    EGLContext cur = eglGetCurrentContext();
    if(g_blur_prog && g_blur_ctx != cur) {
        g_blur_prog = g_blur_fbo = g_blur_tex = 0;
        g_blur_cap_w = g_blur_cap_h = 0;
    }
    if(!g_blur_prog) {
        if(!mask_shader_init()) return 0; /* reuses g_mask_vao / g_mask_vbo */
        static const char * VS =
            "#version 300 es\n"
            "layout(location=0) in vec2 aPos;\n"
            "out vec2 vUv;\n"
            "void main(){ vUv = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }\n";
        static const char * FS =
            "#version 300 es\n"
            "precision highp float;\n"
            "uniform sampler2D uTex;\n"
            "uniform vec4 uUvRect;\n"    /* uvMin.x, uvMin.y, uvMax.x, uvMax.y */
            "uniform vec2 uStep;\n"      /* per-tap UV step (horiz in pass 0, vert in pass 1) */
            "uniform vec4 uRect;\n"      /* layer-local x, y, w, h (top-left) for corner SDF */
            "uniform vec2 uLayerSize;\n"
            "uniform float uCornerR;\n"
            "uniform int uPass;\n"
            "in vec2 vUv;\n"
            "out vec4 FragColor;\n"
            "void main(){\n"
            "  vec2 base = mix(uUvRect.xy, uUvRect.zw, vUv);\n"
            "  const float w0 = 0.227027;\n"
            "  const float w1 = 0.1945946;\n"
            "  const float w2 = 0.1216216;\n"
            "  const float w3 = 0.054054;\n"
            "  const float w4 = 0.016216;\n"
            "  vec4 acc = texture(uTex, clamp(base, uUvRect.xy, uUvRect.zw)) * w0;\n"
            "  acc += (texture(uTex, clamp(base + uStep * 1.0, uUvRect.xy, uUvRect.zw)) +\n"
            "          texture(uTex, clamp(base - uStep * 1.0, uUvRect.xy, uUvRect.zw))) * w1;\n"
            "  acc += (texture(uTex, clamp(base + uStep * 2.0, uUvRect.xy, uUvRect.zw)) +\n"
            "          texture(uTex, clamp(base - uStep * 2.0, uUvRect.xy, uUvRect.zw))) * w2;\n"
            "  acc += (texture(uTex, clamp(base + uStep * 3.0, uUvRect.xy, uUvRect.zw)) +\n"
            "          texture(uTex, clamp(base - uStep * 3.0, uUvRect.xy, uUvRect.zw))) * w3;\n"
            "  acc += (texture(uTex, clamp(base + uStep * 4.0, uUvRect.xy, uUvRect.zw)) +\n"
            "          texture(uTex, clamp(base - uStep * 4.0, uUvRect.xy, uUvRect.zw))) * w4;\n"
            "  if(uPass == 1 && uCornerR > 0.0){\n"
            "    vec2 p = vec2(gl_FragCoord.x, uLayerSize.y - gl_FragCoord.y);\n"
            "    vec2 c = uRect.xy + uRect.zw * 0.5;\n"
            "    vec2 hs = uRect.zw * 0.5;\n"
            "    vec2 q = abs(p - c) - (hs - vec2(uCornerR));\n"
            "    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uCornerR;\n"
            "    float a = clamp(0.5 - d, 0.0, 1.0);\n"
            "    FragColor = vec4(acc.rgb, a);\n"
            "  } else {\n"
            "    FragColor = vec4(acc.rgb, 1.0);\n"
            "  }\n"
            "}\n";
        g_blur_prog = gl_compile_prog(VS, FS);
        if(!g_blur_prog) return 0;
        g_blur_u_tex     = glGetUniformLocation(g_blur_prog, "uTex");
        g_blur_u_uv_rect = glGetUniformLocation(g_blur_prog, "uUvRect");
        g_blur_u_step    = glGetUniformLocation(g_blur_prog, "uStep");
        g_blur_u_rect    = glGetUniformLocation(g_blur_prog, "uRect");
        g_blur_u_lsize   = glGetUniformLocation(g_blur_prog, "uLayerSize");
        g_blur_u_cr      = glGetUniformLocation(g_blur_prog, "uCornerR");
        g_blur_u_pass    = glGetUniformLocation(g_blur_prog, "uPass");
        g_blur_ctx = cur;
    }
    if(!g_blur_fbo || sw > g_blur_cap_w || sh > g_blur_cap_h) {
        int32_t nw = sw > g_blur_cap_w ? sw : g_blur_cap_w;
        int32_t nh = sh > g_blur_cap_h ? sh : g_blur_cap_h;
        if(nw < 64) nw = 64;
        if(nh < 64) nh = 64;
        if(!g_blur_tex) glGenTextures(1, &g_blur_tex);
        glBindTexture(GL_TEXTURE_2D, g_blur_tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, nw, nh, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        if(!g_blur_fbo) {
            glGenFramebuffers(1, &g_blur_fbo);
            glBindFramebuffer(GL_FRAMEBUFFER, g_blur_fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_blur_tex, 0);
        }
        g_blur_cap_w = nw; g_blur_cap_h = nh;
    }
    return 1;
}

static void build_blur(lv_draw_thorvg_gl_unit_t * u, Tvg_Canvas cv, lv_draw_task_t * t, lv_layer_t * layer)
{
    lv_draw_blur_dsc_t * dsc = t->draw_dsc;
    if(dsc->blur_radius <= 0) return;

    /* Transient scene-backed sub-layer: apply ThorVG's GPU scene Gaussian blur */
    if(u->scene && !u->canvas) {
        tvg_scene_add_effect_gaussian_blur(u->scene, (double)dsc->blur_radius * 0.45, 0, 0, 40);
        return;
    }
    if(!cv) return;

    lv_area_t ba = t->area;
    lv_area_t clip = t->clip_area;
    lv_area_intersect(&clip, &clip, &layer->buf_area);
    if(!lv_area_intersect(&ba, &ba, &clip)) return;

    int32_t bx = ba.x1 - layer->buf_area.x1;
    int32_t by = ba.y1 - layer->buf_area.y1;
    int32_t bw = lv_area_get_width(&ba);
    int32_t bh = lv_area_get_height(&ba);
    if(bw <= 0 || bh <= 0) return;

    /* Flush queued ThorVG paints into the layer FBO before sampling it */
    flush_mid_layer_to_fbo(u, cv);

    lv_draw_buf_t * db = layer->draw_buf;
    int is_display = (db && g_display_buf && db->data == g_display_buf);
    gl_fbo_t * lf = is_display ? &g_disp_fbo : (gl_fbo_t *)layer->user_data;
    if(!lf || !lf->fbo || !lf->tex) return;

    /* Half-resolution scratch pass for blur_radius >= 8 (4x fewer fragment ops) */
    int scale = (dsc->blur_radius >= 8) ? 2 : 1;
    int32_t sw = (bw + scale - 1) / scale;
    int32_t sh = (bh + scale - 1) / scale;
    if(sw < 1) sw = 1;
    if(sh < 1) sh = 1;
    if(!blur_shader_init(sw, sh)) return;

    float lw = (float)u->layer_w, lh = (float)u->layer_h;
    /* GL FBO is Y-up: LVGL top-left [by, by+bh] -> GL [lh-(by+bh), lh-by] */
    float gl_y0 = lh - (float)(by + bh);
    float gl_y1 = lh - (float)by;
    float u0 = ((float)bx + 0.5f) / lw;
    float u1 = ((float)(bx + bw) - 0.5f) / lw;
    float v0 = (gl_y0 + 0.5f) / lh;
    float v1 = (gl_y1 - 0.5f) / lh;
    float tap_px = (float)dsc->blur_radius * 0.35f;

    glDisable(GL_STENCIL_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_SCISSOR_TEST);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glUseProgram(g_blur_prog);
    glActiveTexture(GL_TEXTURE0);
    glUniform1i(g_blur_u_tex, 0);
    glBindVertexArray(g_mask_vao);

    /* Pass 1: horizontal blur from lf->tex into g_blur_fbo (0,0,sw,sh) */
    glBindFramebuffer(GL_FRAMEBUFFER, g_blur_fbo);
    glViewport(0, 0, sw, sh);
    glDisable(GL_BLEND);
    glBindTexture(GL_TEXTURE_2D, lf->tex);
    glUniform4f(g_blur_u_uv_rect, u0, v0, u1, v1);
    glUniform2f(g_blur_u_step, tap_px / lw, 0.0f);
    glUniform1i(g_blur_u_pass, 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    /* Pass 2: vertical blur + SDF corner radius from g_blur_tex back into lf->fbo */
    float su0 = 0.5f / (float)g_blur_cap_w;
    float su1 = ((float)sw - 0.5f) / (float)g_blur_cap_w;
    float sv0 = 0.5f / (float)g_blur_cap_h;
    float sv1 = ((float)sh - 0.5f) / (float)g_blur_cap_h;
    float rx = (float)(t->area.x1 - layer->buf_area.x1);
    float ry = (float)(t->area.y1 - layer->buf_area.y1);
    float rw = (float)lv_area_get_width(&t->area);
    float rh = (float)lv_area_get_height(&t->area);
    float cr = clamp_radius(dsc->corner_radius, rw, rh);

    glBindFramebuffer(GL_FRAMEBUFFER, lf->fbo);
    glViewport(bx, (GLint)gl_y0, bw, bh);
    glEnable(GL_SCISSOR_TEST);
    glScissor(bx, (GLint)gl_y0, bw, bh);
    if(cr > 0.0f) {
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    } else {
        glDisable(GL_BLEND);
    }
    glBindTexture(GL_TEXTURE_2D, g_blur_tex);
    glUniform4f(g_blur_u_uv_rect, su0, sv0, su1, sv1);
    glUniform2f(g_blur_u_step, 0.0f, (tap_px / (float)scale) / (float)g_blur_cap_h);
    glUniform4f(g_blur_u_rect, rx, ry, rw, rh);
    glUniform2f(g_blur_u_lsize, lw, lh);
    glUniform1f(g_blur_u_cr, cr);
    glUniform1i(g_blur_u_pass, 1);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    /* Restore GL state cleanly */
    glBindVertexArray(0);
    glBindTexture(GL_TEXTURE_2D, 0);
    glUseProgram(0);
    glDisable(GL_SCISSOR_TEST);
    glViewport(0, 0, u->layer_w, u->layer_h);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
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
        if(dsc->blend_mode != LV_BLEND_MODE_NORMAL) {
            tvg_paint_set_blend_method(sc, image_blend_to_tvg(dsc->blend_mode));
        }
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
        if(dsc->blend_mode != LV_BLEND_MODE_NORMAL) {
            tvg_paint_set_blend_method(pic, image_blend_to_tvg(dsc->blend_mode));
        }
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
                          t->type == LV_DRAW_TASK_TYPE_TRIANGLE ||
                          (t->type == LV_DRAW_TASK_TYPE_LABEL &&
                           ((lv_draw_label_dsc_t *)t->draw_dsc)->rotation % 3600 == 0) ||
                          (t->type == LV_DRAW_TASK_TYPE_LETTER &&
                           ((lv_draw_letter_dsc_t *)t->draw_dsc)->rotation % 3600 == 0));
        int overflows;
        if(t->type == LV_DRAW_TASK_TYPE_IMAGE) {
            lv_draw_image_dsc_t * idsc = t->draw_dsc;
            if(!idsc->tile && idsc->rotation == 0 &&
               idsc->scale_x == LV_SCALE_NONE && idsc->scale_y == LV_SCALE_NONE &&
               idsc->skew_x == 0 && idsc->skew_y == 0) {
                overflows = (t->area.x1 < c.x1 || t->area.y1 < c.y1 ||
                             t->area.x2 > c.x2 || t->area.y2 > c.y2);
            } else if(idsc->tile) {
                overflows = (idsc->image_area.x1 < c.x1 || idsc->image_area.y1 < c.y1 ||
                             idsc->image_area.x2 > c.x2 || idsc->image_area.y2 > c.y2);
            } else {
                /* Compute exact transformed 4-corner AABB in screen coords */
                float iw = (float)lv_area_get_width(&t->area);
                float ih = (float)lv_area_get_height(&t->area);
                lv_matrix_t im;
                image_dsc_to_matrix(&im, t->area.x1, t->area.y1, idsc);
                float cx_pts[4] = { 0.0f, iw, 0.0f, iw };
                float cy_pts[4] = { 0.0f, 0.0f, ih, ih };
                float minx = 1e9f, miny = 1e9f, maxx = -1e9f, maxy = -1e9f;
                for(int k = 0; k < 4; k++) {
                    float rx = im.m[0][0] * cx_pts[k] + im.m[0][1] * cy_pts[k] + im.m[0][2];
                    float ry = im.m[1][0] * cx_pts[k] + im.m[1][1] * cy_pts[k] + im.m[1][2];
                    if(rx < minx) minx = rx; if(rx > maxx) maxx = rx;
                    if(ry < miny) miny = ry; if(ry > maxy) maxy = ry;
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
            lv_area_t tc = t->clip_area;
            lv_area_intersect(&tc, &tc, &layer->buf_area);
            if(g_task_clip.active) {
                /* Group all vector subtasks into ONE scene with ONE shared clip
                 * instead of attaching a separate stencil clipper per shape
                 * (e.g. 1 stencil pass instead of 256 on vector-heavy canvases). */
                Tvg_Paint scene = tvg_scene_new();
                draw_state_t st = { scene, 1, -layer->buf_area.x1, -layer->buf_area.y1, t->opa, tc };
                lv_vector_for_each_destroy_tasks(dsc->task_list, subtask_cb, &st);
                dsc->task_list = NULL;
                gl_add(cv, scene);
            } else {
                draw_state_t st = { u->scene ? (void *)u->scene : (void *)cv,
                                    u->scene ? 1 : 0,
                                    -layer->buf_area.x1, -layer->buf_area.y1, t->opa, tc };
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
    else if(t->type == LV_DRAW_TASK_TYPE_MASK_RECTANGLE) build_mask_rect(u, cv, t, layer);
    else if(t->type == LV_DRAW_TASK_TYPE_BLUR) build_blur(u, cv, t, layer);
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
        case LV_DRAW_TASK_TYPE_MASK_RECTANGLE:
        case LV_DRAW_TASK_TYPE_BLUR:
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

static void ensure_gl_context(lv_draw_thorvg_gl_unit_t * u)
{
    EGLContext cur = eglGetCurrentContext();
    if(!cur || cur == EGL_NO_CONTEXT) return;
    if(g_active_ctx == cur) return;
    if(g_active_ctx != NULL) {
        /* External context switch without explicit release_context(): drop stale
         * GL integer IDs without calling glDelete* against the new context. */
        for(int i = 0; i < GL_CANVAS_SLOTS; i++) {
            g_canvas_slots[i].cv = NULL;
            g_canvas_slots[i].prev_scene = NULL;
            g_canvas_slots[i].cur_scene = NULL;
            g_canvas_slots[i].fbo = 0;
            g_canvas_slots[i].w = g_canvas_slots[i].h = 0;
            g_canvas_slots[i].ctx = NULL;
        }
        caches_clear();
        g_blur_prog = g_blur_fbo = g_blur_tex = 0;
        g_blur_cap_w = g_blur_cap_h = 0;
        g_blur_ctx = NULL;
        g_mask_prog = g_mask_vao = g_mask_vbo = 0;
        g_mask_ctx = NULL;
        g_disp_fbo.fbo = g_disp_fbo.tex = 0;
        g_disp_fbo.w = g_disp_fbo.h = 0;
        g_display_tex = 0;
        g_display_dirty = 0;
        g_live_fbos = 0;
        if(u) { u->fbo = u->tex = 0; u->fbo_w = u->fbo_h = 0; }
    }
    g_active_ctx = cur;
}

void lv_draw_thorvg_gl_release_context(void)
{
    EGLContext cur = eglGetCurrentContext();
    int can_delete = (cur && cur != EGL_NO_CONTEXT && (!g_active_ctx || g_active_ctx == cur));
    if(g_unit) {
        g_unit->canvas = NULL;
        g_unit->scene = NULL;
        g_unit->canvas_slot_idx = -1;
        g_unit->current_layer = NULL;
    }
    for(int i = 0; i < GL_CANVAS_SLOTS; i++) {
        if(g_canvas_slots[i].cv) {
            if(can_delete) tvg_canvas_destroy(g_canvas_slots[i].cv);
            g_canvas_slots[i].cv = NULL;
        }
        g_canvas_slots[i].prev_scene = NULL;
        g_canvas_slots[i].cur_scene = NULL;
        g_canvas_slots[i].fbo = 0;
        g_canvas_slots[i].w = g_canvas_slots[i].h = 0;
        g_canvas_slots[i].ctx = NULL;
    }
    caches_clear();
    if(g_blur_prog) {
        if(can_delete) {
            glDeleteProgram(g_blur_prog);
            if(g_blur_fbo) glDeleteFramebuffers(1, &g_blur_fbo);
            if(g_blur_tex) glDeleteTextures(1, &g_blur_tex);
        }
        g_blur_prog = g_blur_fbo = g_blur_tex = 0;
        g_blur_cap_w = g_blur_cap_h = 0;
        g_blur_ctx = NULL;
    }
    if(g_mask_prog) {
        if(can_delete) {
            glDeleteProgram(g_mask_prog);
            if(g_mask_vao) glDeleteVertexArrays(1, &g_mask_vao);
            if(g_mask_vbo) glDeleteBuffers(1, &g_mask_vbo);
        }
        g_mask_prog = g_mask_vao = g_mask_vbo = 0;
        g_mask_ctx = NULL;
    }
    if(g_disp_fbo.fbo) {
        if(can_delete) {
            glDeleteFramebuffers(1, &g_disp_fbo.fbo);
            glDeleteTextures(1, &g_disp_fbo.tex);
        }
        g_disp_fbo.fbo = g_disp_fbo.tex = 0;
        g_disp_fbo.w = g_disp_fbo.h = 0;
    }
    if(g_unit && g_unit->fbo) {
        if(can_delete) {
            glDeleteFramebuffers(1, &g_unit->fbo);
            glDeleteTextures(1, &g_unit->tex);
        }
        g_unit->fbo = g_unit->tex = 0;
        g_unit->fbo_w = g_unit->fbo_h = 0;
    }
    g_display_buf = NULL;
    g_display_tex = 0;
    g_display_dirty = 0;
    g_live_fbos = 0;
    g_active_ctx = NULL;
}

static int32_t delete_cb(lv_draw_unit_t * unit)
{
    lv_draw_thorvg_gl_unit_t * u = (lv_draw_thorvg_gl_unit_t *)unit;
    lv_draw_thorvg_gl_release_context();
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