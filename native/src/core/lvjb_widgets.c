/**
 * @file lvjb_widgets.c
 * @brief Widget vtable registry (M2 set). Per extension design T1, each
 *        widget only implements its specific props; generic props are
 *        handled by the applier. New widget = new entry + small functions.
 */
#include "lvjb/lvjb_widget.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_vector.h"
#include "lvjb/lvjb_media.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_forms.h"
#include "lvjb/lvjb_nav.h"
#include <stdlib.h>
#include <string.h>

/* --- helpers -------------------------------------------------------------- */

/* VT_STR is not NUL-terminated on the wire; LVGL setters need C strings.
 * lv_label_set_text etc. copy the string, so a short-lived dup is safe. */
static char *dup_str(const lvjb_value_view *v)
{
    char *s = malloc(v->str_len + 1);
    if (s) { memcpy(s, v->str, v->str_len); s[v->str_len] = '\0'; }
    return s;
}

/* --- OBJ (plain container / vector host) ---------------------------------- */

static lv_obj_t *obj_create(lv_obj_t *parent) { return lv_obj_create(parent); }

static const lvjb_widget_vt vt_obj = { &lv_obj_class, obj_create, NULL };

/* --- LABEL ---------------------------------------------------------------- */

static lv_obj_t *label_create(lv_obj_t *parent) { return lv_label_create(parent); }

static bool label_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_TEXT && v->type == LVJB_VT_STR) {
        char *s = dup_str(v);
        if (!s) return true; /* OOM: consume, keep going */
        lv_label_set_text(o, s);
        free(s);
        return true;
    }
    return false;
}

static const lvjb_widget_vt vt_label = { &lv_label_class, label_create, label_set };

/* --- BUTTON --------------------------------------------------------------- */

static lv_obj_t *button_create(lv_obj_t *parent) { return lv_button_create(parent); }

/* BUTTON hosts child labels: TEXT convenience sets the first label child
 * (creates one if absent), matching the T2 composite pattern. */
static bool button_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_TEXT && v->type == LVJB_VT_STR) {
        char *s = dup_str(v);
        if (!s) return true;
        lv_obj_t *label = NULL;
        uint32_t n = lv_obj_get_child_count(o);
        for (uint32_t i = 0; i < n; i++) {
            lv_obj_t *ch = lv_obj_get_child(o, i);
            if (lv_obj_has_class(ch, &lv_label_class)) { label = ch; break; }
        }
        if (!label) label = lv_label_create(o);
        lv_label_set_text(label, s);
        lv_obj_center(label);
        free(s);
        return true;
    }
    return false;
}

static const lvjb_widget_vt vt_button = { &lv_button_class, button_create, button_set };

/* --- SLIDER --------------------------------------------------------------- */

static lv_obj_t *slider_create(lv_obj_t *parent) { return lv_slider_create(parent); }

static bool slider_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_VALUE:
            lv_slider_set_value(o, v->i32, LV_ANIM_OFF);
            return true;
        case LVJB_PROP_MIN_VALUE:
        case LVJB_PROP_MAX_VALUE: {
            int32_t mn = lv_slider_get_min_value(o);
            int32_t mx = lv_slider_get_max_value(o);
            if (p == LVJB_PROP_MIN_VALUE) mn = v->i32; else mx = v->i32;
            lv_slider_set_range(o, mn, mx);
            return true;
        }
        default: return false;
    }
}

static const lvjb_widget_vt vt_slider = { &lv_slider_class, slider_create, slider_set };

/* --- ARC ------------------------------------------------------------------ */

static lv_obj_t *arc_create(lv_obj_t *parent) { return lv_arc_create(parent); }

static bool arc_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_VALUE:     lv_arc_set_value(o, v->i32); return true;
        case LVJB_PROP_MIN_VALUE:
        case LVJB_PROP_MAX_VALUE: {
            int32_t mn = lv_arc_get_min_value(o);
            int32_t mx = lv_arc_get_max_value(o);
            if (p == LVJB_PROP_MIN_VALUE) mn = v->i32; else mx = v->i32;
            lv_arc_set_range(o, mn, mx);
            return true;
        }
        default: return false;
    }
}

static const lvjb_widget_vt vt_arc = { &lv_arc_class, arc_create, arc_set };

/* --- BAR ------------------------------------------------------------------ */

static lv_obj_t *bar_create(lv_obj_t *parent) { return lv_bar_create(parent); }

