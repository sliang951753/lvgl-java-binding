/**
 * @file lvjb_style_sheet.c
 * @brief S1 shared style sheet — see lvjb_style_sheet.h for the ownership rules.
 *
 * Storage: two open-addressed tables keyed by u32 id.
 *   g_styles : style_id -> lv_style_t (the shared object LVGL points at)
 *   g_binds  : node_id  -> the ordered (style_id, selector) list last declared
 *
 * g_binds exists purely to compute a DIFF on re-declaration. LVGL can tell us
 * which styles are attached, but not which of them came from the sheet, and
 * re-adding an attached style would kill its transitions (add_style calls
 * remove_trans_styles first). So we track our own bindings and only touch
 * what actually changed.
 *
 * Each style slot also records WHICH props it currently declares. That makes
 * "remove props absent from the new declaration" O(declared) instead of a
 * scan over LVGL's whole prop-id space, and it lets deletion mark a tombstone
 * so open-addressing probe chains stay intact.
 */
#include "lvjb/lvjb_style_sheet.h"
#include "lvjb/lvjb_style.h"
#include "lvjb/lvjb_registry.h"

#include <stdlib.h>
#include <string.h>
#include <stdio.h>

/* --- LE cursor ------------------------------------------------------------ */

typedef struct { const uint8_t *p, *end; bool bad; } scur;

static uint8_t s_u8(scur *c)
{
    if (c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}
static uint16_t s_u16(scur *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | c->p[1] << 8); c->p += 2; return v;
}
static uint32_t s_u32(scur *c)
{
    if (c->p + 4 > c->end) { c->bad = true; return 0; }
    uint32_t v = (uint32_t)c->p[0] | (uint32_t)c->p[1] << 8
               | (uint32_t)c->p[2] << 16 | (uint32_t)c->p[3] << 24;
    c->p += 4; return v;
}

/* --- binding style-prop id -> LVGL prop ----------------------------------- */

/* Same id space as STYLE_EXT (StyleDescriptor.STYLE_*), deliberately not
 * LVGL's own numbers. Kept as a separate table so STYLE_EXT's local-style
 * path is untouched by S1. */
static bool sheet_prop(uint8_t id, lv_style_prop_t *prop, bool *is_color)
{
    *is_color = false;
    switch (id) {
        case 1:  *prop = LV_STYLE_BG_COLOR;      *is_color = true; return true;
        case 2:  *prop = LV_STYLE_BG_OPA;        return true;
        case 3:  *prop = LV_STYLE_TEXT_COLOR;    *is_color = true; return true;
        case 4:  *prop = LV_STYLE_RADIUS;        return true;
        case 5:  *prop = LV_STYLE_BORDER_WIDTH;  return true;
        case 6:  *prop = LV_STYLE_BORDER_COLOR;  *is_color = true; return true;
        case 7:  *prop = LV_STYLE_BORDER_OPA;    return true;
        case 8:  *prop = LV_STYLE_PAD_TOP;       return true; /* PAD_ALL fan-out */
        case 9:  *prop = LV_STYLE_OPA;           return true;
        case 10: *prop = LV_STYLE_PAD_TOP;       return true;
        case 11: *prop = LV_STYLE_PAD_BOTTOM;    return true;
        case 12: *prop = LV_STYLE_PAD_LEFT;      return true;
        case 13: *prop = LV_STYLE_PAD_RIGHT;     return true;
        case 14: *prop = LV_STYLE_PAD_ROW;       return true;
        case 15: *prop = LV_STYLE_PAD_COLUMN;    return true;
        case 16: *prop = LV_STYLE_ARC_WIDTH;     return true;
        case 17: *prop = LV_STYLE_ARC_COLOR;     *is_color = true; return true;
        case 18: *prop = LV_STYLE_ARC_OPA;       return true;
        case 19: *prop = LV_STYLE_ARC_ROUNDED;   return true;
        case 20: *prop = LV_STYLE_TEXT_OPA;      return true;
        case 21: *prop = LV_STYLE_MARGIN_TOP;    return true; /* MARGIN_ALL fan-out */
        case 22: *prop = LV_STYLE_LENGTH;        return true;
        case 23: *prop = LV_STYLE_MAX_HEIGHT;    return true;
        case 24: *prop = LV_STYLE_LINE_WIDTH;    return true;
        case 25: *prop = LV_STYLE_LINE_COLOR;    *is_color = true; return true;
        case 26: *prop = LV_STYLE_BG_GRAD_COLOR; *is_color = true; return true;
        case 27: *prop = LV_STYLE_BG_GRAD_DIR;   return true;
        case 28: *prop = LV_STYLE_BG_MAIN_STOP;  return true;
        case 29: *prop = LV_STYLE_BG_GRAD_STOP;  return true;
        default: return false;
    }
}

