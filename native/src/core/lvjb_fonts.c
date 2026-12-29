/**
 * @file lvjb_fonts.c
 * @brief M4d TTF fonts: declarative registration + font-manager lifecycle.
 *
 * Java owns names/aliases/paths/fallback chains (data only). This file
 * owns the ENGINE side: LVGL font manager with the FreeType font class
 * (platform decision, LV_USE_FREETYPE). No engine detail crosses JNI.
 *
 * Lifecycle:
 *  - FONT_SRC registers name->path via lv_font_manager_add_src (manager
 *    strdups name and src, so wire-buffer pointers are safe to pass).
 *    Re-registering removes the old src first; LVGL refuses removal while
 *    any font still references it, in which case we keep the old mapping
 *    and report failure (Java can retry after deleting users).
 *  - FONT_ALIAS is binding-level indirection resolved at creation time.
 *  - FONT resolves the chain to real resource names, builds the comma
 *    family string, and asks the manager to create the font. The manager
 *    reference-counts; we hold ONE reference per node and release it on
 *    replace/delete (lvjb_fonts_forget from the registry remove hook).
 *  - LVGL appends LV_FONT_DEFAULT at the end of every family chain, so
 *    missing glyphs still render (symbol fallback).
 */
#include "lvjb/lvjb_fonts.h"
#include "lvjb/lvjb_registry.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#if LV_USE_FONT_MANAGER && LV_USE_FREETYPE

#define LVJB_FONT_NAME_MAX 31   /* LV_FONT_MANAGER_NAME_MAX_LEN - 1 */
#define LVJB_FONT_SRC_CAP 64
#define LVJB_FONT_ALIAS_CAP 64
#define LVJB_FONT_BIND_CAP 1024
#define LVJB_FONT_CHAIN_MAX 8

/* --- LE cursor (sequential reads only: C eval order is unspecified) -------- */

typedef struct { const uint8_t *p, *end; bool bad; } fcur;

static uint8_t f_u8(fcur *c)
{
    if (c->p + 1 > c->end) { c->bad = true; return 0; }
    return *c->p++;
}
static uint16_t f_u16(fcur *c)
{
    if (c->p + 2 > c->end) { c->bad = true; return 0; }
    uint16_t v = (uint16_t)(c->p[0] | c->p[1] << 8); c->p += 2; return v;
}
/* read len u16 + utf8 into a NUL-terminated bounded buffer */
static bool f_name(fcur *c, char *out, uint16_t cap)
{
    uint16_t n = f_u16(c);
    if (c->bad || n > cap) { c->bad = true; return false; }
    if (c->p + n > c->end) { c->bad = true; return false; }
    memcpy(out, c->p, n); out[n] = '\0'; c->p += n;
    /* names feed lv_font_manager's fixed-size family parser: no commas */
    for (uint16_t i = 0; i < n; i++)
        if (out[i] == ',') { c->bad = true; return false; }
    return true;
}

/* --- resource table (name -> path) ----------------------------------------- */

typedef struct {
    char name[LVJB_FONT_NAME_MAX + 1];
    char *path;                     /* heap; manager keeps its own copy */
} font_src_entry;

static font_src_entry g_srcs[LVJB_FONT_SRC_CAP];
static lv_font_manager_t *g_mgr;

static font_src_entry *src_find(const char *name)
{
    for (int i = 0; i < LVJB_FONT_SRC_CAP; i++)
        if (g_srcs[i].name[0] && strcmp(g_srcs[i].name, name) == 0)
            return &g_srcs[i];
    return NULL;
}

static font_src_entry *src_free_slot(void)
{
    for (int i = 0; i < LVJB_FONT_SRC_CAP; i++)
        if (!g_srcs[i].name[0]) return &g_srcs[i];
    return NULL;
}

