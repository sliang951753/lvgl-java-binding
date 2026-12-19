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
/* PUBLIC-API ONLY policy (user directive): no *_private.h includes, no
 * private struct fields. lv_draw_vector_dsc_t is opaque in 9.6 and has
 * no public base.obj setter, so we simply don't set it: DRAW_TASK_ADDED
 * introspection for vector tasks is not available without private access
 * (tests assert vector output via flush areas / pixels instead). */

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

#if LV_USE_VECTOR_GRAPHIC

/* --- compiled representation ---------------------------------------------- */

typedef struct {
    uint8_t op;           /* LVJB_DL_CMD_* */
    lv_vector_path_t *path;   /* PATH_BEGIN owns; freed at cache eviction */
    float f[6];
    uint32_t argb;
    uint8_t b0, b1;       /* quality / cap / join */
    /* D1 native ops: second color + heap-owned text/path (freed with dl) */
    uint32_t argb2;
    char *text;           /* TEXT payload / IMAGE fs path, NUL-terminated */
    int32_t i[4];         /* radius / border_w / zoom / angle / width */
    uint32_t argb3;       /* RECT border color */
} dl_cmd;

typedef struct {
    uint32_t hash;        /* content hash of raw bytes (FNV-1a) */
    dl_cmd *cmds;
    uint16_t cmd_count;
    bool has_transform;
    lv_matrix_t transform;
} compiled_dl;

#define DL_CACHE_CAP 32
static compiled_dl *g_cache[DL_CACHE_CAP];   /* keyed by java node id slot */

