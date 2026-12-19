/**
 * @file lvjb_nav.h
 * @brief W2 navigation widgets: tabview/tileview/msgbox/calendar helpers.
 *
 * Container kinds (TAB_PAGE/TILE) materialize LVGL-internal objects at
 * CREATE time and register them under the Java node id, so children
 * parent to them through the normal registry path.
 *
 * Calendar highlighted dates are kept BY POINTER in LVGL -> heap-owned
 * per node here, freed via lvjb_nav_forget (registry remove hook).
 */
#ifndef LVJB_NAV_H
#define LVJB_NAV_H

#include <stdint.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** CREATE helper for TAB_PAGE: parent must be a tabview.
 * name may be NULL/empty (tab label set later via TEXT prop). */
lv_obj_t *lvjb_nav_tab_page(lv_obj_t *tabview, const char *name);

/** CREATE helper for TILE: parent must be a tileview. */
lv_obj_t *lvjb_nav_tile(lv_obj_t *tileview, uint8_t col, uint8_t row, lv_dir_t dir);

/** TILE_DESC blob (col u8|row u8|dir u8|pad u8): re-position an existing
 * tile (tiles are created with defaults at CREATE; this updates pos/dir). */
bool lvjb_nav_tile_desc(lv_obj_t *tile, const uint8_t *blob, uint32_t len);

/** ACTIVE_TILE blob (col u8|row u8): switch tileview by grid index. */
bool lvjb_nav_active_tile(lv_obj_t *tv, const uint8_t *blob, uint32_t len);

/** CAL_TODAY / CAL_SHOWN blob: year u16 | month u8 | day-or-pad u8. */
bool lvjb_nav_cal_date(lv_obj_t *cal, bool today, const uint8_t *blob, uint32_t len);

/** CAL_HEADER: 0 none (no-op), 1 arrow, 2 dropdown. Adds once per node. */
bool lvjb_nav_cal_header(lv_obj_t *cal, uint32_t node_id, int32_t kind);

/** CAL_HIGHLIGHT blob v1: ver|pad|count u16|count*(year u16,month u8,day u8).
 * Heap-owned array (LVGL keeps the pointer). */
bool lvjb_nav_cal_highlight(lv_obj_t *cal, uint32_t node_id,
                            const uint8_t *blob, uint32_t len);

/** MSG_BUTTONS STR: "\n"-joined footer button labels (adds in order). */
bool lvjb_nav_msg_buttons(lv_obj_t *mbox, const char *str, uint32_t len);

/** Free heap-owned payloads for a node (registry remove hook). */
void lvjb_nav_forget(uint32_t node_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_NAV_H */