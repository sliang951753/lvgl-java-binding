/**
 * @file lvjb_canvas.c
 * @brief D2: CANVAS widget — buffered draw target reusing the display-list
 *        engine (compile-once cache shared with VECTOR nodes), plus
 *        buffer-as-image export under "C:<name>".
 *
 * Replay path: DISPLAY_LIST compiles via lvjb_vector (same blob, same
 * engine), then lv_canvas_init_layer -> replay at origin (0,0) ->
 * lv_canvas_finish_layer. finish_layer explicitly dispatches descendant
 * sub-layers, so D1d CLIP regions work on canvas unchanged (one-shot:
 * pixels stay in the buffer; later refreshes are a plain image blit).
 *
 * Export lifetime mirrors the W4 asset table: the export holds a heap
 * lv_image_dsc_t COPY whose data points at the canvas draw buf's pixels,
 * refcounted (table ref + one per open decoder cursor). Re-export replaces
 * the dsc copy; the old pixels survive open cursors. Deleting the canvas
 * unregisters the name and drops the table ref — if cursors are still
 * open, ownership of the draw buf transfers to the export entry and the
 * pixels are freed at last close. No upcalls, no use-after-free.
 *
 * PUBLIC-API ONLY: lv_canvas_get_image / lv_draw_buf_* / lv_fs_* are
 * public; no private structs are touched.
 */
#include "lvjb/lvjb_canvas.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_vector.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

/* --- per-node state --------------------------------------------------------- */

typedef struct {
    uint32_t node_id;               /* 0 = empty */
    lv_draw_buf_t *buf;             /* heap-owned, attached to the canvas */
    char export_name[64];           /* empty = not exported */
} canvas_ent;

#define CANVAS_CAP 16
static canvas_ent g_canvas[CANVAS_CAP];

