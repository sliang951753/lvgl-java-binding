/**
 * @file lvjb_port_tgui.c
 * @brief Termux:GUI backend (native Android SurfaceView, Adreno hardware GPU).
 *        SurfaceView + shared AHardwareBuffer -> EGLImage -> GL texture; ThorVG GL
 *        draw unit renders layers; zero-copy present (GPU blit of display FBO to
 *        the HB FBO) + tgui_surface_view_set_buffer. Touch -> LVGL pointer indev.
 *        Java is unaware of any of this — same JNI surface.
 *
 * Requires LVJB_DRAW_THORVG_GL=ON, termux-gui-c, and the Termux:GUI app.
 * Native resolution comes from TGUI_EVENT_SURFACE_CHANGED (no scaling).
 */
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include "lv_draw_thorvg_gl.h"
#include <termuxgui/termuxgui.h>
#include <android/hardware_buffer.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <time.h>

static lv_display_t *g_disp;
static uint8_t *g_buf;
static int g_w, g_h;
static tgui_connection g_c;
static tgui_activity g_a;
static tgui_view g_sv = -1;
static tgui_hardware_buffer g_hb;
static GLuint g_tex, g_fbo, g_prog, g_u_tex;
static struct { int x, y; bool pressed; } g_touch;
static bool g_quit;

static double now_sec(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return ts.tv_sec+ts.tv_nsec*1e-9; }
static uint32_t tick_cb(void){ static double s=0; if(!s)s=now_sec(); return (uint32_t)((now_sec()-s)*1000.0); }

/* ---- present shader: R/B swap + Y-flip blit into the HB FBO ---------------- */
static void present_init(void)
{
    const char *vs =
        "attribute vec2 p; attribute vec2 uv; varying vec2 vuv;"
        "void main(){ gl_Position=vec4(p,0.,1.); vuv=uv; }";
    const char *fs =
        "precision mediump float; varying vec2 vuv; uniform sampler2D tex;"
        "void main(){ vec4 c=texture2D(tex,vuv); gl_FragColor=vec4(c.rgb,1.0); }";
    GLuint v=glCreateShader(GL_VERTEX_SHADER); glShaderSource(v,1,&vs,NULL); glCompileShader(v);
    GLuint f=glCreateShader(GL_FRAGMENT_SHADER); glShaderSource(f,1,&fs,NULL); glCompileShader(f);
    g_prog=glCreateProgram();
    glAttachShader(g_prog,v); glAttachShader(g_prog,f);
    glBindAttribLocation(g_prog,0,"p"); glBindAttribLocation(g_prog,1,"uv");
    glLinkProgram(g_prog); glDeleteShader(v); glDeleteShader(f);
    g_u_tex=glGetUniformLocation(g_prog,"tex");
}

/* Dump what is actually presented (called from both present paths). */
static void maybe_dump(void)
{
    if(!getenv("LVJB_TGUI_DUMP")) return;
    static int cnt=0; cnt++;
    const char *at=getenv("LVJB_TGUI_DUMP_AT");
    const char *sec=getenv("LVJB_TGUI_DUMP_SEC");
    static double t0=0; static int dumped=0;
    if(!t0) t0=now_sec();
    int go = sec ? (now_sec()-t0 >= atof(sec)) : (cnt>=(at?atoi(at):2));
    if(dumped || !go) return;
    dumped=1;
    glBindFramebuffer(GL_FRAMEBUFFER,g_fbo);
    uint8_t *hb=malloc((size_t)g_w*g_h*4);
    glReadPixels(0,0,g_w,g_h,GL_RGBA,GL_UNSIGNED_BYTE,hb);
    FILE *fp=fopen(getenv("LVJB_TGUI_DUMP"),"wb");
    if(fp){ fprintf(fp,"P6\n%d %d\n255\n",g_w,g_h);
        for(int y=g_h-1;y>=0;y--) for(int x=0;x<g_w;x++){ uint8_t *q=hb+((size_t)y*g_w+x)*4; fputc(q[0],fp);fputc(q[1],fp);fputc(q[2],fp); }
        fclose(fp); fprintf(stderr,"HB FBO dumped\n"); }
    free(hb);
    glBindFramebuffer(GL_FRAMEBUFFER,0);
}

