#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
int main(int argc, char **argv){
    int run_ms = argc>1 ? atoi(argv[1]) : 4000;
    lvjb_core_init();
    const lvjb_port *p = lvjb_port_get();
    lvjb_port_cfg cfg = {800, 480, "lvjb SDL-EGL smoke"};
    if (p->init(&cfg)!=0){ fprintf(stderr,"port init failed\n"); return 1; }
    lv_obj_t *scr = lv_screen_active();
    lv_obj_set_style_bg_color(scr, lv_color_hex(0x101820), 0);
    lv_obj_t *b = lv_button_create(scr); lv_obj_set_pos(b,30,30); lv_obj_set_size(b,200,70);
    lv_obj_set_style_bg_color(b, lv_color_hex(0x30B060), 0);
    lv_obj_t *l = lv_label_create(b); lv_label_set_text(l,"SDL-EGL + ThorVG GL"); lv_obj_center(l);
    lv_obj_t *bar = lv_bar_create(scr); lv_obj_set_pos(bar,30,140); lv_obj_set_size(bar,400,24); lv_bar_set_value(bar,65,LV_ANIM_OFF);
    lv_obj_t *sl = lv_slider_create(scr); lv_obj_set_pos(sl,30,210); lv_obj_set_size(sl,400,24); lv_slider_set_value(sl,40,LV_ANIM_OFF);
    lv_obj_t *ta = lv_textarea_create(scr); lv_obj_set_pos(ta,30,280); lv_obj_set_size(ta,400,60);
    lv_textarea_set_placeholder_text(ta,"type here...");
    long frames=0; uint32_t t0=lv_tick_get();
    while(lv_tick_get()-t0 < (uint32_t)run_ms){
        lv_obj_invalidate(scr);
        lv_timer_handler();
        frames++;
        usleep(1000);
    }
    float el=(lv_tick_get()-t0)/1000.0f;
    printf("SDL-EGL smoke: frames=%ld elapsed=%.2fs FPS=%.1f\n",frames,el,frames/el);
    if(getenv("SEGL_DUMP")){
        extern void glReadPixels(int,int,int,int,unsigned,unsigned,void*);
        uint8_t *px=malloc((size_t)800*480*4);
        glReadPixels(0,0,800,480,0x1908/*GL_RGBA*/,0x1401/*GL_UNSIGNED_BYTE*/,px);
        FILE *fp=fopen(getenv("SEGL_DUMP"),"wb");
        if(fp){ fprintf(fp,"P6\n800 480\n255\n");
            for(int y=479;y>=0;y--) for(int x=0;x<800;x++){
                uint8_t *p=px+((size_t)y*800+x)*4; fputc(p[0],fp);fputc(p[1],fp);fputc(p[2],fp);
            } fclose(fp); printf("dumped %s\n",getenv("SEGL_DUMP")); }
        free(px);
    }
    p->deinit();
    return 0;
}