static bool bar_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_VALUE:
            lv_bar_set_value(o, v->i32, LV_ANIM_OFF);
            return true;
        case LVJB_PROP_MIN_VALUE:
        case LVJB_PROP_MAX_VALUE: {
            int32_t mn = lv_bar_get_min_value(o);
            int32_t mx = lv_bar_get_max_value(o);
            if (p == LVJB_PROP_MIN_VALUE) mn = v->i32; else mx = v->i32;
            lv_bar_set_range(o, mn, mx);
            return true;
        }
        default: return false;
    }
}

static const lvjb_widget_vt vt_bar = { &lv_bar_class, bar_create, bar_set };

/* --- SWITCH / CHECKBOX (CHECKED is generic; no specific props yet) -------- */

static lv_obj_t *switch_create(lv_obj_t *parent) { return lv_switch_create(parent); }
static const lvjb_widget_vt vt_switch = { &lv_switch_class, switch_create, NULL };

static lv_obj_t *checkbox_create(lv_obj_t *parent) { return lv_checkbox_create(parent); }

static bool checkbox_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_TEXT && v->type == LVJB_VT_STR) {
        char *s = dup_str(v);
        if (!s) return true;
        lv_checkbox_set_text(o, s);
        free(s);
        return true;
    }
    return false;
}

static const lvjb_widget_vt vt_checkbox = { &lv_checkbox_class, checkbox_create, checkbox_set };

/* --- IMAGE (W0: file src via LVGL fs + transform setters) ------------------- */

static lv_obj_t *image_create(lv_obj_t *parent) { return lv_image_create(parent); }

static bool image_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_IMG_SRC: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            /* LVGL strdups file srcs internally; short-lived dup is safe */
            lv_image_set_src(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_IMG_ANGLE: lv_image_set_rotation(o, v->i32); return true;
        case LVJB_PROP_IMG_ZOOM:  lv_image_set_scale(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_IMG_PIVOT:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_media_pivot(o, v->blob, v->blob_len);
        default: return false;
    }
}

static const lvjb_widget_vt vt_image = { &lv_image_class, image_create, image_set };

/* --- LINE (W0: heap-owned point arrays) ------------------------------------- */

static lv_obj_t *line_create(lv_obj_t *parent) { return lv_line_create(parent); }

static bool line_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_LINE_POINTS && v->type == LVJB_VT_BLOB)
        return lvjb_media_line_points(o, lvjb_registry_id_of(o),
                                      v->blob, v->blob_len);
    return false;
}

static const lvjb_widget_vt vt_line = { &lv_line_class, line_create, line_set };

/* --- VECTOR (display-list replay, M4) -------------------------------------- */

static void vector_draw_event_cb(lv_event_t *e)
{
    if (lv_event_get_code(e) != LV_EVENT_DRAW_MAIN) return;
    lv_obj_t *obj = lv_event_get_current_target(e);
    lv_layer_t *layer = lv_event_get_layer(e);
    lvjb_vector_draw(obj, layer);
}

static lv_obj_t *vector_create(lv_obj_t *parent)
{
    lv_obj_t *o = lv_obj_create(parent);
    lv_obj_remove_style_all(o);
    lv_obj_add_event_cb(o, vector_draw_event_cb, LV_EVENT_DRAW_MAIN, NULL);
    return o;
}
/* class_p = lv_obj_class: identified as plain obj; DRAW_MAIN hook does replay */
static const lvjb_widget_vt vt_vector = { &lv_obj_class, vector_create, NULL };

/* --- W1 form widgets -------------------------------------------------------- */

static lv_obj_t *dropdown_create(lv_obj_t *parent) { return lv_dropdown_create(parent); }

