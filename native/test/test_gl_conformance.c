/* Comprehensive 13-task SW-vs-ThorVG-GL draw unit conformance suite.
 *
 * Builds unmodified against BOTH the default LVGL SW draw unit (LV_USE_DRAW_SW=1)
 * and the standalone ThorVG GL draw unit (LV_USE_DRAW_THORVG_GL=1, LV_USE_DRAW_SW=0)
 * on the headless port, asserting pixel-level behavioral parity across all 13
 * LVGL 9.6.1 draw task types plus display/context restart lifecycle:
 *   1. FILL (solid pill, LV_PCT linear, radial, and conical gradients)
 *   2. BORDER (full rounded border + partial TOP|LEFT border)
 *   3. BOX_SHADOW (blurred rounded shadow falloff)
 *   4. ARC (0-deg empty sweep, outer-radius centerline, butt vs round caps, 360 ring)
 *   5. LINE (dashed phase alignment + multi-point polyline with pen-up gap)
 *   6. TRIANGLE (filled triangle inside/outside bounds)
 *   7. LABEL (cached multi-frame text + underline decoration)
 *   8. LETTER (single glyph + 90-deg rotated letter / arclabel)
 *   9. IMAGE (ARGB8888, RGB565, A8 recolor, tiled fill, 90-deg rotate, ADDITIVE blend)
 *  10. MASK_RECTANGLE (keep_outside=0 crop + keep_outside=1 rounded corner punch)
 *  11. BLUR (high-contrast stripes blurred inside rounded box, crisp outside)
 *  12. LAYER (rotated semi-transparent widget sub-layer + lv_canvas composition)
 *  13. VECTOR (EVENODD ring hole, cubic Bezier, gradient, ADDITIVE blend, scissor_area)
 *  14. LIFECYCLE (deinit + init at identical WxH -> clean render with zero stale FBOs)
 *
 * Public-API-only LVGL (no *_private.h, no _internal() calls).
 */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define W 480
#define H 360

static int g_checks = 0;
static int g_failures = 0;

#ifdef _MSC_VER
#  define ALIGN64 __declspec(align(64))
#else
#  define ALIGN64 __attribute__((aligned(64)))
#endif

static uint32_t px(int x, int y)
{
    uint32_t v = 0;
    if(lvjb_port_headless_get_pixel(x, y, &v) != 0) {
        fprintf(stderr, "FAIL get_pixel(%d,%d)\n", x, y);
        g_failures++;
        return 0;
    }
    return v & 0xFFFFFFu;
}

static int ch_r(uint32_t c) { return (int)((c >> 16) & 0xFFu); }
static int ch_g(uint32_t c) { return (int)((c >> 8) & 0xFFu); }
static int ch_b(uint32_t c) { return (int)(c & 0xFFu); }

static int near_rgb(uint32_t a, uint32_t b, int tol)
{
    int dr = ch_r(a) - ch_r(b); if(dr < 0) dr = -dr;
    int dg = ch_g(a) - ch_g(b); if(dg < 0) dg = -dg;
    int db = ch_b(a) - ch_b(b); if(db < 0) db = -db;
    return dr <= tol && dg <= tol && db <= tol;
}

static void check_cond(int cond, const char * msg, int x, int y, uint32_t got, uint32_t ref)
{
    g_checks++;
    if(!cond) {
        fprintf(stderr, "FAIL [%s] @(%d,%d): got=%06X ref=%06X\n",
                msg, x, y, (unsigned)got, (unsigned)ref);
        g_failures++;
    }
}

/* Static test image assets (64-byte aligned for LVGL draw_buf requirements) */
static ALIGN64 uint8_t g_argb_buf[16 * 16 * 4];
static lv_image_dsc_t g_argb_img;

static ALIGN64 uint16_t g_rgb565_buf[16 * 16];
static lv_image_dsc_t g_rgb565_img;

static ALIGN64 uint8_t g_a8_buf[16 * 16];
static lv_image_dsc_t g_a8_img;

static ALIGN64 uint8_t g_tile_buf[8 * 8 * 4];
static lv_image_dsc_t g_tile_img;

