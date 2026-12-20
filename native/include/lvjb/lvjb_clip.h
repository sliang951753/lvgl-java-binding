/**
 * @file lvjb_clip.h
 * @brief D4: layer clip-area scoping — the ONE sanctioned exception to the
 *        public-API-only policy (explicit user directive, 2026-12).
 *
 * lv_layer_t::_clip_area is declared in the PUBLIC header lv_draw.h and its
 * comment sanctions task-creation-time use: "Can be set before new draw
 * tasks are added to indicate the clip area of the draw tasks." LVGL itself
 * scopes it exactly this way (lv_refr.c lv_obj_redraw: save -> intersect ->
 * draw -> restore; lv_draw_image.c custom-decoder path). Every draw task
 * snapshots it at creation (lv_draw.c lv_draw_add_task), so restoring after
 * task submission is safe: execution uses the snapshot, never the live field.
 *
 * ALL reads/writes of _clip_area in the binding live in this file. If a
 * future LVGL renames/moves the field, exactly one place breaks (compile
 * error), not silent mis-rendering across the codebase.
 *
 * Verified against LVGL 9.6.1:
 *  - native SW renderers clip at execution via t->clip_area (fill/border/
 *    arc/line/label/img/triangle/box_shadow/blur/mask_rect/vector).
 *  - vector dsc snapshots scissor_area at dsc_create; add_path intersects
 *    the LIVE _clip_area with that snapshot -> a dsc must be created AFTER
 *    the clip is applied (replay_cmds does one dsc per segment).
 *  - vg_lite uses phy_clip_area (physical/display space); we never touch
 *    phy_clip_area, so GPU ports keep their own scissor logic. SW-only
 *    optimization; GPU ports fall back to the offscreen-layer path.
 */
#ifndef LVJB_CLIP_H
#define LVJB_CLIP_H

#include <lvgl.h>
#include <stdbool.h>

#if LVGL_VERSION_MAJOR != 9 || LVGL_VERSION_MINOR != 6
#error "lvjb_clip.h: _clip_area scoping verified for LVGL 9.6 only — re-audit before bumping"
#endif

typedef struct {
    lv_layer_t *layer;
    lv_area_t   saved;
    bool        active;
} lvjb_clip_scope;

/* Intersect the layer's live clip with `rect` (absolute coords).
 * Returns false when the intersection is empty — caller should skip the
 * region entirely (nothing inside could ever be visible). On false the
 * scope is inactive and lvjb_clip_restore() is a no-op.
 * NOTE: 9.6 moved lv_area_intersect to src/misc/lv_area_private.h; the
 * public surface only has the type. We do the (trivial, stable) rectangle
 * intersection inline rather than include a private header. */
static inline bool lvjb_clip_begin(lvjb_clip_scope *s, lv_layer_t *layer,
                                   const lv_area_t *rect)
{
    s->layer = layer;
    s->saved = layer->_clip_area;
    lv_area_t a;
    a.x1 = s->saved.x1 > rect->x1 ? s->saved.x1 : rect->x1;
    a.y1 = s->saved.y1 > rect->y1 ? s->saved.y1 : rect->y1;
    a.x2 = s->saved.x2 < rect->x2 ? s->saved.x2 : rect->x2;
    a.y2 = s->saved.y2 < rect->y2 ? s->saved.y2 : rect->y2;
    s->active = (a.x1 <= a.x2 && a.y1 <= a.y2);
    if (s->active) layer->_clip_area = a;
    return s->active;
}

static inline void lvjb_clip_restore(lvjb_clip_scope *s)
{
    if (s->active) {
        s->layer->_clip_area = s->saved;
        s->active = false;
    }
}

#endif /* LVJB_CLIP_H */
