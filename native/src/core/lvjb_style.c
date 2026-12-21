/**
 * @file lvjb_style.c
 * @brief M4c style + layout descriptor decoding (BLOB props 24..31).
 *
 * Java sends immutable descriptor blobs; this file maps them onto LVGL
 * local style properties with part/state selectors, and onto flex/grid
 * layout calls. Binding PART/STATE/STYLE spaces are stable across LVGL
 * upgrades (mirrors StyleDescriptor.java / Layout.java byte-for-byte).
 *
 * Grid track arrays must OUTLIVE the call (LVGL keeps the pointer in a
 * style property), so they are heap-owned per node and freed via
 * lvjb_layout_forget() from the registry remove hook.
 */
#include "lvjb/lvjb_style.h"
#include "lvjb/lvjb_registry.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

/* --- LE cursor ------------------------------------------------------------ */

typedef struct { const uint8_t *p, *end; bool bad; } scur;

static uint8_t s_u8(scur *c)
{
    if (c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}
static uint16_t s_u16(scur *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | c->p[1] << 8); c->p += 2; return v;
}
static uint32_t s_u32(scur *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v = (uint32_t)c->p[0] | (uint32_t)c->p[1] << 8
               | (uint32_t)c->p[2] << 16 | (uint32_t)c->p[3] << 24;
    c->p += 4; return v;
}

