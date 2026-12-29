/**
 * @file lvjb_events.h
 * @brief Declarative event subscription + echo suppression (render thread).
 */
#ifndef LVJB_EVENTS_H
#define LVJB_EVENTS_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Sync trampoline subscriptions to a declarative mask (EventMask bits). */
void lvjb_events_sync(lv_obj_t *obj, uint32_t java_id, uint32_t mask);

/** Phase 3: report pointer events in widget-local coordinates (x - coords.x1). */
void lvjb_events_set_local(lv_obj_t *obj, bool local);

/** Drop subscription state for a deleted object. */
void lvjb_events_forget(lv_obj_t *obj);

/** Current mask (diagnostics/tests). */
uint32_t lvjb_events_mask_of(lv_obj_t *obj);

/** Echo suppression scope: wrap Java-originated LVGL mutations. */
void lvjb_events_suppress_push(void);
void lvjb_events_suppress_pop(void);
bool lvjb_events_suppressed(void);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_EVENTS_H */