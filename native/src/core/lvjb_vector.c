/**
 * @file lvjb_vector.c
 * @brief Display-list decode + ThorVG replay (design-events-and-vector.md §2).
 *
 * Java sends a retained, content-hashed command buffer as PROP_DISPLAY_LIST.
 * We compile it ONCE per content hash into lv_vector_path_t + style ops,
 * cache it, and replay on LV_EVENT_DRAW_MAIN (chart-style sanctioned path:
 * lv_event_get_layer + lv_draw_vector_dsc_*). Per-frame cost = replay only.
 *
 * Wire format v1 mirrors DisplayList.java exactly.
 */
#include "lvjb/lvjb_vector.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_style.h"
#include "lvjb/lvjb_canvas.h"
#include "lvjb/lvjb_clip.h"
#include "lvjb/lvjb_fonts.h"
/* PUBLIC-API ONLY policy (user directive) with ONE sanctioned exception:
 * lv_layer_t::_clip_area scoping for zero-copy clips (D4, user-approved).
 * All access is isolated in lvjb_clip.h; see its header for the 9.6 audit.
 * No *_private.h includes anywhere. lv_draw_vector_dsc_t is opaque in 9.6
 * and has no public base.obj setter, so we simply don't set it:
 * DRAW_TASK_ADDED introspection for vector tasks is not available without
 * private access (tests assert vector output via pixels instead). */

#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <math.h>

#if LV_USE_VECTOR_GRAPHIC

/* --- compiled representation ---------------------------------------------- */

typedef struct {
    uint8_t op;           /* LVJB_DL_CMD_* */
    lv_vector_path_t *path;   /* PATH_BEGIN owns; freed at cache eviction */
    float f[8];           /* D1e: TRIANGLE needs 6, LINE_EXT/TEXT_EXT reuse */
    uint32_t argb;
    uint8_t b0, b1, b2, b3; /* quality / cap / join / flags / decor / sides */
    /* D1 native ops: second color + heap-owned text/path (freed with dl) */
    uint32_t argb2;
    char *text;           /* TEXT payload / IMAGE fs path, NUL-terminated */
    int32_t i[8];         /* radius / border_w / zoom / angle / width / ... */
    uint32_t argb3;       /* RECT border color */
    /* D1e: gradient stops (FILL/TRIANGLE native + FILL_GRAD vector).
     * Heap-owned, freed with the compiled list. */
    lv_grad_stop_t *stops;
    uint8_t stop_count;
    /* D3: stroke dash pattern (STROKE_EXT). Heap-owned, freed with dl. */
    float *dash;
    uint8_t dash_count;
    /* Phase 2: ref-counted TTF font acquired for LVJB_DL_TEXT_TTF. */
    lv_font_t *owned_font;
    /* Phase 3: procedural ARGB8888 pattern image for LVJB_DL_FILL_PATTERN. */
    lv_image_dsc_t *pat_img;
    uint32_t *pat_pixels;
    /* D0: resolved scope matrix for vector flushes AFTER this op.
     * Only meaningful when dl->has_scope (SAVE/RESTORE present). */
    lv_matrix_t scope;
} dl_cmd;

typedef struct {
    uint32_t hash;        /* content hash of raw bytes (FNV-1a) */
    uint32_t raw_len;     /* byte length: hash+length pair guards collisions */
    dl_cmd *cmds;
    uint16_t cmd_count;
    bool has_transform;   /* GLOBAL transform (legacy op-9 semantics) */
    lv_matrix_t transform;
    /* D0: SAVE/RESTORE stack (ops 42/43). has_scope = the list uses the
     * stack; replay then drives the matrix from per-op snapshots instead
     * of the single global. Node-level PROP_TRANSFORM becomes the initial
     * scope matrix (bottom of stack). */
    bool has_scope;
} compiled_dl;

#define DL_CACHE_CAP 32

/* per-node attachment: node id -> compiled dl (linear, tiny).
 * node_transform is the PROP_TRANSFORM truth, kept OUTSIDE the compiled
 * list so DISPLAY_LIST recompiles can never drop it (D0 bug fix). */
typedef struct {
    uint32_t node_id;
    compiled_dl *dl;
    bool has_node_transform;
    lv_matrix_t node_transform;
} node_dl;
static node_dl g_nodes[DL_CACHE_CAP];

/* --- LE cursor ------------------------------------------------------------- */

typedef struct { const uint8_t *p, *end; bool bad; } cur;

static uint8_t c_u8(cur *c) { if (c->p + 1 > c->end) { c->bad = true; return 0; } return *c->p++; }
static uint16_t c_u16(cur *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = c->p[0] | c->p[1] << 8; c->p += 2; return v;
}
static float c_f32(cur *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t u = c->p[0] | c->p[1] << 8 | (uint32_t)c->p[2] << 16 | (uint32_t)c->p[3] << 24;
    c->p += 4;
    float f; memcpy(&f, &u, 4); return f;
}
static uint32_t c_u32(cur *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v = c->p[0] | c->p[1] << 8 | (uint32_t)c->p[2] << 16 | (uint32_t)c->p[3] << 24;
    c->p += 4; return v;
}

static uint32_t fnv1a(const uint8_t *p, uint32_t n)
{
    uint32_t h = 0x811C9DC5u;
    for (uint32_t i = 0; i < n; i++) { h ^= p[i]; h *= 0x01000193u; }
    return h;
}

/* --- compile ---------------------------------------------------------------- */

static void compiled_free(compiled_dl *dl)
{
    if (!dl) return;
    for (uint16_t i = 0; i < dl->cmd_count; i++) {
        if (dl->cmds[i].path) lv_vector_path_delete(dl->cmds[i].path);
        if (dl->cmds[i].owned_font) lvjb_fonts_release(dl->cmds[i].owned_font);
        free(dl->cmds[i].pat_img);
        free(dl->cmds[i].pat_pixels);
        free(dl->cmds[i].text);
        free(dl->cmds[i].stops);
        free(dl->cmds[i].dash);
    }
    free(dl->cmds);
    free(dl);
}

/* D1: heap-copy a length-prefixed UTF-8 string from the cursor (no NUL on
 * wire). Returns NULL on truncation (sets c->bad). */
static char *c_str(cur *c)
{
    uint16_t len = c_u16(c);
    if (c->bad || c->p + len > c->end) { c->bad = true; return NULL; }
    char *s = malloc((size_t)len + 1);
    if (!s) { c->bad = true; return NULL; }
    memcpy(s, c->p, len);
    s[len] = '\0';
    c->p += len;
    return s;
}

/* D1e: gradient stops — u8 count | count x (u32 argb | u8 frac).
 * Heap-owned by the command; freed in compiled_free. */