/* Aggregate ids expand to several LVGL props. A declaration is the FULL
 * content of the style, so removal must know the whole expansion too. */
static uint8_t sheet_expand(uint8_t id, lv_style_prop_t out[4])
{
    if (id == 8) {
        out[0] = LV_STYLE_PAD_TOP; out[1] = LV_STYLE_PAD_BOTTOM;
        out[2] = LV_STYLE_PAD_LEFT; out[3] = LV_STYLE_PAD_RIGHT;
        return 4;
    }
    if (id == 21) {
        out[0] = LV_STYLE_MARGIN_TOP; out[1] = LV_STYLE_MARGIN_BOTTOM;
        out[2] = LV_STYLE_MARGIN_LEFT; out[3] = LV_STYLE_MARGIN_RIGHT;
        return 4;
    }
    lv_style_prop_t p; bool c;
    if (!sheet_prop(id, &p, &c)) return 0;
    out[0] = p;
    return 1;
}

/* --- style table ---------------------------------------------------------- */

#define STYLE_CAP 256
#define MAX_PROPS 128          /* per style; a declaration is a small set */

typedef struct {
    uint32_t id;
    uint8_t state;             /* 0 never used, 1 live, 2 tombstone */
    lv_style_t style;
    lv_style_prop_t props[MAX_PROPS];
    uint16_t prop_n;
} style_slot;

static style_slot g_styles[STYLE_CAP];
static uint32_t g_style_count;

/* Open addressing WITHOUT breaking probe chains on delete: a deleted slot
 * becomes a tombstone (state 2) which the probe walks past but may reuse. */
static style_slot *style_find(uint32_t id, bool create)
{
    uint32_t h = (id * 2654435761u) % STYLE_CAP;
    style_slot *reuse = NULL;
    for (uint32_t n = 0; n < STYLE_CAP; n++) {
        style_slot *s = &g_styles[(h + n) % STYLE_CAP];
        if (s->state == 0) {
            if (!reuse) reuse = s;
            break;                      /* never used => id cannot be further */
        }
        if (s->state == 2) { if (!reuse) reuse = s; continue; }
        if (s->id == id) return s;
    }
    if (!create || !reuse) return NULL;
    reuse->state = 1;
    reuse->id = id;
    reuse->prop_n = 0;
    lv_style_init(&reuse->style);
    g_style_count++;
    return reuse;
}

static void slot_add_prop(style_slot *s, lv_style_prop_t p)
{
    for (uint16_t i = 0; i < s->prop_n; i++) if (s->props[i] == p) return;
    if (s->prop_n < MAX_PROPS) s->props[s->prop_n++] = p;
}

/* --- binding table -------------------------------------------------------- */

typedef struct { uint32_t style_id; uint32_t selector; } bind_entry;

typedef struct {
    uint32_t node_id;
    uint8_t state;             /* 0 never used, 1 live, 2 tombstone */
    bind_entry *entries;
    uint16_t count;
    uint16_t cap;
} bind_slot;

#define BIND_CAP 1024
static bind_slot g_binds[BIND_CAP];

static bind_slot *bind_find(uint32_t node_id, bool create)
{
    uint32_t h = (node_id * 2654435761u) % BIND_CAP;
    bind_slot *reuse = NULL;
    for (uint32_t n = 0; n < BIND_CAP; n++) {
        bind_slot *s = &g_binds[(h + n) % BIND_CAP];
        if (s->state == 0) { if (!reuse) reuse = s; break; }
        if (s->state == 2) { if (!reuse) reuse = s; continue; }
        if (s->node_id == node_id) return s;
    }
    if (!create || !reuse) return NULL;
    reuse->state = 1;
    reuse->node_id = node_id;
    reuse->entries = NULL;
    reuse->count = reuse->cap = 0;
    return reuse;
}

/* --- OP_STYLE_DEF --------------------------------------------------------- */

typedef struct { lv_style_prop_t p[4]; uint8_t cnt; lv_style_value_t v; } decoded_prop;