/* 1:1 blit of the zero-copy display FBO into the presentable HB FBO. */
static void blit_display(GLuint tex, int tw, int th)
{
    GLuint rf; glGenFramebuffers(1,&rf); glBindFramebuffer(GL_READ_FRAMEBUFFER,rf);
    glFramebufferTexture2D(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER,g_fbo);
    glBlitFramebuffer(0,0,tw,th, 0,0,g_w,g_h, GL_COLOR_BUFFER_BIT, GL_NEAREST);
    glBindFramebuffer(GL_READ_FRAMEBUFFER,0); glBindFramebuffer(GL_DRAW_FRAMEBUFFER,0);
    glDeleteFramebuffers(1,&rf);
    maybe_dump();
}

static void flush_cb(lv_display_t *disp, const lv_area_t *area, uint8_t *px)
{
    (void)lv_draw_thorvg_gl_display_dirty();   /* this present consumes the flag */
    int tw=0, th=0;
    GLuint tex = lv_draw_thorvg_gl_display_texture(&tw,&th);
    if(getenv("LVJB_TGUI_FLUSH_DBG")){ static int fc=0; fc++;
        fprintf(stderr,"FLUSH n=%d tex=%u %dx%d surf=%dx%d path=%s\n", fc, tex, tw, th, g_w, g_h,
                (tex && tw==g_w && th==g_h)?"GPU":"CPU-FALLBACK"); }
    if (tex && tw==g_w && th==g_h) {
        /* Zero-copy: display FBO is already in HB orientation/color (GL render =
         * V-flip+R/B-swap of the CPU staging path; present shader is self-inverse),
         * so a plain 1:1 blit is correct (no shader swap/flip). */
        blit_display(tex, tw, th);
    } else {
        GLuint tmp; glGenTextures(1,&tmp); glBindTexture(GL_TEXTURE_2D,tmp);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,g_w,g_h,0,GL_RGBA,GL_UNSIGNED_BYTE,px);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glBindFramebuffer(GL_FRAMEBUFFER,g_fbo);
        glViewport(0,0,g_w,g_h);
        glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND); glDisable(GL_SCISSOR_TEST);
        glUseProgram(g_prog);
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D,tmp);
        glUniform1i(g_u_tex,0);
        float verts[]={ -1,-1,0,1,  1,-1,1,1,  -1,1,0,0,  1,1,1,0 };
        glEnableVertexAttribArray(0); glEnableVertexAttribArray(1);
        glVertexAttribPointer(0,2,GL_FLOAT,GL_FALSE,16,verts);
        glVertexAttribPointer(1,2,GL_FLOAT,GL_FALSE,16,verts+2);
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
        glDisableVertexAttribArray(0); glDisableVertexAttribArray(1);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        glDeleteTextures(1,&tmp);
    }
    maybe_dump();
    tgui_surface_view_set_buffer(g_c,g_a,g_sv,&g_hb);
    lv_display_flush_ready(disp);
}

static void mouse_read(lv_indev_t *indev, lv_indev_data_t *data)
{
    (void)indev; data->point.x=g_touch.x; data->point.y=g_touch.y;
    data->state=g_touch.pressed?LV_INDEV_STATE_PRESSED:LV_INDEV_STATE_RELEASED;
}

static void tgui_event_timer_cb(lv_timer_t *t)
{
    (void)t;
    tgui_event e; bool avail;
    while (tgui_poll_event(g_c,&e,&avail)==0 && avail) {
        if (e.type==TGUI_EVENT_DESTROY) g_quit=true;
        else if (e.type==TGUI_EVENT_TOUCH && e.touch.num_pointers>0 && e.touch.events>0) {
            tgui_touch_pointer *p=&e.touch.pointers[0][0];
            g_touch.x=p->x; g_touch.y=p->y;
            g_touch.pressed=(e.touch.action==TGUI_TOUCH_DOWN||e.touch.action==TGUI_TOUCH_MOVE);
        }
        tgui_event_destroy(&e);
    }
    /* Present a trailing display flush that happened after LVGL's last flush_cb;
     * otherwise an app that goes idle right after mounting keeps showing the
     * pre-content (blank) frame forever. */
    if (lv_draw_thorvg_gl_display_dirty()) {
        int tw=0, th=0;
        GLuint tex = lv_draw_thorvg_gl_display_texture(&tw,&th);
        if (tex && tw==g_w && th==g_h) {
            blit_display(tex, tw, th);
            tgui_surface_view_set_buffer(g_c,g_a,g_sv,&g_hb);
        }
    }
}