static lv_grad_stop_t *c_stops(cur *c, uint8_t *count_out)
{
    uint8_t n = c_u8(c);
    *count_out = 0;
    if (c->bad || n == 0 || n > LV_GRADIENT_MAX_STOPS) { c->bad = true; return NULL; }
    lv_grad_stop_t *s = calloc(n, sizeof(lv_grad_stop_t));
    if (!s) { c->bad = true; return NULL; }
    for (uint8_t k = 0; k < n; k++) {
        uint32_t argb = c_u32(c);
        uint8_t frac = c_u8(c);
        if (c->bad) { free(s); return NULL; }
        s[k].color = lv_color_make((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
        s[k].opa = (argb >> 24) & 0xFF;
        s[k].frac = frac;
    }
    *count_out = n;
    return s;
}

/* D1e: fill a native lv_grad_dsc_t from a command. dir: 0 none, 1 VER,
 * 2 HOR, 3 LINEAR, 4 RADIAL. Complex dirs need >= 2 stops.
 * fx/fy/fx2/fy2 = gradient geometry (FILL: f[4..7]; TRIANGLE: i[4..7]),
 * r = radial radius hint (i[3]; <=0 -> half shortest side). */
static void grad_from_cmd(lv_grad_dsc_t *g, const dl_cmd *cmd,
                          float fx, float fy, float fx2, float fy2,
                          int32_t r, int32_t w, int32_t h)
{
    g->dir = LV_GRAD_DIR_NONE;
    g->stops_count = 0;
    uint8_t dir = cmd->b0;
    if (dir == 0) return;
    if (dir <= 2) {
        /* simple 2-stop VER/HOR from argb/argb2 (D1 RECT convention) */
        g->dir = dir == 1 ? LV_GRAD_DIR_VER : LV_GRAD_DIR_HOR;
        g->stops_count = 2;
        g->stops[0].color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                          (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
        g->stops[0].frac = 0;   g->stops[0].opa = LV_OPA_COVER;
        g->stops[1].color = lv_color_make((cmd->argb2 >> 16) & 0xFF,
                                          (cmd->argb2 >> 8) & 0xFF, cmd->argb2 & 0xFF);
        g->stops[1].frac = 255; g->stops[1].opa = LV_OPA_COVER;
        return;
    }
    if (!cmd->stops || cmd->stop_count < 2) return;
    for (uint8_t k = 0; k < cmd->stop_count && k < LV_GRADIENT_MAX_STOPS; k++)
        g->stops[k] = cmd->stops[k];
    g->stops_count = cmd->stop_count;
    if (dir == 3) {
        lv_grad_linear_init(g, (int32_t)fx, (int32_t)fy,
                            (int32_t)fx2, (int32_t)fy2, LV_GRAD_EXTEND_PAD);
    } else if (dir == 4) {
        int32_t cx = (int32_t)fx, cy = (int32_t)fy;
        if (r <= 0) r = LV_MIN(w, h) / 2;
        lv_grad_radial_init(g, cx, cy, cx + r, cy, LV_GRAD_EXTEND_PAD);
        lv_grad_radial_set_focal(g, cx, cy, 0);
    }
}

/* D3: affine a b c d e f (cmd->f[0..5]) -> lv_matrix (same mapping as
 * the TRANSFORM op: row-major, e/f are translation). */
static void matrix_from_affine(lv_matrix_t *m, const float *f)
{
    lv_matrix_identity(m);
    m->m[0][0] = f[0]; m->m[0][1] = f[2]; m->m[0][2] = f[4];
    m->m[1][0] = f[1]; m->m[1][1] = f[3]; m->m[1][2] = f[5];
}


static bool pat_hit(uint8_t pat_id, int x, int y, int sc)
{
    int u = x / sc, v = y / sc;
    switch (pat_id) {
        case 1: /* DENSE_75 */ return !((u & 1) == 0 && (v & 1) == 0);
        case 2: /* DENSE_50 */ return ((u + v) & 1) == 0;
        case 3: /* VERTICAL */ return (u % 4) == 0;
        case 4: /* HORIZONTAL */ return (v % 4) == 0;
        case 5: /* DIAG_DOWN (\) */ return (((u - v) % 6 + 6) % 6) == 0;
        case 6: /* DIAG_UP (/) */ return ((u + v) % 6) == 0;
        case 7: /* CHECKER_SMALL (4x4) */ return (((u >> 2) + (v >> 2)) & 1) == 0;
        case 8: /* CHECKER_LARGE (8x8) */ return (((u >> 3) + (v >> 3)) & 1) == 0;
        default: return true;
    }
}

static void pb_add(float *minx, float *miny, float *maxx, float *maxy,
                   bool *valid, float x, float y)
{
    if (!*valid) { *minx = *maxx = x; *miny = *maxy = y; *valid = true; return; }
    if (x < *minx) *minx = x;
    if (x > *maxx) *maxx = x;
    if (y < *miny) *miny = y;
    if (y > *maxy) *maxy = y;
}

static compiled_dl *compile(const uint8_t *bytes, uint32_t len)
{
    cur c = { bytes, bytes + len, false };
    uint16_t ver = c_u16(&c);
    uint16_t n = c_u16(&c);
    if (c.bad || ver != 1 || n == 0) return NULL;

    compiled_dl *dl = calloc(1, sizeof *dl);
    if (!dl) return NULL;
    dl->cmds = calloc(n, sizeof(dl_cmd));
    if (!dl->cmds) { free(dl); return NULL; }
    dl->hash = fnv1a(bytes, len);
    dl->raw_len = len;
    lv_matrix_identity(&dl->transform);

    lv_vector_path_t *path = NULL;
    /* STROKE_OPEN consumed: suppress path_close for the matching CLOSE. */
    bool path_open = false;
    float pb_minx = 0, pb_miny = 0, pb_maxx = 0, pb_maxy = 0;
    bool pb_valid = false;
    int clip_depth = 0;
    /* D0: transform scope stack. TRANSFORM (op 9) semantics depend on
     * mode: legacy (no SAVE anywhere) = global last-writer-wins matrix
     * (wire-compatible); scope mode (SAVE present) = SETS the current
     * scope matrix, restored by RESTORE. Per-op resolved snapshots are
     * baked at compile so replay stays allocation-free. */
    lv_matrix_t scope_stack[16];
    int scope_depth = 0;
    lv_matrix_t cur_scope;
    lv_matrix_identity(&cur_scope);
    lv_matrix_identity(&scope_stack[0]);
    for (uint16_t i = 0; i < n; i++) {
        dl_cmd *cmd = &dl->cmds[dl->cmd_count];
        cmd->op = c_u8(&c);
        /* D1d: clip regions must be balanced and never split a path */
        if (cmd->op == LVJB_DL_CLIP_BEGIN) {
            if (path) { c.bad = true; }
            else clip_depth++;
        } else if (cmd->op == LVJB_DL_CLIP_END) {
            if (path || clip_depth == 0) { c.bad = true; }
            else clip_depth--;
        }
        switch (cmd->op) {
            case LVJB_DL_PATH_BEGIN:
                cmd->b0 = c_u8(&c);
                path = lv_vector_path_create((lv_vector_path_quality_t)cmd->b0);
                cmd->path = path;
                pb_valid = false;
                break;
            case LVJB_DL_MOVE_TO:
                cmd->f[0] = c_f32(&c); cmd->f[1] = c_f32(&c);
                if (path) {
                    lv_fpoint_t p = { cmd->f[0], cmd->f[1] };
                    lv_vector_path_move_to(path, &p);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[0], cmd->f[1]);
                }
                break;
            case LVJB_DL_LINE_TO:
                cmd->f[0] = c_f32(&c); cmd->f[1] = c_f32(&c);
                if (path) {
                    lv_fpoint_t p = { cmd->f[0], cmd->f[1] };
                    lv_vector_path_line_to(path, &p);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[0], cmd->f[1]);
                }
                break;
            case LVJB_DL_QUAD_TO:
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                if (path) {
                    lv_fpoint_t p1 = { cmd->f[0], cmd->f[1] }, p2 = { cmd->f[2], cmd->f[3] };
                    lv_vector_path_quad_to(path, &p1, &p2);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[0], cmd->f[1]);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[2], cmd->f[3]);
                }
                break;
            case LVJB_DL_CUBIC_TO:
                for (int k = 0; k < 6; k++) cmd->f[k] = c_f32(&c);
                if (path) {
                    lv_fpoint_t p1 = { cmd->f[0], cmd->f[1] }, p2 = { cmd->f[2], cmd->f[3] },
                                p3 = { cmd->f[4], cmd->f[5] };
                    lv_vector_path_cubic_to(path, &p1, &p2, &p3);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[0], cmd->f[1]);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[2], cmd->f[3]);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[4], cmd->f[5]);
                }
                break;
            case LVJB_DL_CLOSE:
                if (path && !path_open) lv_vector_path_close(path);
                path = NULL;
                path_open = false;
                break;
            case LVJB_DL_FILL:
                cmd->argb = c_u32(&c);
                break;
            case LVJB_DL_STROKE:
            case LVJB_DL_STROKE_OPEN:
                cmd->f[0] = c_f32(&c); cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c); cmd->b1 = c_u8(&c);
                /* STROKE_OPEN marks the path open: the NEXT CLOSE must not
                 * emit LV_VECTOR_PATH_OP_CLOSE into the path itself. The
                 * stroke flush here already copies the open path; skipping
                 * the close op keeps both the SOLID stroke pipeline
                 * (outline.closed=false) and any later FILL chord-free. */
                if (cmd->op == LVJB_DL_STROKE_OPEN) path_open = true;
                break;
            case LVJB_DL_TRANSFORM:
                for (int k = 0; k < 6; k++) cmd->f[k] = c_f32(&c);
                /* affine a b c d e f -> lv_matrix (row-major 3x3) */
                matrix_from_affine(&dl->transform, cmd->f);
                dl->has_transform = true;
                /* scope mode: op 9 CONCATENATES onto the current scope
                 * (Canvas.concat / Compose withTransform nesting); legacy
                 * mode keeps last-writer-wins global semantics (wire v1) */
                if (dl->has_scope)
                    lv_matrix_multiply(&cur_scope, &dl->transform);
                else
                    cur_scope = dl->transform;
                break;
            /* --- D0: transform state stack (ops 42/43) --- */
            case LVJB_DL_SAVE:
                if (scope_depth >= 15) { c.bad = true; break; }
                /* has_scope is set as soon as SAVE is SEEN so earlier
                 * TRANSFORM ops in the same list get concat semantics */
                dl->has_scope = true;
                scope_stack[++scope_depth] = cur_scope;
                break;
            case LVJB_DL_RESTORE:
                if (scope_depth == 0) { c.bad = true; break; }
                cur_scope = scope_stack[scope_depth--];
                break;
            /* --- D1d: internal clip regions (ops 10/11) --- */
            case LVJB_DL_CLIP_BEGIN:
                /* x y w h f32 (object-local) | radius i32 | alpha i32 (lesson 140) */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->i[1] = (int32_t)c_u32(&c);          /* group opacity 0..255 */
                break;
            case LVJB_DL_CLIP_END:
                break;
            /* --- D1: LVGL-native draw family (ops 16+) --- */
            case LVJB_DL_RECT:
                /* x y w h f32 | radius i32 | bg u32 | grad_dir u8 |
                 * grad u32 | border u32 | border_w i32 | full_side u8 */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);          /* radius */
                cmd->argb = c_u32(&c);                   /* bg */
                cmd->b0 = c_u8(&c);                      /* grad dir */
                cmd->argb2 = c_u32(&c);                  /* grad color */
                cmd->argb3 = c_u32(&c);                  /* border color */
                cmd->i[2] = (int32_t)c_u32(&c);          /* border width */
                cmd->b1 = c_u8(&c);                      /* border full side */
                break;
            case LVJB_DL_ARC:
                /* cx cy f32 | radius i32 | start end f32 | width i32 |
                 * argb u32 | rounded u8 */
                cmd->f[0] = c_f32(&c); cmd->f[1] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);          /* radius */
                cmd->f[2] = c_f32(&c); cmd->f[3] = c_f32(&c);
                cmd->i[1] = (int32_t)c_u32(&c);          /* width */
                cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c);
                break;
            case LVJB_DL_LINE:
                /* x1 y1 x2 y2 f32 | width i32 | argb u32 | rounded u8 */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c);
                break;
            case LVJB_DL_TEXT:
                /* x y f32 | font_id u8 | align u8 | argb u32 | str(u16+bytes) */
                cmd->f[0] = c_f32(&c); cmd->f[1] = c_f32(&c);
                cmd->b0 = c_u8(&c);                      /* font size id */
                cmd->b1 = c_u8(&c);                      /* text align */
                cmd->argb = c_u32(&c);
                cmd->text = c_str(&c);
                break;
            case LVJB_DL_IMAGE:
                /* x y f32 | zoom i32 | angle i32 | path(u16+bytes) */
                cmd->f[0] = c_f32(&c); cmd->f[1] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);          /* zoom 256=100% */
                cmd->i[1] = (int32_t)c_u32(&c);          /* angle 0.1 deg */
                cmd->text = c_str(&c);
                break;
            /* --- D1e: complete the native draw family (ops 21+) --- */
            case LVJB_DL_FILL_RECT:
                /* x y w h f32 | radius i32 | argb u32 | dir u8 | argb2 u32 |
                 * [dir>=3: from_x from_y to_x to_y f32 | radius i32 |
                 *          stops(u8 n | n x (argb u32, frac u8))] */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c);
                cmd->argb2 = c_u32(&c);
                if (cmd->b0 >= 3) {
                    for (int k = 4; k < 8; k++) cmd->f[k] = c_f32(&c);
                    cmd->i[3] = (int32_t)c_u32(&c);
                    cmd->stops = c_stops(&c, &cmd->stop_count);
                }
                break;
            case LVJB_DL_BORDER:
                /* x y w h f32 | radius i32 | width i32 | argb u32 | sides u8 */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->i[1] = (int32_t)c_u32(&c);
                cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c);
                break;
            case LVJB_DL_BOX_SHADOW:
                /* x y w h f32 | radius i32 | width i32 | spread i32 |
                 * ofs_x i32 | ofs_y i32 | argb u32 | bg_cover u8 */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                for (int k = 0; k < 5; k++) cmd->i[k] = (int32_t)c_u32(&c);
                cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c);
                break;
            case LVJB_DL_TRIANGLE:
                /* x1 y1 x2 y2 x3 y3 f32 | argb u32 | dir u8 | argb2 u32.
                 * dir: 0 none, 1 VER, 2 HOR (simple 2-stop from argb/argb2,
                 * both LV_OPA_COVER — legacy v1 shape, unchanged),
                 * 5 VER_STOPS, 6 HOR_STOPS (append-only): followed by
                 * stops(u8 n | n x (argb u32, frac u8)) with PER-STOP opa
                 * in the argb alpha byte — the SwiftUI LinearGradient /
                 * Compose Brush.verticalGradient shape. The 9.6 SW
                 * triangle renderer honors VER/HOR grad maps incl. opa;
                 * LINEAR/RADIAL stay rejected (use FILL_RECT). */
                for (int k = 0; k < 6; k++) cmd->f[k] = c_f32(&c);
                cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c);
                cmd->argb2 = c_u32(&c);
                if (cmd->b0 == 5 || cmd->b0 == 6) {
                    cmd->stops = c_stops(&c, &cmd->stop_count);
                    if (!cmd->stops || cmd->stop_count < 2) c.bad = true;
                } else if (cmd->b0 > 2) {
                    c.bad = true;
                }
                break;
            case LVJB_DL_BLUR:
                /* x y w h f32 | blur_radius i32 | corner_radius i32 | quality u8 */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->i[1] = (int32_t)c_u32(&c);
                cmd->b0 = c_u8(&c);
                break;
            case LVJB_DL_MASK_RECT:
                /* x y w h f32 | radius i32 | keep_outside u8 */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->b0 = c_u8(&c);
                break;
            case LVJB_DL_TEXT_EXT:
                /* x y w h f32 (box; w/h<=0 = auto size) | font u8 | align u8 |
                 * argb u32 | letter_space i32 | line_space i32 | decor u8 |
                 * flags u8 | str(u16+bytes) */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->b0 = c_u8(&c);
                cmd->b1 = c_u8(&c);
                cmd->argb = c_u32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->i[1] = (int32_t)c_u32(&c);
                cmd->b2 = c_u8(&c);
                cmd->b3 = c_u8(&c);
                cmd->text = c_str(&c);
                break;
            case LVJB_DL_LINE_EXT:
                /* x1 y1 x2 y2 f32 | width i32 | argb u32 | rounded u8 |
                 * dash_width i32 | dash_gap i32 */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->i[0] = (int32_t)c_u32(&c);
                cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c);
                cmd->i[1] = (int32_t)c_u32(&c);
                cmd->i[2] = (int32_t)c_u32(&c);
                break;
            case LVJB_DL_FILL_GRAD:
                /* vector-family: gradient fill for the CURRENT open path.
                 * dir u8 (3 linear, 4 radial) | spread u8 |
                 * p1x p1y p2x p2y f32 (linear: from/to; radial: center +
                 * point on end circle) | stops(u8 n | n x (argb, frac)) */
                cmd->b0 = c_u8(&c);
                cmd->b1 = c_u8(&c);
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->stops = c_stops(&c, &cmd->stop_count);
                if (cmd->b0 != 3 && cmd->b0 != 4) c.bad = true;
                break;
            /* --- D3: vector family completion (ops 30+) --- */
            case LVJB_DL_ARC_TO:
                /* rx ry rot f32 | large u8 | clockwise u8 | x y f32 */
                if (!path) { c.bad = true; break; }
                for (int k = 0; k < 3; k++) cmd->f[k] = c_f32(&c);
                cmd->b0 = c_u8(&c); cmd->b1 = c_u8(&c);
                cmd->f[3] = c_f32(&c); cmd->f[4] = c_f32(&c);
                {
                    lv_fpoint_t p = { cmd->f[3], cmd->f[4] };
                    lv_vector_path_arc_to(path, cmd->f[0], cmd->f[1], cmd->f[2],
                                          cmd->b0 != 0, cmd->b1 != 0, &p);
                }
                break;
            case LVJB_DL_APPEND_RECT:
                /* x y w h rx ry f32 (closed subpath appended) */
                if (!path) { c.bad = true; break; }
                for (int k = 0; k < 6; k++) cmd->f[k] = c_f32(&c);
                lv_vector_path_append_rectangle(path, cmd->f[0], cmd->f[1],
                                                cmd->f[2], cmd->f[3],
                                                cmd->f[4], cmd->f[5]);
                pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid, cmd->f[0], cmd->f[1]);
                pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid,
                       cmd->f[0] + cmd->f[2], cmd->f[1] + cmd->f[3]);
                break;
            case LVJB_DL_APPEND_CIRCLE:
                /* cx cy rx ry f32 */
                if (!path) { c.bad = true; break; }
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                {
                    lv_fpoint_t ctr = { cmd->f[0], cmd->f[1] };
                    lv_vector_path_append_circle(path, &ctr, cmd->f[2], cmd->f[3]);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid,
                           cmd->f[0] - cmd->f[2], cmd->f[1] - cmd->f[3]);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid,
                           cmd->f[0] + cmd->f[2], cmd->f[1] + cmd->f[3]);
                }
                break;
            case LVJB_DL_APPEND_ARC:
                /* cx cy radius start sweep f32 | pie u8 */
                if (!path) { c.bad = true; break; }
                for (int k = 0; k < 5; k++) cmd->f[k] = c_f32(&c);
                cmd->b0 = c_u8(&c);
                {
                    float sweep = cmd->f[4];
                    float rem = fmodf(fabsf(sweep), 90.0f);
                    if (rem < 0.01f || rem > 89.99f)
                        cmd->f[4] = sweep + (sweep >= 0 ? 0.001f : -0.001f);
                    lv_fpoint_t ctr = { cmd->f[0], cmd->f[1] };
                    lv_vector_path_append_arc(path, &ctr, cmd->f[2],
                                              cmd->f[3], cmd->f[4], cmd->b0 != 0);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid,
                           cmd->f[0] - cmd->f[2], cmd->f[1] - cmd->f[2]);
                    pb_add(&pb_minx, &pb_miny, &pb_maxx, &pb_maxy, &pb_valid,
                           cmd->f[0] + cmd->f[2], cmd->f[1] + cmd->f[2]);
                }
                break;
            case LVJB_DL_FILL_RULE:
                /* rule u8 (0 NONZERO,1 EVENODD) | units u8 (0 bbox,1 user) */
                cmd->b0 = c_u8(&c); cmd->b1 = c_u8(&c);
                if (cmd->b0 > 1 || cmd->b1 > 1) c.bad = true;
                break;
            case LVJB_DL_FILL_IMAGE:
                /* opa u8 | units u8 (0 bbox,1 user) | src str: "A:"/"J:"/"C:" */
                cmd->b0 = c_u8(&c);
                cmd->b1 = c_u8(&c);
                if (cmd->b1 > 1) c.bad = true;
                cmd->text = c_str(&c);
                if (!cmd->text || !cmd->text[0]) c.bad = true;
                break;
            case LVJB_DL_FILL_TRANS:
            case LVJB_DL_STROKE_TRANS:
                /* affine a b c d e f (paint-local matrix) */
                for (int k = 0; k < 6; k++) cmd->f[k] = c_f32(&c);
                break;
            case LVJB_DL_STROKE_EXT:
                /* miter_limit u16 | u8 n | n x f32 dash pattern (n<=16, 0=clear) */
                cmd->i[0] = c_u16(&c);
                {
                    uint8_t n = c_u8(&c);
                    if (n > 16) { c.bad = true; break; }
                    if (n) {
                        cmd->dash = calloc(n, sizeof(float));
                        if (!cmd->dash) { c.bad = true; break; }
                        for (uint8_t k = 0; k < n; k++) {
                            cmd->dash[k] = c_f32(&c);
                            if (cmd->dash[k] < 0) c.bad = true;
                        }
                        cmd->dash_count = n;
                    }
                }
                break;
            case LVJB_DL_STROKE_GRAD:
                /* dir u8 (3 linear,4 radial) | spread u8 | p1x p1y p2x p2y f32
                 * | stops(u8 n | n x (argb u32, frac u8)) */
                cmd->b0 = c_u8(&c); cmd->b1 = c_u8(&c);
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                cmd->stops = c_stops(&c, &cmd->stop_count);
                if (cmd->b0 != 3 && cmd->b0 != 4) c.bad = true;
                break;
            case LVJB_DL_BLEND_MODE:
                /* mode u8 (lv_vector_blend_t 0..8) */
                cmd->b0 = c_u8(&c);
                if (cmd->b0 > 8) c.bad = true;
                break;
            case LVJB_DL_CLEAR_AREA:
                /* x y w h f32 (solid rect in the CURRENT fill color/opa) */
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                break;
            case LVJB_DL_TEXT_TTF: {
                /* f32 x | f32 y | u16 font_size | u8 align | u8 style |
                 * u32 argb | str family_csv | str text */
                cmd->f[0] = c_f32(&c);
                cmd->f[1] = c_f32(&c);
                cmd->i[0] = c_u16(&c);
                cmd->b0 = c_u8(&c);   /* align */
                cmd->b1 = c_u8(&c);   /* style flags */
                cmd->argb = c_u32(&c);
                char *family = c_str(&c);
                cmd->text = c_str(&c);
                if (!c.bad && family && family[0] && cmd->i[0] > 0) {
                    cmd->owned_font = lvjb_fonts_acquire_family(
                            family, (uint16_t)cmd->i[0], cmd->b1);
                }
                free(family);
                break;
            }
            case LVJB_DL_FILL_PATTERN: {
                /* u8 pattern_id (1..8) | u8 scale (1..8) | u16 pad |
                 * u32 fg_argb | u32 bg_argb */
                cmd->b0 = c_u8(&c);   /* pattern_id */
                cmd->b1 = c_u8(&c);   /* scale */
                (void)c_u16(&c);      /* pad */
                cmd->argb = c_u32(&c);  /* fg */
                cmd->argb2 = c_u32(&c); /* bg */
                if (!c.bad && pb_valid) {
                    float bx = floorf(pb_minx) - 1.0f;
                    float by = floorf(pb_miny) - 1.0f;
                    float bw = ceilf(pb_maxx - bx) + 2.0f;
                    float bh = ceilf(pb_maxy - by) + 2.0f;
                    int32_t iw = (int32_t)bw;
                    int32_t ih = (int32_t)bh;
                    if (iw < 1) iw = 1;
                    if (ih < 1) ih = 1;
                    float sx = 1.0f, sy = 1.0f;
                    if (iw > 1024) { sx = (float)iw / 1024.0f; iw = 1024; }
                    if (ih > 1024) { sy = (float)ih / 1024.0f; ih = 1024; }
                    uint32_t *pix = malloc((size_t)iw * (size_t)ih * sizeof(uint32_t));
                    lv_image_dsc_t *img = calloc(1, sizeof(lv_image_dsc_t));
                    if (pix && img) {
                        int sc = cmd->b1 > 0 ? (int)cmd->b1 : 1;
                        uint32_t fg = cmd->argb, bg = cmd->argb2;
                        for (int32_t py = 0; py < ih; py++) {
                            uint32_t *row = pix + (size_t)py * (size_t)iw;
                            for (int32_t px = 0; px < iw; px++) {
                                row[px] = pat_hit(cmd->b0, px, py, sc) ? fg : bg;
                            }
                        }
                        img->header.magic = LV_IMAGE_HEADER_MAGIC;
                        img->header.cf = LV_COLOR_FORMAT_ARGB8888;
                        img->header.w = (uint32_t)iw;
                        img->header.h = (uint32_t)ih;
                        img->header.stride = (uint32_t)iw * 4u;
                        img->data_size = (uint32_t)iw * (uint32_t)ih * 4u;
                        img->data = (const uint8_t *)pix;
                        cmd->pat_pixels = pix;
                        cmd->pat_img = img;
                        cmd->f[0] = bx; cmd->f[1] = by;
                        cmd->f[2] = sx; cmd->f[3] = sy;
                    } else {
                        free(pix); free(img);
                    }
                }
                break;
            }
            default:
                c.bad = true;
                break;
        }
        if (c.bad) { compiled_free(dl); return NULL; }
        /* D0: bake the resolved scope snapshot for this op (replay reads
         * it on vector flushes; native ops ignore it — absolute v1).
         * Snapshot AFTER the op: SAVE/RESTORE/TRANSFORM change the matrix
         * for the ops that FOLLOW them, not for themselves. */
        cmd->scope = cur_scope;
        dl->cmd_count++;
    }
    if (clip_depth != 0) { compiled_free(dl); return NULL; }  /* unclosed clip */
    if (scope_depth != 0) { compiled_free(dl); return NULL; } /* unclosed SAVE */
    /* legacy mode: op-9 last-writer-wins GLOBAL matrix (wire v1 compat).
     * scope mode: the global is unused; per-op snapshots drive replay. */
    return dl;
}

