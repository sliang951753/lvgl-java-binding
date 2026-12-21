/**
 * @file lvjb_registry.c
 * @brief javaId -> lv_obj_t* registry. Open-addressing hash map, render
 *        thread only (no locking by design).
 */
#include "lvjb/lvjb_registry.h"
#include <stdlib.h>
#include <string.h>

#define REG_INIT_CAP 64

typedef struct {
    uint32_t id;      /* 0 = empty slot */
    lv_obj_t *obj;
    uint16_t type;    /* binding widget type; 0xFFFF = unknown */
} reg_slot;

static reg_slot *g_slots;
static uint32_t g_cap;
static uint32_t g_count;
static lvjb_registry_remove_cb g_on_remove;

/* review P1: reverse lookup was an O(cap) scan on every needle anim tick.
 * Secondary obj->id open-addressing table, kept in sync with g_slots.
 * Key = pointer bits (never NULL); value id 0 = empty slot. */
typedef struct { const void *obj; uint32_t id; } rev_slot;
static rev_slot *g_rev;
static uint32_t g_rev_cap;

static uint32_t hash_ptr(const void *p)
{
    uintptr_t x = (uintptr_t)p;
    x ^= x >> 16; x *= 0x7feb352dU;
    x ^= x >> 15; x *= 0x846ca68bU;
    x ^= x >> 16;
    return (uint32_t)x;
}

static void rev_put(const void *obj, uint32_t id)
{
    if (!g_rev || !obj) return;
    uint32_t i = hash_ptr(obj) & (g_rev_cap - 1);
    while (g_rev[i].id && g_rev[i].obj != obj)
        i = (i + 1) & (g_rev_cap - 1);
    g_rev[i].obj = obj; g_rev[i].id = id;
}

static void rev_drop(const void *obj)
{
    if (!g_rev || !obj) return;
    uint32_t i = hash_ptr(obj) & (g_rev_cap - 1);
    while (g_rev[i].id) {
        if (g_rev[i].obj == obj) break;
        i = (i + 1) & (g_rev_cap - 1);
    }
    if (!g_rev[i].id) return;
    g_rev[i].obj = NULL; g_rev[i].id = 0;
    /* rehash probe cluster (same tombstone semantics as g_slots) */
    uint32_t j = (i + 1) & (g_rev_cap - 1);
    while (g_rev[j].id) {
        rev_slot tmp = g_rev[j];
        g_rev[j].obj = NULL; g_rev[j].id = 0;
        rev_put(tmp.obj, tmp.id);
        j = (j + 1) & (g_rev_cap - 1);
    }
}

static int rev_grow(uint32_t new_cap)
{
    rev_slot *ns = calloc(new_cap, sizeof(rev_slot));
    if (!ns) return -1;
    rev_slot *old = g_rev;
    uint32_t old_cap = g_rev_cap;
    g_rev = ns; g_rev_cap = new_cap;
    for (uint32_t i = 0; i < old_cap; i++)
        if (old[i].id) rev_put(old[i].obj, old[i].id);
    free(old);
    return 0;
}

void lvjb_registry_set_remove_cb(lvjb_registry_remove_cb cb) { g_on_remove = cb; }

static uint32_t hash32(uint32_t x)
{
    x ^= x >> 16; x *= 0x7feb352dU;
    x ^= x >> 15; x *= 0x846ca68bU;
    x ^= x >> 16;
    return x;
}

static reg_slot *find_slot(uint32_t id)
{
    uint32_t i = hash32(id) & (g_cap - 1);
    while (g_slots[i].id != 0 && g_slots[i].id != id)
        i = (i + 1) & (g_cap - 1);
    return &g_slots[i];
}

static int grow(void)
{
    uint32_t new_cap = g_cap ? g_cap * 2 : REG_INIT_CAP;
    reg_slot *ns = calloc(new_cap, sizeof(reg_slot));
    if (!ns) return -1;
    reg_slot *old = g_slots;
    uint32_t old_cap = g_cap;
    g_slots = ns; g_cap = new_cap; g_count = 0;
    for (uint32_t i = 0; i < old_cap; i++)
        if (old[i].id) lvjb_registry_put_typed(old[i].id, old[i].obj, old[i].type);
    free(old);
    return 0;
}

int lvjb_registry_init(void)
{
    if (g_slots) return 0;
    if (grow() != 0) return -1;
    if (!g_rev && rev_grow(REG_INIT_CAP) != 0) return -1;
    return 0;
}

void lvjb_registry_deinit(void)
{
    /* H1: reuse the normal remove path. The old hash-order lv_obj_delete
     * loop was a UAF: deleting a parent cascades the subtree, later slots
     * then deleted dangling children. It also skipped g_on_remove, leaking
     * anim/vector/canvas/font side tables across stop/start.
     * lvjb_registry_remove() drops descendants + fires the callback, so
     * already-cascaded entries are simply gone when their turn comes. */
    while (g_slots && g_count) {
        uint32_t i;
        for (i = 0; i < g_cap; i++)
            if (g_slots[i].id) break;
        if (i == g_cap) break; /* defensive: count/table out of sync */
        lvjb_registry_remove(g_slots[i].id, true);
    }
    free(g_slots);
    g_slots = NULL; g_cap = 0; g_count = 0;
    free(g_rev);
    g_rev = NULL; g_rev_cap = 0;
}

