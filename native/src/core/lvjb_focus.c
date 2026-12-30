/**
 * @file lvjb_focus.c
 * @brief Phase 3 (A3b): declarative lv_group lifecycle (see lvjb_focus.h).
 *
 * Groups are lazily created by id and recycled when their last member leaves
 * or is deleted. FOCUS_DEFAULT binds the group to every keypad/encoder indev;
 * recycling unbinds first so no indev ever holds a freed group (UAF-safe).
 */
#include "lvjb/lvjb_focus.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_events.h"

#include <stdio.h>
#include <string.h>

#define FOCUS_GROUP_CAP 16
typedef struct {
    int32_t id;            /* 0 = empty slot */
    lv_group_t *group;
    uint32_t members;      /* tracked member count */
    bool is_default;       /* currently bound to keypad/encoder indevs */
} focus_group_ent;
static focus_group_ent g_groups[FOCUS_GROUP_CAP];

#define FOCUS_NODE_CAP 256
typedef struct {
    uint32_t node_id;      /* 0 = empty slot */
    int32_t group_id;      /* 0 = not in a group */
} focus_node_ent;
static focus_node_ent g_nodes[FOCUS_NODE_CAP];

static focus_group_ent *group_slot(int32_t id, bool alloc)
{
    focus_group_ent *free_slot = NULL;
    for (int i = 0; i < FOCUS_GROUP_CAP; i++) {
        if (g_groups[i].id == id) return &g_groups[i];
        if (!free_slot && !g_groups[i].id) free_slot = &g_groups[i];
    }
    if (alloc && free_slot) {
        memset(free_slot, 0, sizeof *free_slot);
        free_slot->id = id;
        free_slot->group = lv_group_create();
        return free_slot;
    }
    return NULL;
}

static focus_node_ent *node_slot(uint32_t node_id, bool alloc)
{
    focus_node_ent *free_slot = NULL;
    for (int i = 0; i < FOCUS_NODE_CAP; i++) {
        if (g_nodes[i].node_id == node_id) return &g_nodes[i];
        if (!free_slot && !g_nodes[i].node_id) free_slot = &g_nodes[i];
    }
    if (alloc && free_slot) {
        free_slot->node_id = node_id;
        free_slot->group_id = 0;
        return free_slot;
    }
    return NULL;
}

/* Bind/unbind a group to every keypad + encoder indev (pointer indevs are
 * left alone — they do not use groups). */
static void bind_indevs(lv_group_t *group)
{
    for (lv_indev_t *indev = lv_indev_get_next(NULL); indev;
         indev = lv_indev_get_next(indev)) {
        lv_indev_type_t t = lv_indev_get_type(indev);
        if (t == LV_INDEV_TYPE_KEYPAD || t == LV_INDEV_TYPE_ENCODER)
            lv_indev_set_group(indev, group);
    }
}

static void unbind_indevs(lv_group_t *group)
{
    for (lv_indev_t *indev = lv_indev_get_next(NULL); indev;
         indev = lv_indev_get_next(indev)) {
        if (lv_indev_get_group(indev) == group)
            lv_indev_set_group(indev, NULL);
    }
}

static void recycle_group(focus_group_ent *g)
{
    if (!g || !g->id) return;
    unbind_indevs(g->group);          /* no indev may hold a freed group */
    if (g->group) lv_group_delete(g->group);
    memset(g, 0, sizeof *g);
}

/* Remove obj from group gid, decrement, recycle if empty, clear node slot. */
static void leave_group(uint32_t node_id, lv_obj_t *obj, int32_t gid)
{
    focus_group_ent *g = group_slot(gid, false);
    if (obj) lv_group_remove_obj(obj);
    if (g) {
        if (g->members > 0) g->members--;
        if (g->members == 0) recycle_group(g);
    }
    focus_node_ent *ns = node_slot(node_id, false);
    if (ns) ns->group_id = 0;
}

static void focus_group_set(lv_obj_t *obj, uint32_t node_id, int32_t group_id)
{
    focus_node_ent *ns = node_slot(node_id, false);
    int32_t cur = ns ? ns->group_id : 0;
    if (group_id > 0) {
        if (cur == group_id) return;                 /* already a member */
        if (cur > 0) leave_group(node_id, obj, cur); /* move between groups */
        focus_group_ent *g = group_slot(group_id, true);
        if (!g || !g->group) {
            fprintf(stderr, "lvjb: focus group %d alloc failed\n", group_id);
            return;
        }
        lv_group_add_obj(g->group, obj);
        g->members++;
        focus_node_ent *n = node_slot(node_id, true);
        if (n) n->group_id = group_id;
    } else if (cur > 0) {
        leave_group(node_id, obj, cur);              /* 0 = leave */
    }
}

static void focus_default_set(uint32_t node_id, int32_t val)
{
    focus_node_ent *ns = node_slot(node_id, false);
    if (!ns || ns->group_id <= 0) return;
    focus_group_ent *g = group_slot(ns->group_id, false);
    if (!g || !g->group) return;
    if (val == 1) {
        bind_indevs(g->group);
        lv_group_set_default(g->group);
        g->is_default = true;
    } else {
        unbind_indevs(g->group);
        g->is_default = false;
    }
}

void lvjb_focus_apply(lv_obj_t *obj, uint32_t node_id, uint16_t prop, int32_t val)
{
    if (!obj) return;
    switch (prop) {
    case LVJB_PROP_FOCUS_GROUP:   focus_group_set(obj, node_id, val); break;
    case LVJB_PROP_FOCUS_DEFAULT: focus_default_set(node_id, val); break;
    case LVJB_PROP_FOCUS_REQUEST: (void)val; lv_group_focus_obj(obj); lvjb_events_note_key_target(obj); break;
    default: break;
    }
}

void lvjb_focus_forget(uint32_t node_id, lv_obj_t *obj)
{
    focus_node_ent *ns = node_slot(node_id, false);
    if (!ns) return;
    if (ns->group_id > 0)
        leave_group(node_id, obj, ns->group_id);
    ns->node_id = 0;
    ns->group_id = 0;
}

void lvjb_focus_reset(void)
{
    for (int i = 0; i < FOCUS_GROUP_CAP; i++)
        if (g_groups[i].id) recycle_group(&g_groups[i]);
    memset(g_nodes, 0, sizeof g_nodes);
}

uint32_t lvjb_focus_group_count(void)
{
    uint32_t n = 0;
    for (int i = 0; i < FOCUS_GROUP_CAP; i++) if (g_groups[i].id) n++;
    return n;
}

uint32_t lvjb_focus_member_count(void)
{
    uint32_t n = 0;
    for (int i = 0; i < FOCUS_NODE_CAP; i++)
        if (g_nodes[i].node_id && g_nodes[i].group_id > 0) n++;
    return n;
}

lv_group_t *lvjb_focus_group_get(int32_t group_id)
{
    focus_group_ent *g = group_slot(group_id, false);
    return (g && g->id == group_id) ? g->group : NULL;
}
