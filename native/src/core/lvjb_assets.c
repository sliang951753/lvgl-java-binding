/**
 * @file lvjb_assets.c
 * @brief W4 Plan A: name -> heap-bytes asset table + read-only in-memory
 *        LVGL fs driver ('J:'). Mirrors the M4d font registration pattern;
 *        the engine detail (fs driver) never crosses JNI.
 *
 * Lifecycle: an open cursor SNAPSHOTs the shared buffer at open time and
 * bumps its refcount. Replace/unregister drops the table's ref; the last
 * closing cursor frees the bytes. No upcalls, no use-after-free, no leak.
 */
#include "lvjb/lvjb_assets.h"

#include <lvgl.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>

#define LVJB_ASSET_NAME_MAX 63
#define LVJB_ASSET_CAP 64

typedef struct asset_buf {
    uint8_t *bytes;
    uint32_t len;
    uint32_t refs;                  /* table ref + one per open cursor */
} asset_buf;

typedef struct {
    char name[LVJB_ASSET_NAME_MAX + 1];  /* empty = free slot */
    asset_buf *buf;                      /* current buffer (NULL if gone) */
} asset_ent;

typedef struct {
    asset_buf *buf;                 /* ref held until close */
    uint32_t pos;
} asset_cursor;

static asset_ent g_assets[LVJB_ASSET_CAP];
static lv_fs_drv_t g_drv;
static bool g_drv_registered;

/* --- refcounted buffer ------------------------------------------------------ */

static asset_buf *buf_new(const uint8_t *data, uint32_t len)
{
    asset_buf *b = malloc(sizeof *b);
    if (!b) return NULL;
    b->bytes = malloc(len);
    if (!b->bytes) { free(b); return NULL; }
    memcpy(b->bytes, data, len);
    b->len = len; b->refs = 1;        /* table ref */
    return b;
}

static void buf_unref(asset_buf *b)
{
    if (!b) return;
    if (b->refs) b->refs--;
    if (b->refs == 0) { free(b->bytes); free(b); }
}

/* --- table helpers ---------------------------------------------------------- */

static asset_ent *asset_find(const char *name)
{
    for (int i = 0; i < LVJB_ASSET_CAP; i++)
        if (g_assets[i].name[0] && strcmp(g_assets[i].name, name) == 0)
            return &g_assets[i];
    return NULL;
}

static asset_ent *asset_free_slot(void)
{
    for (int i = 0; i < LVJB_ASSET_CAP; i++)
        if (!g_assets[i].name[0]) return &g_assets[i];
    return NULL;
}

/* --- fs driver callbacks (pure C, no upcalls) ------------------------------- */

static void *asset_open(lv_fs_drv_t *drv, const char *path, lv_fs_mode_t mode)
{
    (void)drv;
    if (mode & LV_FS_MODE_WR) return NULL;          /* read-only */
    asset_ent *e = asset_find(path);
    if (!e || !e->buf) return NULL;
    asset_cursor *c = malloc(sizeof *c);
    if (!c) return NULL;
    c->buf = e->buf; c->buf->refs++; c->pos = 0;
    return c;
}

static lv_fs_res_t asset_close(lv_fs_drv_t *drv, void *file_p)
{
    (void)drv;
    asset_cursor *c = file_p;
    buf_unref(c->buf);
    free(c);
    return LV_FS_RES_OK;
}

static lv_fs_res_t asset_read(lv_fs_drv_t *drv, void *file_p, void *buf,
                              uint32_t btr, uint32_t *br)
{
    (void)drv;
    asset_cursor *c = file_p;
    uint32_t avail = c->pos < c->buf->len ? c->buf->len - c->pos : 0;
    uint32_t n = btr < avail ? btr : avail;
    memcpy(buf, c->buf->bytes + c->pos, n);
    c->pos += n;
    *br = n;
    return LV_FS_RES_OK;
}

