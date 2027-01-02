/**
 * @file lvjb_port_sdl_egl.c
 * @brief SDL2-EGL backend with the ThorVG GL draw unit (GPU vector/canvas).
 *        SDL2 owns window + events + EGL context (SDL_GL_CreateContext abstracts
 *        X11/Wayland); ThorVG GL renders layers; the display layer is presented
 *        zero-copy (GPU blit of its FBO texture to the window) + SDL_GL_SwapWindow.
 *        Java is unaware of any of this — same JNI surface.
 *
 * Requires LVJB_DRAW_THORVG_GL=ON (ThorVG GL draw unit) and SDL2 with EGL/GLES.
 *   DISPLAY set / Termux:X11 -> x11 (Mesa software unless Adreno via ANativeWindow)
 */
#include "lvjb/lvjb_port.h"
#include "lvjb/lvjb_bridge.h"
#include <lvgl.h>
#include "lv_draw_thorvg_gl.h"
#define SDL_MAIN_HANDLED
#if defined(__has_include) && __has_include(<SDL2/SDL.h>)
#  include <SDL2/SDL.h>
#else
#  include <SDL.h>
#endif
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define DEFAULT_W 800
#define DEFAULT_H 480

static lv_display_t *g_disp;
static SDL_Window *g_win;
static SDL_GLContext g_glctx;
static uint8_t *g_buf;
static int g_w, g_h, g_dw, g_dh;
static GLuint g_prog, g_u_tex, g_vao, g_vbo;
static struct { int x, y; bool pressed; } g_mouse;
static char g_title[64];

/* ---- present shader: R/B swap + Y-flip blit to the window ------------------ */
static void present_init(void)
{
    const char *vs =
        "attribute vec2 p; attribute vec2 uv; varying vec2 vuv;"
        "void main(){ gl_Position=vec4(p,0.,1.); vuv=uv; }";
    const char *fs =
        "precision mediump float; varying vec2 vuv; uniform sampler2D tex;"
        "void main(){ vec4 c=texture2D(tex,vuv); gl_FragColor=vec4(c.rgb,1.0); }";
    GLuint v = glCreateShader(GL_VERTEX_SHADER); glShaderSource(v,1,&vs,NULL); glCompileShader(v);
    GLuint f = glCreateShader(GL_FRAGMENT_SHADER); glShaderSource(f,1,&fs,NULL); glCompileShader(f);
    g_prog = glCreateProgram();
    glAttachShader(g_prog,v); glAttachShader(g_prog,f);
    glBindAttribLocation(g_prog,0,"p"); glBindAttribLocation(g_prog,1,"uv");
    glLinkProgram(g_prog); glDeleteShader(v); glDeleteShader(f);
    g_u_tex = glGetUniformLocation(g_prog,"tex");
    /* Static VBO holding both upright (offset 0) and Y-flipped (offset 4) quads
     * so ANGLE D3D11 never re-uploads client-side vertex arrays per frame. */
    static const float quad_verts[32] = {
        /* 0..3: upright (zero-copy GPU FBO) */
        -1,-1,0,0,   1,-1,1,0,  -1,1,0,1,   1,1,1,1,
        /* 4..7: Y-flipped (CPU upload fallback) */
        -1,-1,0,1,   1,-1,1,1,  -1,1,0,0,   1,1,1,0
    };
    glGenVertexArrays(1, &g_vao);
    glBindVertexArray(g_vao);
    glGenBuffers(1, &g_vbo);
    glBindBuffer(GL_ARRAY_BUFFER, g_vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quad_verts), quad_verts, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 16, (const void *)0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 16, (const void *)8);
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

static void blit_texture(GLuint tex, int flip_y)
{
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, g_dw, g_dh);
    glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND); glDisable(GL_SCISSOR_TEST);
    glUseProgram(g_prog);
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, tex);
    glUniform1i(g_u_tex,0);
    glBindVertexArray(g_vao);
    glDrawArrays(GL_TRIANGLE_STRIP, flip_y ? 4 : 0, 4);
    glBindVertexArray(0);
}

