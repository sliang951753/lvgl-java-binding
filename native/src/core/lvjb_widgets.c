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

static const lvjb_widget_vt vt_button = { &lv_button_class, button_create, NULL };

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
};

const lvjb_widget_vt *lvjb_widget_vtable(uint16_t widget_type)
{
    if (widget_type >= sizeof(g_vtables) / sizeof(g_vtables[0])) return NULL;
    return g_vtables[widget_type];
}