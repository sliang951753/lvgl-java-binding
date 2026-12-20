/**
 * @file lvjb_registry.h
 * @brief javaId -> lv_obj_t* registry (render thread only).
 */
#ifndef LVJB_REGISTRY_H
#define LVJB_REGISTRY_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

int lvjb_registry_init(void);
void lvjb_registry_deinit(void);
int lvjb_registry_put(uint32_t id, lv_obj_t *obj);
/** Record the binding widget type for dispatch (container kinds like
 * TAB_PAGE are class-wise plain objs; class matching alone misroutes). */
int lvjb_registry_put_typed(uint32_t id, lv_obj_t *obj, uint16_t type);
/** Recorded type, or 0xFFFF if unknown/legacy entry. */
uint16_t lvjb_registry_type_of(uint32_t id);
lv_obj_t *lvjb_registry_get(uint32_t id);
/** delete_obj=true also lv_obj_delete()s it (children mappings dropped). */
void lvjb_registry_remove(uint32_t id, bool delete_obj);
uint32_t lvjb_registry_count(void);

/** Reverse lookup: java id for an lv obj (0 if not registered). */
uint32_t lvjb_registry_id_of(lv_obj_t *obj);

/** Called for every obj (incl. descendants) right before it is deleted.
 *  H1: the id is passed in — the registry knows it at every call site, so
 *  implementations never need the O(N) reverse lookup. */
typedef void (*lvjb_registry_remove_cb)(uint32_t id, lv_obj_t *obj);
void lvjb_registry_set_remove_cb(lvjb_registry_remove_cb cb);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_REGISTRY_H */