/**
 * @file lvjb_widgets.c
 * @brief Widget vtable registry (M2 set). Per extension design T1, each
 *        widget only implements its specific props; generic props are
 *        handled by the applier. New widget = new entry + small functions.
 */
#include "lvjb/lvjb_widget.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_events.h"
#include "lvjb/lvjb_vector.h"
#include "lvjb/lvjb_media.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_forms.h"
#include "lvjb/lvjb_nav.h"
#include "lvjb/lvjb_display.h"
#include "lvjb/lvjb_media2.h"
#include "lvjb/lvjb_canvas.h"
#include "lvjb/lvjb_richedit.h"
#if defined(LV_USE_DRAW_THORVG_GL) && LV_USE_DRAW_THORVG_GL && !LV_USE_LOTTIE
#include "lvjb/lvjb_lottie_gl.h"
#endif
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_event_ring.h"
/* lv_lottie_class is defined in lv_lottie.c but not declared in any 9.6.1
 * header. PUBLIC-API workaround: create a throwaway instance at vtable
 * init and read its class via lv_obj_get_class — no extern symbol, no
 * private header, upgrade-safe. Resolved lazily in lvjb_widget_vtable(). */
#if LV_USE_LOTTIE
static const lv_obj_class_t *lottie_class_resolved(void)
{
    static const lv_obj_class_t *cls;
    if (!cls) {
        lv_obj_t *probe = lv_lottie_create(lv_screen_active());
        if (probe) {
            cls = lv_obj_get_class(probe);
            lv_obj_delete(probe);
        }
    }
    return cls;
}
#endif /*LV_USE_LOTTIE*/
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
    /* W5: long-text policy (WRAP for profile descriptions etc.) */
    if (p == LVJB_PROP_LABEL_LONG_MODE) {
        lv_label_set_long_mode(o, (lv_label_long_mode_t)v->i32);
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
        case LVJB_PROP_VALUE: {
            lv_arc_set_value(o, v->i32);
            return true;
        }
        case LVJB_PROP_MIN_VALUE:
        case LVJB_PROP_MAX_VALUE: {
            int32_t mn = lv_arc_get_min_value(o);
            int32_t mx = lv_arc_get_max_value(o);
            if (p == LVJB_PROP_MIN_VALUE) mn = v->i32; else mx = v->i32;
            lv_arc_set_range(o, mn, mx);
            return true;
        }
        /* W5: explicit angle control (gauge arcs). Angles are F32 pairs;
         * each prop carries ONE endpoint, the other is read back from the
         * widget so single-prop updates compose. */
        case LVJB_PROP_ARC_ANGLE_START:
            if (v->type != LVJB_VT_F32) return false;
            lv_arc_set_angles(o, v->f32, lv_arc_get_angle_end(o));
            return true;
        case LVJB_PROP_ARC_ANGLE_END:
            if (v->type != LVJB_VT_F32) return false;
            lv_arc_set_angles(o, lv_arc_get_angle_start(o), v->f32);
            return true;
        case LVJB_PROP_ARC_BG_START:
            if (v->type != LVJB_VT_F32) return false;
            lv_arc_set_bg_angles(o, v->f32, lv_arc_get_bg_angle_end(o));
            return true;
        case LVJB_PROP_ARC_BG_END:
            if (v->type != LVJB_VT_F32) return false;
            lv_arc_set_bg_angles(o, lv_arc_get_bg_angle_start(o), v->f32);
            return true;
        case LVJB_PROP_ARC_ROTATION: lv_arc_set_rotation(o, v->i32); return true;
        case LVJB_PROP_ARC_MODE:     lv_arc_set_mode(o, (lv_arc_mode_t)v->i32); return true;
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
            /* D2: "C:<name>" resolves to an exported canvas buffer (dsc);
             * holds a widget ref so pixels survive canvas deletion */
            const void *cdsc = lvjb_canvas_image_src(o, v->str, v->str_len);
            if (cdsc) { lv_image_set_src(o, cdsc); return true; }
            lvjb_canvas_src_release(o);          /* replaced with a file src */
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

/* --- CANVAS (D2: buffered draw target, same display-list engine) ------------ */

static lv_obj_t *canvas_create(lv_obj_t *parent) { return lv_canvas_create(parent); }

static bool canvas_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    uint32_t id = lvjb_registry_id_of(o);
    switch (p) {
        case LVJB_PROP_CANVAS_BUFFER:
            return v->type == LVJB_VT_BLOB && lvjb_canvas_buffer(o, id, v->blob, v->blob_len);
        case LVJB_PROP_CANVAS_CLEAR:
            return lvjb_canvas_clear(o, id, (uint32_t)v->i32);
        case LVJB_PROP_CANVAS_EXPORT:
            return v->type == LVJB_VT_STR && lvjb_canvas_export(o, id, v->str, v->str_len);
        case LVJB_PROP_DISPLAY_LIST:
            /* route to the canvas renderer (buffer required first); the
             * generic path would only attach + invalidate, never render */
            return v->type == LVJB_VT_BLOB && lvjb_canvas_display_list(o, id, v->blob, v->blob_len);
        default: return false;
    }
}