static bool dropdown_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_OPTIONS:
        case LVJB_PROP_TEXT: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            if (p == LVJB_PROP_OPTIONS) lv_dropdown_set_options(o, s);
            else lv_dropdown_set_text(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_SELECTED: lv_dropdown_set_selected(o, (uint32_t)v->i32); return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_dropdown = { &lv_dropdown_class, dropdown_create, dropdown_set };

static lv_obj_t *textarea_create(lv_obj_t *parent) { return lv_textarea_create(parent); }

static bool textarea_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_TEXT:
        case LVJB_PROP_PLACEHOLDER:
        case LVJB_PROP_ACCEPTED_CHARS: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            if (p == LVJB_PROP_TEXT) lv_textarea_set_text(o, s);
            else if (p == LVJB_PROP_PLACEHOLDER) lv_textarea_set_placeholder_text(o, s);
            else lv_textarea_set_accepted_chars(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_ONE_LINE:   lv_textarea_set_one_line(o, v->i32 != 0); return true;
        case LVJB_PROP_PASSWORD:   lv_textarea_set_password_mode(o, v->i32 != 0); return true;
        case LVJB_PROP_MAX_LENGTH: lv_textarea_set_max_length(o, (uint32_t)v->i32); return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_textarea = { &lv_textarea_class, textarea_create, textarea_set };

static lv_obj_t *keyboard_create(lv_obj_t *parent) { return lv_keyboard_create(parent); }

static bool keyboard_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_KB_TEXTAREA: {
            /* node-id indirection: Java never sees lv_obj pointers */
            lv_obj_t *ta = lvjb_registry_get((uint32_t)v->i32);
            if (!ta || !lv_obj_has_class(ta, &lv_textarea_class)) return false;
            lv_keyboard_set_textarea(o, ta);
            return true;
        }
        case LVJB_PROP_KB_MODE: lv_keyboard_set_mode(o, (lv_keyboard_mode_t)v->i32); return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_keyboard = { &lv_keyboard_class, keyboard_create, keyboard_set };

static lv_obj_t *roller_create(lv_obj_t *parent) { return lv_roller_create(parent); }

static bool roller_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_ROLLER_MODE:
            return lvjb_forms_roller_mode_set(lvjb_registry_id_of(o),
                                              (lv_roller_mode_t)v->i32);
        case LVJB_PROP_OPTIONS: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            lv_roller_set_options(o, s,
                lvjb_forms_roller_mode_of(lvjb_registry_id_of(o)));
            free(s);
            return true;
        }
        case LVJB_PROP_SELECTED:
            lv_roller_set_selected(o, (uint32_t)v->i32, LV_ANIM_OFF);
            return true;
        case LVJB_PROP_VISIBLE_ROWS:
            lv_roller_set_visible_row_count(o, (uint32_t)v->i32);
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_roller = { &lv_roller_class, roller_create, roller_set };

static lv_obj_t *spinbox_create(lv_obj_t *parent) { return lv_spinbox_create(parent); }

static bool spinbox_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_VALUE: lv_spinbox_set_value(o, v->i32); return true;
        case LVJB_PROP_MIN_VALUE: lv_spinbox_set_min_value(o, v->i32); return true;
        case LVJB_PROP_MAX_VALUE: lv_spinbox_set_max_value(o, v->i32); return true;
        case LVJB_PROP_STEP: lv_spinbox_set_step(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_DIGIT_FORMAT:
            if (v->type != LVJB_VT_BLOB || v->blob_len != 2) return false;
            lv_spinbox_set_digit_format(o, v->blob[0], v->blob[1]);
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_spinbox = { &lv_spinbox_class, spinbox_create, spinbox_set };

static lv_obj_t *btnm_create(lv_obj_t *parent) { return lv_buttonmatrix_create(parent); }

static bool btnm_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_BTN_MAP:
            return v->type == LVJB_VT_STR &&
                   lvjb_forms_btn_map(o, lvjb_registry_id_of(o), v->str, v->str_len);
        case LVJB_PROP_BTN_CTRL:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_forms_btn_ctrl(o, v->blob, v->blob_len);
        case LVJB_PROP_SELECTED:
            lv_buttonmatrix_set_selected_button(o, (uint32_t)v->i32);
            return true;
        case LVJB_PROP_ONE_CHECKED:
            lv_buttonmatrix_set_one_checked(o, v->i32 != 0);
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_btnm = { &lv_buttonmatrix_class, btnm_create, btnm_set };

/* --- W2 navigation widgets --------------------------------------------------- */

static lv_obj_t *tabview_create(lv_obj_t *parent) { return lv_tabview_create(parent); }

static bool tabview_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_TAB_BAR_POS:
            lv_tabview_set_tab_bar_position(o, (lv_dir_t)v->i32); return true;
        case LVJB_PROP_TAB_BAR_SIZE:
            lv_tabview_set_tab_bar_size(o, v->i32); return true;
        case LVJB_PROP_ACTIVE:
            lv_tabview_set_active(o, (uint32_t)v->i32, LV_ANIM_OFF); return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_tabview = { &lv_tabview_class, tabview_create, tabview_set };

static lv_obj_t *tileview_create(lv_obj_t *parent) { return lv_tileview_create(parent); }

static bool tileview_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_ACTIVE_TILE && v->type == LVJB_VT_BLOB)
        return lvjb_nav_active_tile(o, v->blob, v->blob_len);
    return false;
}
static const lvjb_widget_vt vt_tileview = { &lv_tileview_class, tileview_create, tileview_set };

/* TAB_PAGE: CREATE materializes lv_tabview_add_tab's internal page object.
 * class_p = lv_obj_class (pages are plain objs); TEXT renames the tab. */
static lv_obj_t *tab_page_create(lv_obj_t *parent)
{
    return lvjb_nav_tab_page(parent, NULL);
}

