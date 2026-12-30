/**
 * @file lvjb_port_headless.c
 * @brief Headless backend: real lv_display with a malloc draw buffer and a
 *        flush callback that just signals ready. Used by unit tests and CI
 *        (no windowing system needed). Also the reference minimal port.
 */
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdlib.h>

#define HL_HOR_RES 320
#define HL_VER_RES 240

static lv_display_t *g_disp;
static uint8_t *g_buf;

/* D1c test hook: capture flush areas (partial-redraw assertions).
 * Optional; NULL in normal runs. */
static lvjb_flush_probe g_probe;
void lvjb_port_headless_set_flush_probe(lvjb_flush_probe cb) { g_probe = cb; }

/* D1d test hook: pixel readback of the last flushed frame (ARGB8888).
 * The buffer is RENDER_MODE_DIRECT full-screen, so it holds the composed
 * frame after lv_refr_now. Returns 0 on success, -1 if out of bounds or
 * no display. Test-only; the binding itself never reads pixels back. */
int lvjb_port_headless_get_pixel(int x, int y, uint32_t *argb)
{
    if (!g_disp || !g_buf) return -1;
    int32_t w = lv_display_get_horizontal_resolution(g_disp);
    int32_t h = lv_display_get_vertical_resolution(g_disp);
    if (x < 0 || y < 0 || x >= w || y >= h) return -1;
    const lv_color32_t *px = (const lv_color32_t *)g_buf;
    const lv_color32_t *p = &px[(size_t)y * w + x];
    *argb = ((uint32_t)p->alpha << 24) | ((uint32_t)p->red << 16) |
            ((uint32_t)p->green << 8) | p->blue;
    return 0;
}

static void hl_flush_cb(lv_display_t *disp, const lv_area_t *area, uint8_t *px_map)
{
    (void)px_map;
    if (g_probe) g_probe(area->x1, area->y1, area->x2, area->y2);
    lv_display_flush_ready(disp);
}

static int hl_init(const lvjb_port_cfg *cfg)
{
    int w = cfg && cfg->width > 0 ? cfg->width : HL_HOR_RES;
    int h = cfg && cfg->height > 0 ? cfg->height : HL_VER_RES;
    g_buf = malloc((size_t)w * h * sizeof(lv_color32_t));
    if (!g_buf) return -1;
    g_disp = lv_display_create(w, h);
    if (!g_disp) { free(g_buf); g_buf = NULL; return -1; }
    lv_display_set_color_format(g_disp, LV_COLOR_FORMAT_ARGB8888);
    lv_display_set_buffers(g_disp, g_buf, NULL,
                           (size_t)w * h * sizeof(lv_color32_t),
                           LV_DISPLAY_RENDER_MODE_DIRECT);
    lv_display_set_flush_cb(g_disp, hl_flush_cb);
    return 0;
}

static void hl_run(void)
{
    /* test harness drives lv_timer_handler itself; nothing to loop here */
}

static void hl_deinit(void)
{
    if (g_disp) { lv_display_delete(g_disp); g_disp = NULL; }
    free(g_buf); g_buf = NULL;
}

static const lvjb_port port_headless = { hl_init, hl_run, hl_deinit };

const lvjb_port *lvjb_port_get(void) { return &port_headless; }

void lvjb_port_set_cursor(int shape) { (void)shape; }