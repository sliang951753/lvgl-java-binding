/**
 * @file lvjb_core.c
 * @brief Wire v1 batch decoder + applier. Java owns state; this file only
 *        translates declarative ops into LVGL calls on the render thread.
 *
 * Decoder is strictly bounds-checked: a malformed/truncated batch stops at
 * the first bad op and returns a negative error (docs/design.md §7.2).
 */
#include "lvjb/lvjb_port.h"
#include "lvjb/lvjb_core.h"
#include <stdlib.h>
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_focus.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_widget.h"
#include "lvjb/lvjb_events.h"
#include "lvjb/lvjb_vector.h"
#include "lvjb/lvjb_style.h"
#include "lvjb/lvjb_style_sheet.h"
#include "lvjb/lvjb_fonts.h"
#include "lvjb/lvjb_media.h"
#include "lvjb/lvjb_forms.h"
#include "lvjb/lvjb_nav.h"
#include "lvjb/lvjb_display.h"
#include "lvjb/lvjb_assets.h"
#include "lvjb/lvjb_media2.h"
#include "lvjb/lvjb_canvas.h"
#include "lvjb/lvjb_anim.h"
#include "lvjb/lvjb_bridge.h"

#include <stdio.h>
#include <string.h>

static void queue_align_to(uint32_t node_id, uint32_t anchor_id,
                           uint8_t align, uint8_t clamp,
                           int32_t ofs_x, int32_t ofs_y);

/* --- Plan Item 5: per-object OS hover cursor shape ----------------------- */
#define CURSOR_SLOT_CAP 256
typedef struct { lv_obj_t *obj; int shape; bool hooked; } cursor_slot;
static cursor_slot g_cursor_slots[CURSOR_SLOT_CAP];

static cursor_slot *cursor_find(lv_obj_t *obj, bool alloc)
{
    cursor_slot *free_slot = NULL;
    for (int i = 0; i < CURSOR_SLOT_CAP; i++) {
        if (g_cursor_slots[i].obj == obj) return &g_cursor_slots[i];
        if (!free_slot && !g_cursor_slots[i].obj) free_slot = &g_cursor_slots[i];
    }
    if (alloc && free_slot) {
        free_slot->obj = obj;
        free_slot->shape = 0;
        free_slot->hooked = false;
        return free_slot;
    }
    return NULL;
}

static void cursor_hover_cb(lv_event_t *e)
{
    lv_event_code_t code = lv_event_get_code(e);
    lv_obj_t *obj = lv_event_get_current_target(e);
    cursor_slot *s = cursor_find(obj, false);
    if (!s) return;
    if (code == LV_EVENT_HOVER_OVER) {
        lvjb_port_set_cursor(s->shape);
    } else if (code == LV_EVENT_HOVER_LEAVE) {
        lvjb_port_set_cursor(0);
    } else if (code == LV_EVENT_DELETE) {
        s->obj = NULL; s->shape = 0; s->hooked = false;
    }
}

static void cursor_shape_set(lv_obj_t *obj, int32_t shape)
{
    cursor_slot *s = cursor_find(obj, shape != 0);
    if (!s) return;
    s->shape = (int)shape;
    if (!s->hooked) {
        lv_obj_add_event_cb(obj, cursor_hover_cb, LV_EVENT_ALL, NULL);
        s->hooked = true;
    }
}

/* --- little-endian cursor ------------------------------------------------ */

typedef struct {
    const uint8_t *p;
    const uint8_t *end;
    bool bad;
} cursor;

static uint8_t rd_u8(cursor *c)
{
    if (c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}

static uint16_t rd_u16(cursor *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | (c->p[1] << 8));
    c->p += 2;
    return v;
}

static uint32_t rd_u32(cursor *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v = (uint32_t)c->p[0] | ((uint32_t)c->p[1] << 8)
               | ((uint32_t)c->p[2] << 16) | ((uint32_t)c->p[3] << 24);
    c->p += 4;
    return v;
}

static const uint8_t *rd_bytes(cursor *c, uint32_t n)
{
    if (c->p + n > c->end) { c->bad = true; return NULL; }
    const uint8_t *p = c->p;
    c->p += n;
    return p;
}

/* --- generic property path (shared by all widgets) ----------------------- */

