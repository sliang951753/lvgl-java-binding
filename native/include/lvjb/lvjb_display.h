/**
 * @file lvjb_display.h
 * @brief W3 data-display widgets: chart series / table cells / spans.
 *
 * Chart series are LVGL-owned (add_series allocates inside the chart);
 * the binding keeps per-node series lists so SERIES re-sends replace
 * cleanly (remove old series first). Values are copied by LVGL into the
 * series array, so wire-buffer pointers are safe.
 *
 * SPANS blob replaces the whole spangroup content: delete existing spans
 * then add new ones with per-span text color (font comes from the node's
 * TEXT_STYLE/FONT props — spans inherit the group style by default).
 */
#ifndef LVJB_DISPLAY_H
#define LVJB_DISPLAY_H

#include <stdint.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** SERIES blob v1 (header 10B): ver u8 | axis u8 | count u16 | pad u16 |
 * argb u32 | count * i32 values. Replaces ALL series with this one.
 * v2 (W5): ver u8=2 | nser u8 | count u16 | pad u16 |
 *          nser * (axis u8 | pad u8 | pad u16 | argb u32) |
 *          nser * count * i32 values (series-major). Replaces ALL. */
bool lvjb_display_series(lv_obj_t *chart, uint32_t node_id,
                         const uint8_t *blob, uint32_t len);

/** CHART_AXIS blob: axis u8 | pad u8 | pad u16 | min i32 | max i32. */
bool lvjb_display_chart_axis(lv_obj_t *chart, const uint8_t *blob, uint32_t len);

/** DIV_LINES blob: hdiv u16 | vdiv u16. */
bool lvjb_display_div_lines(lv_obj_t *chart, const uint8_t *blob, uint32_t len);

/** COL_WIDTH blob: col u16 | pad u16 | width i32. */
bool lvjb_display_col_width(lv_obj_t *table, const uint8_t *blob, uint32_t len);

/** CELL blob: row u16 | col u16 | ctrl u8 | pad u8 | len u16 | utf8. */
bool lvjb_display_cell(lv_obj_t *table, const uint8_t *blob, uint32_t len);

/** SPANS blob v1: ver u8 | pad u8 | count u16 |
 * count * (argb u32 | len u16 | utf8). Replaces all spans. */
bool lvjb_display_spans(lv_obj_t *group, const uint8_t *blob, uint32_t len);

/** Free per-node series bookkeeping (registry remove hook). */
void lvjb_display_forget(uint32_t node_id);

/* --- Chart primitives (append-only): data-domain readback ---------------- */

/** CHART_GET_POINTS (150) pull: emit REC_CHART_POINTS records describing
 *  the layout + data domain (ChartProxy shape). Header code 0 (point_cnt,
 *  content w), geometry code 1 (content h, type), series code 2+idx
 *  (packed y-range, ARGB color). Returns false for non-charts. */
bool lvjb_display_chart_get_points(lv_obj_t *chart, uint32_t node_id);

/** CHART_PRESSED (151) subscription switch. While on, the chart's press
 *  events emit REC_CHART_PRESSED (index, first-series value); release
 *  emits index -1. Installs ONE event cb per chart (idempotent). */
bool lvjb_display_chart_pressed(lv_obj_t *chart, uint32_t node_id, bool on);

/** CHART_AREA_FILL (prop 152): bitmask, bit i = fade-fill under series i.
 *  Drawn in the chart's own draw pass (DRAW_TASK_ADDED, official demo shape)
 *  from the live line points — same frame/coords/scroll as the line. */
bool lvjb_display_chart_area_fill(lv_obj_t *chart, uint32_t node_id, uint32_t mask);

/** CHART_CURSOR (prop 156): BLOB argb u32 | dir u32. Lazily creates ONE cursor
 *  per chart (color + direction); re-send is idempotent. Cursor dies with chart. */
bool lvjb_display_chart_cursor(lv_obj_t *chart, uint32_t node_id,
                               const uint8_t *blob, uint32_t len);
/** CHART_CURSOR_POINT (prop 157): BLOB series u32 | point_id i32. Sticks the
 *  cursor to a data point (line + marker); point_id -1 detaches. */
bool lvjb_display_chart_cursor_point(lv_obj_t *chart, uint32_t node_id,
                                     const uint8_t *blob, uint32_t len);
/** CHART_CURSOR_POS (prop 158): BLOB x i32 | y i32. Free cursor positioning. */
bool lvjb_display_chart_cursor_pos(lv_obj_t *chart, uint32_t node_id,
                                   const uint8_t *blob, uint32_t len);
/** CHART_CURSOR_STYLE (prop 159): BLOB 28B line/point style on LV_PART_CURSOR. */
bool lvjb_display_chart_cursor_style(lv_obj_t *chart, uint32_t node_id,
                                     const uint8_t *blob, uint32_t len);
/** CHART_GESTURE (prop 160): subscribe swipe gestures (LVJB_REC_GESTURE, dir). */
bool lvjb_display_chart_gesture(lv_obj_t *chart, uint32_t node_id, bool on);

/* --- W5: scale content (append-only) --- */

/** SCALE_TEXT_SRC: "\n"-joined labels -> heap-owned NULL-terminated array
 *  (LVGL keeps the pointer). Re-send replaces; forget frees. */
bool lvjb_display_scale_text(lv_obj_t *scale, uint32_t node_id,
                             const char *str, uint32_t len);

/** SCALE_SECTIONS blob v1: ver u8 | pad u8 | count u16 |
 *  count * (min i32 | max i32 | argb u32). One-shot per node (LVGL has
 *  no remove-section API); re-send is rejected. */
bool lvjb_display_scale_sections(lv_obj_t *scale, uint32_t node_id,
                                 const uint8_t *blob, uint32_t len);

/** Register the needle IMAGE child by node id (0 = unregister). */
bool lvjb_display_scale_needle(lv_obj_t *scale, uint32_t node_id, uint32_t needle_id);

/** Drive the registered needle to a value (lv_scale_set_image_needle_value). */
bool lvjb_display_scale_needle_value(lv_obj_t *scale, uint32_t node_id, int32_t value);

/** W5c: create/resize an owned LINE needle child (len px). Value via 140. */
bool lvjb_display_scale_line_needle(lv_obj_t *scale, uint32_t node_id, int32_t len);
bool lvjb_display_scale_line_needle_value(lv_obj_t *scale, uint32_t node_id, int32_t value);

/** W5d: last driven needle value (anim current-value readback). */
bool lvjb_display_scale_last_needle_value(uint32_t node_id, int32_t *out);

/** Free scale text/section bookkeeping (registry remove hook). */
void lvjb_display_scale_forget(uint32_t node_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_DISPLAY_H */