/* --- cache + node attachment -------------------------------------------------- */

static node_dl *node_slot(uint32_t node_id, bool alloc)
{
    node_dl *free_slot = NULL;
    for (int i = 0; i < DL_CACHE_CAP; i++) {
        if (g_nodes[i].node_id == node_id) return &g_nodes[i];
        if (!free_slot && g_nodes[i].node_id == 0) free_slot = &g_nodes[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

void lvjb_vector_set_display_list(uint32_t node_id, const uint8_t *bytes, uint32_t len)
{
    node_dl *slot = node_slot(node_id, true);
    if (!slot) { fprintf(stderr, "lvjb: vector cache full\n"); return; }
    uint32_t hash = fnv1a(bytes, len);
    if (slot->dl && slot->dl->hash == hash && slot->dl->raw_len == len)
        return;   /* unchanged: skip (hash+length pair guards collisions) */
    compiled_dl *dl = compile(bytes, len);
    if (!dl) { fprintf(stderr, "lvjb: node %u: bad display list\n", node_id); return; }
    /* PROP_TRANSFORM truth lives ONLY in the slot and is passed straight
     * to replay (no mirroring into the compiled list): order-independent,
     * recompiles can never drop or misclassify it. Legacy (no-scope) in-DL
     * op 9 still overrides — last writer wins (wire v1 semantics). */
    compiled_free(slot->dl);
    slot->dl = dl;
    lv_obj_t *obj = lvjb_registry_get(node_id);
    if (obj) lv_obj_invalidate(obj);
}

void lvjb_vector_set_transform(uint32_t node_id, const uint8_t *bytes, uint32_t len)
{
    if (len != 24) return;
    node_dl *slot = node_slot(node_id, true);
    if (!slot) return;
    cur c = { bytes, bytes + len, false };
    float f[6];
    for (int k = 0; k < 6; k++) f[k] = c_f32(&c);
    matrix_from_affine(&slot->node_transform, f);
    slot->has_node_transform = true;
    if (!slot->dl) {
        /* transform without geometry: create empty compiled holder */
        slot->dl = calloc(1, sizeof(compiled_dl));
        if (!slot->dl) return;
        lv_matrix_identity(&slot->dl->transform);
    }
    lv_obj_t *obj = lvjb_registry_get(node_id);
    if (obj) lv_obj_invalidate(obj);
}

void lvjb_vector_forget(uint32_t node_id)
{
    node_dl *slot = node_slot(node_id, false);
    if (!slot) return;
    compiled_free(slot->dl);
    slot->dl = NULL;
    slot->node_id = 0;
    slot->has_node_transform = false;
}

bool lvjb_vector_has(uint32_t node_id)
{
    node_dl *slot = node_slot(node_id, false);
    return slot && slot->dl;
}

/* --- replay on DRAW_MAIN ------------------------------------------------------- */

static lv_color32_t argb32(uint32_t argb)
{
    lv_color32_t c;
    c.red = (argb >> 16) & 0xFF;
    c.green = (argb >> 8) & 0xFF;
    c.blue = argb & 0xFF;
    c.alpha = (argb >> 24) & 0xFF;
    return c;
}

/* --- D1d/D4: internal clip regions (ops 10/11) ----------------------------
 * Two paths, chosen per region:
 *
 * FAST (D4, zero-copy): radius==0 and no MASK_RECT(keep_outside=0) inside.
 *   Scope the layer's live _clip_area to the region rect (lvjb_clip.h —
 *   LVGL's own lv_obj_redraw pattern), replay enclosed ops directly into
 *   the parent layer, restore. Every draw task snapshots the clip at
 *   creation, so both families clip correctly with NO offscreen buffer.
 *   Nesting = recursive scoping = automatic rect intersection.
 *
 * SLOW (D1d, offscreen layer): radius>0, or a clearing MASK_RECT inside
 *   (it must not erase content beneath the region), or a GPU draw backend
 *   (SW-only optimization; vg_lite/GLES keep the layer path). Renders into
 *   a sub-layer whose buffer == clip rect, optional corner mask, blends
 *   back. Semantics: the region composites as ONE flattened image.
 *
 * Known semantic delta (documented, lesson 45): on the fast path each op
 * blends against the parent individually; on the slow path enclosed ops
 * composite together first. Differs only for translucent OVERLAPPING ops
 * inside one region — opaque content (the progress-bar use case) is
 * pixel-identical, which the C tests pin down.
 */
#define DL_CLIP_MAX_DEPTH 8

static void native_draw(const dl_cmd *cmd, lv_layer_t *layer, lv_obj_t *obj,
                        int32_t ox, int32_t oy);
static void replay_cmds(const compiled_dl *dl, uint16_t start, uint16_t end,
                        lv_obj_t *obj, lv_layer_t *layer,
                        int32_t ox, int32_t oy, int depth,
                        bool has_node_transform, const lv_matrix_t *node_transform);

/* index just past the CLIP_END matching the CLIP_BEGIN at `begin` */
static uint16_t clip_match(const compiled_dl *dl, uint16_t begin, uint16_t n)
{
    int depth = 0;
    for (uint16_t j = begin; j < n; j++) {
        if (dl->cmds[j].op == LVJB_DL_CLIP_BEGIN) depth++;
        else if (dl->cmds[j].op == LVJB_DL_CLIP_END) {
            depth--;
            if (depth == 0) return j + 1;
        }
    }
    return n;   /* unterminated: clip to end of list (compile validated balance) */
}

static void clip_region(const compiled_dl *dl, uint16_t begin, uint16_t after,
                        lv_obj_t *obj, lv_layer_t *layer,
                        int32_t ox, int32_t oy, int depth,
                        bool has_node_transform, const lv_matrix_t *node_transform)
{
    const dl_cmd *cmd = &dl->cmds[begin];
    lv_area_t a = { ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                    ox + (int32_t)(cmd->f[0] + cmd->f[2]) - 1,
                    oy + (int32_t)(cmd->f[1] + cmd->f[3]) - 1 };
    if (a.x2 < a.x1 || a.y2 < a.y1) return;

    /* D4 fast-path eligibility: square corners, full group opacity (alpha 255),
     * no clearing MASK_RECT and no BLUR inside (both mutate already-composited
     * pixels — on the fast path they would erase/blur content BENEATH the region,
     * not just the region's own ops). A translucent group (alpha < 255) MUST take
     * the offscreen path so it flattens to ONE image before the opacity is applied
     * (correct group-opacity, not per-op alpha) — lesson 140. Compile-time constant
     * per region; the scan is cheap (regions are small), keeps replay alloc-free. */
    bool fast = cmd->i[0] <= 0 && cmd->i[1] >= 255;
    if (fast) {
        for (uint16_t j = begin + 1; j < after - 1; j++) {
            uint8_t op = dl->cmds[j].op;
            if (op == LVJB_DL_MASK_RECT && !dl->cmds[j].b0) { fast = false; break; }
            if (op == LVJB_DL_BLUR) { fast = false; break; }
        }
    }
#if !LV_USE_DRAW_SW
    fast = false;   /* GPU backends: keep the audited offscreen-layer path */
#endif

    if (fast) {
        /* zero-copy: scope the live clip, replay into the parent, restore.
         * Empty intersection -> skip the whole region (nothing visible). */
        lvjb_clip_scope scope;
        if (!lvjb_clip_begin(&scope, layer, &a)) return;
        replay_cmds(dl, begin + 1, after - 1, obj, layer, ox, oy, depth + 1,
                    has_node_transform, node_transform);
        lvjb_clip_restore(&scope);
        return;
    }

    lv_layer_t *sub = lv_draw_layer_create(layer, LV_COLOR_FORMAT_ARGB8888, &a);
    if (!sub) return;   /* OOM: skip region, LVGL frees nothing (not attached) */

    /* enclosed ops render into the sub-layer (buffer == clip rect) */
    replay_cmds(dl, begin + 1, after - 1, obj, sub, ox, oy, depth + 1,
                has_node_transform, node_transform);

    if (cmd->i[0] > 0) {
        /* rounded corners: mask the sub-layer buffer (bar-widget pattern) */
        lv_draw_mask_rect_dsc_t mask;
        lv_draw_mask_rect_dsc_init(&mask);
        mask.area = a;
        mask.radius = cmd->i[0];
        mask.keep_outside = 1;
        lv_draw_mask_rect(sub, &mask);
    }

    /* blend back; LVGL owns the sub-layer from here (freed with the task).
     * Group opacity (lesson 140): the flattened region blends at cmd->i[1]. */
    lv_draw_image_dsc_t blend;
    lv_draw_image_dsc_init(&blend);
    blend.src = sub;
    int32_t ga = cmd->i[1];
    blend.opa = (lv_opa_t)(ga < 0 ? 0 : (ga > 255 ? 255 : ga));
    lv_draw_layer(layer, &blend, &a);
}

static const lv_font_t *dl_font(uint8_t font_byte, lv_obj_t *obj);

/* replay dl->cmds[start..end) into `layer`. Vector ops accumulate into one
 * ThorVG dsc flushed at segment end (and BEFORE entering a clip region, so
 * ordering is preserved); native ops dispatch immediately. */
static void replay_cmds(const compiled_dl *dl, uint16_t start, uint16_t end,
                        lv_obj_t *obj, lv_layer_t *layer,
                        int32_t ox, int32_t oy, int depth,
                        bool has_node_transform, const lv_matrix_t *node_transform)
{
    lv_draw_vector_dsc_t *dsc = lv_draw_vector_dsc_create(layer);
    if (!dsc) return;

    lv_matrix_t base;
    lv_matrix_identity(&base);
    lv_matrix_translate(&base, (float)ox, (float)oy);
    /* D0 scope mode: ONE dsc per replay segment. The matrix is ctx state
     * snapshotted by add_path (LVGL 9.6 _copy_draw_dsc deep-copies fill/
     * stroke/matrix per subtask), so SAVE/RESTORE just retarget the live
     * dsc — no flush/recreate needed. Flushing mid-replay is actively
     * harmful: lv_draw_vector shallow-copies dsc->ctx POINTER into the
     * task, and dsc_delete frees it — LVGL never frees the task copy's
     * ctx, so an early flush+delete leaves the task dangling (UAF). */
    lv_matrix_t node_pre;                    /* scope-mode node transform */
    lv_matrix_identity(&node_pre);
    /* PROP_TRANSFORM truth comes straight from the node slot (never
     * mirrored into the compiled list) — independent of set order.
     * In-DL op 9 in scope mode writes the SCOPE stack only. */
    if (dl->has_scope && has_node_transform) node_pre = *node_transform;
    lv_matrix_t applied;                     /* matrix of the live dsc */
    if (dl->has_scope) {
        applied = base;
        lv_matrix_multiply(&applied, &node_pre);
    } else if (dl->has_transform) {
        applied = base;
        lv_matrix_multiply(&applied, &dl->transform);
    } else if (has_node_transform) {
        /* legacy list without in-DL op 9: node transform applies */
        applied = base;
        lv_matrix_multiply(&applied, node_transform);
    } else {
        applied = base;
    }
    lv_draw_vector_dsc_set_transform(dsc, &applied);

    lv_vector_path_t *path = NULL;
    bool have_fill = false, have_stroke = false;
    /* D3: pending paint matrices (FILL_TRANS/STROKE_TRANS). LVGL snapshots
     * dsc state per add_path, and FILL_IMAGE re-seeds the fill matrix, so
     * we track the user's paint transform here and fold it into every
     * flush that needs it. */
    bool have_fill_trans = false;
    lv_matrix_t fill_trans;
    lv_matrix_identity(&fill_trans);
    for (uint16_t i = start; i < end; i++) {
        const dl_cmd *cmd = &dl->cmds[i];
        /* D0 scope mode: retarget the live dsc when the resolved matrix
         * changes. add_path snapshots the matrix per subtask, so earlier
         * paths keep their own transform (see note above the loop). */
        if (dl->has_scope) {
            lv_matrix_t u_ = node_pre;
            lv_matrix_multiply(&u_, &cmd->scope);
            lv_matrix_t c_ = base;
            lv_matrix_multiply(&c_, &u_);
            if (memcmp(&c_, &applied, sizeof c_) != 0) {
                lv_draw_vector_dsc_set_transform(dsc, &c_);
                applied = c_;
            }
        }
        switch (cmd->op) {
            case LVJB_DL_PATH_BEGIN:
                path = cmd->path;
                have_fill = have_stroke = false;
                break;
            case LVJB_DL_FILL:
                lv_draw_vector_dsc_set_fill_color32(dsc, argb32(cmd->argb));
                lv_draw_vector_dsc_set_fill_opa(dsc, (cmd->argb >> 24) & 0xFF);
                if (!have_stroke) lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_TRANSP);
                have_fill = true;
                /* flush with the fill active: CLOSE resets style state and
                 * may precede FILL in the stream (DisplayList builder emits
                 * close-then-fill); add_path copies the path so a later
                 * STROKE can flush it again with its own style */
                if (path) lv_draw_vector_dsc_add_path(dsc, path);
                break;
            case LVJB_DL_STROKE:
            case LVJB_DL_STROKE_OPEN:
                lv_draw_vector_dsc_set_stroke_color32(dsc, argb32(cmd->argb));
                lv_draw_vector_dsc_set_stroke_opa(dsc, (cmd->argb >> 24) & 0xFF);
                lv_draw_vector_dsc_set_stroke_width(dsc, cmd->f[0]);
                lv_draw_vector_dsc_set_stroke_cap(dsc, (lv_vector_stroke_cap_t)cmd->b0);
                lv_draw_vector_dsc_set_stroke_join(dsc, (lv_vector_stroke_join_t)cmd->b1);
                have_stroke = true;
                if (path) {
                    if (!have_fill) {
                        /* Reset fill style to SOLID transparent: LVGL ignores
                         * fill_opa=0 when a prior FILL_GRAD/FILL_IMAGE left
                         * fill_dsc.style as GRADIENT or PATTERN. */
                        lv_draw_vector_dsc_set_fill_color32(dsc, lv_color32_make(0, 0, 0, 0));
                        lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_TRANSP);
                    }
                    /* op 44 STROKE_OPEN: the compile stage suppressed the
                     * CLOSE op inside the path itself, so this flush copies
                     * an OPEN contour (outline.closed=false -> _endSubPath
                     * emits caps, no chord). Drop the pointer so the later
                     * CLOSE cannot re-add it. */
                    lv_draw_vector_dsc_add_path(dsc, path);
                    if (cmd->op == LVJB_DL_STROKE_OPEN) {
                        path = NULL;
                        have_fill = have_stroke = false;
                    }
                }
                break;
            case LVJB_DL_CLOSE:
                /* flush any pending styles BEFORE the close op (raw streams);
                 * the Java builder emits stroke/fill-then-close and those ops
                 * already flushed. Keep the path pointer (FILL after CLOSE
                 * re-adds with fill style). */
                if (path && (have_fill || have_stroke)) {
                    if (!have_fill) {
                        lv_draw_vector_dsc_set_fill_color32(dsc, lv_color32_make(0, 0, 0, 0));
                        lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_TRANSP);
                    }
                    if (!have_stroke) lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_TRANSP);
                    lv_draw_vector_dsc_add_path(dsc, path);
                }
                have_fill = have_stroke = false;
                break;
            case LVJB_DL_TEXT:
            case LVJB_DL_TEXT_TTF: {
                lv_draw_vector(dsc);
                const lv_font_t *font = (cmd->op == LVJB_DL_TEXT_TTF)
                        ? (cmd->owned_font ? cmd->owned_font : lvjb_style_font(16))
                        : dl_font(cmd->b0, obj);
                if (!font || !cmd->text || !cmd->text[0]) break;
                lv_draw_label_dsc_t tdsc;
                lv_draw_label_dsc_init(&tdsc);
                lv_obj_init_draw_label_dsc(obj, LV_PART_MAIN, &tdsc);
                tdsc.base.drop_shadow_opa = 0;
                tdsc.font = font;
                tdsc.text = cmd->text;
                tdsc.text_local = 0;
                tdsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                           (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
                tdsc.opa = (cmd->argb >> 24) & 0xFF;
                tdsc.align = (lv_text_align_t)(cmd->op == LVJB_DL_TEXT_TTF ? cmd->b0 : cmd->b1);

                /* Resolve active local 2D affine matrix for this text op. */
                lv_matrix_t lm;
                lv_matrix_identity(&lm);
                bool has_lm = false;
                if (dl->has_scope) {
                    lm = node_pre;
                    lv_matrix_multiply(&lm, &cmd->scope);
                    has_lm = true;
                } else if (dl->has_transform) {
                    lm = dl->transform;
                    has_lm = true;
                } else if (has_node_transform) {
                    lm = *node_transform;
                    has_lm = true;
                }

                float tx = cmd->f[0], ty = cmd->f[1];
                float dst_x = (float)ox + tx, dst_y = (float)oy + ty;
                float sx = 1.0f, sy = 1.0f;
                int32_t rot_01deg = 0;
                if (has_lm) {
                    float ma = lm.m[0][0], mb = lm.m[1][0];
                    float mc = lm.m[0][1], md = lm.m[1][1];
                    float me = lm.m[0][2], mf = lm.m[1][2];
                    dst_x = (float)ox + ma * tx + mc * ty + me;
                    dst_y = (float)oy + mb * tx + md * ty + mf;
                    sx = hypotf(ma, mb);
                    sy = hypotf(mc, md);
                    if (sx > 0.001f) {
                        float rad = atan2f(mb, ma);
                        rot_01deg = (int32_t)lroundf(rad * (1800.0f / 3.14159265f));
                    }
                }
                lv_point_t sz;
                lv_text_get_size(&sz, cmd->text, font, 0, 0, LV_COORD_MAX, LV_TEXT_FLAG_NONE);
                int32_t ix = (int32_t)lroundf(dst_x);
                int32_t iy = (int32_t)lroundf(dst_y);
                bool needs_xform = (rot_01deg != 0)
                        || (fabsf(sx - 1.0f) >= 0.005f)
                        || (fabsf(sy - 1.0f) >= 0.005f);
                if (!needs_xform) {
                    lv_area_t a = { ix, iy, ix + sz.x + 2, iy + sz.y + 2 };
                    lv_draw_label(layer, &tdsc, &a);
                } else if (sz.x > 0 && sz.y > 0 && sx >= 0.02f && sy >= 0.02f) {
                    lv_area_t sub_a = { ix, iy, ix + sz.x + 3, iy + sz.y + 3 };
                    lv_layer_t *sub = lv_draw_layer_create(layer, LV_COLOR_FORMAT_ARGB8888, &sub_a);
                    if (sub) {
                        lv_draw_label(sub, &tdsc, &sub_a);
                        lv_draw_image_dsc_t blend;
                        lv_draw_image_dsc_init(&blend);
                        blend.src = sub;
                        blend.opa = LV_OPA_COVER;
                        blend.antialias = 1;
                        blend.pivot.x = 0;
                        blend.pivot.y = 0;
                        blend.rotation = rot_01deg;
                        blend.scale_x = (int32_t)lroundf(sx * 256.0f);
                        blend.scale_y = (int32_t)lroundf(sy * 256.0f);
                        lv_draw_layer(layer, &blend, &sub_a);
                    }
                }
                break;
            }
            case LVJB_DL_RECT:
            case LVJB_DL_ARC:
            case LVJB_DL_LINE:
            case LVJB_DL_IMAGE:
            case LVJB_DL_FILL_RECT:
            case LVJB_DL_BORDER:
            case LVJB_DL_BOX_SHADOW:
            case LVJB_DL_TRIANGLE:
            case LVJB_DL_BLUR:
            case LVJB_DL_MASK_RECT:
            case LVJB_DL_TEXT_EXT:
            case LVJB_DL_LINE_EXT:
                /* D1/D1e native family: independent draw tasks, absolute
                 * object-local placement (no vector transform).
                 * lesson 100: flush pending VECTOR work FIRST. The native
                 * family dispatches immediately while vector paths only
                 * queue until lv_draw_vector(); without this flush every
                 * vector op in the segment painted OVER every native op
                 * regardless of declaration order (a bubble fill erased
                 * its own label). Flush-only is safe: lv_draw_vector just
                 * submits task_list and NULLs it, the dsc/ctx stay live
                 * (the UAF warned about above needs flush+DELETE). Same
                 * pattern as CLIP_BEGIN below. */
                lv_draw_vector(dsc);
                native_draw(cmd, layer, obj, ox, oy);
                break;
            case LVJB_DL_FILL_GRAD:
                /* vector-family gradient fill: applies to the most recently
                 * closed path (Java builder emits close-then-fillGrad, same
                 * discipline as FILL/STROKE — CLOSE keeps the pointer) */
                if (path && cmd->stops) {
                    if (cmd->b0 == 3)
                        lv_draw_vector_dsc_set_fill_linear_gradient(dsc,
                            cmd->f[0], cmd->f[1], cmd->f[2], cmd->f[3]);
                    else {
                        float dx = cmd->f[2] - cmd->f[0], dy = cmd->f[3] - cmd->f[1];
                        float r = sqrtf(dx * dx + dy * dy);
                        lv_draw_vector_dsc_set_fill_radial_gradient(dsc,
                            cmd->f[0], cmd->f[1], r > 0 ? r : 1);
                    }
                    lv_draw_vector_dsc_set_fill_gradient_spread(dsc,
                        (lv_vector_gradient_spread_t)cmd->b1);
                    lv_draw_vector_dsc_set_fill_gradient_color_stops(dsc,
                        cmd->stops, cmd->stop_count);
                    lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_COVER);
                    if (!have_stroke) lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_TRANSP);
                    have_fill = true;
                    lv_draw_vector_dsc_add_path(dsc, path);
                }
                break;
            /* --- D3: vector family completion (ops 30+) --- */
            case LVJB_DL_FILL_RULE:
                /* persistent dsc state: affects every later add_path */
                lv_draw_vector_dsc_set_fill_rule(dsc, (lv_vector_fill_t)cmd->b0);
                lv_draw_vector_dsc_set_fill_units(dsc, (lv_vector_fill_units_t)cmd->b1);
                break;
            case LVJB_DL_FILL_IMAGE:
                /* picture fill for the CURRENT open path. SW opens the
                 * decoder per replay; src: fs ("A:"/"J:") or exported
                 * canvas ("C:", D2). b1 selects fill units: 0 = bbox
                 * (picture origin at the path's top-left; SW adds the
                 * bounds translate itself), 1 = user space.
                 * 9.6 SW quirk: the bounds translate is applied in SCREEN
                 * space but the user matrix in PICTURE space, so the bbox
                 * origin offset must be pre-divided by the matrix linear
                 * part or it lands scale-times too far away. */
                if (path && cmd->text) {
                    lv_draw_vector_dsc_set_fill_units(dsc, cmd->b1
                        ? LV_VECTOR_FILL_UNITS_USER_SPACE_ON_USE
                        : LV_VECTOR_FILL_UNITS_OBJECT_BOUNDING_BOX);
                    lv_matrix_t im;
                    lv_matrix_identity(&im);
                    if (have_fill_trans) lv_matrix_multiply(&im, &fill_trans);
                    if (!cmd->b1) {
                        float sx = im.m[0][0], sy = im.m[1][1];
                        if (sx == 0) sx = 1;
                        if (sy == 0) sy = 1;
                        im.m[0][2] -= (float)ox / sx;
                        im.m[1][2] -= (float)oy / sy;
                    }
                    lv_draw_vector_dsc_set_fill_transform(dsc, &im);
                    lv_draw_image_dsc_t img;
                    lv_draw_image_dsc_init(&img);
                    const void *cdsc = lvjb_canvas_image(cmd->text, (uint32_t)strlen(cmd->text));
                    img.src = cdsc ? cdsc : cmd->text;
                    img.opa = cmd->b0 ? cmd->b0 : LV_OPA_COVER;
                    lv_draw_vector_dsc_set_fill_image(dsc, &img);
                    lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_COVER);
                    if (!have_stroke) lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_TRANSP);
                    have_fill = true;
                    lv_draw_vector_dsc_add_path(dsc, path);
                }
                break;
            case LVJB_DL_FILL_PATTERN:
                if (path && cmd->pat_img) {
                    lv_draw_vector_dsc_set_fill_units(dsc, LV_VECTOR_FILL_UNITS_USER_SPACE_ON_USE);
                    lv_matrix_t pm;
                    lv_matrix_identity(&pm);
                    lv_matrix_translate(&pm, cmd->f[0], cmd->f[1]);
                    if (cmd->f[2] != 1.0f || cmd->f[3] != 1.0f)
                        lv_matrix_scale(&pm, cmd->f[2], cmd->f[3]);
                    lv_draw_vector_dsc_set_fill_transform(dsc, &pm);
                    lv_draw_image_dsc_t img;
                    lv_draw_image_dsc_init(&img);
                    img.src = cmd->pat_img;
                    img.opa = LV_OPA_COVER;
                    lv_draw_vector_dsc_set_fill_image(dsc, &img);
                    lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_COVER);
                    if (!have_stroke) lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_TRANSP);
                    have_fill = true;
                    lv_draw_vector_dsc_add_path(dsc, path);
                }
                break;
            case LVJB_DL_FILL_TRANS: {
                matrix_from_affine(&fill_trans, cmd->f);
                have_fill_trans = true;
                lv_draw_vector_dsc_set_fill_transform(dsc, &fill_trans);
                break;
            }
            case LVJB_DL_STROKE_EXT:
                /* persistent stroke state: dash + miter for later strokes.
                 * n=0 clears the dash (public NULL pattern). */
                lv_draw_vector_dsc_set_stroke_dash(dsc, cmd->dash, cmd->dash_count);
                if (cmd->i[0] > 0)
                    lv_draw_vector_dsc_set_stroke_miter_limit(dsc, (uint16_t)cmd->i[0]);
                break;
            case LVJB_DL_STROKE_GRAD:
                /* gradient stroke for the CURRENT open path (mirror of
                 * FILL_GRAD). Width/cap/join come from the last STROKE or
                 * the dsc defaults (1px butt miter). */
                if (path && cmd->stops) {
                    if (cmd->b0 == 3)
                        lv_draw_vector_dsc_set_stroke_linear_gradient(dsc,
                            cmd->f[0], cmd->f[1], cmd->f[2], cmd->f[3]);
                    else {
                        float dx = cmd->f[2] - cmd->f[0], dy = cmd->f[3] - cmd->f[1];
                        float r = sqrtf(dx * dx + dy * dy);
                        lv_draw_vector_dsc_set_stroke_radial_gradient(dsc,
                            cmd->f[0], cmd->f[1], r > 0 ? r : 1);
                    }
                    lv_draw_vector_dsc_set_stroke_gradient_spread(dsc,
                        (lv_vector_gradient_spread_t)cmd->b1);
                    lv_draw_vector_dsc_set_stroke_gradient_color_stops(dsc,
                        cmd->stops, cmd->stop_count);
                    lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_COVER);
                    have_stroke = true;
                    if (!have_fill) {
                        lv_draw_vector_dsc_set_fill_color32(dsc, lv_color32_make(0, 0, 0, 0));
                        lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_TRANSP);
                    }
                    lv_draw_vector_dsc_add_path(dsc, path);
                }
                break;
            case LVJB_DL_STROKE_TRANS: {
                lv_matrix_t m;
                matrix_from_affine(&m, cmd->f);
                lv_draw_vector_dsc_set_stroke_transform(dsc, &m);
                break;
            }
            case LVJB_DL_BLEND_MODE:
                /* persistent: applies to paths added after this op.
                 * SW/ThorVG implements 0 SRC_OVER, 4 SCREEN, 5 MULTIPLY,
                 * 6 NONE, 7 ADDITIVE; others fall back to NORMAL. */
                lv_draw_vector_dsc_set_blend_mode(dsc, (lv_vector_blend_t)cmd->b0);
                break;
            case LVJB_DL_CLEAR_AREA: {
                /* solid rect in the CURRENT fill color/opa (vector-family
                 * task; distinct from native MASK_RECT which clears alpha) */
                lv_area_t a = { ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                                ox + (int32_t)(cmd->f[0] + cmd->f[2]) - 1,
                                oy + (int32_t)(cmd->f[1] + cmd->f[3]) - 1 };
                lv_draw_vector_dsc_clear_area(dsc, &a);
                break;
            }
            case LVJB_DL_CLIP_BEGIN: {
                /* submit pending vector work first (ordering), then render
                 * the region into its own sub-layer */
                lv_draw_vector(dsc);
                uint16_t after = clip_match(dl, i, end);
                if (depth < DL_CLIP_MAX_DEPTH)
                    clip_region(dl, i, after, obj, layer, ox, oy, depth,
                                has_node_transform, node_transform);
                i = after - 1;   /* loop increments past CLIP_END */
                break;
            }
            default:
                break; /* geometry already baked into path at compile time */
        }
    }
    /* flush: submit the accumulated vector task list as ONE vector draw
     * task (9.6 API: add_path only queues; lv_draw_vector finalizes —
     * without it the paths are silently dropped at dsc_delete) */
    lv_draw_vector(dsc);
    lv_draw_vector_dsc_delete(dsc);
}