static const lvjb_widget_vt vt_canvas = { &lv_canvas_class, canvas_create, canvas_set };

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

/* B6 (lesson 155): LVGL native keyboard routed to a RichEdit editor node through
 * the KEY event pipeline (zero C->Java upcall). lv_keyboard's default cb keeps the
 * native mode switching (lower/upper/special work even with no textarea); we attach
 * an EXTRA cb that translates the pressed button to a key code and emits
 * LVJB_REC_INPUT / LV_EVENT_KEY to the KB_TARGET node. Public API only — no LVGL
 * source edits, no textarea required. */
#define KB_MAX_INST 16
#define KB_TARGET_FOCUSED 0xFFFFFFFFu
typedef struct { lv_obj_t *obj; uint32_t target; } kb_state;
static kb_state g_kb[KB_MAX_INST];

static bool kb_is_input(lv_obj_t *o)
{
    return o && (lv_obj_has_class(o, &lv_textarea_class)
                 || (lvjb_events_mask_of(o) & LVJB_EV_KEY) != 0);
}

static lv_obj_t *kb_find_focused(void)
{
    for (lv_indev_t *indev = lv_indev_get_next(NULL); indev;
         indev = lv_indev_get_next(indev)) {
        lv_indev_type_t t = lv_indev_get_type(indev);
        if (t == LV_INDEV_TYPE_KEYPAD || t == LV_INDEV_TYPE_ENCODER) {
            lv_group_t *g = lv_indev_get_group(indev);
            if (g) {
                lv_obj_t *f = lv_group_get_focused(g);
                if (kb_is_input(f)) return f;
            }
        }
    }
    lv_group_t *def = lv_group_get_default();
    lv_obj_t *df = def ? lv_group_get_focused(def) : NULL;
    if (kb_is_input(df)) return df;
    lv_obj_t *last = lvjb_events_last_key_target();
    if (last && lvjb_registry_id_of(last) != 0) return last;
    return df;
}

