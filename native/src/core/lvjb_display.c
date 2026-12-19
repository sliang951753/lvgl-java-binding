/**
 * @file lvjb_display.c
 * @brief W3: chart series bookkeeping + table/span blob decoding.
 */
#include "lvjb/lvjb_display.h"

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
static uint32_t __attribute__((noinline)) d_u32(dcur *c)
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
typedef struct {
    uint32_t node_id;               /* 0 = empty */
    lv_chart_series_t *series;      /* single series per v1 blob */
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
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

void lvjb_display_forget(uint32_t node_id)
{
    chart_ent *e = chart_slot(node_id, false);
    if (!e || e->node_id != node_id) return;
    /* series memory dies with the chart object itself; just drop tracking */
    e->series = NULL; e->node_id = 0;
}

bool lvjb_display_series(lv_obj_t *chart, uint32_t node_id,
                         const uint8_t *blob, uint32_t len)
{
    if (len < 10) return false;
    dcur c = { blob, blob + len, false };
    uint8_t ver = d_u8(&c);
    uint8_t axis = d_u8(&c);
    uint16_t count = d_u16(&c);
    d_u16(&c);
    uint32_t argb = d_u32(&c);   /* header = 10B */
    if (c.bad || ver != 1 || count == 0 || axis > LV_CHART_AXIS_SECONDARY_X)
        return false;
    if (len != (uint32_t)(10 + 4 * count)) return false;

    chart_ent *e = chart_slot(node_id, true);
    if (!e) { fprintf(stderr, "lvjb: chart cache full\n"); return false; }
    if (e->series) lv_chart_remove_series(chart, e->series);
    lv_chart_series_t *ser = lv_chart_add_series(chart, d_color(argb),
                                                 (lv_chart_axis_t)axis);
    if (!ser) return false;
    /* index-addressed fill: set_next_value is a circular cursor and
     * would rotate data once start_point wraps; SERIES is a full
     * declarative replacement, so write by id instead.
     * Lesson 14 redux: NEVER interleave cursor reads with other calls
     * in the same statement sequence — argument evaluation order is
     * unspecified. Decode fully first, then apply. */
    int32_t vals[512];
    if (count > 512) return false;
    /* explicit LE assembly from the ORIGINAL blob pointer: cursor-based
     * reads here got miscompiled (clang 21 -O2, Termux); index math is
     * immune and the length precheck above bounds every access */
    for (uint16_t i = 0; i < count; i++) {
        const uint8_t *q = blob + 10 + 4u * i;
        vals[i] = (int32_t)((uint32_t)q[0] | (uint32_t)q[1] << 8 |
                            (uint32_t)q[2] << 16 | (uint32_t)q[3] << 24);
    }
    for (uint16_t i = 0; i < count; i++)
        lv_chart_set_series_value_by_id(chart, ser, i, vals[i]);
    e->series = ser;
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
    int32_t mn = (int32_t)d_u32(&c);
    int32_t mx = (int32_t)d_u32(&c);
    if (c.bad || axis > LV_CHART_AXIS_SECONDARY_X) return false;
    lv_chart_set_axis_range(chart, (lv_chart_axis_t)axis, mn, mx);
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