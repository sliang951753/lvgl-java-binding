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
    /* D1d: internal clip regions — apply to BOTH families until CLIP_END.
     * Replay renders the enclosed ops into an offscreen sub-layer clipped
     * to the rect (+ optional corner radius via lv_draw_mask_rect), then
     * blends it back. Nesting supported. Public API only (bar-widget
     * pattern: lv_draw_layer_create / lv_draw_mask_rect / lv_draw_layer). */
    LVJB_DL_CLIP_BEGIN = 10,
    LVJB_DL_CLIP_END   = 11,
    /* 12..15 reserved for future vector-family ops (e.g. FILL_GRAD) */
    /* D1: LVGL-native draw family (lv_draw_rect/arc/line/label/image).
     * Same blob, same compile-once/replay engine; ops 16+ dispatch to
     * LVGL's widget-grade rasterizers instead of ThorVG paths. */
    LVJB_DL_RECT       = 16,
    LVJB_DL_ARC        = 17,
    LVJB_DL_LINE       = 18,
    LVJB_DL_TEXT       = 19,
    LVJB_DL_IMAGE      = 20,
    /* D1e: complete the native draw family (append-only, wire v1).
     * 21 FILL_RECT   lv_draw_fill        (solid/grad rect, no border)
     * 22 BORDER      lv_draw_border      (side-selective border)
     * 23 BOX_SHADOW  lv_draw_box_shadow  (drop shadow for a rect)
     * 24 TRIANGLE    lv_draw_triangle    (3 precise points + grad)
     * 25 BLUR        lv_draw_blur        (backdrop blur region)
     * 26 MASK_RECT   lv_draw_mask_rect   (round/clear current layer)
     * 27 TEXT_EXT    lv_draw_label       (full options: wrap/decor/...)
     * 28 LINE_EXT    lv_draw_line        (dash pattern)
     * 29 FILL_GRAD   vector dsc gradient fill for the OPEN path
     *                (lv_draw_vector_dsc_set_fill_linear/radial_gradient) */
    LVJB_DL_FILL_RECT  = 21,
    LVJB_DL_BORDER     = 22,
    LVJB_DL_BOX_SHADOW = 23,
    LVJB_DL_TRIANGLE   = 24,
    LVJB_DL_BLUR       = 25,
    LVJB_DL_MASK_RECT  = 26,
    LVJB_DL_TEXT_EXT   = 27,
    LVJB_DL_LINE_EXT   = 28,
    LVJB_DL_FILL_GRAD  = 29,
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

/** D2: replay at an explicit origin (canvas buffer: 0,0). Same engine. */
void lvjb_vector_draw_into(lv_obj_t *obj, lv_layer_t *layer,
                           int32_t ox, int32_t oy);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_VECTOR_H */