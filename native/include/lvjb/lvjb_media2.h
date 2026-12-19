/**
 * @file lvjb_media2.h
 * @brief W4 media payloads LVGL retains by pointer: animimage frame-src
 *        arrays and lottie draw buffers. Heap-owned per node, freed via
 *        lvjb_media2_forget (registry remove hook).
 */
#ifndef LVJB_MEDIA2_H
#define LVJB_MEDIA2_H

#include <stdint.h>
#include <stdbool.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** ANIM_FRAMES blob v1: ver u8 | pad u8 | count u16 |
 *  count * (len u16 | path utf8). Paths are LVGL fs paths ("A:..." or
 *  "J:..."); strings are heap-owned (lv_animimg keeps the array ptr). */
bool lvjb_media2_anim_frames(lv_obj_t *obj, uint32_t node_id,
                             const uint8_t *blob, uint32_t len);

/** LOTTIE_SIZE blob: w i32 | h i32. Allocates an aligned ARGB8888 draw
 *  buffer (heap-owned) and attaches it; re-send frees the old buffer. */
bool lvjb_media2_lottie_size(lv_obj_t *obj, uint32_t node_id,
                             const uint8_t *blob, uint32_t len);

/** Free per-node heap payloads (registry remove hook). */
void lvjb_media2_forget(uint32_t node_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_MEDIA2_H */