/**
 * @file lvjb_media.h
 * @brief W0 image/line widget props with heap-owned payloads.
 *
 * LINE_POINTS arrays must OUTLIVE the setter call (LVGL keeps the
 * pointer), so they are heap-owned per node and freed on replace/delete
 * via lvjb_media_forget() from the registry remove hook (same pattern
 * as grid tracks in lvjb_style.c).
 *
 * IMG_PIVOT blob: x i32 | y i32 (8 bytes, no version header — fixed pair).
 * LINE_POINTS blob v1: ver u8=1 | pad u8 | count u16 | count * (f32 x, f32 y).
 * Points are float (lv_point_precise_t with LV_USE_FLOAT=1).
 */
#ifndef LVJB_MEDIA_H
#define LVJB_MEDIA_H

#include <stdint.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** IMG_PIVOT blob -> lv_image_set_pivot. */
bool lvjb_media_pivot(lv_obj_t *obj, const uint8_t *blob, uint32_t len);

/** LINE_POINTS blob -> heap-owned array + lv_line_set_points_mutable. */
bool lvjb_media_line_points(lv_obj_t *obj, uint32_t node_id,
                            const uint8_t *blob, uint32_t len);

/** Free heap-owned payloads for a node (registry remove hook). */
void lvjb_media_forget(uint32_t node_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_MEDIA_H */