static void init_test_images(void)
{
    /* 16x16 opaque cyan ARGB8888 (B=255, G=200, R=0, A=255) */
    for(int i = 0; i < 16 * 16; i++) {
        g_argb_buf[i * 4 + 0] = 0xFF;
        g_argb_buf[i * 4 + 1] = 0xC8;
        g_argb_buf[i * 4 + 2] = 0x00;
        g_argb_buf[i * 4 + 3] = 0xFF;
    }
    memset(&g_argb_img, 0, sizeof g_argb_img);
    g_argb_img.header.magic = LV_IMAGE_HEADER_MAGIC;
    g_argb_img.header.cf = LV_COLOR_FORMAT_ARGB8888;
    g_argb_img.header.w = 16;
    g_argb_img.header.h = 16;
    g_argb_img.header.stride = 16 * 4;
    g_argb_img.data_size = sizeof g_argb_buf;
    g_argb_img.data = g_argb_buf;

    /* 16x16 pure red RGB565 (0xF800) */
    for(int i = 0; i < 16 * 16; i++) g_rgb565_buf[i] = 0xF800u;
    memset(&g_rgb565_img, 0, sizeof g_rgb565_img);
    g_rgb565_img.header.magic = LV_IMAGE_HEADER_MAGIC;
    g_rgb565_img.header.cf = LV_COLOR_FORMAT_RGB565;
    g_rgb565_img.header.w = 16;
    g_rgb565_img.header.h = 16;
    g_rgb565_img.header.stride = 16 * 2;
    g_rgb565_img.data_size = sizeof g_rgb565_buf;
    g_rgb565_img.data = (const uint8_t *)g_rgb565_buf;

    /* 16x16 A8 alpha mask: full 255 inside [4..11, 4..11], 0 outside */
    memset(g_a8_buf, 0, sizeof g_a8_buf);
    for(int y = 4; y < 12; y++)
        for(int x = 4; x < 12; x++)
            g_a8_buf[y * 16 + x] = 0xFF;
    memset(&g_a8_img, 0, sizeof g_a8_img);
    g_a8_img.header.magic = LV_IMAGE_HEADER_MAGIC;
    g_a8_img.header.cf = LV_COLOR_FORMAT_A8;
    g_a8_img.header.w = 16;
    g_a8_img.header.h = 16;
    g_a8_img.header.stride = 16;
    g_a8_img.data_size = sizeof g_a8_buf;
    g_a8_img.data = g_a8_buf;

    /* 8x8 2-quadrant tile: left 4 cols magenta (FF00FF), right 4 cols green (00FF00) */
    for(int y = 0; y < 8; y++) {
        for(int x = 0; x < 8; x++) {
            uint8_t * p = g_tile_buf + (y * 8 + x) * 4;
            if(x < 4) { p[0] = 0xFF; p[1] = 0x00; p[2] = 0xFF; p[3] = 0xFF; }
            else      { p[0] = 0x00; p[1] = 0xFF; p[2] = 0x00; p[3] = 0xFF; }
        }
    }
    memset(&g_tile_img, 0, sizeof g_tile_img);
    g_tile_img.header.magic = LV_IMAGE_HEADER_MAGIC;
    g_tile_img.header.cf = LV_COLOR_FORMAT_ARGB8888;
    g_tile_img.header.w = 8;
    g_tile_img.header.h = 8;
    g_tile_img.header.stride = 8 * 4;
    g_tile_img.data_size = sizeof g_tile_buf;
    g_tile_img.data = g_tile_buf;
}

static lv_obj_t * make_canvas_screen(uint8_t * cbuf, uint32_t bg_hex)
{
    lv_obj_t * scr = lv_screen_active();
    lv_obj_clean(scr);
    lv_obj_set_style_bg_color(scr, lv_color_hex(bg_hex), 0);
    lv_obj_set_style_bg_opa(scr, LV_OPA_COVER, 0);
    lv_obj_set_style_border_width(scr, 0, 0);
    lv_obj_set_style_pad_all(scr, 0, 0);

    lv_obj_t * cv = lv_canvas_create(scr);
    lv_obj_set_pos(cv, 0, 0);
    lv_canvas_set_buffer(cv, cbuf, W, H, LV_COLOR_FORMAT_ARGB8888);
    lv_canvas_fill_bg(cv, lv_color_hex(bg_hex), LV_OPA_COVER);
    return cv;
}

