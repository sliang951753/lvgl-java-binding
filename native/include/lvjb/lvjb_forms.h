/**
 * @file lvjb_forms.h
 * @brief W1 form widgets: buttonmatrix map ownership + helpers.
 *
 * lv_buttonmatrix_set_map keeps the caller's char* array BY POINTER
 * (auto_free_map=0), so the binding heap-owns the parsed map per node,
 * freed on replace/delete via lvjb_forms_forget (registry remove hook).
 * All other W1 setters copy their strings internally (dropdown/roller
 * options, textarea texts) — short-lived dups are safe there.
 */
#ifndef LVJB_FORMS_H
#define LVJB_FORMS_H

#include <stdint.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** BTN_MAP STR ("\n" = row break; trailing "" terminator added here).
 * Parses into a heap-owned const char*[] and calls set_map. */
bool lvjb_forms_btn_map(lv_obj_t *obj, uint32_t node_id,
                        const char *str, uint32_t len);

/** BTN_CTRL blob v1: ver u8 | pad u8 | count u16 | count * u32 ctrl.
 * LVGL copies the ctrl array, so no ownership needed. */
bool lvjb_forms_btn_ctrl(lv_obj_t *obj, const uint8_t *blob, uint32_t len);

/** Free heap-owned maps for a node (registry remove hook). */
void lvjb_forms_forget(uint32_t node_id);

/** Roller mode is sticky per node: OPTIONS re-sends keep the last mode.
 * Keyed by java node id (not obj pointer) so delete cleans it up. */
bool lvjb_forms_roller_mode_set(uint32_t node_id, lv_roller_mode_t mode);
lv_roller_mode_t lvjb_forms_roller_mode_of(uint32_t node_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_FORMS_H */