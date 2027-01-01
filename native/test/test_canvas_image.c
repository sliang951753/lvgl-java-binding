/* Minimal canvas-as-image repro: draw into a canvas via GL draw unit, then use
 * the canvas as an image src. Dumps (1) canvas CPU draw_buf, (2) display FBO.
 * Usage: test_canvas_image [dump_prefix] */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include "lv_draw_thorvg_gl.h"
#include <lvgl.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

static void dump_ppm(const char *path, const uint8_t *rgba, int w, int h, int flip)
{
    FILE *f=fopen(path,"wb"); if(!f) return;
    fprintf(f,"P6\n%d %d\n255\n",w,h);
    for(int y=0;y<h;y++){ int sy=flip?(h-1-y):y;
        for(int x=0;x<w;x++){ const uint8_t *p=rgba+((size_t)sy*w+x)*4;
            fputc(p[0],f);fputc(p[1],f);fputc(p[2],f); } }
    fclose(f); fprintf(stderr,"dumped %s (%dx%d)\n",path,w,h);
}

int main(int argc, char **argv)
{
    const char *pfx = argc>1?argv[1]:"ci";
    lvjb_core_init();
    const lvjb_port *p=lvjb_port_get();
    lvjb_port_cfg cfg={400,300,"canvas-image test"};
    if(p->init(&cfg)!=0){ fprintf(stderr,"port init failed\n"); return 1; }
    lv_obj_t *scr=lv_screen_active();
    lv_obj_set_style_bg_color(scr,lv_color_hex(0x202020),0);

    /* 1) canvas 200x150, fill red bg + green vector rect */
    int cw=200, ch=150;
    uint8_t *cbuf=malloc((size_t)cw*ch*4);
    lv_obj_t *canvas=lv_canvas_create(scr);
    lv_obj_set_pos(canvas,10,10);
    lv_canvas_set_buffer(canvas,cbuf,cw,ch,LV_COLOR_FORMAT_ARGB8888);
    lv_canvas_fill_bg(canvas,lv_color_hex(0xFF0000),LV_OPA_COVER);
    lv_layer_t layer; lv_canvas_init_layer(canvas,&layer);
    lv_draw_rect_dsc_t rd; lv_draw_rect_dsc_init(&rd);
    rd.bg_color=lv_color_hex(0x00FF00); rd.bg_opa=LV_OPA_COVER; rd.radius=0;
    lv_area_t a={20,20,120,100};
    lv_draw_rect(&layer,&rd,&a);
    lv_canvas_finish_layer(canvas,&layer);

    /* dump canvas CPU buffer (ARGB8888 LE = B,G,R,A) -> convert to RGB */
    uint8_t *rgb=malloc((size_t)cw*ch*4);
    for(int i=0;i<cw*ch;i++){ rgb[i*4+0]=cbuf[i*4+2]; rgb[i*4+1]=cbuf[i*4+1]; rgb[i*4+2]=cbuf[i*4+0]; rgb[i*4+3]=cbuf[i*4+3]; }
    char path[256]; snprintf(path,sizeof(path),"%s_canvas.ppm",pfx);
    dump_ppm(path,rgb,cw,ch,0);
    /* sample center pixel of the green rect (60,60) */
    fprintf(stderr,"canvas px(60,60) BGRA=%02x%02x%02x%02x  px(5,5)=%02x%02x%02x%02x\n",
        cbuf[(60*cw+60)*4+0],cbuf[(60*cw+60)*4+1],cbuf[(60*cw+60)*4+2],cbuf[(60*cw+60)*4+3],
        cbuf[(5*cw+5)*4+0],cbuf[(5*cw+5)*4+1],cbuf[(5*cw+5)*4+2],cbuf[(5*cw+5)*4+3]);

    /* 2) use canvas as image src on a second image widget */
    lv_obj_t *img=lv_image_create(scr);
    lv_image_set_src(img,lv_image_get_src(canvas));  /* canvas draw_buf as image src */
    lv_obj_set_pos(img,10,180);

    lv_obj_invalidate(scr);
    lv_timer_handler();
    lv_timer_handler();

    /* dump display FBO */
    int tw=0,th=0; GLuint tex=lv_draw_thorvg_gl_display_texture(&tw,&th);
    fprintf(stderr,"display tex=%u %dx%d\n",tex,tw,th);
    if(tex){
        GLuint f; glGenFramebuffers(1,&f); glBindFramebuffer(GL_FRAMEBUFFER,f);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
        uint8_t *px=malloc((size_t)tw*th*4);
        glReadPixels(0,0,tw,th,GL_RGBA,GL_UNSIGNED_BYTE,px);
        snprintf(path,sizeof(path),"%s_display.ppm",pfx);
        dump_ppm(path,px,tw,th,1);
        free(px); glDeleteFramebuffers(1,&f);
    } else {
        /* headless: dump the display CPU draw_buf (ARGB8888 LE) */
        lv_draw_buf_t *db=lv_display_get_buf_active(NULL);
        if(db && db->data){
            int dw=db->header.w, dh=db->header.h; uint32_t st=db->header.stride;
            uint8_t *dpx=malloc((size_t)dw*dh*4);
            for(int y=0;y<dh;y++){ const uint8_t *s=db->data+(size_t)y*st; uint8_t *d=dpx+(size_t)y*dw*4;
                for(int x=0;x<dw;x++){ d[x*4+0]=s[x*4+2]; d[x*4+1]=s[x*4+1]; d[x*4+2]=s[x*4+0]; d[x*4+3]=s[x*4+3]; } }
            snprintf(path,sizeof(path),"%s_display.ppm",pfx);
            dump_ppm(path,dpx,dw,dh,0);
            fprintf(stderr,"display px(110,80) BGRA=%02x%02x%02x%02x (canvas widget area)\n",
                db->data[(80*dw+110)*4+0],db->data[(80*dw+110)*4+1],db->data[(80*dw+110)*4+2],db->data[(80*dw+110)*4+3]);
            fprintf(stderr,"display px(110,250) BGRA=%02x%02x%02x%02x (img area)\n",
                db->data[(250*dw+110)*4+0],db->data[(250*dw+110)*4+1],db->data[(250*dw+110)*4+2],db->data[(250*dw+110)*4+3]);
            free(dpx);
        }
    }
    p->deinit();
    return 0;
}