static lv_color_t s_color(uint32_t argb)
{
    return lv_color_make((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
}

/* --- binding selector space -> LVGL --------------------------------------- */

lv_style_selector_t lvjb_style_selector(uint32_t sel)
{
    static const lv_part_t parts[] = {
        LV_PART_MAIN, LV_PART_INDICATOR, LV_PART_KNOB,
        LV_PART_ITEMS, LV_PART_SCROLLBAR, LV_PART_SELECTED,
    };
    uint8_t part = (uint8_t)(sel & 0xFF);
    uint8_t st = (uint8_t)(sel >> 8);
    if (part > 5) return LV_PART_MAIN;
    lv_style_selector_t out = parts[part];
    if (st & 1)   out |= LV_STATE_CHECKED;
    if (st & 2)   out |= LV_STATE_FOCUSED;
    if (st & 4)   out |= LV_STATE_FOCUS_KEY;
    if (st & 8)   out |= LV_STATE_PRESSED;
    if (st & 16)  out |= LV_STATE_DISABLED;
    if (st & 32)  out |= LV_STATE_HOVERED;
    if (st & 64)  out |= LV_STATE_EDITED;
    if (st & 128) out |= LV_STATE_USER_1;
    return out;
}

static lv_style_selector_t s_selector(uint32_t sel)
{
    return lvjb_style_selector(sel);
}

/* --- BG_GRAD (12B) ---------------------------------------------------------- */

bool lvjb_style_bg_grad(lv_obj_t *obj, const uint8_t *b, uint32_t len)
{
    if (len != 12) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t dir = s_u8(&c);
    s_u16(&c);
    uint32_t main_argb = s_u32(&c);
    uint32_t grad_argb = s_u32(&c);
    if (c.bad || ver != 1 || dir > 2) return false;
    lv_obj_set_style_bg_color(obj, s_color(main_argb), LV_PART_MAIN);
    lv_obj_set_style_bg_opa(obj, (lv_opa_t)(main_argb >> 24), LV_PART_MAIN);
    lv_obj_set_style_bg_grad_color(obj, s_color(grad_argb), LV_PART_MAIN);
    lv_obj_set_style_bg_grad_dir(obj, (lv_grad_dir_t)dir, LV_PART_MAIN);
    lv_obj_set_style_bg_main_stop(obj, 0, LV_PART_MAIN);
    lv_obj_set_style_bg_grad_stop(obj, 255, LV_PART_MAIN);
    return true;
}

/* --- SHADOW (20B) ----------------------------------------------------------- */

bool lvjb_style_shadow(lv_obj_t *obj, const uint8_t *b, uint32_t len)
{
    if (len != 24) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t opa = s_u8(&c);
    s_u16(&c);
    int32_t w = (int32_t)s_u32(&c);
    int32_t ox = (int32_t)s_u32(&c);
    int32_t oy = (int32_t)s_u32(&c);
    int32_t spread = (int32_t)s_u32(&c);
    uint32_t argb = s_u32(&c);
    if (c.bad || ver != 1) return false;
    lv_obj_set_style_shadow_width(obj, w, LV_PART_MAIN);
    lv_obj_set_style_shadow_offset_x(obj, ox, LV_PART_MAIN);
    lv_obj_set_style_shadow_offset_y(obj, oy, LV_PART_MAIN);
    lv_obj_set_style_shadow_spread(obj, spread, LV_PART_MAIN);
    lv_obj_set_style_shadow_color(obj, s_color(argb), LV_PART_MAIN);
    lv_obj_set_style_shadow_opa(obj, (lv_opa_t)opa, LV_PART_MAIN);
    return true;
}

/* --- TEXT_STYLE (12B) -------------------------------------------------------- */

const lv_font_t *lvjb_style_font(uint8_t size)
{
    switch (size) {
#if LV_FONT_MONTSERRAT_12
        case 12: return &lv_font_montserrat_12;
#endif
#if LV_FONT_MONTSERRAT_14
        case 14: return &lv_font_montserrat_14;
#endif
#if LV_FONT_MONTSERRAT_16
        case 16: return &lv_font_montserrat_16;
#endif
#if LV_FONT_MONTSERRAT_18
        case 18: return &lv_font_montserrat_18;
#endif
#if LV_FONT_MONTSERRAT_20
        case 20: return &lv_font_montserrat_20;
#endif
#if LV_FONT_MONTSERRAT_24
        case 24: return &lv_font_montserrat_24;
#endif
#if LV_FONT_MONTSERRAT_28
        case 28: return &lv_font_montserrat_28;
#endif
        default: return NULL;
    }
}

bool lvjb_style_text(lv_obj_t *obj, const uint8_t *b, uint32_t len)
{
    if (len != 12) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t font = s_u8(&c);
    uint8_t align = s_u8(&c);
    s_u8(&c);
    int32_t letter = (int32_t)s_u32(&c);
    int32_t line = (int32_t)s_u32(&c);
    if (c.bad || ver != 1) return false;
    const lv_font_t *f = lvjb_style_font(font);
    if (!f) return false;
    lv_obj_set_style_text_font(obj, f, LV_PART_MAIN);
    lv_obj_set_style_text_align(obj, (lv_text_align_t)align, LV_PART_MAIN);
    lv_obj_set_style_text_letter_space(obj, letter, LV_PART_MAIN);
    lv_obj_set_style_text_line_space(obj, line, LV_PART_MAIN);
    return true;
}

/* --- STYLE_EXT --------------------------------------------------------------- */

/* binding STYLE_* id -> (LVGL prop, is_color). Mirrors StyleDescriptor.java. */
static bool s_ext_prop(uint8_t id, lv_style_prop_t *prop, bool *is_color)
{
    *is_color = false;
    switch (id) {
        case 1:  *prop = LV_STYLE_BG_COLOR;     *is_color = true; return true;
        case 2:  *prop = LV_STYLE_BG_OPA;       return true;
        case 3:  *prop = LV_STYLE_TEXT_COLOR;   *is_color = true; return true;
        case 4:  *prop = LV_STYLE_RADIUS;       return true;
        case 5:  *prop = LV_STYLE_BORDER_WIDTH; return true;
        case 6:  *prop = LV_STYLE_BORDER_COLOR; *is_color = true; return true;
        case 7:  *prop = LV_STYLE_BORDER_OPA;   return true;
        case 8:  *prop = LV_STYLE_PAD_TOP;      return true; /* PAD_ALL: fan out in caller */
        case 9:  *prop = LV_STYLE_OPA;          return true;
        case 10: *prop = LV_STYLE_PAD_TOP;      return true;
        case 11: *prop = LV_STYLE_PAD_BOTTOM;   return true;
        case 12: *prop = LV_STYLE_PAD_LEFT;     return true;
        case 13: *prop = LV_STYLE_PAD_RIGHT;    return true;
        case 14: *prop = LV_STYLE_PAD_ROW;      return true;
        case 15: *prop = LV_STYLE_PAD_COLUMN;   return true;
        /* W5 (append-only): widgets-demo parity */
        case 16: *prop = LV_STYLE_ARC_WIDTH;    return true;
        case 17: *prop = LV_STYLE_ARC_COLOR;    *is_color = true; return true;
        case 18: *prop = LV_STYLE_ARC_OPA;      return true;
        case 19: *prop = LV_STYLE_ARC_ROUNDED;  return true;
        case 20: *prop = LV_STYLE_TEXT_OPA;     return true;
        case 21: *prop = LV_STYLE_MARGIN_TOP;   return true; /* MARGIN_ALL: fan out */
        case 22: *prop = LV_STYLE_LENGTH;       return true;
        case 23: *prop = LV_STYLE_MAX_HEIGHT;   return true;
        case 24: *prop = LV_STYLE_LINE_WIDTH;   return true;
        case 25: *prop = LV_STYLE_LINE_COLOR;   *is_color = true; return true;
        /* W5c (append-only): bg gradient per selector (chart area fill etc.) */
        case 26: *prop = LV_STYLE_BG_GRAD_COLOR; *is_color = true; return true;
        case 27: *prop = LV_STYLE_BG_GRAD_DIR;  return true;
        case 28: *prop = LV_STYLE_BG_MAIN_STOP; return true;
        case 29: *prop = LV_STYLE_BG_GRAD_STOP; return true;
        default: return false;
    }
}

bool lvjb_style_ext(lv_obj_t *obj, const uint8_t *b, uint32_t len)
{
    if (len < 3) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint16_t n = s_u16(&c);
    if (c.bad || ver != 1) return false;
    for (uint16_t i = 0; i < n; i++) {
        /* read sequentially: C argument evaluation order is unspecified,
         * so NEVER put multiple cursor reads in one declaration/expression */
        uint32_t sel = s_u32(&c);
        uint8_t id = s_u8(&c);
        uint8_t vt = s_u8(&c);
        uint32_t val = s_u32(&c);
        if (c.bad) return false;
        lv_style_prop_t prop; bool is_color;
        if (!s_ext_prop(id, &prop, &is_color)) {
            fprintf(stderr, "lvjb: STYLE_EXT unknown style id %u\n", id);
            continue;
        }
        lv_style_value_t v;
        if (is_color && vt == 2) v.color = s_color(val);
        else if (!is_color && vt == 1) v.num = (int32_t)val;
        else { fprintf(stderr, "lvjb: STYLE_EXT type mismatch id %u\n", id); continue; }
        lv_style_selector_t selector = s_selector(sel);
        if (id == 8) {
            /* PAD_ALL: LVGL has no aggregate prop; fan out to the 4 sides */
            lv_obj_set_local_style_prop(obj, LV_STYLE_PAD_TOP, v, selector);
            lv_obj_set_local_style_prop(obj, LV_STYLE_PAD_BOTTOM, v, selector);
            lv_obj_set_local_style_prop(obj, LV_STYLE_PAD_LEFT, v, selector);
            lv_obj_set_local_style_prop(obj, LV_STYLE_PAD_RIGHT, v, selector);
        } else if (id == 21) {
            /* MARGIN_ALL (W5): same fan-out pattern */
            lv_obj_set_local_style_prop(obj, LV_STYLE_MARGIN_TOP, v, selector);
            lv_obj_set_local_style_prop(obj, LV_STYLE_MARGIN_BOTTOM, v, selector);
            lv_obj_set_local_style_prop(obj, LV_STYLE_MARGIN_LEFT, v, selector);
            lv_obj_set_local_style_prop(obj, LV_STYLE_MARGIN_RIGHT, v, selector);
        } else {
            lv_obj_set_local_style_prop(obj, prop, v, selector);
        }
    }
    return true;
}

/* --- FLEX --------------------------------------------------------------------- */

bool lvjb_layout_flex(lv_obj_t *obj, const uint8_t *b, uint32_t len)
{
    /* 6 header bytes + pad_row i32 + pad_column i32 = 14 */
    if (len != 14) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t flow = s_u8(&c);
    uint8_t main = s_u8(&c);
    uint8_t cross = s_u8(&c);
    uint8_t track = s_u8(&c);
    s_u8(&c);
    int32_t pad_row = (int32_t)s_u32(&c);
    int32_t pad_col = (int32_t)s_u32(&c);
    if (c.bad || ver != 1) return false;
    if (flow == 0xFF) {
        lv_obj_set_style_layout(obj, LV_LAYOUT_NONE, LV_PART_MAIN);
        return true;
    }
    lv_obj_set_flex_flow(obj, (lv_flex_flow_t)flow);
    lv_obj_set_flex_align(obj, (lv_flex_align_t)main,
                          (lv_flex_align_t)cross, (lv_flex_align_t)track);
    lv_obj_set_style_pad_row(obj, pad_row, LV_PART_MAIN);
    lv_obj_set_style_pad_column(obj, pad_col, LV_PART_MAIN);
    return true;
}

bool lvjb_layout_flex_item(lv_obj_t *obj, const uint8_t *b, uint32_t len)
{
    /* v1 (4B): ver|grow|pad16.  v2 (4B): ver=2|grow|new_track u8|pad u8 —
     * new_track forces this item onto a fresh flex track (wrap parents). */
    if (len != 4) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t grow = s_u8(&c);
    uint8_t extra = s_u8(&c);
    s_u8(&c);
    if (c.bad || ver < 1 || ver > 2) return false;
    /* style setters, NOT lv_obj_set_flex_grow: the convenience wrapper's
     * LV_CHECK_OBJ can silently no-op; local style props always apply. */
    lv_obj_set_style_flex_grow(obj, grow, LV_PART_MAIN);
    if (ver == 2) lv_obj_set_flex_in_new_track(obj, extra != 0);
    lv_obj_t *parent = lv_obj_get_parent(obj);
    if (parent) lv_obj_mark_layout_as_dirty(parent);
    return true;
}

/* --- GRID (heap-owned track arrays) -------------------------------------------- */

typedef struct {
    uint32_t node_id;
    int32_t *cols;
    int32_t *rows;
} grid_tracks;

#define GRID_CAP 32
static grid_tracks g_grids[GRID_CAP];

static grid_tracks *grid_slot(uint32_t node_id, bool alloc)
{
    grid_tracks *free_slot = NULL;
    for (int i = 0; i < GRID_CAP; i++) {
        if (g_grids[i].node_id == node_id) return &g_grids[i];
        if (!free_slot && g_grids[i].node_id == 0) free_slot = &g_grids[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

void lvjb_layout_forget(uint32_t node_id)
{
    grid_tracks *g = grid_slot(node_id, false);
    if (!g) return;
    free(g->cols); free(g->rows);
    g->cols = g->rows = NULL;
    g->node_id = 0;
}

bool lvjb_layout_grid(lv_obj_t *obj, uint32_t node_id, const uint8_t *b, uint32_t len)
{
    if (len < 4) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t nc = s_u8(&c);
    uint8_t nr = s_u8(&c);
    s_u8(&c);
    if (c.bad || ver < 1 || ver > 2) return false;
    /* v2: nc==0 / nr==0 means NULL tracks — SUBGRID: inherit the parent's
     * grid sliced at this obj's grid cell (LVGL NULL,NULL semantics). */
    if (ver == 1 && (nc == 0 || nr == 0)) return false;
    if (len != (uint32_t)(4 + 4 * (nc + nr))) return false;

    grid_tracks *g = grid_slot(node_id, true);
    if (!g) { fprintf(stderr, "lvjb: grid cache full\n"); return false; }
    /* +1 each for LV_GRID_TEMPLATE_LAST sentinel; NULL when count 0 */
    int32_t *cols = nc ? malloc((size_t)(nc + 1) * sizeof(int32_t)) : NULL;
    int32_t *rows = nr ? malloc((size_t)(nr + 1) * sizeof(int32_t)) : NULL;
    if ((nc && !cols) || (nr && !rows)) { free(cols); free(rows); return false; }
    for (uint8_t i = 0; i < nc; i++) cols[i] = (int32_t)s_u32(&c);
    for (uint8_t i = 0; i < nr; i++) rows[i] = (int32_t)s_u32(&c);
    if (c.bad) { free(cols); free(rows); return false; }
    if (cols) cols[nc] = LV_GRID_TEMPLATE_LAST;
    if (rows) rows[nr] = LV_GRID_TEMPLATE_LAST;
    /* detach old arrays from styles BEFORE freeing (LVGL keeps pointers) */
    lv_obj_set_style_layout(obj, LV_LAYOUT_NONE, LV_PART_MAIN);
    free(g->cols); free(g->rows);
    g->cols = cols; g->rows = rows;
    lv_obj_set_grid_dsc_array(obj, cols, rows);
    return true;
}

bool lvjb_layout_grid_cell(lv_obj_t *obj, const uint8_t *b, uint32_t len)
{
    if (len != 8) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t cp = s_u8(&c);
    uint8_t cs = s_u8(&c);
    uint8_t rp = s_u8(&c);
    uint8_t rs = s_u8(&c);
    uint8_t ca = s_u8(&c);
    uint8_t ra = s_u8(&c);
    s_u8(&c);
    if (c.bad || ver != 1 || cs == 0 || rs == 0) return false;
    /* direct style props (lv_obj_set_grid_cell wrapper can silently no-op) */
    lv_obj_set_style_grid_cell_column_pos(obj, cp, LV_PART_MAIN);
    lv_obj_set_style_grid_cell_column_span(obj, cs, LV_PART_MAIN);
    lv_obj_set_style_grid_cell_row_pos(obj, rp, LV_PART_MAIN);
    lv_obj_set_style_grid_cell_row_span(obj, rs, LV_PART_MAIN);
    lv_obj_set_style_grid_cell_x_align(obj, (lv_grid_align_t)ca, LV_PART_MAIN);
    lv_obj_set_style_grid_cell_y_align(obj, (lv_grid_align_t)ra, LV_PART_MAIN);
    lv_obj_t *parent = lv_obj_get_parent(obj);
    if (parent) lv_obj_mark_layout_as_dirty(parent);
    return true;
}
