/**
 * @file test_focus.c
 * @brief Phase 3 (A3b): declarative lv_group lifecycle over the wire.
 *        Lazy create / auto-recycle, move between groups, node-delete UAF
 *        safety, FOCUS_DEFAULT indev binding, FOCUS_REQUEST + FOCUSED /
 *        DEFOCUSED event records. Public-API only.
 */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_port.h"
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_focus.h"

#include <stdio.h>
#include <string.h>

static int g_fail;
#define CHECK(cond) do { \
    if (!(cond)) { printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); g_fail++; } \
} while (0)

/* --- wire builders (header 16B; CREATE 15B; UPDATE 14B/1-prop; DELETE 5B) -- */

static void hdr(uint8_t *b, uint16_t nops)
{
    memset(b, 0, 16);
    b[0] = 'L'; b[1] = 'J'; b[2] = 'B'; b[3] = '1'; b[4] = 1;
    b[6] = (uint8_t)(nops & 0xFF); b[7] = (uint8_t)(nops >> 8);
}
static uint32_t wr32(uint8_t *b, uint32_t off, uint32_t v)
{
    b[off] = v & 0xFF; b[off + 1] = (v >> 8) & 0xFF;
    b[off + 2] = (v >> 16) & 0xFF; b[off + 3] = (v >> 24) & 0xFF;
    return off + 4;
}
static uint32_t create_op(uint8_t *b, uint32_t off, uint32_t id, uint16_t type,
                          uint32_t mask)
{
    b[off] = LVJB_OP_CREATE;
    off = wr32(b, off + 1, id);
    off = wr32(b, off, LVJB_PARENT_SCREEN);
    b[off] = type & 0xFF; b[off + 1] = type >> 8; off += 2;
    off = wr32(b, off, mask);
    return off;
}
static uint32_t update_i32(uint8_t *b, uint32_t off, uint32_t id, uint16_t prop,
                           int32_t val)
{
    b[off] = LVJB_OP_UPDATE;
    off = wr32(b, off + 1, id);
    b[off] = 1; b[off + 1] = 0; off += 2;          /* prop_count = 1 */
    b[off] = prop & 0xFF; b[off + 1] = prop >> 8; off += 2;
    b[off] = LVJB_VT_I32; off += 1;
    off = wr32(b, off, (uint32_t)val);
    return off;
}
static uint32_t delete_op(uint8_t *b, uint32_t off, uint32_t id)
{
    b[off] = LVJB_OP_DELETE;
    return wr32(b, off + 1, id);
}

static void setup(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "focus"};
    CHECK(port->init(&cfg) == 0);
}
static void teardown(void)
{
    lvjb_focus_reset();
    lvjb_core_deinit();
    lvjb_port_get()->deinit();
}

/* lazy create on first join; recycle when the last member leaves */
static void test_lazy_create_and_recycle(void)
{
    setup();
    uint8_t b[256];
    hdr(b, 2);
    uint32_t o = create_op(b, 16, 10, LVJB_WIDGET_BUTTON, 0);
    o = create_op(b, o, 11, LVJB_WIDGET_BUTTON, 0);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_focus_group_count() == 0);

    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_GROUP, 5);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_focus_group_count() == 1);
    CHECK(lvjb_focus_group_get(5) != NULL);
    CHECK(lvjb_focus_member_count() == 1);

    hdr(b, 1); o = update_i32(b, 16, 11, LVJB_PROP_FOCUS_GROUP, 5);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_focus_group_count() == 1);          /* same group reused */
    CHECK(lvjb_focus_member_count() == 2);
    CHECK(lv_group_get_obj_count(lvjb_focus_group_get(5)) == 2);

    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_GROUP, 0);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_focus_member_count() == 1);
    CHECK(lvjb_focus_group_count() == 1);          /* still one member */

    hdr(b, 1); o = update_i32(b, 16, 11, LVJB_PROP_FOCUS_GROUP, 0);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_focus_member_count() == 0);
    CHECK(lvjb_focus_group_count() == 0);          /* last left -> recycled */
    CHECK(lvjb_focus_group_get(5) == NULL);
    teardown();
}

/* moving a node between groups recycles the emptied source group */
static void test_move_between_groups(void)
{
    setup();
    uint8_t b[256];
    hdr(b, 2);
    uint32_t o = create_op(b, 16, 10, LVJB_WIDGET_BUTTON, 0);
    o = create_op(b, o, 11, LVJB_WIDGET_BUTTON, 0);
    CHECK(lvjb_apply_batch(b, o) == 0);

    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_GROUP, 1);
    CHECK(lvjb_apply_batch(b, o) == 0);
    hdr(b, 1); o = update_i32(b, 16, 11, LVJB_PROP_FOCUS_GROUP, 2);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_focus_group_count() == 2);

    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_GROUP, 2);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_focus_group_get(1) == NULL);        /* source emptied */
    CHECK(lvjb_focus_group_get(2) != NULL);
    CHECK(lvjb_focus_group_count() == 1);
    CHECK(lvjb_focus_member_count() == 2);
    CHECK(lv_group_get_obj_count(lvjb_focus_group_get(2)) == 2);
    teardown();
}

