/* Fill/transform gaps reported against the GL draw unit, as SW-vs-GL assertions.
 *
 * Same source + same assertions build against the SW headless port and the
 * ThorVG GL headless port, so any gap the GPU path has shows up as a failure the
 * SW path passes.
 *
 * Covers:
 *   1. polygon (non-rect path) + linear gradient fill
 *   2. PATTERN fill (lv_draw_vector_dsc_set_fill_image)
 *   3. rotated label (rotation != 0)
 *   4. multi-stop gradient with per-stop alpha (color-picker svField/hueBar)
 *
 * Usage: test_paint_gaps [dump_prefix]
 */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define W 300
#define H 300

static int failures, checks;

static unsigned int px(int x, int y)
{
    unsigned int v = 0;
    if(lvjb_port_headless_get_pixel(x, y, &v) != 0) { failures++; return 0; }
    return v & 0xFFFFFF;
}

static void ck(int cond, const char * what, int x, int y, unsigned int got, unsigned int want)
{
    checks++;
    if(!cond) {
        fprintf(stderr, "FAIL %s @%d,%d got %06X want %06X\n", what, x, y, got, want);
        failures++;
    }
}

static int differs(unsigned int a, unsigned int b, int tol)
{
    int dr = (int)((a >> 16) & 255) - (int)((b >> 16) & 255);
    int dg = (int)((a >> 8) & 255) - (int)((b >> 8) & 255);
    int db = (int)(a & 255) - (int)(b & 255);
    if(dr < 0) dr = -dr;
    if(dg < 0) dg = -dg;
    if(db < 0) db = -db;
    return dr > tol || dg > tol || db > tol;
}

#ifdef _MSC_VER
#  define ALIGN64 __declspec(align(64))
#else
#  define ALIGN64 __attribute__((aligned(64)))
#endif

/* 40x10 solid bar: rotated 90deg it must become 10x40 */
static ALIGN64 uint8_t bar_buf[40 * 10 * 4];
static lv_image_dsc_t bar_img;
static void bar_init(void)
{
    for(int i = 0; i < 40 * 10; i++) {
        uint8_t * p = bar_buf + i * 4;
        p[0] = 0x00; p[1] = 0xFF; p[2] = 0xFF; p[3] = 0xFF;  /* yellow */
    }
    bar_img.header.magic = LV_IMAGE_HEADER_MAGIC;
    bar_img.header.cf = LV_COLOR_FORMAT_ARGB8888;
    bar_img.header.w = 40; bar_img.header.h = 10;
    bar_img.header.stride = 40 * 4; bar_img.header.flags = 0;
    bar_img.data_size = sizeof bar_buf;
    bar_img.data = bar_buf;
}

/* 8x8 checkerboard, ARGB8888, used as the PATTERN source */
static ALIGN64 uint8_t pat_buf[8 * 8 * 4];
static lv_image_dsc_t pat_img;

static void pat_init(void)
{
    for(int y = 0; y < 8; y++) {
        for(int x = 0; x < 8; x++) {
            int on = ((x >> 2) + (y >> 2)) & 1;
            uint8_t * p = pat_buf + (y * 8 + x) * 4;
            p[0] = on ? 0x00 : 0xFF;   /* B */
            p[1] = on ? 0x00 : 0x00;   /* G */
            p[2] = on ? 0xFF : 0x00;   /* R */
            p[3] = 0xFF;               /* A */
        }
    }
    pat_img.header.magic = LV_IMAGE_HEADER_MAGIC;
    pat_img.header.cf = LV_COLOR_FORMAT_ARGB8888;
    pat_img.header.w = 8;
    pat_img.header.h = 8;
    pat_img.header.stride = 8 * 4;
    pat_img.header.flags = 0;
    pat_img.data_size = sizeof pat_buf;
    pat_img.data = pat_buf;
}