/* Build Adreno EGL context + HB-backed FBO at the negotiated surface size. */
static bool build_target(void)
{
    if (tgui_hardware_buffer_create(g_c,&g_hb,TGUI_HARDWARE_BUFFER_FORMAT_RGBA8888,g_w,g_h,
            TGUI_HARDWARE_BUFFER_CPU_NEVER,TGUI_HARDWARE_BUFFER_CPU_NEVER)!=0) {
        fprintf(stderr,"tgui: FAIL hb\n"); return false;
    }
    EGLDisplay d=eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLint maj,min; eglInitialize(d,&maj,&min);
    const EGLint ca[]={EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
        EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_NONE};
    EGLConfig cfg; EGLint n=0; eglChooseConfig(d,ca,&cfg,1,&n);
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint xa[]={EGL_CONTEXT_MAJOR_VERSION,3,EGL_NONE};
    EGLContext ctx=eglCreateContext(d,cfg,NULL,xa);
    const EGLint pa[]={EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE};
    EGLSurface dummy=eglCreatePbufferSurface(d,cfg,pa);
    eglMakeCurrent(d,dummy,dummy,ctx);
    fprintf(stderr,"tgui: EGL renderer=%s\n",glGetString(GL_RENDERER));

    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC getNative=(PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC)eglGetProcAddress("eglGetNativeClientBufferANDROID");
    PFNEGLCREATEIMAGEKHRPROC createImage=(PFNEGLCREATEIMAGEKHRPROC)eglGetProcAddress("eglCreateImageKHR");
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC imgTarget=(PFNGLEGLIMAGETARGETTEXTURE2DOESPROC)eglGetProcAddress("glEGLImageTargetTexture2DOES");
    if (!getNative||!createImage||!imgTarget){ fprintf(stderr,"tgui: FAIL EGL ext\n"); return false; }
    EGLClientBuffer cb=getNative(g_hb.buffer);
    EGLint attrs[]={EGL_IMAGE_PRESERVED_KHR,EGL_TRUE,EGL_NONE};
    EGLImageKHR img=createImage(d,EGL_NO_CONTEXT,EGL_NATIVE_BUFFER_ANDROID,cb,attrs);
    if (img==EGL_NO_IMAGE_KHR){ fprintf(stderr,"tgui: FAIL eglCreateImageKHR 0x%x\n",eglGetError()); return false; }
    glGenTextures(1,&g_tex); glBindTexture(GL_TEXTURE_2D,g_tex);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    imgTarget(GL_TEXTURE_2D,img); glBindTexture(GL_TEXTURE_2D,0);
    glGenFramebuffers(1,&g_fbo); glBindFramebuffer(GL_FRAMEBUFFER,g_fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,g_tex,0);
    fprintf(stderr,"tgui: HB FBO status=0x%x\n",glCheckFramebufferStatus(GL_FRAMEBUFFER));
    glBindFramebuffer(GL_FRAMEBUFFER,0);
    present_init();
    return true;
}

