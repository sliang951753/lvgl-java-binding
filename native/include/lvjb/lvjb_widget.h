/**
 * @file lvjb_widget.h
 * @brief Per-widget vtable (docs/design-widget-extension.md §1 T1).
 *
 * Widget files implement ONLY widget-specific behavior; generic geometry/
 * color/state props are handled centrally by the applier.
 */
#ifndef LVJB_WIDGET_H
#define LVJB_WIDGET_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Zero-copy view of one UPDATE value (points into the batch buffer). */
typedef struct {
    uint8_t type;        /* lvjb_value_type */
    int32_t i32;         /* VT_I32 / VT_U32 (raw bits) */
    float f32;
    const char *str;     /* VT_STR: NOT NUL-terminated; use str_len */
    uint32_t str_len;
    const uint8_t *blob; /* VT_BLOB */
    uint32_t blob_len;
} lvjb_value_view;

typedef struct {
    const lv_obj_class_t *class_p;   /* for type identification in applier */
    lv_obj_t *(*create)(lv_obj_t *parent);
    /** true if consumed; false -> generic path handles it. */
    bool (*set_prop)(lv_obj_t *obj, uint16_t prop, const lvjb_value_view *v);
} lvjb_widget_vt;

/** Indexed by lvjb_widget_type wire value; NULL entries = unsupported. */
const lvjb_widget_vt *lvjb_widget_vtable(uint16_t widget_type);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_WIDGET_H */