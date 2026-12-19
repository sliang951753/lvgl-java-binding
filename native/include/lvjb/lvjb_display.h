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
 * argb u32 | count * i32 values. Replaces ALL series with this one. */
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

#ifdef __cplusplus
}
#endif
#endif /* LVJB_DISPLAY_H */