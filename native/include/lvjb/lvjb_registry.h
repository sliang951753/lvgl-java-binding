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
lv_obj_t *lvjb_registry_get(uint32_t id);
/** delete_obj=true also lv_obj_delete()s it (children mappings dropped). */
void lvjb_registry_remove(uint32_t id, bool delete_obj);
uint32_t lvjb_registry_count(void);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_REGISTRY_H */