static canvas_ent *canvas_slot(uint32_t node_id, bool alloc)
{
    canvas_ent *free_slot = NULL;
    for (int i = 0; i < CANVAS_CAP; i++) {
        if (g_canvas[i].node_id == node_id) return &g_canvas[i];
        if (!free_slot && !g_canvas[i].node_id) free_slot = &g_canvas[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

/* --- export table ("C:<name>" -> refcounted image dsc copy) ------------------ */

typedef struct canvas_img {
    lv_image_dsc_t dsc;             /* header copy + data ptr into a draw buf */
    lv_draw_buf_t *owned_buf;       /* non-NULL = we own the pixels (canvas gone) */
    uint32_t refs;                  /* table ref + one per open cursor + one per
                                     * live widget src (variable srcs bypass the
                                     * fs driver, so widgets hold refs too) */
} canvas_img;

typedef struct {
    char name[64];                  /* empty = free slot */
    canvas_img *img;                /* current image (NULL if gone) */
} canvas_img_ent;

#define CANVAS_IMG_CAP 16
static canvas_img_ent g_exports[CANVAS_IMG_CAP];
static lv_fs_drv_t g_c_drv;
static bool g_c_drv_registered;

static canvas_img_ent *export_find(const char *name)
{
    for (int i = 0; i < CANVAS_IMG_CAP; i++)
        if (g_exports[i].name[0] && strcmp(g_exports[i].name, name) == 0)
            return &g_exports[i];
    return NULL;
}

static void img_unref(canvas_img *im)
{
    if (!im) return;
    if (im->refs) im->refs--;
    if (im->refs == 0) {
        if (im->owned_buf) lv_draw_buf_destroy(im->owned_buf);
        free(im);
    }
}

/* drop the table's ref on a name (unregister/replace). In-flight cursors
 * keep the dsc copy + pixels alive until their last close. Returns the
 * orphaned img if it survived (refs > 0), else NULL (already freed). */
static canvas_img *export_drop_name(const char *name)
{
    canvas_img_ent *e = export_find(name);
    if (!e) return NULL;
    canvas_img *im = e->img;
    e->img = NULL; e->name[0] = '\0';
    if (!im) return NULL;
    if (im->refs) im->refs--;
    if (im->refs == 0) {
        if (im->owned_buf) lv_draw_buf_destroy(im->owned_buf);
        free(im);
        return NULL;
    }
    return im;   /* cursors still open */
}

/* --- 'C:' fs driver: open returns the dsc copy with a ref bump --------------- */

typedef struct {
    canvas_img *img;
    uint32_t pos;
} c_cursor;

static void *c_open(lv_fs_drv_t *drv, const char *path, lv_fs_mode_t mode)
{
    (void)drv;
    if (mode & LV_FS_MODE_WR) return NULL;       /* read-only */
    canvas_img_ent *e = export_find(path);
    if (!e || !e->img) return NULL;
    c_cursor *c = malloc(sizeof *c);
    if (!c) return NULL;
    c->img = e->img; c->img->refs++; c->pos = 0;
    return c;
}

static lv_fs_res_t c_close(lv_fs_drv_t *drv, void *file_p)
{
    (void)drv;
    c_cursor *c = file_p;
    img_unref(c->img);
    free(c);
    return LV_FS_RES_OK;
}

/* The dsc is already-decoded pixels: reads serve the raw pixel bytes so
 * generic fs consumers work; the image decoder never reads (VARIABLE src
 * short-circuits to the dsc). */
static lv_fs_res_t c_read(lv_fs_drv_t *drv, void *file_p, void *buf,
                          uint32_t btr, uint32_t *br)
{
    (void)drv;
    c_cursor *c = file_p;
    uint32_t len = c->img->dsc.data_size;
    uint32_t avail = c->pos < len ? len - c->pos : 0;
    uint32_t n = btr < avail ? btr : avail;
    memcpy(buf, c->img->dsc.data + c->pos, n);
    c->pos += n;
    *br = n;
    return LV_FS_RES_OK;
}

static lv_fs_res_t c_seek(lv_fs_drv_t *drv, void *file_p, uint32_t pos,
                          lv_fs_whence_t whence)
{
    (void)drv;
    c_cursor *c = file_p;
    uint32_t len = c->img->dsc.data_size, target;
    switch (whence) {
        case LV_FS_SEEK_SET: target = pos; break;
        case LV_FS_SEEK_CUR: target = c->pos + pos; break;
        case LV_FS_SEEK_END: target = len + pos; break;
        default: return LV_FS_RES_INV_PARAM;
    }
    if (target > len) return LV_FS_RES_INV_PARAM;
    c->pos = target;
    return LV_FS_RES_OK;
}

static lv_fs_res_t c_tell(lv_fs_drv_t *drv, void *file_p, uint32_t *pos_p)
{
    (void)drv;
    c_cursor *c = file_p;
    *pos_p = c->pos;
    return LV_FS_RES_OK;
}

static void c_drv_ensure(void)
{
    if (g_c_drv_registered) return;
    lv_fs_drv_init(&g_c_drv);
    g_c_drv.letter = 'C';
    g_c_drv.cache_size = 0;
    g_c_drv.open_cb  = c_open;
    g_c_drv.close_cb = c_close;
    g_c_drv.read_cb  = c_read;
    g_c_drv.seek_cb  = c_seek;
    g_c_drv.tell_cb  = c_tell;
    lv_fs_drv_register(&g_c_drv);
    g_c_drv_registered = true;
}

/* --- live widget src refs ----------------------------------------------------
 * VARIABLE image srcs (dsc pointers) bypass the fs driver, so an IMAGE widget
 * holding "C:name" never opens a cursor. Track (obj -> img) pairs: acquire on
 * set, release when the obj is deleted or its src is replaced. */

typedef struct {
    lv_obj_t *obj;                  /* NULL = free slot */
    canvas_img *img;
} src_ref;

#define SRC_REF_CAP 32
static src_ref g_src_refs[SRC_REF_CAP];

static void src_ref_release(lv_obj_t *obj)
{
    for (int i = 0; i < SRC_REF_CAP; i++) {
        if (g_src_refs[i].obj == obj) {
            img_unref(g_src_refs[i].img);
            g_src_refs[i].obj = NULL;
            g_src_refs[i].img = NULL;
            return;
        }
    }
}

static void src_ref_acquire(lv_obj_t *obj, canvas_img *im)
{
    src_ref_release(obj);           /* one ref per obj (src replacement) */
    for (int i = 0; i < SRC_REF_CAP; i++) {
        if (!g_src_refs[i].obj) {
            g_src_refs[i].obj = obj;
            g_src_refs[i].img = im;
            im->refs++;
            return;
        }
    }
    fprintf(stderr, "lvjb: canvas src-ref table full\n");
}

/* --- buffer lifecycle --------------------------------------------------------- */

/* render the retained display list into the buffer (one-shot). */
static void canvas_render(lv_obj_t *obj, uint32_t node_id)
{
    if (!lvjb_vector_has(node_id)) return;
    lv_layer_t layer;
    lv_canvas_init_layer(obj, &layer);
    lvjb_vector_draw_into(obj, &layer, 0, 0);
    lv_canvas_finish_layer(obj, &layer);
}

bool lvjb_canvas_buffer(lv_obj_t *obj, uint32_t node_id,
                        const uint8_t *blob, uint32_t len)
{
    if (len != 12) return false;
    uint8_t ver = blob[0], cf = blob[1];
    int32_t w = (int32_t)((uint32_t)blob[4] | (uint32_t)blob[5] << 8 |
                          (uint32_t)blob[6] << 16 | (uint32_t)blob[7] << 24);
    int32_t h = (int32_t)((uint32_t)blob[8] | (uint32_t)blob[9] << 8 |
                          (uint32_t)blob[10] << 16 | (uint32_t)blob[11] << 24);
    if (ver != 1 || cf != 0 || w <= 0 || h <= 0 || w > 4096 || h > 4096)
        return false;

    canvas_ent *e = canvas_slot(node_id, true);
    if (!e) { fprintf(stderr, "lvjb: canvas cache full\n"); return false; }

    lv_draw_buf_t *nb = lv_draw_buf_create((uint32_t)w, (uint32_t)h,
                                           LV_COLOR_FORMAT_ARGB8888, LV_STRIDE_AUTO);
    if (!nb) return false;
    lv_draw_buf_clear(nb, NULL);                 /* transparent start */

    /* Rebuffer while exported: the old export keeps pointing at the OLD
     * pixels. Hand it ownership of the old buf (freed at its last unref);
     * the export entry stays valid for in-flight users until replaced. */
    if (e->buf && e->export_name[0]) {
        canvas_img_ent *xe = export_find(e->export_name);
        if (xe && xe->img && xe->img->owned_buf == NULL)
            xe->img->owned_buf = e->buf;
        e->buf = NULL;   /* ownership moved; do not destroy below */
    }
    /* detach from the widget BEFORE freeing (LVGL image src + cache) */
    lv_image_set_src(obj, NULL);
    if (e->buf) lv_draw_buf_destroy(e->buf);
    e->buf = nb;
    lv_canvas_set_draw_buf(obj, nb);
    /* size the widget to the buffer so the image blit covers it */
    lv_obj_set_size(obj, w, h);
    canvas_render(obj, node_id);                 /* retained list, if any */
    lv_obj_invalidate(obj);
    return true;
}

bool lvjb_canvas_clear(lv_obj_t *obj, uint32_t node_id, uint32_t argb)
{
    canvas_ent *e = canvas_slot(node_id, false);
    if (!e || !e->buf) return false;
    lv_color_t c = lv_color_make((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF);
    lv_canvas_fill_bg(obj, c, (lv_opa_t)(argb >> 24));
    lvjb_vector_forget(node_id);                 /* drop retained list */
    lv_obj_invalidate(obj);
    return true;
}

bool lvjb_canvas_display_list(lv_obj_t *obj, uint32_t node_id,
                              const uint8_t *blob, uint32_t len)
{
    canvas_ent *e = canvas_slot(node_id, false);
    if (!e || !e->buf) {
        fprintf(stderr, "lvjb: canvas %u: DISPLAY_LIST before CANVAS_BUFFER\n", node_id);
        return true;   /* consumed, rejected: nothing compiled, batch lives */
    }
    /* same compile-once cache as VECTOR nodes; bad lists keep the old one */
    lvjb_vector_set_display_list(node_id, blob, len);
    if (!lvjb_vector_has(node_id)) return true;
    canvas_render(obj, node_id);
    return true;
}

bool lvjb_canvas_export(lv_obj_t *obj, uint32_t node_id,
                        const char *name, uint32_t name_len)
{
    canvas_ent *e = canvas_slot(node_id, false);
    if (!e || !e->buf) return false;
    if (name_len > 63) return false;
    char nm[64];
    memcpy(nm, name, name_len); nm[name_len] = '\0';
    for (uint32_t i = 0; i < name_len; i++)
        if (nm[i] == ':' || nm[i] == '/' || nm[i] < 0x20) return false;

    /* drop a previous export of THIS node (any name) */
    if (e->export_name[0]) {
        export_drop_name(e->export_name);
        e->export_name[0] = '\0';
    }
    if (name_len == 0) return true;              /* explicit unregister */

    canvas_img_ent *slot = export_find(nm);
    if (!slot) {
        for (int i = 0; i < CANVAS_IMG_CAP; i++)
            if (!g_exports[i].name[0]) { slot = &g_exports[i]; break; }
    }
    if (!slot) { fprintf(stderr, "lvjb: canvas export table full\n"); return false; }

    canvas_img *im = malloc(sizeof *im);
    if (!im) return false;
    /* public getter: the draw buf is layout-compatible with lv_image_dsc_t;
     * copy header + data pointer into a heap dsc we own. Pixels stay in the
     * draw buf; the refcount keeps them alive for in-flight users. */
    lv_image_dsc_t *src = lv_canvas_get_image(obj);
    if (!src) { free(im); return false; }
    im->dsc = *src;
    im->owned_buf = NULL;                        /* canvas owns the pixels */
    im->refs = 1;                                /* table ref */
    if (slot->img) img_unref(slot->img);         /* replace: old survives cursors */
    slot->img = im;
    snprintf(slot->name, sizeof slot->name, "%s", nm);
    snprintf(e->export_name, sizeof e->export_name, "%s", nm);
    c_drv_ensure();
    return true;
}

void lvjb_canvas_forget(uint32_t node_id)
{
    canvas_ent *e = canvas_slot(node_id, false);
    if (!e || e->node_id != node_id) return;
    bool buf_owned_elsewhere = false;
    if (e->export_name[0]) {
        canvas_img_ent *xe = export_find(e->export_name);
        if (xe && xe->img && xe->img->refs > 1 && xe->img->owned_buf == NULL) {
            /* cursors open: the export survives the unregister and takes
             * the pixels; freed at last close, not here */
            xe->img->owned_buf = e->buf;
            buf_owned_elsewhere = true;
        }
        export_drop_name(e->export_name);
        e->export_name[0] = '\0';
    }
    if (e->buf && !buf_owned_elsewhere) lv_draw_buf_destroy(e->buf);
    e->buf = NULL;
    e->node_id = 0;
}

/* Resolve "C:<name>" to the exported dsc AND hold a widget ref for `obj`
 * (variable srcs bypass the fs driver; the ref keeps pixels alive until
 * the obj is deleted or its src is replaced). NULL if unknown. */
const void *lvjb_canvas_image_src(lv_obj_t *obj, const char *name, uint32_t name_len)
{
    if (name_len < 2 || name[0] != 'C' || name[1] != ':') return NULL;
    char nm[64];
    uint32_t n = name_len - 2;
    if (n > 63) return NULL;
    memcpy(nm, name + 2, n); nm[n] = '\0';
    canvas_img_ent *e = export_find(nm);
    if (!e || !e->img) return NULL;
    src_ref_acquire(obj, e->img);
    return &e->img->dsc;
}

/* Registry remove hook companion: drop any widget src ref held by obj. */
void lvjb_canvas_src_release(lv_obj_t *obj)
{
    src_ref_release(obj);
}

const void *lvjb_canvas_image(const char *name, uint32_t name_len)
{
    if (name_len < 2 || name[0] != 'C' || name[1] != ':') return NULL;
    char nm[64];
    uint32_t n = name_len - 2;
    if (n > 63) return NULL;
    memcpy(nm, name + 2, n); nm[n] = '\0';
    canvas_img_ent *e = export_find(nm);
    return e && e->img ? &e->img->dsc : NULL;
}

bool lvjb_canvas_pixel(lv_obj_t *obj, int32_t x, int32_t y, uint32_t *argb)
{
    canvas_ent *e = canvas_slot(lvjb_registry_id_of(obj), false);
    if (!e || !e->buf) return false;
    if (x < 0 || y < 0 ||
        x >= (int32_t)e->buf->header.w || y >= (int32_t)e->buf->header.h)
        return false;
    uint8_t *px = lv_draw_buf_goto_xy(e->buf, (uint32_t)x, (uint32_t)y);
    if (!px) return false;
    /* ARGB8888 in memory is BGRA byte order on LE (lv_color32_t layout) */
    *argb = (uint32_t)px[3] << 24 | (uint32_t)px[2] << 16 |
            (uint32_t)px[1] << 8 | px[0];
    return true;
}