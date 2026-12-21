/**
 * @file lvjb_style_sheet.h
 * @brief S1 shared styles: a process-wide sheet of real `lv_style_t` objects.
 *
 * Why this exists
 * ---------------
 * Every style write before S1 went through `lv_obj_set_local_style_prop`,
 * which allocates a PRIVATE `lv_style_t` per (node, selector). N widgets
 * sharing one look meant N copies, and re-skinning cost O(nodes) UPDATE ops.
 *
 * A shared style is attached with `lv_obj_add_style(obj, &sheet[id], sel)`.
 * LVGL stores only the POINTER, so:
 *   - N nodes sharing a look cost ONE style object;
 *   - editing that object + `lv_obj_report_style_change(style)` refreshes
 *     every user in one call — a re-skin is O(styles), not O(nodes).
 *
 * Ownership rules (source-verified, see docs/plan-group-theme.md)
 * --------------------------------------------------------------
 * 1. A sheet style is NEVER local and NEVER passed to `lv_style_reset`
 *    while attached. `remove_style_core` (lv_obj_style.c:1659) resets and
 *    frees anything flagged `is_local`; a sheet style is attached via
 *    `lv_obj_add_style` so it is a normal style and is only unlinked.
 *    Updates therefore OVERWRITE IN PLACE with `lv_style_set_prop`.
 * 2. Re-binding is a DIFF, never a full replace: `lv_obj_add_style` calls
 *    `remove_trans_styles` (lv_obj_style.c:130) first, so re-adding an
 *    already-attached style would silently kill running transitions.
 * 3. `lv_obj_add_style` silently returns past `style_cnt == 63` (6-bit
 *    field). We check and report instead of losing the style quietly.
 *
 * Render thread only. No Java upcalls.
 */
#ifndef LVJB_STYLE_SHEET_H
#define LVJB_STYLE_SHEET_H

#include <lvgl.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** OP_STYLE_DEF payload: ver u8 | pad u8 | prop_count u16 |
 *  entries: style_prop u8 | value_type u8 | pad u16 | value u32.
 *  Idempotent create-or-UPDATE: existing props are overwritten in place,
 *  props absent from the payload are REMOVED (full declaration of the
 *  style's contents). Attached users refresh via report_style_change. */
bool lvjb_style_sheet_def(uint32_t style_id, const uint8_t *b, uint32_t len);

/** OP_STYLE_DEL: unbind from every node that uses it, then free.
 *  Unknown id is a no-op (idempotent delete). */
bool lvjb_style_sheet_del(uint32_t style_id);

/** PROP_STYLES payload: ver u8 | count u8 | pad u16 |
 *  entries: style_id u32 | selector u32.
 *  Declares the FULL ORDERED list of shared styles for a node (later
 *  entries cascade ON TOP of earlier ones). Applied as an ordered diff:
 *  the longest common prefix is left untouched (its transitions survive);
 *  from the first divergence the suffix is removed and re-added in order.
 *  count <= 63 and len must be EXACTLY 4 + count*8 (validated before any
 *  mutation). */
bool lvjb_style_sheet_bind(lv_obj_t *obj, uint32_t node_id,
                           const uint8_t *b, uint32_t len);

/** Drop a node's binding bookkeeping (registry remove hook). Does NOT
 *  touch the styles themselves — the node is going away. */
void lvjb_style_sheet_forget(uint32_t node_id);

/** Free the whole sheet (core deinit). */
void lvjb_style_sheet_deinit(void);

/** Number of live sheet styles (tests). */
uint32_t lvjb_style_sheet_count(void);

/** Look up a sheet style; NULL when absent (tests). */
lv_style_t *lvjb_style_sheet_get(uint32_t style_id);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_STYLE_SHEET_H */