static int tgui_init(const lvjb_port_cfg *cfg)
{
    if (tgui_connection_create(&g_c)!=0){ fprintf(stderr,"tgui: FAIL conn\n"); return -1; }
    if (tgui_activity_create(g_c,&g_a,TGUI_ACTIVITY_NORMAL,NULL,false)!=0){ fprintf(stderr,"tgui: FAIL activity\n"); return -1; }
    tgui_activity_set_orientation(g_c,g_a,TGUI_ORIENTATION_LANDSCAPE);
    /* create surface view, then pump events until the surface size is negotiated */
    tgui_event e; bool avail; bool created=false;
    double wait_start = now_sec();
    while (!g_quit) {
        if (now_sec() - wait_start > 15.0) { fprintf(stderr,"tgui: surface wait timeout\n"); return -1; }
        while (tgui_poll_event(g_c,&e,&avail)==0 && avail) {
            if (e.type==TGUI_EVENT_CREATE && !created) {
                tgui_create_surface_view(g_c,g_a,&g_sv,NULL,TGUI_VIS_VISIBLE,true);
                tgui_surface_view_config(g_c,g_a,g_sv,0xff000000,
                    TGUI_MISMATCH_STICK_TOPLEFT,TGUI_MISMATCH_STICK_TOPLEFT,120);
                tgui_send_touch_event(g_c,g_a,g_sv,true);
                created=true;
            }
            else if (e.type==TGUI_EVENT_DESTROY) g_quit=true;
            else if (e.type==TGUI_EVENT_SURFACE_CHANGED) {
                g_w=e.surfaceChanged.width; g_h=e.surfaceChanged.height;
            }
            tgui_event_destroy(&e);
            if (created && g_w>0 && g_h>0) goto have_surface;
        }
        usleep(1000);
    }
have_surface:
    if (g_quit || g_w<=0 || g_h<=0){ fprintf(stderr,"tgui: no surface\n"); return -1; }
    fprintf(stderr,"tgui: native surface %dx%d\n",g_w,g_h);
    if (!build_target()) return -1;

    lv_tick_set_cb(tick_cb);
    g_disp=lv_display_create(g_w,g_h);
    if (!g_disp) return -1;
    g_buf=malloc((size_t)g_w*g_h*4);
    /* FULL, not DIRECT: the GPU draw unit renders into a persistent GPU FBO and
     * never writes the CPU buffer. DIRECT only redraws dirty areas and relies on
     * the buffer retaining the rest, which couples us to LVGL's clip/tile/flush
     * ordering (background FILL wiping untouched regions, trailing flush never
     * presented, tile layers sharing the buffer). FULL re-renders the whole
     * screen on any invalidation and flushes once — the natural GPU model.
     * Idle frames still cost nothing: LVGL skips refresh when nothing is dirty. */
    lv_display_set_buffers(g_disp,g_buf,NULL,(size_t)g_w*g_h*4,LV_DISPLAY_RENDER_MODE_FULL);
    lv_display_set_color_format(g_disp,LV_COLOR_FORMAT_ARGB8888);
    lv_display_set_flush_cb(g_disp,flush_cb);
    lv_draw_thorvg_gl_init();
    lv_draw_thorvg_gl_set_display_buf(g_buf);   /* zero-copy display */

    lv_indev_t *mouse=lv_indev_create();
    lv_indev_set_type(mouse,LV_INDEV_TYPE_POINTER);
    lv_indev_set_read_cb(mouse,mouse_read);
    lv_indev_set_display(mouse,g_disp);
    lv_timer_create(tgui_event_timer_cb,5,NULL);
    return 0;
}

static void tgui_run(void){ /* bridge owns lv_timer_handler; events via 5ms timer */ }

static void tgui_deinit(void)
{
    if (g_disp){ lv_display_delete(g_disp); g_disp=NULL; }
    lv_draw_thorvg_gl_release_context();
    free(g_buf); g_buf=NULL;
    tgui_connection_destroy(g_c);
}

static const lvjb_port port_tgui = { tgui_init, tgui_run, tgui_deinit };
const lvjb_port *lvjb_port_get(void){ return &port_tgui; }

void lvjb_port_headless_set_flush_probe(lvjb_flush_probe cb){ (void)cb; }
int lvjb_port_headless_get_pixel(int x,int y,unsigned int *argb){ (void)x;(void)y;(void)argb; return -1; }
int lvjb_port_headless_dump_ppm(const char *path){ (void)path; return -1; }
void lvjb_port_set_cursor(int shape){ (void)shape; }