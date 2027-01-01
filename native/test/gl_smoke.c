#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdio.h>
int main(void){
    lvjb_core_init();
    const lvjb_port *p = lvjb_port_get();
    lvjb_port_cfg cfg = {400, 300, "gl-smoke"};
    p->init(&cfg);
    lv_obj_t *scr = lv_screen_active();
    lv_obj_set_style_bg_color(scr, lv_color_hex(0x203040), 0);
    lv_obj_t *b = lv_button_create(scr); lv_obj_set_pos(b, 20, 20); lv_obj_set_size(b, 160, 60);
    lv_obj_set_style_bg_color(b, lv_color_hex(0x30B060), 0);
    lv_obj_t *l = lv_label_create(b); lv_label_set_text(l, "GL draw unit");
    lv_obj_center(l);
    lv_obj_t *bar = lv_bar_create(scr); lv_obj_set_pos(bar, 20, 120); lv_obj_set_size(bar, 300, 20);
    lv_bar_set_value(bar, 60, LV_ANIM_OFF);
    lv_obj_t *sl = lv_slider_create(scr); lv_obj_set_pos(sl, 20, 180); lv_obj_set_size(sl, 300, 20);
    lv_slider_set_value(sl, 40, LV_ANIM_OFF);
    for(int i=0;i<5;i++) lv_timer_handler();
    lvjb_port_headless_dump_ppm("gl_smoke.ppm");
    printf("GL smoke dumped\n");
    return 0;
}