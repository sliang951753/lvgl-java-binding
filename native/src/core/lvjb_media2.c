/**
 * @file lvjb_media2.c
 * @brief W4: animimage frame arrays + lottie draw buffers (heap-owned).
 *
 * Blob decoding uses explicit blob+offset index math after a length
 * precheck (design lesson 23: cursor loops miscompiled under clang -O2).
 */
#include "lvjb/lvjb_media2.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

typedef struct {
    uint32_t node_id;               /* 0 = empty */
    char **paths;                   /* animimage: heap strings */
    const void **dsc;               /* animimage: array LVGL retains */
    uint16_t count;
    uint8_t *lottie_buf;            /* lottie: aligned ARGB8888 buffer */
    char *imgbtn_parts[LV_IMAGEBUTTON_STATE_NUM][3]; /* imagebutton: retained paths */
} media2_ent;

#define MEDIA2_CAP 64
static media2_ent g_media2[MEDIA2_CAP];

static media2_ent *m2_slot(uint32_t node_id, bool alloc)
{
    media2_ent *free_slot = NULL;
    for (int i = 0; i < MEDIA2_CAP; i++) {
        if (g_media2[i].node_id == node_id) return &g_media2[i];
        if (!free_slot && !g_media2[i].node_id) free_slot = &g_media2[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

static void m2_free_anim(media2_ent *e)
{
    if (e->paths) {
        for (uint16_t i = 0; i < e->count; i++) free(e->paths[i]);
        free(e->paths);
    }
    free(e->dsc);
    e->paths = NULL; e->dsc = NULL; e->count = 0;
}

void lvjb_media2_forget(uint32_t node_id)
{
    media2_ent *e = m2_slot(node_id, false);
    if (!e || e->node_id != node_id) return;
    m2_free_anim(e);
    free(e->lottie_buf);
    e->lottie_buf = NULL;
    for (int s = 0; s < LV_IMAGEBUTTON_STATE_NUM; s++) {
        for (int i = 0; i < 3; i++) {
            free(e->imgbtn_parts[s][i]);
            e->imgbtn_parts[s][i] = NULL;
        }
    }
    e->node_id = 0;
}

/* --- ANIM_FRAMES ------------------------------------------------------------- */

bool lvjb_media2_anim_frames(lv_obj_t *obj, uint32_t node_id,
                             const uint8_t *blob, uint32_t len)
{
    if (len < 4) return false;
    uint8_t ver = blob[0];
    uint16_t count = (uint16_t)(blob[2] | blob[3] << 8);
    if (ver != 1 || count == 0 || count > 256) return false;

    /* validate walk: every (len u16 | bytes) entry must fit exactly */
    uint32_t off = 4;
    for (uint16_t i = 0; i < count; i++) {
        if (off + 2 > len) return false;
        uint16_t n = (uint16_t)(blob[off] | blob[off + 1] << 8);
        off += 2;
        if (n == 0 || off + n > len) return false;
        off += n;
    }
    if (off != len) return false;

    media2_ent *e = m2_slot(node_id, true);
    if (!e) { fprintf(stderr, "lvjb: media2 cache full\n"); return false; }

    char **paths = calloc(count, sizeof *paths);
    const void **dsc = calloc(count, sizeof *dsc);
    if (!paths || !dsc) { free(paths); free(dsc); return false; }
    off = 4;
    for (uint16_t i = 0; i < count; i++) {
        uint16_t n = (uint16_t)(blob[off] | blob[off + 1] << 8);
        off += 2;
        paths[i] = malloc((size_t)n + 1);
        if (!paths[i]) {
            for (uint16_t j = 0; j < i; j++) free(paths[j]);
            free(paths); free(dsc);
            return false;
        }
        memcpy(paths[i], blob + off, n); paths[i][n] = '\0';
        off += n;
        dsc[i] = paths[i];
    }
    /* swap only after the new arrays are complete; LVGL keeps the ptr */
    lv_animimg_set_src(obj, dsc, count);
    m2_free_anim(e);
    e->paths = paths; e->dsc = dsc; e->count = count;
    return true;
}

/* --- LOTTIE_SIZE -------------------------------------------------------------- */

bool lvjb_media2_lottie_size(lv_obj_t *obj, uint32_t node_id,
                             const uint8_t *blob, uint32_t len)
{
#if LV_USE_LOTTIE
    if (len != 8) return false;
    int32_t w, h;
    memcpy(&w, blob, 4);
    memcpy(&h, blob + 4, 4);
    if (w <= 0 || h <= 0 || w > 2048 || h > 2048) return false;

    media2_ent *e = m2_slot(node_id, true);
    if (!e) { fprintf(stderr, "lvjb: media2 cache full\n"); return false; }

    /* aligned ARGB8888 buffer: over-allocate for lv_draw_buf_align */
    uint32_t stride = lv_draw_buf_width_to_stride(w, LV_COLOR_FORMAT_ARGB8888);
    size_t need = (size_t)stride * h + LV_DRAW_BUF_ALIGN;
    uint8_t *buf = malloc(need);
    if (!buf) return false;
    memset(buf, 0, need);
    lv_lottie_set_buffer(obj, w, h, buf);
    free(e->lottie_buf);
    e->lottie_buf = buf;
    return true;
#else
    (void)obj; (void)node_id; (void)blob; (void)len;
    return false;
#endif
}

/* --- IMGBTN_SRC -------------------------------------------------------------- */

bool lvjb_media2_imgbtn_src(lv_obj_t *obj, uint32_t node_id,
                            const uint8_t *blob, uint32_t len)
{
    /* blob: state u8 | pad u8 | pad u16 | 3 * (len u16 | path); len 0 = NULL part */
    if (len < 4) return false;
    uint8_t state = blob[0];
    if (state >= LV_IMAGEBUTTON_STATE_NUM) return false;

    char *parts[3] = {NULL, NULL, NULL};
    uint32_t off = 4;
    for (int i = 0; i < 3; i++) {
        if (off + 2 > len) goto fail;
        uint16_t n = (uint16_t)(blob[off] | (blob[off + 1] << 8));
        off += 2;
        if (off + n > len) goto fail;
        if (n > 0) {
            parts[i] = malloc((size_t)n + 1);
            if (!parts[i]) goto fail;
            memcpy(parts[i], blob + off, n);
            parts[i][n] = '\0';
        }
        off += n;
    }
    if (off != len) goto fail;

    media2_ent *e = m2_slot(node_id, true);
    if (!e) { fprintf(stderr, "lvjb: media2 cache full\n"); goto fail; }

    /* lv_imagebutton_set_src keeps the raw pointers (update_src_info stores
     * info->img_src = src without strduping). Swap in the new heap strings
     * first, then free the old ones for this state. */
    lv_imagebutton_set_src(obj, (lv_imagebutton_state_t)state,
                           parts[0], parts[1], parts[2]);
    for (int i = 0; i < 3; i++) {
        free(e->imgbtn_parts[state][i]);
        e->imgbtn_parts[state][i] = parts[i];
    }
    return true;
fail:
    for (int i = 0; i < 3; i++) free(parts[i]);
    return false;
}