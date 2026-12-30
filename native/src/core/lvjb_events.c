/**
 * @file lvjb_events.c
 * @brief Event trampolines: LVGL events -> compact ring records.
 *
 * Subscription is declarative (event_mask in CREATE/UPDATE). The applier
 * installs ONE generic trampoline per subscribed LVGL code; the trampoline
 * only encodes + pushes (no allocation, no Java calls).
 *
 * Echo suppression: while the applier applies Java-originated updates,
 * g_suppress_depth > 0 and trampolines drop records — prevents
 * VALUE_CHANGED feedback loops (design-events-and-vector.md §1.4).
 */
#include "lvjb/lvjb_events.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_registry.h"

#include <string.h>
#include <stdio.h>
#include <stdlib.h>

/* bit -> lv_event_code_t table (mirrors EventMask.java; append-only) */
static const struct { uint32_t bit; lv_event_code_t code; } g_map[] = {
    { 1u << 0, LV_EVENT_CLICKED },
    { 1u << 1, LV_EVENT_PRESSED },
    { 1u << 2, LV_EVENT_RELEASED },
    { 1u << 3, LV_EVENT_VALUE_CHANGED },
    { 1u << 4, LV_EVENT_LONG_PRESSED },
    { 1u << 5, LV_EVENT_KEY },
    { 1u << 6, LV_EVENT_FOCUSED },
    { 1u << 7, LV_EVENT_DEFOCUSED },
    { 1u << 8, LV_EVENT_CHECKED },
    { 1u << 9, LV_EVENT_UNCHECKED },
    { 1u << 10, LV_EVENT_READY },
    { 1u << 11, LV_EVENT_CANCEL },
    /* D0 (append-only): layout feedback + continuous pointer */
    { 1u << 14, LV_EVENT_SIZE_CHANGED },
    { 1u << 15, LV_EVENT_PRESSING },
    /* Chart primitives (append-only): scroll feedback */
    { 1u << 16, LV_EVENT_SCROLL },
};
#define MAP_LEN (sizeof(g_map) / sizeof(g_map[0]))

static int g_suppress_depth;

void lvjb_events_suppress_push(void) { g_suppress_depth++; }
void lvjb_events_suppress_pop(void) { if (g_suppress_depth > 0) g_suppress_depth--; }
bool lvjb_events_suppressed(void) { return g_suppress_depth > 0; }

/* per-object subscription state kept in a small side table keyed by obj */
typedef struct {
    lv_obj_t *obj;
    uint32_t java_id;
    uint32_t mask;
    bool hooked;      /* single ALL-codes trampoline registered on obj */
    bool local_coords; /* Phase 3: subtract obj screen coords from pointer x/y */
} sub_entry;

#define SUB_CAP 1024
static sub_entry g_subs[SUB_CAP];

static sub_entry *sub_find(lv_obj_t *obj)
{
    for (int i = 0; i < SUB_CAP; i++)
        if (g_subs[i].obj == obj) return &g_subs[i];
    return NULL;
}

static sub_entry *sub_alloc(lv_obj_t *obj)
{
    for (int i = 0; i < SUB_CAP; i++)
        if (!g_subs[i].obj) { g_subs[i].obj = obj; return &g_subs[i]; }
    return NULL;
}