static lv_color_t argb_to_color(uint32_t argb)
{
    return lv_color_make((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
}

static bool apply_generic_prop(uint32_t id, lv_obj_t *obj, uint16_t prop, const lvjb_value_view *v)
{
    switch (prop) {
        case LVJB_PROP_X:            lv_obj_set_x(obj, v->i32); return true;
        case LVJB_PROP_Y:            lv_obj_set_y(obj, v->i32); return true;
        case LVJB_PROP_WIDTH:        lv_obj_set_width(obj, v->i32); return true;
        case LVJB_PROP_HEIGHT:       lv_obj_set_height(obj, v->i32); return true;
        case LVJB_PROP_ALIGN:        lv_obj_set_align(obj, (lv_align_t)v->i32); return true;
        case LVJB_PROP_BG_COLOR:
            lv_obj_set_style_bg_color(obj, argb_to_color((uint32_t)v->i32), LV_PART_MAIN);
            lv_obj_set_style_bg_opa(obj, (lv_opa_t)((uint32_t)v->i32 >> 24), LV_PART_MAIN);
            return true;
        case LVJB_PROP_TEXT_COLOR:
            lv_obj_set_style_text_color(obj, argb_to_color((uint32_t)v->i32), LV_PART_MAIN);
            return true;
        case LVJB_PROP_RADIUS:       lv_obj_set_style_radius(obj, v->i32, LV_PART_MAIN); return true;
        case LVJB_PROP_BORDER_WIDTH: lv_obj_set_style_border_width(obj, v->i32, LV_PART_MAIN); return true;
        case LVJB_PROP_BORDER_COLOR:
            lv_obj_set_style_border_color(obj, argb_to_color((uint32_t)v->i32), LV_PART_MAIN);
            return true;
        case LVJB_PROP_PAD_ALL:
            lv_obj_set_style_pad_all(obj, v->i32, LV_PART_MAIN);
            return true;
        /* D1b: clip control — LVGL clips every draw task to the layer's
         * _clip_area, which refr_obj derives from the object's coords.
         * These three props are the Java-side knobs on that derivation. */
        case LVJB_PROP_OVERFLOW_VISIBLE:
            lv_obj_set_overflow_visible(obj, v->i32 != 0);
            return true;
        case LVJB_PROP_EXT_DRAW_SIZE:
            lv_obj_set_ext_draw_size(obj, v->i32);
            return true;
        case LVJB_PROP_CLIP_CORNER:
            lv_obj_set_style_clip_corner(obj, v->i32 != 0, LV_PART_MAIN);
            return true;
        case LVJB_PROP_SCROLL_MODE:
            lv_obj_set_scroll_dir(obj, (lv_dir_t)v->i32);
            return true;
        case LVJB_PROP_SCROLLBAR_MODE:
            lv_obj_set_scrollbar_mode(obj, (lv_scrollbar_mode_t)v->i32);
            return true;
        /* D1c: partial redraw. Object-local rect -> absolute -> invalidate.
         * lv_obj_invalidate_area truncates to the obj clip automatically;
         * blurred/shadowed objs fall back to full invalidate inside LVGL. */
        case LVJB_PROP_INVALIDATE_AREA: {
            if (v->type != LVJB_VT_BLOB || v->blob_len != 16) return false;
            int32_t r[4];
            memcpy(r, v->blob, 16);
            if (r[2] <= 0 || r[3] <= 0) return false;
            lv_area_t coords;
            lv_obj_get_coords(obj, &coords);
            lv_area_t a = { coords.x1 + r[0], coords.y1 + r[1],
                            coords.x1 + r[0] + r[2] - 1,
                            coords.y1 + r[1] + r[3] - 1 };
            lv_obj_invalidate_area(obj, &a);
            return true;
        }
        case LVJB_PROP_OPA:          lv_obj_set_style_opa(obj, (lv_opa_t)v->i32, LV_PART_MAIN); return true;
        case LVJB_PROP_HIDDEN:
            if (v->i32) lv_obj_add_flag(obj, LV_OBJ_FLAG_HIDDEN);
            else lv_obj_remove_flag(obj, LV_OBJ_FLAG_HIDDEN);
            return true;
        case LVJB_PROP_DISABLED:
            if (v->i32) lv_obj_add_state(obj, LV_STATE_DISABLED);
            else lv_obj_remove_state(obj, LV_STATE_DISABLED);
            return true;
        case LVJB_PROP_CHECKED:
            if (v->i32) lv_obj_add_state(obj, LV_STATE_CHECKED);
            else lv_obj_remove_state(obj, LV_STATE_CHECKED);
            return true;
        /* W5: clickability knob (gauge arcs must not eat pointer input) */
        case LVJB_PROP_CLICKABLE:
            if (v->i32) lv_obj_add_flag(obj, LV_OBJ_FLAG_CLICKABLE);
            else lv_obj_remove_flag(obj, LV_OBJ_FLAG_CLICKABLE);
            return true;
        /* W5b: floating — out of flex/grid flow AND scroll extent. ALIGN
         * alone does NOT remove a child from layout flow (LVGL semantics);
         * overlays inside flex parents need this flag. */
        case LVJB_PROP_FLOATING:
            if (v->i32) lv_obj_add_flag(obj, LV_OBJ_FLAG_FLOATING);
            else lv_obj_remove_flag(obj, LV_OBJ_FLAG_FLOATING);
            return true;
        /* W5c: remove styles for a selector. 0xFFFF = every part/state.
         * Selector decoding is SHARED with STYLE_EXT (lvjb_style_selector):
         * low byte = binding part 0..5, high byte = binding state mask.
         * stateMask 0 keeps the W5c fan-out semantics (LV_STATE_ANY — theme
         * styles on INDICATOR|PRESSED etc. must go too); a NON-zero mask
         * clears exactly that state combination (review P2: the mask used
         * to be silently dropped). */
        case LVJB_PROP_STYLE_CLEAR: {
            uint32_t sel = (uint32_t)v->i32;
            if (sel == 0xFFFF) {
                lv_obj_remove_style(obj, NULL, LV_PART_ANY | LV_STATE_ANY);
            } else {
                lv_style_selector_t ls = lvjb_style_selector(sel);
                if ((sel >> 8) == 0)
                    ls = (ls & ~0xFFFFu) | LV_STATE_ANY;   /* keep part bits */
                lv_obj_remove_style(obj, NULL, ls);
            }
            return true;
        }
        /* W5c: scroll chaining — inner horizontal chart scroll must not
         * propagate to the tab page (default flags chain both axes). */
        case LVJB_PROP_SCROLL_CHAIN:
            if (v->i32) {
                lv_obj_add_flag(obj, LV_OBJ_FLAG_SCROLL_CHAIN_HOR);
                lv_obj_add_flag(obj, LV_OBJ_FLAG_SCROLL_CHAIN_VER);
            } else {
                lv_obj_remove_flag(obj, LV_OBJ_FLAG_SCROLL_CHAIN_HOR);
                lv_obj_remove_flag(obj, LV_OBJ_FLAG_SCROLL_CHAIN_VER);
            }
            return true;
        /* W5d: the scroll knob family, completed. SCROLLABLE is the master
         * switch (may indev scroll this obj at all); SCROLL_MODE only masks
         * directions. Sending dir 0 to "disable scrolling" leaves the flag
         * on and breaks find_scroll_obj's direction test — use THIS. */
        case LVJB_PROP_SCROLLABLE:
            lv_obj_set_scrollable(obj, v->i32 != 0);
            return true;
        case LVJB_PROP_SCROLL_ON_FOCUS:
            lv_obj_set_scroll_on_focus(obj, v->i32 != 0);
            return true;
        /* W5d: scroll command. BLOB 12B: x i32 | y i32 | flags u32.
         * flags bit0: animate; bit1: x = child node id, scroll it into view
         * (y ignored); bit2: recursive (climb ancestors). Command-shaped on
         * the Java side (Node.command) — same value re-fires. */
        case LVJB_PROP_SCROLL_TO: {
            if (v->type != LVJB_VT_BLOB || v->blob_len != 12) return false;
            int32_t x, y; uint32_t flags;
            memcpy(&x, v->blob, 4); memcpy(&y, v->blob + 4, 4);
            memcpy(&flags, v->blob + 8, 4);
            lv_anim_enable_t anim = (flags & 1u) ? LV_ANIM_ON : LV_ANIM_OFF;
            if (flags & 2u) {
                lv_obj_t *child = lvjb_registry_get((uint32_t)x);
                if (!child) return true;   /* gone: nothing to reveal */
                if (flags & 4u) lv_obj_scroll_to_view_recursive(child, anim);
                else lv_obj_scroll_to_view(child, anim);
            } else {
                lv_obj_scroll_by(obj, x, y, anim);
            }
            return true;
        }
        /* W5: calendar date pick — read the pressed date and emit it as a
         * REC_VALUE record (payload0 = y*10000+m*100+d, 0 = none). The
         * Java side triggers this from the calendar's CLICKED handler;
         * state-driven pull, no new event bit. */
        case LVJB_PROP_CAL_PICK: {
            if (!v->i32 || !lv_obj_has_class(obj, &lv_calendar_class)) return true;
            lv_calendar_date_t d;
            int32_t packed = 0;
            if (lv_calendar_get_pressed_date(obj, &d) == LV_RESULT_OK && d.year)
                packed = (int32_t)d.year * 10000 + (int32_t)d.month * 100 + d.day;
            lvjb_event_rec rec;
            memset(&rec, 0, sizeof rec);
            rec.record_type = LVJB_REC_VALUE;
            rec.event_code = LV_EVENT_VALUE_CHANGED;
            rec.node_id = id;
            rec.payload0 = packed;
            rec.timestamp_ms = lv_tick_get();
            lvjb_bridge_emit_event(&rec, false);
            return true;
        }
        case LVJB_PROP_EVENT_MASK:
            lvjb_events_sync(obj, id, (uint32_t)v->i32);
            return true;
        case LVJB_PROP_DISPLAY_LIST:
            if (v->type == LVJB_VT_BLOB)
                lvjb_vector_set_display_list(id, v->blob, v->blob_len);
            return true;
        case LVJB_PROP_TRANSFORM:
            if (v->type == LVJB_VT_BLOB)
                lvjb_vector_set_transform(id, v->blob, v->blob_len);
            return true;
        case LVJB_PROP_BG_GRAD:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_style_bg_grad(obj, v->blob, v->blob_len);
        case LVJB_PROP_SHADOW:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_style_shadow(obj, v->blob, v->blob_len);
        case LVJB_PROP_TEXT_STYLE:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_style_text(obj, v->blob, v->blob_len);
        case LVJB_PROP_STYLE_EXT:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_style_ext(obj, v->blob, v->blob_len);
        case LVJB_PROP_STYLES:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_style_sheet_bind(obj, id, v->blob, v->blob_len);
        case LVJB_PROP_FLEX:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_layout_flex(obj, v->blob, v->blob_len);
        case LVJB_PROP_FLEX_ITEM:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_layout_flex_item(obj, v->blob, v->blob_len);
        case LVJB_PROP_GRID:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_layout_grid(obj, id, v->blob, v->blob_len);
        case LVJB_PROP_GRID_CELL:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_layout_grid_cell(obj, v->blob, v->blob_len);
        case LVJB_PROP_FONT:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_fonts_apply(obj, id,
                                    v->blob, v->blob_len);
        /* Phase 1: visual offsets & widget transforms */
        case LVJB_PROP_TRANSLATE_X:
            lv_obj_set_style_translate_x(obj, v->i32, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSLATE_Y:
            lv_obj_set_style_translate_y(obj, v->i32, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_ROTATION:
            lv_obj_set_style_transform_rotation(obj, v->i32, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_SCALE_X:
            lv_obj_set_style_transform_scale_x(obj, v->i32, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_SCALE_Y:
            lv_obj_set_style_transform_scale_y(obj, v->i32, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_PIVOT_X:
            lv_obj_set_style_transform_pivot_x(obj, v->i32, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_PIVOT_Y:
            lv_obj_set_style_transform_pivot_y(obj, v->i32, LV_PART_MAIN);
            return true;
        /* Phase 3: anchored popovers & widget-local pointer coordinates */
        case LVJB_PROP_ALIGN_TO: {
            if (v->type != LVJB_VT_BLOB || v->blob_len != 16) return false;
            uint32_t anchor_id;
            uint8_t align = v->blob[4], clamp = v->blob[5];
            int32_t ofs_x, ofs_y;
            memcpy(&anchor_id, v->blob, 4);
            memcpy(&ofs_x, v->blob + 8, 4);
            memcpy(&ofs_y, v->blob + 12, 4);
            queue_align_to(id, anchor_id, align, clamp, ofs_x, ofs_y);
            return true;
        }
        case LVJB_PROP_POINTER_LOCAL:
            lvjb_events_set_local(obj, v->i32 != 0);
            return true;
        case LVJB_PROP_CURSOR_SHAPE:
            cursor_shape_set(obj, v->i32);
            return true;
        default: return false;
    }
}

/* Deferred ALIGN_TO queue: evaluated at the end of lvjb_apply_batch() after
 * all child CREATE/UPDATE ops in the same batch have run so wrap-content
 * popups (OUT_TOP_*, OUT_LEFT_BOTTOM, etc.) are measured at their final size. */
typedef struct {
    uint32_t node_id;
    uint32_t anchor_id;
    uint8_t  align;
    uint8_t  clamp;
    int32_t  ofs_x;
    int32_t  ofs_y;
} pending_align_t;

#define MAX_PENDING_ALIGN 32
static pending_align_t g_pending_align[MAX_PENDING_ALIGN];
static uint32_t        g_pending_align_count = 0;

static void apply_align_to_now(const pending_align_t *pa)
{
    lv_obj_t *obj = lvjb_registry_get(pa->node_id);
    if (!obj) return;
    lv_obj_t *anchor = pa->anchor_id == LVJB_PARENT_SCREEN
                     ? lv_screen_active() : lvjb_registry_get(pa->anchor_id);
    if (!anchor) return;
    lv_obj_update_layout(anchor);
    lv_obj_update_layout(obj);
    lv_obj_align_to(obj, anchor, (lv_align_t)pa->align, pa->ofs_x, pa->ofs_y);
    /* lv_obj_align_to only sets style_align + pos (it marks layout dirty but does not
     * recompute obj->coords). Commit the new position with an explicit layout pass —
     * otherwise the coords stay stale and the popup renders at the container origin
     * instead of beside its anchor. The clamp path below also updates layout, but only
     * when clamp != 0; this unconditional pass covers clamp == 0 popups too (lesson 134). */
    lv_obj_update_layout(obj);
    if (pa->clamp) {
        lv_obj_update_layout(obj);
        lv_display_t *disp = lv_display_get_default();
        int32_t sw = disp ? lv_display_get_horizontal_resolution(disp) : 0;
        int32_t sh = disp ? lv_display_get_vertical_resolution(disp) : 0;
        lv_area_t coords;
        lv_obj_get_coords(obj, &coords);
        int32_t dx = 0, dy = 0;
        if (sw > 0) {
            if (coords.x2 > sw - 6) dx = (sw - 6) - coords.x2;
            if (coords.x1 + dx < 6) dx = 6 - coords.x1;
        }
        if (sh > 0) {
            if (coords.y2 > sh - 6) dy = (sh - 6) - coords.y2;
            if (coords.y1 + dy < 6) dy = 6 - coords.y1;
        }
        if (dx || dy)
            lv_obj_set_pos(obj, lv_obj_get_x(obj) + dx, lv_obj_get_y(obj) + dy);
    }
}

static void queue_align_to(uint32_t node_id, uint32_t anchor_id,
                           uint8_t align, uint8_t clamp,
                           int32_t ofs_x, int32_t ofs_y)
{
    pending_align_t entry = { node_id, anchor_id, align, clamp, ofs_x, ofs_y };
    for (uint32_t i = 0; i < g_pending_align_count; i++) {
        if (g_pending_align[i].node_id == node_id) {
            g_pending_align[i] = entry;
            return;
        }
    }
    if (g_pending_align_count < MAX_PENDING_ALIGN) {
        g_pending_align[g_pending_align_count++] = entry;
    } else {
        apply_align_to_now(&entry);
    }
}

static void flush_pending_align(void)
{
    for (uint32_t i = 0; i < g_pending_align_count; i++) {
        apply_align_to_now(&g_pending_align[i]);
    }
    g_pending_align_count = 0;
}

/* --- value decoding ------------------------------------------------------- */

static bool rd_value(cursor *c, lvjb_value_view *v)
{
    v->type = rd_u8(c);
    switch (v->type) {
        case LVJB_VT_I32:
        case LVJB_VT_U32:
            v->i32 = (int32_t)rd_u32(c);
            return !c->bad;
        case LVJB_VT_F32: {
            uint32_t bits = rd_u32(c);
            memcpy(&v->f32, &bits, 4);
            return !c->bad;
        }
        case LVJB_VT_STR: {
            uint16_t n = rd_u16(c);
            v->str = (const char *)rd_bytes(c, n);
            v->str_len = n;
            return !c->bad;
        }
        case LVJB_VT_BLOB: {
            uint32_t n = rd_u32(c);
            v->blob = rd_bytes(c, n);
            v->blob_len = n;
            return !c->bad;
        }
        case LVJB_VT_UNSET:
            return !c->bad;
        default:
            c->bad = true;
            return false;
    }
}

static bool unset_generic_prop(uint32_t id, lv_obj_t *obj, uint16_t prop)
{
    switch (prop) {
        case LVJB_PROP_X:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_X, LV_PART_MAIN);
            return true;
        case LVJB_PROP_Y:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_Y, LV_PART_MAIN);
            return true;
        case LVJB_PROP_WIDTH:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_WIDTH, LV_PART_MAIN);
            return true;
        case LVJB_PROP_HEIGHT:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_HEIGHT, LV_PART_MAIN);
            return true;
        case LVJB_PROP_ALIGN:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_ALIGN, LV_PART_MAIN);
            return true;
        case LVJB_PROP_BG_COLOR:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BG_COLOR, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BG_OPA, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TEXT_COLOR:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TEXT_COLOR, LV_PART_MAIN);
            return true;
        case LVJB_PROP_RADIUS:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_RADIUS, LV_PART_MAIN);
            return true;
        case LVJB_PROP_BORDER_WIDTH:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BORDER_WIDTH, LV_PART_MAIN);
            return true;
        case LVJB_PROP_BORDER_COLOR:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BORDER_COLOR, LV_PART_MAIN);
            return true;
        case LVJB_PROP_PAD_ALL:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_PAD_TOP, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_PAD_BOTTOM, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_PAD_LEFT, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_PAD_RIGHT, LV_PART_MAIN);
            return true;
        case LVJB_PROP_OPA:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_OPA, LV_PART_MAIN);
            return true;
        case LVJB_PROP_BG_GRAD:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BG_GRAD_COLOR, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BG_GRAD_DIR, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BG_MAIN_STOP, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_BG_GRAD_STOP, LV_PART_MAIN);
            return true;
        case LVJB_PROP_SHADOW:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_SHADOW_WIDTH, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_SHADOW_OFFSET_X, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_SHADOW_OFFSET_Y, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_SHADOW_SPREAD, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_SHADOW_COLOR, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_SHADOW_OPA, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TEXT_STYLE:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TEXT_FONT, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TEXT_ALIGN, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TEXT_LETTER_SPACE, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TEXT_LINE_SPACE, LV_PART_MAIN);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TEXT_DECOR, LV_PART_MAIN);
            return true;
        case LVJB_PROP_FONT:
            lvjb_fonts_forget(id);
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TEXT_FONT, LV_PART_MAIN);
            return true;
        case LVJB_PROP_FLEX:
            lv_obj_set_layout(obj, LV_LAYOUT_NONE);
            return true;
        case LVJB_PROP_FLEX_ITEM:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_FLEX_GROW, LV_PART_MAIN);
            lv_obj_remove_flag(obj, LV_OBJ_FLAG_FLEX_IN_NEW_TRACK);
            return true;
        case LVJB_PROP_STYLES:
            lvjb_style_sheet_forget(id);
            return true;
        case LVJB_PROP_TRANSLATE_X:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TRANSLATE_X, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSLATE_Y:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TRANSLATE_Y, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_ROTATION:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TRANSFORM_ROTATION, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_SCALE_X:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TRANSFORM_SCALE_X, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_SCALE_Y:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TRANSFORM_SCALE_Y, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_PIVOT_X:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TRANSFORM_PIVOT_X, LV_PART_MAIN);
            return true;
        case LVJB_PROP_TRANSFORM_PIVOT_Y:
            lv_obj_remove_local_style_prop(obj, LV_STYLE_TRANSFORM_PIVOT_Y, LV_PART_MAIN);
            return true;
        default:
            return false;
    }
}