static bool tab_page_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_TEXT && v->type == LVJB_VT_STR) {
        lv_obj_t *tv = lv_obj_get_parent(lv_obj_get_parent(o));
        if (!tv || !lv_obj_has_class(tv, &lv_tabview_class)) return false;
        char *s = dup_str(v);
        if (!s) return true;
        lv_tabview_set_tab_text(tv, lv_obj_get_index(o), s);
        free(s);
        return true;
    }
    return false;
}
static const lvjb_widget_vt vt_tab_page = { &lv_obj_class, tab_page_create, tab_page_set };

/* TILE: CREATE materializes lv_tileview_add_tile at (0,0); TILE_DESC moves it */
static lv_obj_t *tile_create(lv_obj_t *parent)
{
    return lvjb_nav_tile(parent, 0, 0, LV_DIR_ALL);
}

static bool tile_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_TILE_DESC && v->type == LVJB_VT_BLOB)
        return lvjb_nav_tile_desc(o, v->blob, v->blob_len);
    return false;
}
static const lvjb_widget_vt vt_tile = { &lv_tileview_tile_class, tile_create, tile_set };

static lv_obj_t *msgbox_create(lv_obj_t *parent) { return lv_msgbox_create(parent); }

static bool msgbox_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_MSG_TITLE:
        case LVJB_PROP_MSG_BODY: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            if (p == LVJB_PROP_MSG_TITLE) lv_msgbox_add_title(o, s);
            else lv_msgbox_add_text(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_MSG_BUTTONS:
            return v->type == LVJB_VT_STR &&
                   lvjb_nav_msg_buttons(o, v->str, v->str_len);
        case LVJB_PROP_MSG_CLOSE:
            if (v->i32) lv_msgbox_add_close_button(o);
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_msgbox = { &lv_msgbox_class, msgbox_create, msgbox_set };

static lv_obj_t *calendar_create(lv_obj_t *parent) { return lv_calendar_create(parent); }

static bool calendar_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    uint32_t id = lvjb_registry_id_of(o);
    switch (p) {
        case LVJB_PROP_CAL_TODAY:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_nav_cal_date(o, true, v->blob, v->blob_len);
        case LVJB_PROP_CAL_SHOWN:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_nav_cal_date(o, false, v->blob, v->blob_len);
        case LVJB_PROP_CAL_HEADER:
            return lvjb_nav_cal_header(o, id, v->i32);
        case LVJB_PROP_CAL_HIGHLIGHT:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_nav_cal_highlight(o, id, v->blob, v->blob_len);
        default: return false;
    }
}
static const lvjb_widget_vt vt_calendar = { &lv_calendar_class, calendar_create, calendar_set };

/* --- registry table (indexed by wire type) --------------------------------- */

static const lvjb_widget_vt *g_vtables[] = {
    [LVJB_WIDGET_OBJ]      = &vt_obj,
    [LVJB_WIDGET_LABEL]    = &vt_label,
    [LVJB_WIDGET_BUTTON]   = &vt_button,
    [LVJB_WIDGET_SLIDER]   = &vt_slider,
    [LVJB_WIDGET_ARC]      = &vt_arc,
    [LVJB_WIDGET_BAR]      = &vt_bar,
    [LVJB_WIDGET_SWITCH]   = &vt_switch,
    [LVJB_WIDGET_CHECKBOX] = &vt_checkbox,
    [LVJB_WIDGET_IMAGE]    = &vt_image,
    [LVJB_WIDGET_LINE]     = &vt_line,
    [LVJB_WIDGET_VECTOR]   = &vt_vector,
    [LVJB_WIDGET_DROPDOWN]     = &vt_dropdown,
    [LVJB_WIDGET_TEXTAREA]     = &vt_textarea,
    [LVJB_WIDGET_KEYBOARD]     = &vt_keyboard,
    [LVJB_WIDGET_ROLLER]       = &vt_roller,
    [LVJB_WIDGET_SPINBOX]      = &vt_spinbox,
    [LVJB_WIDGET_BUTTONMATRIX] = &vt_btnm,
    [LVJB_WIDGET_TAB_PAGE]     = &vt_tab_page,
    [LVJB_WIDGET_TILE]         = &vt_tile,
    [LVJB_WIDGET_TABVIEW]      = &vt_tabview,
    [LVJB_WIDGET_TILEVIEW]     = &vt_tileview,
    [LVJB_WIDGET_MSGBOX]       = &vt_msgbox,
    [LVJB_WIDGET_CALENDAR]     = &vt_calendar,
};

const lvjb_widget_vt *lvjb_widget_vtable(uint16_t widget_type)
{
    if (widget_type >= sizeof(g_vtables) / sizeof(g_vtables[0])) return NULL;
    return g_vtables[widget_type];
}