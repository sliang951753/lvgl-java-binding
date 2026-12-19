/**
 * @file lvjb_nav.c
 * @brief W2: tabview/tileview container kinds + calendar/msgbox helpers.
 */
#include "lvjb/lvjb_nav.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

/* --- container kinds -------------------------------------------------------- */

lv_obj_t *lvjb_nav_tab_page(lv_obj_t *tabview, const char *name)
{
    if (!tabview || !lv_obj_has_class(tabview, &lv_tabview_class)) return NULL;
    return lv_tabview_add_tab(tabview, name && name[0] ? name : "Tab");
}

lv_obj_t *lvjb_nav_tile(lv_obj_t *tileview, uint8_t col, uint8_t row, lv_dir_t dir)
{
    if (!tileview || !lv_obj_has_class(tileview, &lv_tileview_class)) return NULL;
    return lv_tileview_add_tile(tileview, col, row, dir);
}

bool lvjb_nav_tile_desc(lv_obj_t *tile, const uint8_t *blob, uint32_t len)
{
    if (len != 4) return false;
    uint8_t col = blob[0], row = blob[1], dir = blob[2];
    if ((dir & ~LV_DIR_ALL) != 0) return false;
    lv_obj_set_pos(tile, lv_pct(col * 100), lv_pct(row * 100));
    /* scroll dir lives on the tileview; set it when this tile is active */
    lv_obj_t *tv = lv_obj_get_parent(tile);
    if (tv && lv_tileview_get_tile_active(tv) == tile)
        lv_obj_set_scroll_dir(tv, (lv_dir_t)dir);
    return true;
}

bool lvjb_nav_active_tile(lv_obj_t *tv, const uint8_t *blob, uint32_t len)
{
    if (len != 2) return false;
    lv_tileview_set_tile_by_index(tv, blob[0], blob[1], LV_ANIM_OFF);
    return true;
}

/* --- calendar ---------------------------------------------------------------- */

bool lvjb_nav_cal_date(lv_obj_t *cal, bool today, const uint8_t *blob, uint32_t len)
{
    if (len != 4) return false;
    uint16_t year = (uint16_t)(blob[0] | blob[1] << 8);
    uint8_t month = blob[2], day = blob[3];
    if (month < 1 || month > 12) return false;
    if (today) {
        if (day < 1 || day > 31) return false;
        lv_calendar_set_today_date(cal, year, month, day);
    } else {
        lv_calendar_set_month_shown(cal, year, month);
    }
    return true;
}

/* header added once per node (LVGL has no remove-header API) */
typedef struct { uint32_t node_id; int32_t kind; } cal_header_ent;
#define CALH_CAP 32
static cal_header_ent g_calh[CALH_CAP];

bool lvjb_nav_cal_header(lv_obj_t *cal, uint32_t node_id, int32_t kind)
{
    if (kind < 0 || kind > 2) return false;
    if (kind == 0) return true;
    for (int i = 0; i < CALH_CAP; i++)
        if (g_calh[i].node_id == node_id) return g_calh[i].kind == kind;
    int free_i = -1;
    for (int i = 0; i < CALH_CAP; i++)
        if (!g_calh[i].node_id) { free_i = i; break; }
    if (free_i < 0) return false;
    lv_obj_t *h = kind == 1 ? lv_calendar_add_header_arrow(cal)
                            : lv_calendar_add_header_dropdown(cal);
    if (!h) return false;
    g_calh[free_i].node_id = node_id;
    g_calh[free_i].kind = kind;
    return true;
}

/* highlighted dates: LVGL keeps the array BY POINTER -> heap-owned */
typedef struct {
    uint32_t node_id;
    lv_calendar_date_t *dates;
} cal_hl;
#define CALHL_CAP 32
static cal_hl g_calhl[CALHL_CAP];

static cal_hl *calhl_slot(uint32_t node_id, bool alloc)
{
    cal_hl *free_slot = NULL;
    for (int i = 0; i < CALHL_CAP; i++) {
        if (g_calhl[i].node_id == node_id) return &g_calhl[i];
        if (!free_slot && !g_calhl[i].node_id) free_slot = &g_calhl[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

bool lvjb_nav_cal_highlight(lv_obj_t *cal, uint32_t node_id,
                            const uint8_t *blob, uint32_t len)
{
    if (len < 4) return false;
    uint8_t ver = blob[0];
    uint16_t count = (uint16_t)(blob[2] | blob[3] << 8);
    if (ver != 1 || count == 0) return false;
    if (len != (uint32_t)(4 + 4 * count)) return false;
    cal_hl *s = calhl_slot(node_id, true);
    if (!s) { fprintf(stderr, "lvjb: calendar highlight cache full\n"); return false; }
    lv_calendar_date_t *dates = malloc((size_t)count * sizeof(lv_calendar_date_t));
    if (!dates) return false;
    for (uint16_t i = 0; i < count; i++) {
        const uint8_t *p = blob + 4 + 4 * i;
        dates[i].year = (uint16_t)(p[0] | p[1] << 8);
        dates[i].month = p[2];
        dates[i].day = p[3];
        if (dates[i].month < 1 || dates[i].month > 12 ||
            dates[i].day < 1 || dates[i].day > 31) { free(dates); return false; }
    }
    lv_calendar_set_highlighted_dates(cal, dates, count);
    free(s->dates);
    s->dates = dates;
    return true;
}

/* --- msgbox -------------------------------------------------------------------- */

bool lvjb_nav_msg_buttons(lv_obj_t *mbox, const char *str, uint32_t len)
{
    if (!str || len == 0) return false;
    uint32_t start = 0;
    for (uint32_t i = 0; i <= len; i++) {
        if (i == len || str[i] == '\n') {
            uint32_t seg = i - start;
            if (seg > 0) {
                char *label = malloc(seg + 1);
                if (!label) return false;
                memcpy(label, str + start, seg); label[seg] = '\0';
                lv_obj_t *btn = lv_msgbox_add_footer_button(mbox, label);
                free(label);   /* msgbox copies the text into its label */
                if (!btn) return false;
            }
            start = i + 1;
        }
    }
    return true;
}

/* --- lifecycle -------------------------------------------------------------------- */

void lvjb_nav_forget(uint32_t node_id)
{
    for (int i = 0; i < CALH_CAP; i++)
        if (g_calh[i].node_id == node_id) g_calh[i].node_id = 0;
    cal_hl *s = calhl_slot(node_id, false);
    if (s && s->node_id == node_id) {
        free(s->dates);
        s->dates = NULL; s->node_id = 0;
    }
}