/* --- D1: LVGL-native draw family replay ------------------------------------
 * Ops 16+ dispatch to lv_draw_rect/arc/line/label/image — LVGL's own
 * widget-grade rasterizers. Coordinates are object-local; we add the
 * object's screen origin (ox,oy). The vector TRANSFORM op intentionally
 * does NOT apply to native ops (v1: matrix animation is a vector-family
 * feature; native ops are absolute placement).
 *
 * PUBLIC-API ONLY: base.obj is set via lv_obj_init_draw_*_dsc (public
 * helpers in lv_obj_draw.h), never by touching private structs. The
 * helpers read obj styles, so we call them FIRST and then override every
 * field the wire command specifies. VECTOR nodes have all styles removed
 * (lv_obj_remove_style_all), so style reads return defaults; the one
 * meaningful default is text/image/arc opa=COVER (style opa 0 would make
 * the helper early-return — we always overwrite opa afterwards anyway).
 */
/* D0: TEXT/TEXT_EXT font byte. Low values = built-in montserrat size ids
 * (wire v1 unchanged); 0x80 flag = the node's FONT-prop manager binding
 * (TTF via FontRegistry — CJK/custom fonts in self-drawn lists). */
static const lv_font_t *dl_font(uint8_t font_byte, lv_obj_t *obj)
{
    if (font_byte & 0x80)
        return lvjb_fonts_bound(lvjb_registry_id_of(obj));
    return lvjb_style_font(font_byte);
}

