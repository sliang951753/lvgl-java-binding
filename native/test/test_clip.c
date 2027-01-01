/* Clip conformance: a draw task must never paint outside its clip area.
 *
 * LVGL snapshots the clip into lv_draw_task_t::clip_area when the task is
 * created (the layer's clip changes as later tasks are added). The SW renderer
 * honours it; a GPU draw unit must honour it too, otherwise a task whose
 * geometry spans the whole layer repaints regions it does not own (observed as
 * a dragged canvas erasing the toolbar, and as over-clipping hiding panels).
 *
 * Public API only, so the SAME binary runs on the SW headless port and on the
 * ThorVG GL headless port: identical assertions + a PPM dump for pixel diffing.
 *
 * Method: a small canvas is the clip. Every shape is positioned so it straddles
 * a canvas edge, i.e. it WOULD paint outside if the clip were ignored. We assert
 * (a) the shape is visible just inside the edge and (b) the screen background
 * just outside the edge is untouched.
 *
 * Usage: test_clip [dump_prefix]
 */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SCR_W 320
#define SCR_H 260
#define CX 60
#define CY 50
#define CW 180
#define CH 150

static int failures;
static int checks;

static void dump_ppm(const char * path)
{
    char buf[256];
    snprintf(buf, sizeof buf, "%s.ppm", path);
    if(lvjb_port_headless_dump_ppm(buf) == 0) fprintf(stderr, "dumped %s\n", buf);
}

/* px is 0xAARRGGBB */
static unsigned int px(int x, int y)
{
    unsigned int v = 0;
    if(lvjb_port_headless_get_pixel(x, y, &v) != 0) {
        fprintf(stderr, "FAIL read pixel %d,%d\n", x, y);
        failures++;
        return 0;
    }
    return v;
}

static int near(unsigned int got, unsigned int want, int tol)
{
    int dr = (int)((got >> 16) & 0xFF) - (int)((want >> 16) & 0xFF);
    int dg = (int)((got >> 8) & 0xFF) - (int)((want >> 8) & 0xFF);
    int db = (int)(got & 0xFF) - (int)(want & 0xFF);
    if(dr < 0) dr = -dr;
    if(dg < 0) dg = -dg;
    if(db < 0) db = -db;
    return dr <= tol && dg <= tol && db <= tol;
}

static void expect_bg(const char * what, int x, int y, unsigned int bg)
{
    checks++;
    unsigned int g = px(x, y);
    if(!near(g, bg, 6)) {
        fprintf(stderr, "FAIL %s: outside clip at %d,%d got %06X want bg %06X\n",
                what, x, y, g & 0xFFFFFF, bg & 0xFFFFFF);
        failures++;
    }
}

static void expect_painted(const char * what, int x, int y, unsigned int bg)
{
    checks++;
    unsigned int g = px(x, y);
    if(near(g, bg, 6)) {
        fprintf(stderr, "FAIL %s: inside clip at %d,%d still background %06X\n",
                what, x, y, g & 0xFFFFFF);
        failures++;
    }
}