bool lvjb_fonts_src(const uint8_t *blob, uint32_t len)
{
    if (!g_mgr || len < 6) return false;
    fcur c = { blob, blob + len, false };
    uint8_t ver = f_u8(&c);
    uint8_t flags = f_u8(&c);
    f_u16(&c);
    char name[LVJB_FONT_NAME_MAX + 1];
    if (!f_name(&c, name, LVJB_FONT_NAME_MAX)) return false;
    if (c.bad || ver != 1 || !name[0]) return false;

    font_src_entry *e = src_find(name);
    if (flags & 1) {                                   /* unregister */
        if (!e) return false;
        if (!lv_font_manager_remove_src(g_mgr, name)) {
            fprintf(stderr, "lvjb: font '%s' still in use, unregister refused\n", name);
            return false;
        }
        free(e->path); e->path = NULL; e->name[0] = '\0';
        return true;
    }

    char path[512];
    if (!f_name(&c, path, sizeof(path) - 1)) return false;
    if (c.bad || !path[0]) return false;

    if (e) {
        /* replace: LVGL refuses remove_src while fonts reference it */
        if (!lv_font_manager_remove_src(g_mgr, name)) {
            fprintf(stderr, "lvjb: font '%s' in use, replace refused\n", name);
            return false;
        }
        free(e->path); e->path = NULL; e->name[0] = '\0';
        e = src_find(name); /* slot reuse below */
    }
    if (!e) e = src_free_slot();
    if (!e) { fprintf(stderr, "lvjb: font src table full\n"); return false; }
    if (!lv_font_manager_add_src(g_mgr, name, path, &lv_freetype_font_class))
        return false;
    snprintf(e->name, sizeof e->name, "%s", name);
    e->path = strdup(path);
    return e->path != NULL;
}

/* --- alias table (alias -> target name; target may be another alias) -------- */

typedef struct {
    char alias[LVJB_FONT_NAME_MAX + 1];
    char target[LVJB_FONT_NAME_MAX + 1];
} font_alias_entry;

static font_alias_entry g_aliases[LVJB_FONT_ALIAS_CAP];

bool lvjb_fonts_alias(const uint8_t *blob, uint32_t len)
{
    if (!g_mgr || len < 6) return false;
    fcur c = { blob, blob + len, false };
    uint8_t ver = f_u8(&c);
    uint8_t flags = f_u8(&c);
    f_u16(&c);
    char alias[LVJB_FONT_NAME_MAX + 1];
    if (!f_name(&c, alias, LVJB_FONT_NAME_MAX)) return false;
    if (c.bad || ver != 1 || !alias[0]) return false;

    font_alias_entry *e = NULL, *free_slot = NULL;
    for (int i = 0; i < LVJB_FONT_ALIAS_CAP; i++) {
        if (g_aliases[i].alias[0] && strcmp(g_aliases[i].alias, alias) == 0)
            e = &g_aliases[i];
        if (!free_slot && !g_aliases[i].alias[0]) free_slot = &g_aliases[i];
    }
    if (flags & 1) {
        if (!e) return false;
        e->alias[0] = '\0'; e->target[0] = '\0';
        return true;
    }
    char target[LVJB_FONT_NAME_MAX + 1];
    if (!f_name(&c, target, LVJB_FONT_NAME_MAX)) return false;
    if (c.bad || !target[0]) return false;
    if (strcmp(alias, target) == 0) return false;      /* self alias */
    if (!e) e = free_slot;
    if (!e) { fprintf(stderr, "lvjb: font alias table full\n"); return false; }
    snprintf(e->alias, sizeof e->alias, "%s", alias);
    snprintf(e->target, sizeof e->target, "%s", target);
    return true;
}

/* resolve alias hops (bounded; cycles rejected) to a registered resource */
static const char *resolve_name(const char *name)
{
    const char *cur = name;
    for (int hop = 0; hop < LVJB_FONT_ALIAS_CAP; hop++) {
        bool found = false;
        for (int i = 0; i < LVJB_FONT_ALIAS_CAP; i++) {
            if (g_aliases[i].alias[0] && strcmp(g_aliases[i].alias, cur) == 0) {
                if (strcmp(g_aliases[i].target, name) == 0) return NULL; /* cycle */
                cur = g_aliases[i].target;
                found = true;
                break;
            }
        }
        if (!found) return src_find(cur) ? cur : NULL;
    }
    return NULL; /* too many hops */
}

