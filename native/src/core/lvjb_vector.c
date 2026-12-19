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
    for (uint16_t i = 0; i < dl->cmd_count; i++)
        if (dl->cmds[i].path) lv_vector_path_delete(dl->cmds[i].path);
    free(dl->cmds);
    free(dl);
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

void lvjb_vector_draw(lv_obj_t *obj, lv_layer_t *layer)
{
    uint32_t node_id = lvjb_registry_id_of(obj);
    node_dl *slot = node_slot(node_id, false);
    if (!slot || !slot->dl || slot->dl->cmd_count == 0) return;
    compiled_dl *dl = slot->dl;

    lv_draw_vector_dsc_t *dsc = lv_draw_vector_dsc_create(layer);
    if (!dsc) return;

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
                break;
            case LVJB_DL_STROKE:
                lv_draw_vector_dsc_set_stroke_color32(dsc, argb32(cmd->argb));
                lv_draw_vector_dsc_set_stroke_opa(dsc, (cmd->argb >> 24) & 0xFF);
                lv_draw_vector_dsc_set_stroke_width(dsc, cmd->f[0]);
                lv_draw_vector_dsc_set_stroke_cap(dsc, (lv_vector_stroke_cap_t)cmd->b0);
                lv_draw_vector_dsc_set_stroke_join(dsc, (lv_vector_stroke_join_t)cmd->b1);
                have_stroke = true;
                break;
            case LVJB_DL_CLOSE:
                /* flush the finished path with current fill/stroke state */
                if (path && (have_fill || have_stroke)) {
                    if (!have_fill) lv_draw_vector_dsc_set_fill_opa(dsc, LV_OPA_TRANSP);
                    if (!have_stroke) lv_draw_vector_dsc_set_stroke_opa(dsc, LV_OPA_TRANSP);
                    lv_draw_vector_dsc_add_path(dsc, path);
                }
                path = NULL;
                break;
            default:
                break; /* geometry already baked into path at compile time */
        }
    }
    lv_draw_vector_dsc_delete(dsc);
}

#else /* !LV_USE_VECTOR_GRAPHIC */

void lvjb_vector_set_display_list(uint32_t n, const uint8_t *b, uint32_t l) { (void)n; (void)b; (void)l; }
void lvjb_vector_set_transform(uint32_t n, const uint8_t *b, uint32_t l) { (void)n; (void)b; (void)l; }
void lvjb_vector_forget(uint32_t n) { (void)n; }
bool lvjb_vector_has(uint32_t n) { (void)n; return false; }
void lvjb_vector_draw(lv_obj_t *o, lv_layer_t *l) { (void)o; (void)l; }

#endif