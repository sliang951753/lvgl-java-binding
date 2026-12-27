/**
 * @file lvjb_focus.h
 * @brief Phase 3 (A3b): state-driven declarative input groups (lv_group).
 *
 * Three append-only I32 props (reuse OP_UPDATE, no new wire op):
 *   FOCUS_GROUP   (153): >0 join the lv_group lazily created for that id;
 *                        0 leave the current group. The group is recycled
 *                        when its last member leaves or the node is deleted.
 *   FOCUS_DEFAULT (154): 1 bind the node's group to every keypad/encoder
 *                        indev (active input group); 0 unbind.
 *   FOCUS_REQUEST (155): single-shot trigger — an incrementing value calls
 *                        lv_group_focus_obj(obj) for modal/page initial focus.
 *
 * Focus feedback reuses EventMask.FOCUSED/DEFOCUSED/KEY + SCROLL_ON_FOCUS.
 * No imperative focus RPC: focus is declared state, ephemeral interaction is
 * owned by LVGL and reported back through events (HTML tabindex/autofocus
 * philosophy, see docs/plan-group-theme.md).
 */
#ifndef LVJB_FOCUS_H
#define LVJB_FOCUS_H

#include <stdint.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Apply FOCUS_GROUP / FOCUS_DEFAULT / FOCUS_REQUEST (val = i32 payload). */
void lvjb_focus_apply(lv_obj_t *obj, uint32_t node_id, uint16_t prop, int32_t val);

/** Registry remove hook: drop the node from its group while obj is still
 *  valid, recycle the group if it became empty (UAF-safe). */
void lvjb_focus_forget(uint32_t node_id, lv_obj_t *obj);

/** Display/bridge teardown: unbind indevs and recycle every group. */
void lvjb_focus_reset(void);

/** Diagnostics for tests: number of live groups / live member bindings. */
uint32_t lvjb_focus_group_count(void);
uint32_t lvjb_focus_member_count(void);
/** The lv_group for an id, or NULL if not created (test introspection). */
lv_group_t *lvjb_focus_group_get(int32_t group_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_FOCUS_H */
