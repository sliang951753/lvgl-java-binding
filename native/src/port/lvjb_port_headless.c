/**
 * @file lvjb_port_headless.c
 * @brief Headless backend: real lv_display with a malloc draw buffer and a
 *        flush callback that just signals ready. Used by unit tests and CI
 *        (no windowing system needed). Also the reference minimal port.
 *
 * Benchmark extensions (env-triggered, inert when unset; SW path unchanged):
 *  - LVJB_HEADLESS_NANOVG (compile-time): render via NanoVG into an EGL pbuffer
 *    and read back to the CPU buffer (for pixel-parity captures).
 *  - lvjb_port_headless_dump_ppm(path): write the composed frame as P6 PPM.
 *  - LVJB_DRAG="x,y,radius,period_ms": a scripted pointer indev presses and
 *    drags in a circle around (x,y) to exercise move/drag redraw performance.
 */
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <stdbool.h>
#include <math.h>

#if defined(LVJB_HEADLESS_NANOVG) && LVJB_HEADLESS_NANOVG
#include "drivers/opengles/lv_opengles_pbuffer.h"
#include <GLES2/gl2.h>
#endif
#if defined(LV_USE_DRAW_THORVG_GL) && LV_USE_DRAW_THORVG_GL
#include "lv_draw_thorvg_gl.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>
static EGLDisplay g_egl_dpy; static EGLContext g_egl_ctx; static EGLSurface g_egl_surf;
static void hl_egl_init(void)
{
    if (g_egl_ctx) {
        eglMakeCurrent(g_egl_dpy, g_egl_surf, g_egl_surf, g_egl_ctx);
        return;
    }
    g_egl_dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLint maj, min; eglInitialize(g_egl_dpy, &maj, &min);
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint ca[] = {EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
        EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_NONE};
    EGLConfig cfg; EGLint n=0; eglChooseConfig(g_egl_dpy, ca, &cfg, 1, &n);
    const EGLint xa[] = {EGL_CONTEXT_MAJOR_VERSION,3,EGL_NONE};
    g_egl_ctx = eglCreateContext(g_egl_dpy, cfg, NULL, xa);
    const EGLint pa[] = {EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE};
    g_egl_surf = eglCreatePbufferSurface(g_egl_dpy, cfg, pa);
    eglMakeCurrent(g_egl_dpy, g_egl_surf, g_egl_surf, g_egl_ctx);
    fprintf(stderr, "headless-gl: EGL renderer=%s\n", glGetString(GL_RENDERER));
}
#endif

#define HL_HOR_RES 320
#define HL_VER_RES 240

static lv_display_t *g_disp;
static uint8_t *g_buf;          /* SW: composed frame; NanoVG: readback target */
static int g_w, g_h;

#if defined(LVJB_HEADLESS_NANOVG) && LVJB_HEADLESS_NANOVG
static lv_draw_buf_t *g_db;
#endif

/* Scripted drag state (LVJB_DRAG). */
static int g_drag_on = 0, g_drag_x = 0, g_drag_y = 0, g_drag_r = 0, g_drag_period = 1000;
static lv_indev_t *g_drag_indev;
static uint32_t g_drag_start;

static void drag_read_cb(lv_indev_t *indev, lv_indev_data_t *data)
{
    (void)indev;
    uint32_t now = lv_tick_get();
    uint32_t el = (now - g_drag_start) % (uint32_t)g_drag_period;
    /* press for the first 80% of the period, release for the rest */
    double phase = (double)el / (double)g_drag_period;
    if (phase < 0.8) {
        double ang = phase / 0.8 * 2.0 * 3.14159265358979;
        data->point.x = g_drag_x + (int)(g_drag_r * cos(ang));
        data->point.y = g_drag_y + (int)(g_drag_r * sin(ang));
        data->state = LV_INDEV_STATE_PRESSED;
    } else {
        data->point.x = g_drag_x; data->point.y = g_drag_y;
        data->state = LV_INDEV_STATE_RELEASED;
    }
    data->continue_reading = false;
}

/* D1c test hook: capture flush areas (partial-redraw assertions). */
static lvjb_flush_probe g_probe;
void lvjb_port_headless_set_flush_probe(lvjb_flush_probe cb) { g_probe = cb; }

/* D1d test hook: pixel readback of the last flushed frame (ARGB8888). */
int lvjb_port_headless_get_pixel(int x, int y, uint32_t *argb)
{
    if (!g_disp || !g_buf) return -1;
    if (x < 0 || y < 0 || x >= g_w || y >= g_h) return -1;
    const lv_color32_t *px = (const lv_color32_t *)g_buf;
    const lv_color32_t *p = &px[(size_t)y * g_w + x];
    *argb = ((uint32_t)p->alpha << 24) | ((uint32_t)p->red << 16) |
            ((uint32_t)p->green << 8) | p->blue;
    return 0;
}

/* Benchmark: dump the composed frame to a binary P6 PPM. */
int lvjb_port_headless_dump_ppm(const char *path)
{
    if (!g_disp || !g_buf) return -1;
#if defined(LVJB_HEADLESS_NANOVG) && LVJB_HEADLESS_NANOVG
    lv_opengles_pbuffer_read_to_draw_buf(g_disp, g_db);
    memcpy(g_buf, g_db->data, (size_t)g_w * g_h * sizeof(lv_color32_t));
#endif
    FILE *f = fopen(path, "wb");
    if (!f) return -1;
    fprintf(f, "P6\n%d %d\n255\n", g_w, g_h);
    const lv_color32_t *px = (const lv_color32_t *)g_buf;
    for (int y = 0; y < g_h; y++) {
        for (int x = 0; x < g_w; x++) {
            const lv_color32_t *p = &px[(size_t)y * g_w + x];
            fputc(p->red, f); fputc(p->green, f); fputc(p->blue, f);
        }
    }
    fclose(f);
    return 0;
}

