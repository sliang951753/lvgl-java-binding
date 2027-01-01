/* Visible widget benchmark for any lvjb port. Rich widget scene + vector art to
 * exercise the GL draw unit; forces continuous full redraws and reports FPS.
 * Usage: bench_widgets [run_seconds]   (env LVJB_BENCH_DUMP=path dumps a frame) */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <time.h>

static double now_sec(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return ts.tv_sec+ts.tv_nsec*1e-9; }

static void build_scene(lv_obj_t *scr)
{
    lv_obj_set_style_bg_color(scr, lv_color_hex(0x101820), 0);
    /* scale the 800x480 design up to the native display so text is readable
     * (coordinate scaling, not transform_scale: GL build_layer ignores transforms) */
    int dw = lv_display_get_horizontal_resolution(NULL);
    float S = (float)dw / 800.0f;
    #define SX(x) ((int)((x)*S))
    /* row of buttons */
    for(int i=0;i<6;i++){
        lv_obj_t *b=lv_button_create(scr);
        lv_obj_set_pos(b, SX(20+i*125), SX(20)); lv_obj_set_size(b,SX(115),SX(55));
        lv_obj_set_style_bg_color(b, lv_color_hex(0x30B060+i*0x101010), 0);
        lv_obj_t *l=lv_label_create(b); lv_label_set_text_fmt(l,"Btn %d",i); lv_obj_center(l);
    }
    /* bars + sliders */
    for(int i=0;i<4;i++){
        lv_obj_t *bar=lv_bar_create(scr); lv_obj_set_pos(bar,SX(20),SX(100+i*40)); lv_obj_set_size(bar,SX(500),SX(18));
        lv_bar_set_value(bar, 20+i*20, LV_ANIM_OFF);
        lv_obj_t *sl=lv_slider_create(scr); lv_obj_set_pos(sl,SX(540),SX(100+i*40)); lv_obj_set_size(sl,SX(220),SX(18));
        lv_slider_set_value(sl, 30+i*15, LV_ANIM_OFF);
    }
    /* labels + textarea + checkbox + switch */
    lv_obj_t *ta=lv_textarea_create(scr); lv_obj_set_pos(ta,SX(20),SX(280)); lv_obj_set_size(ta,SX(360),SX(70));
    lv_textarea_set_text(ta,"The quick brown fox jumps over the lazy dog. 0123456789");
    lv_obj_t *cb=lv_checkbox_create(scr); lv_obj_set_pos(cb,SX(400),SX(285)); lv_checkbox_set_text(cb,"Enable");
    lv_obj_t *sw=lv_switch_create(scr); lv_obj_set_pos(sw,SX(520),SX(320));
    /* vector artboard via lv_canvas (GL draw unit renders VECTOR tasks) */
    static uint8_t cbuf[340*120*4];
    lv_obj_t *cv=lv_canvas_create(scr); lv_obj_set_pos(cv,SX(20),SX(370));
    lv_canvas_set_buffer(cv,cbuf,340,120,LV_COLOR_FORMAT_ARGB8888);
    lv_canvas_fill_bg(cv,lv_color_hex(0x182028),LV_OPA_COVER);
    lv_layer_t layer; lv_canvas_init_layer(cv,&layer);
    lv_draw_vector_dsc_t *dsc=lv_draw_vector_dsc_create(&layer);
    lv_vector_path_t *p=lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
    lv_vector_path_append_rectangle(p,10,10,150,60,8,8);
    lv_draw_vector_dsc_set_fill_linear_gradient(dsc,10,10,160,70);
    lv_grad_stop_t stops[5]={
        {lv_color_hex(0xff0000),LV_OPA_COVER,0},{lv_color_hex(0xffff00),LV_OPA_COVER,64},
        {lv_color_hex(0x00ff00),LV_OPA_COVER,128},{lv_color_hex(0x00ffff),LV_OPA_COVER,192},
        {lv_color_hex(0x0000ff),LV_OPA_COVER,255}};
    lv_draw_vector_dsc_set_fill_gradient_color_stops(dsc,stops,5);
    lv_draw_vector_dsc_add_path(dsc,p); lv_draw_vector(dsc); lv_vector_path_delete(p);
    lv_vector_path_t *p2=lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
    lv_fpoint_t c={250,60}; lv_vector_path_append_circle(p2,&c,40,40);
    lv_draw_vector_dsc_set_fill_radial_gradient(dsc,250,60,40);
    lv_grad_stop_t rs[3]={{lv_color_hex(0xffffff),LV_OPA_COVER,0},{lv_color_hex(0xff8000),LV_OPA_COVER,128},{lv_color_hex(0x280050),LV_OPA_COVER,255}};
    lv_draw_vector_dsc_set_fill_gradient_color_stops(dsc,rs,3);
    lv_draw_vector_dsc_add_path(dsc,p2); lv_draw_vector(dsc); lv_vector_path_delete(p2);
    lv_draw_vector_dsc_delete(dsc);
    lv_canvas_finish_layer(cv,&layer);
}

int main(int argc, char **argv)
{
    double run_sec = argc>1 ? atof(argv[1]) : 8.0;
    lvjb_core_init();
    const lvjb_port *p=lvjb_port_get();
    int bw = getenv("LVJB_BENCH_W") ? atoi(getenv("LVJB_BENCH_W")) : 800;
    int bh = getenv("LVJB_BENCH_H") ? atoi(getenv("LVJB_BENCH_H")) : 480;
    lvjb_port_cfg cfg={bw,bh,"lvjb bench"};
    if(p->init(&cfg)!=0){ fprintf(stderr,"port init failed\n"); return 1; }
    lv_obj_t *scr=lv_screen_active();
    build_scene(scr);
#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
    lv_sysmon_show_performance(NULL);
#endif
    /* warm-up */
    double warm=now_sec()+1.5;
    while(now_sec()<warm){ lv_obj_invalidate(scr); lv_timer_handler(); usleep(1000); }
    double t0=now_sec(); long frames=0; double last_rep=t0; long last_cnt=0;
    const char *dump=getenv("LVJB_BENCH_DUMP");
    while(now_sec()-t0 < run_sec){
        lv_obj_invalidate(scr);
        lv_timer_handler();
        frames++;
        double now=now_sec();
        if(now-last_rep>=2.0){
            fprintf(stderr,"submitFPS=%.1f\n",(frames-last_cnt)/(now-last_rep));
#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
            lv_sysmon_performance_dump(NULL);
#endif
            last_rep=now; last_cnt=frames;
        }
        usleep(1000);
    }
    double el=now_sec()-t0;
    printf("BENCH frames=%ld elapsed=%.2fs FPS=%.1f\n",frames,el,frames/el);
    (void)dump;
    p->deinit();
    return 0;
}