int main(int argc, char ** argv)
{
    const char * pfx = argc > 1 ? argv[1] : "clip";
    lvjb_core_init();
    const lvjb_port * p = lvjb_port_get();
    lvjb_port_cfg cfg = { SCR_W, SCR_H, "clip conformance" };
    if(p->init(&cfg) != 0) { fprintf(stderr, "port init failed\n"); return 1; }

    const unsigned int BG = 0x202830;
    lv_obj_t * scr = lv_screen_active();
    lv_obj_set_style_bg_color(scr, lv_color_hex(BG), 0);
    lv_obj_set_style_bg_opa(scr, LV_OPA_COVER, 0);
    lv_obj_set_style_radius(scr, 0, 0);

    uint8_t * cbuf = malloc((size_t)CW * CH * 4);
    lv_obj_t * canvas = lv_canvas_create(scr);
    lv_obj_set_pos(canvas, CX, CY);
    lv_canvas_set_buffer(canvas, cbuf, CW, CH, LV_COLOR_FORMAT_ARGB8888);
    /* canvas interior starts white so "painted" != "canvas background" */
    lv_canvas_fill_bg(canvas, lv_color_hex(0xFFFFFF), LV_OPA_COVER);

    lv_layer_t layer;
    lv_canvas_init_layer(canvas, &layer);

    /* ---- 1) solid rect straddling the RIGHT edge ---- */
    {
        lv_draw_rect_dsc_t d; lv_draw_rect_dsc_init(&d);
        d.bg_color = lv_color_hex(0xE03030); d.bg_opa = LV_OPA_COVER; d.radius = 0;
        d.border_width = 0;
        lv_area_t a = { CW - 40, 10, CW + 60, 50 };   /* extends 60px past edge */
        lv_draw_rect(&layer, &d, &a);
    }
    /* ---- 2) linear-gradient rect straddling the BOTTOM edge ---- */
    {
        lv_draw_rect_dsc_t d; lv_draw_rect_dsc_init(&d);
        d.bg_opa = LV_OPA_COVER; d.radius = 0; d.border_width = 0;
        d.bg_grad.dir = LV_GRAD_DIR_VER;
        d.bg_grad.stops_count = 2;
        d.bg_grad.stops[0].color = lv_color_hex(0x2040E0);
        d.bg_grad.stops[0].opa = LV_OPA_COVER; d.bg_grad.stops[0].frac = 0;
        d.bg_grad.stops[1].color = lv_color_hex(0x20E0A0);
        d.bg_grad.stops[1].opa = LV_OPA_COVER; d.bg_grad.stops[1].frac = 255;
        lv_area_t a = { 10, CH - 40, 70, CH + 70 };
        lv_draw_rect(&layer, &d, &a);
    }
    /* ---- 3) thick line straddling the LEFT edge ---- */
    {
        lv_draw_line_dsc_t d; lv_draw_line_dsc_init(&d);
        d.color = lv_color_hex(0xE0A020); d.opa = LV_OPA_COVER; d.width = 12;
        d.p1.x = -50; d.p1.y = 70; d.p2.x = 40; d.p2.y = 70;
        lv_draw_line(&layer, &d);
    }
    /* ---- 4) arc straddling the TOP edge ---- */
    {
        lv_draw_arc_dsc_t d; lv_draw_arc_dsc_init(&d);
        d.color = lv_color_hex(0x20C0E0); d.opa = LV_OPA_COVER; d.width = 10;
        d.center.x = 130; d.center.y = 0; d.radius = 34;
        d.start_angle = 0; d.end_angle = 359;
        lv_draw_arc(&layer, &d);
    }
    /* ---- 5) vector circle, radial gradient, straddling RIGHT+BOTTOM corner ---- */
    {
        lv_draw_vector_dsc_t * v = lv_draw_vector_dsc_create(&layer);
        lv_vector_path_t * path = lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
        lv_fpoint_t cc = { (float)(CW - 10), (float)(CH - 10) };
        lv_vector_path_append_circle(path, &cc, 46.0f, 46.0f);
        lv_draw_vector_dsc_set_fill_radial_gradient(v, CW - 10, CH - 10, 46);
        lv_grad_stop_t stops[2] = {
            { lv_color_hex(0xF0D020), LV_OPA_COVER, 0 },
            { lv_color_hex(0xD020F0), LV_OPA_COVER, 255 },
        };
        lv_draw_vector_dsc_set_fill_gradient_color_stops(v, stops, 2);
        lv_draw_vector_dsc_add_path(v, path);
        lv_draw_vector(v);
        lv_vector_path_delete(path);
        lv_draw_vector_dsc_delete(v);
    }
    /* ---- 6) vector star (concave polygon), solid, straddling LEFT edge ---- */
    {
        lv_draw_vector_dsc_t * v = lv_draw_vector_dsc_create(&layer);
        lv_vector_path_t * path = lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
        lv_vector_path_move_to(path, &(lv_fpoint_t){ -30, 110 });
        lv_vector_path_line_to(path, &(lv_fpoint_t){  50, 100 });
        lv_vector_path_line_to(path, &(lv_fpoint_t){  10, 140 });
        lv_vector_path_line_to(path, &(lv_fpoint_t){  40, 120 });
        lv_vector_path_line_to(path, &(lv_fpoint_t){ -20, 145 });
        lv_vector_path_close(path);
        lv_draw_vector_dsc_set_fill_color(v, lv_color_hex(0x30D060));
        lv_draw_vector_dsc_set_fill_opa(v, LV_OPA_COVER);
        lv_draw_vector_dsc_add_path(v, path);
        lv_draw_vector(v);
        lv_vector_path_delete(path);
        lv_draw_vector_dsc_delete(v);
    }
    lv_canvas_finish_layer(canvas, &layer);
    lv_refr_now(NULL);

    /* ---------- assertions ---------- */
    /* Inside the canvas the shapes must be visible (clip not over-applied). */
    expect_painted("solid rect",   CX + CW - 12, CY + 30,      0xFFFFFF);
    expect_painted("linear grad",  CX + 30,      CY + CH - 12, 0xFFFFFF);
    expect_painted("thick line",   CX + 12,      CY + 70,      0xFFFFFF);
    expect_painted("arc",          CX + 130 + 30, CY + 6,      0xFFFFFF);
    expect_painted("radial circle",CX + CW - 14, CY + CH - 14, 0xFFFFFF);
    expect_painted("star",         CX + 14,      CY + 118,     0xFFFFFF);

    /* Outside the canvas nothing may be painted (clip not under-applied).
     * Each probe sits where the unclipped geometry WOULD have landed. */
    expect_bg("solid rect right",   CX + CW + 20, CY + 30,      BG);
    expect_bg("solid rect far",     CX + CW + 50, CY + 30,      BG);
    expect_bg("linear grad below",  CX + 30,      CY + CH + 20, BG);
    expect_bg("linear grad far",    CX + 30,      CY + CH + 55, BG);
    expect_bg("line left",          CX - 20,      CY + 70,      BG);
    expect_bg("line far left",      CX - 45,      CY + 70,      BG);
    expect_bg("arc above",          CX + 130,     CY - 20,      BG);
    expect_bg("arc above far",      CX + 130,     CY - 32,      BG);
    expect_bg("circle right",       CX + CW + 20, CY + CH - 10, BG);
    expect_bg("circle below",       CX + CW - 10, CY + CH + 20, BG);
    expect_bg("corner diag",        CX + CW + 18, CY + CH + 18, BG);
    expect_bg("star left",          CX - 15,      CY + 120,     BG);
    expect_bg("star far left",      CX - 28,      CY + 112,     BG);
    /* untouched canvas interior stays white (no stray full-layer fill) */
    expect_painted("canvas interior white", CX + 90, CY + 40, BG);

    dump_ppm(pfx);
    printf("clip: %d checks, %d failures\n", checks, failures);
    if(failures) { printf("CLIP FAIL\n"); return 1; }
    printf("CLIP OK\n");
    return 0;
}