static kb_state *kb_get(lv_obj_t *obj)
{
    for (int i = 0; i < KB_MAX_INST; i++) if (g_kb[i].obj == obj) return &g_kb[i];
    return NULL;
}
static kb_state *kb_alloc(lv_obj_t *obj)
{
    for (int i = 0; i < KB_MAX_INST; i++)
        if (!g_kb[i].obj) { g_kb[i].obj = obj; g_kb[i].target = 0; return &g_kb[i]; }
    return NULL;
}
static void kb_delete_cb(lv_event_t *e)
{
    kb_state *s = kb_get(lv_event_get_current_target(e));
    if (s) { s->obj = NULL; s->target = 0; }
}
static void kb_route_cb(lv_event_t *e)
{
    if (lv_event_get_code(e) != LV_EVENT_VALUE_CHANGED) return;
    lv_obj_t *obj = lv_event_get_current_target(e);
    kb_state *s = kb_get(obj);
    if (!s || !s->target) return;
    uint32_t btn = lv_keyboard_get_selected_button(obj);
    if (btn == LV_BUTTONMATRIX_BUTTON_NONE) return;
    const char *txt = lv_keyboard_get_button_text(obj, btn);
    if (!txt || !txt[0]) return;
    /* mode-switch buttons are handled by the default cb; emit nothing for them */
    if (!strcmp(txt, "abc") || !strcmp(txt, "ABC") || !strcmp(txt, "1#")) return;
    int key = -1;
    if (!strcmp(txt, LV_SYMBOL_BACKSPACE)) key = 8;                       /* BACKSPACE */
    else if (!strcmp(txt, LV_SYMBOL_NEW_LINE) || !strcmp(txt, "Enter")) key = 10;
    else if (!strcmp(txt, LV_SYMBOL_LEFT)) key = 20;
    else if (!strcmp(txt, LV_SYMBOL_RIGHT)) key = 19;
    else if (!strcmp(txt, LV_SYMBOL_CLOSE) || !strcmp(txt, LV_SYMBOL_KEYBOARD)
             || !strcmp(txt, LV_SYMBOL_OK)) key = 27;                     /* ESC -> hide */
    else if (!strcmp(txt, " ")) key = 32;
    else if ((unsigned char)txt[0] >= 32 && (unsigned char)txt[0] < 127 && txt[1] == '\0')
        key = (unsigned char)txt[0];
    if (key < 0) return;

    uint32_t target_id = s->target;
    if (s->target == KB_TARGET_FOCUSED) {
        lv_obj_t *focused = kb_find_focused();
        if (!focused || focused == obj) return;
        if (lv_obj_has_class(focused, &lv_textarea_class)) {
            if (key == 8) { lv_textarea_delete_char(focused); return; }
            if (key == 20) { lv_textarea_cursor_left(focused); return; }
            if (key == 19) { lv_textarea_cursor_right(focused); return; }
            if (key >= 32 && key < 127) { lv_textarea_add_char(focused, (uint32_t)key); return; }
            /* Enter (10) and Esc (27) fall through as LV_EVENT_KEY to focused textarea's Java handler */
        }
        target_id = lvjb_registry_id_of(focused);
        if (!target_id) return;
    }

    lvjb_event_rec rec;
    memset(&rec, 0, sizeof rec);
    rec.record_type = LVJB_REC_INPUT;
    rec.event_code = LV_EVENT_KEY;
    rec.node_id = target_id;
    rec.payload0 = key;
    rec.timestamp_ms = lv_tick_get();
    lvjb_bridge_emit_event(&rec, false);
}
static lv_obj_t *keyboard_create(lv_obj_t *parent)
{
    lv_obj_t *o = lv_keyboard_create(parent);
    if (o) {
        /* Plan Item 1: on-screen keyboard must never steal focus from the active
         * input (textarea / RichEdit / Terminal) when its keys are tapped. */
        lv_obj_remove_flag(o, LV_OBJ_FLAG_CLICK_FOCUSABLE);
        lv_group_remove_obj(o);
        kb_alloc(o);
        lv_obj_add_event_cb(o, kb_route_cb, LV_EVENT_VALUE_CHANGED, NULL);
        lv_obj_add_event_cb(o, kb_delete_cb, LV_EVENT_DELETE, NULL);
    }
    return o;
}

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
        case LVJB_PROP_KB_TARGET: {
            kb_state *s = kb_get(o);
            if (!s) s = kb_alloc(o);
            if (s) s->target = (uint32_t)v->i32;
            return true;
        }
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
        /* W5c: LARGE branding — pad_left reserves the left half for the
         * logo/title; the tab buttons flex-share the remainder. */
        case LVJB_PROP_TAB_BAR_PAD_LEFT: {
            lv_obj_t *bar = lv_tabview_get_tab_bar(o);
            if (bar) lv_obj_set_style_pad_left(bar, v->i32, 0);
            return true;
        }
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

/* --- W3: data display ------------------------------------------------------- */