static lv_fs_res_t asset_seek(lv_fs_drv_t *drv, void *file_p, uint32_t pos,
                              lv_fs_whence_t whence)
{
    (void)drv;
    asset_cursor *c = file_p;
    uint32_t target;
    switch (whence) {
        case LV_FS_SEEK_SET: target = pos; break;
        case LV_FS_SEEK_CUR: target = c->pos + pos; break;
        case LV_FS_SEEK_END: target = c->buf->len + pos; break;
        default: return LV_FS_RES_INV_PARAM;
    }
    if (target > c->buf->len) return LV_FS_RES_INV_PARAM;
    c->pos = target;
    return LV_FS_RES_OK;
}

static lv_fs_res_t asset_tell(lv_fs_drv_t *drv, void *file_p, uint32_t *pos_p)
{
    (void)drv;
    asset_cursor *c = file_p;
    *pos_p = c->pos;
    return LV_FS_RES_OK;
}

/* --- registration ----------------------------------------------------------- */

int lvjb_assets_init(void)
{
    if (g_drv_registered) return 0;
    lv_fs_drv_init(&g_drv);
    g_drv.letter = 'J';
    g_drv.cache_size = 0;
    g_drv.open_cb  = asset_open;
    g_drv.close_cb = asset_close;
    g_drv.read_cb  = asset_read;
    g_drv.seek_cb  = asset_seek;
    g_drv.tell_cb  = asset_tell;
    lv_fs_drv_register(&g_drv);
    g_drv_registered = true;
    return 0;
}

void lvjb_assets_deinit(void)
{
    if (g_drv_registered) {
        lv_fs_remove_drive('J');
        g_drv_registered = false;
    }
    for (int i = 0; i < LVJB_ASSET_CAP; i++) {
        buf_unref(g_assets[i].buf);
        memset(&g_assets[i], 0, sizeof g_assets[i]);
    }
}

bool lvjb_assets_src(const uint8_t *blob, uint32_t len)
{
    if (len < 10) return false;
    /* header: ver u8 | flags u8 | pad u16 | nameLen u16 | name | dataLen u32 | data */
    uint8_t ver = blob[0], flags = blob[1];
    uint16_t nlen = (uint16_t)(blob[4] | blob[5] << 8);
    if (ver != 1 || nlen == 0 || nlen > LVJB_ASSET_NAME_MAX) return false;
    if ((uint32_t)(6 + nlen + 4) > len) return false;
    char name[LVJB_ASSET_NAME_MAX + 1];
    memcpy(name, blob + 6, nlen); name[nlen] = '\0';
    /* fs paths: no ':' or '/' in names (keep "J:name" unambiguous) */
    for (uint16_t i = 0; i < nlen; i++)
        if (name[i] == ':' || name[i] == '/' || name[i] < 0x20) return false;
    const uint8_t *dlp = blob + 6 + nlen;
    uint32_t dlen = (uint32_t)dlp[0] | (uint32_t)dlp[1] << 8 |
                    (uint32_t)dlp[2] << 16 | (uint32_t)dlp[3] << 24;
    if (len != (uint32_t)(6 + nlen + 4 + dlen)) return false;

    asset_ent *e = asset_find(name);
    if (flags & 1) {                                   /* unregister */
        if (!e) return false;
        buf_unref(e->buf);
        e->buf = NULL; e->name[0] = '\0';
        return true;
    }
    if (dlen == 0) return false;
    asset_buf *nb = buf_new(dlp + 4, dlen);
    if (!nb) return false;
    if (e) {
        buf_unref(e->buf);                             /* old survives open cursors */
        e->buf = nb;
        return true;
    }
    e = asset_free_slot();
    if (!e) { buf_unref(nb); fprintf(stderr, "lvjb: asset table full\n"); return false; }
    snprintf(e->name, sizeof e->name, "%s", name);
    e->buf = nb;
    return true;
}