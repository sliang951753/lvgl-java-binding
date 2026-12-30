/**
 * @file lvjb_richedit.c
 * @brief B1 (lesson 142): RichEdit — extends native lv_spangroup via PUBLIC API.
 *
 * Design (docs/plan-richedit.md, Plan A):
 *  - True C struct subclassing would require lv_obj_class_private.h, which the
 *    binding's public-API-only red line forbids ("No *_private.h includes
 *    anywhere"). Instead this is a T1 wrap: create a real lv_spangroup and extend
 *    it with instance event callbacks + a small side table for per-object state.
 *    Functionally equivalent to "inherit the native span", zero LVGL source edits.
 *  - Java owns the editor business logic (buffer/tokenizer/cursor/undo); C only
 *    renders per-span styled text here. Input surface arrives in batch B3.
 *
 * Fonts: per-span pixel size + bold/italic flags resolve to a registered Maple
 * Mono variant family ("<base>-bold"/"-italic"/"-bolditalic") when present, else
 * fall back to the base family with FreeType style synthesis. Acquired manager
 * fonts are ref-counted and released on replace / object delete.
 */
#include "lvjb/lvjb_richedit.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_fonts.h"
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_registry.h"
#include <lvgl.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>

#define RE_MAX_INST   16
#define RE_MAX_FONTS  256
#define RE_FAMILY_MAX 64
#define RE_MAX_SEL    64

typedef struct {
    lv_obj_t *obj;                       /* NULL = free slot */
    char family[RE_FAMILY_MAX];          /* FontRegistry name/chain, default "mono" */
    lv_font_t **fonts;                   /* acquired manager fonts (parallel to spans), dynamic */
    uint32_t nfonts;
    uint32_t font_cap;                   /* allocated capacity of fonts[] (lesson 149: >256 spans) */
    /* B4 (lesson 145): cursor/selection overlay state (Java owns line/col logic) */
    uint16_t cur_line, cur_col, cur_flags;   /* cur_flags bit0 = visible */
    uint16_t edit_size;                      /* metric-grid font size (from CURSOR_POS) */
    lv_font_t *metric_font;                  /* cached base-family font for advance/line_height */
    uint16_t metric_size;
    struct { uint16_t line, c0, c1; } sel[RE_MAX_SEL];
    uint16_t nsel;
    uint32_t cur_line_bg;                    /* Plan Item 4: packed ARGB (alpha=0 disables) */
} re_state;

static re_state g_re[RE_MAX_INST];

/* --- side-table helpers ---------------------------------------------------- */

static re_state *re_get(lv_obj_t *obj)
{
    for (int i = 0; i < RE_MAX_INST; i++)
        if (g_re[i].obj == obj) return &g_re[i];
    return NULL;
}

static re_state *re_alloc(lv_obj_t *obj)
{
    for (int i = 0; i < RE_MAX_INST; i++) {
        if (g_re[i].obj == NULL) {
            g_re[i].obj = obj;
            g_re[i].fonts = NULL;
            g_re[i].nfonts = 0;
            g_re[i].font_cap = 0;
            snprintf(g_re[i].family, RE_FAMILY_MAX, "mono");
            g_re[i].cur_line = g_re[i].cur_col = g_re[i].cur_flags = 0;
            g_re[i].edit_size = 18;
            g_re[i].metric_font = NULL;
            g_re[i].metric_size = 0;
            g_re[i].nsel = 0;
            g_re[i].cur_line_bg = 0;
            return &g_re[i];
        }
    }
    return NULL;
}

/* Grow the parallel font array to hold at least `need` entries (lesson 149: a
 * full-document RichEdit can have thousands of spans, far beyond the old fixed 256). */
static void re_ensure_font_cap(re_state *s, uint32_t need)
{
    if (need <= s->font_cap) return;
    uint32_t cap = s->font_cap ? s->font_cap : 64;
    while (cap < need) cap *= 2;
    lv_font_t **nf = realloc(s->fonts, (size_t)cap * sizeof(lv_font_t *));
    if (!nf) return;                       /* keep old array; callers bounds-check via nfonts */
    for (uint32_t i = s->font_cap; i < cap; i++) nf[i] = NULL;
    s->fonts = nf;
    s->font_cap = cap;
}

static void re_release_fonts(re_state *s)
{
    for (uint32_t i = 0; i < s->nfonts; i++) {
        if (s->fonts[i]) lvjb_fonts_release(s->fonts[i]);
    }
    free(s->fonts);
    s->fonts = NULL;
    s->font_cap = 0;
    s->nfonts = 0;
}

