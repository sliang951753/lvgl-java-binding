/* GfxBench-style VECTOR scene on the ACTUAL display port (Termux:GUI zero-copy),
 * measuring LVGL's own sysmon FPS (real refresh rate). Draws a grid of 2-stop
 * linear/radial gradient shapes DIRECTLY via lv_draw_vector (DRAW_MAIN event),
 * NOT through lv_canvas — mirrors the Java GfxBench El.canvas() VECTOR path.
 * Usage: bench_tgui [run_seconds] [count] */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include "lv_draw_thorvg_gl.h"
#include <lvgl.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <math.h>
#include <time.h>

static double now_sec(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return ts.tv_sec+ts.tv_nsec*1e-9; }
static int g_count = 20;
static float g_ang = 0;

static lv_color_t color(int n,int ka,int kb,int kc){
    return lv_color_make(30+(n*ka)%220, 30+(n*kb)%220, 30+(n*kc)%220);
}

/* DRAW_MAIN: render the gradient grid directly into the obj's layer (VECTOR tasks) */
static void draw_cb(lv_event_t *e)
{
    lv_obj_t *obj = lv_event_get_target_obj(e);
    lv_layer_t *layer = lv_event_get_layer(e);
    lv_area_t coords; lv_obj_get_coords(obj, &coords);
    float W = lv_area_get_width(&coords), H = lv_area_get_height(&coords);
    int count = g_count;
    int cols = (int)ceil(sqrt((double)count));
    int rows = (count + cols - 1) / cols;
    float cw = W / cols, ch = H / rows;
    lv_draw_vector_dsc_t *dsc = lv_draw_vector_dsc_create(layer);
    int n = 0;
    for(int r=0;r<rows;r++){
        for(int c=0;c<cols;c++){
            if(n>=count) break;
            int idx=n;
            float x=coords.x1+c*cw, y=coords.y1+r*ch, pad=cw*0.1f;
            float rot=g_ang+idx*7;
            float sc=0.7f+0.3f*sinf((g_ang+idx*11)*3.14159f/180);
            lv_matrix_t m; lv_matrix_identity(&m);
            lv_matrix_translate(&m, x+cw/2, y+ch/2);
            lv_matrix_rotate(&m, rot);
            lv_matrix_scale(&m, sc, sc);
            lv_matrix_translate(&m, -(x+cw/2), -(y+ch/2));
            lv_draw_vector_dsc_set_transform(dsc, &m);
            lv_color_t a=color(idx,37,53,71), b=color(idx,17,29,13);
            if(idx%2==0) lv_draw_vector_dsc_set_fill_linear_gradient(dsc, x+pad,y+pad,x+cw-pad,y+ch-pad);
            else lv_draw_vector_dsc_set_fill_radial_gradient(dsc, x+cw/2,y+ch/2,cw/2);
            lv_grad_stop_t stops[2]={{a,LV_OPA_COVER,0},{b,LV_OPA_COVER,255}};
            lv_draw_vector_dsc_set_fill_gradient_color_stops(dsc,stops,2);
            lv_vector_path_t *p=lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
            switch(idx%6){
                case 0: lv_vector_path_append_rectangle(p,x+pad,y+pad,cw-2*pad,ch-2*pad,0,0); break;
                case 1: lv_vector_path_append_rectangle(p,x+pad,y+pad,cw-2*pad,ch-2*pad,8,8); break;
                case 2: { lv_fpoint_t cc={x+cw/2,y+ch/2}; lv_vector_path_append_circle(p,&cc,fminf(cw,ch)/2-pad,fminf(cw,ch)/2-pad); break; }
                case 3: { lv_fpoint_t cc={x+cw/2,y+ch/2}; lv_vector_path_append_circle(p,&cc,(cw-2*pad)/2,(ch-2*pad)/2); break; }
                default: lv_vector_path_append_rectangle(p,x+pad,y+pad,cw-2*pad,ch-2*pad,6,6); break;
            }
            lv_draw_vector_dsc_add_path(dsc,p);
            lv_draw_vector(dsc);
            lv_vector_path_delete(p);
            n++;
        }
    }
    lv_draw_vector_dsc_delete(dsc);
}

int main(int argc, char **argv)
{
    double run_sec = argc>1 ? atof(argv[1]) : 10.0;
    if(argc>2) g_count = atoi(argv[2]);
    lvjb_core_init();
    const lvjb_port *p=lvjb_port_get();
    lvjb_port_cfg cfg={800,480,"lvjb tgui vector bench"};
    if(p->init(&cfg)!=0){ fprintf(stderr,"port init failed\n"); return 1; }
    lv_obj_t *scr=lv_screen_active();
    lv_obj_set_style_bg_color(scr,lv_color_hex(0x101820),0);
    lv_obj_t *panel=lv_obj_create(scr);
    lv_obj_remove_style_all(panel);
    lv_obj_set_size(panel, LV_PCT(100), LV_PCT(100));
    lv_obj_set_style_bg_opa(panel, LV_OPA_TRANSP, 0);
    lv_obj_add_event_cb(panel, draw_cb, LV_EVENT_DRAW_MAIN, NULL);
#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
    lv_sysmon_show_performance(NULL);
#endif
    double t0=now_sec(); double last_dump=t0; long frames=0;
    while(now_sec()-t0 < run_sec){
        g_ang = (float)(now_sec()-t0)*3.0f;
        lv_obj_invalidate(panel);
        lv_timer_handler();
        frames++;
        double now=now_sec();
        if(now-last_dump>=2.0){
#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
            lv_sysmon_performance_dump(NULL);
#endif
            fprintf(stderr,"submitFPS=%.1f\n",(frames)/(now-t0));
            last_dump=now;
        }
        usleep(1000);
    }
    double el=now_sec()-t0;
    printf("BENCH_TGUI_VECTOR frames=%ld elapsed=%.2fs submitFPS=%.1f (count=%d)\n",
           frames,el,frames/el,g_count);
    p->deinit();
    return 0;
}