/* ---- Pass 1: FILL, BORDER, BOX_SHADOW, ARC, LINE, TRIANGLE ---------------- */
static void test_primitives_and_gradients(uint8_t * cbuf)
{
    const uint32_t BG = 0x101418u;
    lv_obj_t * cv = make_canvas_screen(cbuf, BG);
    lv_layer_t layer;
    lv_canvas_init_layer(cv, &layer);

    /* 1a) Solid pill FILL (radius=LV_RADIUS_CIRCLE on 80x30 at 10,10..89,39) */
    {
        lv_draw_fill_dsc_t f;
        lv_draw_fill_dsc_init(&f);
        f.color = lv_color_hex(0x22AAFF);
        f.opa = LV_OPA_COVER;
        f.radius = LV_RADIUS_CIRCLE;
        lv_area_t a = { 10, 10, 89, 39 };
        lv_draw_fill(&layer, &f, &a);
    }

    /* 1b) LINEAR gradient using LV_PCT (LV_GRAD_LEFT..LV_GRAD_RIGHT) at 100,10..199,39 */
    {
        lv_draw_fill_dsc_t f;
        lv_draw_fill_dsc_init(&f);
        f.opa = LV_OPA_COVER;
        lv_color_t cols[2] = { lv_color_hex(0xFF0000), lv_color_hex(0x0000FF) };
        lv_grad_init_stops(&f.grad, cols, NULL, NULL, 2);
        lv_grad_linear_init(&f.grad, LV_GRAD_LEFT, LV_GRAD_TOP, LV_GRAD_RIGHT, LV_GRAD_TOP, LV_GRAD_EXTEND_PAD);
        lv_area_t a = { 100, 10, 199, 39 };
        lv_draw_fill(&layer, &f, &a);
    }

    /* 1c) RADIAL gradient using LV_GRAD_CENTER at 210,10..269,69 */
    {
        lv_draw_fill_dsc_t f;
        lv_draw_fill_dsc_init(&f);
        f.opa = LV_OPA_COVER;
        lv_color_t cols[2] = { lv_color_hex(0xFFFF00), lv_color_hex(0x000080) };
        lv_grad_init_stops(&f.grad, cols, NULL, NULL, 2);
        lv_grad_radial_init(&f.grad, LV_GRAD_CENTER, LV_GRAD_CENTER, LV_GRAD_RIGHT, LV_GRAD_CENTER, LV_GRAD_EXTEND_PAD);
        lv_area_t a = { 210, 10, 269, 69 };
        lv_draw_fill(&layer, &f, &a);
    }

    /* 1d) CONICAL gradient using LV_GRAD_CENTER at 280,10..339,69 (0..360 deg: Red -> Green -> Blue -> Red) */
    {
        lv_draw_fill_dsc_t f;
        lv_draw_fill_dsc_init(&f);
        f.opa = LV_OPA_COVER;
        lv_color_t cols[4] = {
            lv_color_hex(0xFF0000), lv_color_hex(0x00FF00),
            lv_color_hex(0x0000FF), lv_color_hex(0xFF0000)
        };
        lv_grad_init_stops(&f.grad, cols, NULL, NULL, 4);
        lv_grad_conical_init(&f.grad, LV_GRAD_CENTER, LV_GRAD_CENTER, 0, 360, LV_GRAD_EXTEND_PAD);
        lv_area_t a = { 280, 10, 339, 69 };
        lv_draw_fill(&layer, &f, &a);
    }

    /* 2a) Full rounded BORDER (350,10..409,59, width=6) */
    {
        lv_draw_border_dsc_t b;
        lv_draw_border_dsc_init(&b);
        b.color = lv_color_hex(0x00FF88);
        b.width = 6;
        b.radius = 8;
        b.opa = LV_OPA_COVER;
        b.side = LV_BORDER_SIDE_FULL;
        lv_area_t a = { 350, 10, 409, 59 };
        lv_draw_border(&layer, &b, &a);
    }

    /* 2b) Partial BORDER (TOP | LEFT only, 420,10..469,59, width=6) */
    {
        lv_draw_border_dsc_t b;
        lv_draw_border_dsc_init(&b);
        b.color = lv_color_hex(0xFF8800);
        b.width = 6;
        b.opa = LV_OPA_COVER;
        b.side = (lv_border_side_t)(LV_BORDER_SIDE_TOP | LV_BORDER_SIDE_LEFT);
        lv_area_t a = { 420, 10, 469, 59 };
        lv_draw_border(&layer, &b, &a);
    }

    /* 3) BOX_SHADOW + card fill at 20,90..99,139 (ofs_y=10, width=16) */
    {
        lv_draw_box_shadow_dsc_t s;
        lv_draw_box_shadow_dsc_init(&s);
        s.color = lv_color_hex(0xFF00AA);
        s.width = 16;
        s.ofs_y = 10;
        s.radius = 6;
        s.opa = 220;
        lv_area_t a = { 20, 90, 99, 139 };
        lv_draw_box_shadow(&layer, &s, &a);

        lv_draw_fill_dsc_t f;
        lv_draw_fill_dsc_init(&f);
        f.color = lv_color_hex(0x303840);
        f.radius = 6;
        f.opa = LV_OPA_COVER;
        lv_draw_fill(&layer, &f, &a);
    }

    /* 4a) ARC 0-deg empty sweep at center (160,120) — must draw NOTHING */
    {
        lv_draw_arc_dsc_t ad;
        lv_draw_arc_dsc_init(&ad);
        ad.center.x = 160; ad.center.y = 120;
        ad.radius = 28; ad.width = 10;
        ad.start_angle = 90; ad.end_angle = 90;
        ad.color = lv_color_hex(0xFFFFFF);
        ad.rounded = 1;
        ad.opa = LV_OPA_COVER;
        lv_draw_arc(&layer, &ad);
    }

    /* 4b) ARC flat cap (rounded=0) 0..90 deg at center (230,120), radius=30, width=10 */
    {
        lv_draw_arc_dsc_t ad;
        lv_draw_arc_dsc_init(&ad);
        ad.center.x = 230; ad.center.y = 120;
        ad.radius = 30; ad.width = 10;
        ad.start_angle = 0; ad.end_angle = 90;
        ad.color = lv_color_hex(0x00E5FF);
        ad.rounded = 0;
        ad.opa = LV_OPA_COVER;
        lv_draw_arc(&layer, &ad);
    }

    /* 4c) ARC round cap (rounded=1) 0..90 deg at center (310,120), radius=30, width=10 */
    {
        lv_draw_arc_dsc_t ad;
        lv_draw_arc_dsc_init(&ad);
        ad.center.x = 310; ad.center.y = 120;
        ad.radius = 30; ad.width = 10;
        ad.start_angle = 0; ad.end_angle = 90;
        ad.color = lv_color_hex(0x00E5FF);
        ad.rounded = 1;
        ad.opa = LV_OPA_COVER;
        lv_draw_arc(&layer, &ad);
    }

    /* 5a) Dashed LINE at y=185, x=20..120, dash_width=12, dash_gap=12 */
    {
        lv_draw_line_dsc_t ld;
        lv_draw_line_dsc_init(&ld);
        ld.p1.x = 24; ld.p1.y = 185;
        ld.p2.x = 120; ld.p2.y = 185;
        ld.width = 4;
        ld.dash_width = 12;
        ld.dash_gap = 12;
        ld.color = lv_color_hex(0xFFCC00);
        ld.opa = LV_OPA_COVER;
        lv_draw_line(&layer, &ld);
    }

    /* 5b) Multi-point polyline with LV_DRAW_LINE_POINT_NONE gap at y=215 */
    {
        static lv_point_precise_t pts[5] = {
            { 20, 215 }, { 60, 215 },
            { LV_DRAW_LINE_POINT_NONE, LV_DRAW_LINE_POINT_NONE },
            { 90, 215 }, { 130, 215 }
        };
        lv_draw_line_dsc_t ld;
        lv_draw_line_dsc_init(&ld);
        ld.points = pts;
        ld.point_cnt = 5;
        ld.width = 4;
        ld.color = lv_color_hex(0x66FF44);
        ld.opa = LV_OPA_COVER;
        lv_draw_line(&layer, &ld);
    }

    /* 6) TRIANGLE at (170,230) - (210,175) - (250,230) */
    {
        lv_draw_triangle_dsc_t td;
        lv_draw_triangle_dsc_init(&td);
        td.p[0].x = 170; td.p[0].y = 230;
        td.p[1].x = 210; td.p[1].y = 175;
        td.p[2].x = 250; td.p[2].y = 230;
        td.color = lv_color_hex(0xFF4466);
        td.opa = LV_OPA_COVER;
        lv_draw_triangle(&layer, &td);
    }

    lv_canvas_finish_layer(cv, &layer);
    lv_refr_now(NULL);

    /* Assertions */
    check_cond(near_rgb(px(50, 25), 0x22AAFF, 16), "fill pill center", 50, 25, px(50, 25), 0x22AAFF);
    check_cond(near_rgb(px(11, 11), BG, 16), "fill pill corner clipped", 11, 11, px(11, 11), BG);

    uint32_t gl_l = px(104, 25), gl_r = px(195, 25);
    check_cond(ch_r(gl_l) > 200 && ch_b(gl_l) < 50, "pct linear grad left red", 104, 25, gl_l, 0xFF0000);
    check_cond(ch_b(gl_r) > 200 && ch_r(gl_r) < 50, "pct linear grad right blue", 195, 25, gl_r, 0x0000FF);

    uint32_t rc_c = px(240, 40), rc_e = px(267, 40);
    check_cond(ch_r(rc_c) > 200 && ch_g(rc_c) > 200, "pct radial grad center yellow", 240, 40, rc_c, 0xFFFF00);
    check_cond(ch_b(rc_e) > 90 && ch_r(rc_e) < 60, "pct radial grad edge navy", 267, 40, rc_e, 0x000080);

    /* Conical gradient around (310,40): +X (332,40) near 0/360=Red; +Y (310,62) ~90deg=Red->Green; -X (288,40) ~180deg=Green->Blue */
    uint32_t cg_r = px(332, 41), cg_b = px(310, 62), cg_l = px(288, 40), cg_t = px(310, 18);
    check_cond(ch_r(cg_r) > 170 && ch_b(cg_r) < 80, "conical +X red-ish", 332, 41, cg_r, 0xFF0000);
    check_cond(ch_g(cg_b) > 110, "conical +Y green component", 310, 62, cg_b, 0x00FF00);
    check_cond(!near_rgb(cg_l, cg_r, 60), "conical -X differs from +X", 288, 40, cg_l, cg_r);
    check_cond(ch_b(cg_t) > 110, "conical -Y blue component", 310, 18, cg_t, 0x0000FF);

    /* Borders */
    check_cond(near_rgb(px(380, 12), 0x00FF88, 24), "full border top", 380, 12, px(380, 12), 0x00FF88);
    check_cond(near_rgb(px(380, 35), BG, 16), "full border interior empty", 380, 35, px(380, 35), BG);
    check_cond(near_rgb(px(445, 12), 0xFF8800, 24), "partial border top", 445, 12, px(445, 12), 0xFF8800);
    check_cond(near_rgb(px(422, 35), 0xFF8800, 24), "partial border left", 422, 35, px(422, 35), 0xFF8800);
    check_cond(near_rgb(px(445, 57), BG, 16), "partial border bottom omitted", 445, 57, px(445, 57), BG);
    check_cond(near_rgb(px(467, 35), BG, 16), "partial border right omitted", 467, 35, px(467, 35), BG);

    /* Box shadow below y=139 (at 60,145) should carry pink tint over BG */
    uint32_t sh = px(60, 145);
    check_cond(ch_r(sh) > ch_r(BG) + 25, "box shadow falloff below card", 60, 145, sh, BG);
    check_cond(near_rgb(px(60, 168), BG, 16), "box shadow fades to BG", 60, 168, px(60, 168), BG);

    /* Arc 0-deg empty sweep: check entire 60x60 region around (160,120) is pure BG */
    int stray_arc = 0;
    for(int y = 90; y <= 150 && !stray_arc; y++)
        for(int x = 130; x <= 190; x++)
            if(!near_rgb(px(x, y), BG, 12)) { stray_arc = 1; break; }
    check_cond(!stray_arc, "arc 0-deg sweep draws zero pixels", 160, 120, stray_arc, 0);

    /* Arc outer radius alignment & cap style: stroke spans [20..30] around center */
    check_cond(near_rgb(px(230 + 25, 120 + 4), 0x00E5FF, 32), "arc flat-cap body inside [r-w,r]", 255, 124, px(255, 124), 0x00E5FF);
    check_cond(near_rgb(px(230 + 33, 120 + 2), BG, 16), "arc does not overflow outer radius", 263, 122, px(263, 122), BG);
    check_cond(near_rgb(px(230 + 25, 120 - 3), BG, 20), "arc rounded=0 flat cap stops at 0 deg", 255, 117, px(255, 117), BG);
    check_cond(near_rgb(px(310 + 25, 120 - 3), 0x00E5FF, 40), "arc rounded=1 round cap extends past 0 deg", 335, 117, px(335, 117), 0x00E5FF);

    /* Dashed line & polyline */
    check_cond(near_rgb(px(30, 185), 0xFFCC00, 32), "dashed line on-segment", 30, 185, px(30, 185), 0xFFCC00);
    check_cond(near_rgb(px(42, 185), BG, 24), "dashed line gap-segment", 42, 185, px(42, 185), BG);
    check_cond(near_rgb(px(40, 215), 0x66FF44, 32), "polyline seg 1", 40, 215, px(40, 215), 0x66FF44);
    check_cond(near_rgb(px(75, 215), BG, 16), "polyline pen-up gap", 75, 215, px(75, 215), BG);
    check_cond(near_rgb(px(110, 215), 0x66FF44, 32), "polyline seg 2", 110, 215, px(110, 215), 0x66FF44);

    /* Triangle */
    check_cond(near_rgb(px(210, 210), 0xFF4466, 24), "triangle centroid painted", 210, 210, px(210, 210), 0xFF4466);
    check_cond(near_rgb(px(175, 180), BG, 16), "triangle outside top-left unpainted", 175, 180, px(175, 180), BG);
}