static void trampoline(lv_event_t *e)
{
    lv_event_code_t code = lv_event_get_code(e);
    /* Focus / key feedback is interaction state OWNED by LVGL, not an echo
     * of a Java-set value (Java never sets focus directly — FOCUS_REQUEST is
     * a hint, LVGL decides the actual focused object). Report it even inside
     * the apply suppression window so group focus changes reach Java. */
    bool focus_feedback = (code == LV_EVENT_FOCUSED ||
                           code == LV_EVENT_DEFOCUSED ||
                           code == LV_EVENT_KEY);
    if (g_suppress_depth > 0 && !focus_feedback) return;
    lv_obj_t *obj = lv_event_get_current_target(e);
    sub_entry *s = sub_find(obj);
    if (!s) return;
    /* H1: ONE ALL-codes hook per object; the mask filters HERE. The old
     * per-code registrations all shared (trampoline, user_data=NULL), so
     * lv_obj_remove_event_cb_with_user_data — which removes ALL matching
     * dsc, not the first — tore down every subscription when one bit was
     * unsubscribed. Mask-only sync has no LVGL event-list churn at all. */
    uint32_t bit = 0;
    if (code == LV_EVENT_FOCUSED) {
        if (lv_obj_has_class(obj, &lv_textarea_class) || (s->mask & LVJB_EV_KEY) != 0)
            lvjb_events_note_key_target(obj);
    }
    for (size_t i = 0; i < MAP_LEN; i++)
        if (g_map[i].code == code) { bit = g_map[i].bit; break; }
    if (!bit || !(s->mask & bit)) return;

    lvjb_event_rec rec;
    memset(&rec, 0, sizeof rec);
    rec.event_code = (uint16_t)code;
    rec.node_id = s->java_id;
    rec.timestamp_ms = lv_tick_get();

    switch (code) {
        case LV_EVENT_PRESSED:
        case LV_EVENT_PRESSING:
        case LV_EVENT_RELEASED:
        case LV_EVENT_CLICKED: {
            lv_indev_t *indev = lv_indev_active();
            /* Plan Item 3: keypad/encoder LV_KEY_ENTER synthesizes PRESSED/CLICKED with
             * point (0,0) -> negative local coords on POINTER_LOCAL widgets. Suppress
             * non-pointer synthetic pointer events when local_coords is requested
             * (regular buttons with local_coords=false still fire CLICKED on Enter). */
            if (s->local_coords && indev && lv_indev_get_type(indev) != LV_INDEV_TYPE_POINTER)
                return;
            rec.record_type = LVJB_REC_INPUT;
            if (indev) {
                lv_point_t p;
                lv_indev_get_point(indev, &p);
                if (s->local_coords) {
                    lv_area_t coords;
                    lv_obj_get_coords(obj, &coords);
                    rec.payload0 = p.x - coords.x1;
                    rec.payload1 = p.y - coords.y1;
                } else {
                    rec.payload0 = p.x;
                    rec.payload1 = p.y;
                }
            }
            break;
        }
        case LV_EVENT_VALUE_CHANGED:
            rec.record_type = LVJB_REC_VALUE;
            /* payload: new int value when the widget exposes one */
            if (lv_obj_has_class(obj, &lv_slider_class))
                rec.payload0 = lv_slider_get_value(obj);
            else if (lv_obj_has_class(obj, &lv_arc_class))
                rec.payload0 = lv_arc_get_value(obj);
            else if (lv_obj_has_class(obj, &lv_bar_class))
                rec.payload0 = lv_bar_get_value(obj);
            else if (lv_obj_has_class(obj, &lv_dropdown_class))
                rec.payload0 = (int32_t)lv_dropdown_get_selected(obj);
            else if (lv_obj_has_class(obj, &lv_roller_class))
                rec.payload0 = (int32_t)lv_roller_get_selected(obj);
            else if (lv_obj_has_class(obj, &lv_spinbox_class))
                rec.payload0 = lv_spinbox_get_value(obj);
            else if (lv_obj_has_class(obj, &lv_buttonmatrix_class))
                rec.payload0 = (int32_t)lv_buttonmatrix_get_selected_button(obj);
            else if (lv_obj_has_class(obj, &lv_tabview_class))
                rec.payload0 = (int32_t)lv_tabview_get_tab_active(obj);
            break;
        case LV_EVENT_CHECKED:
        case LV_EVENT_UNCHECKED:
            rec.record_type = LVJB_REC_VALUE;
            rec.payload0 = lv_obj_has_state(obj, LV_STATE_CHECKED) ? 1 : 0;
            break;
        case LV_EVENT_KEY: {
            rec.record_type = LVJB_REC_INPUT;
            lv_indev_t *indev = lv_indev_active();
            if (indev) rec.payload0 = (int32_t)lv_indev_get_key(indev);
            break;
        }
        case LV_EVENT_SIZE_CHANGED:
            /* D0: layout feedback for self-drawn canvases (Compose/SwiftUI
             * Canvas size). payload = CURRENT width/height (the event param
             * is the previous area; Java wants present truth). Java-set
             * sizes fire inside the apply suppression window and are
             * dropped as echoes; layout-computed sizes fire during
             * lv_obj_update_layout / refresh AFTER apply and land here. */
            rec.record_type = LVJB_REC_SIZE;
            rec.payload0 = lv_obj_get_width(obj);
            rec.payload1 = lv_obj_get_height(obj);
            break;
        case LV_EVENT_SCROLL:
            /* Scroll feedback (REC_SCROLL): current scroll offsets. The
             * event fires on the SCROLLED object; overlays anchored to
             * its content subtract these (lv_chart draw_series_line does
             * x_ofs -= scroll_left). Coalescible like SIZE. */
            rec.record_type = LVJB_REC_SCROLL;
            rec.payload0 = lv_obj_get_scroll_x(obj);
            rec.payload1 = lv_obj_get_scroll_y(obj);
            break;
        default:
            rec.record_type = LVJB_REC_INPUT;
            break;
    }
    /* D0: continuous streams (pointer moves, intermediate layout sizes)
     * are coalescible — full ring drops the newest, final RELEASED /
     * post-layout settle always lands (H1 drop-newest contract). */
    bool coalescible = (code == LV_EVENT_PRESSING || code == LV_EVENT_SIZE_CHANGED
                        || code == LV_EVENT_SCROLL);
    lvjb_bridge_emit_event(&rec, coalescible);
}