/* per-node attachment: node id -> compiled dl (linear, tiny) */
typedef struct { uint32_t node_id; compiled_dl *dl; } node_dl;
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
        free(dl->cmds[i].text);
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
    lv_matrix_identity(&dl->transform);

    lv_vector_path_t *path = NULL;
    for (uint16_t i = 0; i < n; i++) {
        dl_cmd *cmd = &dl->cmds[dl->cmd_count];
        cmd->op = c_u8(&c);
        switch (cmd->op) {
            case LVJB_DL_PATH_BEGIN:
                cmd->b0 = c_u8(&c);
                path = lv_vector_path_create((lv_vector_path_quality_t)cmd->b0);
                cmd->path = path;
                break;
            case LVJB_DL_MOVE_TO:
                cmd->f[0] = c_f32(&c); cmd->f[1] = c_f32(&c);
                if (path) { lv_fpoint_t p = { cmd->f[0], cmd->f[1] }; lv_vector_path_move_to(path, &p); }
                break;
            case LVJB_DL_LINE_TO:
                cmd->f[0] = c_f32(&c); cmd->f[1] = c_f32(&c);
                if (path) { lv_fpoint_t p = { cmd->f[0], cmd->f[1] }; lv_vector_path_line_to(path, &p); }
                break;
            case LVJB_DL_QUAD_TO:
                for (int k = 0; k < 4; k++) cmd->f[k] = c_f32(&c);
                if (path) {
                    lv_fpoint_t p1 = { cmd->f[0], cmd->f[1] }, p2 = { cmd->f[2], cmd->f[3] };
                    lv_vector_path_quad_to(path, &p1, &p2);
                }
                break;
            case LVJB_DL_CUBIC_TO:
                for (int k = 0; k < 6; k++) cmd->f[k] = c_f32(&c);
                if (path) {
                    lv_fpoint_t p1 = { cmd->f[0], cmd->f[1] }, p2 = { cmd->f[2], cmd->f[3] },
                                p3 = { cmd->f[4], cmd->f[5] };
                    lv_vector_path_cubic_to(path, &p1, &p2, &p3);
                }
                break;
            case LVJB_DL_CLOSE:
                if (path) lv_vector_path_close(path);
                path = NULL;
                break;
            case LVJB_DL_FILL:
                cmd->argb = c_u32(&c);
                break;
            case LVJB_DL_STROKE:
                cmd->f[0] = c_f32(&c); cmd->argb = c_u32(&c);
                cmd->b0 = c_u8(&c); cmd->b1 = c_u8(&c);
                break;
            case LVJB_DL_TRANSFORM:
                for (int k = 0; k < 6; k++) cmd->f[k] = c_f32(&c);
                /* affine a b c d e f -> lv_matrix (row-major 3x3) */
                dl->transform.m[0][0] = cmd->f[0]; dl->transform.m[0][1] = cmd->f[2]; dl->transform.m[0][2] = cmd->f[4];
                dl->transform.m[1][0] = cmd->f[1]; dl->transform.m[1][1] = cmd->f[3]; dl->transform.m[1][2] = cmd->f[5];
                dl->has_transform = true;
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
            default:
                c.bad = true;
                break;
        }
        if (c.bad) { compiled_free(dl); return NULL; }
        dl->cmd_count++;
    }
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
    if (slot->dl && slot->dl->hash == hash) return;   /* unchanged: skip */
    compiled_dl *dl = compile(bytes, len);
    if (!dl) { fprintf(stderr, "lvjb: node %u: bad display list\n", node_id); return; }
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
    if (!slot->dl) {
        /* transform without geometry: create empty compiled holder */
        slot->dl = calloc(1, sizeof(compiled_dl));
        if (!slot->dl) return;
        lv_matrix_identity(&slot->dl->transform);
    }
    cur c = { bytes, bytes + len, false };
    float f[6];
    for (int k = 0; k < 6; k++) f[k] = c_f32(&c);
    slot->dl->transform.m[0][0] = f[0]; slot->dl->transform.m[0][1] = f[2]; slot->dl->transform.m[0][2] = f[4];
    slot->dl->transform.m[1][0] = f[1]; slot->dl->transform.m[1][1] = f[3]; slot->dl->transform.m[1][2] = f[5];
    slot->dl->has_transform = true;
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
            const lv_font_t *font = lvjb_style_font(cmd->b0);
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
            dsc.src = cmd->text;           /* fs path; LVGL decoder resolves ('A:'/'J:') */
            dsc.scale_x = dsc.scale_y = cmd->i[0] > 0 ? cmd->i[0] : 256;
            dsc.rotation = cmd->i[1];
            dsc.opa = LV_OPA_COVER;
            int32_t x = ox + (int32_t)cmd->f[0];
            int32_t y = oy + (int32_t)cmd->f[1];
            lv_image_header_t hdr;
            if (lv_image_decoder_get_info(cmd->text, &hdr) != LV_RESULT_OK) break;
            int32_t w = (int32_t)hdr.w * dsc.scale_x / 256;
            int32_t h = (int32_t)hdr.h * dsc.scale_y / 256;
            if (w < 1) w = 1;
            if (h < 1) h = 1;
            dsc.pivot.x = hdr.w / 2;
            dsc.pivot.y = hdr.h / 2;
            lv_area_t a = { x, y, x + w - 1, y + h - 1 };
            lv_draw_image(layer, &dsc, &a);
            break;
        }
        default:
            break;
    }
}