/* deleting a node recycles its group and unbinds indevs (no UAF) */
static void test_delete_uaf_and_default_binding(void)
{
    setup();
    /* a keypad indev to bind the default group to */
    lv_indev_t *kbd = lv_indev_create();
    lv_indev_set_type(kbd, LV_INDEV_TYPE_KEYPAD);

    uint8_t b[256];
    hdr(b, 1);
    uint32_t o = create_op(b, 16, 10, LVJB_WIDGET_BUTTON, 0);
    CHECK(lvjb_apply_batch(b, o) == 0);
    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_GROUP, 7);
    CHECK(lvjb_apply_batch(b, o) == 0);
    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_DEFAULT, 1);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lv_indev_get_group(kbd) == lvjb_focus_group_get(7));  /* bound */
    CHECK(lv_group_get_default() == lvjb_focus_group_get(7));

    hdr(b, 1); o = delete_op(b, 16, 10);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lvjb_registry_get(10) == NULL);
    CHECK(lvjb_focus_group_count() == 0);          /* recycled on delete */
    CHECK(lvjb_focus_member_count() == 0);
    CHECK(lvjb_focus_group_get(7) == NULL);
    CHECK(lv_indev_get_group(kbd) == NULL);        /* unbound: no dangling */

    lv_indev_delete(kbd);
    teardown();
}

/* FOCUS_REQUEST focuses an object; FOCUSED / DEFOCUSED records flow back */
static void test_focus_request_records(void)
{
    setup();
    uint8_t b[256];
    uint32_t mask = LVJB_EV_FOCUSED | LVJB_EV_DEFOCUSED;
    hdr(b, 2);
    uint32_t o = create_op(b, 16, 10, LVJB_WIDGET_BUTTON, mask);
    o = create_op(b, o, 11, LVJB_WIDGET_BUTTON, mask);
    CHECK(lvjb_apply_batch(b, o) == 0);
    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_GROUP, 3);
    CHECK(lvjb_apply_batch(b, o) == 0);
    hdr(b, 1); o = update_i32(b, 16, 11, LVJB_PROP_FOCUS_GROUP, 3);
    CHECK(lvjb_apply_batch(b, o) == 0);

    uint8_t out[LVJB_EVENT_SIZE];
    /* lv_group_add_obj auto-focuses the first member (FOCUSED 10 already
     * emitted during grouping); drain everything before requesting. */
    while (lvjb_bridge_poll_events(out, 1) > 0) {}

    /* request 11: DEFOCUSED(10) + FOCUSED(11) */
    hdr(b, 1); o = update_i32(b, 16, 11, LVJB_PROP_FOCUS_REQUEST, 1);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lv_group_get_focused(lvjb_focus_group_get(3)) == lvjb_registry_get(11));
    int def10 = 0, foc11 = 0;
    for (int i = 0; i < 4; i++) {
        if (lvjb_bridge_poll_events(out, 1) != 1) break;
        uint32_t nid = out[4] | out[5] << 8 | out[6] << 16 | (uint32_t)out[7] << 24;
        uint16_t code = out[2] | out[3] << 8;
        CHECK(out[0] == LVJB_REC_INPUT);
        if (code == LV_EVENT_DEFOCUSED && nid == 10) def10 = 1;
        if (code == LV_EVENT_FOCUSED && nid == 11) foc11 = 1;
    }
    CHECK(def10);
    CHECK(foc11);

    /* request 10 again: DEFOCUSED(11) + FOCUSED(10) */
    hdr(b, 1); o = update_i32(b, 16, 10, LVJB_PROP_FOCUS_REQUEST, 2);
    CHECK(lvjb_apply_batch(b, o) == 0);
    CHECK(lv_group_get_focused(lvjb_focus_group_get(3)) == lvjb_registry_get(10));
    int def11 = 0, foc10 = 0;
    for (int i = 0; i < 4; i++) {
        if (lvjb_bridge_poll_events(out, 1) != 1) break;
        uint32_t nid = out[4] | out[5] << 8 | out[6] << 16 | (uint32_t)out[7] << 24;
        uint16_t code = out[2] | out[3] << 8;
        if (code == LV_EVENT_DEFOCUSED && nid == 11) def11 = 1;
        if (code == LV_EVENT_FOCUSED && nid == 10) foc10 = 1;
    }
    CHECK(def11);
    CHECK(foc10);
    teardown();
}

int main(void)
{
    test_lazy_create_and_recycle();
    test_move_between_groups();
    test_delete_uaf_and_default_binding();
    test_focus_request_records();
    if (g_fail) { printf("test_focus: %d FAILURES\n", g_fail); return 1; }
    printf("test_focus: ALL OK\n");
    return 0;
}