/* --- ops ------------------------------------------------------------------ */

static int op_create(cursor *c)
{
    uint32_t id = rd_u32(c);
    uint32_t parent_id = rd_u32(c);
    uint16_t type = rd_u16(c);
    uint32_t mask = rd_u32(c);
    if (c->bad) return -4;

    if (id == LVJB_PARENT_SCREEN || lvjb_registry_get(id)) {
        fprintf(stderr, "lvjb: CREATE dup/invalid id %u\n", id);
        return -4;
    }
    const lvjb_widget_vt *vt = lvjb_widget_vtable(type);
    if (!vt || !vt->create) {
        fprintf(stderr, "lvjb: unsupported widget type %u (node %u skipped)\n", type, id);
        return 0; /* tolerate unknown types: skip, keep batch alive */
    }
    lv_obj_t *parent = parent_id == LVJB_PARENT_SCREEN
                     ? lv_screen_active() : lvjb_registry_get(parent_id);
    if (!parent) {
        fprintf(stderr, "lvjb: CREATE node %u: unknown parent %u\n", id, parent_id);
        return -4;
    }
    lv_obj_t *obj = vt->create(parent);
    if (!obj || lvjb_registry_put_typed(id, obj, type) != 0) return -4;
    lvjb_events_sync(obj, id, mask);
    return 0;
}

