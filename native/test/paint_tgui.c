/* Interactive vector paint app on the ACTUAL display port (Termux:GUI zero-copy).
 * Touch draws round-cap stroke segments into a full-screen canvas via lv_draw_line
 * (LINE tasks -> ThorVG GL draw unit). LVGL perf monitor stays ON (bottom-right FPS).
 * Toolbar: color swatches + brush size + clear. Usage: paint_tgui [run_seconds=0 forever] */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include "lv_draw_thorvg_gl.h"
#include <lvgl.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <time.h>

static double now_sec(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return ts.tv_sec+ts.tv_nsec*1e-9; }

static lv_obj_t *g_canvas;
static uint8_t *g_cbuf;
static int g_cw, g_ch;
static lv_point_t g_last;
static bool g_drawing=false;
static int g_color_idx=0;
static int g_brush=10;
static uint32_t g_colors[]={0xFF3030,0x30B060,0x3090FF,0xFFD030,0xFF60C0,0x40E0E0,0xFFFFFF,0x202020};
#define NCOLOR ((int)(sizeof(g_colors)/sizeof(g_colors[0])))

static void draw_seg(lv_point_t a, lv_point_t b)
{
    lv_layer_t layer; lv_canvas_init_layer(g_canvas,&layer);
    lv_draw_line_dsc_t dsc; lv_draw_line_dsc_init(&dsc);
    dsc.p1.x=a.x; dsc.p1.y=a.y; dsc.p2.x=b.x; dsc.p2.y=b.y;
    dsc.color=lv_color_hex(g_colors[g_color_idx]); dsc.width=g_brush; dsc.opa=LV_OPA_COVER;
    dsc.round_start=1; dsc.round_end=1;
    lv_draw_line(&layer,&dsc);
    lv_canvas_finish_layer(g_canvas,&layer);
}

static void touch_cb(lv_event_t *e)
{
    lv_event_code_t code=lv_event_get_code(e);
    lv_indev_t *indev=lv_indev_active();
    if(!indev) return;
    lv_point_t p; lv_indev_get_point(indev,&p);
    if(code==LV_EVENT_PRESSED){ g_last=p; g_drawing=true; draw_seg(p,p); }
    else if(code==LV_EVENT_PRESSING && g_drawing){ draw_seg(g_last,p); g_last=p; }
    else if(code==LV_EVENT_RELEASED || code==LV_EVENT_PRESS_LOST){ g_drawing=false; }
}

static void color_cb(lv_event_t *e){ g_color_idx=(int)(lv_uintptr_t)lv_event_get_user_data(e); }
static void clear_cb(lv_event_t *e){ (void)e; lv_canvas_fill_bg(g_canvas,lv_color_hex(0x182028),LV_OPA_COVER); lv_obj_invalidate(g_canvas); }
static void brush_cb(lv_event_t *e){ int d=(int)(lv_uintptr_t)lv_event_get_user_data(e); g_brush+=d; if(g_brush<2)g_brush=2; if(g_brush>60)g_brush=60; }

