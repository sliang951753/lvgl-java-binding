/**
 * @file lvjb_anim.h
 * @brief A1': declarative animation (state-driven, docs/plan-animation.md).
 *
 * Two pure-state mechanisms, zero C->Java upcalls:
 *  - TRANSITION (prop 121): per-property convergence policy. A later UPDATE
 *    of a whitelisted prop animates from the CURRENT rendered value to the
 *    new target. The Java state store keeps the TARGET (source of truth);
 *    the screen is eventually consistent.
 *  - ANIM_TIMELINE (prop 122): CSS-@keyframes-style content blob, translated
 *    to lv_anim_timeline. Playback is a STATE (ANIM_PLAY prop 123) plus a
 *    scrub position (ANIM_SEEK prop 124), never commands.
 *
 * Lifecycle records (REC_ANIM READY/CANCEL) go through the EXISTING event
 * ring, gated by the node's EventMask bits 12/13 — polling downstream,
 * no upcalls. All functions run on the render thread only.
 */
#ifndef LVJB_ANIM_H
#define LVJB_ANIM_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>
#include "lvjb/lvjb_widget.h"   /* lvjb_value_view */

#ifdef __cplusplus
extern "C" {
#endif

/** True if `prop` is animatable (whitelist v1, mirrors Transition.java). */
bool lvjb_anim_prop_animatable(uint16_t prop);

/** TRANSITION blob: ver u8|count u8|pad u16|count*(prop u16|curve u8|
 *  pad u8|dur u32|delay u32). count 0 clears all policies (and cancels
 *  in-flight transition anims). Returns false on malformed blob. */
bool lvjb_anim_transition(lv_obj_t *obj, uint32_t node_id,
                          const uint8_t *blob, uint32_t len);

/** Convergence policy lookup for the applier; false if none stored. */
bool lvjb_anim_transition_get(uint32_t node_id, uint16_t prop,
                              uint8_t *curve, uint32_t *dur_ms,
                              uint32_t *delay_ms);

/** Read the CURRENT rendered value of an animatable prop (int domain;
 *  colors packed ARGB). false if the prop is not readable on this obj. */
bool lvjb_anim_current_value(lv_obj_t *obj, uint16_t prop, int32_t *out);

/** Apply one animation step (exec callback). v is in the prop's int domain
 *  (colors: ARGB, interpolated per channel incl. alpha). */
void lvjb_anim_exec(uint16_t prop, lv_obj_t *obj, int32_t v);

/** Start a transition animation: current -> target with the policy.
 *  Cancels any in-flight transition for the same (node, prop) first
 *  (emits CANCEL when subscribed). Retarget mid-flight continues from the
 *  current rendered value. */
bool lvjb_anim_start_transition(lv_obj_t *obj, uint32_t node_id,
                                uint16_t prop, int32_t target,
                                uint8_t curve, uint32_t dur_ms,
                                uint32_t delay_ms);

/** Applier entry: if a TRANSITION policy exists for (node, prop), start
 *  the convergence animation and return true (prop consumed). Otherwise
 *  false — the caller applies the value immediately as before. */
bool lvjb_anim_apply_prop(lv_obj_t *obj, uint32_t node_id, uint16_t prop,
                          const lvjb_value_view *v);

/** ANIM_TIMELINE blob (format in Transition.java / plan-animation.md).
 *  Rebuilds the timeline; if playing, restarts from progress 0. */
bool lvjb_anim_timeline_set(lv_obj_t *obj, uint32_t node_id,
                            const uint8_t *blob, uint32_t len);

/** ANIM_PLAY state: 0 stopped (reset to start pose), 1 playing, 2 paused. */
bool lvjb_anim_play_set(lv_obj_t *obj, uint32_t node_id, int32_t state);

/** ANIM_SEEK: timeline progress 0..65535. Does NOT change play state. */
bool lvjb_anim_seek(lv_obj_t *obj, uint32_t node_id, int32_t progress);

/** Drop all animation state for a deleted node (registry remove hook).
 *  In-flight anims are cancelled BEFORE the lv obj dies (no dangling var). */
void lvjb_anim_forget(uint32_t node_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_ANIM_H */