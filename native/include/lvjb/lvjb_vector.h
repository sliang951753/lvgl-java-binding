/**
 * @file lvjb_vector.h
 * @brief Retained display-list cache + replay (render thread only).
 */
#ifndef LVJB_VECTOR_H
#define LVJB_VECTOR_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* command op codes (mirror DisplayList.java wire v1) */
enum {
    LVJB_DL_PATH_BEGIN = 1,
    LVJB_DL_MOVE_TO    = 2,
    LVJB_DL_LINE_TO    = 3,
    LVJB_DL_QUAD_TO    = 4,
    LVJB_DL_CUBIC_TO   = 5,
    LVJB_DL_CLOSE      = 6,
    LVJB_DL_FILL       = 7,
    LVJB_DL_STROKE     = 8,
    LVJB_DL_TRANSFORM  = 9,
    /* 10..15 reserved for future vector-family ops (e.g. FILL_GRAD) */
    /* D1: LVGL-native draw family (lv_draw_rect/arc/line/label/image).
     * Same blob, same compile-once/replay engine; ops 16+ dispatch to
     * LVGL's widget-grade rasterizers instead of ThorVG paths. */
    LVJB_DL_RECT       = 16,
    LVJB_DL_ARC        = 17,
    LVJB_DL_LINE       = 18,
    LVJB_DL_TEXT       = 19,
    LVJB_DL_IMAGE      = 20,
};

/** Compile (or reuse by content hash) + attach to node; invalidates obj. */
void lvjb_vector_set_display_list(uint32_t node_id, const uint8_t *bytes, uint32_t len);

/** 6 x F32 affine (a b c d e f); animates without geometry re-send. */
void lvjb_vector_set_transform(uint32_t node_id, const uint8_t *bytes, uint32_t len);

/** Drop cache entry (node deleted). */
void lvjb_vector_forget(uint32_t node_id);

/** Diagnostics/tests: node has a compiled list attached. */
bool lvjb_vector_has(uint32_t node_id);

/** Replay into the current layer (call from LV_EVENT_DRAW_MAIN). */
void lvjb_vector_draw(lv_obj_t *obj, lv_layer_t *layer);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_VECTOR_H */