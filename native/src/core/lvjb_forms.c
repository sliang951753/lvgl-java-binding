/**
 * @file lvjb_forms.c
 * @brief W1: buttonmatrix map ownership (LVGL keeps the array pointer).
 */
#include "lvjb/lvjb_forms.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

typedef struct {
    uint32_t node_id;               /* 0 = empty */
    char **map;                     /* heap: array of heap strings + "" end */
} btnm_map;

#define BTNM_CAP 32
static btnm_map g_maps[BTNM_CAP];

static btnm_map *map_slot(uint32_t node_id, bool alloc)
{
    btnm_map *free_slot = NULL;
    for (int i = 0; i < BTNM_CAP; i++) {
        if (g_maps[i].node_id == node_id) return &g_maps[i];
        if (!free_slot && !g_maps[i].node_id) free_slot = &g_maps[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

static void map_free(char **map)
{
    if (!map) return;
    for (char **p = map; *p; p++) free(*p);
    free(map);
}

/* --- roller mode (sticky, keyed by node id) --------------------------------- */

typedef struct { uint32_t node_id; lv_roller_mode_t mode; } roller_mode_ent;
#define RMODE_CAP 32
static roller_mode_ent g_rmodes[RMODE_CAP];

void lvjb_forms_forget(uint32_t node_id)
{
    for (int i = 0; i < RMODE_CAP; i++)
        if (g_rmodes[i].node_id == node_id) g_rmodes[i].node_id = 0;
    btnm_map *s = map_slot(node_id, false);
    if (!s || s->node_id != node_id) return;
    map_free(s->map);
    s->map = NULL; s->node_id = 0;
}

bool lvjb_forms_roller_mode_set(uint32_t node_id, lv_roller_mode_t mode)
{
    int free_i = -1;
    for (int i = 0; i < RMODE_CAP; i++) {
        if (g_rmodes[i].node_id == node_id) { g_rmodes[i].mode = mode; return true; }
        if (free_i < 0 && !g_rmodes[i].node_id) free_i = i;
    }
    if (free_i < 0) return false;
    g_rmodes[free_i].node_id = node_id;
    g_rmodes[free_i].mode = mode;
    return true;
}

lv_roller_mode_t lvjb_forms_roller_mode_of(uint32_t node_id)
{
    for (int i = 0; i < RMODE_CAP; i++)
        if (g_rmodes[i].node_id == node_id) return g_rmodes[i].mode;
    return LV_ROLLER_MODE_NORMAL;
}

bool lvjb_forms_btn_map(lv_obj_t *obj, uint32_t node_id,
                        const char *str, uint32_t len)
{
    if (!str || len == 0) return false;
    /* count entries: split on '\n'; "\n" itself is a row-break entry */
    uint32_t n = 1;
    for (uint32_t i = 0; i < len; i++) if (str[i] == '\n') n++;
    /* entries = n splits + possible row-break markers; upper bound 2n+1 */
    char **map = calloc((size_t)(2 * n + 2), sizeof(char *));
    if (!map) return false;

    uint32_t mi = 0;
    uint32_t start = 0;
    for (uint32_t i = 0; i <= len; i++) {
        if (i == len || str[i] == '\n') {
            uint32_t seg = i - start;
            if (seg == 0 && i < len) {
                /* empty segment between newlines = row break marker */
                map[mi] = strdup("\n");
            } else if (seg > 0) {
                map[mi] = malloc(seg + 1);
                if (map[mi]) { memcpy(map[mi], str + start, seg); map[mi][seg] = '\0'; }
            } else {
                break; /* trailing newline at end: done */
            }
            if (!map[mi]) { map_free(map); return false; }
            mi++;
            start = i + 1;
        }
    }
    map[mi] = strdup("");           /* LVGL requires "" terminator */
    if (!map[mi]) { map_free(map); return false; }

    btnm_map *s = map_slot(node_id, true);
    if (!s) { map_free(map); fprintf(stderr, "lvjb: btnm map cache full\n"); return false; }
    /* set_map keeps OUR pointer; swap only after the new map is complete */
    lv_buttonmatrix_set_map(obj, (const char * const *)map);
    map_free(s->map);
    s->map = map;
    return true;
}

bool lvjb_forms_btn_ctrl(lv_obj_t *obj, const uint8_t *blob, uint32_t len)
{
    if (len < 4) return false;
    uint8_t ver = blob[0];
    uint16_t count = (uint16_t)(blob[2] | blob[3] << 8);
    if (ver != 1 || count == 0) return false;
    if (len != (uint32_t)(4 + 4 * count)) return false;
    lv_buttonmatrix_ctrl_t *ctrl = malloc((size_t)count * sizeof(lv_buttonmatrix_ctrl_t));
    if (!ctrl) return false;
    for (uint16_t i = 0; i < count; i++) {
        const uint8_t *p = blob + 4 + 4 * i;
        ctrl[i] = (lv_buttonmatrix_ctrl_t)((uint32_t)p[0] | (uint32_t)p[1] << 8
                                         | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24);
    }
    lv_buttonmatrix_set_ctrl_map(obj, ctrl);   /* LVGL copies it */
    free(ctrl);
    return true;
}