static int op_update(cursor *c)
{
    uint32_t id = rd_u32(c);
    uint16_t n = rd_u16(c);
    if (c->bad) return -4;
    /* A1' pre-pass: TRANSITION policies must be in place BEFORE the
     * animated props of the SAME update apply (Java sends policy+target
     * in one batch; map order may put the target first). The pre-pass
     * VALIDATES the whole prop list by scanning (bounds discipline
     * unchanged: first bad value aborts), installing only TRANSITION.
     * The main pass below then re-reads and applies everything; the
     * policy blob is SKIPPED there (installed exactly once — a second
     * install would cancel the animation the main pass just started). */
    const uint8_t *props_start = c->p;
    lv_obj_t *pobj = (id == LVJB_PARENT_SCREEN) ? NULL : lvjb_registry_get(id);
    for (uint16_t i = 0; i < n; i++) {
        uint16_t prop = rd_u16(c);
        lvjb_value_view v;
        memset(&v, 0, sizeof v);
        if (!rd_value(c, &v)) return -4;
        if (pobj && prop == LVJB_PROP_TRANSITION && v.type == LVJB_VT_BLOB) {
            if (!lvjb_anim_transition(pobj, id, v.blob, v.blob_len))
                fprintf(stderr, "lvjb: node %u: TRANSITION rejected\n", id);
        }
    }
    c->p = props_start;
    /* node id 0 = config pseudo node (FONT_SRC/FONT_ALIAS/ASSET_SRC):
     * the op shape stays UPDATE, no new opcode, wire v1 unchanged */
    bool cfg_node = (id == LVJB_PARENT_SCREEN);
    lv_obj_t *obj = cfg_node ? NULL : lvjb_registry_get(id);
    const lvjb_widget_vt *vt = NULL;
    if (obj) {
        /* exact class match: subclasses (slider extends bar) must find
         * their own vtable, not the base class one.
         * Registry-recorded type wins for container kinds: TAB_PAGE is
         * class-wise a plain obj, so class matching alone would route it
         * to vt_obj and drop its TEXT prop. */
        uint16_t rec_type = lvjb_registry_type_of(id);
        if (rec_type != 0xFFFF) vt = lvjb_widget_vtable(rec_type);
        if (!vt) {
            const lv_obj_class_t *cls = lv_obj_get_class(obj);
            for (uint16_t t = 0; t <= LVJB_WIDGET_CANVAS; t++) {
                const lvjb_widget_vt *cand = lvjb_widget_vtable(t);
                if (cand && cand->class_p == cls) { vt = cand; break; }
            }
        }
    }
    for (uint16_t i = 0; i < n; i++) {
        uint16_t prop = rd_u16(c);
        lvjb_value_view v;
        memset(&v, 0, sizeof v);
        if (!rd_value(c, &v)) return -4;
        if (cfg_node) {
            /* config pseudo node: FONT_SRC/FONT_ALIAS/ASSET_SRC only */
            if (v.type != LVJB_VT_BLOB) return -4;
            bool ok = false;
            if (prop == LVJB_PROP_FONT_SRC)
                ok = lvjb_fonts_src(v.blob, v.blob_len);
            else if (prop == LVJB_PROP_FONT_ALIAS)
                ok = lvjb_fonts_alias(v.blob, v.blob_len);
            else if (prop == LVJB_PROP_ASSET_SRC)
                ok = lvjb_assets_src(v.blob, v.blob_len);
            if (!ok)
                fprintf(stderr, "lvjb: config prop %u rejected\n", prop);
            continue; /* registration errors must not kill the batch */
        }
        if (!obj) continue; /* node skipped earlier (unknown type): drain props */
        /* P1.1: LVJB_VT_UNSET removes local style props / unbinds styles */
        if (v.type == LVJB_VT_UNSET) {
            unset_generic_prop(id, obj, prop);
            continue;
        }
        /* A1': binding-level anim props first (never widget-specific) */
        if (prop == LVJB_PROP_TRANSITION) continue;  /* installed in pre-pass */
        if (prop == LVJB_PROP_ANIM_TIMELINE) {
            if (v.type != LVJB_VT_BLOB ||
                !lvjb_anim_timeline_set(obj, id, v.blob, v.blob_len))
                fprintf(stderr, "lvjb: node %u: ANIM_TIMELINE rejected\n", id);
            continue;
        }
        if (prop == LVJB_PROP_ANIM_PLAY) {
            if (!lvjb_anim_play_set(obj, id, v.i32))
                fprintf(stderr, "lvjb: node %u: ANIM_PLAY rejected\n", id);
            continue;
        }
        if (prop == LVJB_PROP_ANIM_SEEK) {
            if (!lvjb_anim_seek(obj, id, v.i32))
                fprintf(stderr, "lvjb: node %u: ANIM_SEEK rejected\n", id);
            continue;
        }
        /* Phase 3 (A3b): declarative input groups (generic, any widget). */
        if (prop == LVJB_PROP_FOCUS_GROUP ||
            prop == LVJB_PROP_FOCUS_DEFAULT ||
            prop == LVJB_PROP_FOCUS_REQUEST) {
            lvjb_focus_apply(obj, id, prop, v.i32);
            continue;
        }
        /* A1': a TRANSITION policy on this prop turns the UPDATE into a
         * convergence animation (current -> declared target). Consumed
         * here BEFORE the widget vtable so slider/bar VALUE animates too. */
        if (lvjb_anim_apply_prop(obj, id, prop, &v)) continue;
        if (vt && vt->set_prop && vt->set_prop(obj, prop, &v)) continue;
        if (!apply_generic_prop(id, obj, prop, &v)) {
            /* Review P1 follow-through: PROP_STYLES is a CONTRACT (ordered
             * cascade, count/len validated). A rejected blob must fail the
             * batch — silently ignoring it leaves Java believing a binding
             * that C never applied. Other unknown props stay log-and-skip
             * (forward compatibility with newer Java encoders). */
            if (prop == LVJB_PROP_STYLES) {
                fprintf(stderr, "lvjb: node %u: STYLES rejected\n", id);
                return -4;
            }
            fprintf(stderr, "lvjb: node %u: unknown prop %u ignored\n", id, prop);
        }
    }
    return 0;
}

