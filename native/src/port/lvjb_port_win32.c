/**
 * @file lvjb_port_win32.c
 * @brief Win32 backend. Uses LVGL's built-in Windows driver
 *        (lv_windows_create_display + lv_windows_acquire_*_indev): a native
 *        window with a GDI frame buffer and pointer/keypad/encoder indevs.
 *        Java is unaware of any of this - same JNI surface as every port.
 *
 * Threading model (LVGL Windows driver, LV_USE_OS == LV_OS_WINDOWS):
 *   - lv_windows_create_display() spawns a window thread that owns the HWND
 *     and runs the Win32 message loop. Its window procedure wraps every
 *     LVGL access in lv_lock()/lv_unlock().
 *   - The bridge render thread calls lv_timer_handler (locks internally)
 *     and applies batches under lv_lock() (lvjb_bridge.c), so the two
 *     threads never touch LVGL concurrently.
 *   - lv_init() (LV_USE_WINDOWS) already installed the QPC tick source and
 *     the delay callback; the bridge keeps that tick source.
 *
 * Environment (viewing aids, logical resolution is never changed):
 *   LVJB_WIN32_ZOOM=<float>  magnify the window (e.g. 2 = 200 %)
 *
 * Window close: LVGL's driver deletes the display on WM_DESTROY and its
 * display-existence timer then calls exit(0) - the LVGL simulator
 * behavior. Closing the window therefore ends the process.
 */
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <stdio.h>
#include <stdlib.h>

#include "lvjb/lvjb_port.h"
#include <lvgl.h>

#if !LV_USE_WINDOWS
#error "lvjb_port_win32.c needs LV_USE_WINDOWS=1 (CMake passes LVJB_PORT_WIN32=1 to lv_conf.h)"
#endif

#define WIN32_DEFAULT_W 320
#define WIN32_DEFAULT_H 240

static lv_display_t *g_disp;
static HWND g_hwnd;

static int32_t zoom_level_from_env(void)
{
    int32_t zoom = LV_WINDOWS_ZOOM_BASE_LEVEL;   /* 100 = 1:1 */
    const char *env = getenv("LVJB_WIN32_ZOOM");
    if (env && env[0]) {
        double z = atof(env);
        if (z > 0.0) zoom = (int32_t)(z * LV_WINDOWS_ZOOM_BASE_LEVEL + 0.5);
    }
    return zoom;
}

static int win32_init(const lvjb_port_cfg *cfg)
{
    int w = cfg && cfg->width > 0 ? cfg->width : WIN32_DEFAULT_W;
    int h = cfg && cfg->height > 0 ? cfg->height : WIN32_DEFAULT_H;

    /* UTF-8 title -> UTF-16 for the W-API window */
    wchar_t title[128] = L"lvjb";
    if (cfg && cfg->title && cfg->title[0]) {
        if (!MultiByteToWideChar(CP_UTF8, 0, cfg->title, -1,
                                 title, (int)(sizeof title / sizeof title[0])))
            title[0] = L'\0';
    }

    /* MUST NOT hold lv_lock here: the window thread takes it in WM_CREATE
     * while this call waits for the window to exist.
     * simulator_mode = true: fixed logical resolution w x h (no resize),
     * like the SDL port; allow_dpi_override = false: LVGL DPI follows the
     * monitor DPI and the window is scaled for it. */
    g_disp = lv_windows_create_display(title, w, h, zoom_level_from_env(),
                                       false, false);
    if (!g_disp) {
        fprintf(stderr, "lvjb: win32: lv_windows_create_display failed\n");
        return -1;
    }
    g_hwnd = lv_windows_get_display_window_handle(g_disp);

    /* Input devices read context state the window thread writes: create
     * and bind them under the LVGL lock. Pointer = mouse/touch, keypad =
     * keyboard (+ IME text), encoder = mouse wheel (same set as SDL).
     * The driver binds each indev to the display and the default group. */
    lv_lock();
    lv_display_set_default(g_disp);
    bool ok = lv_windows_acquire_pointer_indev(g_disp) != NULL;
    ok = lv_windows_acquire_keypad_indev(g_disp) != NULL && ok;
    ok = lv_windows_acquire_encoder_indev(g_disp) != NULL && ok;
    lv_unlock();
    if (!ok) fprintf(stderr, "lvjb: win32: some input devices unavailable\n");
    return 0;
}

static void win32_run(void)
{
    /* bridge render loop owns lv_timer_handler; the window thread pumps
     * Win32 messages on its own. Nothing extra to do here. */
}

static void win32_deinit(void)
{
    /* Destroy the window ON ITS OWN THREAD (DestroyWindow is thread-
     * affine): WM_CLOSE -> DefWindowProc -> DestroyWindow -> WM_DESTROY,
     * where LVGL deletes the display under lv_lock and posts WM_QUIT so
     * the window thread exits. SendMessage blocks until that is done; the
     * caller does not hold lv_lock, so no deadlock. */
    if (g_hwnd && IsWindow(g_hwnd)) SendMessageW(g_hwnd, WM_CLOSE, 0, 0);
    g_hwnd = NULL;
    g_disp = NULL;
}

static const lvjb_port port_win32 = { win32_init, win32_run, win32_deinit };
const lvjb_port *lvjb_port_get(void) { return &port_win32; }

/* Headless-only test hooks: no-op stubs (bridge references them). */
void lvjb_port_headless_set_flush_probe(lvjb_flush_probe cb) { (void)cb; }
int lvjb_port_headless_get_pixel(int x, int y, unsigned int *argb)
{ (void)x; (void)y; (void)argb; return -1; }
int lvjb_port_headless_dump_ppm(const char *path) { (void)path; return -1; }

void lvjb_port_set_cursor(int shape)
{
    LPCSTR idc = IDC_ARROW;
    switch (shape) {
        case 1: idc = IDC_HAND;    break;
        case 2: idc = IDC_IBEAM;   break;
        case 3: idc = IDC_SIZEALL; break;
        case 4: idc = IDC_SIZEWE;  break;
        case 5: idc = IDC_SIZENS;  break;
        case 6: idc = IDC_CROSS;   break;
        case 7: idc = IDC_NO;      break;
        default: idc = IDC_ARROW;  break;
    }
    HCURSOR hcur = LoadCursorA(NULL, idc);
    if (hcur) {
        if (g_hwnd && IsWindow(g_hwnd))
            SetClassLongPtrA(g_hwnd, GCLP_HCURSOR, (LONG_PTR)hcur);
        SetCursor(hcur);
    }
}
