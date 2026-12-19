/**
 * @file lvjb_canvas.h
 * @brief D2: CANVAS widget — buffered draw target reusing the display-list
 *        engine, plus buffer-as-image export ("C:<name>"). Render thread only.
 */
#ifndef LVJB_CANVAS_H
#define LVJB_CANVAS_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** CANVAS_BUFFER (118): BLOB ver u8|cf u8|pad u16|w i32|h i32 (12B).
 * Allocates an aligned ARGB8888 draw buf, attaches it, clears to transparent,
 * and re-renders the retained display list (if any) into it. */
bool lvjb_canvas_buffer(lv_obj_t *obj, uint32_t node_id,
                        const uint8_t *blob, uint32_t len);

/** CANVAS_CLEAR (119): U32 ARGB. Fill the buffer; drop the retained list. */
bool lvjb_canvas_clear(lv_obj_t *obj, uint32_t node_id, uint32_t argb);

/** CANVAS_EXPORT (120): STR name. Register the buffer as image "C:<name>"
 * (empty name = unregister). The export holds a ref on the buffer; deleting
 * the canvas unregisters the name and drops the ref — in-flight image users
 * keep the pixels alive until their last close (asset-table discipline). */
bool lvjb_canvas_export(lv_obj_t *obj, uint32_t node_id,
                        const char *name, uint32_t name_len);

/** DISPLAY_LIST routing: compile via the shared engine, then render into
 * the canvas buffer once (init_layer/replay/finish_layer). Returns false
 * if the node has no buffer yet (Java must send CANVAS_BUFFER first). */
bool lvjb_canvas_display_list(lv_obj_t *obj, uint32_t node_id,
                              const uint8_t *blob, uint32_t len);

/** Registry remove hook: unregister export + free the draw buf. */
void lvjb_canvas_forget(uint32_t node_id);

/** Resolve "C:<name>" to the exported image dsc (NULL if unknown).
 * Used by the display-list IMAGE op (transient, per replay). */
const void *lvjb_canvas_image(const char *name, uint32_t name_len);

/** Same, but holds a widget src ref for `obj` (IMAGE widget setters):
 * pixels survive canvas deletion until the widget is deleted/replaced. */
const void *lvjb_canvas_image_src(lv_obj_t *obj, const char *name, uint32_t name_len);

/** Drop any widget src ref held by obj (registry remove hook). */
void lvjb_canvas_src_release(lv_obj_t *obj);

/** Diagnostics/tests: buffer pixel readback (ARGB8888). */
bool lvjb_canvas_pixel(lv_obj_t *obj, int32_t x, int32_t y, uint32_t *argb);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_CANVAS_H */