void lvjb_events_sync(lv_obj_t *obj, uint32_t java_id, uint32_t mask)
{
    sub_entry *s = sub_find(obj);
    if (!s) {
        if (!mask) return;
        s = sub_alloc(obj);
        if (!s) return;
        s->mask = 0;
        s->hooked = false;
    }
    s->java_id = java_id;
    /* H1: register ONE ALL-codes hook on first subscription; never remove
     * per-code (see trampoline comment). Unsubscribe = mask update only. */
    if (mask && !s->hooked) {
        lv_obj_add_event_cb(obj, trampoline, LV_EVENT_ALL, NULL);
        s->hooked = true;
    }
    s->mask = mask;
    if (!mask) {
        /* keep the hook installed but inert (mask=0 filters everything);
         * forget() on delete releases the slot. Removing the hook here
         * would be safe too, but keeping it makes re-subscribe O(1). */
        s->java_id = 0;
    }
}

void lvjb_events_set_local(lv_obj_t *obj, bool local)
{
    sub_entry *s = sub_find(obj);
    if (!s) {
        if (!local) return;
        s = sub_alloc(obj);
        if (!s) return;
        s->mask = 0;
        s->hooked = false;
        s->java_id = 0;
    }
    s->local_coords = local;
}

static lv_obj_t *g_last_key_target = NULL;

static bool is_key_input_obj(lv_obj_t *obj)
{
    if (!obj) return false;
    return lv_obj_has_class(obj, &lv_textarea_class)
           || (lvjb_events_mask_of(obj) & LVJB_EV_KEY) != 0;
}

void lvjb_events_note_key_target(lv_obj_t *obj)
{
    if (is_key_input_obj(obj)) g_last_key_target = obj;
}

lv_obj_t *lvjb_events_last_key_target(void)
{
    return g_last_key_target;
}

void lvjb_events_forget(lv_obj_t *obj)
{
    if (g_last_key_target == obj) g_last_key_target = NULL;
    sub_entry *s = sub_find(obj);
    if (s) { s->obj = NULL; s->mask = 0; s->java_id = 0; s->hooked = false; s->local_coords = false; }
}

uint32_t lvjb_events_mask_of(lv_obj_t *obj)
{
    sub_entry *s = sub_find(obj);
    return s ? s->mask : 0;
}