/* --- per-node font bindings -------------------------------------------------- */

typedef struct {
    uint32_t node_id;               /* 0 = empty */
    lv_font_t *font;                /* manager-owned; we hold one reference */
} font_binding;

static font_binding g_binds[LVJB_FONT_BIND_CAP];

static font_binding *bind_find(uint32_t node_id, bool alloc)
{
    font_binding *free_slot = NULL;
    for (int i = 0; i < LVJB_FONT_BIND_CAP; i++) {
        if (g_binds[i].node_id == node_id) return &g_binds[i];
        if (!free_slot && !g_binds[i].node_id) free_slot = &g_binds[i];
    }
    if (alloc && free_slot) { free_slot->node_id = node_id; return free_slot; }
    return NULL;
}

static void bind_release(font_binding *b)
{
    if (b->font) lv_font_manager_delete_font(g_mgr, b->font);
    b->font = NULL; b->node_id = 0;
}

void lvjb_fonts_forget(uint32_t node_id)
{
    if (!g_mgr || !node_id) return;
    font_binding *b = bind_find(node_id, false);
    if (b && b->node_id == node_id) bind_release(b);
}

uint32_t lvjb_fonts_used(void)
{
    uint32_t n = 0;
    for (int i = 0; i < LVJB_FONT_BIND_CAP; i++)
        if (g_binds[i].node_id) n++;
    return n;
}

const lv_font_t *lvjb_fonts_bound(uint32_t node_id)
{
    if (!g_mgr || !node_id) return NULL;
    font_binding *b = bind_find(node_id, false);
    return (b && b->node_id == node_id) ? b->font : NULL;
}

bool lvjb_fonts_apply(lv_obj_t *obj, uint32_t node_id,
                      const uint8_t *blob, uint32_t len)
{
    if (!g_mgr || !obj || len < 8) return false;
    fcur c = { blob, blob + len, false };
    uint8_t ver = f_u8(&c);
    uint8_t style = f_u8(&c);
    uint8_t kerning = f_u8(&c);
    uint8_t render = f_u8(&c);
    uint16_t size = f_u16(&c);
    uint16_t count = f_u16(&c);
    if (c.bad || ver != 1 || size == 0 || count == 0 ||
        count > LVJB_FONT_CHAIN_MAX) return false;

    /* resolve every chain element first; build comma family string */
    char family[LVJB_FONT_CHAIN_MAX * (LVJB_FONT_NAME_MAX + 1) + 1];
    size_t off = 0;
    for (uint16_t i = 0; i < count; i++) {
        char name[LVJB_FONT_NAME_MAX + 1];
        if (!f_name(&c, name, LVJB_FONT_NAME_MAX)) return false;
        if (c.bad || !name[0]) return false;
        const char *real = resolve_name(name);
        if (!real) {
            fprintf(stderr, "lvjb: font '%s' not registered (node %u)\n", name, node_id);
            return false;
        }
        size_t n = strlen(real);
        if (off + n + 2 > sizeof family) return false;
        if (off) family[off++] = ',';
        memcpy(family + off, real, n); off += n;
        family[off] = '\0';
    }

    lv_font_t *font = lv_font_manager_create_font(g_mgr, family, render,
                                                  size, style,
                                                  (lv_font_kerning_t)kerning);
    if (!font) {
        fprintf(stderr, "lvjb: font create failed for '%s' (bad TTF path?)\n", family);
        return false;
    }
    font_binding *b = bind_find(node_id, true);
    if (!b) {
        lv_font_manager_delete_font(g_mgr, font);
        fprintf(stderr, "lvjb: font binding table full\n");
        return false;
    }
    if (b->font) lv_font_manager_delete_font(g_mgr, b->font); /* replace */
    b->font = font;
    lv_obj_set_style_text_font(obj, font, LV_PART_MAIN);
    return true;
}

