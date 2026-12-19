/**
 * @file lvjb_media.c
 * @brief W0: IMAGE pivot + LINE points (heap-owned, registry-hook freed).
 *
 * IMG_SRC/ANGLE/ZOOM are plain setters handled in lvjb_widgets.c; only
 * payloads that LVGL retains by pointer live here.
 */
#include "lvjb/lvjb_media.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

/* --- LE cursor (sequential reads only) ------------------------------------ */

typedef struct { const uint8_t *p, *end; bool bad; } mcur;

static uint8_t m_u8(mcur *c)
{
    if (c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}
static uint16_t m_u16(mcur *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | c->p[1] << 8); c->p += 2; return v;
}
static uint32_t m_u32(mcur *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v = (uint32_t)c->p[0] | (uint32_t)c->p[1] << 8
               | (uint32_t)c->p[2] << 16 | (uint32_t)c->p[3] << 24;
    c->p += 4; return v;
}
static float m_f32(mcur *c)
{
    uint32_t bits = m_u32(c);
    float f; memcpy(&f, &bits, 4);
    return f;
}

/* --- IMG_PIVOT (8B: x i32 | y i32) ----------------------------------------- */

bool lvjb_media_pivot(lv_obj_t *obj, const uint8_t *blob, uint32_t len)
{
    if (len != 8) return false;
    mcur c = { blob, blob + len, false };
    int32_t x = (int32_t)m_u32(&c);
    int32_t y = (int32_t)m_u32(&c);
    if (c.bad) return false;
    lv_image_set_pivot(obj, x, y);
    return true;
}

/* --- LINE_POINTS (heap-owned per node) -------------------------------------- */

typedef struct {
    uint32_t node_id;               /* 0 = empty */
    lv_point_precise_t *pts;
} line_pts;

#define LINE_CAP 64
static line_pts g_lines[LINE_CAP];

static line_pts *line_slot(uint32_t node_id, bool alloc)
{
    line_pts *free_slot = NULL;
    for (int i = 0; i < LINE_CAP; i++) {
        if (g_lines[i].node_id == node_id) return &g_lines[i];
        if (!free_slot && !g_lines[i].node_id) free_slot = &g_lines[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

void lvjb_media_forget(uint32_t node_id)
{
    line_pts *s = line_slot(node_id, false);
    if (!s || s->node_id != node_id) return;
    free(s->pts);
    s->pts = NULL; s->node_id = 0;
}

bool lvjb_media_line_points(lv_obj_t *obj, uint32_t node_id,
                            const uint8_t *blob, uint32_t len)
{
    if (len < 4) return false;
    mcur c = { blob, blob + len, false };
    uint8_t ver = m_u8(&c);
    m_u8(&c);
    uint16_t count = m_u16(&c);
    if (c.bad || ver != 1 || count == 0) return false;
    if (len != (uint32_t)(4 + 8 * count)) return false;

    line_pts *s = line_slot(node_id, true);
    if (!s) { fprintf(stderr, "lvjb: line points cache full\n"); return false; }
    lv_point_precise_t *pts = malloc((size_t)count * sizeof(lv_point_precise_t));
    if (!pts) return false;
    for (uint16_t i = 0; i < count; i++) {
        float x = m_f32(&c);
        float y = m_f32(&c);
        pts[i].x = (lv_value_precise_t)x;
        pts[i].y = (lv_value_precise_t)y;
    }
    if (c.bad) { free(pts); return false; }
    /* LVGL retains the array pointer: swap only after the new one is ready.
     * set_points_mutable keeps OUR pointer (no internal copy). */
    lv_line_set_points_mutable(obj, pts, count);
    free(s->pts);
    s->pts = pts;
    return true;
}