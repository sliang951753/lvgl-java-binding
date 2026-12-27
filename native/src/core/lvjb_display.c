/**
 * @file lvjb_display.c
 * @brief W3: chart series bookkeeping + table/span blob decoding.
 */
#include "lvjb/lvjb_display.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_events.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

/* --- LE cursor (sequential reads only) ------------------------------------ */

typedef struct { const uint8_t *p, *end; bool bad; } dcur;

static uint8_t d_u8(dcur *c)
{
    if (c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}
static uint16_t d_u16(dcur *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | c->p[1] << 8); c->p += 2; return v;
}
static uint32_t d_u32(dcur *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v;
    memcpy(&v, c->p, 4);
    c->p += 4; return v;
}

static lv_color_t d_color(uint32_t argb)
{
    return lv_color_make((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
}

/* --- chart series bookkeeping ---------------------------------------------- */

/* LVGL owns series memory; we track which series belong to which node so
 * a SERIES re-send can remove the previous ones first. */
#define CHART_SER_CAP 8
typedef struct {
    uint32_t node_id;               /* 0 = empty */
    lv_chart_series_t *series[CHART_SER_CAP];
    uint8_t nser;
    /* Chart primitives: per-axis declared y range (public LVGL has no
     * range getter; CHART_AXIS is the only writer, mirror it here).
     * Default matches lv_chart constructor: 0..100. */
    int32_t ymin[2], ymax[2];
    bool range_set[2];
    /* CHART_PRESSED subscription state */
    bool pressed_on;
    int32_t last_pressed;           /* dedupe; -2 = never reported */
    int32_t last_x;                 /* last emitted plot-relative pixel x (drag-to-pan) */
    /* CHART_AREA_FILL: bit i = fade-fill series i (see lvjb_display.c cb) */
    uint32_t fill_mask;
    bool fill_on;                   /* DRAW_TASK_ADDED cb installed */
    /* CHART_CURSOR: one lazily-created cursor per chart (dies with the chart) */
    lv_chart_cursor_t *cursor;
    /* CHART_GESTURE: LV_EVENT_GESTURE cb installed (swipe-to-pan feedback) */
    bool gesture_on;
} chart_ent;

#define CHART_CAP 32
static chart_ent g_charts[CHART_CAP];

static chart_ent *chart_slot(uint32_t node_id, bool alloc)
{
    chart_ent *free_slot = NULL;
    for (int i = 0; i < CHART_CAP; i++) {
        if (g_charts[i].node_id == node_id) return &g_charts[i];
        if (!free_slot && !g_charts[i].node_id) free_slot = &g_charts[i];
    }
    if (alloc && free_slot) {
        memset(free_slot, 0, sizeof *free_slot);
        free_slot->node_id = node_id;
        free_slot->ymax[0] = 100;   /* lv_chart constructor defaults */
        free_slot->ymax[1] = 100;
        free_slot->last_pressed = -2;
        return free_slot;
    }
    return NULL;
}

void lvjb_display_forget(uint32_t node_id)
{
    chart_ent *e = chart_slot(node_id, false);
    if (!e || e->node_id != node_id) return;
    /* series memory dies with the chart object itself; just drop tracking */
    memset(e, 0, sizeof *e);
}

static int32_t rd_i32_at(const uint8_t *p)
{
    return (int32_t)((uint32_t)p[0] | (uint32_t)p[1] << 8 |
                     (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24);
}

bool lvjb_display_series(lv_obj_t *chart, uint32_t node_id,
                         const uint8_t *blob, uint32_t len)
{
    if (len < 6) return false;
    uint8_t ver = blob[0];
    uint8_t nser; uint16_t count; uint32_t hdr_len;
    if (ver == 1) {
        nser = 1;
        count = (uint16_t)(blob[2] | blob[3] << 8);
        hdr_len = 10;
        if (len != 10u + 4u * count) return false;
        if (blob[1] > LV_CHART_AXIS_SECONDARY_X) return false;
    } else if (ver == 2) {
        nser = blob[1];
        count = (uint16_t)(blob[2] | blob[3] << 8);
        hdr_len = 6u + 8u * nser;
        if (nser == 0 || nser > CHART_SER_CAP) return false;
        if (len != hdr_len + 4u * nser * count) return false;
        for (uint8_t s = 0; s < nser; s++)
            if (blob[6 + 8u * s] > LV_CHART_AXIS_SECONDARY_X) return false;
    } else {
        return false;
    }
    if (count == 0 || count > 512) return false;

    chart_ent *e = chart_slot(node_id, true);
    if (!e) { fprintf(stderr, "lvjb: chart cache full\n"); return false; }
    /* full declarative replace: drop ALL previous series first */
    for (uint8_t s = 0; s < e->nser; s++)
        if (e->series[s]) lv_chart_remove_series(chart, e->series[s]);
    memset(e->series, 0, sizeof e->series);
    e->nser = 0;

    /* index-addressed fill: set_next_value is a circular cursor and
     * would rotate data once start_point wraps; SERIES is a full
     * declarative replacement, so write by id instead.
     * Lesson 14 redux: explicit LE assembly from the ORIGINAL blob
     * pointer (cursor reads got miscompiled, clang 21 -O2 Termux);
     * the length prechecks above bound every access. */
    for (uint8_t s = 0; s < nser; s++) {
        uint8_t axis; uint32_t argb; uint32_t val_base;
        if (ver == 1) {
            axis = blob[1];
            argb = (uint32_t)rd_i32_at(blob + 6);
            val_base = 10;
        } else {
            const uint8_t *sh = blob + 6 + 8u * s;
            axis = sh[0];
            argb = (uint32_t)rd_i32_at(sh + 4);
            val_base = hdr_len + 4u * count * s;
        }
        lv_chart_series_t *ser = lv_chart_add_series(chart, d_color(argb),
                                                     (lv_chart_axis_t)axis);
        if (!ser) return false;
        for (uint16_t i = 0; i < count; i++)
            lv_chart_set_series_value_by_id(chart, ser, i,
                                            rd_i32_at(blob + val_base + 4u * i));
        e->series[s] = ser;
        e->nser++;
    }
    lv_chart_refresh(chart);
    return true;
}

bool lvjb_display_chart_axis(lv_obj_t *chart, const uint8_t *blob, uint32_t len)
{
    if (len != 12) return false;
    dcur c = { blob, blob + len, false };
    uint8_t axis = d_u8(&c);
    d_u8(&c);
    d_u16(&c);
    /* explicit LE assembly from the original blob pointer: cursor-chained
     * reads of these two i32s miscompiled on clang 21 -O2 Termux (lesson 14
     * redux — same failure mode as the SERIES fill loop above). Bounds are
     * prechecked (len == 12), offsets fixed by the CHART_AXIS wire format. */
    int32_t mn = rd_i32_at(blob + 4);
    int32_t mx = rd_i32_at(blob + 8);
    if (c.bad || axis > LV_CHART_AXIS_SECONDARY_X) return false;
    lv_chart_set_axis_range(chart, (lv_chart_axis_t)axis, mn, mx);
    /* mirror the declared range: public LVGL has no range getter and the
     * ChartProxy readback needs the data domain (CHART_AXIS is the only
     * writer of y ranges in this binding). */
    if (axis == LV_CHART_AXIS_PRIMARY_Y || axis == LV_CHART_AXIS_SECONDARY_Y) {
        chart_ent *e = chart_slot(lvjb_registry_id_of(chart), true);
        if (e) {
            int a = axis == LV_CHART_AXIS_SECONDARY_Y ? 1 : 0;
            e->ymin[a] = mn; e->ymax[a] = mx; e->range_set[a] = true;
        }
    }
    return true;
}

/* --- Chart primitives: data-domain readback (ChartProxy shape) ------------
 * SwiftUI chartXSelection / Vico ChartLayoutContext equivalent: C reports
 * layout + domain parameters, Java converts value<->pixel both ways. No
 * per-point pixel dump — the mapping is linear and public LVGL getters
 * cover everything except the y range (mirrored above). */

static void chart_emit(uint32_t node_id, uint16_t code, int32_t p0, int32_t p1,
                       uint16_t rec_type)
{
    lvjb_event_rec rec;
    memset(&rec, 0, sizeof rec);
    rec.record_type = rec_type;
    rec.event_code = code;
    rec.node_id = node_id;
    rec.payload0 = p0;
    rec.payload1 = p1;
    rec.timestamp_ms = lv_tick_get();
    lvjb_bridge_emit_event(&rec, false);
}

bool lvjb_display_chart_get_points(lv_obj_t *chart, uint32_t node_id)
{
    if (!lv_obj_has_class(chart, &lv_chart_class)) return false;
    /* Explicitly-requested layout feedback is NOT a Java echo: the pull
     * forces layout inside the apply suppression window, and the FIRST
     * settle of subscribed objects (canvases waiting on SIZE_CHANGED)
     * fires exactly here — suppressed, those records never re-fire
     * (coords already settled) and canvases stay stuck at their default
     * size. Lift suppression around the layout pass only; the readback
     * records below bypass the trampoline anyway. */
    lvjb_events_suppress_pop();
    lv_obj_update_layout(chart);
    lvjb_events_suppress_push();
    chart_ent *e = chart_slot(node_id, true);
    if (!e) return false;
    uint32_t cnt = lv_chart_get_point_count(chart);
    int32_t w = lv_obj_get_content_width(chart);
    int32_t h = lv_obj_get_content_height(chart);
    /* header: point count + content width */
    chart_emit(node_id, 0, (int32_t)cnt, w, LVJB_REC_CHART_POINTS);
    /* geometry: content height + chart type */
    chart_emit(node_id, 1, h, (int32_t)lv_chart_get_type(chart), LVJB_REC_CHART_POINTS);
    /* per series: OBJECT-box origin offsets (pad_left/top + border) so
     * Java overlays can map content-local ChartProxy coords onto the
     * chart's object box; then y domain (packed, bias 32768) + ARGB. */
    {
        int32_t bw = lv_obj_get_style_border_width(chart, LV_PART_MAIN);
        int32_t pl = lv_obj_get_style_pad_left(chart, LV_PART_MAIN) + bw;
        int32_t pt = lv_obj_get_style_pad_top(chart, LV_PART_MAIN) + bw;
        chart_emit(node_id, 2, pl, pt, LVJB_REC_CHART_POINTS);
    }
    lv_chart_series_t *ser = NULL;
    uint32_t idx = 0;
    while ((ser = lv_chart_get_series_next(chart, ser)) != NULL && idx < CHART_SER_CAP) {
        lv_color_t c = lv_chart_get_series_color(chart, ser);
        uint32_t argb = 0xFF000000u | ((uint32_t)c.red << 16)
                      | ((uint32_t)c.green << 8) | (uint32_t)c.blue;
        int a = 0;   /* primary y; secondary-axis series: read via axis sec */
        int32_t mn = e->ymin[a], mx = e->ymax[a];
        if (mn < -32768 || mn > 32767 || mx < -32768 || mx > 32767) return false;
        /* u32 assembly then one cast: the signed-shift chain miscompiled on
         * clang 21 -O2 Termux (lesson 14 family — high half came out 0). */
        uint32_t packed = (((uint32_t)(mn + 32768)) << 16)
                        | ((uint32_t)(mx + 32768) & 0xFFFFu);
        chart_emit(node_id, (uint16_t)(3 + idx), (int32_t)packed, (int32_t)argb,
                   LVJB_REC_CHART_POINTS);
        idx++;
    }
    return true;
}

/* Pressed-point feedback: ONE ALL-codes cb per subscribed chart. LVGL's
 * chart already computes pressed_point_id on PRESSED/PRESSING and clears
 * it on RELEASED (lv_chart.c:938-952); we read it back AFTER the class
 * handler ran (event cb order: class constructor cb first, then added
 * cbs) and emit the DATA-DOMAIN index. Pixel positions are Java's job
 * (ChartProxy.xOf). Dedupe on index; RELEASE always emits -1 once. */
static void chart_pressed_cb(lv_event_t *e)
{
    /* target, NOT current_target: indicator/item presses BUBBLE to the
     * chart MAIN object where the subscription lives; current_target
     * would be the child (wrong registry id, missed feedback). */
    lv_obj_t *obj = lv_event_get_target(e);
    lv_event_code_t code = lv_event_get_code(e);
    if (code != LV_EVENT_PRESSED && code != LV_EVENT_PRESSING
            && code != LV_EVENT_RELEASED && code != LV_EVENT_PRESS_LOST
            && code != LV_EVENT_VALUE_CHANGED)
        return;
    uint32_t id = lvjb_registry_id_of(obj);
    chart_ent *ent = chart_slot(id, false);
    if (!ent || ent->node_id != id || !ent->pressed_on) return;
    int32_t idx;
    int32_t x_rel = 0;   /* plot-relative pixel x, for drag-to-pan */
    if (code == LV_EVENT_RELEASED || code == LV_EVENT_PRESS_LOST) {
        /* review r4: PRESS_LOST fires when a press is stolen by scroll
         * takeover or dragged out of bounds (no RELEASED follows) — reset
         * exactly like RELEASED or the ring/bubble sticks on screen. */
        idx = -1;
    } else {
        /* PRESSED / PRESSING / VALUE_CHANGED: compute the nearest point from the
         * LIVE indev pointer so the cursor follows a DRAG. LVGL's chart only
         * updates pressed_point_id on PRESSED (lv_chart.c:935), not PRESSING, so
         * reading it back would freeze the cursor at the initial press. Replicate
         * get_index_from_x (LINE/CURVE/BAR) via public API. */
        lv_indev_t *indev = lv_indev_active();
        uint32_t cnt = lv_chart_get_point_count(obj);
        if (indev && cnt > 0) {
            lv_point_t p; lv_indev_get_point(indev, &p);
            lv_area_t a; lv_obj_get_coords(obj, &a);
            int32_t w = lv_obj_get_content_width(obj);
            int32_t pad_left = lv_obj_get_style_pad_left(obj, LV_PART_MAIN);
            int32_t x = p.x - a.x1 - pad_left + lv_obj_get_scroll_left(obj);
            x_rel = x;
            lv_chart_type_t type = lv_chart_get_type(obj);
            if (x < 0) idx = 0;
            else if (x > w) idx = (int32_t)cnt - 1;
            else if (type == LV_CHART_TYPE_BAR || type == LV_CHART_TYPE_STACKED)
                idx = (int32_t)(((int64_t)x * cnt) / w);
            else if (type == LV_CHART_TYPE_LINE || type == LV_CHART_TYPE_CURVE)
                idx = (int32_t)(((int64_t)x * (cnt - 1) + w / 2) / w);
            else {
                uint32_t pp = lv_chart_get_pressed_point(obj);
                idx = (pp == LV_CHART_POINT_NONE) ? -1 : (int32_t)pp;
            }
            if (idx >= (int32_t)cnt) idx = (int32_t)cnt - 1;
        } else {
            uint32_t pp = lv_chart_get_pressed_point(obj);
            idx = (pp == LV_CHART_POINT_NONE) ? -1 : (int32_t)pp;
        }
    }
    /* Dedupe on (index, pixel-x): a drag that pans the window can keep the same
     * decimated index while x moves, so x alone must still emit (drag-to-pan). */
    if (idx == ent->last_pressed && x_rel == ent->last_x) return;
    ent->last_pressed = idx;
    ent->last_x = x_rel;
    /* payload1 carries the plot-relative pixel x (the data value is recoverable
     * Java-side from the decimated array); this drives drag-to-pan + cursor. */
    chart_emit(id, 0, idx, x_rel, LVJB_REC_CHART_PRESSED);
}

bool lvjb_display_chart_pressed(lv_obj_t *chart, uint32_t node_id, bool on)
{
    if (!lv_obj_has_class(chart, &lv_chart_class)) return false;
    chart_ent *e = chart_slot(node_id, true);
    if (!e) return false;
    if (on && !e->pressed_on) {
        lv_obj_add_event_cb(chart, chart_pressed_cb, LV_EVENT_ALL, NULL);
        e->last_pressed = -2;
    }
    /* off: keep the cb installed (cheap, gated by pressed_on) — removing
     * by fn pointer would also strip unrelated ALL-codes cbs. */
    e->pressed_on = on;
    if (!on) e->last_pressed = -2;
    return true;
}

/* --- CHART_CURSOR: a declarative crosshair / value cursor ------------------
 * LVGL owns the cursor object (lv_chart_add_cursor); we track one per chart so
 * re-sends don't leak duplicates. The cursor dies with the chart object. */
bool lvjb_display_chart_cursor(lv_obj_t *chart, uint32_t node_id,
                               const uint8_t *blob, uint32_t len)
{
    if (len < 8) return false;
    if (!lv_obj_has_class(chart, &lv_chart_class)) return false;
    chart_ent *e = chart_slot(node_id, true);
    if (!e) return false;
    uint32_t argb = (uint32_t)rd_i32_at(blob);
    uint32_t dir  = (uint32_t)rd_i32_at(blob + 4);
    if (!e->cursor) {
        lv_color_t c = lv_color_make((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
        e->cursor = lv_chart_add_cursor(chart, c, (lv_dir_t)dir);
    }
    return e->cursor != NULL;
}

bool lvjb_display_chart_cursor_point(lv_obj_t *chart, uint32_t node_id,
                                     const uint8_t *blob, uint32_t len)
{
    if (len < 8) return false;
    chart_ent *e = chart_slot(node_id, false);
    if (!e || e->node_id != node_id || !e->cursor) return false;
    uint32_t ser_idx = (uint32_t)rd_i32_at(blob);
    int32_t point_id = rd_i32_at(blob + 4);
    lv_chart_series_t *ser = (ser_idx < e->nser) ? e->series[ser_idx] : NULL;
    lv_chart_set_cursor_point(chart, e->cursor, ser,
                              point_id < 0 ? LV_CHART_POINT_NONE : (uint32_t)point_id);
    return true;
}

bool lvjb_display_chart_cursor_pos(lv_obj_t *chart, uint32_t node_id,
                                   const uint8_t *blob, uint32_t len)
{
    if (len < 8) return false;
    chart_ent *e = chart_slot(node_id, false);
    if (!e || e->node_id != node_id || !e->cursor) return false;
    lv_point_t p = { rd_i32_at(blob), rd_i32_at(blob + 4) };
    lv_chart_set_cursor_pos(chart, e->cursor, &p);
    return true;
}

/* CHART_CURSOR_STYLE: LVGL draws the cursor line + point from LV_PART_CURSOR
 * styles (lv_chart.c draw_cursors). Expose line width/opa/dash + point
 * size/radius/opa; the color still comes from CHART_CURSOR. */
bool lvjb_display_chart_cursor_style(lv_obj_t *chart, uint32_t node_id,
                                     const uint8_t *blob, uint32_t len)
{
    if (len < 28) return false;
    if (!lv_obj_has_class(chart, &lv_chart_class)) return false;
    int32_t lw = rd_i32_at(blob), lo = rd_i32_at(blob + 4);
    int32_t dw = rd_i32_at(blob + 8), dg = rd_i32_at(blob + 12);
    int32_t ps = rd_i32_at(blob + 16), pr = rd_i32_at(blob + 20);
    int32_t po = rd_i32_at(blob + 24);
    lv_obj_set_style_line_width(chart, lw, LV_PART_CURSOR);
    lv_obj_set_style_line_opa(chart, (lv_opa_t)lo, LV_PART_CURSOR);
    lv_obj_set_style_line_dash_width(chart, dw, LV_PART_CURSOR);
    lv_obj_set_style_line_dash_gap(chart, dg, LV_PART_CURSOR);
    lv_obj_set_style_width(chart, ps, LV_PART_CURSOR);   /* point marker size */
    lv_obj_set_style_radius(chart, pr, LV_PART_CURSOR);
    lv_obj_set_style_bg_opa(chart, (lv_opa_t)po, LV_PART_CURSOR);
    lv_obj_invalidate(chart);
    return true;
}

/* CHART_GESTURE: a fast horizontal flick emits its direction so the app can pan
 * the time window. A slow drag still drives CHART_PRESSED (cursor). */
static void chart_gesture_cb(lv_event_t *e)
{
    lv_obj_t *obj = lv_event_get_target(e);
    if (lv_event_get_code(e) != LV_EVENT_GESTURE) return;
    uint32_t id = lvjb_registry_id_of(obj);
    chart_ent *ent = chart_slot(id, false);
    if (!ent || ent->node_id != id || !ent->gesture_on) return;
    lv_indev_t *indev = lv_indev_active();
    if (!indev) return;
    lv_dir_t dir = lv_indev_get_gesture_dir(indev);
    if (dir == LV_DIR_NONE) return;
    chart_emit(id, 0, (int32_t)dir, 0, LVJB_REC_GESTURE);
}

bool lvjb_display_chart_gesture(lv_obj_t *chart, uint32_t node_id, bool on)
{
    if (!lv_obj_has_class(chart, &lv_chart_class)) return false;
    chart_ent *e = chart_slot(node_id, true);
    if (!e) return false;
    if (on && !e->gesture_on)
        lv_obj_add_event_cb(chart, chart_gesture_cb, LV_EVENT_GESTURE, NULL);
    e->gesture_on = on;
    return true;
}

/* --- CHART_AREA_FILL: fade fill under series lines -------------------------
 * SwiftUI AreaMark.foregroundStyle(LinearGradient) / Compose drawBehind
 * equivalent: the fill is a declarative style OF THE SERIES, drawn in the
 * chart's OWN draw pass via LV_EVENT_DRAW_TASK_ADDED (official widgets-demo
 * shape, lv_demo_widgets_analytics.c chart_event_cb). It consumes the very
 * points array the line task consumes, in the same frame with the same
 * coords/scroll — desync is impossible by construction. Pure C: no upcall,
 * no Java at draw time, no mirrored state. */
static void chart_area_fill_cb(lv_event_t *e)
{
    lv_obj_t *obj = lv_event_get_target(e);
    uint32_t id = lvjb_registry_id_of(obj);
    chart_ent *ent = chart_slot(id, false);
    if (!ent || ent->node_id != id || !ent->fill_mask) return;

    lv_draw_task_t *task = lv_event_get_param(e);
    lv_draw_dsc_base_t *base = lv_draw_task_get_draw_dsc(task);
    lv_draw_line_dsc_t *line = lv_draw_task_get_line_dsc(task);
    if (base->part != LV_PART_ITEMS || !line || line->point_cnt < 2) return;

    /* id1 counts DOWN over series (lv_chart.c draw_series_line walks
     * LV_LL_READ_BACK = creation order reversed). Public LVGL has neither
     * a hidden getter nor a series index; our bookkeeping IS the creation
     * order and this binding never hides series (SERIES is a full
     * declarative replace), so index ent->series by id1 directly. */
    if (base->id1 >= ent->nser || !ent->series[base->id1]) return;
    uint32_t idx = base->id1;
    if (!(ent->fill_mask & (1u << idx))) return;
    lv_color_t col = lv_chart_get_series_color(obj, ent->series[idx]);

    lv_area_t oc; lv_obj_get_coords(obj, &oc);
    int32_t full_h = lv_obj_get_height(obj);
    if (full_h <= 0) return;

    for (uint32_t i = 0; i + 1 < line->point_cnt; i++) {
        lv_point_precise_t p1 = line->points[i], p2 = line->points[i + 1];
        /* gaps in the data (POINT_NONE) break the fill like they break the line */
        if (p1.x == LV_DRAW_LINE_POINT_NONE || p1.y == LV_DRAW_LINE_POINT_NONE ||
            p2.x == LV_DRAW_LINE_POINT_NONE || p2.y == LV_DRAW_LINE_POINT_NONE)
            continue;
        int32_t ylo = (int32_t)LV_MIN(p1.y, p2.y);
        int32_t yhi = (int32_t)LV_MAX(p1.y, p2.y);
        int32_t fu = (ylo - oc.y1) * 255 / full_h;
        int32_t fl = (yhi - oc.y1) * 255 / full_h;
        if (fu < 0) fu = 0; if (fu > 255) fu = 255;
        if (fl < 0) fl = 0; if (fl > 255) fl = 255;

        /* triangle between the segment and its lower endpoint's horizontal */
        lv_draw_triangle_dsc_t tri;
        lv_draw_triangle_dsc_init(&tri);
        tri.p[0].x = (int32_t)p1.x; tri.p[0].y = (int32_t)p1.y;
        tri.p[1].x = (int32_t)p2.x; tri.p[1].y = (int32_t)p2.y;
        tri.p[2].x = (int32_t)(p1.y < p2.y ? p1.x : p2.x);
        tri.p[2].y = yhi;
        tri.grad.dir = LV_GRAD_DIR_VER;
        tri.grad.stops[0].color = col;
        tri.grad.stops[0].opa = (lv_opa_t)(255 - fu);
        tri.grad.stops[0].frac = 0;
        tri.grad.stops[1].color = col;
        tri.grad.stops[1].opa = (lv_opa_t)(255 - fl);
        tri.grad.stops[1].frac = 255;
        lv_draw_triangle(base->layer, &tri);

        /* rect from the lower endpoint down to the object bottom */
        lv_draw_rect_dsc_t rect;
        lv_draw_rect_dsc_init(&rect);
        rect.bg_grad.dir = LV_GRAD_DIR_VER;
        rect.bg_grad.stops[0].color = col;
        rect.bg_grad.stops[0].frac = 0;
        rect.bg_grad.stops[0].opa = (lv_opa_t)(255 - fl);
        rect.bg_grad.stops[1].color = col;
        rect.bg_grad.stops[1].frac = 255;
        rect.bg_grad.stops[1].opa = 0;
        lv_area_t ra;
        ra.x1 = (int32_t)LV_MIN(p1.x, p2.x);
        ra.x2 = (int32_t)LV_MAX(p1.x, p2.x);
        ra.y1 = yhi;
        ra.y2 = oc.y2;
        if (ra.y2 >= ra.y1) lv_draw_rect(base->layer, &rect, &ra);
    }
}

bool lvjb_display_chart_area_fill(lv_obj_t *chart, uint32_t node_id, uint32_t mask)
{
    if (!lv_obj_has_class(chart, &lv_chart_class)) return false;
    chart_ent *e = chart_slot(node_id, true);
    if (!e) return false;
    e->fill_mask = mask;
    if (mask && !e->fill_on) {
        lv_obj_add_event_cb(chart, chart_area_fill_cb, LV_EVENT_DRAW_TASK_ADDED, NULL);
        e->fill_on = true;
    }
    /* review r4: gate event delivery on the mask. With mask=0 the cb stays
     * installed (gated by fill_mask) but LVGL must STOP emitting
     * DRAW_TASK_ADDED for every task each frame — pure wasted work. */
    lv_obj_set_send_draw_task_events(chart, mask != 0);
    /* mask=0 keeps the cb installed, gated by fill_mask (same policy as
     * CHART_PRESSED: removal by fn pointer could strip unrelated cbs). */
    lv_obj_invalidate(chart);
    return true;
}

bool lvjb_display_div_lines(lv_obj_t *chart, const uint8_t *blob, uint32_t len)
{
    if (len != 4) return false;
    uint16_t h = (uint16_t)(blob[0] | blob[1] << 8);
    uint16_t v = (uint16_t)(blob[2] | blob[3] << 8);
    lv_chart_set_div_line_count(chart, h, v);
    return true;
}

/* --- table ------------------------------------------------------------------ */

bool lvjb_display_col_width(lv_obj_t *table, const uint8_t *blob, uint32_t len)
{
    if (len != 8) return false;
    dcur c = { blob, blob + len, false };
    uint16_t col = d_u16(&c);
    d_u16(&c);
    int32_t w = (int32_t)d_u32(&c);
    if (c.bad) return false;
    lv_table_set_column_width(table, col, w);
    return true;
}

bool lvjb_display_cell(lv_obj_t *table, const uint8_t *blob, uint32_t len)
{
    if (len < 8) return false;
    dcur c = { blob, blob + len, false };
    uint16_t row = d_u16(&c);
    uint16_t col = d_u16(&c);
    uint8_t ctrl = d_u8(&c);
    d_u8(&c);
    uint16_t n = d_u16(&c);
    if (c.bad || c.p + n > c.end) return false;
    char *txt = malloc((size_t)n + 1);
    if (!txt) return false;
    memcpy(txt, c.p, n); txt[n] = '\0';
    lv_table_set_cell_value(table, row, col, txt);   /* LVGL copies */
    free(txt);
    if (ctrl) lv_table_set_cell_ctrl(table, row, col, (lv_table_cell_ctrl_t)ctrl);
    return true;
}

/* --- spans -------------------------------------------------------------------- */

bool lvjb_display_spans(lv_obj_t *group, const uint8_t *blob, uint32_t len)
{
    if (len < 4) return false;
    dcur c = { blob, blob + len, false };
    uint8_t ver = d_u8(&c);
    d_u8(&c);
    uint16_t count = d_u16(&c);
    if (c.bad || ver != 1 || count == 0) return false;

    /* replace: delete existing spans (LVGL frees their text) */
    while (lv_spangroup_get_span_count(group) > 0) {
        lv_span_t *first = lv_spangroup_get_child(group, 0);
        if (!first) break;
        lv_spangroup_delete_span(group, first);
    }
    for (uint16_t i = 0; i < count; i++) {
        uint32_t argb = d_u32(&c);
        uint16_t n = d_u16(&c);
        if (c.bad || c.p + n > c.end) return false;
        char *txt = malloc((size_t)n + 1);
        if (!txt) return false;
        memcpy(txt, c.p, n); txt[n] = '\0';
        c.p += n;
        lv_span_t *span = lv_spangroup_add_span(group);
        if (!span) { free(txt); return false; }
        lv_span_set_text(span, txt);                 /* LVGL copies */
        free(txt);
        lv_style_t *st = lv_span_get_style(span);
        lv_style_set_text_color(st, d_color(argb));
    }
    lv_spangroup_refresh(group);
    return true;
}

/* --- W5: scale text src / sections / needle -----------------------------------
 * LVGL keeps text_src and section styles BY POINTER -> heap-owned per node,
 * freed on forget. Sections are replaced wholesale on re-send (there is no
 * remove-section API; we reset the scale's section list by re-adding). */

typedef struct {
    uint32_t node_id;                  /* 0 = empty */
    char **text;                       /* NULL-terminated, heap */
    lv_style_t *sec_styles;            /* 3 per section: main/indicator/items */
    lv_scale_section_t **secs;
    uint16_t sec_count;                /* allocated slots (incl. parked tail) */
    uint16_t sec_active;               /* live prefix; tail parked at (0,0) */
    uint32_t needle_id;                /* registered needle IMAGE node */
    lv_obj_t *line_needle;             /* owned LINE needle child (W5c) */
    int32_t line_len;
    int32_t needle_value;              /* last driven value (W5d anim readback) */
    bool needle_value_set;
} scale_ent;

#define SCALE_CAP 16
static scale_ent g_scales[SCALE_CAP];

static scale_ent *scale_slot(uint32_t node_id, bool alloc)
{
    scale_ent *free_slot = NULL;
    for (int i = 0; i < SCALE_CAP; i++) {
        if (g_scales[i].node_id == node_id) return &g_scales[i];
        if (!free_slot && !g_scales[i].node_id) free_slot = &g_scales[i];
    }
    if (alloc && free_slot) {
        memset(free_slot, 0, sizeof *free_slot);
        free_slot->node_id = node_id;
        return free_slot;
    }
    return NULL;
}

static void scale_text_free(scale_ent *e)
{
    if (!e->text) return;
    for (char **p = e->text; *p; p++) free(*p);
    free(e->text);
    e->text = NULL;
}

static void scale_secs_free(scale_ent *e)
{
    /* LVGL scale has no remove-section API; sections die with the obj.
     * We only own the styles + pointer array. */
    if (e->sec_styles) {
        for (uint16_t i = 0; i < e->sec_active * 3; i++)
            lv_style_reset(&e->sec_styles[i]);
    }
    free(e->sec_styles); e->sec_styles = NULL;
    free(e->secs); e->secs = NULL;
    e->sec_count = 0; e->sec_active = 0;
}

void lvjb_display_scale_forget(uint32_t node_id)
{
    scale_ent *e = scale_slot(node_id, false);
    if (!e || e->node_id != node_id) return;
    scale_text_free(e);
    scale_secs_free(e);
    e->node_id = 0; e->needle_id = 0;
    e->line_needle = NULL; e->line_len = 0;   /* child dies with the scale */
    e->needle_value = 0; e->needle_value_set = false;
}

/* W5c: LINE needle — no image asset needed. The line is an owned CHILD of
 * the scale (dies with it); length re-send re-poses with the last value. */
bool lvjb_display_scale_line_needle(lv_obj_t *scale, uint32_t node_id, int32_t len)
{
    scale_ent *e = scale_slot(node_id, true);
    if (!e) return false;
    if (!e->line_needle) {
        e->line_needle = lv_line_create(scale);
        if (!e->line_needle) return false;
        lv_obj_set_style_line_width(e->line_needle, 4, LV_PART_MAIN);
        lv_obj_set_style_line_color(e->line_needle, lv_color_hex(0x333333), LV_PART_MAIN);
        lv_obj_set_style_line_rounded(e->line_needle, true, LV_PART_MAIN);
        lv_obj_remove_flag(e->line_needle, LV_OBJ_FLAG_CLICKABLE);
    }
    e->line_len = len;
    /* review P1: length re-send re-poses with the LAST value, not 0 —
     * responsive resize must not snap the needle to the range start. */
    lv_scale_set_line_needle_value(scale, e->line_needle, len,
                                   e->needle_value_set ? e->needle_value : 0);
    return true;
}

bool lvjb_display_scale_line_needle_value(lv_obj_t *scale, uint32_t node_id, int32_t value)
{
    scale_ent *e = scale_slot(node_id, false);
    if (!e || e->node_id != node_id || !e->line_needle) return false;
    lv_scale_set_line_needle_value(scale, e->line_needle, e->line_len, value);
    e->needle_value = value; e->needle_value_set = true;
    return true;
}

/* W5d: anim readback — LVGL has no needle-value getter; the last driven
 * value is the rendered truth (both needle paths record it). */
bool lvjb_display_scale_last_needle_value(uint32_t node_id, int32_t *out)
{
    scale_ent *e = scale_slot(node_id, false);
    if (!e || e->node_id != node_id || !e->needle_value_set) return false;
    *out = e->needle_value;
    return true;
}

bool lvjb_display_scale_text(lv_obj_t *scale, uint32_t node_id,
                             const char *str, uint32_t len)
{
    if (!str || len == 0) return false;
    /* split "\n"-joined labels; LVGL wants a NULL-terminated char*[] and
     * keeps the POINTER — heap-owned until replace/forget. */
    uint32_t n = 1;
    for (uint32_t i = 0; i < len; i++) if (str[i] == '\n') n++;
    char **arr = calloc((size_t)n + 1, sizeof(char *));
    if (!arr) return false;
    uint32_t ai = 0, start = 0;
    for (uint32_t i = 0; i <= len; i++) {
        if (i == len || str[i] == '\n') {
            uint32_t seg = i - start;
            arr[ai] = malloc((size_t)seg + 1);
            if (!arr[ai]) goto oom;
            memcpy(arr[ai], str + start, seg); arr[ai][seg] = '\0';
            ai++;
            start = i + 1;
        }
    }
    arr[ai] = NULL;
    scale_ent *e = scale_slot(node_id, true);
    if (!e) goto oom;
    lv_scale_set_text_src(scale, (const char **)arr);
    scale_text_free(e);
    e->text = arr;
    return true;
oom:
    for (char **p = arr; *p; p++) free(*p);
    free(arr);
    return false;
}

bool lvjb_display_scale_sections(lv_obj_t *scale, uint32_t node_id,
                                 const uint8_t *blob, uint32_t len)
{
    if (len < 4) return false;
    dcur c = { blob, blob + len, false };
    uint8_t ver = d_u8(&c);
    d_u8(&c);
    uint16_t count = d_u16(&c);
    if (c.bad || ver != 1 || count == 0 || count > 16) return false;
    if (len != (uint32_t)(4 + 12 * count)) return false;
    /* decode + validate EVERYTHING before touching live state: a bad blob
     * must leave the old sections/styles intact (no detach, no free). */
    int32_t mn[16], mx[16];
    lv_color_t col[16];
    for (uint16_t i = 0; i < count; i++) {
        mn[i] = (int32_t)d_u32(&c);
        mx[i] = (int32_t)d_u32(&c);
        col[i] = d_color(d_u32(&c));
    }
    if (c.bad) return false;
    scale_ent *e = scale_slot(node_id, true);
    if (!e) return false;
    /* allocate new storage FIRST; on OOM the old state stays live */
    lv_style_t *styles = calloc((size_t)count * 3, sizeof(lv_style_t));
    if (!styles) return false;
    lv_scale_section_t **secs = e->secs;
    uint16_t old_count = e->sec_count;
    if (count > old_count) {
        lv_scale_section_t **ns = realloc(secs, count * sizeof(lv_scale_section_t *));
        if (!ns) { free(styles); return false; }
        secs = ns;
    }
    /* add any new section objects BEFORE detaching old styles; LVGL has no
     * remove-section API, surplus slots stay parked at (0,0). */
    for (uint16_t i = old_count; i < count; i++) {
        secs[i] = lv_scale_add_section(scale);
        if (!secs[i]) {
            /* roll back: park the freshly added ones, keep old state */
            for (uint16_t j = old_count; j < i; j++) {
                lv_scale_set_section_range(scale, secs[j], 0, 0);
                secs[j] = NULL;
            }
            e->secs = secs;      /* array may have grown; slots NULL-safe */
            free(styles);
            return false;
        }
    }
    /* W5d: re-send REPLACES. Detach old styles (all slots incl. parked
     * tail), then reset ONLY the live prefix — sec_count is the historic
     * max slot count, sec_styles holds sec_active*3 entries (review P0:
     * looping old_count*3 here read past the array after a shrink). */
    for (uint16_t i = 0; i < old_count; i++) {
        if (!secs[i]) continue;
        lv_scale_set_section_range(scale, secs[i], 0, 0);
        lv_scale_set_section_style_main(scale, secs[i], NULL);
        lv_scale_set_section_style_indicator(scale, secs[i], NULL);
        lv_scale_set_section_style_items(scale, secs[i], NULL);
    }
    if (e->sec_styles) {
        for (uint16_t i = 0; i < e->sec_active * 3; i++)
            lv_style_reset(&e->sec_styles[i]);
        free(e->sec_styles);
    }
    for (uint16_t i = 0; i < count; i++) {
        lv_style_t *sm = &styles[i * 3], *si = &styles[i * 3 + 1], *st = &styles[i * 3 + 2];
        lv_style_init(sm); lv_style_init(si); lv_style_init(st);
        lv_style_set_arc_width(sm, 8);
        lv_style_set_arc_color(sm, col[i]);
        lv_style_set_line_width(si, 4); lv_style_set_line_color(si, col[i]);
        lv_style_set_line_width(st, 4); lv_style_set_line_color(st, col[i]);
        lv_scale_set_section_range(scale, secs[i], mn[i], mx[i]);
        lv_scale_set_section_style_main(scale, secs[i], sm);
        lv_scale_set_section_style_indicator(scale, secs[i], si);
        lv_scale_set_section_style_items(scale, secs[i], st);
    }
    e->sec_styles = styles; e->secs = secs;
    e->sec_count = count > old_count ? count : old_count;
    e->sec_active = count;   /* live prefix; parked tail is invisible */
    return true;
}

bool lvjb_display_scale_needle(lv_obj_t *scale, uint32_t node_id, uint32_t needle_id)
{
    scale_ent *e = scale_slot(node_id, true);
    if (!e) return false;
    if (needle_id == 0) { e->needle_id = 0; return true; }
    lv_obj_t *img = lvjb_registry_get(needle_id);
    if (!img || !lv_obj_has_class(img, &lv_image_class)) return false;
    e->needle_id = needle_id;
    return true;
}

bool lvjb_display_scale_needle_value(lv_obj_t *scale, uint32_t node_id, int32_t value)
{
    scale_ent *e = scale_slot(node_id, false);
    if (!e || e->node_id != node_id || !e->needle_id) return false;
    lv_obj_t *img = lvjb_registry_get(e->needle_id);
    if (!img) return false;
    lv_scale_set_image_needle_value(scale, img, value);
    e->needle_value = value; e->needle_value_set = true;
    return true;
}