static int op_delete(cursor *c)
{
    uint32_t id = rd_u32(c);
    if (c->bad) return -4;
    lv_obj_t *obj = lvjb_registry_get(id);
    if (obj) lvjb_events_forget(obj);
    /* descendant subscriptions dropped via registry remove-cb */
    lvjb_registry_remove(id, true);
    return 0;
}

static int op_reparent(cursor *c)
{
    uint32_t id = rd_u32(c);
    uint32_t parent_id = rd_u32(c);
    /* H1: index is a SIGNED i16 on the wire (-1 = append, LVGL semantics).
     * The old uint16 read turned -1 into 65535 (harmless no-op by luck:
     * >= child_count bails out — but explicit -1 is the contract). */
    int32_t index = (int16_t)rd_u16(c);
    if (c->bad) return -4;
    lv_obj_t *obj = lvjb_registry_get(id);
    lv_obj_t *parent = parent_id == LVJB_PARENT_SCREEN
                     ? lv_screen_active() : lvjb_registry_get(parent_id);
    if (!obj || !parent) return -4;
    lv_obj_set_parent(obj, parent);
    lv_obj_move_to_index(obj, index);
    return 0;
}

static int op_reorder(cursor *c)
{
    uint32_t id = rd_u32(c);
    int32_t index = (int16_t)rd_u16(c);   /* signed, see op_reparent */
    if (c->bad) return -4;
    lv_obj_t *obj = lvjb_registry_get(id);
    if (!obj) return -4;
    lv_obj_move_to_index(obj, index);
    return 0;
}

