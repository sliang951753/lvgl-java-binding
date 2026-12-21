/* Reference runner: ORIGINAL LVGL 9.6.1 demos/widgets at 1280x720 SDL.
 * Throwaway comparison harness — NOT part of the binding build. */
#define LV_USE_DEMO_WIDGETS 1
#include <lvgl.h>
#include <SDL2/SDL.h>
#include "demos/lv_demos.h"
#include <unistd.h>

int main(void)
{
    lv_init();
    lv_display_t *disp = lv_sdl_window_create(1280, 720);
    lv_sdl_window_set_title(disp, "ORIGINAL lvgl widgets demo");
    lv_indev_t *mouse = lv_sdl_mouse_create();
    lv_indev_set_display(mouse, disp);
    lv_indev_t *wheel = lv_sdl_mousewheel_create();
    lv_indev_set_display(wheel, disp);
    lv_indev_t *kbd = lv_sdl_keyboard_create();
    lv_indev_set_display(kbd, disp);
    lv_demo_widgets();
    while (1) {
        lv_timer_handler();
        usleep(5000);
    }
    return 0;
}