static lv_obj_t *chart_create(lv_obj_t *parent) { return lv_chart_create(parent); }
static bool chart_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_CHART_TYPE:  lv_chart_set_type(o, (lv_chart_type_t)v->i32); return true;
        case LVJB_PROP_POINT_COUNT: lv_chart_set_point_count(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_CHART_GET_POINTS:
            if (!v->i32) return true;
            return lvjb_display_chart_get_points(o, lvjb_registry_id_of(o));
        case LVJB_PROP_CHART_PRESSED:
            return lvjb_display_chart_pressed(o, lvjb_registry_id_of(o), v->i32 != 0);
        case LVJB_PROP_CHART_AREA_FILL:
            return lvjb_display_chart_area_fill(o, lvjb_registry_id_of(o),
                                                (uint32_t)v->i32);
        case LVJB_PROP_CHART_CURSOR:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_chart_cursor(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
        case LVJB_PROP_CHART_CURSOR_POINT:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_chart_cursor_point(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
        case LVJB_PROP_CHART_CURSOR_POS:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_chart_cursor_pos(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
        case LVJB_PROP_CHART_CURSOR_STYLE:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_chart_cursor_style(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
        case LVJB_PROP_CHART_GESTURE:
            return lvjb_display_chart_gesture(o, lvjb_registry_id_of(o), v->i32 != 0);
        case LVJB_PROP_CHART_AXIS:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_chart_axis(o, v->blob, v->blob_len);
        case LVJB_PROP_DIV_LINES:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_div_lines(o, v->blob, v->blob_len);
        case LVJB_PROP_SERIES:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_series(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
        default: return false;
    }
}
static const lvjb_widget_vt vt_chart = { &lv_chart_class, chart_create, chart_set };

static lv_obj_t *table_create(lv_obj_t *parent) { return lv_table_create(parent); }
static bool table_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_ROW_COUNT: lv_table_set_row_count(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_COL_COUNT: lv_table_set_column_count(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_COL_WIDTH:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_col_width(o, v->blob, v->blob_len);
        case LVJB_PROP_CELL:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_cell(o, v->blob, v->blob_len);
        default: return false;
    }
}
static const lvjb_widget_vt vt_table = { &lv_table_class, table_create, table_set };

static lv_obj_t *scale_create(lv_obj_t *parent) { return lv_scale_create(parent); }
static bool scale_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    uint32_t id = lvjb_registry_id_of(o);
    switch (p) {
        case LVJB_PROP_SCALE_MODE:  lv_scale_set_mode(o, (lv_scale_mode_t)v->i32); return true;
        case LVJB_PROP_TICK_COUNT:  lv_scale_set_total_tick_count(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_MAJOR_EVERY: lv_scale_set_major_tick_every(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_LABEL_SHOW:  lv_scale_set_label_show(o, v->i32 != 0); return true;
        case LVJB_PROP_ANGLE_RANGE: lv_scale_set_angle_range(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_ROTATION:    lv_scale_set_rotation(o, v->i32); return true;
        /* range reuses the generic MIN/MAX props via explicit pair here */
        case LVJB_PROP_MIN_VALUE:   lv_scale_set_min_value(o, v->i32); return true;
        case LVJB_PROP_MAX_VALUE:   lv_scale_set_max_value(o, v->i32); return true;
        /* W5: widgets-demo parity */
        case LVJB_PROP_SCALE_TEXT_SRC:
            return v->type == LVJB_VT_STR &&
                   lvjb_display_scale_text(o, id, v->str, v->str_len);
        case LVJB_PROP_SCALE_POST_DRAW: lv_scale_set_post_draw(o, v->i32 != 0); return true;
        case LVJB_PROP_SCALE_SECTIONS:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_display_scale_sections(o, id, v->blob, v->blob_len);
        case LVJB_PROP_SCALE_NEEDLE:
            return lvjb_display_scale_needle(o, id, (uint32_t)v->i32);
        case LVJB_PROP_SCALE_NEEDLE_VALUE:
            /* W5c: prefer the owned LINE needle when one exists */
            if (lvjb_display_scale_line_needle_value(o, id, v->i32)) return true;
            return lvjb_display_scale_needle_value(o, id, v->i32);
        case LVJB_PROP_SCALE_LINE_NEEDLE:
            return lvjb_display_scale_line_needle(o, id, v->i32);
        default: return false;
    }
}
static const lvjb_widget_vt vt_scale = { &lv_scale_class, scale_create, scale_set };

/* SPAN (30) is the editable rich-text widget: refactored in place onto the
 * RichEdit implementation (lvjb_richedit.c, lesson 142). The old color-only
 * span_set/lvjb_display_spans path was unused and has been removed. */

static lv_obj_t *arclabel_create(lv_obj_t *parent) { return lv_arclabel_create(parent); }
static bool arclabel_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_TEXT: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            lv_arclabel_set_text(o, s);   /* LVGL copies */
            free(s);
            return true;
        }
        case LVJB_PROP_ARC_START:
            if (v->type != LVJB_VT_F32) return false;
            lv_arclabel_set_angle_start(o, v->f32); return true;
        case LVJB_PROP_ARC_SIZE:
            if (v->type != LVJB_VT_F32) return false;
            lv_arclabel_set_angle_size(o, v->f32); return true;
        case LVJB_PROP_ARC_RADIUS: lv_arclabel_set_radius(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_ARC_DIR:    lv_arclabel_set_dir(o, (lv_arclabel_dir_t)v->i32); return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_arclabel = { &lv_arclabel_class, arclabel_create, arclabel_set };

static lv_obj_t *led_create(lv_obj_t *parent) { return lv_led_create(parent); }
static bool led_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_BRIGHTNESS: lv_led_set_brightness(o, (uint8_t)v->i32); return true;
        case LVJB_PROP_LED_COLOR:
            lv_led_set_color(o, lv_color_make((v->i32 >> 16) & 0xFF,
                                              (v->i32 >> 8) & 0xFF, v->i32 & 0xFF));
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_led = { &lv_led_class, led_create, led_set };

/* spinner: TIME/ARC arrive independently; keep the other param sticky per obj */
static lv_obj_t *spinner_create(lv_obj_t *parent) { return lv_spinner_create(parent); }
static bool spinner_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p == LVJB_PROP_SPIN_TIME) { lv_spinner_set_anim_duration(o, (uint32_t)v->i32); return true; }
    if (p == LVJB_PROP_SPIN_ARC)  { lv_spinner_set_arc_sweep(o, (uint32_t)v->i32); return true; }
    return false;
}
static const lvjb_widget_vt vt_spinner = { &lv_spinner_class, spinner_create, spinner_set };

/* --- W4: media & code widgets ------------------------------------------------ */

static lv_obj_t *animimage_create(lv_obj_t *parent) { return lv_animimg_create(parent); }
static bool animimage_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_ANIM_FRAMES:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_media2_anim_frames(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
        case LVJB_PROP_ANIM_DURATION: lv_animimg_set_duration(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_ANIM_REPEAT:   lv_animimg_set_repeat_count(o, (uint32_t)v->i32); return true;
        case LVJB_PROP_ANIM_START:    if (v->i32) lv_animimg_start(o); return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_animimage = { &lv_animimg_class, animimage_create, animimage_set };

static lv_obj_t *imagebutton_create(lv_obj_t *parent) { return lv_imagebutton_create(parent); }
static bool imagebutton_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    if (p != LVJB_PROP_IMGBTN_SRC || v->type != LVJB_VT_BLOB) return false;
    return lvjb_media2_imgbtn_src(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
}
static const lvjb_widget_vt vt_imagebutton = { &lv_imagebutton_class, imagebutton_create, imagebutton_set };

static lv_obj_t *qrcode_create(lv_obj_t *parent) { return lv_qrcode_create(parent); }
static bool qrcode_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_QR_DATA: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            lv_qrcode_update(o, s, v->str_len);   /* LVGL copies the payload */
            free(s);
            return true;
        }
        case LVJB_PROP_QR_SIZE:  lv_qrcode_set_size(o, v->i32); return true;
        case LVJB_PROP_QR_DARK:
            lv_qrcode_set_dark_color(o, lv_color_make((v->i32>>16)&0xFF,(v->i32>>8)&0xFF,v->i32&0xFF));
            return true;
        case LVJB_PROP_QR_LIGHT:
            lv_qrcode_set_light_color(o, lv_color_make((v->i32>>16)&0xFF,(v->i32>>8)&0xFF,v->i32&0xFF));
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_qrcode = { &lv_qrcode_class, qrcode_create, qrcode_set };

static lv_obj_t *barcode_create(lv_obj_t *parent) { return lv_barcode_create(parent); }
static bool barcode_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_BC_DATA: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            lv_barcode_update(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_BC_SCALE: lv_barcode_set_scale(o, (uint16_t)v->i32); return true;
        case LVJB_PROP_BC_DIR:   lv_barcode_set_direction(o, (lv_dir_t)v->i32); return true;
        case LVJB_PROP_BC_DARK:
            lv_barcode_set_dark_color(o, lv_color_make((v->i32>>16)&0xFF,(v->i32>>8)&0xFF,v->i32&0xFF));
            return true;
        case LVJB_PROP_BC_LIGHT:
            lv_barcode_set_light_color(o, lv_color_make((v->i32>>16)&0xFF,(v->i32>>8)&0xFF,v->i32&0xFF));
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_barcode = { &lv_barcode_class, barcode_create, barcode_set };

static lv_obj_t *gif_create(lv_obj_t *parent) { return lv_gif_create(parent); }
static bool gif_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_GIF_SRC: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            lv_gif_set_src(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_GIF_RESTART: if (v->i32) lv_gif_restart(o); return true;
        case LVJB_PROP_GIF_PAUSE:
            if (v->i32) lv_gif_pause(o); else lv_gif_resume(o);
            return true;
        default: return false;
    }
}
static const lvjb_widget_vt vt_gif = { &lv_gif_class, gif_create, gif_set };

#if LV_USE_LOTTIE
static lv_obj_t *lottie_create(lv_obj_t *parent) { return lv_lottie_create(parent); }
static bool lottie_set(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_LOTTIE_SRC: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            lv_lottie_set_src_file(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_LOTTIE_SIZE:
            return v->type == LVJB_VT_BLOB &&
                   lvjb_media2_lottie_size(o, lvjb_registry_id_of(o), v->blob, v->blob_len);
        default: return false;
    }
}
static lvjb_widget_vt vt_lottie = { NULL, lottie_create, lottie_set };
#elif defined(LV_USE_DRAW_THORVG_GL) && LV_USE_DRAW_THORVG_GL
static lv_obj_t *lottie_gl_create_w(lv_obj_t *parent) { return lvjb_lottie_gl_create(parent); }
static bool lottie_gl_set_w(lv_obj_t *o, uint16_t p, const lvjb_value_view *v)
{
    switch (p) {
        case LVJB_PROP_LOTTIE_SRC: {
            if (v->type != LVJB_VT_STR) return false;
            char *s = dup_str(v);
            if (!s) return true;
            lvjb_lottie_gl_set_src_file(o, s);
            free(s);
            return true;
        }
        case LVJB_PROP_LOTTIE_SIZE: {
            if (v->type != LVJB_VT_BLOB || v->blob_len != 8) return false;
            int32_t w, h;
            memcpy(&w, v->blob, 4); memcpy(&h, v->blob + 4, 4);
            return lvjb_lottie_gl_set_size(o, w, h);
        }
        default: return false;
    }
}
static const lvjb_widget_vt vt_lottie = { &lv_canvas_class, lottie_gl_create_w, lottie_gl_set_w };
#endif /*LV_USE_LOTTIE*/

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
    [LVJB_WIDGET_CHART]        = &vt_chart,
    [LVJB_WIDGET_TABLE]        = &vt_table,
    [LVJB_WIDGET_SCALE]        = &vt_scale,
    [LVJB_WIDGET_SPAN]         = &lvjb_vt_richedit,
    [LVJB_WIDGET_ARCLABEL]     = &vt_arclabel,
    [LVJB_WIDGET_LED]          = &vt_led,
    [LVJB_WIDGET_SPINNER]      = &vt_spinner,
    [LVJB_WIDGET_ANIMIMAGE]    = &vt_animimage,
    [LVJB_WIDGET_IMAGEBUTTON]  = &vt_imagebutton,
    [LVJB_WIDGET_QRCODE]       = &vt_qrcode,
    [LVJB_WIDGET_BARCODE]      = &vt_barcode,
    [LVJB_WIDGET_GIF]          = &vt_gif,
#if LV_USE_LOTTIE || (defined(LV_USE_DRAW_THORVG_GL) && LV_USE_DRAW_THORVG_GL)
    [LVJB_WIDGET_LOTTIE]       = &vt_lottie,
#endif
    [LVJB_WIDGET_CANVAS]       = &vt_canvas,
};

const lvjb_widget_vt *lvjb_widget_vtable(uint16_t widget_type)
{
    if (widget_type >= sizeof(g_vtables) / sizeof(g_vtables[0])) return NULL;
    const lvjb_widget_vt *vt = g_vtables[widget_type];
#if LV_USE_LOTTIE
    /* lottie class resolved lazily via public API (see lottie_class_resolved) */
    if (vt == &vt_lottie && !vt_lottie.class_p)
        vt_lottie.class_p = lottie_class_resolved();
#endif
    return vt;
}