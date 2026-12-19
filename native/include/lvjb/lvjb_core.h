/**
 * @file lvjb_core.h
 * @brief Renderer core public API: init, batch application, registry lookup.
 *
 * Threading: all functions must be called from the render thread (the port
 * owns it). JNI layer enforces this by queueing batches (M3).
 */
#ifndef LVJB_CORE_H
#define LVJB_CORE_H

#include <stdint.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Init LVGL + registry. display must already be created by the port. */
int lvjb_core_init(void);

/** Tear down registry (deletes all lv objects). */
void lvjb_core_deinit(void);

/**
 * Decode + apply one wire batch (docs/design.md §7.2).
 * Returns 0 on success, negative on error:
 *  -1 truncated header, -2 bad magic, -3 schema mismatch,
 *  -4 truncated/malformed op (batch application stops at first bad op).
 */
int lvjb_apply_batch(const void *buf, uint32_t len);

/** Registry lookup for tests/diagnostics; NULL if unknown id. */
lv_obj_t *lvjb_registry_get(uint32_t java_id);

/** Reverse lookup: java id for an lv obj (0 if not registered). */
uint32_t lvjb_registry_id_of(lv_obj_t *obj);

/** Number of live registry entries. */
uint32_t lvjb_registry_count(void);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_CORE_H */