static void hl_flush_cb(lv_display_t *disp, const lv_area_t *area, uint8_t *px_map)
{
    (void)px_map;
    if (g_probe) g_probe(area->x1, area->y1, area->x2, area->y2);
#if defined(LVJB_HEADLESS_NANOVG) && LVJB_HEADLESS_NANOVG
    /* Wait for the GPU render so frame timing reflects real render cost (fair vs SW).
     * Pixel readback is deferred to dump time, not done every frame. */
    if (lv_display_flush_is_last(disp)) glFinish();
#endif
    lv_display_flush_ready(disp);
    /* Env-driven frame dump so a Java driver can be pixel-compared across the SW
     * and GL headless ports without adding a JNI method. */
    {
        static const char * path;
        static int at = -1, n;
        if(at < 0) {
            path = getenv("LVJB_HEADLESS_DUMP");
            const char * a = getenv("LVJB_HEADLESS_DUMP_AT");
            at = a ? atoi(a) : 1;
            if(at < 0) at = 1;
        }
        if(path && (at == 0 || ++n == at)) {
            if(lvjb_port_headless_dump_ppm(path) == 0) fprintf(stderr, "HL dumped %s\n", path);
        }
    }
}

static int hl_init(const lvjb_port_cfg *cfg)
{
    g_w = cfg && cfg->width > 0 ? cfg->width : HL_HOR_RES;
    g_h = cfg && cfg->height > 0 ? cfg->height : HL_VER_RES;
    g_buf = malloc((size_t)g_w * g_h * sizeof(lv_color32_t));
    if (!g_buf) return -1;
#if defined(LVJB_HEADLESS_NANOVG) && LVJB_HEADLESS_NANOVG
    g_disp = lv_opengles_pbuffer_create(g_w, g_h);
    if (!g_disp) { free(g_buf); g_buf = NULL; return -1; }
    g_db = lv_draw_buf_create(g_w, g_h, LV_COLOR_FORMAT_ARGB8888, LV_STRIDE_AUTO);
    lv_display_set_color_format(g_disp, LV_COLOR_FORMAT_ARGB8888);
#elif defined(LV_USE_DRAW_THORVG_GL) && LV_USE_DRAW_THORVG_GL
    hl_egl_init();
    g_disp = lv_display_create(g_w, g_h);
    if (!g_disp) { free(g_buf); g_buf = NULL; return -1; }
    lv_display_set_color_format(g_disp, LV_COLOR_FORMAT_ARGB8888);
    lv_display_set_buffers(g_disp, g_buf, NULL,
                           (size_t)g_w * g_h * sizeof(lv_color32_t),
                           LV_DISPLAY_RENDER_MODE_DIRECT);
    lv_draw_thorvg_gl_init();
    /* Headless tests read g_buf via get_pixel/dump_ppm, so keep the CPU readback
     * (do NOT register zero-copy display buf here; that is for interactive ports). */
#else
    g_disp = lv_display_create(g_w, g_h);
    if (!g_disp) { free(g_buf); g_buf = NULL; return -1; }
    lv_display_set_color_format(g_disp, LV_COLOR_FORMAT_ARGB8888);
    lv_display_set_buffers(g_disp, g_buf, NULL,
                           (size_t)g_w * g_h * sizeof(lv_color32_t),
                           LV_DISPLAY_RENDER_MODE_DIRECT);
#endif
    lv_display_set_flush_cb(g_disp, hl_flush_cb);

    const char *drag = getenv("LVJB_DRAG");
    if (drag) {
        if (sscanf(drag, "%d,%d,%d,%d", &g_drag_x, &g_drag_y, &g_drag_r, &g_drag_period) >= 3) {
            g_drag_on = 1;
            g_drag_indev = lv_indev_create();
            lv_indev_set_type(g_drag_indev, LV_INDEV_TYPE_POINTER);
            lv_indev_set_read_cb(g_drag_indev, drag_read_cb);
            g_drag_start = lv_tick_get();
        }
    }
    return 0;
}

static void hl_run(void)
{
    /* test harness drives lv_timer_handler itself; nothing to loop here */
}

static void hl_deinit(void)
{
    if (g_disp) { lv_display_delete(g_disp); g_disp = NULL; }
#if defined(LVJB_HEADLESS_NANOVG) && LVJB_HEADLESS_NANOVG
    if (g_db) { lv_draw_buf_destroy(g_db); g_db = NULL; }
#elif defined(LV_USE_DRAW_THORVG_GL) && LV_USE_DRAW_THORVG_GL
    if (g_egl_dpy) eglMakeCurrent(g_egl_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
#endif
    free(g_buf); g_buf = NULL;
}

static const lvjb_port port_headless = { hl_init, hl_run, hl_deinit };

const lvjb_port *lvjb_port_get(void) { return &port_headless; }

void lvjb_port_set_cursor(int shape) { (void)shape; }