static void flush_cb(lv_display_t *disp, const lv_area_t *area, uint8_t *px)
{
    (void)area;
    (void)lv_draw_thorvg_gl_display_dirty();   /* this present consumes the flag */
    int tw=0, th=0;
    GLuint tex = lv_draw_thorvg_gl_display_texture(&tw,&th);
    if (tex && tw==g_w && th==g_h) {
        blit_texture(tex, 0);              /* zero-copy GPU->GPU (already GL-oriented) */
    } else {
        /* fallback: upload CPU draw_buf to a temp texture then blit (top-down -> flip Y) */
        GLuint t; glGenTextures(1,&t); glBindTexture(GL_TEXTURE_2D,t);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,g_w,g_h,0,GL_RGBA,GL_UNSIGNED_BYTE,px);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        blit_texture(t, 1); glDeleteTextures(1,&t);
    }
    if(getenv("LVJB_SDL_DUMP")){
        static int cnt=0; cnt++;
        if(cnt<=6 && px){
            char path[512]; snprintf(path,sizeof(path),"%s.%d",getenv("LVJB_SDL_DUMP"),cnt);
            FILE *fp=fopen(path,"wb");
            if(fp){ fprintf(fp,"P6\n%d %d\n255\n",g_w,g_h);
                for(int y=0;y<g_h;y++) for(int x=0;x<g_w;x++){ uint8_t *q=px+((size_t)y*g_w+x)*4; fputc(q[2],fp);fputc(q[1],fp);fputc(q[0],fp); }
                fclose(fp); fprintf(stderr,"SDL px dumped cnt=%d\n",cnt); }
        }
    }
    SDL_GL_SwapWindow(g_win);
    lvjb_bridge_notify_frame_presented();
    lv_display_flush_ready(disp);
}

/* ---- SDL events -> LVGL input ---------------------------------------------- */
static void mouse_read(lv_indev_t *indev, lv_indev_data_t *data)
{
    (void)indev;
    data->point.x = g_mouse.x; data->point.y = g_mouse.y;
    data->state = g_mouse.pressed ? LV_INDEV_STATE_PRESSED : LV_INDEV_STATE_RELEASED;
}

static void sdl_event_timer_cb(lv_timer_t *t)
{
    (void)t;
    SDL_Event e;
    while (SDL_PollEvent(&e)) {
        if (e.type == SDL_MOUSEMOTION) { g_mouse.x=e.motion.x; g_mouse.y=e.motion.y; }
        else if (e.type == SDL_MOUSEBUTTONDOWN && e.button.button==SDL_BUTTON_LEFT) {
            g_mouse.pressed=true; g_mouse.x=e.button.x; g_mouse.y=e.button.y;
        }
        else if (e.type == SDL_MOUSEBUTTONUP && e.button.button==SDL_BUTTON_LEFT) {
            g_mouse.pressed=false; g_mouse.x=e.button.x; g_mouse.y=e.button.y;
        }
        else if (e.type == SDL_WINDOWEVENT &&
                 (e.window.event == SDL_WINDOWEVENT_SIZE_CHANGED || e.window.event == SDL_WINDOWEVENT_RESIZED)) {
            SDL_GL_GetDrawableSize(g_win, &g_dw, &g_dh);
        }
        else if (e.type == SDL_QUIT) { exit(0); }
    }
    /* Present a trailing display flush that happened after LVGL's last flush_cb;
     * otherwise an app that goes idle right after mounting keeps showing the
     * pre-content (blank) frame forever. */
    if (lv_draw_thorvg_gl_display_dirty()) {
        int tw=0, th=0;
        GLuint tex = lv_draw_thorvg_gl_display_texture(&tw,&th);
        if (tex && tw==g_w && th==g_h) {
            blit_texture(tex, 0);
            SDL_GL_SwapWindow(g_win);
            lvjb_bridge_notify_frame_presented();
        }
    }
}

static uint32_t sdl_tick_cb(void){ return SDL_GetTicks(); }

