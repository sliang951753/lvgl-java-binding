/**
 * @file lvjb_port_sdl.c
 * @brief SDL2 backend (smoke-test port). Uses LVGL's built-in SDL driver
 *        (lv_sdl_window_create): window + texture + mouse/keyboard indevs.
 *        Java is unaware of any of this — same 4-method JNI surface.
 *
 * Video driver selection is left to SDL itself:
 *   DISPLAY set        -> x11 (Termux:X11 / Xvfb / desktop)
 *   SDL_VIDEODRIVER=offscreen -> CI smoke without any display server
 */
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#if defined(__has_include) && __has_include(<SDL2/SDL.h>)
#  include <SDL2/SDL.h>
#else
#  include <SDL.h>
#endif

#define SDL_DEFAULT_W 320
#define SDL_DEFAULT_H 240

static lv_display_t *g_disp;
static char g_title[64];

static int sdl_init(const lvjb_port_cfg *cfg)
{
    int w = cfg && cfg->width > 0 ? cfg->width : SDL_DEFAULT_W;
    int h = cfg && cfg->height > 0 ? cfg->height : SDL_DEFAULT_H;
    /* create window BEFORE any lv_timer_handler runs (SDL event timer +
     * tick source are installed inside lv_sdl_window_create). */
    g_disp = lv_sdl_window_create(w, h);
    if (!g_disp) return -1;
    /* Viewing aid: LVJB_SDL_ZOOM magnifies the whole window (public
     * lv_sdl_window_set_zoom); logical resolution stays w×h so every
     * wire payload / layout coordinate is unchanged. */
    const char *zoom_env = getenv("LVJB_SDL_ZOOM");
    if (zoom_env && zoom_env[0]) {
        float z = (float)atof(zoom_env);
        if (z > 0.0f) lv_sdl_window_set_zoom(g_disp, z);
    }
    /* lv_sdl_window_create only makes the window; the input indevs are
     * separate in 9.6 and must be created + bound explicitly. */
    lv_indev_t *mouse = lv_sdl_mouse_create();
    if (mouse) lv_indev_set_display(mouse, g_disp);
    lv_indev_t *wheel = lv_sdl_mousewheel_create();
    if (wheel) lv_indev_set_display(wheel, g_disp);
    lv_indev_t *kbd = lv_sdl_keyboard_create();
    if (kbd) lv_indev_set_display(kbd, g_disp);
    if (cfg && cfg->title) {
        snprintf(g_title, sizeof g_title, "%s", cfg->title);
        lv_sdl_window_set_title(g_disp, g_title);
    }
    return 0;
}

static void sdl_run(void)
{
    /* bridge render loop owns lv_timer_handler; SDL input is serviced by
     * the driver's own 5ms lv_timer. Nothing extra to do here. */
}

static void sdl_deinit(void)
{
    if (g_disp) { lv_display_delete(g_disp); g_disp = NULL; }
}

static const lvjb_port port_sdl = { sdl_init, sdl_run, sdl_deinit };
const lvjb_port *lvjb_port_get(void) { return &port_sdl; }

/* Headless-only test hooks: no-op stubs (bridge references them). */
void lvjb_port_headless_set_flush_probe(lvjb_flush_probe cb) { (void)cb; }
int lvjb_port_headless_get_pixel(int x, int y, unsigned int *argb)
{ (void)x; (void)y; (void)argb; return -1; }
int lvjb_port_headless_dump_ppm(const char *path) { (void)path; return -1; }

void lvjb_port_set_cursor(int shape)
{
    static SDL_Cursor *s_cursors[8];
    if (shape < 0 || shape > 7) shape = 0;
    if (!s_cursors[shape]) {
        SDL_SystemCursor sc = SDL_SYSTEM_CURSOR_ARROW;
        switch (shape) {
            case 1: sc = SDL_SYSTEM_CURSOR_HAND;      break;
            case 2: sc = SDL_SYSTEM_CURSOR_IBEAM;     break;
            case 3: sc = SDL_SYSTEM_CURSOR_SIZEALL;   break;
            case 4: sc = SDL_SYSTEM_CURSOR_SIZEWE;    break;
            case 5: sc = SDL_SYSTEM_CURSOR_SIZENS;    break;
            case 6: sc = SDL_SYSTEM_CURSOR_CROSSHAIR; break;
            case 7: sc = SDL_SYSTEM_CURSOR_NO;        break;
            default: sc = SDL_SYSTEM_CURSOR_ARROW;    break;
        }
        s_cursors[shape] = SDL_CreateSystemCursor(sc);
    }
    if (s_cursors[shape]) SDL_SetCursor(s_cursors[shape]);
}