int lvjb_registry_put(uint32_t id, lv_obj_t *obj)
{
    return lvjb_registry_put_typed(id, obj, 0xFFFF);
}

int lvjb_registry_put_typed(uint32_t id, lv_obj_t *obj, uint16_t type)
{
    if (id == 0 || !obj) return -1;
    if ((g_count + 1) * 10 >= g_cap * 7) { if (grow() != 0) return -1; }
    reg_slot *s = find_slot(id);
    if (s->id == 0) g_count++;
    else if (s->obj != obj) rev_drop(s->obj);   /* id re-bound to a new obj */
    s->id = id; s->obj = obj;
    s->type = type;
    if (g_rev && (g_count + 1) * 10 >= g_rev_cap * 7) {
        if (rev_grow(g_rev_cap ? g_rev_cap * 2 : REG_INIT_CAP) != 0) return -1;
    }
    rev_put(obj, id);
    return 0;
}

uint16_t lvjb_registry_type_of(uint32_t id)
{
    if (!g_slots || id == 0) return 0xFFFF;
    reg_slot *s = find_slot(id);
    return s->id == id ? s->type : 0xFFFF;
}

lv_obj_t *lvjb_registry_get(uint32_t id)
{
    if (!g_slots || id == 0) return NULL;
    reg_slot *s = find_slot(id);
    return s->id == id ? s->obj : NULL;
}

/* remove without deleting the lv object; returns the next slot index to
 * resume scanning from (tombstone rehashes the cluster, so entries may move
 * backwards — callers must rescan from the returned index).
 * g_in_remove prevents recursive re-entry from the remove callback. */
static bool g_in_remove;
static uint32_t tombstone(uint32_t id)
{
    if (!g_slots) return 0;
    reg_slot *s = find_slot(id);
    if (s->id != id) return 0;
    uint32_t hole = (uint32_t)(s - g_slots);
    rev_drop(s->obj);
    s->id = 0; s->obj = NULL; s->type = 0xFFFF; g_count--;
    /* rehash the probe cluster after the hole. Entries are re-inserted
     * via the internal path (no rev churn — rev table is keyed by obj,
     * which does not move when the id table rehashes). */
    uint32_t j = (hole + 1) & (g_cap - 1);
    while (g_slots[j].id) {
        reg_slot tmp = g_slots[j];
        g_slots[j].id = 0; g_slots[j].obj = NULL; g_slots[j].type = 0xFFFF;
        uint32_t k = hash32(tmp.id) & (g_cap - 1);
        while (g_slots[k].id) k = (k + 1) & (g_cap - 1);
        g_slots[k] = tmp;
        j = (j + 1) & (g_cap - 1);
    }
    return hole;
}

void lvjb_registry_remove(uint32_t id, bool delete_obj)
{
    lv_obj_t *obj = lvjb_registry_get(id);
    if (!obj) return;
    if (delete_obj && !g_in_remove) {
        g_in_remove = true;
        /* LVGL deletes the whole subtree; drop ALL descendant mappings.
         * Scan with restart-from-hole semantics: tombstone() rehashes the
         * probe cluster and entries can move to lower indices. All reads
         * happen BEFORE lv_obj_delete frees anything. */
        uint32_t k = 0;
        while (k < g_cap) {
            if (!g_slots[k].id || g_slots[k].obj == obj) { k++; continue; }
            bool descendant = false;
            for (lv_obj_t *p = lv_obj_get_parent(g_slots[k].obj); p; p = lv_obj_get_parent(p)) {
                if (p == obj) { descendant = true; break; }
            }
            if (descendant) {
                if (g_on_remove) g_on_remove(g_slots[k].id, g_slots[k].obj);
                k = tombstone(g_slots[k].id); /* rescan from hole */
            }
            else k++;
        }
        if (g_on_remove) g_on_remove(id, obj);
        lv_obj_delete(obj);
        g_in_remove = false;
    }
    tombstone(id);
}

uint32_t lvjb_registry_count(void) { return g_count; }

uint32_t lvjb_registry_id_of(lv_obj_t *obj)
{
    if (!obj) return 0;
    if (g_rev) {
        uint32_t i = hash_ptr(obj) & (g_rev_cap - 1);
        while (g_rev[i].id) {
            if (g_rev[i].obj == obj) return g_rev[i].id;
            i = (i + 1) & (g_rev_cap - 1);
        }
        return 0;
    }
    /* pre-init fallback (unit tests poke the registry directly) */
    if (!g_slots) return 0;
    for (uint32_t i = 0; i < g_cap; i++)
        if (g_slots[i].id && g_slots[i].obj == obj) return g_slots[i].id;
    return 0;
}