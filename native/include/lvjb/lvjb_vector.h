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
    /* D3: complete the vector family (append-only, wire v1).
     * 30 ARC_TO        lv_vector_path_arc_to       (SVG-style elliptical arc)
     * 31 APPEND_RECT   lv_vector_path_append_rectangle (closed subpath)
     * 32 APPEND_CIRCLE lv_vector_path_append_circle    (closed subpath)
     * 33 APPEND_ARC    lv_vector_path_append_arc       (pie optional)
     * 34 FILL_RULE     set_fill_rule / set_fill_units (persistent fill state)
     * 35 FILL_IMAGE    set_fill_image  (picture-filled path; A:/J:/C: src)
     * 36 FILL_TRANS    set_fill_transform (gradient/pattern matrix)
     * 37 STROKE_EXT    dash pattern + miter limit (persistent stroke state)
     * 38 STROKE_GRAD   stroke linear/radial gradient (+spread/stops)
     * 39 STROKE_TRANS  set_stroke_transform
     * 40 BLEND_MODE    set_blend_mode (SW: 0/4/5/6/7; others fall back)
     * 41 CLEAR_AREA    vector_dsc_clear_area (solid rect in current fill) */
    LVJB_DL_ARC_TO       = 30,
    LVJB_DL_APPEND_RECT  = 31,
    LVJB_DL_APPEND_CIRCLE= 32,
    LVJB_DL_APPEND_ARC   = 33,
    LVJB_DL_FILL_RULE    = 34,
    LVJB_DL_FILL_IMAGE   = 35,
    LVJB_DL_FILL_TRANS   = 36,
    LVJB_DL_STROKE_EXT   = 37,
    LVJB_DL_STROKE_GRAD  = 38,
    LVJB_DL_STROKE_TRANS = 39,
    LVJB_DL_BLEND_MODE   = 40,
    LVJB_DL_CLEAR_AREA   = 41,
    /* D0 (append-only): transform state stack (Compose withTransform /
     * SwiftUI GraphicsContext value-copy semantics). SAVE pushes the
     * current user matrix, RESTORE pops. Scope = vector family; native
     * ops stay absolute (Java DrawScope folds translation at encode). */
    LVJB_DL_SAVE         = 42,
    LVJB_DL_RESTORE      = 43,
    /* U1 demo fix (append-only): stroke WITHOUT the implicit close chord.
     * Same payload as STROKE (f32 width | u32 argb | u8 cap | u8 join).
     * Replay flushes the open path BEFORE appending LV_VECTOR_PATH_OP_CLOSE,
     * so gauge arcs / open polylines stroke end-to-end with no chord. */
    LVJB_DL_STROKE_OPEN  = 44,
    /* Phase 2 (append-only): arbitrary-size TTF text with fallback chain,
     * honoring the current DrawScope transform (translate/rotate/scale).
     * Payload: f32 x | f32 y | u16 font_size | u8 align | u8 style |
     *          u32 argb | str family_csv | str text */
    LVJB_DL_TEXT_TTF     = 45,
    /* Phase 3 (append-only): procedural tiled pattern fill clipped to the
     * current vector path via ThorVG CLIP_PATH (honors transforms).
     * Payload: u8 pattern_id (1..8) | u8 scale (1..8) | u16 pad |
     *          u32 fg_argb | u32 bg_argb */
    LVJB_DL_FILL_PATTERN = 46,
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