bool lvjb_style_sheet_def(uint32_t style_id, const uint8_t *b, uint32_t len)
{
    if (len < 4) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    s_u8(&c);                       /* pad */
    uint16_t n = s_u16(&c);
    if (c.bad || ver != 1) return false;
    if (n > MAX_PROPS) {
        fprintf(stderr, "lvjb: STYLE_DEF too many props (%u > %u)\n", n, MAX_PROPS);
        return false;
    }

    /* Validate the WHOLE payload before mutating anything: a malformed
     * tail must not leave a half-updated style on screen. */
    decoded_prop *dec = n ? (decoded_prop *)calloc(n, sizeof(decoded_prop)) : NULL;
    if (n && !dec) return false;

    bool ok = true;
    for (uint16_t i = 0; i < n; i++) {
        uint8_t id = s_u8(&c);
        uint8_t vt = s_u8(&c);
        s_u16(&c);                  /* pad */
        uint32_t val = s_u32(&c);
        if (c.bad) { ok = false; break; }
        lv_style_prop_t p; bool is_color;
        if (!sheet_prop(id, &p, &is_color)) {
            fprintf(stderr, "lvjb: STYLE_DEF unknown style id %u\n", id);
            ok = false; break;
        }
        if (is_color ? (vt != 2) : (vt != 1)) {
            fprintf(stderr, "lvjb: STYLE_DEF type mismatch id %u\n", id);
            ok = false; break;
        }
        dec[i].cnt = sheet_expand(id, dec[i].p);
        if (is_color) dec[i].v.color = lv_color_make((val >> 16) & 0xFF,
                                                   (val >> 8) & 0xFF, val & 0xFF);
        else dec[i].v.num = (int32_t)val;
    }
    if (!ok || c.bad) { free(dec); return false; }

    style_slot *slot = style_find(style_id, true);
    if (!slot) {
        fprintf(stderr, "lvjb: STYLE_DEF sheet full (%u styles)\n", STYLE_CAP);
        free(dec);
        return false;
    }

    /* Remove props this declaration no longer contains. NEVER lv_style_reset:
     * the object may be attached to live nodes and read by running
     * transitions. Collect first — remove_prop reallocs the value array. */
    lv_style_prop_t stale[MAX_PROPS * 4];
    uint16_t stale_n = 0;
    for (uint16_t i = 0; i < slot->prop_n; i++) {
        lv_style_prop_t p = slot->props[i];
        bool keep = false;
        for (uint16_t k = 0; k < n && !keep; k++)
            for (uint8_t j = 0; j < dec[k].cnt; j++)
                if (dec[k].p[j] == p) { keep = true; break; }
        if (!keep && stale_n < MAX_PROPS * 4) stale[stale_n++] = p;
    }
    for (uint16_t i = 0; i < stale_n; i++) lv_style_remove_prop(&slot->style, stale[i]);

    /* Overwrite in place — idempotent, no reset of the style object itself. */
    slot->prop_n = 0;
    for (uint16_t i = 0; i < n; i++) {
        for (uint8_t k = 0; k < dec[i].cnt; k++) {
            lv_style_set_prop(&slot->style, dec[i].p[k], dec[i].v);
            slot_add_prop(slot, dec[i].p[k]);
        }
    }
    free(dec);

    /* One call refreshes EVERY node using this style, on every display. */
    lv_obj_report_style_change(&slot->style);
    return true;
}

/* --- OP_STYLE_DEL --------------------------------------------------------- */

bool lvjb_style_sheet_del(uint32_t style_id)
{
    style_slot *slot = style_find(style_id, false);
    if (!slot) return true;                 /* idempotent */

    /* Unbind from every node BEFORE freeing: LVGL keeps raw pointers. */
    for (uint32_t i = 0; i < BIND_CAP; i++) {
        bind_slot *bs = &g_binds[i];
        if (bs->state != 1 || !bs->count) continue;
        lv_obj_t *obj = lvjb_registry_get(bs->node_id);
        uint16_t w = 0;
        for (uint16_t k = 0; k < bs->count; k++) {
            if (bs->entries[k].style_id == style_id) {
                if (obj) {
                    lv_obj_remove_style(obj, &slot->style,
                                        lvjb_style_selector(bs->entries[k].selector));
                }
                continue;                   /* drop from our list */
            }
            bs->entries[w++] = bs->entries[k];
        }
        bs->count = w;
    }

    lv_style_reset(&slot->style);           /* safe: no node points at it now */
    slot->state = 2;                        /* tombstone keeps probe chains */
    slot->id = 0;
    slot->prop_n = 0;
    g_style_count--;
    return true;
}

/* --- PROP_STYLES ---------------------------------------------------------- */