int main(int argc, char **argv)
{
    double run_sec = argc>1 ? atof(argv[1]) : 0.0;  /* 0 = run until quit */
    lvjb_core_init();
    const lvjb_port *p=lvjb_port_get();
    lvjb_port_cfg cfg={800,480,"lvjb vector paint"};
    if(p->init(&cfg)!=0){ fprintf(stderr,"port init failed\n"); return 1; }
    lv_obj_t *scr=lv_screen_active();
    lv_obj_set_style_bg_color(scr,lv_color_hex(0x182028),0);

    g_cw=lv_display_get_horizontal_resolution(NULL);
    g_ch=lv_display_get_vertical_resolution(NULL);
    g_cbuf=malloc((size_t)g_cw*g_ch*4);
    g_canvas=lv_canvas_create(scr);
    lv_obj_set_pos(g_canvas,0,0);
    lv_canvas_set_buffer(g_canvas,g_cbuf,g_cw,g_ch,LV_COLOR_FORMAT_ARGB8888);
    lv_canvas_fill_bg(g_canvas,lv_color_hex(0x182028),LV_OPA_COVER);

    /* transparent touch layer over the canvas */
    lv_obj_t *pad=lv_obj_create(scr);
    lv_obj_remove_style_all(pad);
    lv_obj_set_size(pad,LV_PCT(100),LV_PCT(100));
    lv_obj_set_style_bg_opa(pad,LV_OPA_TRANSP,0);
    lv_obj_add_flag(pad,LV_OBJ_FLAG_CLICKABLE);
    lv_obj_add_event_cb(pad,touch_cb,LV_EVENT_ALL,NULL);

    /* toolbar: color swatches + brush +/- + clear */
    lv_obj_t *bar=lv_obj_create(scr);
    lv_obj_set_size(bar,LV_PCT(100),64);
    lv_obj_align(bar,LV_ALIGN_TOP_MID,0,0);
    lv_obj_set_style_bg_color(bar,lv_color_hex(0x101820),0);
    lv_obj_set_style_bg_opa(bar,LV_OPA_80,0);
    lv_obj_set_style_border_width(bar,0,0);
    lv_obj_set_style_pad_all(bar,6,0);
    lv_obj_set_flex_flow(bar,LV_FLEX_FLOW_ROW);
    lv_obj_set_flex_align(bar,LV_FLEX_ALIGN_START,LV_FLEX_ALIGN_CENTER,LV_FLEX_ALIGN_CENTER);
    for(int i=0;i<NCOLOR;i++){
        lv_obj_t *sw=lv_obj_create(bar);
        lv_obj_set_size(sw,44,44);
        lv_obj_set_style_bg_color(sw,lv_color_hex(g_colors[i]),0);
        lv_obj_set_style_bg_opa(sw,LV_OPA_COVER,0);
        lv_obj_set_style_radius(sw,22,0);
        lv_obj_set_style_border_width(sw,2,0);
        lv_obj_set_style_border_color(sw,lv_color_hex(0xFFFFFF),0);
        lv_obj_add_flag(sw,LV_OBJ_FLAG_CLICKABLE);
        lv_obj_add_event_cb(sw,color_cb,LV_EVENT_CLICKED,(void*)(lv_uintptr_t)i);
    }
    lv_obj_t *bm=lv_button_create(bar); lv_obj_set_size(bm,44,44);
    lv_obj_t *bml=lv_label_create(bm); lv_label_set_text(bml,"-"); lv_obj_center(bml);
    lv_obj_add_event_cb(bm,brush_cb,LV_EVENT_CLICKED,(void*)(lv_uintptr_t)(-2));
    lv_obj_t *bp=lv_button_create(bar); lv_obj_set_size(bp,44,44);
    lv_obj_t *bpl=lv_label_create(bp); lv_label_set_text(bpl,"+"); lv_obj_center(bpl);
    lv_obj_add_event_cb(bp,brush_cb,LV_EVENT_CLICKED,(void*)(lv_uintptr_t)2);
    lv_obj_t *cl=lv_button_create(bar); lv_obj_set_size(cl,80,44);
    lv_obj_t *cll=lv_label_create(cl); lv_label_set_text(cll,"Clear"); lv_obj_center(cll);
    lv_obj_add_event_cb(cl,clear_cb,LV_EVENT_CLICKED,NULL);

#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
    lv_sysmon_show_performance(NULL);
#endif
    double t0=now_sec(); double last_rep=t0; long frames=0; int dumped=0;
    while(1){
        lv_timer_handler();
        frames++;
        double now=now_sec();
        if(!dumped && now-t0>=3.0){
            dumped=1;
            int tw=0,th=0; GLuint tex=lv_draw_thorvg_gl_display_texture(&tw,&th);
            fprintf(stderr,"paint dump: display tex=%u %dx%d\n",tex,tw,th);
            if(tex){
                GLuint f; glGenFramebuffers(1,&f); glBindFramebuffer(GL_FRAMEBUFFER,f);
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
                uint8_t *px=malloc((size_t)tw*th*4);
                glReadPixels(0,0,tw,th,GL_RGBA,GL_UNSIGNED_BYTE,px);
                FILE *fp=fopen("/data/data/com.termux/files/home/.hermes/cache/scratch/paint_dump.ppm","wb");
                if(fp){ fprintf(fp,"P6\n%d %d\n255\n",tw,th);
                    for(int y=th-1;y>=0;y--) for(int x=0;x<tw;x++){ uint8_t *q=px+((size_t)y*tw+x)*4; fputc(q[0],fp);fputc(q[1],fp);fputc(q[2],fp); }
                    fclose(fp); fprintf(stderr,"paint dumped\n"); }
                free(px); glDeleteFramebuffers(1,&f); glBindFramebuffer(GL_FRAMEBUFFER,0);
            }
        }
        if(now-last_rep>=2.0){
#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
            lv_sysmon_performance_dump(NULL);
#endif
            last_rep=now;
        }
        if(run_sec>0 && now-t0>=run_sec) break;
        usleep(1000);
    }
    p->deinit();
    return 0;
}