void lvjb_vector_draw(lv_obj_t *obj, lv_layer_t *layer)
{
    uint32_t node_id = lvjb_registry_id_of(obj);
    node_dl *slot = node_slot(node_id, false);
    if (!slot || !slot->dl || slot->dl->cmd_count == 0) return;
    compiled_dl *dl = slot->dl;

    lv_draw_vector_dsc_t *dsc = lv_draw_vector_dsc_create(layer);
    if (!dsc) return;
    /* NOTE: no base.obj assignment — public API only. Consequence: vector
     * tasks don't emit DRAW_TASK_ADDED to this obj (LVGL gates the event
     * on base.obj). Rendering is unaffected. */

    /* object-local coordinates: translate to the object's content origin */
    lv_matrix_t base;
    lv_matrix_identity(&base);
    lv_area_t coords;
    lv_obj_get_coords(obj, &coords);
    lv_matrix_translate(&base, (float)coords.x1, (float)coords.y1);
    if (dl->has_transform) {
        lv_matrix_t combined = base;
        /* combine: base * dl (translate then user affine) */
        combined.m[0][2] += base.m[0][0] * dl->transform.m[0][2] + base.m[0][1] * dl->transform.m[1][2];
        combined.m[1][2] += base.m[1][0] * dl->transform.m[0][2] + base.m[1][1] * dl->transform.m[1][2];
        combined.m[0][0] = base.m[0][0] * dl->transform.m[0][0] + base.m[0][1] * dl->transform.m[1][0];
        combined.m[0][1] = base.m[0][0] * dl->transform.m[0][1] + base.m[0][1] * dl->transform.m[1][1];
        combined.m[1][0] = base.m[1][0] * dl->transform.m[0][0] + base.m[1][1] * dl->transform.m[1][0];
        combined.m[1][1] = base.m[1][0] * dl->transform.m[0][1] + base.m[1][1] * dl->transform.m[1][1];
        lv_draw_vector_dsc_set_transform(dsc, &combined);
    } else {
        lv_draw_vector_dsc_set_transform(dsc, &base);
    }

    lv_vector_path_t *path = NULL;
    bool have_fill = false, have_stroke = false;
    for (uint16_t i = 0; i < dl->cmd_count; i++) {
        dl_cmd *cmd = &dl->cmds[i];
        switch (cmd->op) {
            case LVJB_DL_PATH_BEGIN:
                path = cmd->path;
                have_fill = have_stroke = false;
                break;
            case LVJB_DL_FILL:
                lv_draw_vector_dsc_set_fill_color32(dsc, argb32(cmd->argb));
                lv_draw_vector_dsc_set_fill_opa(dsc, (cmd->argb >> 24) & 0xFF);
                have_fill = true;
                /* flush with the fill active: CLOSE resets style state and
                 * may precede FILL in the stream (DisplayList builder emits
                 * close-then-fill); add_path copies the path so a later
                 * STROKE can flush it again with its own style */
                if (path) lv_draw_vector_dsc_add_path(dsc, path);
                break;
            case LVJB_DL_STROKE:
                lv_draw_vector_dsc_set_stroke_color32(dsc, argb32(cmd->argb));
                lv_draw_vector_dsc_set_stroke_opa(dsc, (cmd->argb >> 24) & 0xFF);
                lv_draw_vector_dsc_set_stroke_width(dsc, cmd->f[0]);
                lv_draw_vector_dsc_set_stroke_cap(dsc, (lv_vector_stroke_cap_t)cmd->b0);
                lv_draw_vector_dsc_set_stroke_join(dsc, (lv_vector_stroke_join_t)cmd->b1);
                have_stroke = true;
                if (path) {
                    if (!have_fill) lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_TRANSP);
                    lv_draw_vector_dsc_add_path(dsc, path);
                }
                break;
            case LVJB_DL_CLOSE:
                /* flush if styles were set BEFORE close (raw streams);
                 * keep the path pointer: the Java builder emits
                 * close-then-fill/stroke, flushed by those ops above */
                if (path && (have_fill || have_stroke)) {
                    if (!have_fill) lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_TRANSP);
                    if (!have_stroke) lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_TRANSP);
                    lv_draw_vector_dsc_add_path(dsc, path);
                    have_fill = have_stroke = false;
                }
                break;
            case LVJB_DL_RECT:
            case LVJB_DL_ARC:
            case LVJB_DL_LINE:
            case LVJB_DL_TEXT:
            case LVJB_DL_IMAGE:
                /* D1 native family: independent draw tasks, absolute
                 * object-local placement (no vector transform) */
                native_draw(cmd, layer, obj, coords.x1, coords.y1);
                break;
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

#else /* !LV_USE_VECTOR_GRAPHIC */

void lvjb_vector_set_display_list(uint32_t n, const uint8_t *b, uint32_t l) { (void)n; (void)b; (void)l; }
void lvjb_vector_set_transform(uint32_t n, const uint8_t *b, uint32_t l) { (void)n; (void)b; (void)l; }
void lvjb_vector_forget(uint32_t n) { (void)n; }
bool lvjb_vector_has(uint32_t n) { (void)n; return false; }
void lvjb_vector_draw(lv_obj_t *o, lv_layer_t *l) { (void)o; (void)l; }

#endif