/* --- entry points ---------------------------------------------------------- */

static void on_registry_remove(uint32_t id, lv_obj_t *obj)
{
    /* H1: id comes from the registry — the old code did TEN O(N) reverse
     * lookups of the same obj here (O(N^2) on subtree deletes). */
    lvjb_events_forget(obj);
    lvjb_focus_forget(id, obj);
    lvjb_anim_forget(id);
    lvjb_vector_forget(id);
    lvjb_layout_forget(id);
    lvjb_fonts_forget(id);
    lvjb_media_forget(id);
    lvjb_forms_forget(id);
    lvjb_nav_forget(id);
    lvjb_display_forget(id);
    lvjb_display_scale_forget(id);
    lvjb_media2_forget(id);
    lvjb_canvas_forget(id);
    lvjb_canvas_src_release(obj);
    lvjb_style_sheet_forget(id);
}

int lvjb_core_init(void)
{
    lv_init();
    lvjb_registry_set_remove_cb(on_registry_remove);
    if (lvjb_fonts_init() != 0) return -1;
    if (lvjb_assets_init() != 0) return -1;
    return lvjb_registry_init();
}

void lvjb_core_deinit(void)
{
    lvjb_registry_deinit();
    lvjb_style_sheet_deinit();
    lvjb_assets_deinit();
    lvjb_fonts_deinit();
}

