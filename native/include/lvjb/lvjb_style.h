/**
 * @file lvjb_style.h
 * @brief M4c style + layout descriptor appliers (BLOB props 24..31).
 *        Render thread only; pure LVGL calls, no allocation escapes.
 */
#ifndef LVJB_STYLE_H
#define LVJB_STYLE_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

bool lvjb_style_bg_grad(lv_obj_t *obj, const uint8_t *b, uint32_t len);
bool lvjb_style_shadow(lv_obj_t *obj, const uint8_t *b, uint32_t len);
bool lvjb_style_text(lv_obj_t *obj, const uint8_t *b, uint32_t len);
bool lvjb_style_ext(lv_obj_t *obj, const uint8_t *b, uint32_t len);
/** Binding selector space (low byte = part 0..5, high byte = state mask)
 *  -> lv_style_selector_t. Shared by STYLE_EXT and STYLE_CLEAR so both
 *  interpret StyleDescriptor.selector(part, stateMask) identically. */
lv_style_selector_t lvjb_style_selector(uint32_t sel);
/** Built-in montserrat font by size id (12..28); NULL if not compiled in.
 * Shared with the D1 native TEXT draw op. */
const lv_font_t *lvjb_style_font(uint8_t size);
bool lvjb_layout_flex(lv_obj_t *obj, const uint8_t *b, uint32_t len);
bool lvjb_layout_flex_item(lv_obj_t *obj, const uint8_t *b, uint32_t len);
bool lvjb_layout_grid(lv_obj_t *obj, uint32_t node_id, const uint8_t *b, uint32_t len);
bool lvjb_layout_grid_cell(lv_obj_t *obj, const uint8_t *b, uint32_t len);
/** Free grid track arrays owned for a node (registry remove hook). */
void lvjb_layout_forget(uint32_t node_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_STYLE_H */