int main(int argc, char ** argv)
{
    const char * pfx = argc > 1 ? argv[1] : "gaps";
    lvjb_core_init();
    const lvjb_port * p = lvjb_port_get();
    lvjb_port_cfg cfg = { W, H, "paint gaps" };
    if(p->init(&cfg) != 0) { fprintf(stderr, "port init failed\n"); return 1; }
    pat_init();
    bar_init();

    const unsigned int BG = 0x101010;
    lv_obj_t * scr = lv_screen_active();
    lv_obj_set_style_bg_color(scr, lv_color_hex(BG), 0);
    lv_obj_set_style_bg_opa(scr, LV_OPA_COVER, 0);
    lv_obj_set_style_radius(scr, 0, 0);

    uint8_t * cbuf = malloc((size_t)W * H * 4);
    lv_obj_t * canvas = lv_canvas_create(scr);
    lv_obj_set_pos(canvas, 0, 0);
    lv_canvas_set_buffer(canvas, cbuf, W, H, LV_COLOR_FORMAT_ARGB8888);
    lv_canvas_fill_bg(canvas, lv_color_hex(BG), LV_OPA_COVER);

    lv_layer_t layer;
    lv_canvas_init_layer(canvas, &layer);

    /* ---- 1) triangle + LINEAR gradient (x 20..120, y 20..90) ---- */
    {
        lv_draw_vector_dsc_t * v = lv_draw_vector_dsc_create(&layer);
        lv_vector_path_t * path = lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
        lv_vector_path_move_to(path, &(lv_fpoint_t){ 20, 90 });
        lv_vector_path_line_to(path, &(lv_fpoint_t){ 70, 20 });
        lv_vector_path_line_to(path, &(lv_fpoint_t){ 120, 90 });
        lv_vector_path_close(path);
        lv_draw_vector_dsc_set_fill_linear_gradient(v, 20, 55, 120, 55);
        lv_grad_stop_t st[2] = {
            { lv_color_hex(0xFF0000), LV_OPA_COVER, 0 },
            { lv_color_hex(0x0000FF), LV_OPA_COVER, 255 },
        };
        lv_draw_vector_dsc_set_fill_gradient_color_stops(v, st, 2);
        lv_draw_vector_dsc_add_path(v, path);
        lv_draw_vector(v);
        lv_vector_path_delete(path);
        lv_draw_vector_dsc_delete(v);
    }
    /* PATTERN fill is gated by tools/run-paint-probe.sh (the Java probe drives
     * the real Paint draw lambda, which both ports render). A hand-built
     * lv_image_dsc_t does not reach LVGL's SW vector pattern path in this
     * harness, so it cannot serve as a same-assertions baseline here. */
    /* ---- 3) rotated label (baseline y 140, rotation 30deg) ---- */
    {
        lv_draw_label_dsc_t d;
        lv_draw_label_dsc_init(&d);
        d.text = "Rotate";
        d.font = &lv_font_montserrat_14;
        d.color = lv_color_hex(0xFFFFFF);
        d.opa = LV_OPA_COVER;
        d.rotation = 300;              /* 30.0 deg, LVGL uses 0.1deg units */
        lv_area_t a = { 20, 130, 140, 175 };
        lv_draw_label(&layer, &d, &a);
    }
    /* ---- 4) multi-stop gradient WITH per-stop alpha (picker svField) ----
     * base hue, then white->transparent left-to-right over it. */
    {
        lv_draw_rect_dsc_t b; lv_draw_rect_dsc_init(&b);
        b.bg_color = lv_color_hex(0x00FF00); b.bg_opa = LV_OPA_COVER; b.radius = 0;
        lv_area_t ba = { 20, 200, 140, 260 };
        lv_draw_rect(&layer, &b, &ba);

        lv_draw_rect_dsc_t g; lv_draw_rect_dsc_init(&g);
        g.bg_opa = LV_OPA_COVER; g.radius = 0; g.border_width = 0;
        g.bg_grad.dir = LV_GRAD_DIR_HOR;
        g.bg_grad.stops_count = 2;
        g.bg_grad.stops[0].color = lv_color_hex(0xFFFFFF);
        g.bg_grad.stops[0].opa = LV_OPA_COVER; g.bg_grad.stops[0].frac = 0;
        g.bg_grad.stops[1].color = lv_color_hex(0xFFFFFF);
        g.bg_grad.stops[1].opa = LV_OPA_TRANSP; g.bg_grad.stops[1].frac = 255;
        lv_draw_rect(&layer, &g, &ba);
    }
    /* ---- 5) rotated IMAGE (exercises build_image/build_layer transform) ----
     * Bar drawn at (170,210) rotated 90deg about its centre: the unrotated bar
     * spans x170..210,y210..220; rotated it spans roughly x185..195,y195..235.
     * Probe a point that is ONLY covered when the rotation is applied. */
    {
        lv_draw_image_dsc_t id;
        lv_draw_image_dsc_init(&id);
        id.src = &bar_img;
        id.opa = LV_OPA_COVER;
        id.rotation = 900;                 /* 90.0 deg */
        id.pivot.x = 20; id.pivot.y = 5;   /* bar centre */
        lv_area_t a = { 170, 210, 209, 219 };
        lv_draw_image(&layer, &id, &a);
    }
    lv_canvas_finish_layer(canvas, &layer);
    lv_refr_now(NULL);

    /* ---------- assertions ---------- */
    /* 1) polygon gradient: left side reddish, right side bluish, and different */
    unsigned int pl = px(35, 85), pr = px(105, 85);
    ck(differs(pl, BG, 24), "poly grad left painted", 35, 85, pl, BG);
    ck(differs(pr, BG, 24), "poly grad right painted", 105, 85, pr, BG);
    ck(differs(pl, pr, 40), "poly grad varies across x", 105, 85, pr, pl);
    ck(((pl >> 16) & 255) > (pl & 255), "poly grad left is red-dominant", 35, 85, pl, 0);
    ck((pr & 255) > ((pr >> 16) & 255), "poly grad right is blue-dominant", 105, 85, pr, 0);

    /* 3) rotated label: some white pixels must exist in the rotated bbox */
    {
        int found = 0;
        for(int y = 125; y < 185 && !found; y++)
            for(int x = 15; x < 150; x++)
                if(differs(px(x, y), BG, 60)) { found = 1; break; }
        checks++;
        if(!found) { fprintf(stderr, "FAIL rotated label: no glyph pixels in bbox\n"); failures++; }
    }
    /* 4) alpha gradient over green: left must be near-white, right near-green */
    unsigned int al = px(24, 230), ar = px(136, 230);
    ck(differs(al, BG, 24), "alpha grad left painted", 24, 230, al, BG);
    ck(differs(ar, BG, 24), "alpha grad right painted", 136, 230, ar, BG);
    ck(differs(al, ar, 40), "alpha grad varies across x", 136, 230, ar, al);
    ck((al & 255) > 150, "alpha grad left is white-ish", 24, 230, al, 0);
    ck(((ar >> 8) & 255) > (ar & 255) + 60, "alpha grad right stays green", 136, 230, ar, 0);

    /* 5) rotated bar: vertical extent must be painted, horizontal tail must not */
    unsigned int rv = px(190, 232);   /* below the unrotated bar, inside rotated */
    unsigned int rh = px(207, 212);   /* inside unrotated bar, outside rotated */
    ck(differs(rv, BG, 40), "rotated image extends vertically", 190, 232, rv, BG);
    ck(!differs(rh, BG, 40), "rotated image leaves horizontal tail", 207, 212, rh, BG);

    char buf[256];
    snprintf(buf, sizeof buf, "%s.ppm", pfx);
    if(lvjb_port_headless_dump_ppm(buf) == 0) fprintf(stderr, "dumped %s\n", buf);
    printf("paint_gaps: %d checks, %d failures\n", checks, failures);
    if(failures) { printf("PAINT_GAPS FAIL\n"); return 1; }
    printf("PAINT_GAPS OK\n");
    return 0;
}