static int sdl_egl_init(const lvjb_port_cfg *cfg)
{
    g_w = cfg && cfg->width > 0 ? cfg->width : DEFAULT_W;
    g_h = cfg && cfg->height > 0 ? cfg->height : DEFAULT_H;

    if (SDL_Init(SDL_INIT_VIDEO | SDL_INIT_EVENTS) != 0) {
        fprintf(stderr, "sdl_egl: SDL_Init: %s\n", SDL_GetError()); return -1;
    }
    lv_tick_set_cb(sdl_tick_cb);
#ifdef _WIN32
    /* Force ANGLE (libEGL.dll + libGLESv2.dll) rather than WGL ES profile. */
    SDL_SetHint(SDL_HINT_OPENGL_ES_DRIVER, "1");
#else
    SDL_SetHint(SDL_HINT_VIDEO_X11_FORCE_EGL, "1");
#endif
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_ES);
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3);
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 0);
    SDL_GL_SetAttribute(SDL_GL_DOUBLEBUFFER, 1);
    const char *title = cfg && cfg->title ? cfg->title : "lvjb SDL-EGL";
    snprintf(g_title, sizeof g_title, "%s", title);
    g_win = SDL_CreateWindow(g_title, SDL_WINDOWPOS_CENTERED, SDL_WINDOWPOS_CENTERED,
                             g_w, g_h, SDL_WINDOW_OPENGL | SDL_WINDOW_SHOWN | SDL_WINDOW_ALLOW_HIGHDPI);
    if (!g_win) { fprintf(stderr, "sdl_egl: CreateWindow: %s\n", SDL_GetError()); return -1; }
    g_glctx = SDL_GL_CreateContext(g_win);
    if (!g_glctx) { fprintf(stderr, "sdl_egl: GL_CreateContext: %s\n", SDL_GetError()); return -1; }
    SDL_GL_MakeCurrent(g_win, g_glctx);
    const char *vsync_env = getenv("LVJB_VSYNC");
    int vsync = (vsync_env && vsync_env[0] == '1') ? 1 : 0;
    SDL_GL_SetSwapInterval(vsync);
    SDL_GL_GetDrawableSize(g_win, &g_dw, &g_dh);
    if (g_dw <= 0 || g_dh <= 0) { g_dw = g_w; g_dh = g_h; }
    fprintf(stderr, "sdl_egl: EGL renderer=%s\n", glGetString(GL_RENDERER));

    present_init();

    g_disp = lv_display_create(g_w, g_h);
    if (!g_disp) return -1;
    g_buf = malloc((size_t)g_w * g_h * 4);
    lv_display_set_buffers(g_disp, g_buf, NULL, (size_t)g_w*g_h*4, LV_DISPLAY_RENDER_MODE_FULL);
    lv_display_set_color_format(g_disp, LV_COLOR_FORMAT_ARGB8888);
    lv_display_set_flush_cb(g_disp, flush_cb);

    lv_draw_thorvg_gl_init();
    lv_draw_thorvg_gl_set_display_buf(g_buf);   /* zero-copy display */

    lv_indev_t *mouse = lv_indev_create();
    lv_indev_set_type(mouse, LV_INDEV_TYPE_POINTER);
    lv_indev_set_read_cb(mouse, mouse_read);
    lv_indev_set_display(mouse, g_disp);

    lv_timer_create(sdl_event_timer_cb, 5, NULL);
    return 0;
}

static void sdl_egl_run(void)
{
    /* bridge render loop owns lv_timer_handler; SDL events serviced by the 5ms
     * lv_timer installed in init; presentation happens in flush_cb. */
}

static void sdl_egl_deinit(void)
{
    if (g_disp) { lv_display_delete(g_disp); g_disp = NULL; }
    lv_draw_thorvg_gl_release_context();
    free(g_buf); g_buf = NULL;
    if (g_vao) { glDeleteVertexArrays(1, &g_vao); g_vao = 0; }
    if (g_vbo) { glDeleteBuffers(1, &g_vbo); g_vbo = 0; }
    if (g_prog) { glDeleteProgram(g_prog); g_prog = 0; }
    if (g_glctx) { SDL_GL_DeleteContext(g_glctx); g_glctx = NULL; }
    if (g_win) { SDL_DestroyWindow(g_win); g_win = NULL; }
    SDL_Quit();
}

static const lvjb_port port_sdl_egl = { sdl_egl_init, sdl_egl_run, sdl_egl_deinit };
const lvjb_port *lvjb_port_get(void) { return &port_sdl_egl; }

/* Headless-only test hooks: no-op stubs for this port (bridge references them). */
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