bool lvjb_style_sheet_bind(lv_obj_t *obj, uint32_t node_id,
                           const uint8_t *b, uint32_t len)
{
    if (!obj || len < 4) return false;
    scur c = { b, b + len, false };
    uint8_t ver = s_u8(&c);
    uint8_t n = s_u8(&c);
    s_u16(&c);                              /* pad */
    if (c.bad || ver != 1) return false;

    bind_entry *want = n ? (bind_entry *)calloc(n, sizeof(bind_entry)) : NULL;
    if (n && !want) return false;
    for (uint8_t i = 0; i < n; i++) {
        uint32_t sid = s_u32(&c);
        uint32_t sel = s_u32(&c);
        if (c.bad) { free(want); return false; }
        if (!style_find(sid, false)) {
            fprintf(stderr, "lvjb: STYLES unknown style_id %u\n", sid);
            free(want);
            return false;
        }
        want[i].style_id = sid;
        want[i].selector = sel;
    }
    if (c.bad) { free(want); return false; }

    bind_slot *bs = bind_find(node_id, true);
    if (!bs) {
        fprintf(stderr, "lvjb: STYLES bind table full\n");
        free(want);
        return false;
    }

    /* DIFF, not replace. Re-adding an attached style would call
     * remove_trans_styles and silently kill running transitions. */
    for (uint16_t k = 0; k < bs->count; k++) {
        bool keep = false;
        for (uint8_t i = 0; i < n; i++) {
            if (want[i].style_id == bs->entries[k].style_id &&
                want[i].selector == bs->entries[k].selector) { keep = true; break; }
        }
        if (keep) continue;
        style_slot *ss = style_find(bs->entries[k].style_id, false);
        if (ss) lv_obj_remove_style(obj, &ss->style,
                                    lvjb_style_selector(bs->entries[k].selector));
    }

    for (uint8_t i = 0; i < n; i++) {
        bool already = false;
        for (uint16_t k = 0; k < bs->count; k++) {
            if (bs->entries[k].style_id == want[i].style_id &&
                bs->entries[k].selector == want[i].selector) { already = true; break; }
        }
        if (already) continue;
        style_slot *ss = style_find(want[i].style_id, false);
        if (!ss) continue;                  /* validated above; defensive */
        /* lv_obj_add_style silently drops past 63 (6-bit style_cnt) and 9.6
         * exposes NO public style-count getter (style_cnt lives in
         * lv_obj_private.h, which this project never includes). So bound what
         * WE control: the sheet refuses to attach more than 63 shared styles
         * to one node. Theme + local styles also consume slots, so this is a
         * necessary-not-sufficient guard; it is deterministic and needs no
         * private header. */
        if (bs->count >= 63) {
            fprintf(stderr, "lvjb: STYLES node %u hit the 63-style limit\n", node_id);
            free(want);
            return false;
        }
        lv_obj_add_style(obj, &ss->style, lvjb_style_selector(want[i].selector));
    }

    if (n > bs->cap) {
        bind_entry *nb = (bind_entry *)realloc(bs->entries, n * sizeof(bind_entry));
        if (!nb) { free(want); return false; }
        bs->entries = nb;
        bs->cap = n;
    }
    if (n) memcpy(bs->entries, want, n * sizeof(bind_entry));
    bs->count = n;
    free(want);
    return true;
}

/* --- lifecycle ------------------------------------------------------------ */

void lvjb_style_sheet_forget(uint32_t node_id)
{
    bind_slot *bs = bind_find(node_id, false);
    if (!bs) return;
    free(bs->entries);
    bs->entries = NULL;
    bs->count = bs->cap = 0;
    bs->state = 2;
    bs->node_id = 0;
}

void lvjb_style_sheet_deinit(void)
{
    for (uint32_t i = 0; i < BIND_CAP; i++) {
        if (g_binds[i].state == 0) continue;
        free(g_binds[i].entries);
        g_binds[i].entries = NULL;
        g_binds[i].count = g_binds[i].cap = 0;
        g_binds[i].state = 0;
        g_binds[i].node_id = 0;
    }
    for (uint32_t i = 0; i < STYLE_CAP; i++) {
        if (g_styles[i].state != 1) { g_styles[i].state = 0; g_styles[i].id = 0; continue; }
        lv_style_reset(&g_styles[i].style);
        g_styles[i].state = 0;
        g_styles[i].id = 0;
        g_styles[i].prop_n = 0;
    }
    g_style_count = 0;
}

uint32_t lvjb_style_sheet_count(void) { return g_style_count; }

lv_style_t *lvjb_style_sheet_get(uint32_t style_id)
{
    style_slot *s = style_find(style_id, false);
    return s ? &s->style : NULL;
}