/* --- THEME_SET (S2) --------------------------------------------------------- */

/* Re-init the LVGL default theme. The theme is ALREADY active (auto-inited
 * by lv_display_create with LV_FONT_DEFAULT) — this re-bakes every theme
 * style with the app's palette and font, which is exactly what the C
 * widgets demo does in components_init. Without it, styles.scr keeps
 * text_font = 14 and truncates font inheritance at the tabview.
 *
 * lv_theme_default_init on an already-attached theme calls
 * lv_obj_report_style_change(NULL) internally (lv_theme_default.c:694),
 * so existing nodes refresh without any per-node op. */
static int op_theme_set(cursor *c)
{
    uint32_t primary = rd_u32(c);
    uint32_t secondary = rd_u32(c);
    uint8_t dark = rd_u8(c);
    uint8_t font_size = rd_u8(c);
    (void)rd_u16(c); /* pad */
    if (c->bad) return -4;
    const lv_font_t *f = lvjb_style_font(font_size);
    if (!f) {
        fprintf(stderr, "lvjb: THEME_SET unsupported font size %u\n", font_size);
        return -4;
    }
    lv_display_t *disp = lv_display_get_default();
    if (!disp) return -4;
    if (!lv_theme_default_init(disp, argb_to_color(primary),
                               argb_to_color(secondary), dark != 0, f))
        return -4;
    /* components.c:122 — the screen itself also carries font_normal so
     * nodes above/outside the tabview inherit it too. */
    lv_obj_set_style_text_font(lv_screen_active(), f, LV_PART_MAIN);
    return 0;
}