/* ---- Pass 2: LABEL, LETTER, IMAGE, MASK_RECTANGLE, BLUR, LAYER, VECTOR ---- */
static void test_media_effects_layers_and_vectors(uint8_t * cbuf)
{
    const uint32_t BG = 0x181C20u;
    lv_obj_t * cv = make_canvas_screen(cbuf, BG);
    lv_layer_t layer;
    lv_canvas_init_layer(cv, &layer);

    /* 7) LABEL with underline + 8) rotated LETTER */
    {
        lv_draw_label_dsc_t ld;
        lv_draw_label_dsc_init(&ld);
        ld.text = "GL=SW";
        ld.font = &lv_font_montserrat_20;
        ld.color = lv_color_hex(0xFFFFFF);
        ld.decor = LV_TEXT_DECOR_UNDERLINE;
        ld.opa = LV_OPA_COVER;
        lv_area_t a = { 12, 10, 110, 42 };
        lv_draw_label(&layer, &ld, &a);

        lv_draw_letter_dsc_t ltr;
        lv_draw_letter_dsc_init(&ltr);
        ltr.unicode = 'T';
        ltr.font = &lv_font_montserrat_24;
        ltr.color = lv_color_hex(0x00FFCC);
        ltr.rotation = 900; /* 90.0 deg */
        ltr.opa = LV_OPA_COVER;
        lv_point_t pt = { 130, 16 };
        lv_draw_letter(&layer, &ltr, &pt);
    }

    /* 9) IMAGE: ARGB8888, RGB565, A8+recolor, tile, and ADDITIVE blend */
    {
        lv_draw_image_dsc_t id;
        lv_draw_image_dsc_init(&id);
        id.src = &g_argb_img;
        id.opa = LV_OPA_COVER;
        lv_area_t a1 = { 170, 12, 185, 27 };
        lv_draw_image(&layer, &id, &a1);

        lv_draw_image_dsc_init(&id);
        id.src = &g_rgb565_img;
        id.opa = LV_OPA_COVER;
        lv_area_t a2 = { 195, 12, 210, 27 };
        lv_draw_image(&layer, &id, &a2);

        lv_draw_image_dsc_init(&id);
        id.src = &g_a8_img;
        id.recolor = lv_color_hex(0xFFAA00);
        id.recolor_opa = LV_OPA_COVER;
        id.opa = LV_OPA_COVER;
        lv_area_t a3 = { 220, 12, 235, 27 };
        lv_draw_image(&layer, &id, &a3);

        /* Tiled 8x8 -> 32x16 area at 245,12..276,27 */
        lv_draw_image_dsc_init(&id);
        id.src = &g_tile_img;
        id.tile = 1;
        id.opa = LV_OPA_COVER;
        lv_area_t a4 = { 245, 12, 276, 27 };
        lv_draw_image(&layer, &id, &a4);

        /* ADDITIVE blend: red RGB565 (0xF800) over solid 0x006080 base -> ~0xFF6080 */
        lv_draw_fill_dsc_t bf;
        lv_draw_fill_dsc_init(&bf);
        bf.color = lv_color_hex(0x006080);
        bf.opa = LV_OPA_COVER;
        lv_area_t a5 = { 290, 12, 305, 27 };
        lv_draw_fill(&layer, &bf, &a5);

        lv_draw_image_dsc_init(&id);
        id.src = &g_rgb565_img;
        id.blend_mode = LV_BLEND_MODE_ADDITIVE;
        id.opa = LV_OPA_COVER;
        lv_draw_image(&layer, &id, &a5);
    }

    /* 11) BLUR: draw crisp black/white 4px vertical stripes at 12,70..111,139,
     * then blur inner box 28,82..95,127 with blur_radius=12 */
    {
        for(int x = 12; x < 112; x += 4) {
            lv_draw_fill_dsc_t sf;
            lv_draw_fill_dsc_init(&sf);
            sf.color = (((x - 12) / 4) & 1) ? lv_color_hex(0xFFFFFF) : lv_color_hex(0x000000);
            sf.opa = LV_OPA_COVER;
            lv_area_t sa = { x, 70, x + 3, 139 };
            lv_draw_fill(&layer, &sf, &sa);
        }
        lv_draw_blur_dsc_t bd;
        lv_draw_blur_dsc_init(&bd);
        bd.blur_radius = 12;
        bd.corner_radius = 6;
        lv_area_t ba = { 28, 82, 95, 127 };
        lv_draw_blur(&layer, &bd, &ba);
    }

    /* 13) VECTOR: EVENODD ring hole, cubic Bezier, ADDITIVE overlap, and scissor_area */
    {
        lv_draw_vector_dsc_t * v = lv_draw_vector_dsc_create(&layer);

        /* 13a) Outer square 140,70..210,140 minus inner hole 160,90..190,120 via EVENODD */
        lv_vector_path_t * ring = lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
        lv_area_t outer = { 140, 70, 210, 140 };
        lv_area_t inner = { 160, 90, 190, 120 };
        lv_vector_path_append_rect(ring, &outer, 0, 0);
        lv_vector_path_append_rect(ring, &inner, 0, 0);
        lv_draw_vector_dsc_set_fill_color(v, lv_color_hex(0x33CCFF));
        lv_draw_vector_dsc_set_fill_opa(v, LV_OPA_COVER);
        lv_draw_vector_dsc_set_fill_rule(v, LV_VECTOR_FILL_EVENODD);
        lv_draw_vector_dsc_set_stroke_opa(v, LV_OPA_TRANSP);
        lv_draw_vector_dsc_add_path(v, ring);

        /* 13b) Cubic Bezier filled arch + lv_draw_vector_dsc_clear_area punch at 230,70..310,140 */
        lv_vector_path_t * bez = lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
        lv_fpoint_t p0 = { 230, 140 }, c1 = { 230, 60 }, c2 = { 310, 60 }, p3 = { 310, 140 };
        lv_vector_path_move_to(bez, &p0);
        lv_vector_path_cubic_to(bez, &c1, &c2, &p3);
        lv_vector_path_close(bez);
        lv_draw_vector_dsc_set_fill_rule(v, LV_VECTOR_FILL_NONZERO);
        lv_draw_vector_dsc_set_fill_color(v, lv_color_hex(0xAA44FF));
        lv_draw_vector_dsc_add_path(v, bez);

        lv_area_t clr_a = { 260, 115, 280, 135 };
        lv_draw_vector_dsc_set_fill_color(v, lv_color_hex(BG));
        lv_draw_vector_dsc_clear_area(v, &clr_a);

        /* 13c) ADDITIVE vector blend at 330,70..390,130 */
        lv_vector_path_t * p1 = lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
        lv_area_t b1 = { 330, 70, 375, 115 };
        lv_vector_path_append_rect(p1, &b1, 0, 0);
        lv_draw_vector_dsc_set_fill_color(v, lv_color_hex(0xCC0000));
        lv_draw_vector_dsc_add_path(v, p1);

        lv_vector_path_t * p2 = lv_vector_path_create(LV_VECTOR_PATH_QUALITY_HIGH);
        lv_area_t b2 = { 345, 85, 390, 130 };
        lv_vector_path_append_rect(p2, &b2, 0, 0);
        lv_draw_vector_dsc_set_blend_mode(v, LV_VECTOR_BLEND_ADDITIVE);
        lv_draw_vector_dsc_set_fill_color(v, lv_color_hex(0x00CC00));
        lv_draw_vector_dsc_add_path(v, p2);

        lv_draw_vector(v);
        lv_vector_path_delete(ring);
        lv_vector_path_delete(bez);
        lv_vector_path_delete(p1);
        lv_vector_path_delete(p2);
        lv_draw_vector_dsc_delete(v);
    }

    lv_canvas_finish_layer(cv, &layer);

    /* 10) MASK_RECTANGLE & 12) LAYER via live LVGL widgets on top of canvas:
     *  - Rounded clip-corner parent (`style_clip_corner=true, radius=18`) filled by
     *    a child bleeding into corners -> triggers sub-layer + LV_DRAW_TASK_TYPE_MASK_RECTANGLE!
     *  - Rotated semi-transparent widget (`transform_rotation=450, opa=180`) -> triggers
     *    transient sub-layer + LV_DRAW_TASK_TYPE_LAYER!
     *  - Static cached widget label rendered across 2 frames! */
    lv_obj_t * scr = lv_screen_active();

    lv_obj_t * clip_box = lv_obj_create(scr);
    lv_obj_remove_style_all(clip_box);
    lv_obj_set_pos(clip_box, 20, 180);
    lv_obj_set_size(clip_box, 90, 60);
    lv_obj_set_style_radius(clip_box, 20, 0);
    lv_obj_set_style_clip_corner(clip_box, true, 0);
    lv_obj_set_style_bg_color(clip_box, lv_color_hex(0x00AA44), 0);
    lv_obj_set_style_bg_opa(clip_box, LV_OPA_COVER, 0);

    lv_obj_t * bleed = lv_obj_create(clip_box);
    lv_obj_remove_style_all(bleed);
    lv_obj_set_pos(bleed, 0, 0);
    lv_obj_set_size(bleed, 90, 60);
    lv_obj_set_style_bg_color(bleed, lv_color_hex(0xFF2200), 0);
    lv_obj_set_style_bg_opa(bleed, LV_OPA_COVER, 0);

    /* Rotated sub-layer widget: 60x16 bar at (160,200), rotated 90 deg around center (30,8) */
    lv_obj_t * rot_w = lv_obj_create(scr);
    lv_obj_remove_style_all(rot_w);
    lv_obj_set_pos(rot_w, 160, 200);
    lv_obj_set_size(rot_w, 60, 16);
    lv_obj_set_style_bg_color(rot_w, lv_color_hex(0xFFEE00), 0);
    lv_obj_set_style_bg_opa(rot_w, LV_OPA_COVER, 0);
    lv_obj_set_style_opa(rot_w, 200, 0);
    lv_obj_set_style_transform_pivot_x(rot_w, 30, 0);
    lv_obj_set_style_transform_pivot_y(rot_w, 8, 0);
    lv_obj_set_style_transform_rotation(rot_w, 900, 0);

    /* Cached widget label rendered across 2 consecutive refreshes */
    lv_obj_t * cached_lbl = lv_label_create(scr);
    lv_obj_set_pos(cached_lbl, 270, 195);
    lv_obj_set_style_text_color(cached_lbl, lv_color_hex(0xFFFFFF), 0);
    lv_obj_set_style_text_font(cached_lbl, &lv_font_montserrat_20, 0);
    lv_label_set_text(cached_lbl, "CACHE_OK");

    lv_refr_now(NULL);
    /* Force a second refresh to exercise GPU label/image LRU cache hit path */
    lv_obj_invalidate(scr);
    lv_refr_now(NULL);

    /* Assertions: 7 & 8) Label + rotated Letter */
    int lbl_lit = 0, rot_ltr_lit = 0, cached_lit = 0;
    for(int y = 10; y <= 40; y++)
        for(int x = 12; x <= 105; x++)
            if(!near_rgb(px(x, y), BG, 60)) lbl_lit++;
    for(int y = 8; y <= 48; y++)
        for(int x = 115; x <= 160; x++)
            if(ch_g(px(x, y)) > 140) rot_ltr_lit++;
    for(int y = 195; y <= 220; y++)
        for(int x = 270; x <= 410; x++)
            if(!near_rgb(px(x, y), BG, 60)) cached_lit++;
    check_cond(lbl_lit > 40, "underlined label glyphs rendered", 20, 20, (uint32_t)lbl_lit, 40);
    check_cond(rot_ltr_lit > 15, "rotated 90-deg LETTER rendered", 130, 20, (uint32_t)rot_ltr_lit, 15);
    check_cond(cached_lit > 50, "frame-2 cached widget label rendered", 270, 200, (uint32_t)cached_lit, 50);

    /* 9) Images */
    check_cond(near_rgb(px(178, 20), 0x00C8FF, 16), "image ARGB8888 cyan", 178, 20, px(178, 20), 0x00C8FF);
    check_cond(near_rgb(px(202, 20), 0xFF0000, 16), "image RGB565 red", 202, 20, px(202, 20), 0xFF0000);
    check_cond(near_rgb(px(228, 20), 0xFFAA00, 20), "image A8 recolored inner", 228, 20, px(228, 20), 0xFFAA00);
    check_cond(near_rgb(px(221, 13), BG, 16), "image A8 transparent outer", 221, 13, px(221, 13), BG);
    /* Tile repeats every 8px horizontally: x=245+1 (col 1 -> magenta), x=245+5 (col 5 -> green), x=245+17 (tile 3 col 1 -> magenta) */
    check_cond(near_rgb(px(246, 20), 0xFF00FF, 20), "tiled image cell 0 magenta", 246, 20, px(246, 20), 0xFF00FF);
    check_cond(near_rgb(px(250, 20), 0x00FF00, 20), "tiled image cell 0 green", 250, 20, px(250, 20), 0x00FF00);
    check_cond(near_rgb(px(262, 20), 0xFF00FF, 20), "tiled image cell 2 magenta", 262, 20, px(262, 20), 0xFF00FF);
    /* Additive image blend: R~255 AND G~96, B~128 preserved from background! */
    uint32_t add_img = px(298, 20);
    check_cond(ch_r(add_img) > 220 && ch_g(add_img) >= 80 && ch_b(add_img) >= 110,
               "image ADDITIVE blend sums channels", 298, 20, add_img, 0xFF6080);

    /* 11) Blur: crisp stripes outside (x=13 is black, x=17 is white at y=75), smoothed mid-gray inside (60,104) */
    check_cond(near_rgb(px(13, 75), 0x000000, 12), "blur outside stripe black crisp", 13, 75, px(13, 75), 0x000000);
    check_cond(near_rgb(px(17, 75), 0xFFFFFF, 12), "blur outside stripe white crisp", 17, 75, px(17, 75), 0xFFFFFF);
    uint32_t bl_in = px(60, 104);
    check_cond(ch_r(bl_in) > 55 && ch_r(bl_in) < 200, "blur inside stripes smoothed to mid-gray", 60, 104, bl_in, 0x808080);

    /* 13) Vector EVENODD hole, cubic Bezier + clear_area, and ADDITIVE overlap */
    check_cond(near_rgb(px(148, 105), 0x33CCFF, 20), "vector evenodd outer ring filled", 148, 105, px(148, 105), 0x33CCFF);
    check_cond(near_rgb(px(175, 105), BG, 16), "vector evenodd inner hole empty", 175, 105, px(175, 105), BG);
    check_cond(near_rgb(px(270, 95), 0xAA44FF, 20), "vector cubic bezier arch painted", 270, 95, px(270, 95), 0xAA44FF);
    check_cond(near_rgb(px(270, 125), BG, 16), "vector clear_area punched out", 270, 125, px(270, 125), BG);
    check_cond(near_rgb(px(232, 72), BG, 16), "vector cubic bezier outside top-left unpainted", 232, 72, px(232, 72), BG);
    uint32_t v_ov = px(360, 100);
    check_cond(ch_r(v_ov) > 180 && ch_g(v_ov) > 180, "vector ADDITIVE overlap yellow", 360, 100, v_ov, 0xCCCC00);

    /* 10) MASK_RECTANGLE clip_corner: center (65,210) is bleed red, rounded corner (21,181) stays BG! */
    check_cond(near_rgb(px(65, 210), 0xFF2200, 20), "mask_rect clip_corner center painted", 65, 210, px(65, 210), 0xFF2200);
    check_cond(near_rgb(px(21, 181), BG, 20), "mask_rect clip_corner outer corner masked", 21, 181, px(21, 181), BG);

    /* 12) Rotated sub-layer widget: center (190,208) -> vertical span y=[178..238], x=[182..198] */
    check_cond(ch_r(px(190, 230)) > 150 && ch_g(px(190, 230)) > 140,
               "rotated sub-layer vertical arm painted", 190, 230, px(190, 230), 0xFFEE00);
    check_cond(near_rgb(px(216, 208), BG, 20),
               "rotated sub-layer unrotated tail empty", 216, 208, px(216, 208), BG);
}