/* --- blob decode cursor (little-endian, bounds-checked) -------------------- */

typedef struct { const uint8_t *p, *end; bool bad; } re_cur;

static uint8_t re_u8(re_cur *c)
{
    if (c->bad || c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}
static uint16_t re_u16(re_cur *c)
{
    if (c->bad || c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | (c->p[1] << 8)); c->p += 2; return v;
}
static uint32_t re_u32(re_cur *c)
{
    if (c->bad || c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v = (uint32_t)c->p[0] | ((uint32_t)c->p[1] << 8)
               | ((uint32_t)c->p[2] << 16) | ((uint32_t)c->p[3] << 24);
    c->p += 4; return v;
}

/* --- font selection -------------------------------------------------------- */

/* flags bit0=bold bit1=italic -> FreeType style (bit0=italic bit1=bold). */
static uint8_t re_style_from_flags(uint16_t flags)
{
    return (uint8_t)(((flags & 2u) ? 1u : 0u) | ((flags & 1u) ? 2u : 0u));
}

static void re_variant_family(const char *base, uint16_t flags, char *out, uint32_t cap)
{
    const char *suf = "";
    if ((flags & 1u) && (flags & 2u)) suf = "-bolditalic";
    else if (flags & 1u)            suf = "-bold";
    else if (flags & 2u)            suf = "-italic";
    snprintf(out, cap, "%s%s", base, suf);
}

/* Acquire a font for a span: prefer a registered real variant, else synthesize. */
static lv_font_t *re_acquire_font(const char *base, uint16_t size, uint16_t flags)
{
    if (size == 0) size = 16;
    char variant[RE_FAMILY_MAX + 16];
    re_variant_family(base, flags, variant, sizeof variant);
    lv_font_t *f = lvjb_fonts_acquire_family(variant, size, 0);
    if (f) return f;
    /* variant not registered: base family + FreeType bold/italic synthesis */
    return lvjb_fonts_acquire_family(base, size, re_style_from_flags(flags));
}

/* --- per-span styling + parallel font tracking ----------------------------- */
/* fonts[i] is the acquired font for span i (NULL if none); nfonts == span count. */

static void re_style_span(re_state *s, lv_span_t *span, uint16_t index,
                          uint32_t argb, uint16_t size, uint16_t flags)
{
    lv_style_t *st = lv_span_get_style(span);
    lv_style_set_text_color(st, lv_color_make((argb >> 16) & 0xFF,
                                              (argb >> 8) & 0xFF, argb & 0xFF));
    lv_style_set_text_opa(st, (lv_opa_t)((argb >> 24) & 0xFF));
    lv_style_set_text_decor(st, (flags & 4u) ? LV_TEXT_DECOR_UNDERLINE : LV_TEXT_DECOR_NONE);
    lv_font_t *font = re_acquire_font(s->family, size, flags);
    if (font) lv_style_set_text_font(st, font);
    re_ensure_font_cap(s, (uint32_t)index + 1);
    if (index < s->font_cap) s->fonts[index] = font;   /* may be NULL */
}

/* --- SPANS full replace ---------------------------------------------------- */

static bool re_apply_spans(lv_obj_t *obj, re_state *s, const uint8_t *blob, uint32_t len)
{
    if (len < 4) return false;
    re_cur c = { blob, blob + len, false };
    uint8_t ver = re_u8(&c);
    re_u8(&c);                              /* pad */
    uint16_t count = re_u16(&c);
    if (c.bad || ver != 1 || count == 0) return false;

    /* replace: release old fonts, delete old spans (LVGL frees their text) */
    re_release_fonts(s);
    while (lv_spangroup_get_span_count(obj) > 0) {
        lv_span_t *first = lv_spangroup_get_child(obj, 0);
        if (!first) break;
        lv_spangroup_delete_span(obj, first);
    }

    for (uint16_t i = 0; i < count; i++) {
        uint32_t argb = re_u32(&c);
        uint16_t size = re_u16(&c);
        uint16_t flags = re_u16(&c);
        uint16_t n = re_u16(&c);
        if (c.bad || c.p + n > c.end) return false;
        char *txt = malloc((size_t)n + 1);
        if (!txt) return false;
        memcpy(txt, c.p, n); txt[n] = '\0';
        c.p += n;

        lv_span_t *span = lv_spangroup_add_span(obj);
        if (!span) { free(txt); return false; }
        lv_span_set_text(span, txt);        /* LVGL copies */
        free(txt);
        re_style_span(s, span, i, argb, size, flags);
    }
    s->nfonts = lv_spangroup_get_span_count(obj);
    lv_spangroup_refresh(obj);
    return true;
}

/* --- SPAN_SET_AT: replace/append one span (B2, lesson 143) ----------------- */

static bool re_set_span_at(lv_obj_t *obj, re_state *s, const uint8_t *blob, uint32_t len)
{
    if (len < 12) return false;             /* index2+argb4+size2+flags2+len2 */
    re_cur c = { blob, blob + len, false };
    uint16_t index = re_u16(&c);
    uint32_t argb = re_u32(&c);
    uint16_t size = re_u16(&c);
    uint16_t flags = re_u16(&c);
    uint16_t n = re_u16(&c);
    if (c.bad || c.p + n > c.end) return false;
    uint16_t count = lv_spangroup_get_span_count(obj);
    if (index > count) return false;        /* index==count appends; beyond rejects */

    char *txt = malloc((size_t)n + 1);
    if (!txt) return false;
    memcpy(txt, c.p, n); txt[n] = '\0';

    lv_span_t *span;
    if (index == count) {
        span = lv_spangroup_add_span(obj);              /* append */
    } else {
        span = lv_spangroup_get_child(obj, index);      /* replace in place */
        if (index < s->nfonts && s->fonts[index]) {
            lvjb_fonts_release(s->fonts[index]);        /* release the old font */
            s->fonts[index] = NULL;
        }
    }
    if (!span) { free(txt); return false; }
    lv_span_set_text(span, txt);
    free(txt);
    re_style_span(s, span, index, argb, size, flags);
    s->nfonts = lv_spangroup_get_span_count(obj);
    lv_spangroup_refresh(obj);
    return true;
}

/* --- SPAN_DELETE_AT: delete one span, shift others (B2, lesson 143) -------- */

static bool re_delete_span_at(lv_obj_t *obj, re_state *s, uint16_t index)
{
    uint16_t count = lv_spangroup_get_span_count(obj);
    if (index >= count) return false;
    lv_span_t *span = lv_spangroup_get_child(obj, index);
    if (!span) return false;
    if (index < s->nfonts && s->fonts[index]) lvjb_fonts_release(s->fonts[index]);
    for (uint32_t i = index; i + 1 < s->nfonts; i++) s->fonts[i] = s->fonts[i + 1];
    if (s->nfonts > 0) s->fonts[--s->nfonts] = NULL;    /* clear stale tail */
    lv_spangroup_delete_span(obj, span);
    lv_spangroup_refresh(obj);
    return true;
}

/* --- B4 (lesson 145): cursor/selection overlay ----------------------------- */
/* Java owns the editor buffer/cursor/selection STATE (line/col); C draws the
 * caret + highlights from real font metrics. Moving the cursor updates only
 * CURSOR_POS (no SPANS rebuild) — the performance win for a code editor. */

static lv_font_t *re_metric_font(re_state *s)
{
    uint16_t size = s->edit_size ? s->edit_size : 18;
    if (s->metric_font && s->metric_size == size) return s->metric_font;
    if (s->metric_font) lvjb_fonts_release(s->metric_font);
    s->metric_font = lvjb_fonts_acquire_family(s->family, size, 0);
    s->metric_size = size;
    return s->metric_font;
}

static bool re_cursor_pos(lv_obj_t *obj, re_state *s, const uint8_t *blob, uint32_t len)
{
    if (len < 8) return false;
    re_cur c = { blob, blob + len, false };
    s->cur_line = re_u16(&c);
    s->cur_col = re_u16(&c);
    s->cur_flags = re_u16(&c);
    uint16_t size = re_u16(&c);
    if (c.bad) return false;
    if (size) s->edit_size = size;
    lv_obj_invalidate(obj);
    return true;
}

static bool re_selection_rects(lv_obj_t *obj, re_state *s, const uint8_t *blob, uint32_t len)
{
    if (len < 2) return false;
    re_cur c = { blob, blob + len, false };
    uint16_t count = re_u16(&c);
    if (c.bad || count > RE_MAX_SEL) return false;
    for (uint16_t i = 0; i < count; i++) {
        s->sel[i].line = re_u16(&c);
        s->sel[i].c0 = re_u16(&c);
        s->sel[i].c1 = re_u16(&c);
    }
    if (c.bad) return false;
    s->nsel = count;
    lv_obj_invalidate(obj);
    return true;
}

static bool re_clip(lv_area_t *a, const lv_area_t *cc)
{
    if (a->x1 < cc->x1) a->x1 = cc->x1;
    if (a->y1 < cc->y1) a->y1 = cc->y1;
    if (a->x2 > cc->x2) a->x2 = cc->x2;
    if (a->y2 > cc->y2) a->y2 = cc->y2;
    return a->x2 >= a->x1 && a->y2 >= a->y1;
}

static void re_draw_cb(lv_event_t *e)
{
    if (lv_event_get_code(e) != LV_EVENT_DRAW_POST) return;
    lv_obj_t *obj = lv_event_get_current_target(e);
    re_state *s = re_get(obj);
    uint8_t cl_opa = s ? (uint8_t)((s->cur_line_bg >> 24) & 0xFFu) : 0;
    if (!s || (!s->nsel && !(s->cur_flags & 1u) && cl_opa == 0)) return;
    lv_font_t *mf = re_metric_font(s);
    if (!mf) return;
    lv_font_glyph_dsc_t gd;
    if (!lv_font_get_glyph_dsc(mf, &gd, 'M', 'M')) return;
    int32_t adv = gd.adv_w;
    int32_t lh = mf->line_height;
    if (adv <= 0 || lh <= 0) return;
    lv_area_t cc; lv_obj_get_content_coords(obj, &cc);
    int32_t sx = lv_obj_get_scroll_x(obj);
    int32_t sy = lv_obj_get_scroll_y(obj);
    lv_layer_t *layer = lv_event_get_layer(e);

    if (cl_opa > 0) {                                  /* Plan Item 4: current-line highlight band */
        lv_area_t a;
        a.x1 = cc.x1;
        a.x2 = cc.x2;
        a.y1 = cc.y1 + (int32_t)s->cur_line * lh - sy;
        a.y2 = a.y1 + lh - 1;
        if (re_clip(&a, &cc)) {
            lv_draw_rect_dsc_t dsc;
            lv_draw_rect_dsc_init(&dsc);
            dsc.base.layer = layer;
            dsc.bg_color = lv_color_make((uint8_t)((s->cur_line_bg >> 16) & 0xFFu),
                                         (uint8_t)((s->cur_line_bg >> 8) & 0xFFu),
                                         (uint8_t)(s->cur_line_bg & 0xFFu));
            dsc.bg_opa = cl_opa;
            dsc.radius = 0;
            lv_draw_rect(layer, &dsc, &a);
        }
    }

    for (uint16_t i = 0; i < s->nsel; i++) {           /* selection highlights */
        uint16_t c0 = s->sel[i].c0, c1 = s->sel[i].c1;
        if (c1 < c0) { uint16_t t = c0; c0 = c1; c1 = t; }
        lv_area_t a;
        a.x1 = cc.x1 + (int32_t)c0 * adv - sx;
        a.x2 = cc.x1 + (int32_t)c1 * adv - sx - 1;
        a.y1 = cc.y1 + (int32_t)s->sel[i].line * lh - sy;
        a.y2 = a.y1 + lh - 1;
        if (!re_clip(&a, &cc)) continue;
        lv_draw_rect_dsc_t dsc;
        lv_draw_rect_dsc_init(&dsc);
        dsc.base.layer = layer;
        dsc.bg_color = lv_color_make(0x45, 0x47, 0x5A);
        dsc.bg_opa = LV_OPA_60;
        dsc.radius = 0;
        lv_draw_rect(layer, &dsc, &a);
    }

    if (s->cur_flags & 1u) {                           /* caret (2px) */
        lv_area_t a;
        a.x1 = cc.x1 + (int32_t)s->cur_col * adv - sx;
        a.x2 = a.x1 + 1;
        a.y1 = cc.y1 + (int32_t)s->cur_line * lh - sy;
        a.y2 = a.y1 + lh - 1;
        if (re_clip(&a, &cc)) {
            lv_draw_rect_dsc_t dsc;
            lv_draw_rect_dsc_init(&dsc);
            dsc.base.layer = layer;
            dsc.bg_color = lv_color_make(0xA6, 0xE3, 0xA1);
            dsc.bg_opa = LV_OPA_COVER;
            dsc.radius = 0;
            lv_draw_rect(layer, &dsc, &a);
        }
    }
}

/* --- instance event callback (cleanup; input arrives in B3) ---------------- */

static void re_event_cb(lv_event_t *e)
{
    if (lv_event_get_code(e) == LV_EVENT_DELETE) {
        lv_obj_t *obj = lv_event_get_target(e);
        re_state *s = re_get(obj);
        if (s) {
            re_release_fonts(s);
            if (s->metric_font) { lvjb_fonts_release(s->metric_font); s->metric_font = NULL; }
            s->obj = NULL;
        }
    }
}

/* --- vtable hooks ---------------------------------------------------------- */

static lv_obj_t *richedit_create(lv_obj_t *parent)
{
    lv_obj_t *obj = lv_spangroup_create(parent);
    if (!obj) return NULL;
    re_alloc(obj);
    lv_obj_add_event_cb(obj, re_event_cb, LV_EVENT_DELETE, NULL);
    /* B3 (lesson 144): make the RichEdit a proper input target — click-to-focus
     * so it can join a focus group and receive LV_EVENT_KEY from a keypad indev
     * (physical keyboard). Java drives editing via El.onKey (Plan A). */
    lv_obj_add_flag(obj, LV_OBJ_FLAG_CLICK_FOCUSABLE);
    /* B4 (lesson 145): draw caret/selection overlay after the spans (DRAW_POST). */
    lv_obj_add_event_cb(obj, re_draw_cb, LV_EVENT_DRAW_POST, NULL);
    /* LVGL 9.6: wrapping/expansion is controlled by the object width (set via
     * the generic WIDTH prop), not the deprecated lv_spangroup_set_mode. */
    return obj;
}

static bool richedit_set(lv_obj_t *obj, uint16_t prop, const lvjb_value_view *v)
{
    re_state *s = re_get(obj);
    if (!s) return false;
    if (prop == LVJB_PROP_FONT_FAMILY && v->type == LVJB_VT_STR) {
        uint32_t n = v->str_len < RE_FAMILY_MAX - 1 ? v->str_len : RE_FAMILY_MAX - 1;
        memcpy(s->family, v->str, n);
        s->family[n] = '\0';
        if (n == 0) snprintf(s->family, RE_FAMILY_MAX, "mono");
        return true;
    }
    if (prop == LVJB_PROP_SPANS && v->type == LVJB_VT_BLOB)
        return re_apply_spans(obj, s, v->blob, v->blob_len);
    if (prop == LVJB_PROP_SPAN_SET_AT && v->type == LVJB_VT_BLOB)
        return re_set_span_at(obj, s, v->blob, v->blob_len);
    if (prop == LVJB_PROP_SPAN_DELETE_AT && v->type == LVJB_VT_I32)
        return re_delete_span_at(obj, s, (uint16_t)v->i32);
    if (prop == LVJB_PROP_CURSOR_POS && v->type == LVJB_VT_BLOB)
        return re_cursor_pos(obj, s, v->blob, v->blob_len);
    if (prop == LVJB_PROP_SELECTION_RECTS && v->type == LVJB_VT_BLOB)
        return re_selection_rects(obj, s, v->blob, v->blob_len);
    if (prop == LVJB_PROP_CURRENT_LINE_BG && v->type == LVJB_VT_I32) {
        s->cur_line_bg = (uint32_t)v->i32;
        lv_obj_invalidate(obj);
        return true;
    }
    if (prop == LVJB_PROP_FONT_METRICS && v->type == LVJB_VT_I32) {
        /* B5 (lesson 146): pull advance/line_height for Java virtualization. */
        uint16_t size = (uint16_t)v->i32;
        if (size == 0) size = s->edit_size ? s->edit_size : 18;
        lv_font_t *mf = lvjb_fonts_acquire_family(s->family, size, 0);
        if (!mf) return false;
        lv_font_glyph_dsc_t gd;
        int32_t adv = 0, lh = mf->line_height;
        if (lv_font_get_glyph_dsc(mf, &gd, 'M', 'M')) adv = gd.adv_w;
        lvjb_fonts_release(mf);
        lvjb_event_rec rec;
        memset(&rec, 0, sizeof rec);
        rec.record_type = LVJB_REC_FONT_METRICS;
        rec.event_code = size;
        rec.node_id = lvjb_registry_id_of(obj);
        rec.payload0 = adv;
        rec.payload1 = lh;
        rec.timestamp_ms = lv_tick_get();
        lvjb_bridge_emit_event(&rec, false);
        return true;
    }
    return false;
}

const lvjb_widget_vt lvjb_vt_richedit = {
    &lv_spangroup_class, richedit_create, richedit_set
};