/* --- STYLE_DEF / STYLE_DEL (S1) --------------------------------------------- */

/* The payload after style_id is the descriptor blob; hand it to the sheet
 * verbatim so Java owns one encoding for both STYLE_EXT and the sheet. */
static int op_style_def(cursor *c)
{
    uint32_t style_id = rd_u32(c);
    if (c->bad) return -4;
    const uint8_t *blob = c->p;
    uint32_t remain = (uint32_t)(c->end - c->p);
    if (remain < 4) return -4;
    /* prop_count lives at blob+2; each entry is 8 bytes. Consume exactly
     * the declared length so following ops stay aligned. */
    uint16_t n = (uint16_t)(blob[2] | (blob[3] << 8));
    uint32_t need = 4u + (uint32_t)n * 8u;
    if (remain < need) return -4;
    if (!lvjb_style_sheet_def(style_id, blob, need)) return -4;
    c->p += need;
    return 0;
}

static int op_style_del(cursor *c)
{
    uint32_t style_id = rd_u32(c);
    if (c->bad) return -4;
    return lvjb_style_sheet_del(style_id) ? 0 : -4;
}

int lvjb_apply_batch(const void *buf, uint32_t len)
{
    if (!buf || len < sizeof(lvjb_batch_header)) return -1;
    cursor c = { (const uint8_t *)buf, (const uint8_t *)buf + len, false };

    uint32_t magic = rd_u32(&c);
    uint16_t version = rd_u16(&c);
    uint16_t op_count = rd_u16(&c);
    uint32_t seq = rd_u32(&c);
    (void)rd_u32(&c); /* reserved */
    (void)seq;
    if (magic != LVJB_BATCH_MAGIC) return -2;
    if (version != LVJB_BATCH_SCHEMA_VERSION) {
        fprintf(stderr, "lvjb: batch schema mismatch (%u != %u)\n",
                version, LVJB_BATCH_SCHEMA_VERSION);
        return -3;
    }
    g_pending_align_count = 0;
    for (uint16_t i = 0; i < op_count; i++) {
        uint8_t op = rd_u8(&c);
        if (c.bad) { g_pending_align_count = 0; return -4; }
        int rc;
        /* Java-originated mutations must not echo events back (feedback
         * loop suppression, design-events-and-vector.md §1.4) */
        lvjb_events_suppress_push();
        switch (op) {
            case LVJB_OP_CREATE:   rc = op_create(&c); break;
            case LVJB_OP_UPDATE:   rc = op_update(&c); break;
            case LVJB_OP_DELETE:   rc = op_delete(&c); break;
            case LVJB_OP_REPARENT: rc = op_reparent(&c); break;
            case LVJB_OP_REORDER:  rc = op_reorder(&c); break;
            case LVJB_OP_THEME_SET: rc = op_theme_set(&c); break;
            case LVJB_OP_STYLE_DEF: rc = op_style_def(&c); break;
            case LVJB_OP_STYLE_DEL: rc = op_style_del(&c); break;
            default:
                fprintf(stderr, "lvjb: unknown op %u\n", op);
                lvjb_events_suppress_pop();
                g_pending_align_count = 0;
                return -4;
        }
        lvjb_events_suppress_pop();
        if (rc != 0) { g_pending_align_count = 0; return rc; }
    }
    flush_pending_align();
    return 0;
}