lv_font_t *lvjb_fonts_acquire_family(const char *family_csv, uint16_t size, uint8_t style)
{
    if (!g_mgr || !family_csv || !family_csv[0] || size == 0) return NULL;
    char resolved[LVJB_FONT_CHAIN_MAX * (LVJB_FONT_NAME_MAX + 1) + 1];
    size_t off = 0;
    uint16_t count = 0;
    const char *p = family_csv;
    while (*p && count < LVJB_FONT_CHAIN_MAX) {
        while (*p == ' ' || *p == ',') p++;
        if (!*p) break;
        const char *q = p;
        while (*q && *q != ',') q++;
        size_t len = (size_t)(q - p);
        while (len > 0 && p[len - 1] == ' ') len--;
        if (len > 0 && len <= LVJB_FONT_NAME_MAX) {
            char tok[LVJB_FONT_NAME_MAX + 1];
            memcpy(tok, p, len);
            tok[len] = '\0';
            const char *real = resolve_name(tok);
            if (real) {
                size_t rn = strlen(real);
                if (off + rn + 2 <= sizeof resolved) {
                    if (off) resolved[off++] = ',';
                    memcpy(resolved + off, real, rn);
                    off += rn;
                    resolved[off] = '\0';
                    count++;
                }
            }
        }
        p = *q ? q + 1 : q;
    }
    if (count == 0) return NULL;
    return lv_font_manager_create_font(g_mgr, resolved, 0, size, style, LV_FONT_KERNING_NORMAL);
}

void lvjb_fonts_release(lv_font_t *font)
{
    if (g_mgr && font) lv_font_manager_delete_font(g_mgr, font);
}

/* --- lifecycle ---------------------------------------------------------------- */

int lvjb_fonts_init(void)
{
    if (g_mgr) return 0;
    /* lv_init() already ran lv_freetype_init (LV_USE_FREETYPE hook). */
    g_mgr = lv_font_manager_create(16 /*recycle cache*/);
    if (!g_mgr) return -1;
    memset(g_srcs, 0, sizeof g_srcs);
    memset(g_aliases, 0, sizeof g_aliases);
    memset(g_binds, 0, sizeof g_binds);
    return 0;
}

void lvjb_fonts_deinit(void)
{
    if (!g_mgr) return;
    for (int i = 0; i < LVJB_FONT_BIND_CAP; i++)
        if (g_binds[i].node_id) bind_release(&g_binds[i]);
    for (int i = 0; i < LVJB_FONT_SRC_CAP; i++) {
        if (g_srcs[i].name[0]) {
            lv_font_manager_remove_src(g_mgr, g_srcs[i].name);
            free(g_srcs[i].path);
        }
    }
    memset(g_srcs, 0, sizeof g_srcs);
    memset(g_aliases, 0, sizeof g_aliases);
    lv_font_manager_delete(g_mgr);
    g_mgr = NULL;
}

#else /* engine disabled in lv_conf: descriptors degrade to no-ops */

int lvjb_fonts_init(void) { return 0; }
void lvjb_fonts_deinit(void) {}
bool lvjb_fonts_src(const uint8_t *b, uint32_t l) { (void)b; (void)l; return false; }
bool lvjb_fonts_alias(const uint8_t *b, uint32_t l) { (void)b; (void)l; return false; }
bool lvjb_fonts_apply(lv_obj_t *o, uint32_t id, const uint8_t *b, uint32_t l)
{ (void)o; (void)id; (void)b; (void)l; return false; }
void lvjb_fonts_forget(uint32_t id) { (void)id; }
uint32_t lvjb_fonts_used(void) { return 0; }
const lv_font_t *lvjb_fonts_bound(uint32_t id) { (void)id; return NULL; }
lv_font_t *lvjb_fonts_acquire_family(const char *f, uint16_t s, uint8_t st)
{ (void)f; (void)s; (void)st; return NULL; }
void lvjb_fonts_release(lv_font_t *f) { (void)f; }

#endif /* LV_USE_FONT_MANAGER && LV_USE_FREETYPE */