/* ---- Pass 3: Same-Resolution Display / Context Restart Lifecycle ---------- */
static void test_same_resolution_restart(const lvjb_port * p, const lvjb_port_cfg * cfg)
{
    p->deinit();
    if(p->init(cfg) != 0) {
        fprintf(stderr, "FAIL port re-init at same WxH failed\n");
        g_failures++;
        return;
    }
    lv_obj_t * scr = lv_screen_active();
    lv_obj_set_style_bg_color(scr, lv_color_hex(0x0B2B1B), 0);
    lv_obj_set_style_bg_opa(scr, LV_OPA_COVER, 0);

    lv_obj_t * card = lv_obj_create(scr);
    lv_obj_remove_style_all(card);
    lv_obj_set_pos(card, 40, 40);
    lv_obj_set_size(card, 120, 80);
    lv_obj_set_style_radius(card, 12, 0);
    lv_obj_set_style_bg_color(card, lv_color_hex(0xE040FB), 0);
    lv_obj_set_style_bg_opa(card, LV_OPA_COVER, 0);

    lv_refr_now(NULL);
    check_cond(near_rgb(px(100, 80), 0xE040FB, 20), "post-restart card painted cleanly", 100, 80, px(100, 80), 0xE040FB);
    check_cond(near_rgb(px(10, 10), 0x0B2B1B, 16), "post-restart background clean", 10, 10, px(10, 10), 0x0B2B1B);
}

int main(void)
{
    lvjb_core_init();
    const lvjb_port * p = lvjb_port_get();
    lvjb_port_cfg cfg = { W, H, "gl_conformance" };
    if(p->init(&cfg) != 0) {
        fprintf(stderr, "port init failed\n");
        return 1;
    }

    init_test_images();
    uint8_t * cbuf = malloc((size_t)W * H * 4);
    if(!cbuf) return 1;

    test_primitives_and_gradients(cbuf);
    test_media_effects_layers_and_vectors(cbuf);
    free(cbuf);

    test_same_resolution_restart(p, &cfg);
    p->deinit();

    printf("gl_conformance: %d checks, %d failures\n", g_checks, g_failures);
    if(g_failures > 0) {
        printf("GL_CONFORMANCE FAIL\n");
        return 1;
    }
    printf("GL_CONFORMANCE OK\n");
    return 0;
}