static void native_draw(const dl_cmd *cmd, lv_layer_t *layer, lv_obj_t *obj,
                        int32_t ox, int32_t oy)
{
    switch (cmd->op) {
        case LVJB_DL_RECT: {
            lv_draw_rect_dsc_t dsc;
            lv_draw_rect_dsc_init(&dsc);
            lv_obj_init_draw_rect_dsc(obj, LV_PART_MAIN, &dsc);
            /* override everything the command specifies (styles were read
             * only to bind base.obj through the public helper) */
            dsc.bg_image_opa = LV_OPA_TRANSP;
            dsc.outline_opa = LV_OPA_TRANSP;
            dsc.shadow_opa = LV_OPA_TRANSP;
            dsc.base.drop_shadow_opa = 0;
            dsc.bg_grad.dir = LV_GRAD_DIR_NONE;
            dsc.border_width = 0;
            dsc.border_opa = LV_OPA_TRANSP;
            dsc.radius = cmd->i[0];
            dsc.bg_color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                         (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.bg_opa = (cmd->argb >> 24) & 0xFF;
            if (cmd->b0 == 1 || cmd->b0 == 2) {
                /* simple 2-stop VER/HOR gradient: stops + dir only (the sw
                 * renderer's simple path needs no linear params) */
                dsc.bg_grad.dir = cmd->b0 == 1 ? LV_GRAD_DIR_VER : LV_GRAD_DIR_HOR;
                dsc.bg_grad.stops_count = 2;
                dsc.bg_grad.stops[0].color = dsc.bg_color;
                dsc.bg_grad.stops[0].frac = 0;
                dsc.bg_grad.stops[0].opa = LV_OPA_COVER;
                dsc.bg_grad.stops[1].color = lv_color_make((cmd->argb2 >> 16) & 0xFF,
                                                           (cmd->argb2 >> 8) & 0xFF, cmd->argb2 & 0xFF);
                dsc.bg_grad.stops[1].frac = 255;
                dsc.bg_grad.stops[1].opa = LV_OPA_COVER;
            }
            if (cmd->i[2] > 0) {
                dsc.border_color = lv_color_make((cmd->argb3 >> 16) & 0xFF,
                                                 (cmd->argb3 >> 8) & 0xFF, cmd->argb3 & 0xFF);
                dsc.border_opa = (cmd->argb3 >> 24) & 0xFF;
                dsc.border_width = cmd->i[2];
                dsc.border_side = cmd->b1 ? LV_BORDER_SIDE_FULL : LV_BORDER_SIDE_NONE;
            }
            lv_area_t a = { ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                            ox + (int32_t)(cmd->f[0] + cmd->f[2]) - 1,
                            oy + (int32_t)(cmd->f[1] + cmd->f[3]) - 1 };
            lv_draw_rect(layer, &dsc, &a);
            break;
        }
        case LVJB_DL_ARC: {
            lv_draw_arc_dsc_t dsc;
            lv_draw_arc_dsc_init(&dsc);
            lv_obj_init_draw_arc_dsc(obj, LV_PART_MAIN, &dsc);
            dsc.base.drop_shadow_opa = 0;
            dsc.img_src = NULL;
            dsc.center.x = ox + (int32_t)cmd->f[0];
            dsc.center.y = oy + (int32_t)cmd->f[1];
            dsc.radius = (uint16_t)cmd->i[0];
            dsc.start_angle = cmd->f[2];
            dsc.end_angle = cmd->f[3];
            dsc.width = cmd->i[1];
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            dsc.rounded = cmd->b0 ? 1 : 0;
            lv_draw_arc(layer, &dsc);
            break;
        }
        case LVJB_DL_LINE: {
            lv_draw_line_dsc_t dsc;
            lv_draw_line_dsc_init(&dsc);
            lv_obj_init_draw_line_dsc(obj, LV_PART_MAIN, &dsc);
            dsc.base.drop_shadow_opa = 0;
            dsc.p1.x = ox + cmd->f[0];
            dsc.p1.y = oy + cmd->f[1];
            dsc.p2.x = ox + cmd->f[2];
            dsc.p2.y = oy + cmd->f[3];
            dsc.width = cmd->i[0];
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            dsc.round_start = dsc.round_end = cmd->b0 ? 1 : 0;
            lv_draw_line(layer, &dsc);
            break;
        }
        case LVJB_DL_TEXT: {
            const lv_font_t *font = dl_font(cmd->b0, obj);
            if (!font || !cmd->text || !cmd->text[0]) break;
            lv_draw_label_dsc_t dsc;
            lv_draw_label_dsc_init(&dsc);
            lv_obj_init_draw_label_dsc(obj, LV_PART_MAIN, &dsc);
            dsc.base.drop_shadow_opa = 0;
            dsc.font = font;
            dsc.text = cmd->text;          /* heap-owned by compiled_dl, outlives task */
            dsc.text_local = 0;
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            dsc.align = (lv_text_align_t)cmd->b1;
            int32_t x = ox + (int32_t)cmd->f[0];
            int32_t y = oy + (int32_t)cmd->f[1];
            lv_point_t sz;
            lv_text_get_size(&sz, cmd->text, font, 0, 0, LV_COORD_MAX, LV_TEXT_FLAG_NONE);
            lv_area_t a = { x, y, x + sz.x - 1, y + sz.y - 1 };
            lv_draw_label(layer, &dsc, &a);
            break;
        }
        case LVJB_DL_IMAGE: {
            if (!cmd->text || !cmd->text[0]) break;
            lv_draw_image_dsc_t dsc;
            lv_draw_image_dsc_init(&dsc);
            lv_obj_init_draw_image_dsc(obj, LV_PART_MAIN, &dsc);
            dsc.base.drop_shadow_opa = 0;
            /* D2: "C:<name>" resolves to an exported canvas buffer (dsc);
             * otherwise an fs path the LVGL decoder resolves ('A:'/'J:') */
            const void *cdsc = lvjb_canvas_image(cmd->text, (uint32_t)strlen(cmd->text));
            dsc.src = cdsc ? cdsc : cmd->text;
            dsc.scale_x = dsc.scale_y = cmd->i[0] > 0 ? cmd->i[0] : 256;
            dsc.rotation = cmd->i[1];
            dsc.opa = LV_OPA_COVER;
            int32_t x = ox + (int32_t)cmd->f[0];
            int32_t y = oy + (int32_t)cmd->f[1];
            lv_image_header_t hdr;
            if (cdsc) {
                hdr = ((const lv_image_dsc_t *)cdsc)->header;
            } else if (lv_image_decoder_get_info(cmd->text, &hdr) != LV_RESULT_OK) {
                break;
            }
            dsc.pivot.x = hdr.w / 2;
            dsc.pivot.y = hdr.h / 2;
            /* LVGL contract: coords is the UNSCALED source box; the draw
             * helper applies scale/rotation around the pivot itself
             * (lv_draw_image_normal_helper -> transformed bbox). Passing a
             * pre-scaled box double-scales the image. Compute the bbox with
             * public lv_point_transform (same math as LVGL's private helper)
             * and offset so (x,y) is the visible top-left. */
            lv_area_t a = { x, y, x + (int32_t)hdr.w - 1, y + (int32_t)hdr.h - 1 };
            if (dsc.rotation || dsc.scale_x != 256 || dsc.scale_y != 256) {
                lv_point_t p[4] = { {0,0}, {(int32_t)hdr.w-1,0},
                                    {0,(int32_t)hdr.h-1}, {(int32_t)hdr.w-1,(int32_t)hdr.h-1} };
                int32_t minx = INT32_MAX, miny = INT32_MAX;
                for (int k = 0; k < 4; k++) {
                    lv_point_transform(&p[k], dsc.rotation, dsc.scale_x, dsc.scale_y, &dsc.pivot, true);
                    if (p[k].x < minx) minx = p[k].x;
                    if (p[k].y < miny) miny = p[k].y;
                }
                lv_area_move(&a, -minx, -miny);
            }
            lv_draw_image(layer, &dsc, &a);
            break;
        }
        /* --- D1e ops 21+ --- */
        case LVJB_DL_FILL_RECT: {
            lv_draw_fill_dsc_t dsc;
            lv_draw_fill_dsc_init(&dsc);
            dsc.base.obj = obj;
            dsc.base.part = LV_PART_MAIN;
            dsc.radius = cmd->i[0];
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            int32_t w = (int32_t)cmd->f[2], h = (int32_t)cmd->f[3];
            grad_from_cmd(&dsc.grad, cmd, cmd->f[4], cmd->f[5], cmd->f[6], cmd->f[7],
                          cmd->i[3], w, h);
            lv_area_t a = { ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                            ox + (int32_t)cmd->f[0] + w - 1,
                            oy + (int32_t)cmd->f[1] + h - 1 };
            lv_draw_fill(layer, &dsc, &a);
            break;
        }
        case LVJB_DL_BORDER: {
            lv_draw_border_dsc_t dsc;
            lv_draw_border_dsc_init(&dsc);
            dsc.base.obj = obj;
            dsc.base.part = LV_PART_MAIN;
            dsc.radius = cmd->i[0];
            dsc.width = cmd->i[1];
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            dsc.side = cmd->b0 & 0x0F;   /* LV_BORDER_SIDE_* bits */
            lv_area_t a = { ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                            ox + (int32_t)(cmd->f[0] + cmd->f[2]) - 1,
                            oy + (int32_t)(cmd->f[1] + cmd->f[3]) - 1 };
            lv_draw_border(layer, &dsc, &a);
            break;
        }
        case LVJB_DL_BOX_SHADOW: {
            lv_draw_box_shadow_dsc_t dsc;
            lv_draw_box_shadow_dsc_init(&dsc);
            dsc.base.obj = obj;
            dsc.base.part = LV_PART_MAIN;
            dsc.radius = cmd->i[0];
            dsc.width = cmd->i[1];
            dsc.spread = cmd->i[2];
            dsc.ofs_x = cmd->i[3];
            dsc.ofs_y = cmd->i[4];
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            dsc.bg_cover = cmd->b0 ? 1 : 0;
            lv_area_t a = { ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                            ox + (int32_t)(cmd->f[0] + cmd->f[2]) - 1,
                            oy + (int32_t)(cmd->f[1] + cmd->f[3]) - 1 };
            lv_draw_box_shadow(layer, &dsc, &a);
            break;
        }
        case LVJB_DL_TRIANGLE: {
            lv_draw_triangle_dsc_t dsc;
            lv_draw_triangle_dsc_init(&dsc);
            dsc.base.obj = obj;
            dsc.base.part = LV_PART_MAIN;
            for (int k = 0; k < 3; k++) {
                dsc.p[k].x = ox + cmd->f[2 * k];
                dsc.p[k].y = oy + cmd->f[2 * k + 1];
            }
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            if (cmd->b0) {
                /* VER/HOR grad map over the triangle bbox (the only dirs
                 * the 9.6 SW triangle renderer implements). dir 1/2:
                 * simple 2-stop; dir 5/6: per-stop opa from the stops
                 * array (grad_from_cmd complex path, dir remapped). */
                int32_t minx = (int32_t)LV_MIN3(cmd->f[0], cmd->f[2], cmd->f[4]);
                int32_t miny = (int32_t)LV_MIN3(cmd->f[1], cmd->f[3], cmd->f[5]);
                int32_t maxx = (int32_t)LV_MAX3(cmd->f[0], cmd->f[2], cmd->f[4]);
                int32_t maxy = (int32_t)LV_MAX3(cmd->f[1], cmd->f[3], cmd->f[5]);
                if (cmd->b0 >= 5) {
                    /* stops path: fill g directly (VER=1/HOR=2 semantics,
                     * per-stop opa preserved — no linear/radial init). */
                    dsc.grad.dir = cmd->b0 == 5 ? LV_GRAD_DIR_VER : LV_GRAD_DIR_HOR;
                    dsc.grad.stops_count = cmd->stop_count;
                    for (uint8_t k = 0; k < cmd->stop_count; k++)
                        dsc.grad.stops[k] = cmd->stops[k];
                } else {
                    grad_from_cmd(&dsc.grad, cmd, 0, 0, 0, 0, 0,
                                  maxx - minx + 1, maxy - miny + 1);
                }
            }
            lv_draw_triangle(layer, &dsc);
            break;
        }
        case LVJB_DL_BLUR: {
            lv_draw_blur_dsc_t dsc;
            lv_draw_blur_dsc_init(&dsc);
            dsc.base.obj = obj;
            dsc.base.part = LV_PART_MAIN;
            dsc.blur_radius = cmd->i[0];
            dsc.corner_radius = cmd->i[1];
            dsc.quality = (lv_blur_quality_t)cmd->b0;
            lv_area_t a = { ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                            ox + (int32_t)(cmd->f[0] + cmd->f[2]) - 1,
                            oy + (int32_t)(cmd->f[1] + cmd->f[3]) - 1 };
            lv_draw_blur(layer, &dsc, &a);
            break;
        }
        case LVJB_DL_MASK_RECT: {
            lv_draw_mask_rect_dsc_t dsc;
            lv_draw_mask_rect_dsc_init(&dsc);
            dsc.base.obj = obj;
            dsc.base.part = LV_PART_MAIN;
            dsc.radius = cmd->i[0];
            dsc.keep_outside = cmd->b0 ? 1 : 0;
            dsc.area = (lv_area_t){ ox + (int32_t)cmd->f[0], oy + (int32_t)cmd->f[1],
                                    ox + (int32_t)(cmd->f[0] + cmd->f[2]) - 1,
                                    oy + (int32_t)(cmd->f[1] + cmd->f[3]) - 1 };
            lv_draw_mask_rect(layer, &dsc);
            break;
        }
        case LVJB_DL_TEXT_EXT: {
            const lv_font_t *font = dl_font(cmd->b0, obj);
            if (!font || !cmd->text || !cmd->text[0]) break;
            lv_draw_label_dsc_t dsc;
            lv_draw_label_dsc_init(&dsc);
            lv_obj_init_draw_label_dsc(obj, LV_PART_MAIN, &dsc);
            dsc.base.drop_shadow_opa = 0;
            dsc.font = font;
            dsc.text = cmd->text;
            dsc.text_local = 0;
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            dsc.align = (lv_text_align_t)cmd->b1;
            dsc.letter_space = cmd->i[0];
            dsc.line_space = cmd->i[1];
            dsc.decor = cmd->b2 & 0x03;
            dsc.flag = cmd->b3 & 0x0F;
            int32_t x = ox + (int32_t)cmd->f[0];
            int32_t y = oy + (int32_t)cmd->f[1];
            int32_t bw = (int32_t)cmd->f[2], bh = (int32_t)cmd->f[3];
            lv_area_t a;
            if (bw > 0 && bh > 0) {
                a = (lv_area_t){ x, y, x + bw - 1, y + bh - 1 };
            } else {
                lv_point_t sz;
                int32_t max_w = bw > 0 ? bw : LV_COORD_MAX;
                lv_text_get_size(&sz, cmd->text, font, cmd->i[0], cmd->i[1],
                                 max_w, (lv_text_flag_t)dsc.flag);
                a = (lv_area_t){ x, y, x + sz.x - 1, y + sz.y - 1 };
            }
            lv_draw_label(layer, &dsc, &a);
            break;
        }
        case LVJB_DL_LINE_EXT: {
            lv_draw_line_dsc_t dsc;
            lv_draw_line_dsc_init(&dsc);
            lv_obj_init_draw_line_dsc(obj, LV_PART_MAIN, &dsc);
            dsc.base.drop_shadow_opa = 0;
            dsc.p1.x = ox + cmd->f[0];
            dsc.p1.y = oy + cmd->f[1];
            dsc.p2.x = ox + cmd->f[2];
            dsc.p2.y = oy + cmd->f[3];
            dsc.width = cmd->i[0];
            dsc.color = lv_color_make((cmd->argb >> 16) & 0xFF,
                                      (cmd->argb >> 8) & 0xFF, cmd->argb & 0xFF);
            dsc.opa = (cmd->argb >> 24) & 0xFF;
            dsc.round_start = dsc.round_end = cmd->b0 ? 1 : 0;
            dsc.dash_width = cmd->i[1];
            dsc.dash_gap = cmd->i[2];
            lv_draw_line(layer, &dsc);
            break;
        }
        default:
            break;
    }
}

void lvjb_vector_draw(lv_obj_t *obj, lv_layer_t *layer)
{
    /* object-local coordinates: translate to the object's content origin */
    lv_area_t coords;
    lv_obj_get_coords(obj, &coords);
    lvjb_vector_draw_into(obj, layer, coords.x1, coords.y1);
}

void lvjb_vector_draw_into(lv_obj_t *obj, lv_layer_t *layer,
                           int32_t ox, int32_t oy)
{
    uint32_t node_id = lvjb_registry_id_of(obj);
    node_dl *slot = node_slot(node_id, false);
    if (!slot || !slot->dl || slot->dl->cmd_count == 0) return;
    compiled_dl *dl = slot->dl;

    /* NOTE: no base.obj assignment on vector dscs — public API only.
     * Consequence: vector tasks don't emit DRAW_TASK_ADDED to this obj
     * (LVGL gates the event on base.obj). Rendering is unaffected. */
    replay_cmds(dl, 0, dl->cmd_count, obj, layer, ox, oy, 0,
                slot->has_node_transform, &slot->node_transform);
}

#else /* !LV_USE_VECTOR_GRAPHIC */

void lvjb_vector_set_display_list(uint32_t n, const uint8_t *b, uint32_t l) { (void)n; (void)b; (void)l; }
void lvjb_vector_set_transform(uint32_t n, const uint8_t *b, uint32_t l) { (void)n; (void)b; (void)l; }
void lvjb_vector_forget(uint32_t n) { (void)n; }
bool lvjb_vector_has(uint32_t n) { (void)n; return false; }
void lvjb_vector_draw(lv_obj_t *o, lv_layer_t *l) { (void)o; (void)l; }
void lvjb_vector_draw_into(lv_obj_t *o, lv_layer_t *l, int32_t x, int32_t y)
{ (void)o; (void)l; (void)x; (void)y; }

#endif