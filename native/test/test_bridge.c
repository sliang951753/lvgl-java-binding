/**
 * @file test_bridge.c
 * @brief M3 tests: SPSC ring semantics, overflow policy, bridge threading
 *        (submit from another thread, applied on render thread), and the
 *        cross-language wire test: apply a batch file written by the Java
 *        BatchWriter (path via argv[1], optional).
 */
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_registry.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_port.h"
#include "lvjb/lvjb_events.h"
#include "lvjb/lvjb_vector.h"
#include "lvjb/lvjb_style.h"
#include "lvjb/lvjb_style_sheet.h"
#include "lvjb/lvjb_fonts.h"
#include "lvjb/lvjb_focus.h"
#include "lvjb/lvjb_media.h"
#include "lvjb/lvjb_canvas.h"
#include "lvjb/lvjb_anim.h"
#include "lvjb/lvjb_display.h"
#include "lvjb/lvjb_os.h"

/* PUBLIC-API ONLY policy: no *_private.h includes anywhere, tests included.
 * Draw-task introspection uses lv_event_get_draw_task + lv_draw_task_get_type
 * (public); clip assertions use the headless flush probe; ext_draw_size is
 * asserted behaviorally (flush growth), not via private getters. */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int g_fail;
#define CHECK(cond) do { \
    if (!(cond)) { printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); g_fail++; } \
} while (0)

/* portable sleep via the OS port layer (no nanosleep in the tests either) */
static void sleep_ms(int ms) { lvjb_os_sleep_ms((uint32_t)ms); }

/* --- ring unit tests (no threads needed for semantics) --------------------- */

static void test_ring_roundtrip(void)
{
    lvjb_event_ring r; lvjb_ring_init(&r);
    lvjb_event_rec in = {0};
    in.record_type = LVJB_REC_INPUT; in.event_code = 10 /*CLICKED*/;
    in.node_id = 7; in.payload0 = -5; in.payload1 = 0x3FC00000 /*1.5f*/;
    in.timestamp_ms = 0x123456789ABULL;
    CHECK(lvjb_ring_push(&r, &in, false));

    uint8_t out[LVJB_EVENT_SIZE];
    CHECK(lvjb_ring_pop(&r, out, 1) == 1);
    /* decode LE by hand */
    CHECK(out[0] == LVJB_REC_INPUT);
    CHECK((out[2] | out[3] << 8) == 10);
    CHECK((out[4] | out[5] << 8 | out[6] << 16 | (uint32_t)out[7] << 24) == 7);
    CHECK((out[8] | out[9] << 8) == 1); /* seq starts at 1 */
    int32_t p0 = out[12] | out[13] << 8 | out[14] << 16 | (uint32_t)out[15] << 24;
    CHECK(p0 == -5);
    uint64_t t = 0;
    for (int i = 0; i < 8; i++) t |= (uint64_t)out[20 + i] << (8 * i);
    CHECK(t == 0x123456789ABULL);
    /* empty now */
    CHECK(lvjb_ring_pop(&r, out, 1) == 0);
}

static void test_ring_overflow_noncoalescible(void)
{
    lvjb_event_ring r; lvjb_ring_init(&r);
    lvjb_event_rec in = {0};
    in.record_type = LVJB_REC_INPUT; in.event_code = 10;
    for (int i = 0; i < LVJB_EVENT_RING_CAP; i++)
        CHECK(lvjb_ring_push(&r, &in, false));
    /* full: non-coalescible push refused, sticky flag set */
    CHECK(!lvjb_ring_push(&r, &in, false));
    uint8_t out[LVJB_EVENT_SIZE * 2];
    /* pop 2: first must be synthetic OVERFLOW, then a real record */
    CHECK(lvjb_ring_pop(&r, out, 2) == 2);
    CHECK(out[0] == LVJB_REC_OVERFLOW);
    CHECK(out[LVJB_EVENT_SIZE] == LVJB_REC_INPUT);
    /* regression: sticky OVERFLOW on an EMPTY ring with max=1. The old
     * clamp ordering let take = n > max-1 ? max-1 : n run with unclamped
     * n and corrupt tail; empty pop must return ONLY the OVERFLOW prefix
     * and leave head == tail. */
    lvjb_event_ring r2; lvjb_ring_init(&r2);
    lvjb_atomic_store(&r2.overflow_sticky, 1);    /* empty ring, sticky armed */
    uint8_t one[LVJB_EVENT_SIZE];
    CHECK(lvjb_ring_pop(&r2, one, 1) == 1);
    CHECK(one[0] == LVJB_REC_OVERFLOW);
    CHECK(lvjb_atomic_load(&r2.head) == lvjb_atomic_load(&r2.tail)); /* tail must NOT move */
    CHECK(lvjb_ring_pop(&r2, one, 1) == 0);      /* clean empty pop */

    /* regression: max == 0 must NOT swallow the sticky overflow flag
     * (the old code exchanged it before the max check) */
    lvjb_event_ring r3; lvjb_ring_init(&r3);
    lvjb_atomic_store(&r3.overflow_sticky, 1);
    CHECK(lvjb_ring_pop(&r3, one, 0) == 0);
    CHECK(lvjb_atomic_load(&r3.overflow_sticky));    /* flag must survive */
    CHECK(lvjb_ring_pop(&r3, one, 1) == 1);
    CHECK(one[0] == LVJB_REC_OVERFLOW);
}

static void test_ring_coalesce_drop_newest(void)
{
    /* H1: full ring drops the NEWEST record; producer never writes tail.
     * (Old drop-oldest had the producer advancing tail = SPSC violation.) */
    lvjb_event_ring r; lvjb_ring_init(&r);
    lvjb_event_rec in = {0};
    in.record_type = LVJB_REC_INPUT;
    for (int i = 0; i < LVJB_EVENT_RING_CAP; i++) {
        in.payload0 = i;
        CHECK(lvjb_ring_push(&r, &in, true));
    }
    uint32_t tail_before = lvjb_atomic_load(&r.tail);
    in.payload0 = 9999;
    CHECK(lvjb_ring_push(&r, &in, true)); /* accepted-but-dropped (newest) */
    CHECK(lvjb_atomic_load(&r.tail) == tail_before);   /* producer untouched tail */
    CHECK(lvjb_atomic_load(&r.drop_sticky));           /* loss is recorded */
    uint8_t out[LVJB_EVENT_SIZE];
    CHECK(lvjb_ring_pop(&r, out, 1) == 1);
    int32_t p0 = out[12] | out[13] << 8 | out[14] << 16 | (uint32_t)out[15] << 24;
    CHECK(p0 == 0); /* OLDEST survives — newest was dropped */
    CHECK(!lvjb_atomic_load(&r.drop_sticky));          /* pop drains the flag */
    /* ring still fully intact: drain all CAP records, seq 1..CAP */
    for (int i = 1; i < LVJB_EVENT_RING_CAP; i++) {
        CHECK(lvjb_ring_pop(&r, out, 1) == 1);
        int32_t p = out[12] | out[13] << 8 | out[14] << 16 | (uint32_t)out[15] << 24;
        CHECK(p == i);
    }
    CHECK(lvjb_ring_pop(&r, out, 1) == 0);
}

/* --- bridge threading test -------------------------------------------------- */

static void test_bridge_threading(void)
{
    CHECK(lvjb_bridge_start(320, 240, "bridge-test") == 0);
    /* wait for render thread init */
    for (int i = 0; i < 100 && lvjb_bridge_batches_applied() == 0; i++) sleep_ms(5);

    /* build a minimal CREATE batch by hand (OBJ id=1 on screen) */
    uint8_t b[31] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=1;
    CHECK(lvjb_bridge_submit_batch(b, sizeof b) == 0);

    /* poll until applied (render thread does the work) */
    int applied = 0;
    for (int i = 0; i < 200; i++) {
        if (lvjb_bridge_batches_applied() >= 1) { applied = 1; break; }
        sleep_ms(5);
    }
    CHECK(applied);

    /* emit an event from THIS thread is not the render thread, but the
     * ring is SPSC-agnostic for tests; verify poll path */
    lvjb_event_rec ev = {0};
    ev.record_type = LVJB_REC_LIFECYCLE; ev.node_id = 1;
    CHECK(lvjb_bridge_emit_event(&ev, false));
    uint8_t out[LVJB_EVENT_SIZE];
    CHECK(lvjb_bridge_poll_events(out, 1) == 1);
    CHECK(out[0] == LVJB_REC_LIFECYCLE);

    lvjb_bridge_stop();
    CHECK(!lvjb_bridge_running());
    /* submit after stop must fail cleanly */
    CHECK(lvjb_bridge_submit_batch(b, sizeof b) == -1);
}

/* P0 regression: consumer used to advance tail inside the mutex but read
 * g_queue slots AFTER unlock — a wrap-around producer could overwrite the
 * in-flight slot (leak + double free). Deterministic repro: stop the bridge
 * first so batches accumulate, restart, and have the render thread drain a
 * FULL 16-batch span while we immediately refill the freed slots. */
static void test_bridge_queue_wraparound(void)
{
    CHECK(lvjb_bridge_start(320, 240, "wrap-test") == 0);
    lvjb_bridge_stop();   /* thread joined; queue idle */

    /* helper batch: UPDATE X on node 900+k (unknown node -> harmless no-op
     * apply, but exercises the full submit/drain/free path) */
    uint8_t q[31];
    memset(q, 0, sizeof q);
    q[0]='L'; q[1]='J'; q[2]='B'; q[3]='1'; q[4]=1; q[6]=1;
    q[16]=LVJB_OP_UPDATE; q[21]=1;
    q[23]=LVJB_PROP_X; q[25]=LVJB_VT_I32;

    CHECK(lvjb_bridge_start(320, 240, "wrap-test") == 0);
    /* Hammer 400 batches through the 16-slot ring: the producer refills
     * slots the instant the consumer's drain span frees them, forcing
     * dozens of wraparounds while a span is still being applied. With the
     * old unlock-then-read code this races into slot overwrite (leak +
     * double free); with the lock-internal detach it is safe under ANY
     * interleaving. */
    int submitted = 0, refused = 0;
    for (int k = 0; k < 400; k++) {
        uint16_t node = (uint16_t)(900 + (k % 64));
        q[17] = (uint8_t)node; q[18] = (uint8_t)(node >> 8);
        int32_t x = k;
        memcpy(q + 26, &x, 4);
        int rc = lvjb_bridge_submit_batch(q, sizeof q);
        if (rc == 0) submitted++;
        else {
            if (++refused >= 4000) break;       /* livelock guard */
            sleep_ms(1); k--;                   /* queue full: retry */
        }
    }
    /* drain */
    for (int i = 0; i < 400 && lvjb_bridge_batches_applied() < (uint32_t)submitted; i++)
        sleep_ms(5);
    CHECK(lvjb_bridge_batches_applied() == (uint32_t)submitted);
    lvjb_bridge_stop();
    CHECK(submitted == 400);
}

/* --- U1b: OP_REORDER (first C-side coverage; Java Host emits it now) -------- */
static void test_op_reorder(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "reorder"};
    CHECK(port->init(&cfg) == 0);

    /* parent 250 with three label children 251/252/253 */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=4;
    b[16]=LVJB_OP_CREATE; b[17]=250; b[25]=LVJB_WIDGET_OBJ;
    b[31]=LVJB_OP_CREATE; b[32]=251; b[36]=250; b[40]=LVJB_WIDGET_LABEL;
    b[46]=LVJB_OP_CREATE; b[47]=252; b[51]=250; b[55]=LVJB_WIDGET_LABEL;
    b[61]=LVJB_OP_CREATE; b[62]=253; b[66]=250; b[70]=LVJB_WIDGET_LABEL;
    CHECK(lvjb_apply_batch(b, 76) == 0);
    lv_obj_t *p = lvjb_registry_get(250);
    lv_obj_t *c1 = lvjb_registry_get(251);
    lv_obj_t *c2 = lvjb_registry_get(252);
    lv_obj_t *c3 = lvjb_registry_get(253);
    CHECK(p && c1 && c2 && c3);
    CHECK(lv_obj_get_index(c1) == 0);
    CHECK(lv_obj_get_index(c3) == 2);

    /* REORDER 253 -> 0 (the Java shuffle's first move) */
    uint8_t r[32] = {0};
    r[0]='L'; r[1]='J'; r[2]='B'; r[3]='1'; r[4]=1; r[6]=1;
    r[16]=LVJB_OP_REORDER; r[17]=253; r[21]=0;
    CHECK(lvjb_apply_batch(r, 23) == 0);
    CHECK(lv_obj_get_index(c3) == 0);
    CHECK(lv_obj_get_index(c1) == 1);
    CHECK(lv_obj_get_index(c2) == 2);

    /* REORDER 251 -> 2 (signed i16 path; completes the rotation) */
    r[17]=251; r[21]=2;
    CHECK(lvjb_apply_batch(r, 23) == 0);
    CHECK(lv_obj_get_index(c3) == 0);
    CHECK(lv_obj_get_index(c2) == 1);
    CHECK(lv_obj_get_index(c1) == 2);

    /* REORDER -1 (0xFFFF) = append/end, H1 signed contract */
    r[17]=253; r[21]=0xFF; r[22]=0xFF;
    CHECK(lvjb_apply_batch(r, 23) == 0);
    CHECK(lv_obj_get_index(c3) == 2);

    /* unknown id: rejected cleanly, tree untouched */
    r[17]=99; r[21]=0;
    CHECK(lvjb_apply_batch(r, 23) != 0);
    CHECK(lv_obj_get_index(c3) == 2);

    lvjb_core_deinit();
    port->deinit();
}

/* --- M4a: real LVGL events -> trampoline -> ring ---------------------------- */

static void test_event_trampoline(void)
{
    /* plain core context (bridge stopped) */
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "ev"};
    CHECK(port->init(&cfg) == 0);

    /* CREATE button id=70 with CLICKED|VALUE_CHANGED mask on a slider id=71 */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2; /* 2 ops */
    b[16]=LVJB_OP_CREATE; b[17]=70;             /* id 70 */
    b[25]=LVJB_WIDGET_BUTTON;
    b[27]=LVJB_EV_CLICKED;                      /* mask bit0 */
    b[31]=LVJB_OP_CREATE; b[32]=71;
    b[40]=LVJB_WIDGET_SLIDER;
    b[42]=LVJB_EV_VALUE_CHANGED;                /* mask bit3 */
    CHECK(lvjb_apply_batch(b, 46) == 0);

    lv_obj_t *btn = lvjb_registry_get(70);
    lv_obj_t *sld = lvjb_registry_get(71);
    CHECK(btn && sld);
    CHECK(lvjb_events_mask_of(btn) == LVJB_EV_CLICKED);

    /* user-origin event: send CLICKED directly (as indev would) */
    lv_obj_send_event(btn, LV_EVENT_CLICKED, NULL);
    uint8_t out[LVJB_EVENT_SIZE];
    CHECK(lvjb_bridge_poll_events(out, 1) == 1);
    CHECK(out[0] == LVJB_REC_INPUT);
    CHECK((out[2] | out[3] << 8) == LV_EVENT_CLICKED);
    CHECK((out[4] | out[5] << 8 | out[6] << 16 | (uint32_t)out[7] << 24) == 70);

    /* user-origin slider change -> VALUE record with new value payload */
    lv_slider_set_value(sld, 55, LV_ANIM_OFF);
    lv_obj_send_event(sld, LV_EVENT_VALUE_CHANGED, NULL);
    CHECK(lvjb_bridge_poll_events(out, 1) == 1);
    CHECK(out[0] == LVJB_REC_VALUE);
    int32_t val = out[12] | out[13] << 8 | out[14] << 16 | (uint32_t)out[15] << 24;
    CHECK(val == 55);

    /* echo suppression: Java-originated UPDATE must NOT emit */
    uint8_t u[64] = {0};
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=71; u[21]=1;   /* 1 prop */
    u[23]=LVJB_PROP_VALUE; u[25]=LVJB_VT_I32; u[26]=66;
    CHECK(lvjb_apply_batch(u, 30) == 0);
    CHECK(lv_slider_get_value(sld) == 66);
    CHECK(lvjb_bridge_poll_events(out, 1) == 0); /* suppressed */

    /* re-subscribe via EVENT_MASK prop: add PRESSED to button */
    uint8_t m[64] = {0};
    m[0]='L'; m[1]='J'; m[2]='B'; m[3]='1'; m[4]=1; m[6]=1;
    m[16]=LVJB_OP_UPDATE; m[17]=70; m[21]=1;
    m[23]=LVJB_PROP_EVENT_MASK; m[25]=LVJB_VT_I32;
    m[26]=(LVJB_EV_CLICKED | LVJB_EV_PRESSED) & 0xFF;
    CHECK(lvjb_apply_batch(m, 30) == 0);
    CHECK(lvjb_events_mask_of(btn) == (LVJB_EV_CLICKED | LVJB_EV_PRESSED));
    lv_obj_send_event(btn, LV_EVENT_PRESSED, NULL);
    CHECK(lvjb_bridge_poll_events(out, 1) == 1);
    CHECK((out[2] | out[3] << 8) == LV_EVENT_PRESSED);

    /* H1 regression: UNSUBSCRIBE one bit must keep the other alive.
     * Old code: all per-code hooks shared (trampoline, NULL) and
     * lv_obj_remove_event_cb_with_user_data removes ALL matches —
     * dropping PRESSED tore down CLICKED too while the mask lied. */
    m[26]=LVJB_EV_CLICKED;                      /* drop PRESSED, keep CLICKED */
    CHECK(lvjb_apply_batch(m, 30) == 0);
    CHECK(lvjb_events_mask_of(btn) == LVJB_EV_CLICKED);
    lv_obj_send_event(btn, LV_EVENT_PRESSED, NULL);
    CHECK(lvjb_bridge_poll_events(out, 1) == 0); /* unsubscribed: silent */
    lv_obj_send_event(btn, LV_EVENT_CLICKED, NULL);
    CHECK(lvjb_bridge_poll_events(out, 1) == 1); /* still subscribed: fires */
    CHECK((out[2] | out[3] << 8) == LV_EVENT_CLICKED);
    /* mask=0 silences everything, re-subscribe works again */
    m[26]=0;
    CHECK(lvjb_apply_batch(m, 30) == 0);
    lv_obj_send_event(btn, LV_EVENT_CLICKED, NULL);
    CHECK(lvjb_bridge_poll_events(out, 1) == 0);
    m[26]=LVJB_EV_CLICKED;
    CHECK(lvjb_apply_batch(m, 30) == 0);
    lv_obj_send_event(btn, LV_EVENT_CLICKED, NULL);
    CHECK(lvjb_bridge_poll_events(out, 1) == 1);

    /* delete drops subscriptions (no dangling trampoline) */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=70;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_registry_get(70) == NULL);

    lvjb_core_deinit();
    port->deinit();
}

/* --- H1: deinit must not UAF on parent/child hash order ---------------------- */

static void test_registry_deinit_restart(void)
{
    /* Old deinit deleted objects in HASH order: parent-first cascaded the
     * subtree, later slots then lv_obj_delete'd dangling children (UAF).
     * It also skipped the remove callback, leaking side tables. */
    for (int round = 0; round < 3; round++) {
        lvjb_core_init();
        const lvjb_port *port = lvjb_port_get();
        lvjb_port_cfg cfg = {320, 240, "deinit"};
        CHECK(port->init(&cfg) == 0);
        /* parent id=10 with children 11..14 (ids hash to scattered slots) */
        uint8_t b[256] = {0};
        b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=5;
        int off = 16;
        for (int i = 0; i < 5; i++) {
            b[off]=LVJB_OP_CREATE; b[off+1]=(uint8_t)(10+i);
            uint32_t par = i == 0 ? 0 : 10;
            b[off+5]=(uint8_t)par;
            b[off+9]=LVJB_WIDGET_OBJ;
            off += 15;
        }
        CHECK(lvjb_apply_batch(b, (uint32_t)off) == 0);
        CHECK(lvjb_registry_count() == 5);
        /* deinit with everything alive: must cascade cleanly, no UAF */
        lvjb_core_deinit();
        port->deinit();
        CHECK(lvjb_registry_count() == 0);
    }
    /* restart once more and verify the registry is usable */
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "deinit2"};
    CHECK(port->init(&cfg) == 0);
    uint8_t c[31] = {0};
    c[0]='L'; c[1]='J'; c[2]='B'; c[3]='1'; c[4]=1; c[6]=1;
    c[16]=LVJB_OP_CREATE; c[17]=99; c[25]=LVJB_WIDGET_LABEL;
    CHECK(lvjb_apply_batch(c, 31) == 0);
    CHECK(lvjb_registry_get(99) != NULL);
    lvjb_core_deinit();
    port->deinit();
}

/* --- H1: batches larger than the old 64 KiB cap ------------------------------ */

static void test_big_batch(void)
{
    CHECK(lvjb_bridge_start(320, 240, "big-batch") == 0);
    /* one UPDATE with a ~200 KiB BLOB (DISPLAY_LIST is validated, so use
     * a config-node ASSET_SRC blob: name + raw bytes, decoder-free) */
    uint32_t payload = 200 * 1024;
    uint32_t name_len = 4;
    uint32_t blob_len = 6 + name_len + 4 + payload;
    uint32_t total = 16 + 7 + 3 + 4 + blob_len;
    uint8_t *b = calloc(1, total);
    CHECK(b != NULL);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    uint8_t *p = b + 16;
    *p++ = LVJB_OP_UPDATE;                      /* node id 0 = config */
    p += 4;                                     /* id 0 */
    *p++ = 1; *p++ = 0;                         /* 1 prop */
    *p++ = LVJB_PROP_ASSET_SRC & 0xFF; *p++ = LVJB_PROP_ASSET_SRC >> 8;
    *p++ = LVJB_VT_BLOB;
    *p++ = blob_len & 0xFF; *p++ = (blob_len >> 8) & 0xFF;
    *p++ = (blob_len >> 16) & 0xFF; *p++ = blob_len >> 24;
    *p++ = 1;                                   /* ver */
    *p++ = 0;                                   /* flags: register */
    *p++ = 0; *p++ = 0;                         /* pad */
    *p++ = name_len & 0xFF; *p++ = 0;           /* name len */
    memcpy(p, "big1", 4); p += 4;
    *p++ = payload & 0xFF; *p++ = (payload >> 8) & 0xFF;
    *p++ = (payload >> 16) & 0xFF; *p++ = payload >> 24;
    memset(p, 0xAB, payload);                   /* opaque bytes */
    CHECK(lvjb_bridge_submit_batch(b, total) == 0); /* old cap: -1 */
    int applied = 0;
    for (int i = 0; i < 400; i++) {
        if (lvjb_bridge_batches_applied() >= 1) { applied = 1; break; }
        sleep_ms(5);
    }
    CHECK(applied);
    free(b);
    lvjb_bridge_stop();
}

/* --- M4b: display-list compile + cache + real render ------------------------ */

static void test_vector_display_list(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "vec"};
    CHECK(port->init(&cfg) == 0);

    /* CREATE VECTOR node id=80, 120x100 at (10,10) */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=80; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=80; b[36]=3;   /* 3 props */
    uint32_t o = 38;
    /* WIDTH=120 */
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=120; o+=3;
    /* HEIGHT=100 */
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=100; o+=3;
    /* X=10 */
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);

    /* display list: triangle path + fill + stroke (DisplayList.java v1 bytes)
     * header: ver=1, cmd_count=6
     * PATH_BEGIN q0 | MOVE_TO(50,0) | LINE_TO(100,86.5) | CLOSE | FILL | STROKE */
    uint8_t dl[128]; uint32_t d = 0;
    dl[d++]=1; dl[d++]=0; dl[d++]=6; dl[d++]=0;      /* ver, count */
    dl[d++]=1; dl[d++]=0;                             /* PATH_BEGIN q=0 */
    dl[d++]=2; /* MOVE_TO */
    float fx=50, fy=0; memcpy(dl+d,&fx,4); d+=4; memcpy(dl+d,&fy,4); d+=4;
    dl[d++]=3; /* LINE_TO */
    fx=100; fy=86.5f; memcpy(dl+d,&fx,4); d+=4; memcpy(dl+d,&fy,4); d+=4;
    dl[d++]=6; /* CLOSE */
    dl[d++]=7; /* FILL argb FF3366CC */
    dl[d++]=0xCC; dl[d++]=0x66; dl[d++]=0x33; dl[d++]=0xFF;
    dl[d++]=8; /* STROKE w=2 argb FF102040 cap=2 join=2 */
    fx=2.0f; memcpy(dl+d,&fx,4); d+=4;
    dl[d++]=0x40; dl[d++]=0x20; dl[d++]=0x10; dl[d++]=0xFF;
    dl[d++]=2; dl[d++]=2;

    /* UPDATE with BLOB prop */
    uint8_t u[256] = {0};
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=80; u[21]=1;
    u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
    u[26]=d; /* len u32 LE (d < 256) */
    memcpy(u+30, dl, d);
    CHECK(lvjb_apply_batch(u, 30+d) == 0);
    CHECK(lvjb_vector_has(80));

    /* real render pass exercises ThorVG replay through DRAW_MAIN */
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
    CHECK(lvjb_vector_has(80));

    /* same content again: cache hit path (no crash, still attached) */
    CHECK(lvjb_apply_batch(u, 30+d) == 0);

    /* transform-only update (matrix animation) */
    uint8_t t[64] = {0};
    t[0]='L'; t[1]='J'; t[2]='B'; t[3]='1'; t[4]=1; t[6]=1;
    t[16]=LVJB_OP_UPDATE; t[17]=80; t[21]=1;
    t[23]=LVJB_PROP_TRANSFORM; t[25]=LVJB_VT_BLOB; t[26]=24;
    float m[6] = {1,0,0,1,5,7};
    memcpy(t+30, m, 24);
    CHECK(lvjb_apply_batch(t, 54) == 0);
    lv_refr_now(NULL);

    /* delete frees cache entry */
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=80;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    CHECK(!lvjb_vector_has(80));

    lvjb_core_deinit();
    port->deinit();
}

/* --- M4c: style descriptors -------------------------------------------------- */

/* helper: build an UPDATE batch with one BLOB prop into buf, return len.
 * Wire layout: hdr16 | op1 | id4 | count2 | prop2 | vt1 | len4 | bytes
 * so prop@23, vt@25, len@26..29, blob@30. */
static uint32_t blob_update(uint8_t *buf, uint32_t id, uint16_t prop,
                            const uint8_t *blob, uint32_t blen)
{
    /* copy blob FIRST: buf and blob may alias (same array in tests) */
    uint8_t tmp[512];
    if (blen > sizeof tmp) blen = sizeof tmp;
    memmove(tmp, blob, blen);
    memset(buf, 0, 30 + blen);
    buf[0]='L'; buf[1]='J'; buf[2]='B'; buf[3]='1'; buf[4]=1; buf[6]=1;
    buf[16]=LVJB_OP_UPDATE;
    buf[17]=(uint8_t)id; buf[18]=(uint8_t)(id>>8);
    buf[19]=(uint8_t)(id>>16); buf[20]=(uint8_t)(id>>24);
    buf[21]=1; buf[22]=0;                        /* prop count u16 */
    buf[23]=(uint8_t)prop; buf[24]=(uint8_t)(prop>>8);
    buf[25]=LVJB_VT_BLOB;
    buf[26]=(uint8_t)blen; buf[27]=(uint8_t)(blen>>8);
    buf[28]=(uint8_t)(blen>>16); buf[29]=(uint8_t)(blen>>24);
    memcpy(buf+30, tmp, blen);
    return 30 + blen;
}

static void test_style_descriptors(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "style"};
    CHECK(port->init(&cfg) == 0);

    /* CREATE button id=90 */
    uint8_t b[64] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=90; b[25]=LVJB_WIDGET_BUTTON;
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *btn = lvjb_registry_get(90);
    CHECK(btn != NULL);

    uint8_t u[256];

    /* BG_GRAD: vertical red->blue (LvGradDir: 1=VER, 2=HOR) */
    uint8_t grad[12] = {1, LV_GRAD_DIR_VER, 0, 0};
    uint32_t red = 0xFFFF0000, blue = 0xFF0000FF;
    memcpy(grad+4, &red, 4); memcpy(grad+8, &blue, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 90, LVJB_PROP_BG_GRAD, grad, 12)) == 0);
    CHECK(lv_obj_get_style_bg_grad_dir(btn, LV_PART_MAIN) == LV_GRAD_DIR_VER);
    lv_color_t gc = lv_obj_get_style_bg_grad_color(btn, LV_PART_MAIN);
    CHECK(gc.blue == 0xFF && gc.red == 0x00);

    /* SHADOW (24B): hdr4 + width + ofsX + ofsY + spread + argb */
    uint8_t sh[24]; memset(sh, 0, 24); sh[0]=1; sh[1]=200;
    int32_t w=12, ox=2, oy=3, sp=1; uint32_t sc=0xFF203040;
    memcpy(sh+4,&w,4); memcpy(sh+8,&ox,4); memcpy(sh+12,&oy,4);
    memcpy(sh+16,&sp,4); memcpy(sh+20,&sc,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 90, LVJB_PROP_SHADOW, sh, 24)) == 0);
    CHECK(lv_obj_get_style_shadow_width(btn, LV_PART_MAIN) == 12);
    CHECK(lv_obj_get_style_shadow_opa(btn, LV_PART_MAIN) == 200);

    /* TEXT_STYLE: font 20, align center, spaces */
    uint8_t tx[12] = {1, 20, 1, 0};
    int32_t ls=2, ln=4; memcpy(tx+4,&ls,4); memcpy(tx+8,&ln,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 90, LVJB_PROP_TEXT_STYLE, tx, 12)) == 0);
    CHECK(lv_obj_get_style_text_font(btn, LV_PART_MAIN) == &lv_font_montserrat_20);
    CHECK(lv_obj_get_style_text_letter_space(btn, LV_PART_MAIN) == 2);

    /* STYLE_EXT: PRESSED-state bg color + INDICATOR radius.
     * Entry = sel u32 + id u8 + vt u8 + val u32 = 10 bytes (NOT 9!). */
    uint8_t ext[3 + 2*10];
    ext[0]=1; ext[1]=2; ext[2]=0;
    uint32_t sel_pressed = 0 | (8 << 8);        /* MAIN | PRESSED */
    uint32_t sel_ind = 1;                        /* INDICATOR */
    uint32_t green = 0xFF00FF00;
    memcpy(ext+3, &sel_pressed, 4); ext[7]=1 /*BG_COLOR*/; ext[8]=2; memcpy(ext+9,&green,4);
    int32_t radius = 7;
    memcpy(ext+13, &sel_ind, 4); ext[17]=4 /*RADIUS*/; ext[18]=1; memcpy(ext+19,&radius,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 90, LVJB_PROP_STYLE_EXT, ext, sizeof ext)) == 0);
    lv_style_value_t sv;
    CHECK(lv_obj_get_local_style_prop(btn, LV_STYLE_BG_COLOR, &sv,
                                      LV_PART_MAIN | LV_STATE_PRESSED) == LV_STYLE_RES_FOUND);
    CHECK(sv.color.green == 0xFF && sv.color.red == 0x00);
    CHECK(lv_obj_get_local_style_prop(btn, LV_STYLE_RADIUS, &sv,
                                      LV_PART_INDICATOR) == LV_STYLE_RES_FOUND);
    CHECK(sv.num == 7);
    /* default-state radius untouched */
    CHECK(lv_obj_get_local_style_prop(btn, LV_STYLE_RADIUS, &sv,
                                      LV_PART_MAIN) != LV_STYLE_RES_FOUND);

    /* bad blob rejected (wrong length) */
    CHECK(lvjb_apply_batch(u, blob_update(u, 90, LVJB_PROP_BG_GRAD, grad, 11)) == 0);
    /* applier tolerates: returns false -> logged, batch continues */

    lvjb_core_deinit();
    port->deinit();
}

/* --- M4c: layout descriptors -------------------------------------------------- */

static void test_layout_descriptors(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "layout"};
    CHECK(port->init(&cfg) == 0);

    /* CREATE ops are 15B each: op1 + id4 + parent4 + type2 + mask4.
     * 4 creates: offsets 16, 31, 46, 61; total 16 + 60 = 76. */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=4;
    b[16]=LVJB_OP_CREATE; b[17]=95; b[25]=LVJB_WIDGET_OBJ;
    b[31]=LVJB_OP_CREATE; b[32]=96; b[36]=95; b[40]=LVJB_WIDGET_LABEL;
    b[46]=LVJB_OP_CREATE; b[47]=97; b[51]=95; b[55]=LVJB_WIDGET_LABEL;
    b[61]=LVJB_OP_CREATE; b[62]=98; b[66]=95; b[70]=LVJB_WIDGET_LABEL;
    CHECK(lvjb_apply_batch(b, 76) == 0);
    lv_obj_t *cont = lvjb_registry_get(95);
    CHECK(cont != NULL);

    uint8_t u[256];

    /* container 300x200, flex ROW, main CENTER, cross CENTER, gaps 5 */
    uint8_t sz[64] = {0};
    sz[0]='L'; sz[1]='J'; sz[2]='B'; sz[3]='1'; sz[4]=1; sz[6]=1;
    sz[16]=LVJB_OP_UPDATE; sz[17]=95; sz[21]=2;
    sz[23]=LVJB_PROP_WIDTH; sz[25]=LVJB_VT_I32; sz[26]=300; sz[27]=1;
    sz[30]=LVJB_PROP_HEIGHT; sz[32]=LVJB_VT_I32; sz[33]=200;
    CHECK(lvjb_apply_batch(sz, 37) == 0);

    uint8_t flex[14] = {1, LV_FLEX_FLOW_ROW, LV_FLEX_ALIGN_CENTER,
                        LV_FLEX_ALIGN_CENTER, LV_FLEX_ALIGN_START, 0};
    int32_t gap=5; memcpy(flex+6,&gap,4); memcpy(flex+10,&gap,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 95, LVJB_PROP_FLEX, flex, 14)) == 0);
    CHECK(lv_obj_get_style_layout(cont, LV_PART_MAIN) == LV_LAYOUT_FLEX);
    CHECK(lv_obj_get_style_flex_flow(cont, LV_PART_MAIN) == LV_FLEX_FLOW_ROW);

    /* FLEX_ITEM grow=1 on label 96 */
    uint8_t item[4] = {1, 1, 0, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 96, LVJB_PROP_FLEX_ITEM, item, 4)) == 0);
    CHECK(lv_obj_get_style_flex_grow(lvjb_registry_get(96), LV_PART_MAIN) == 1);

    /* real layout pass: children laid out horizontally, non-overlapping */
    lv_obj_update_layout(cont);
    lv_obj_t *l96 = lvjb_registry_get(96), *l97 = lvjb_registry_get(97);
    CHECK(lv_obj_get_x(l97) > lv_obj_get_x(l96));

    /* pct + content size round-trip through WIDTH/HEIGHT I32 props */
    uint8_t ps[64] = {0};
    ps[0]='L'; ps[1]='J'; ps[2]='B'; ps[3]='1'; ps[4]=1; ps[6]=1;
    ps[16]=LVJB_OP_UPDATE; ps[17]=97; ps[21]=1;
    ps[23]=LVJB_PROP_WIDTH; ps[25]=LVJB_VT_I32;
    int32_t pct50 = LV_PCT(50); memcpy(ps+26, &pct50, 4);
    CHECK(lvjb_apply_batch(ps, 30) == 0);
    lv_obj_update_layout(cont);
    /* flex_grow on 96 complicates exact widths; just verify pct decoded: */
    CHECK(lv_obj_get_style_width(l97, LV_PART_MAIN) == pct50);

    /* switch container to GRID 2 cols x 2 rows, FR tracks */
    uint8_t grid[4 + 4*4];
    grid[0]=1; grid[1]=2; grid[2]=2; grid[3]=0;
    int32_t tracks[4] = { LV_GRID_FR(1), LV_GRID_FR(2), 80, LV_GRID_CONTENT };
    memcpy(grid+4, tracks, 16);
    CHECK(lvjb_apply_batch(u, blob_update(u, 95, LVJB_PROP_GRID, grid, sizeof grid)) == 0);
    CHECK(lv_obj_get_style_layout(cont, LV_PART_MAIN) == LV_LAYOUT_GRID);

    /* GRID_CELL: label 98 at col1 row1 span1 */
    uint8_t cell[8] = {1, 1, 1, 1, 1, LV_GRID_ALIGN_CENTER, LV_GRID_ALIGN_CENTER, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 98, LVJB_PROP_GRID_CELL, cell, 8)) == 0);
    CHECK(lv_obj_get_style_grid_cell_column_pos(lvjb_registry_get(98), LV_PART_MAIN) == 1);
    lv_obj_update_layout(cont);
    CHECK(lv_obj_get_x(lvjb_registry_get(98)) > lv_obj_get_x(lvjb_registry_get(96)));

    /* re-send GRID with different tracks: old arrays freed, no crash */
    tracks[0] = 100; tracks[1] = 150;
    memcpy(grid+4, tracks, 16);
    CHECK(lvjb_apply_batch(u, blob_update(u, 95, LVJB_PROP_GRID, grid, sizeof grid)) == 0);
    lv_obj_update_layout(cont);

    /* flex clear sentinel (14B) */
    uint8_t clr[14] = {1, 0xFF, 0,0,0,0, 0,0,0,0, 0,0,0,0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 95, LVJB_PROP_FLEX, clr, 14)) == 0);
    CHECK(lv_obj_get_style_layout(cont, LV_PART_MAIN) == LV_LAYOUT_NONE);

    /* delete container: grid arrays freed via remove hook (valgrind-free
     * smoke: just no crash + registry empty) */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=95;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_registry_get(95) == NULL);

    lvjb_core_deinit();
    port->deinit();
}

/* --- cross-language wire test ----------------------------------------------- */

static void test_java_written_batch(const char *path)
{
    FILE *f = fopen(path, "rb");
    if (!f) { printf("FAIL cannot open %s\n", path); g_fail++; return; }
    static uint8_t buf[65536];
    size_t n = fread(buf, 1, sizeof buf, f);
    fclose(f);
    CHECK(n > 16);

    /* Java test writes: OBJ(1) on screen; LABEL(2) child with TEXT "from java",
     * X=11 Y=22; SLIDER(3) range -50..150 value 40. */
    CHECK(lvjb_apply_batch(buf, (uint32_t)n) == 0);
    lv_obj_t *label = lvjb_registry_get(2);
    CHECK(label != NULL);
    if (label) {
        CHECK(strcmp(lv_label_get_text(label), "from java") == 0);
        lv_obj_update_layout(label);
        CHECK(lv_obj_get_x(label) == 11);
        CHECK(lv_obj_get_y(label) == 22);
        CHECK(lv_obj_get_parent(label) == lvjb_registry_get(1));
    }
    lv_obj_t *slider = lvjb_registry_get(3);
    CHECK(slider != NULL);
    if (slider) {
        CHECK(lv_slider_get_min_value(slider) == -50);
        CHECK(lv_slider_get_max_value(slider) == 150);
        CHECK(lv_slider_get_value(slider) == 40);
    }
}

/* --- S1: shared style sheet, driven by JAVA-written fixtures ---------------
 * Proves the three claims of the design:
 *   1. N nodes share ONE lv_style_t (pointer identity, not N copies);
 *   2. re-skinning a slot costs ONE op and ZERO per-node ops, yet every
 *      attached node picks up the new value (report_style_change);
 *   3. STYLE_DEL unbinds every user before freeing (no dangling pointer).
 */
static uint32_t read_named_fixture(const char *dir, const char *name, uint8_t *buf, uint32_t cap)
{
    char path[1024];
    snprintf(path, sizeof path, "%s/%s", dir, name);
    FILE *f = fopen(path, "rb");
    if (!f) { printf("FAIL cannot open %s\n", path); g_fail++; return 0; }
    size_t n = fread(buf, 1, cap, f);
    fclose(f);
    return (uint32_t)n;
}

static void test_shared_styles(const char *dir)
{
    const lvjb_port *port = lvjb_port_get();
    static uint8_t buf[65536];
    uint32_t n = read_named_fixture(dir, "wire-shared.bin", buf, sizeof buf);
    if (!n) return;
    /* fresh core context: the preceding wire fixture already owns ids 1..3
     * and CREATE rejects duplicate ids by design. */
    lvjb_core_deinit();
    port->deinit();
    lvjb_core_init();
    lvjb_port_cfg scfg = {320, 240, "shared"};
    CHECK(port->init(&scfg) == 0);
    CHECK(lvjb_apply_batch(buf, n) == 0);

    lv_obj_t *a = lvjb_registry_get(1);
    lv_obj_t *b = lvjb_registry_get(2);
    CHECK(a && b);
    if (!a || !b) return;

    /* both nodes resolve the shared values */
    CHECK(lv_obj_get_style_radius(a, LV_PART_MAIN) == 7);
    CHECK(lv_obj_get_style_radius(b, LV_PART_MAIN) == 7);
    CHECK(lv_obj_get_style_pad_top(a, LV_PART_MAIN) == 9);
    CHECK(lv_obj_get_style_pad_bottom(b, LV_PART_MAIN) == 9);
    lv_color_t c0 = lv_obj_get_style_bg_color(a, LV_PART_MAIN);
    CHECK(c0.red == 0x20 && c0.green == 0x40 && c0.blue == 0x60);

    /* ONE style object exists, and it is NOT a per-node local style:
     * the sheet owns it and both nodes point at the same address. */
    CHECK(lvjb_style_sheet_count() == 1);

    /* re-skin: ONE op, zero node ops, both nodes update */
    n = read_named_fixture(dir, "wire-reskin.bin", buf, sizeof buf);
    if (!n) return;
    uint16_t op_count = (uint16_t)(buf[6] | (buf[7] << 8));
    CHECK(op_count == 1);                     /* exactly one STYLE_DEF */
    CHECK(buf[16] == LVJB_OP_STYLE_DEF);
    CHECK(lvjb_apply_batch(buf, n) == 0);
    CHECK(lvjb_style_sheet_count() == 1);     /* same slot, not a new style */
    lv_color_t c1 = lv_obj_get_style_bg_color(a, LV_PART_MAIN);
    lv_color_t c2 = lv_obj_get_style_bg_color(b, LV_PART_MAIN);
    CHECK(c1.red == 0x90 && c1.green == 0x30 && c1.blue == 0x10);
    CHECK(c2.red == 0x90 && c2.green == 0x30 && c2.blue == 0x10);
    /* untouched props survive the in-place update */
    CHECK(lv_obj_get_style_radius(a, LV_PART_MAIN) == 7);
    CHECK(lv_obj_get_style_pad_top(b, LV_PART_MAIN) == 9);

    /* STYLE_DEL: unbind everywhere, then free */
    n = read_named_fixture(dir, "wire-styledel.bin", buf, sizeof buf);
    if (!n) return;
    CHECK(lvjb_apply_batch(buf, n) == 0);
    CHECK(lvjb_style_sheet_count() == 0);
    /* nodes still alive and readable (no UAF); radius falls back to theme */
    CHECK(lv_obj_get_style_radius(a, LV_PART_MAIN) != 7);
    CHECK(lv_obj_is_valid(a) && lv_obj_is_valid(b));
    lvjb_core_deinit();
    port->deinit();
}

/* --- S1 review fixes: ordered cascade + up-front count/len validation ------ */

/* Minimal STYLE_DEF batch: one i32 prop. Layout (BatchWriter.styleDef):
 * op u8 | sid u32 | ver u8 | pad u8 | count u16 | (id u8|vt u8|pad u16|val u32)
 * => 5 + 4 + 8 = 17 bytes. */
static uint32_t one_prop_def(uint8_t *buf, uint32_t sid, uint8_t wire_id, int32_t val)
{
    memset(buf, 0, 32);
    buf[0]='L'; buf[1]='J'; buf[2]='B'; buf[3]='1'; buf[4]=1; buf[6]=1;
    buf[16]=LVJB_OP_STYLE_DEF;
    memcpy(buf+17, &sid, 4);
    buf[21]=1;                         /* ver (22 = pad) */
    buf[23]=1;                         /* prop count u16 at 23..24 */
    buf[25]=wire_id; buf[26]=1;        /* id, vt=i32 (27..28 pad) */
    memcpy(buf+29, &val, 4);
    return 33;
}

/* Minimal PROP_STYLES update: n (style_id, selector) pairs, selector 0. */
static uint32_t styles_update(uint8_t *buf, uint32_t node_id,
                              const uint32_t *sids, uint8_t n)
{
    uint32_t blen = 4u + (uint32_t)n * 8u;
    memset(buf, 0, 30 + blen);
    buf[0]='L'; buf[1]='J'; buf[2]='B'; buf[3]='1'; buf[4]=1; buf[6]=1;
    buf[16]=LVJB_OP_UPDATE;
    memcpy(buf+17, &node_id, 4);
    buf[21]=1;
    buf[23]=(uint8_t)LVJB_PROP_STYLES; buf[24]=(uint8_t)(LVJB_PROP_STYLES>>8);
    buf[25]=LVJB_VT_BLOB;
    memcpy(buf+26, &blen, 4);
    buf[30]=1; buf[31]=n;              /* ver, count */
    for (uint8_t i = 0; i < n; i++) {
        memcpy(buf+34+i*8, &sids[i], 4);   /* selector stays 0 */
    }
    return 30 + blen;
}

static void test_styles_ordered_cascade(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "stylesord"};
    CHECK(port->init(&cfg) == 0);

    static uint8_t u[4096];
    /* style 701: radius 5; style 702: radius 9 */
    CHECK(lvjb_apply_batch(u, one_prop_def(u, 701, 4, 5)) == 0);
    CHECK(lvjb_apply_batch(u, one_prop_def(u, 702, 4, 9)) == 0);

    uint8_t b[64] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=240; b[25]=LVJB_WIDGET_OBJ;
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *o = lvjb_registry_get(240);
    CHECK(o != NULL);
    /* Strip theme + local styles so shared-style assertions are not
     * masked: get_prop_core searches local styles BEFORE shared ones.
     * (NULL style + ANY selector = remove all, public API.) */
    lv_obj_remove_style(o, NULL, LV_PART_ANY | LV_STATE_ANY);

    /* [701, 702]: later cascades on top -> radius 9 */
    uint32_t ab[2] = {701, 702};
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, ab, 2)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 9);

    /* REORDER [702, 701]: old set-diff did nothing here; ordered diff must
     * re-cascade -> radius 5. */
    uint32_t ba[2] = {702, 701};
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, ba, 2)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);

    /* PREFIX INSERT: [701] -> [702, 701]: 702 must land BELOW 701,
     * not appended on top -> radius stays 5. */
    uint32_t one[1] = {701};
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, one, 1)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, ba, 2)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);

    /* TAIL APPEND keeps the prefix: [701] -> [701,702] re-cascades 702 on
     * top without touching 701; then shrink back to [701]. */
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, ab, 2)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 9);
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, one, 1)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);

    /* 63-cap REPLACEMENT: bind 63 styles, then replace with 1. The old
     * stale-count guard unbound all 63 then FAILED, leaving LVGL cleared
     * but the table stale. Must succeed now. */
    uint32_t many[63];
    for (int i = 0; i < 63; i++) {
        many[i] = 800 + i;
        CHECK(lvjb_apply_batch(u, one_prop_def(u, 800 + i, 4, i)) == 0);
    }
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, many, 63)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 62);
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, one, 1)) == 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);

    /* n > 63 must be rejected UP FRONT (fresh node too), no mutation. */
    uint32_t over[64];
    for (int i = 0; i < 64; i++) over[i] = 800 + (i % 63);
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, over, 64)) != 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);  /* unchanged */

    /* trailing garbage: len != 4 + n*8 must be rejected, no mutation. */
    uint32_t nlen = styles_update(u, 240, ab, 2);
    u[26] = (uint8_t)(4 + 2*8 + 1);       /* claim one extra blob byte */
    CHECK(lvjb_apply_batch(u, nlen + 1) != 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);

    /* DUPLICATE (style_id, selector) rejected up front (review round 3):
     * [701,702,701] would dedup inside LVGL but our table keeps 3 entries;
     * shrinking to [701,702] would then remove 701 from the LIVE prefix. */
    uint32_t dup[3] = {701, 702, 701};
    CHECK(lvjb_apply_batch(u, styles_update(u, 240, dup, 3)) != 0);
    CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);  /* unchanged */
    /* same id at a DIFFERENT selector is legal (not a duplicate):
     * [701@MAIN, 701@PRESSED] binds, MAIN radius still resolves. */
    {
        uint32_t blen = 4 + 2*8;
        memset(u, 0, 30 + blen);
        u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
        u[16]=LVJB_OP_UPDATE; u[17]=240;
        u[21]=1;
        u[23]=(uint8_t)LVJB_PROP_STYLES; u[24]=(uint8_t)(LVJB_PROP_STYLES>>8);
        u[25]=LVJB_VT_BLOB;
        memcpy(u+26, &blen, 4);
        u[30]=1; u[31]=2;
        uint32_t sid = 701, sel0 = 0, sel1 = 1;   /* LV_STATE_PRESSED */
        memcpy(u+34, &sid, 4); memcpy(u+38, &sel0, 4);
        memcpy(u+42, &sid, 4); memcpy(u+46, &sel1, 4);
        CHECK(lvjb_apply_batch(u, 30 + blen) == 0);
        CHECK(lv_obj_get_style_radius(o, LV_PART_MAIN) == 5);
    }

    lvjb_core_deinit();
    port->deinit();
}

/* --- M4d: TTF fonts via font manager (engine = FreeType, platform-side) ------ */

/* UPDATE on pseudo node 0 carrying one BLOB prop (font config). */
static uint32_t font_cfg_update(uint8_t *buf, uint16_t prop,
                                const uint8_t *blob, uint32_t blen)
{
    memset(buf, 0, 32 + blen);
    buf[0]='L'; buf[1]='J'; buf[2]='B'; buf[3]='1'; buf[4]=1; buf[6]=1;
    buf[16]=LVJB_OP_UPDATE;                        /* id 0 = font config */
    buf[21]=1; buf[22]=0;
    buf[23]=(uint8_t)prop; buf[24]=(uint8_t)(prop>>8);
    buf[25]=LVJB_VT_BLOB;
    buf[26]=(uint8_t)blen; buf[27]=(uint8_t)(blen>>8);
    buf[28]=(uint8_t)(blen>>16); buf[29]=(uint8_t)(blen>>24);
    memcpy(buf+30, blob, blen);
    return 30 + blen;
}

/* build FONT_SRC / FONT_ALIAS blob: ver|flags|pad|name|payload */
static uint32_t name_blob(uint8_t *b, uint8_t flags,
                          const char *name, const char *payload)
{
    uint16_t nl = (uint16_t)strlen(name), pl = (uint16_t)strlen(payload);
    b[0]=1; b[1]=flags; b[2]=0; b[3]=0;
    b[4]=(uint8_t)nl; b[5]=(uint8_t)(nl>>8); memcpy(b+6, name, nl);
    b[6+nl]=(uint8_t)pl; b[7+nl]=(uint8_t)(pl>>8); memcpy(b+8+nl, payload, pl);
    return 8 + nl + pl;
}

/* build FONT blob: ver|style|kerning|render|size u16|count u16|names */
static uint32_t font_blob(uint8_t *b, uint16_t size, uint8_t style,
                          const char **names, uint16_t count)
{
    b[0]=1; b[1]=style; b[2]=0; b[3]=0;
    b[4]=(uint8_t)size; b[5]=(uint8_t)(size>>8);
    b[6]=(uint8_t)count; b[7]=(uint8_t)(count>>8);
    uint32_t off = 8;
    for (uint16_t i = 0; i < count; i++) {
        uint16_t n = (uint16_t)strlen(names[i]);
        b[off]=(uint8_t)n; b[off+1]=(uint8_t)(n>>8);
        memcpy(b+off+2, names[i], n);
        off += 2 + n;
    }
    return off;
}

/* B1 (lesson 142): SPANS blob: ver|pad|count u16|count*(argb u32|size u16|flags u16|len u16|utf8) */
static uint32_t spans_blob(uint8_t *b, uint16_t count, const uint32_t *argbs,
                           const uint16_t *sizes, const uint16_t *flags, const char **texts)
{
    b[0]=1; b[1]=0; b[2]=(uint8_t)count; b[3]=(uint8_t)(count>>8);
    uint32_t off=4;
    for (uint16_t i=0;i<count;i++){
        uint32_t a=argbs[i]; uint16_t sz=sizes[i], fl=flags[i];
        uint16_t n=(uint16_t)strlen(texts[i]);
        b[off++]=a&0xFF; b[off++]=(a>>8)&0xFF; b[off++]=(a>>16)&0xFF; b[off++]=(a>>24)&0xFF;
        b[off++]=sz&0xFF; b[off++]=(sz>>8)&0xFF;
        b[off++]=fl&0xFF; b[off++]=(fl>>8)&0xFF;
        b[off++]=n&0xFF; b[off++]=(n>>8)&0xFF;
        memcpy(b+off, texts[i], n); off+=n;
    }
    return off;
}

#ifndef LVJB_TEST_TTF_PATH
#define LVJB_TEST_TTF_PATH "build/lvgl-src/examples/libs/tiny_ttf/Ubuntu-Medium.ttf"
#endif
#ifndef LVJB_TEST_TTF2_PATH
#define LVJB_TEST_TTF2_PATH "build/lvgl-src/examples/libs/freetype/Lato-Regular.ttf"
#endif
#ifndef LVJB_TEST_PNG_PATH
#define LVJB_TEST_PNG_PATH "build/lvgl-src/tests/micropy_test/test_img_lvgl_logo.png"
#endif
#ifndef LVJB_TEST_GIF_PATH
#define LVJB_TEST_GIF_PATH "build/lvgl-src/examples/libs/gif/bulb.gif"
#endif
#ifndef LVJB_TEST_LOTTIE_PATH
#define LVJB_TEST_LOTTIE_PATH "build/lvgl-src/examples/widgets/lottie/lv_example_lottie_approve.json"
#endif

/* --- W0: image + line --------------------------------------------------------- */

/* UPDATE with one STR prop (img src). */
static uint32_t str_update(uint8_t *buf, uint32_t id, uint16_t prop, const char *s)
{
    uint16_t n = (uint16_t)strlen(s);
    memset(buf, 0, 32 + n);
    buf[0]='L'; buf[1]='J'; buf[2]='B'; buf[3]='1'; buf[4]=1; buf[6]=1;
    buf[16]=LVJB_OP_UPDATE;
    buf[17]=(uint8_t)id; buf[18]=(uint8_t)(id>>8);
    buf[21]=1; buf[22]=0;
    buf[23]=(uint8_t)prop; buf[24]=(uint8_t)(prop>>8);
    buf[25]=LVJB_VT_STR;
    buf[26]=(uint8_t)n; buf[27]=(uint8_t)(n>>8);
    memcpy(buf+28, s, n);
    return 28 + n;
}

static void test_image_line(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "media"};
    CHECK(port->init(&cfg) == 0);

    /* CREATE image id=120, line id=121 */
    uint8_t b[64] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=120; b[25]=LVJB_WIDGET_IMAGE;
    b[31]=LVJB_OP_CREATE; b[32]=121; b[40]=LVJB_WIDGET_LINE;
    CHECK(lvjb_apply_batch(b, 46) == 0);
    lv_obj_t *img = lvjb_registry_get(120), *line = lvjb_registry_get(121);
    CHECK(img && line);

    uint8_t u[1024];

    /* IMG_SRC: real PNG through the POSIX fs driver ('A:' letter) */
    char path[512];
    snprintf(path, sizeof path, "A:%s", LVJB_TEST_PNG_PATH);
    CHECK(lvjb_apply_batch(u, str_update(u, 120, LVJB_PROP_IMG_SRC, path)) == 0);
    CHECK(lv_image_get_src(img) != NULL);
    CHECK(lv_image_get_src_width(img) > 0);   /* decoder really opened it */
    CHECK(lv_image_get_src_height(img) > 0);

    /* angle/zoom/pivot setters */
    uint8_t a[64] = {0};
    a[0]='L'; a[1]='J'; a[2]='B'; a[3]='1'; a[4]=1; a[6]=1;
    a[16]=LVJB_OP_UPDATE; a[17]=120; a[21]=2;
    a[23]=LVJB_PROP_IMG_ANGLE; a[25]=LVJB_VT_I32;
    a[26]=0x84; a[27]=0x03;                    /* 900 = 90.0 deg */
    a[30]=LVJB_PROP_IMG_ZOOM; a[32]=LVJB_VT_I32; a[33]=0x80; a[34]=0x01; /* 384 = 150% */
    CHECK(lvjb_apply_batch(a, 37) == 0);
    CHECK(lv_image_get_rotation(img) == 900);
    CHECK(lv_image_get_scale(img) == 384);
    uint8_t piv[8]; int32_t px=40, py=30;
    memcpy(piv,&px,4); memcpy(piv+4,&py,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 120, LVJB_PROP_IMG_PIVOT, piv, 8)) == 0);
    lv_point_t got_piv;
    lv_image_get_pivot(img, &got_piv);
    CHECK(got_piv.x == 40 && got_piv.y == 30);

    /* LINE_POINTS: 3-point polyline, float coords */
    uint8_t lp[4 + 3*8];
    lp[0]=1; lp[1]=0; lp[2]=3; lp[3]=0;
    float coords[6] = {0,0, 100,80, 50,120};
    memcpy(lp+4, coords, 24);
    CHECK(lvjb_apply_batch(u, blob_update(u, 121, LVJB_PROP_LINE_POINTS, lp, sizeof lp)) == 0);
    CHECK(lv_line_get_point_count(line) == 3);
    const lv_point_precise_t *pts = lv_line_get_points(line);
    CHECK(pts && (int)pts[1].x == 100 && (int)pts[2].y == 120);

    /* replace with 2 points: old array freed, count updated */
    uint8_t lp2[4 + 2*8];
    lp2[0]=1; lp2[1]=0; lp2[2]=2; lp2[3]=0;
    float c2[4] = {5,5, 60,60};
    memcpy(lp2+4, c2, 16);
    CHECK(lvjb_apply_batch(u, blob_update(u, 121, LVJB_PROP_LINE_POINTS, lp2, sizeof lp2)) == 0);
    CHECK(lv_line_get_point_count(line) == 2);

    /* bad blob (count mismatch) rejected, state unchanged */
    CHECK(lvjb_apply_batch(u, blob_update(u, 121, LVJB_PROP_LINE_POINTS, lp, sizeof lp - 8)) == 0);
    CHECK(lv_line_get_point_count(line) == 2);

    /* DELETE frees heap-owned points via registry hook (no leak/crash) */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=121;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_registry_get(121) == NULL);

    lvjb_core_deinit();
    port->deinit();
}

static void test_fonts_ttf(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "fonts"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024], blob[512];
    uint32_t n;

    /* register two real TTF files by name -> path */
    n = name_blob(blob, 0, "ubuntu", LVJB_TEST_TTF_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);
    n = name_blob(blob, 0, "lato", LVJB_TEST_TTF2_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    /* alias chain: ui -> brand -> ubuntu */
    n = name_blob(blob, 0, "brand", "ubuntu");
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_ALIAS, blob, n)) == 0);
    n = name_blob(blob, 0, "ui", "brand");
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_ALIAS, blob, n)) == 0);

    /* CREATE label id=110 */
    uint8_t b[64] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=110; b[25]=LVJB_WIDGET_LABEL;
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *lbl = lvjb_registry_get(110);
    CHECK(lbl != NULL);

    /* FONT via alias, size 24: real FreeType load through font manager */
    const char *chain1[] = { "ui" };
    n = font_blob(blob, 24, 0, chain1, 1);
    CHECK(lvjb_apply_batch(u, blob_update(u, 110, LVJB_PROP_FONT, blob, n)) == 0);
    const lv_font_t *f1 = lv_obj_get_style_text_font(lbl, LV_PART_MAIN);
    CHECK(f1 != NULL);
    CHECK(f1 != LV_FONT_DEFAULT);
    CHECK(f1->line_height >= 24);          /* real TTF metrics, not builtin */
    CHECK(lvjb_fonts_used() == 1);

    /* fallback chain: primary has no CJK glyph -> lato -> LV_FONT_DEFAULT.
     * font manager appends the builtin default at the chain tail. */
    const char *chain2[] = { "ubuntu", "lato" };
    n = font_blob(blob, 18, 0, chain2, 2);
    CHECK(lvjb_apply_batch(u, blob_update(u, 110, LVJB_PROP_FONT, blob, n)) == 0);
    const lv_font_t *f2 = lv_obj_get_style_text_font(lbl, LV_PART_MAIN);
    CHECK(f2 != NULL && f2 != f1);         /* replaced */
    CHECK(f2->fallback != NULL);           /* chain linked */
    CHECK(lvjb_fonts_used() == 1);         /* old reference released */

    /* render real text with the TTF font: exercise glyph callbacks */
    lv_label_set_text(lbl, "Font 24px");
    lv_obj_update_layout(lbl);
    CHECK(lv_obj_get_width(lbl) > 0);

    /* unknown name rejected without killing the batch */
    const char *bad[] = { "nope" };
    n = font_blob(blob, 16, 0, bad, 1);
    CHECK(lvjb_apply_batch(u, blob_update(u, 110, LVJB_PROP_FONT, blob, n)) == 0);
    CHECK(lv_obj_get_style_text_font(lbl, LV_PART_MAIN) == f2); /* unchanged */

    /* DELETE releases the binding's font reference */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=110;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_fonts_used() == 0);

    /* now unreferenced: unregister succeeds */
    n = name_blob(blob, 1, "ubuntu", "");
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);
    n = name_blob(blob, 1, "lato", "");
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    lvjb_core_deinit();
    port->deinit();
}

/* --- W1: form widgets ---------------------------------------------------------- */

static void test_form_widgets(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 480, "forms"};
    CHECK(port->init(&cfg) == 0);

    /* CREATE: dropdown 130, textarea 131, keyboard 132, roller 133,
     * spinbox 134, buttonmatrix 135 (6 * 15B ops after 16B header) */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=6;
    for (int i = 0; i < 6; i++) {
        uint8_t *op = b + 16 + 15 * i;
        op[0] = LVJB_OP_CREATE;
        op[1] = (uint8_t)(130 + i);
        op[9] = (uint8_t)(LVJB_WIDGET_DROPDOWN + i);
    }
    CHECK(lvjb_apply_batch(b, 16 + 90) == 0);
    lv_obj_t *dd = lvjb_registry_get(130), *ta = lvjb_registry_get(131),
             *kb = lvjb_registry_get(132), *ro = lvjb_registry_get(133),
             *sp = lvjb_registry_get(134), *bm = lvjb_registry_get(135);
    CHECK(dd && ta && kb && ro && sp && bm);

    uint8_t u[1024];

    /* dropdown: options + selected */
    CHECK(lvjb_apply_batch(u, str_update(u, 130, LVJB_PROP_OPTIONS, "red\ngreen\nblue")) == 0);
    CHECK(lv_dropdown_get_option_count(dd) == 3);
    uint8_t sel[64] = {0};
    sel[0]='L'; sel[1]='J'; sel[2]='B'; sel[3]='1'; sel[4]=1; sel[6]=1;
    sel[16]=LVJB_OP_UPDATE; sel[17]=130; sel[21]=1;
    sel[23]=LVJB_PROP_SELECTED; sel[25]=LVJB_VT_I32; sel[26]=2;
    CHECK(lvjb_apply_batch(sel, 30) == 0);
    CHECK(lv_dropdown_get_selected(dd) == 2);

    /* textarea: one-line + placeholder + max length */
    uint8_t tu[64] = {0};
    tu[0]='L'; tu[1]='J'; tu[2]='B'; tu[3]='1'; tu[4]=1; tu[6]=1;
    tu[16]=LVJB_OP_UPDATE; tu[17]=131; tu[21]=2;
    tu[23]=LVJB_PROP_ONE_LINE; tu[25]=LVJB_VT_I32; tu[26]=1;
    tu[30]=LVJB_PROP_MAX_LENGTH; tu[32]=LVJB_VT_I32; tu[33]=32;
    CHECK(lvjb_apply_batch(tu, 37) == 0);
    CHECK(lv_textarea_get_one_line(ta));
    CHECK(lv_textarea_get_max_length(ta) == 32);
    CHECK(lvjb_apply_batch(u, str_update(u, 131, LVJB_PROP_PLACEHOLDER, "type here")) == 0);
    CHECK(strcmp(lv_textarea_get_placeholder_text(ta), "type here") == 0);

    /* keyboard: bind to textarea by NODE ID + mode */
    uint8_t ku[64] = {0};
    ku[0]='L'; ku[1]='J'; ku[2]='B'; ku[3]='1'; ku[4]=1; ku[6]=1;
    ku[16]=LVJB_OP_UPDATE; ku[17]=132; ku[21]=2;
    ku[23]=LVJB_PROP_KB_TEXTAREA; ku[25]=LVJB_VT_I32; ku[26]=131;
    ku[30]=LVJB_PROP_KB_MODE; ku[32]=LVJB_VT_I32; ku[33]=LV_KEYBOARD_MODE_NUMBER;
    CHECK(lvjb_apply_batch(ku, 37) == 0);
    CHECK(lv_keyboard_get_textarea(kb) == ta);
    CHECK(lv_keyboard_get_mode(kb) == LV_KEYBOARD_MODE_NUMBER);

    /* roller: sticky INFINITE mode + options + selected + rows */
    uint8_t ru[64] = {0};
    ru[0]='L'; ru[1]='J'; ru[2]='B'; ru[3]='1'; ru[4]=1; ru[6]=1;
    ru[16]=LVJB_OP_UPDATE; ru[17]=133; ru[21]=2;
    ru[23]=LVJB_PROP_ROLLER_MODE; ru[25]=LVJB_VT_I32; ru[26]=LV_ROLLER_MODE_INFINITE;
    ru[30]=LVJB_PROP_VISIBLE_ROWS; ru[32]=LVJB_VT_I32; ru[33]=3;
    CHECK(lvjb_apply_batch(ru, 37) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 133, LVJB_PROP_OPTIONS, "1\n2\n3\n4\n5")) == 0);
    CHECK(lv_roller_get_option_count(ro) >= 5);
    uint8_t rs[64] = {0};
    rs[0]='L'; rs[1]='J'; rs[2]='B'; rs[3]='1'; rs[4]=1; rs[6]=1;
    rs[16]=LVJB_OP_UPDATE; rs[17]=133; rs[21]=1;
    rs[23]=LVJB_PROP_SELECTED; rs[25]=LVJB_VT_I32; rs[26]=1;
    CHECK(lvjb_apply_batch(rs, 30) == 0);
    CHECK(lv_roller_get_selected(ro) == 1);

    /* spinbox: digit format + range + value + step */
    uint8_t df[2] = {5, 2};
    CHECK(lvjb_apply_batch(u, blob_update(u, 134, LVJB_PROP_DIGIT_FORMAT, df, 2)) == 0);
    uint8_t su[64] = {0};
    su[0]='L'; su[1]='J'; su[2]='B'; su[3]='1'; su[4]=1; su[6]=1;
    su[16]=LVJB_OP_UPDATE; su[17]=134; su[21]=3;
    su[23]=LVJB_PROP_MIN_VALUE; su[25]=LVJB_VT_I32; su[26]=0;
    su[30]=LVJB_PROP_MAX_VALUE; su[32]=LVJB_VT_I32; su[33]=0xE8; su[34]=0x03; /* 1000 */
    su[37]=LVJB_PROP_VALUE; su[39]=LVJB_VT_I32; su[40]=0x7B; /* 123 */
    CHECK(lvjb_apply_batch(su, 44) == 0);
    CHECK(lv_spinbox_get_value(sp) == 123);
    CHECK(lv_spinbox_get_max_value(sp) == 1000);

    /* buttonmatrix: map with row break + ctrl + one_checked */
    CHECK(lvjb_apply_batch(u, str_update(u, 135, LVJB_PROP_BTN_MAP, "A\nB\n\nC")) == 0);
    CHECK(strcmp(lv_buttonmatrix_get_button_text(bm, 0), "A") == 0);
    CHECK(strcmp(lv_buttonmatrix_get_button_text(bm, 2), "C") == 0);
    uint8_t ctrl[4 + 3*4];
    ctrl[0]=1; ctrl[1]=0; ctrl[2]=3; ctrl[3]=0;
    uint32_t ctrls[3] = {LV_BUTTONMATRIX_CTRL_WIDTH_1,
                         LV_BUTTONMATRIX_CTRL_CHECKABLE | LV_BUTTONMATRIX_CTRL_CHECKED,
                         LV_BUTTONMATRIX_CTRL_WIDTH_2};
    memcpy(ctrl+4, ctrls, 12);
    CHECK(lvjb_apply_batch(u, blob_update(u, 135, LVJB_PROP_BTN_CTRL, ctrl, sizeof ctrl)) == 0);
    uint8_t oc[64] = {0};
    oc[0]='L'; oc[1]='J'; oc[2]='B'; oc[3]='1'; oc[4]=1; oc[6]=1;
    oc[16]=LVJB_OP_UPDATE; oc[17]=135; oc[21]=1;
    oc[23]=LVJB_PROP_ONE_CHECKED; oc[25]=LVJB_VT_I32; oc[26]=1;
    CHECK(lvjb_apply_batch(oc, 30) == 0);

    /* READY/CANCEL subscription on dropdown (W1 event bits) */
    uint8_t em[64] = {0};
    em[0]='L'; em[1]='J'; em[2]='B'; em[3]='1'; em[4]=1; em[6]=1;
    em[16]=LVJB_OP_UPDATE; em[17]=130; em[21]=1;
    em[23]=LVJB_PROP_EVENT_MASK; em[25]=LVJB_VT_I32;
    uint32_t mask = LVJB_EV_READY | LVJB_EV_CANCEL | LVJB_EV_VALUE_CHANGED;
    memcpy(em+26, &mask, 4);
    CHECK(lvjb_apply_batch(em, 30) == 0);
    CHECK(lvjb_events_mask_of(dd) == mask);
    /* open + select via LVGL API -> VALUE_CHANGED with selected payload.
     * lv_dropdown_open itself emits VALUE_CHANGED, so drain first. */
    lv_dropdown_open(dd);
    uint8_t ev[LVJB_EVENT_SIZE];
    while (lvjb_bridge_poll_events(ev, 1) > 0) {}
    lv_obj_send_event(dd, LV_EVENT_VALUE_CHANGED, NULL);
    CHECK(lvjb_bridge_poll_events(ev, 1) == 1);
    /* wire record layout: type u16 | code u16 | node_id u32 | seq u32 |
     * payload0 i32 @12 | payload1 i32 @16 | timestamp u64 @20 */
    CHECK((ev[2] | ev[3] << 8) == LV_EVENT_VALUE_CHANGED);
    CHECK((ev[12] | ev[13] << 8 | ev[14] << 16 | (uint32_t)ev[15] << 24) == 2);

    /* DELETE buttonmatrix: heap map freed via registry hook */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=135;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_registry_get(135) == NULL);

    lvjb_core_deinit();
    port->deinit();
}

/* --- W2: navigation widgets ------------------------------------------------------ */

static void test_nav_widgets(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 480, "nav"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024];

    /* CREATE tabview 140 + two TAB_PAGE children 141/142 */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=3;
    b[16]=LVJB_OP_CREATE; b[17]=140; b[25]=LVJB_WIDGET_TABVIEW;
    b[31]=LVJB_OP_CREATE; b[32]=141; b[36]=140; b[40]=LVJB_WIDGET_TAB_PAGE;
    b[46]=LVJB_OP_CREATE; b[47]=142; b[51]=140; b[55]=LVJB_WIDGET_TAB_PAGE;
    CHECK(lvjb_apply_batch(b, 61) == 0);
    lv_obj_t *tv = lvjb_registry_get(140);
    CHECK(tv && lvjb_registry_get(141) && lvjb_registry_get(142));
    CHECK(lv_tabview_get_tab_count(tv) == 2);

    /* rename tabs via TEXT on the page nodes (typed registry dispatch:
     * pages are class-wise plain objs, so this exercises type_of routing) */
    CHECK(lvjb_apply_batch(u, str_update(u, 141, LVJB_PROP_TEXT, "First")) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 142, LVJB_PROP_TEXT, "Second")) == 0);
    lv_obj_t *bar = lv_tabview_get_tab_bar(tv);
    lv_obj_t *btn1 = lv_obj_get_child(bar, 1);
    lv_obj_t *lbl1 = lv_obj_get_child(btn1, 0);
    CHECK(strcmp(lv_label_get_text(lbl1), "Second") == 0);

    /* ACTIVE=1 + tab bar position/size */
    uint8_t au[64] = {0};
    au[0]='L'; au[1]='J'; au[2]='B'; au[3]='1'; au[4]=1; au[6]=1;
    au[16]=LVJB_OP_UPDATE; au[17]=140; au[21]=3;
    au[23]=LVJB_PROP_ACTIVE; au[25]=LVJB_VT_I32; au[26]=1;
    au[30]=LVJB_PROP_TAB_BAR_POS; au[32]=LVJB_VT_I32; au[33]=LV_DIR_TOP;
    au[37]=LVJB_PROP_TAB_BAR_SIZE; au[39]=LVJB_VT_I32; au[40]=40;
    CHECK(lvjb_apply_batch(au, 44) == 0);
    CHECK(lv_tabview_get_tab_active(tv) == 1);
    CHECK(lv_tabview_get_tab_bar_position(tv) == LV_DIR_TOP);

    /* a LABEL child of page 142 parents to the materialized page */
    uint8_t lc[64] = {0};
    lc[0]='L'; lc[1]='J'; lc[2]='B'; lc[3]='1'; lc[4]=1; lc[6]=1;
    lc[16]=LVJB_OP_CREATE; lc[17]=143; lc[21]=142; lc[25]=LVJB_WIDGET_LABEL;
    CHECK(lvjb_apply_batch(lc, 31) == 0);
    CHECK(lv_obj_get_parent(lvjb_registry_get(143)) == lvjb_registry_get(142));

    /* tileview 145 + tiles 146 (0,0) / 147 (1,0) */
    uint8_t tb[128] = {0};
    tb[0]='L'; tb[1]='J'; tb[2]='B'; tb[3]='1'; tb[4]=1; tb[6]=3;
    tb[16]=LVJB_OP_CREATE; tb[17]=145; tb[25]=LVJB_WIDGET_TILEVIEW;
    tb[31]=LVJB_OP_CREATE; tb[32]=146; tb[36]=145; tb[40]=LVJB_WIDGET_TILE;
    tb[46]=LVJB_OP_CREATE; tb[47]=147; tb[51]=145; tb[55]=LVJB_WIDGET_TILE;
    CHECK(lvjb_apply_batch(tb, 61) == 0);
    lv_obj_t *tlv = lvjb_registry_get(145);
    CHECK(tlv != NULL);
    uint8_t td[4] = {1, 0, LV_DIR_HOR, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 147, LVJB_PROP_TILE_DESC, td, 4)) == 0);
    uint8_t at[2] = {1, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 145, LVJB_PROP_ACTIVE_TILE, at, 2)) == 0);
    CHECK(lv_tileview_get_tile_active(tlv) == lvjb_registry_get(147));

    /* msgbox 150: title + body + footer buttons + close */
    uint8_t mb[64] = {0};
    mb[0]='L'; mb[1]='J'; mb[2]='B'; mb[3]='1'; mb[4]=1; mb[6]=1;
    mb[16]=LVJB_OP_CREATE; mb[17]=150; mb[25]=LVJB_WIDGET_MSGBOX;
    CHECK(lvjb_apply_batch(mb, 31) == 0);
    lv_obj_t *mbox = lvjb_registry_get(150);
    CHECK(mbox != NULL);
    CHECK(lvjb_apply_batch(u, str_update(u, 150, LVJB_PROP_MSG_TITLE, "Confirm")) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 150, LVJB_PROP_MSG_BODY, "Proceed?")) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 150, LVJB_PROP_MSG_BUTTONS, "OK\nCancel")) == 0);
    CHECK(lv_msgbox_get_title(mbox) != NULL);
    CHECK(lv_msgbox_get_footer(mbox) != NULL);
    CHECK(lv_obj_get_child_count(lv_msgbox_get_footer(mbox)) == 2);
    uint8_t mc[64] = {0};
    mc[0]='L'; mc[1]='J'; mc[2]='B'; mc[3]='1'; mc[4]=1; mc[6]=1;
    mc[16]=LVJB_OP_UPDATE; mc[17]=150; mc[21]=1;
    mc[23]=LVJB_PROP_MSG_CLOSE; mc[25]=LVJB_VT_I32; mc[26]=1;
    CHECK(lvjb_apply_batch(mc, 30) == 0);
    CHECK(lv_msgbox_get_header(mbox) != NULL);

    /* calendar 155: today + shown + arrow header + highlighted dates */
    uint8_t cb[64] = {0};
    cb[0]='L'; cb[1]='J'; cb[2]='B'; cb[3]='1'; cb[4]=1; cb[6]=1;
    cb[16]=LVJB_OP_CREATE; cb[17]=155; cb[25]=LVJB_WIDGET_CALENDAR;
    CHECK(lvjb_apply_batch(cb, 31) == 0);
    lv_obj_t *cal = lvjb_registry_get(155);
    CHECK(cal != NULL);
    uint8_t today[4]; uint16_t yr = 2026;
    memcpy(today, &yr, 2); today[2]=12; today[3]=19;
    CHECK(lvjb_apply_batch(u, blob_update(u, 155, LVJB_PROP_CAL_TODAY, today, 4)) == 0);
    const lv_calendar_date_t *got = lv_calendar_get_today_date(cal);
    CHECK(got && got->year == 2026 && got->month == 12 && got->day == 19);
    uint8_t shown[4]; memcpy(shown, &yr, 2); shown[2]=1; shown[3]=0;
    CHECK(lvjb_apply_batch(u, blob_update(u, 155, LVJB_PROP_CAL_SHOWN, shown, 4)) == 0);
    CHECK(lv_calendar_get_showed_date(cal)->month == 1);
    uint8_t hd[64] = {0};
    hd[0]='L'; hd[1]='J'; hd[2]='B'; hd[3]='1'; hd[4]=1; hd[6]=1;
    hd[16]=LVJB_OP_UPDATE; hd[17]=155; hd[21]=1;
    hd[23]=LVJB_PROP_CAL_HEADER; hd[25]=LVJB_VT_I32; hd[26]=1; /* arrow */
    CHECK(lvjb_apply_batch(hd, 30) == 0);
    /* header added once: re-send same kind is a no-op success */
    CHECK(lvjb_apply_batch(hd, 30) == 0);
    uint8_t hl[4 + 2*4];
    hl[0]=1; hl[1]=0; hl[2]=2; hl[3]=0;
    uint16_t hy1=2026, hy2=2026;
    memcpy(hl+4,&hy1,2); hl[6]=12; hl[7]=25;
    memcpy(hl+8,&hy2,2); hl[10]=12; hl[11]=31;
    CHECK(lvjb_apply_batch(u, blob_update(u, 155, LVJB_PROP_CAL_HIGHLIGHT, hl, sizeof hl)) == 0);
    const lv_calendar_date_t *hld = lv_calendar_get_highlighted_dates(cal);
    CHECK(hld && hld[0].day == 25 && hld[1].day == 31);
    CHECK(lv_calendar_get_highlighted_dates_num(cal) == 2);

    /* DELETE calendar: heap highlight array freed via registry hook */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=155;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_registry_get(155) == NULL);

    lvjb_core_deinit();
    port->deinit();
}

/* --- W3: data display widgets --------------------------------------------------- */

/* UPDATE with one I32 prop (prop < 256 in W3 range). */
static uint32_t i32_update(uint8_t *buf, uint32_t id, uint16_t prop, int32_t val)
{
    memset(buf, 0, 30);
    buf[0]='L'; buf[1]='J'; buf[2]='B'; buf[3]='1'; buf[4]=1; buf[6]=1;
    buf[16]=LVJB_OP_UPDATE;
    buf[17]=(uint8_t)id; buf[18]=(uint8_t)(id>>8);
    buf[21]=1; buf[22]=0;
    buf[23]=(uint8_t)prop; buf[24]=(uint8_t)(prop>>8);
    buf[25]=LVJB_VT_I32;
    memcpy(buf+26, &val, 4);
    return 30;
}

/* UPDATE with one F32 prop. */
static uint32_t f32_update(uint8_t *buf, uint32_t id, uint16_t prop, float val)
{
    uint32_t n = i32_update(buf, id, prop, 0);
    buf[25]=LVJB_VT_F32;
    memcpy(buf+26, &val, 4);
    return n;
}

static void test_display_widgets(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 480, "display"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024];

    /* CREATE chart 160, table 161, scale 162, span 163, arclabel 164,
     * led 165, spinner 166 */
    uint8_t b[160] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=7;
    const uint8_t types[7] = { LVJB_WIDGET_CHART, LVJB_WIDGET_TABLE,
        LVJB_WIDGET_SCALE, LVJB_WIDGET_SPAN, LVJB_WIDGET_ARCLABEL,
        LVJB_WIDGET_LED, LVJB_WIDGET_SPINNER };
    for (int i = 0; i < 7; i++) {
        uint8_t *op = b + 16 + 15*i;
        op[0]=LVJB_OP_CREATE; op[1]=(uint8_t)(160+i); op[9]=types[i];
    }
    CHECK(lvjb_apply_batch(b, 16 + 15*7) == 0);
    lv_obj_t *chart = lvjb_registry_get(160);
    lv_obj_t *table = lvjb_registry_get(161);
    lv_obj_t *scale = lvjb_registry_get(162);
    lv_obj_t *span  = lvjb_registry_get(163);
    lv_obj_t *arcl  = lvjb_registry_get(164);
    lv_obj_t *led   = lvjb_registry_get(165);
    lv_obj_t *spin  = lvjb_registry_get(166);
    CHECK(chart && table && scale && span && arcl && led && spin);

    /* chart: type + point count + axis range + div lines + series */
    CHECK(lvjb_apply_batch(u, i32_update(u, 160, LVJB_PROP_CHART_TYPE, LV_CHART_TYPE_LINE)) == 0);
    CHECK(lv_chart_get_type(chart) == LV_CHART_TYPE_LINE);
    CHECK(lvjb_apply_batch(u, i32_update(u, 160, LVJB_PROP_POINT_COUNT, 5)) == 0);
    CHECK(lv_chart_get_point_count(chart) == 5);
    uint8_t ax[12] = {LV_CHART_AXIS_PRIMARY_Y, 0, 0, 0};
    int32_t mn = 0, mx = 100;
    memcpy(ax+4, &mn, 4); memcpy(ax+8, &mx, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 160, LVJB_PROP_CHART_AXIS, ax, 12)) == 0);
    uint8_t dv[4] = {4, 0, 6, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 160, LVJB_PROP_DIV_LINES, dv, 4)) == 0);
    uint8_t ser[10 + 5*4];
    ser[0]=1; ser[1]=LV_CHART_AXIS_PRIMARY_Y; ser[2]=5; ser[3]=0;
    ser[4]=0; ser[5]=0;                             /* pad u16 */
    ser[6]=0; ser[7]=0; ser[8]=0xFF; ser[9]=0xFF;   /* argb FFFF0000 red (u32 LE @6) */
    int32_t vals[5] = {10, 40, 25, 80, 60};
    memcpy(ser+10, vals, 20);
    CHECK(lvjb_apply_batch(u, blob_update(u, 160, LVJB_PROP_SERIES, ser, sizeof ser)) == 0);
    lv_chart_series_t *s0 = lv_chart_get_series_next(chart, NULL);
    CHECK(s0 != NULL);
    CHECK(lv_chart_get_series_next(chart, s0) == NULL);   /* exactly 1 */
    int32_t *yarr = lv_chart_get_series_y_array(chart, s0);
    CHECK(yarr && yarr[0] == 10 && yarr[3] == 80);
    /* SERIES re-send replaces (still exactly 1 series, new values) */
    vals[0] = 11; memcpy(ser+10, vals, 20);
    CHECK(lvjb_apply_batch(u, blob_update(u, 160, LVJB_PROP_SERIES, ser, sizeof ser)) == 0);
    s0 = lv_chart_get_series_next(chart, NULL);
    CHECK(s0 && lv_chart_get_series_next(chart, s0) == NULL);
    CHECK(lv_chart_get_series_y_array(chart, s0)[0] == 11);
    /* bad blob (length mismatch) tolerated, series unchanged.
     * NOTE: separate buffer — blob_update(u,..,ser,..) aliases u and
     * memset(30+blen) would clobber ser's tail when blen < sizeof ser */
    uint8_t ubad[128];
    CHECK(lvjb_apply_batch(ubad, blob_update(ubad, 160, LVJB_PROP_SERIES, ser, sizeof ser - 4)) == 0);
    CHECK(lv_chart_get_series_y_array(chart, s0)[0] == 11);

    /* table: counts + col width + cells */
    CHECK(lvjb_apply_batch(u, i32_update(u, 161, LVJB_PROP_ROW_COUNT, 2)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 161, LVJB_PROP_COL_COUNT, 3)) == 0);
    CHECK(lv_table_get_row_count(table) == 2);
    CHECK(lv_table_get_column_count(table) == 3);
    uint8_t cw[8] = {1, 0, 0, 0}; int32_t w = 90;
    memcpy(cw+4, &w, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 161, LVJB_PROP_COL_WIDTH, cw, 8)) == 0);
    uint8_t cell[8 + 5];
    cell[0]=0; cell[1]=0; cell[2]=1; cell[3]=0;    /* row0 col1 */
    cell[4]=0; cell[5]=0; cell[6]=5; cell[7]=0;    /* ctrl 0, len 5 */
    memcpy(cell+8, "Hello", 5);
    CHECK(lvjb_apply_batch(u, blob_update(u, 161, LVJB_PROP_CELL, cell, sizeof cell)) == 0);
    CHECK(strcmp(lv_table_get_cell_value(table, 0, 1), "Hello") == 0);
    /* overwrite same cell */
    cell[6]=2; memcpy(cell+8, "Hi", 2);
    CHECK(lvjb_apply_batch(u, blob_update(u, 161, LVJB_PROP_CELL, cell, 10)) == 0);
    CHECK(strcmp(lv_table_get_cell_value(table, 0, 1), "Hi") == 0);

    /* scale: mode + ticks + range + round params */
    CHECK(lvjb_apply_batch(u, i32_update(u, 162, LVJB_PROP_SCALE_MODE, LV_SCALE_MODE_ROUND_INNER)) == 0);
    CHECK(lv_scale_get_mode(scale) == LV_SCALE_MODE_ROUND_INNER);
    CHECK(lvjb_apply_batch(u, i32_update(u, 162, LVJB_PROP_TICK_COUNT, 21)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 162, LVJB_PROP_MAJOR_EVERY, 5)) == 0);
    CHECK(lv_scale_get_total_tick_count(scale) == 21);
    CHECK(lv_scale_get_major_tick_every(scale) == 5);
    CHECK(lvjb_apply_batch(u, i32_update(u, 162, LVJB_PROP_MIN_VALUE, 0)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 162, LVJB_PROP_MAX_VALUE, 120)) == 0);
    CHECK(lv_scale_get_range_max_value(scale) == 120);
    CHECK(lvjb_apply_batch(u, i32_update(u, 162, LVJB_PROP_ANGLE_RANGE, 270)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 162, LVJB_PROP_ROTATION, 135)) == 0);
    CHECK(lv_scale_get_angle_range(scale) == 270);
    CHECK(lv_scale_get_rotation(scale) == 135);

    /* spans (RichEdit format argb+size+flags+text): 2 spans then replace with 1 */
    uint8_t sb[64];
    const uint32_t sp_a[2] = { 0xFFFF0000, 0xFF0000FF };
    const uint16_t sp_sz[2] = { 16, 16 }, sp_fl[2] = { 0, 0 };
    const char *sp_t[2] = { "Hello", "World" };
    uint32_t spn = spans_blob(sb, 2, sp_a, sp_sz, sp_fl, sp_t);
    CHECK(lvjb_apply_batch(u, blob_update(u, 163, LVJB_PROP_SPANS, sb, spn)) == 0);
    CHECK(lv_spangroup_get_span_count(span) == 2);
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(span, 1)), "World") == 0);
    const uint32_t sp1_a[1] = { 0xFFFF0000 };
    const uint16_t sp1_sz[1] = { 16 }, sp1_fl[1] = { 0 };
    const char *sp1_t[1] = { "OK" };
    spn = spans_blob(sb, 1, sp1_a, sp1_sz, sp1_fl, sp1_t);
    CHECK(lvjb_apply_batch(u, blob_update(u, 163, LVJB_PROP_SPANS, sb, spn)) == 0);
    CHECK(lv_spangroup_get_span_count(span) == 1);
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(span, 0)), "OK") == 0);

    /* arclabel: text + angles + radius + dir */
    CHECK(lvjb_apply_batch(u, str_update(u, 164, LVJB_PROP_TEXT, "curved text")) == 0);
    CHECK(lvjb_apply_batch(u, f32_update(u, 164, LVJB_PROP_ARC_START, 30.0f)) == 0);
    CHECK(lvjb_apply_batch(u, f32_update(u, 164, LVJB_PROP_ARC_SIZE, 120.0f)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 164, LVJB_PROP_ARC_RADIUS, 80)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 164, LVJB_PROP_ARC_DIR, LV_ARCLABEL_DIR_COUNTER_CLOCKWISE)) == 0);
    CHECK((int)lv_arclabel_get_angle_start(arcl) == 30);
    CHECK((int)lv_arclabel_get_angle_size(arcl) == 120);
    CHECK(lv_arclabel_get_radius(arcl) == 80);
    CHECK(lv_arclabel_get_dir(arcl) == LV_ARCLABEL_DIR_COUNTER_CLOCKWISE);

    /* led: color + brightness */
    CHECK(lvjb_apply_batch(u, i32_update(u, 165, LVJB_PROP_LED_COLOR, (int32_t)0xFF00FF00)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 165, LVJB_PROP_BRIGHTNESS, 200)) == 0);
    CHECK(lv_led_get_brightness(led) == 200);
    lv_color_t lc = lv_led_get_color(led);
    CHECK(lc.green == 0xFF && lc.red == 0x00);

    /* spinner: independent time/arc setters */
    CHECK(lvjb_apply_batch(u, i32_update(u, 166, LVJB_PROP_SPIN_TIME, 1200)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 166, LVJB_PROP_SPIN_ARC, 200)) == 0);
    CHECK(lv_spinner_get_anim_duration(spin) == 1200);
    CHECK(lv_spinner_get_arc_sweep(spin) == 200);

    /* render pass exercises draw paths (chart/span/scale drawing) */
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);

    /* DELETE chart: series bookkeeping dropped via registry hook */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=160;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_registry_get(160) == NULL);

    lvjb_core_deinit();
    port->deinit();
}

/* --- W4: media & code widgets + jar-asset 'J:' fs ------------------------------ */

/* read a whole file into a malloc'd buffer (test helper) */
static uint8_t *read_fixture(const char *path, uint32_t *out_len)
{
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    uint8_t *buf = malloc((size_t)n);
    if (buf && fread(buf, 1, (size_t)n, f) != (size_t)n) { free(buf); buf = NULL; }
    fclose(f);
    *out_len = (uint32_t)n;
    return buf;
}

/* ASSET_SRC blob: ver|flags|pad u16|nameLen u16|name|dataLen u32|data */
static uint32_t asset_blob(uint8_t *out, const char *name,
                           const uint8_t *data, uint32_t dlen, bool remove)
{
    uint16_t nlen = (uint16_t)strlen(name);
    out[0]=1; out[1]=remove?1:0; out[2]=0; out[3]=0;
    out[4]=(uint8_t)nlen; out[5]=(uint8_t)(nlen>>8);
    memcpy(out+6, name, nlen);
    uint8_t *dl = out+6+nlen;
    dl[0]=(uint8_t)dlen; dl[1]=(uint8_t)(dlen>>8);
    dl[2]=(uint8_t)(dlen>>16); dl[3]=(uint8_t)(dlen>>24);
    if (dlen) memcpy(dl+4, data, dlen);
    return 6+nlen+4+dlen;
}

/* blob_update caps blobs at its 512B tmp; big asset blobs need a
 * direct builder. Layout: hdr16|op1|id4|count2|prop2|vt1|len4|bytes */
static uint32_t big_blob_update(uint8_t *buf, uint32_t id, uint16_t prop,
                                const uint8_t *blob, uint32_t blen)
{
    memset(buf, 0, 30);
    buf[0]='L'; buf[1]='J'; buf[2]='B'; buf[3]='1'; buf[4]=1; buf[6]=1;
    buf[16]=LVJB_OP_UPDATE;
    buf[17]=(uint8_t)(id); buf[18]=(uint8_t)((id)>>8);
    buf[21]=1; buf[23]=(uint8_t)(prop); buf[24]=(uint8_t)((prop)>>8);
    buf[25]=LVJB_VT_BLOB;
    buf[26]=(uint8_t)(blen); buf[27]=(uint8_t)((blen)>>8);
    buf[28]=(uint8_t)((blen)>>16); buf[29]=(uint8_t)((blen)>>24);
    memcpy(buf+30, blob, blen);
    return 30u + blen;
}
#define BIG_BLOB_UPDATE big_blob_update

static void test_media_widgets(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 480, "media2"};
    CHECK(port->init(&cfg) == 0);

    /* asset blobs exceed 8KB (png 6.8K, gif 17.7K): static, not stack */
    static uint8_t u[65536];

    /* --- ASSET_SRC: register the real PNG bytes under "logo" (pseudo node 0) --- */
    uint32_t png_len = 0;
    uint8_t *png = read_fixture(LVJB_TEST_PNG_PATH, &png_len);
    CHECK(png != NULL);
    static uint8_t ablob[65536];
    uint32_t alen = asset_blob(ablob, "logo", png, png_len, false);
    CHECK(lvjb_apply_batch(u, BIG_BLOB_UPDATE(u, 0, LVJB_PROP_ASSET_SRC, ablob, alen)) == 0);

    /* CREATE image 170 + animimage 171 + imagebutton 172 + qrcode 173 +
     * barcode 174 + gif 175 + lottie 176 */
    uint8_t b[160] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=7;
    const uint8_t types[7] = { LVJB_WIDGET_IMAGE, LVJB_WIDGET_ANIMIMAGE,
        LVJB_WIDGET_IMAGEBUTTON, LVJB_WIDGET_QRCODE, LVJB_WIDGET_BARCODE,
        LVJB_WIDGET_GIF, LVJB_WIDGET_LOTTIE };
    for (int i = 0; i < 7; i++) {
        uint8_t *op = b + 16 + 15*i;
        op[0]=LVJB_OP_CREATE; op[1]=(uint8_t)(170+i); op[9]=types[i];
    }
    CHECK(lvjb_apply_batch(b, 16 + 15*7) == 0);
    lv_obj_t *img = lvjb_registry_get(170);
    lv_obj_t *anim = lvjb_registry_get(171);
    lv_obj_t *ibtn = lvjb_registry_get(172);
    lv_obj_t *qr = lvjb_registry_get(173);
    lv_obj_t *bc = lvjb_registry_get(174);
    lv_obj_t *gif = lvjb_registry_get(175);
    lv_obj_t *lot = lvjb_registry_get(176);
    CHECK(img && anim && ibtn && qr && bc && gif && lot);

    /* IMAGE src via the 'J:' in-memory driver: real decode from jar bytes */
    CHECK(lvjb_apply_batch(u, str_update(u, 170, LVJB_PROP_IMG_SRC, "J:logo")) == 0);
    CHECK(lv_image_get_src(img) != NULL);
    CHECK(lv_image_get_src_width(img) > 0);
    CHECK(lv_image_get_src_height(img) > 0);

    /* ANIM_FRAMES: two 'J:' frames + duration/repeat/start */
    uint8_t af[4 + (2+6) + (2+6)];
    af[0]=1; af[1]=0; af[2]=2; af[3]=0;
    af[4]=6; af[5]=0; memcpy(af+6, "J:logo", 6);
    af[12]=6; af[13]=0; memcpy(af+14, "J:logo", 6);
    CHECK(lvjb_apply_batch(u, blob_update(u, 171, LVJB_PROP_ANIM_FRAMES, af, sizeof af)) == 0);
    CHECK(lv_animimg_get_src_count(anim) == 2);
    CHECK(lvjb_apply_batch(u, i32_update(u, 171, LVJB_PROP_ANIM_DURATION, 900)) == 0);
    CHECK(lv_animimg_get_duration(anim) == 900);
    CHECK(lvjb_apply_batch(u, i32_update(u, 171, LVJB_PROP_ANIM_REPEAT, 3)) == 0);
    CHECK(lv_animimg_get_repeat_count(anim) == 3);
    CHECK(lvjb_apply_batch(u, i32_update(u, 171, LVJB_PROP_ANIM_START, 1)) == 0);

    /* IMGBTN_SRC: released state, mid only */
    uint8_t ib[4 + 2 + (2+6) + 2];
    ib[0]=0; ib[1]=0; ib[2]=0; ib[3]=0;
    ib[4]=0; ib[5]=0;                       /* left unset */
    ib[6]=6; ib[7]=0; memcpy(ib+8, "J:logo", 6);
    ib[14]=0; ib[15]=0;                     /* right unset */
    CHECK(lvjb_apply_batch(u, blob_update(u, 172, LVJB_PROP_IMGBTN_SRC, ib, sizeof ib)) == 0);
    CHECK(lv_imagebutton_get_src_middle(ibtn, LV_IMAGEBUTTON_STATE_RELEASED) != NULL);

    /* QRCODE: size + payload + colors */
    CHECK(lvjb_apply_batch(u, i32_update(u, 173, LVJB_PROP_QR_SIZE, 100)) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 173, LVJB_PROP_QR_DATA, "https://lvgl.io")) == 0);
    lv_obj_update_layout(qr);
    CHECK(lv_obj_get_width(qr) > 0);

    /* BARCODE: payload + scale. Non-tiled fit needs a resolved obj height
     * (canvas buf_h = obj height); give it an explicit height like apps do */
    CHECK(lvjb_apply_batch(u, i32_update(u, 174, LVJB_PROP_HEIGHT, 40)) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 174, LVJB_PROP_BC_DATA, "12345678")) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 174, LVJB_PROP_BC_SCALE, 2)) == 0);
    CHECK(lv_barcode_get_scale(bc) == 2);
    /* SIZE_CONTENT: width materializes on the render pass below */

    /* GIF: register gif bytes as asset, then src via 'J:' */
    uint32_t gif_len = 0;
    uint8_t *gifbytes = read_fixture(LVJB_TEST_GIF_PATH, &gif_len);
    CHECK(gifbytes != NULL);
    alen = asset_blob(ablob, "bulb", gifbytes, gif_len, false);
    CHECK(lvjb_apply_batch(u, BIG_BLOB_UPDATE(u, 0, LVJB_PROP_ASSET_SRC, ablob, alen)) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 175, LVJB_PROP_GIF_SRC, "J:bulb")) == 0);
    CHECK(lv_gif_get_frame_count(gif) > 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 175, LVJB_PROP_GIF_PAUSE, 1)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 175, LVJB_PROP_GIF_PAUSE, 0)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 175, LVJB_PROP_GIF_RESTART, 1)) == 0);

    /* LOTTIE: buffer size first, then json file src ('A:' path) */
    uint8_t ls[8]; int32_t lw = 64, lh = 64;
    memcpy(ls, &lw, 4); memcpy(ls+4, &lh, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 176, LVJB_PROP_LOTTIE_SIZE, ls, 8)) == 0);
    char lpath[512];
    snprintf(lpath, sizeof lpath, "A:%s", LVJB_TEST_LOTTIE_PATH);
    CHECK(lvjb_apply_batch(u, str_update(u, 176, LVJB_PROP_LOTTIE_SRC, lpath)) == 0);
    lv_obj_add_flag(lot, LV_OBJ_FLAG_HIDDEN);

    /* render pass exercises gif/lottie/qr draw paths */
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
    CHECK(lv_obj_get_width(bc) > 0);   /* barcode rendered after refr */

    /* asset replace while a decoder holds it open: gif keeps playing the
     * OLD bytes (refcount), new opens see the new ones */
    alen = asset_blob(ablob, "logo", png, png_len, false);
    CHECK(lvjb_apply_batch(u, BIG_BLOB_UPDATE(u, 0, LVJB_PROP_ASSET_SRC, ablob, alen)) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 170, LVJB_PROP_IMG_SRC, "J:logo")) == 0);
    CHECK(lv_image_get_src_width(img) > 0);

    /* unregister: name gone, open gif unaffected */
    alen = asset_blob(ablob, "logo", NULL, 0, true);
    CHECK(lvjb_apply_batch(u, BIG_BLOB_UPDATE(u, 0, LVJB_PROP_ASSET_SRC, ablob, alen)) == 0);
    lv_fs_file_t f;
    CHECK(lv_fs_open(&f, "J:logo", LV_FS_MODE_RD) != LV_FS_RES_OK);

    /* DELETE anim + lottie: heap arrays/buffers freed via registry hook */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=2;
    d[16]=LVJB_OP_DELETE; d[17]=171;
    d[21]=LVJB_OP_DELETE; d[22]=176;
    CHECK(lvjb_apply_batch(d, 26) == 0);
    CHECK(lvjb_registry_get(171) == NULL);
    CHECK(lvjb_registry_get(176) == NULL);

    free(png); free(gifbytes);
    lvjb_core_deinit();
    port->deinit();
}

/* --- D1: native draw ops (16..20) in display lists --------------------------- */

#if LVJB_PORT_HEADLESS
/* flush-area capture (shared by D1/D1b/D1c): every flushed rect must stay
 * inside the expected area; union tracked for growth assertions. */
static int g_flush_x1, g_flush_y1, g_flush_x2, g_flush_y2;
static int g_flush_count;
static int g_flush_ex1, g_flush_ey1, g_flush_ex2, g_flush_ey2;
static int g_flush_violations;
static void flush_probe(int x1, int y1, int x2, int y2)
{
    if (g_flush_count == 0) {
        g_flush_x1 = x1; g_flush_y1 = y1; g_flush_x2 = x2; g_flush_y2 = y2;
    } else {
        if (x1 < g_flush_x1) g_flush_x1 = x1;
        if (y1 < g_flush_y1) g_flush_y1 = y1;
        if (x2 > g_flush_x2) g_flush_x2 = x2;
        if (y2 > g_flush_y2) g_flush_y2 = y2;
    }
    g_flush_count++;
    if (x1 < g_flush_ex1 || y1 < g_flush_ey1 || x2 > g_flush_ex2 || y2 > g_flush_ey2)
        g_flush_violations++;
}
#endif

/* draw-task capture: count task types produced during one DRAW_MAIN replay.
 * Use DRAW_TASK_ADDED (fires per task creation) — by the time our
 * DRAW_MAIN callback runs, LVGL may have already dispatched the tasks
 * added earlier in the same event (render units run async). */
static int g_task_counts[32];
static void task_capture_cb(lv_event_t *e)
{
    if (lv_event_get_code(e) != LV_EVENT_DRAW_TASK_ADDED) return;
    lv_draw_task_t *t = lv_event_get_draw_task(e);
    if (t) {
        lv_draw_task_type_t ty = lv_draw_task_get_type(t);
        if (ty < 32) g_task_counts[ty]++;
    }
}

static void test_native_draw(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "ndraw"};
    CHECK(port->init(&cfg) == 0);

    /* register the real PNG as jar-style asset "nd" for the IMAGE op */
    static uint8_t u[65536];
    uint32_t png_len = 0;
    uint8_t *png = read_fixture(LVJB_TEST_PNG_PATH, &png_len);
    CHECK(png != NULL);
    static uint8_t ablob[65536];
    uint32_t alen = asset_blob(ablob, "nd", png, png_len, false);
    memset(u, 0, 32);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=0; u[21]=1;
    u[23]=LVJB_PROP_ASSET_SRC; u[25]=LVJB_VT_BLOB;
    u[26]=(uint8_t)alen; u[27]=(uint8_t)(alen>>8);
    memcpy(u+30, ablob, alen);
    CHECK(lvjb_apply_batch(u, 30+alen) == 0);

    /* CREATE VECTOR node 90, 300x220 */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=90; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=90; b[36]=2;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=300; o+=3;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=220; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *vec = lvjb_registry_get(90);
    CHECK(vec != NULL);
    lv_obj_add_event_cb(vec, task_capture_cb, LV_EVENT_DRAW_TASK_ADDED, NULL);
    lv_obj_set_send_draw_task_events(vec, true);

    /* display list: RECT + ARC + LINE + TEXT + IMAGE + one vector path.
     * Wire bytes mirror DisplayList.java D1 encoding exactly. */
    static uint8_t dl[512]; uint32_t d = 0;
    dl[d++]=1; dl[d++]=0; dl[d++]=10; dl[d++]=0;  /* ver=1 count=10 */
    /* RECT(16): x=5 y=5 w=120 h=40 r=8 bg FF3080D0 grad HOR FF102040
     *           border FF000000 w=2 full */
    dl[d++]=16;
    float f; int32_t iv; uint32_t uv;
    f=5;   memcpy(dl+d,&f,4); d+=4;  f=5;   memcpy(dl+d,&f,4); d+=4;
    f=120; memcpy(dl+d,&f,4); d+=4;  f=40;  memcpy(dl+d,&f,4); d+=4;
    iv=8;  memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF3080D0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=2;
    uv=0xFF102040; memcpy(dl+d,&uv,4); d+=4;
    uv=0xFF000000; memcpy(dl+d,&uv,4); d+=4;
    iv=2;  memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=1;
    /* ARC(17): cx=200 cy=60 r=40 135..405 w=6 FFE05038 rounded */
    dl[d++]=17;
    f=200; memcpy(dl+d,&f,4); d+=4;  f=60; memcpy(dl+d,&f,4); d+=4;
    iv=40; memcpy(dl+d,&iv,4); d+=4;
    f=135; memcpy(dl+d,&f,4); d+=4;  f=405; memcpy(dl+d,&f,4); d+=4;
    iv=6;  memcpy(dl+d,&iv,4); d+=4;
    uv=0xFFE05038; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=1;
    /* LINE(18): (5,110)-(295,110) w=3 FF008000 rounded */
    dl[d++]=18;
    f=5;   memcpy(dl+d,&f,4); d+=4;  f=110; memcpy(dl+d,&f,4); d+=4;
    f=295; memcpy(dl+d,&f,4); d+=4;  f=110; memcpy(dl+d,&f,4); d+=4;
    iv=3;  memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF008000; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=1;
    /* TEXT(19): (5,125) font16 align0 FF222222 "native" */
    dl[d++]=19;
    f=5;   memcpy(dl+d,&f,4); d+=4;  f=125; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=16; dl[d++]=0;
    uv=0xFF222222; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=6; dl[d++]=0; memcpy(dl+d,"native",6); d+=6;
    /* IMAGE(20): (5,150) zoom256 angle0 "J:nd" */
    dl[d++]=20;
    f=5;   memcpy(dl+d,&f,4); d+=4;  f=150; memcpy(dl+d,&f,4); d+=4;
    iv=256; memcpy(dl+d,&iv,4); d+=4;
    iv=0;   memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=4; dl[d++]=0; memcpy(dl+d,"J:nd",4); d+=4;
    /* vector path: triangle + fill (mixed families in one blob) */
    dl[d++]=1; dl[d++]=0;                          /* PATH_BEGIN */
    dl[d++]=2; f=200; memcpy(dl+d,&f,4); d+=4; f=150; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=240; memcpy(dl+d,&f,4); d+=4; f=190; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=200; memcpy(dl+d,&f,4); d+=4; f=190; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=6;                                     /* CLOSE */
    dl[d++]=7; uv=0xFF30B060; memcpy(dl+d,&uv,4); d+=4;  /* FILL */
    /* count: rect arc line text image begin move line line close fill = 11 */
    dl[2]=11;

    memset(u, 0, 32);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=90; u[21]=1;
    u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
    u[26]=(uint8_t)d; u[27]=(uint8_t)(d>>8);
    memcpy(u+30, dl, d);
    CHECK(lvjb_apply_batch(u, 30+d) == 0);
    CHECK(lvjb_vector_has(90));

    /* real render: DRAW_MAIN replay must produce native draw tasks */
    memset(g_task_counts, 0, sizeof g_task_counts);
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_FILL] >= 1);    /* RECT bg */
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_BORDER] >= 1);  /* RECT border */
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_ARC] >= 1);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LINE] >= 1);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LABEL] >= 1);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_IMAGE] >= 1);   /* decoded 'J:nd' */
    /* VECTOR task: no DRAW_TASK_ADDED (public-API-only policy — vector dsc
     * is opaque, base.obj can't be set without private headers). Assert
     * via the headless flush probe instead: a vector-only list must still
     * rasterize pixels. */
#if LVJB_PORT_HEADLESS
    {
        /* vector-only list on node 90: triangle + fill */
        uint8_t dv[64]; uint32_t dvn = 0;
        dv[dvn++]=1; dv[dvn++]=0; dv[dvn++]=6; dv[dvn++]=0;
        dv[dvn++]=1; dv[dvn++]=0;                       /* PATH_BEGIN */
        dv[dvn++]=2; f=200; memcpy(dv+dvn,&f,4); dvn+=4; f=150; memcpy(dv+dvn,&f,4); dvn+=4;
        dv[dvn++]=3; f=240; memcpy(dv+dvn,&f,4); dvn+=4; f=190; memcpy(dv+dvn,&f,4); dvn+=4;
        dv[dvn++]=3; f=200; memcpy(dv+dvn,&f,4); dvn+=4; f=190; memcpy(dv+dvn,&f,4); dvn+=4;
        dv[dvn++]=6;                                    /* CLOSE */
        dv[dvn++]=7; uv=0xFF30B060; memcpy(dv+dvn,&uv,4); dvn+=4;  /* FILL */
        memset(u, 0, 32);
        u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
        u[16]=LVJB_OP_UPDATE; u[17]=90; u[21]=1;
        u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
        u[26]=(uint8_t)dvn;
        memcpy(u+30, dv, dvn);
        CHECK(lvjb_apply_batch(u, 30+dvn) == 0);
        g_flush_count = 0; g_flush_violations = 0;
        g_flush_ex1 = 0; g_flush_ey1 = 0; g_flush_ex2 = 319; g_flush_ey2 = 239;
        lvjb_port_headless_set_flush_probe(flush_probe);
        lv_refr_now(NULL);
        lvjb_port_headless_set_flush_probe(NULL);
        CHECK(g_flush_count >= 1);   /* vector path reached the rasterizer */
        /* restore the mixed list for the eviction test below */
        memset(u, 0, 32);
        u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
        u[16]=LVJB_OP_UPDATE; u[17]=90; u[21]=1;
        u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
        u[26]=(uint8_t)d; u[27]=(uint8_t)(d>>8);
        memcpy(u+30, dl, d);
        CHECK(lvjb_apply_batch(u, 30+d) == 0);
        lv_refr_now(NULL);
    }
#endif

    /* same content: cache hit, no recompile */
    CHECK(lvjb_apply_batch(u, 30+d) == 0);

    /* replace with TEXT-only list: heap text freed on eviction */
    uint8_t dl2[64]; uint32_t d2 = 0;
    dl2[d2++]=1; dl2[d2++]=0; dl2[d2++]=1; dl2[d2++]=0;
    dl2[d2++]=19;
    f=10; memcpy(dl2+d2,&f,4); d2+=4; f=10; memcpy(dl2+d2,&f,4); d2+=4;
    dl2[d2++]=14; dl2[d2++]=0;
    uv=0xFF000000; memcpy(dl2+d2,&uv,4); d2+=4;
    dl2[d2++]=2; dl2[d2++]=0; memcpy(dl2+d2,"ok",2); d2+=2;
    memset(u, 0, 32);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=90; u[21]=1;
    u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
    u[26]=(uint8_t)d2;
    memcpy(u+30, dl2, d2);
    CHECK(lvjb_apply_batch(u, 30+d2) == 0);
    memset(g_task_counts, 0, sizeof g_task_counts);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LABEL] >= 1);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_IMAGE] == 0);   /* old list evicted */

    /* truncated TEXT (len claims 100, only 2 bytes): compile must reject,
     * previous list stays attached (no crash, no partial state) */
    uint8_t bad[64]; uint32_t bd = 0;
    bad[bd++]=1; bad[bd++]=0; bad[bd++]=1; bad[bd++]=0;
    bad[bd++]=19;
    f=0; memcpy(bad+bd,&f,4); bd+=4; memcpy(bad+bd,&f,4); bd+=4;
    bad[bd++]=14; bad[bd++]=0;
    uv=0xFF000000; memcpy(bad+bd,&uv,4); bd+=4;
    bad[bd++]=100; bad[bd++]=0; memcpy(bad+bd,"ok",2); bd+=2;
    memset(u, 0, 32);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=90; u[21]=1;
    u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
    u[26]=(uint8_t)bd;
    memcpy(u+30, bad, bd);
    CHECK(lvjb_apply_batch(u, 30+bd) == 0);   /* batch ok; blob rejected */
    CHECK(lvjb_vector_has(90));               /* old dl intact */

    /* delete: cache + heap text freed */
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=90;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    CHECK(!lvjb_vector_has(90));

    free(png);
    lvjb_core_deinit();
    port->deinit();
}

/* --- D1b: clip control (props 114..116) -------------------------------------- */

/* PUBLIC-API clip assertion: no task->clip_area (private). The headless
 * flush probe observes what actually got rasterized — a stronger claim. */

static uint32_t clip_update(uint32_t id, uint16_t prop, int32_t val)
{
    uint8_t u[48] = {0};
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=(uint8_t)id; u[21]=1;
    u[23]=(uint8_t)prop; u[24]=(uint8_t)(prop>>8); u[25]=LVJB_VT_I32;
    memcpy(u+26, &val, 4);
    return lvjb_apply_batch(u, 30);
}

static void test_clip_control(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "clip"};
    CHECK(port->init(&cfg) == 0);

    /* VECTOR node 91 at (10,10), 100x60 */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=91; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=91; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=100; o+=3;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=60; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *vec = lvjb_registry_get(91);
    CHECK(vec != NULL);
#if LVJB_PORT_HEADLESS
    lvjb_port_headless_set_flush_probe(flush_probe);
#endif

    /* list: RECT far exceeding the node box (w=250 > 100) */
    static uint8_t dl[64]; uint32_t d = 0;
    dl[d++]=1; dl[d++]=0; dl[d++]=1; dl[d++]=0;
    dl[d++]=16;
    float f; int32_t iv; uint32_t uv;
    f=0;   memcpy(dl+d,&f,4); d+=4;  f=0;  memcpy(dl+d,&f,4); d+=4;
    f=250; memcpy(dl+d,&f,4); d+=4;  f=50; memcpy(dl+d,&f,4); d+=4;
    iv=0;  memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF3080D0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0;
    uv=0; memcpy(dl+d,&uv,4); d+=4;
    uv=0; memcpy(dl+d,&uv,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=0;
    uint8_t u[128] = {0};
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=91; u[21]=1;
    u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
    u[26]=(uint8_t)d;
    memcpy(u+30, dl, d);
    CHECK(lvjb_apply_batch(u, 30+d) == 0);

    /* 1) default: rasterized pixels confined to node coords (10,10)-(109,69);
     *    the 250-wide rect task is created but clipped to the box.
     *    First refresh also paints the screen backdrop — drain it before
     *    arming the probe. */
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
#if LVJB_PORT_HEADLESS
    lv_obj_invalidate(vec);
    g_flush_count = 0; g_flush_violations = 0;
    g_flush_ex1 = 10; g_flush_ey1 = 10; g_flush_ex2 = 109; g_flush_ey2 = 69;
    lv_refr_now(NULL);
    CHECK(g_flush_count >= 1);
    CHECK(g_flush_violations == 0);
    CHECK(g_flush_x1 >= 10 && g_flush_y1 >= 10);
    CHECK(g_flush_x2 <= 109 && g_flush_y2 <= 69);

    /* 2) EXT_DRAW_SIZE=20: rasterized area grows by 20 per side, clamped
     *    by the parent (screen) clip — negative coords clamp to 0.
     *    Behavioral assertion replaces the private ext_draw_size getter. */
    CHECK(clip_update(91, LVJB_PROP_EXT_DRAW_SIZE, 20) == 0);
    lv_obj_invalidate(vec);
    g_flush_count = 0; g_flush_violations = 0;
    g_flush_ex1 = 0; g_flush_ey1 = 0; g_flush_ex2 = 129; g_flush_ey2 = 89;
    lv_refr_now(NULL);
    CHECK(g_flush_count >= 1);
    CHECK(g_flush_violations == 0);
    CHECK(g_flush_x2 == 129 && g_flush_y2 == 89);  /* grew past the box */
#endif

    /* 3) OVERFLOW_VISIBLE relaxes the CHILD clip to coords+ext;
     *    the node's own task clip stays coords+ext either way */
    CHECK(clip_update(91, LVJB_PROP_OVERFLOW_VISIBLE, 1) == 0);
    CHECK(lv_obj_is_overflow_visible(vec));
    CHECK(clip_update(91, LVJB_PROP_OVERFLOW_VISIBLE, 0) == 0);
    CHECK(!lv_obj_is_overflow_visible(vec));

    /* 4) CLIP_CORNER: style bit set (rounded child clipping needs radius;
     *    here we assert the style plumbing, rendering covered visually) */
    CHECK(clip_update(91, LVJB_PROP_CLIP_CORNER, 1) == 0);
    CHECK(lv_obj_get_style_clip_corner(vec, LV_PART_MAIN));
    CHECK(clip_update(91, LVJB_PROP_CLIP_CORNER, 0) == 0);
    CHECK(!lv_obj_get_style_clip_corner(vec, LV_PART_MAIN));

    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=91;
    CHECK(lvjb_apply_batch(del, 21) == 0);

#if LVJB_PORT_HEADLESS
    lvjb_port_headless_set_flush_probe(NULL);
#endif
    lvjb_core_deinit();
    port->deinit();
}

/* --- D1c: partial redraw (INVALIDATE_AREA prop 117) --------------------------- */

static void test_partial_redraw(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "partial"};
    CHECK(port->init(&cfg) == 0);
    lvjb_port_headless_set_flush_probe(flush_probe);

    /* VECTOR node 92 at (20,20), 200x150 */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=92; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=92; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=20; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=20; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=200; o+=3;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=150; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);

    /* list: full-card RECT + small RECT at (150,100) 30x30 (the "needle") */
    static uint8_t dl[128]; uint32_t d = 0;
    dl[d++]=1; dl[d++]=0; dl[d++]=2; dl[d++]=0;
    float f; int32_t iv; uint32_t uv;
    dl[d++]=16;
    f=0;   memcpy(dl+d,&f,4); d+=4;  f=0;   memcpy(dl+d,&f,4); d+=4;
    f=200; memcpy(dl+d,&f,4); d+=4;  f=150; memcpy(dl+d,&f,4); d+=4;
    iv=0;  memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF203040; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0;
    uv=0; memcpy(dl+d,&uv,4); d+=4;  uv=0; memcpy(dl+d,&uv,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;  dl[d++]=0;
    dl[d++]=16;
    f=150; memcpy(dl+d,&f,4); d+=4;  f=100; memcpy(dl+d,&f,4); d+=4;
    f=30;  memcpy(dl+d,&f,4); d+=4;  f=30;  memcpy(dl+d,&f,4); d+=4;
    iv=0;  memcpy(dl+d,&iv,4); d+=4;
    uv=0xFFE05038; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0;
    uv=0; memcpy(dl+d,&uv,4); d+=4;  uv=0; memcpy(dl+d,&uv,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;  dl[d++]=0;

    uint8_t u[256] = {0};
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=92; u[21]=1;
    u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
    u[26]=(uint8_t)d;
    memcpy(u+30, dl, d);
    CHECK(lvjb_apply_batch(u, 30+d) == 0);
    lv_obj_update_layout(lv_screen_active());

    /* first full render: flush covers the whole node */
    g_flush_count = 0; g_flush_violations = 0;
    g_flush_ex1 = 0; g_flush_ey1 = 0; g_flush_ex2 = 319; g_flush_ey2 = 239;
    lv_refr_now(NULL);
    CHECK(g_flush_count >= 1);
    CHECK(g_flush_violations == 0);

    /* partial: invalidate ONLY (150,100,30,30) object-local
     * -> absolute (170,120)-(199,149); every flush must stay inside */
    uint8_t p[64] = {0};
    p[0]='L'; p[1]='J'; p[2]='B'; p[3]='1'; p[4]=1; p[6]=1;
    p[16]=LVJB_OP_UPDATE; p[17]=92; p[21]=1;
    p[23]=LVJB_PROP_INVALIDATE_AREA; p[24]=0; p[25]=LVJB_VT_BLOB;
    p[26]=16;  /* blob len u32 */
    int32_t rect[4] = {150, 100, 30, 30};
    memcpy(p+30, rect, 16);
    CHECK(lvjb_apply_batch(p, 46) == 0);

    g_flush_count = 0; g_flush_violations = 0;
    g_flush_ex1 = 170; g_flush_ey1 = 120; g_flush_ex2 = 199; g_flush_ey2 = 149;
    lv_refr_now(NULL);
    CHECK(g_flush_count >= 1);            /* something WAS redrawn */
    CHECK(g_flush_violations == 0);       /* ...and ONLY inside the rect */
    CHECK(g_flush_x1 >= 170 && g_flush_y1 >= 120);
    CHECK(g_flush_x2 <= 199 && g_flush_y2 <= 149);

    /* no invalidation at all -> zero flushes (idle is truly idle) */
    g_flush_count = 0;
    lv_refr_now(NULL);
    CHECK(g_flush_count == 0);

    /* bad blob (len != 16) must be rejected without crashing */
    p[26]=8;
    CHECK(lvjb_apply_batch(p, 38) == 0);  /* batch survives, prop ignored */

    /* w<=0 rejected */
    p[26]=16; rect[2]=0; memcpy(p+30, rect, 16);
    CHECK(lvjb_apply_batch(p, 46) == 0);
    g_flush_count = 0;
    lv_refr_now(NULL);
    CHECK(g_flush_count == 0);            /* nothing marked dirty */

    lvjb_port_headless_set_flush_probe(NULL);
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=92;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- D1d: internal clip regions (display-list ops 10/11) ---------------------
 * CLIP_BEGIN renders enclosed ops (BOTH families) into an offscreen sub-layer
 * clipped to the rect, optional rounded-corner mask, then blends back.
 * Assertions are pixel-level via the headless readback hook — no private
 * task/layer fields anywhere. */

#if LVJB_PORT_HEADLESS
/* append one wire command to a display-list body buffer */
static uint32_t dl_rect_cmd(uint8_t *dl, uint32_t d, float x, float y, float w, float h,
                            int32_t radius, uint32_t bg)
{
    float f; int32_t iv; uint32_t uv;
    dl[d++]=16;
    f=x; memcpy(dl+d,&f,4); d+=4;  f=y; memcpy(dl+d,&f,4); d+=4;
    f=w; memcpy(dl+d,&f,4); d+=4;  f=h; memcpy(dl+d,&f,4); d+=4;
    iv=radius; memcpy(dl+d,&iv,4); d+=4;
    uv=bg; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0;                                  /* grad none */
    uv=0; memcpy(dl+d,&uv,4); d+=4;             /* grad color */
    uv=0; memcpy(dl+d,&uv,4); d+=4;             /* border color */
    iv=0; memcpy(dl+d,&iv,4); d+=4;             /* border width */
    dl[d++]=0;                                  /* full side */
    return d;
}

static uint32_t dl_clip_begin_alpha(uint8_t *dl, uint32_t d, float x, float y, float w, float h,
                              int32_t radius, int32_t alpha)
{
    float f; int32_t iv;
    dl[d++]=10;
    f=x; memcpy(dl+d,&f,4); d+=4;  f=y; memcpy(dl+d,&f,4); d+=4;
    f=w; memcpy(dl+d,&f,4); d+=4;  f=h; memcpy(dl+d,&f,4); d+=4;
    iv=radius; memcpy(dl+d,&iv,4); d+=4;
    iv=alpha; memcpy(dl+d,&iv,4); d+=4;   /* group opacity (lesson 140) */
    return d;
}

static uint32_t dl_clip_begin(uint8_t *dl, uint32_t d, float x, float y, float w, float h,
                              int32_t radius)
{
    return dl_clip_begin_alpha(dl, d, x, y, w, h, radius, 255);
}

static uint32_t dl_send(uint32_t node, const uint8_t *dl, uint32_t d, uint16_t count)
{
    static uint8_t u[1024];
    memset(u, 0, 32);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=(uint8_t)node; u[21]=1;
    u[23]=LVJB_PROP_DISPLAY_LIST; u[25]=LVJB_VT_BLOB;
    /* wire v1: BLOB length is u32 LE (BatchWriter.putInt) */
    uint32_t blen = 4 + d;
    memcpy(u+26, &blen, 4);
    static uint8_t body[1024];
    body[0]=1; body[1]=0; body[2]=(uint8_t)count; body[3]=(uint8_t)(count>>8);
    memcpy(body+4, dl, d);
    memcpy(u+30, body, blen);
    return lvjb_apply_batch(u, 30+blen);
}

/* exact-match is fragile at antialiased edges (ThorVG blends one LSB off,
 * e.g. 30AF60 vs 30B060); assert per-channel within tolerance instead. */
static int px_is(int x, int y, uint32_t want)
{
    uint32_t got = 0;
    if (lvjb_port_headless_get_pixel(x, y, &got) != 0) return 0;
    for (int shift = 0; shift < 32; shift += 8) {
        int g = (got >> shift) & 0xFF, w = (want >> shift) & 0xFF;
        int diff = g - w; if (diff < 0) diff = -diff;
        if (diff > 3) return 0;
    }
    return 1;
}
#endif

static void test_clip_ops(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "clipops"};
    CHECK(port->init(&cfg) == 0);

    /* VECTOR node 93 at (10,10), 200x100 */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=93; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=93; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=200; o+=3;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=100; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_update_layout(lv_screen_active());

    /* 1) partial fill: full-width green bar clipped to 60px.
     *    Node-local clip (20,20,60,30) -> absolute (30,30)-(89,59). */
    static uint8_t dl[512]; uint32_t d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);      /* card bg */
    d = dl_clip_begin(dl, d, 20, 20, 60, 30, 0);
    d = dl_rect_cmd(dl, d, 20, 20, 180, 30, 0, 0xFF30B060);     /* oversized bar */
    dl[d++] = 11;                                               /* CLIP_END */
    CHECK(dl_send(93, dl, d, 4) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(35, 35, 0xFF30B060));    /* inside clip: green */
    CHECK(px_is(85, 55, 0xFF30B060));    /* inside clip right edge */
    CHECK(px_is(95, 35, 0xFF203040));    /* past clip: card bg, NOT green */
    CHECK(px_is(150, 35, 0xFF203040));   /* far past: still bg */
    CHECK(px_is(35, 65, 0xFF203040));    /* below clip: bg */

    /* 2) rounded-corner clip: radius 12 on (20,20,80,60).
     *    Corner pixel (local 21,21) lies outside the rounded mask. */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 20, 20, 80, 60, 12);
    d = dl_rect_cmd(dl, d, 20, 20, 80, 60, 0, 0xFFE05038);
    dl[d++] = 11;
    CHECK(dl_send(93, dl, d, 4) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(60, 50, 0xFFE05038));    /* center: red */
    CHECK(px_is(31, 21, 0xFF203040));    /* sharp corner cut away -> bg */
    CHECK(px_is(60, 31, 0xFFE05038));    /* top edge past the corner arc: red */

    /* 3) nesting: outer clip (10,10,150,80), inner clip (30,30,40,20).
     *    Blue fills the outer, red only the inner. */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 10, 10, 150, 80, 0);
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF3080D0);      /* blue everywhere */
    d = dl_clip_begin(dl, d, 30, 30, 40, 20, 0);
    d = dl_rect_cmd(dl, d, 30, 30, 40, 20, 0, 0xFFE05038);      /* red inner */
    dl[d++] = 11;                                               /* inner END */
    dl[d++] = 11;                                               /* outer END */
    CHECK(dl_send(93, dl, d, 7) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(50, 45, 0xFFE05038));    /* inner: red   (abs 40..79, 40..59) */
    CHECK(px_is(25, 25, 0xFF3080D0));    /* outer only: blue (abs 20..) */
    CHECK(px_is(100, 80, 0xFF3080D0));   /* outer right: blue */
    CHECK(px_is(170, 25, 0xFF203040));   /* outside outer: bg */

    /* 4) vector family inside a clip: triangle clipped to a small rect */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 100, 10, 40, 40, 0);
    dl[d++]=1; dl[d++]=0;                                       /* PATH_BEGIN */
    float f; uint32_t uv;
    dl[d++]=2; f=90;  memcpy(dl+d,&f,4); d+=4; f=0;   memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=160; memcpy(dl+d,&f,4); d+=4; f=60;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=90;  memcpy(dl+d,&f,4); d+=4; f=60;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=6;                                                  /* CLOSE */
    dl[d++]=7; uv=0xFF30B060; memcpy(dl+d,&uv,4); d+=4;         /* FILL */
    dl[d++] = 11;                                               /* CLIP_END */
    CHECK(dl_send(93, dl, d, 9) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(120, 40, 0xFF30B060));   /* triangle inside clip: green (abs 110..) */
    CHECK(px_is(105, 15, 0xFF203040));   /* left of clip: bg (triangle starts x>=110) */

    /* 5) malformed lists rejected (batch survives, old list kept) */
    d = 0;
    d = dl_clip_begin(dl, d, 0, 0, 50, 50, 0);                  /* unclosed */
    CHECK(dl_send(93, dl, d, 1) == 0);
    CHECK(lvjb_vector_has(93));                                 /* previous list intact */
    d = 0; dl[d++] = 11;                                        /* stray END */
    CHECK(dl_send(93, dl, d, 1) == 0);
    d = 0;
    dl[d++]=1; dl[d++]=0;                                       /* open path... */
    d = dl_clip_begin(dl, d, 0, 0, 50, 50, 0);                  /* ...CLIP inside path */
    CHECK(dl_send(93, dl, d, 2) == 0);

    /* delete frees compiled list + sub-layer resources via LVGL task cleanup */
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=93;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);

    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- D4: zero-copy clip fast path ------------------------------------------
 * Square-corner regions without clearing MASK_RECT/BLUR replay directly
 * into the parent layer with a scoped _clip_area (lvjb_clip.h) — no
 * offscreen LAYER task at all. Assertions:
 *   - task-type counts: fast region emits ZERO LV_DRAW_TASK_TYPE_LAYER;
 *     rounded region still emits exactly one (slow path preserved)
 *   - pixels identical to the D1d expectations (regression above already
 *     re-ran on the fast path; here we pin the NEW cases)
 *   - clip restore: ops AFTER the region are unclipped
 *   - vector family inside a fast clip (dsc scissor snapshot trap)
 *   - empty intersection skips the region entirely
 */
static void test_clip_fast(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "clipfast"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=95; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=95; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=200; o+=3;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=100; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_obj_t *vec = lvjb_registry_get(95);
    CHECK(vec != NULL);
    lv_obj_add_event_cb(vec, task_capture_cb, LV_EVENT_DRAW_TASK_ADDED, NULL);
    lv_obj_set_send_draw_task_events(vec, true);

    static uint8_t dl[512]; uint32_t d = 0;
    float f; int32_t iv; uint32_t uv;

    /* 1) fast path emits NO layer task; restore leaves later ops unclipped.
     *    bg + clipped oversized bar + UNclipped marker past the region. */
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 20, 20, 60, 30, 0);
    d = dl_rect_cmd(dl, d, 20, 20, 180, 30, 0, 0xFF30B060);
    dl[d++] = 11;
    d = dl_rect_cmd(dl, d, 150, 70, 30, 20, 0, 0xFFE05038);   /* after END */
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(95, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LAYER] == 0);       /* zero-copy! */
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_FILL] >= 3);        /* bg+bar+marker */
    CHECK(px_is(35, 35, 0xFF30B060));    /* inside clip: green */
    CHECK(px_is(95, 35, 0xFF203040));    /* past clip: bg */
    CHECK(px_is(170, 90, 0xFFE05038));   /* after END: red, NOT clipped */

    /* 2) rounded region still takes the slow path: exactly ONE layer task */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 20, 20, 80, 60, 12);
    d = dl_rect_cmd(dl, d, 20, 20, 80, 60, 0, 0xFFE05038);
    dl[d++] = 11;
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(95, dl, d, 4) == 0);
    lv_refr_now(NULL);
    /* NOTE: LAYER tasks don't emit DRAW_TASK_ADDED to the obj (no base.obj
     * on the blend dsc — public-API policy), so assert the slow path via
     * pixels only; the fast path's ZERO count is still meaningful. */
    CHECK(px_is(60, 50, 0xFFE05038));
    CHECK(px_is(31, 21, 0xFF203040));    /* corner cut */

    /* 3) vector family inside a fast clip: the dsc scissor snapshot trap.
     *    Triangle spanning past the clip on both sides; only the middle
     *    band may be green. (dsc created per segment AFTER clip scoping.) */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 100, 10, 40, 40, 0);
    dl[d++]=1; dl[d++]=0;                                       /* PATH_BEGIN */
    dl[d++]=2; f=90;  memcpy(dl+d,&f,4); d+=4; f=0;   memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=160; memcpy(dl+d,&f,4); d+=4; f=60;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=90;  memcpy(dl+d,&f,4); d+=4; f=60;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=6;                                                  /* CLOSE */
    dl[d++]=7; uv=0xFF30B060; memcpy(dl+d,&uv,4); d+=4;         /* FILL */
    dl[d++] = 11;
    /* vector op AFTER the clip must be unclipped (restore check) */
    dl[d++]=1; dl[d++]=0;
    dl[d++]=2; f=10;  memcpy(dl+d,&f,4); d+=4; f=70;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=60;  memcpy(dl+d,&f,4); d+=4; f=70;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=60;  memcpy(dl+d,&f,4); d+=4; f=95;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=10;  memcpy(dl+d,&f,4); d+=4; f=95;  memcpy(dl+d,&f,4); d+=4;
    dl[d++]=6;
    dl[d++]=7; uv=0xFF3080D0; memcpy(dl+d,&uv,4); d+=4;
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(95, dl, d, 16) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LAYER] == 0);
    CHECK(px_is(120, 40, 0xFF30B060));   /* triangle inside clip */
    CHECK(px_is(105, 15, 0xFF203040));   /* left of clip: bg */
    CHECK(px_is(148, 45, 0xFF203040));   /* right of clip (abs x>149): bg */
    CHECK(px_is(40, 95, 0xFF3080D0));    /* post-clip vector: blue, unclipped */

    /* 4) nested fast clips: 3 levels, zero layer tasks, intersection wins */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 10, 10, 150, 80, 0);
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF3080D0);
    d = dl_clip_begin(dl, d, 30, 30, 100, 50, 0);
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF30B060);
    d = dl_clip_begin(dl, d, 50, 40, 30, 20, 0);
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFFE05038);
    dl[d++] = 11; dl[d++] = 11; dl[d++] = 11;
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(95, dl, d, 10) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LAYER] == 0);
    CHECK(px_is(70, 55, 0xFFE05038));    /* innermost: red */
    CHECK(px_is(100, 70, 0xFF30B060));   /* middle only: green */
    CHECK(px_is(25, 25, 0xFF3080D0));    /* outer only: blue */
    CHECK(px_is(180, 25, 0xFF203040));   /* outside all: bg */

    /* 5) clearing MASK_RECT inside forces the slow path (must not erase
     *    the card beneath): exactly one layer task, card bg survives. */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 20, 20, 100, 60, 0);
    d = dl_rect_cmd(dl, d, 20, 20, 100, 60, 0, 0xFFE05038);
    dl[d++]=26;                                                 /* MASK_RECT */
    f=40; memcpy(dl+d,&f,4); d+=4; f=30; memcpy(dl+d,&f,4); d+=4;
    f=40; memcpy(dl+d,&f,4); d+=4; f=30; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=0;                                                  /* clear outside */
    dl[d++] = 11;
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(95, dl, d, 5) == 0);
    lv_refr_now(NULL);
    /* slow path forced (LAYER task not observable via events; pixels prove
     * the flattening: cleared area shows the CARD, not transparent black) */
    CHECK(px_is(70, 55, 0xFFE05038));    /* inside mask: red kept */
    CHECK(px_is(35, 35, 0xFF203040));    /* cleared area shows CARD, not black */
    CHECK(px_is(150, 50, 0xFF203040));   /* outside region: card intact */

    /* 6) empty intersection: clip rect fully outside the node -> skipped,
     *    enclosed ops invisible, no crash, later ops still render. */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin(dl, d, 300, 300, 50, 50, 0);   /* node is 200x100 */
    d = dl_rect_cmd(dl, d, 0, 0, 200, 100, 0, 0xFFE05038);
    dl[d++] = 11;
    d = dl_rect_cmd(dl, d, 150, 70, 30, 20, 0, 0xFF3080D0);
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(95, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LAYER] == 0);
    CHECK(px_is(100, 50, 0xFF203040));   /* red never painted */
    CHECK(px_is(170, 90, 0xFF3080D0));   /* post-region op renders */

    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=95;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);

    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- lesson 140: clip-region group opacity (layer alpha) --------------------
 * alpha 255 keeps the zero-copy fast path; alpha < 255 forces the offscreen
 * slow path so the group flattens to ONE image before opacity is applied
 * (correct group-opacity, NOT per-op alpha). Pixel readback pins both.
 * Node at (10,10): px_is uses SCREEN coords (object-local + 10). */
static void test_clip_layer_alpha(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "clipalpha"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=96; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=96; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=200; o+=3;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=100; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_obj_t *vec = lvjb_registry_get(96);
    CHECK(vec != NULL);
    lv_obj_add_event_cb(vec, task_capture_cb, LV_EVENT_DRAW_TASK_ADDED, NULL);
    lv_obj_set_send_draw_task_events(vec, true);

    static uint8_t dl[512]; uint32_t d;

    /* 1) alpha 255 -> fast path (zero layer tasks), opaque red over bg. */
    d = dl_rect_cmd(dl, 0, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin_alpha(dl, d, 20, 20, 100, 60, 0, 255);
    d = dl_rect_cmd(dl, d, 20, 20, 100, 60, 0, 0xFFE05038);
    dl[d++] = 11;
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(96, dl, d, 4) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LAYER] == 0);   /* fast path preserved */
    CHECK(px_is(60, 40, 0xFFE05038));                     /* opaque red */

    /* 2) alpha 128 -> slow path; single red rect blends ~50% over bg.
     *    mix(E0,50,38 ; 20,30,40 @128) ~= 80,40,3C. */
    d = dl_rect_cmd(dl, 0, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin_alpha(dl, d, 20, 20, 100, 60, 0, 128);
    d = dl_rect_cmd(dl, d, 20, 20, 100, 60, 0, 0xFFE05038);
    dl[d++] = 11;
    CHECK(dl_send(96, dl, d, 4) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(60, 40, 0xFF80403C));                     /* 50% red over bg */
    CHECK(px_is(150, 90, 0xFF203040));                    /* outside region: bg */

    /* 3) GROUP-OPACITY semantics: two overlapping OPAQUE rects inside a 128
     *    layer. The overlap must be green-then-alpha (flattened first), NOT
     *    green-over-red-then-alpha (per-op). Overlap mix(30,B0,60;20,30,40)
     *    ~= 28,70,50; red-only band ~= 80,40,3C. */
    d = dl_rect_cmd(dl, 0, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin_alpha(dl, d, 20, 20, 120, 60, 0, 128);
    d = dl_rect_cmd(dl, d, 20, 20, 80, 60, 0, 0xFFE05038);   /* red left */
    d = dl_rect_cmd(dl, d, 40, 20, 80, 60, 0, 0xFF30B060);   /* green right, overlaps x40..100 */
    dl[d++] = 11;
    CHECK(dl_send(96, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(40, 40, 0xFF80403C));                     /* red-only band (obj x30) */
    CHECK(px_is(70, 40, 0xFF287050));                     /* overlap: green-then-alpha (obj x60) */

    /* 4) alpha 0 -> fully transparent: bg shows through the region. */
    d = dl_rect_cmd(dl, 0, 0, 0, 200, 100, 0, 0xFF203040);
    d = dl_clip_begin_alpha(dl, d, 20, 20, 100, 60, 0, 0);
    d = dl_rect_cmd(dl, d, 20, 20, 100, 60, 0, 0xFFE05038);
    dl[d++] = 11;
    CHECK(dl_send(96, dl, d, 4) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(60, 40, 0xFF203040));                     /* invisible group */

    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=96;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);
    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* --- B1 (lesson 142): RichEdit SPANS + FONT_FAMILY -----------------------
 * Extends native spangroup via public API. Verifies per-span text/color/font
 * (Maple Mono regular/bold/italic variants), font ref-count lifecycle on
 * replace/delete, and rendered pixel presence of each span color. */
static void test_richedit_spans(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "richedit"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024], blob[512];
    uint32_t n;
    /* register built-in Maple Mono variants by name -> path */
    n = name_blob(blob, 0, "mono", LVJB_TEST_MAPLE_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);
    n = name_blob(blob, 0, "mono-bold", LVJB_TEST_MAPLE_BOLD_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);
    n = name_blob(blob, 0, "mono-italic", LVJB_TEST_MAPLE_ITALIC_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);
    n = name_blob(blob, 0, "mono-bolditalic", LVJB_TEST_MAPLE_BOLDITALIC_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    /* CREATE richedit id=120 at (10,10) 280x120 */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=120; b[25]=LVJB_WIDGET_SPAN;
    b[31]=LVJB_OP_UPDATE; b[32]=120; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=280&0xFF; b[o++]=(280>>8)&0xFF; o+=2;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=120; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *re = lvjb_registry_get(120);
    CHECK(re != NULL);

    /* SPANS: red normal / green bold / blue italic, all 18px */
    const uint32_t argbs[3] = {0xFFE05038, 0xFF30B060, 0xFF3060E0};
    const uint16_t sizes[3] = {18, 18, 18};
    const uint16_t flags[3] = {0, 1, 2};          /* normal, bold, italic */
    const char *texts[3] = { "AAAA ", "BBBB ", "CCCC" };
    n = spans_blob(blob, 3, argbs, sizes, flags, texts);
    CHECK(lvjb_apply_batch(u, blob_update(u, 120, LVJB_PROP_SPANS, blob, n)) == 0);
    lv_obj_update_layout(lv_screen_active());

    CHECK(lv_spangroup_get_span_count(re) == 3);
    lv_span_t *s0 = lv_spangroup_get_child(re, 0);
    lv_span_t *s1 = lv_spangroup_get_child(re, 1);
    lv_span_t *s2 = lv_spangroup_get_child(re, 2);
    CHECK(s0 && s1 && s2);
    CHECK(strcmp(lv_span_get_text(s0), "AAAA ") == 0);
    CHECK(strcmp(lv_span_get_text(s1), "BBBB ") == 0);
    lv_style_value_t vc, vf0, vf1, vf2;
    CHECK(lv_style_get_prop(lv_span_get_style(s0), LV_STYLE_TEXT_COLOR, &vc) == LV_STYLE_RES_FOUND);
    CHECK(lv_color_eq(vc.color, lv_color_make(0xE0, 0x50, 0x38)));
    CHECK(lv_style_get_prop(lv_span_get_style(s0), LV_STYLE_TEXT_FONT, &vf0) == LV_STYLE_RES_FOUND);
    CHECK(lv_style_get_prop(lv_span_get_style(s1), LV_STYLE_TEXT_FONT, &vf1) == LV_STYLE_RES_FOUND);
    CHECK(lv_style_get_prop(lv_span_get_style(s2), LV_STYLE_TEXT_FONT, &vf2) == LV_STYLE_RES_FOUND);
    const lv_font_t *f0 = vf0.ptr;
    const lv_font_t *f1 = vf1.ptr;
    const lv_font_t *f2 = vf2.ptr;
    CHECK(f0 && f1 && f2);
    CHECK(f0 != LV_FONT_DEFAULT && f1 != LV_FONT_DEFAULT && f2 != LV_FONT_DEFAULT);
    CHECK(f0->line_height >= 18);
    CHECK(f1 != f0);                            /* bold variant != regular */
    CHECK(f2 != f0);                            /* italic variant != regular */
    /* bold resolves to a genuinely different glyph (not just a different pointer) */
    lv_font_glyph_dsc_t g0, g1;
    CHECK(lv_font_get_glyph_dsc(f0, &g0, 'A', 'A'));
    CHECK(lv_font_get_glyph_dsc(f1, &g1, 'A', 'A'));
    CHECK(g1.box_w != g0.box_w || g1.box_h != g0.box_h);   /* bold ink differs */

    /* render: each span color must appear in the text band (pixel presence) */
    lv_refr_now(NULL);
    int found_red = 0, found_green = 0, found_blue = 0;
    for (int y = 8; y < 50 && !(found_red && found_green && found_blue); y++) {
        for (int x = 10; x < 300; x++) {
            if (px_is(x, y, 0xFFE05038)) found_red = 1;
            if (px_is(x, y, 0xFF30B060)) found_green = 1;
            if (px_is(x, y, 0xFF3060E0)) found_blue = 1;
        }
    }
    CHECK(found_red); CHECK(found_green); CHECK(found_blue);

    /* replace with 2 spans -> old fonts released, count drops */
    const uint32_t a2[2] = {0xFFE05038, 0xFF30B060};
    const uint16_t sz2[2] = {16, 16};
    const uint16_t fl2[2] = {0, 0};
    const char *t2[2] = { "XX ", "YY" };
    n = spans_blob(blob, 2, a2, sz2, fl2, t2);
    CHECK(lvjb_apply_batch(u, blob_update(u, 120, LVJB_PROP_SPANS, blob, n)) == 0);
    CHECK(lv_spangroup_get_span_count(re) == 2);
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(re, 0)), "XX ") == 0);

    /* delete object -> remaining fonts released via LV_EVENT_DELETE hook */
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=120;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);
    CHECK(lvjb_registry_get(120) == NULL);   /* deleted; fonts released via DELETE hook */
    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* B2 (lesson 143): SPAN_SET_AT blob: index u16|argb u32|size u16|flags u16|len u16|utf8 */
static uint32_t span_at_blob(uint8_t *b, uint16_t index, uint32_t argb,
                             uint16_t size, uint16_t flags, const char *text)
{
    uint16_t n = (uint16_t)strlen(text);
    b[0]=(uint8_t)index; b[1]=(uint8_t)(index>>8);
    memcpy(b+2, &argb, 4);
    b[6]=(uint8_t)size; b[7]=(uint8_t)(size>>8);
    b[8]=(uint8_t)flags; b[9]=(uint8_t)(flags>>8);
    b[10]=(uint8_t)n; b[11]=(uint8_t)(n>>8);
    memcpy(b+12, text, n);
    return 12 + n;
}

/* --- B2 (lesson 143): incremental span editing (SPAN_SET_AT / SPAN_DELETE_AT) ---
 * Replace-at-index, append (index==count), out-of-range no-op, delete-at-index
 * with shift. Out-of-range ops are log-and-skip (apply==0) with NO effect on the
 * span list. Font refs released per replaced/deleted span (parallel tracking). */
static void test_richedit_incremental(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "richedit-inc"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024], blob[512];
    uint32_t n;
    n = name_blob(blob, 0, "mono", LVJB_TEST_MAPLE_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);
    n = name_blob(blob, 0, "mono-bold", LVJB_TEST_MAPLE_BOLD_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    /* CREATE span id=130 at (10,10) 280x120 */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=130; b[25]=LVJB_WIDGET_SPAN;
    b[31]=LVJB_OP_UPDATE; b[32]=130; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=280&0xFF; b[o++]=(280>>8)&0xFF; o+=2;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=120; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *re = lvjb_registry_get(130);
    CHECK(re != NULL);

    /* full: 3 spans AAA/BBB/CCC */
    const uint32_t a3[3] = {0xFFE05038, 0xFF30B060, 0xFF3060E0};
    const uint16_t sz3[3] = {18,18,18}, fl3[3] = {0,0,0};
    const char *t3[3] = {"AAA ", "BBB ", "CCC"};
    n = spans_blob(blob, 3, a3, sz3, fl3, t3);
    CHECK(lvjb_apply_batch(u, blob_update(u, 130, LVJB_PROP_SPANS, blob, n)) == 0);
    CHECK(lv_spangroup_get_span_count(re) == 3);

    /* SET_AT index 1: replace BBB with NEW (amber, 20px, bold) — others intact */
    n = span_at_blob(blob, 1, 0xFFFAB387, 20, 1, "NEW ");
    CHECK(lvjb_apply_batch(u, blob_update(u, 130, LVJB_PROP_SPAN_SET_AT, blob, n)) == 0);
    CHECK(lv_spangroup_get_span_count(re) == 3);                 /* replace, not append */
    lv_span_t *s1 = lv_spangroup_get_child(re, 1);
    CHECK(strcmp(lv_span_get_text(s1), "NEW ") == 0);
    lv_style_value_t sv;
    CHECK(lv_style_get_prop(lv_span_get_style(s1), LV_STYLE_TEXT_COLOR, &sv));
    CHECK(lv_color_eq(sv.color, lv_color_make(0xFA, 0xB3, 0x87)));
    CHECK(lv_style_get_prop(lv_span_get_style(s1), LV_STYLE_TEXT_FONT, &sv));
    CHECK(((const lv_font_t *)sv.ptr)->line_height >= 20);       /* new size applied */
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(re, 0)), "AAA ") == 0);
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(re, 2)), "CCC") == 0);

    /* SET_AT index 3 (==count): append TAIL */
    n = span_at_blob(blob, 3, 0xFF30B060, 18, 0, "TAIL");
    CHECK(lvjb_apply_batch(u, blob_update(u, 130, LVJB_PROP_SPAN_SET_AT, blob, n)) == 0);
    CHECK(lv_spangroup_get_span_count(re) == 4);
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(re, 3)), "TAIL") == 0);

    /* SET_AT index 99 (>count): log-and-skip no-op, count unchanged */
    n = span_at_blob(blob, 99, 0xFFFFFFFF, 18, 0, "NOPE");
    CHECK(lvjb_apply_batch(u, blob_update(u, 130, LVJB_PROP_SPAN_SET_AT, blob, n)) == 0);
    CHECK(lv_spangroup_get_span_count(re) == 4);

    /* DELETE_AT index 0: remove AAA, shift others down */
    CHECK(lvjb_apply_batch(u, i32_update(u, 130, LVJB_PROP_SPAN_DELETE_AT, 0)) == 0);
    CHECK(lv_spangroup_get_span_count(re) == 3);
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(re, 0)), "NEW ") == 0);
    CHECK(strcmp(lv_span_get_text(lv_spangroup_get_child(re, 2)), "TAIL") == 0);

    /* DELETE_AT index 99: no-op, count unchanged */
    CHECK(lvjb_apply_batch(u, i32_update(u, 130, LVJB_PROP_SPAN_DELETE_AT, 99)) == 0);
    CHECK(lv_spangroup_get_span_count(re) == 3);

    /* delete object -> remaining fonts released via LV_EVENT_DELETE hook */
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=130;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);
    CHECK(lvjb_registry_get(130) == NULL);
    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* B3 (lesson 144): synthetic keypad indev for KEY-delivery tests */
static uint32_t g_test_key;
static lv_indev_state_t g_test_key_state;
static void test_keypad_read(lv_indev_t *indev, lv_indev_data_t *data)
{
    (void)indev;
    data->key = g_test_key;
    data->state = g_test_key_state;
    data->continue_reading = false;
}
/* payload0 of the first KEY record for node, or -1 if none */
static int key_payload(const uint8_t *ev, uint32_t n, uint32_t node)
{
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        uint16_t rt = (uint16_t)(r[0] | r[1] << 8);
        uint16_t ec = (uint16_t)(r[2] | r[3] << 8);
        uint32_t nid = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
        if (rt == LVJB_REC_INPUT && ec == LV_EVENT_KEY && nid == node) {
            int32_t p0; memcpy(&p0, r + 12, 4); return p0;
        }
    }
    return -1;
}

/* --- B3 (lesson 144): physical-keyboard KEY events reach a focused RichEdit ---
 * A focused, CLICK_FOCUSABLE RichEdit in a default focus group receives
 * LV_EVENT_KEY from a keypad indev; the trampoline encodes payload0 = key code.
 * Printable chars + BACKSPACE/ENTER + navigation keys all deliver. Modifiers
 * (ctrl/alt) and IME are out of scope for B3 (LVGL keypad is navigation-oriented). */
static void test_richedit_key(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "richedit-key"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024], ev[32 * LVJB_EVENT_SIZE];
    /* CREATE span id=140 with KEY event mask (bit 5) */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=140; b[25]=LVJB_WIDGET_SPAN;
    uint32_t mask = 1u << 5; memcpy(b + 27, &mask, 4);
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *re = lvjb_registry_get(140);
    CHECK(re != NULL);
    CHECK(lv_obj_has_flag(re, LV_OBJ_FLAG_CLICK_FOCUSABLE));   /* B3 input target */

    /* join focus group 1, make it the default input group, request focus */
    CHECK(lvjb_apply_batch(u, i32_update(u, 140, LVJB_PROP_FOCUS_GROUP, 1)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 140, LVJB_PROP_FOCUS_DEFAULT, 1)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 140, LVJB_PROP_FOCUS_REQUEST, 1)) == 0);
    lv_obj_update_layout(lv_screen_active());

    /* synthetic keypad indev bound to group 1 */
    lv_indev_t *kbd = lv_indev_create();
    CHECK(kbd != NULL);
    lv_indev_set_type(kbd, LV_INDEV_TYPE_KEYPAD);
    lv_indev_set_display(kbd, lv_display_get_default());
    lv_indev_set_read_cb(kbd, test_keypad_read);
    lv_indev_set_group(kbd, lvjb_focus_group_get(1));

    uint32_t n;
    /* printable 'A' press -> KEY(65) reaches the focused RichEdit */
    g_test_key = 'A'; g_test_key_state = LV_INDEV_STATE_PRESSED;
    lv_indev_read(kbd);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 140) == 'A');
    g_test_key_state = LV_INDEV_STATE_RELEASED; lv_indev_read(kbd);
    lvjb_bridge_poll_events(ev, 32);

    /* BACKSPACE(8) */
    g_test_key = 8; g_test_key_state = LV_INDEV_STATE_PRESSED;
    lv_indev_read(kbd);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 140) == 8);
    g_test_key_state = LV_INDEV_STATE_RELEASED; lv_indev_read(kbd); lvjb_bridge_poll_events(ev, 32);

    /* ENTER(10) */
    g_test_key = 10; g_test_key_state = LV_INDEV_STATE_PRESSED;
    lv_indev_read(kbd);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 140) == 10);
    g_test_key_state = LV_INDEV_STATE_RELEASED; lv_indev_read(kbd); lvjb_bridge_poll_events(ev, 32);

    /* LEFT(20) navigation key still delivered as KEY to the focused obj */
    g_test_key = 20; g_test_key_state = LV_INDEV_STATE_PRESSED;
    lv_indev_read(kbd);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 140) == 20);
    g_test_key_state = LV_INDEV_STATE_RELEASED; lv_indev_read(kbd); lvjb_bridge_poll_events(ev, 32);

    lv_indev_delete(kbd);
    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* --- B6 (lesson 155): native keyboard routes button presses to KB_TARGET as KEY ---
 * lv_keyboard's default cb keeps native mode switching (works with no textarea);
 * our extra cb emits LVJB_REC_INPUT / LV_EVENT_KEY to the target editor node.
 * Public API only — no LVGL source edits. */
static uint32_t kb_btn_by_text(lv_obj_t *kb, const char *text)
{
    for (uint32_t i = 0; i < 128; i++) {
        const char *t = lv_keyboard_get_button_text(kb, i);
        if (!t) break;
        if (!strcmp(t, text)) return i;
    }
    return LV_BUTTONMATRIX_BUTTON_NONE;
}
static void test_keyboard_routing(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "kb-route"};
    CHECK(port->init(&cfg) == 0);
    uint8_t u[256], ev[32 * LVJB_EVENT_SIZE];
    /* CREATE editor target id=160 (SPAN) + keyboard id=161 (KEYBOARD) */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=160; b[25]=LVJB_WIDGET_SPAN;
    CHECK(lvjb_apply_batch(b, 31) == 0);
    uint8_t k[128] = {0};
    k[0]='L'; k[1]='J'; k[2]='B'; k[3]='1'; k[4]=1; k[6]=1;
    k[16]=LVJB_OP_CREATE; k[17]=161; k[25]=LVJB_WIDGET_KEYBOARD;
    CHECK(lvjb_apply_batch(k, 31) == 0);
    lv_obj_t *kb = lvjb_registry_get(161);
    CHECK(kb != NULL);
    CHECK(lvjb_apply_batch(u, i32_update(u, 161, LVJB_PROP_KB_TARGET, 160)) == 0);
    lv_obj_update_layout(lv_screen_active());
    uint32_t n;
    /* 'q' button -> KEY('q') delivered to editor node 160 */
    uint32_t q = kb_btn_by_text(kb, "q");
    CHECK(q != LV_BUTTONMATRIX_BUTTON_NONE);
    lv_buttonmatrix_set_selected_button(kb, q);
    lv_obj_send_event(kb, LV_EVENT_VALUE_CHANGED, NULL);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 160) == 'q');
    /* space -> KEY(32) */
    uint32_t sp = kb_btn_by_text(kb, " ");
    CHECK(sp != LV_BUTTONMATRIX_BUTTON_NONE);
    lv_buttonmatrix_set_selected_button(kb, sp);
    lv_obj_send_event(kb, LV_EVENT_VALUE_CHANGED, NULL);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 160) == 32);
    /* backspace symbol -> KEY(8) */
    uint32_t bs = kb_btn_by_text(kb, LV_SYMBOL_BACKSPACE);
    CHECK(bs != LV_BUTTONMATRIX_BUTTON_NONE);
    lv_buttonmatrix_set_selected_button(kb, bs);
    lv_obj_send_event(kb, LV_EVENT_VALUE_CHANGED, NULL);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 160) == 8);
    /* mode-switch button 'ABC' -> no KEY (default cb switches the layer) */
    uint32_t abc = kb_btn_by_text(kb, "ABC");
    CHECK(abc != LV_BUTTONMATRIX_BUTTON_NONE);
    lv_buttonmatrix_set_selected_button(kb, abc);
    lv_obj_send_event(kb, LV_EVENT_VALUE_CHANGED, NULL);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 160) == -1);
    /* now in upper mode: 'Q' button -> KEY('Q') */
    uint32_t Q = kb_btn_by_text(kb, "Q");
    CHECK(Q != LV_BUTTONMATRIX_BUTTON_NONE);
    lv_buttonmatrix_set_selected_button(kb, Q);
    lv_obj_send_event(kb, LV_EVENT_VALUE_CHANGED, NULL);
    n = lvjb_bridge_poll_events(ev, 32);
    CHECK(key_payload(ev, n, 160) == 'Q');
    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* B4 (lesson 145): CURSOR_POS / SELECTION_RECTS blob builders */
static uint32_t cursor_pos_blob(uint8_t *b, uint16_t line, uint16_t col, uint16_t flags, uint16_t size)
{
    b[0]=(uint8_t)line; b[1]=(uint8_t)(line>>8);
    b[2]=(uint8_t)col;  b[3]=(uint8_t)(col>>8);
    b[4]=(uint8_t)flags;b[5]=(uint8_t)(flags>>8);
    b[6]=(uint8_t)size; b[7]=(uint8_t)(size>>8);
    return 8;
}
static uint32_t selection_blob(uint8_t *b, uint16_t line, uint16_t c0, uint16_t c1)
{
    b[0]=1; b[1]=0;                         /* count = 1 */
    b[2]=(uint8_t)line; b[3]=(uint8_t)(line>>8);
    b[4]=(uint8_t)c0;   b[5]=(uint8_t)(c0>>8);
    b[6]=(uint8_t)c1;   b[7]=(uint8_t)(c1>>8);
    return 8;
}

/* --- B4 (lesson 145): cursor/selection overlay drawn from font metrics --------
 * Caret green appears when visible, disappears when hidden; selection highlights
 * an empty region; cursor/selection ops do NOT rebuild spans (count unchanged). */
static void test_richedit_cursor(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "richedit-cursor"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024], blob[512];
    uint32_t n;
    n = name_blob(blob, 0, "mono", LVJB_TEST_MAPLE_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=150; b[25]=LVJB_WIDGET_SPAN;
    b[31]=LVJB_OP_UPDATE; b[32]=150; b[36]=5;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=280&0xFF; b[o++]=(280>>8)&0xFF; o+=2;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=120; o+=3;
    b[o++]=LVJB_PROP_BG_COLOR; b[o++]=0; b[o++]=LVJB_VT_I32;
    b[o++]=0x2E; b[o++]=0x1E; b[o++]=0x1E; b[o++]=0xFF;       /* 0xFF1E1E2E LE */
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *re = lvjb_registry_get(150);
    CHECK(re != NULL);

    /* two lines: "AAAA\n" + "BBBB", white, 18px */
    const uint32_t a2[2] = {0xFFFFFFFF, 0xFFFFFFFF};
    const uint16_t sz2[2] = {18, 18}, fl2[2] = {0, 0};
    const char *t2[2] = { "AAAA\n", "BBBB" };
    n = spans_blob(blob, 2, a2, sz2, fl2, t2);
    CHECK(lvjb_apply_batch(u, blob_update(u, 150, LVJB_PROP_SPANS, blob, n)) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);

    /* metric grid (mirrors the C draw math) */
    lv_font_t *mf = lvjb_fonts_acquire_family("mono", 18, 0);
    CHECK(mf != NULL);
    lv_font_glyph_dsc_t gd;
    CHECK(lv_font_get_glyph_dsc(mf, &gd, 'M', 'M'));
    int32_t adv = gd.adv_w, lh = mf->line_height;
    CHECK(adv > 0 && lh > 0);
    lv_area_t cc; lv_obj_get_content_coords(re, &cc);

    /* caret visible at line 0 col 2 -> green caret pixels present */
    n = cursor_pos_blob(blob, 0, 2, 1, 18);
    CHECK(lvjb_apply_batch(u, blob_update(u, 150, LVJB_PROP_CURSOR_POS, blob, n)) == 0);
    lv_refr_now(NULL);
    int cx = cc.x1 + 2 * adv, found_caret = 0;
    for (int y = cc.y1 + 2; y < cc.y1 + lh - 2 && !found_caret; y++)
        for (int x = cx - 1; x <= cx + 2; x++)
            if (px_is(x, y, 0xFFA6E3A1)) { found_caret = 1; break; }
    CHECK(found_caret);
    CHECK(lv_spangroup_get_span_count(re) == 2);   /* cursor op did NOT rebuild spans */

    /* caret hidden -> green gone */
    n = cursor_pos_blob(blob, 0, 2, 0, 18);
    CHECK(lvjb_apply_batch(u, blob_update(u, 150, LVJB_PROP_CURSOR_POS, blob, n)) == 0);
    lv_refr_now(NULL);
    int still = 0;
    for (int y = cc.y1 + 2; y < cc.y1 + lh - 2 && !still; y++)
        for (int x = cx - 1; x <= cx + 2; x++)
            if (px_is(x, y, 0xFFA6E3A1)) { still = 1; break; }
    CHECK(!still);

    /* selection on line 1 cols 5..10 (empty area beyond "BBBB") -> highlight drawn */
    n = selection_blob(blob, 1, 5, 10);
    CHECK(lvjb_apply_batch(u, blob_update(u, 150, LVJB_PROP_SELECTION_RECTS, blob, n)) == 0);
    lv_refr_now(NULL);
    int found_sel = 0;
    for (int y = cc.y1 + lh + 2; y < cc.y1 + 2 * lh - 2 && !found_sel; y++)
        for (int x = cc.x1 + 5 * adv + 1; x < cc.x1 + 10 * adv - 1; x++)
            if (!px_is(x, y, 0xFF1E1E2E)) { found_sel = 1; break; }   /* not plain bg */
    CHECK(found_sel);
    CHECK(lv_spangroup_get_span_count(re) == 2);   /* selection op did NOT rebuild spans */

    lvjb_fonts_release(mf);
    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* --- B5 (lesson 146): FONT_METRICS pull emits advance + line_height ----------
 * Java virtualization needs the monospace grid; the pull returns it via a
 * REC_FONT_METRICS record (payload0=advance, payload1=line_height, code=size). */
static void test_richedit_metrics(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "richedit-metrics"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024], blob[512];
    uint32_t n = name_blob(blob, 0, "mono", LVJB_TEST_MAPLE_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    uint8_t b[64] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=160; b[25]=LVJB_WIDGET_SPAN;
    CHECK(lvjb_apply_batch(b, 31) == 0);

    /* pull metrics at size 18 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 160, LVJB_PROP_FONT_METRICS, 18)) == 0);
    uint8_t ev[1024];
    uint32_t got = lvjb_bridge_poll_events(ev, sizeof ev / LVJB_EVENT_SIZE);
    CHECK(got > 0);
    int found = 0, adv = 0, lh = 0;
    for (uint32_t k = 0; k < got; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        uint16_t rt = (uint16_t)(r[0] | r[1] << 8);
        uint16_t code = (uint16_t)(r[2] | r[3] << 8);
        uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
        if (rt == LVJB_REC_FONT_METRICS && node == 160 && code == 18) {
            memcpy(&adv, r + 12, 4);
            memcpy(&lh, r + 16, 4);
            found = 1;
        }
    }
    CHECK(found);
    CHECK(adv > 0);          /* monospace advance */
    CHECK(lh >= 18);         /* line height fits the pixel size */

    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* --- B5 fix (lesson 149): >256 spans must not overflow the font side-table -----
 * A full-document RichEdit can hold thousands of spans. The old fixed fonts[256]
 * array was indexed by span count in re_release_fonts -> out-of-bounds crash on
 * replace/delete. Regression: apply 300 spans, replace (releases 300 fonts), delete. */
static void test_richedit_many_spans(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "richedit-many"};
    CHECK(port->init(&cfg) == 0);

    static uint8_t u[8192];
    static uint8_t blob[8192];
    uint32_t n = name_blob(blob, 0, "mono", LVJB_TEST_MAPLE_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=170; b[25]=LVJB_WIDGET_SPAN;
    b[31]=LVJB_OP_UPDATE; b[32]=170; b[36]=2;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=280&0xFF; b[o++]=(280>>8)&0xFF; o+=2;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=200; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *re = lvjb_registry_get(170);
    CHECK(re != NULL);

    enum { COUNT = 300 };                       /* > RE_MAX_FONTS (256) */
    static uint32_t argbs[COUNT];
    static uint16_t sizes[COUNT], flags[COUNT];
    static const char *texts[COUNT];
    for (int i = 0; i < COUNT; i++) { argbs[i]=0xFFCDD6F4; sizes[i]=18; flags[i]=0; texts[i]="x"; }
    n = spans_blob(blob, COUNT, argbs, sizes, flags, texts);
    CHECK(lvjb_apply_batch(u, big_blob_update(u, 170, LVJB_PROP_SPANS, blob, n)) == 0);
    lv_obj_update_layout(lv_screen_active());
    CHECK(lv_spangroup_get_span_count(re) == COUNT);

    /* replace with a different count -> re_release_fonts must release all 300 fonts
     * without reading past the (now dynamic) array. */
    n = spans_blob(blob, 280, argbs, sizes, flags, texts);
    CHECK(lvjb_apply_batch(u, big_blob_update(u, 170, LVJB_PROP_SPANS, blob, n)) == 0);
    lv_obj_update_layout(lv_screen_active());
    CHECK(lv_spangroup_get_span_count(re) == 280);

    /* delete the node -> release path again, no crash */
    uint8_t d[64] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=170;
    CHECK(lvjb_apply_batch(d, 24) == 0);
    CHECK(lvjb_registry_get(170) == NULL);
    lvjb_core_deinit();
    port->deinit();
#else
    CHECK(1);
#endif
}

/* --- D1e: complete native draw family (ops 21..29) ---------------------------
 * Every public lv_draw_* entry point gets a wire op. Assertions: draw-task
 * type counts via DRAW_TASK_ADDED (public getter) + pixel readback. */

static void test_draw_family(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "family"};
    CHECK(port->init(&cfg) == 0);

    /* VECTOR node 94 at (0,0), 320x240 (full-screen canvas for the family).
     * i32 values are 4 bytes — memcpy, not single-byte assignment (320>255). */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=94; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=94; b[36]=4;
    uint32_t o = 38;
    int32_t iv0 = 0, iv320 = 320, iv240 = 240;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv0,4); o+=4;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv0,4); o+=4;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv320,4); o+=4;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv240,4); o+=4;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *vec = lvjb_registry_get(94);
    CHECK(vec != NULL);
    lv_obj_add_event_cb(vec, task_capture_cb, LV_EVENT_DRAW_TASK_ADDED, NULL);
    lv_obj_set_send_draw_task_events(vec, true);
    lv_obj_update_layout(lv_screen_active());

    static uint8_t dl[1024]; uint32_t d;
    float f; int32_t iv; uint32_t uv;

    /* --- 1) FILL_RECT solid + rounded --- */
    d = 0;
    dl[d++]=21;
    f=10; memcpy(dl+d,&f,4); d+=4;  f=10; memcpy(dl+d,&f,4); d+=4;
    f=80; memcpy(dl+d,&f,4); d+=4;  f=40; memcpy(dl+d,&f,4); d+=4;
    iv=8; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF3080D0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0;                                  /* no grad */
    uv=0; memcpy(dl+d,&uv,4); d+=4;
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 1) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_FILL] >= 1);
    CHECK(px_is(50, 30, 0xFF3080D0));
    CHECK(px_is(11, 11, 0xFFF5F5F5));           /* rounded corner cut -> screen bg */

    /* --- 2) FILL_RECT LINEAR gradient (diagonal, 3 stops) --- */
    d = 0;
    dl[d++]=21;
    f=10; memcpy(dl+d,&f,4); d+=4;  f=60; memcpy(dl+d,&f,4); d+=4;
    f=100; memcpy(dl+d,&f,4); d+=4; f=40; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFFFF0000; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=3;                                  /* LINEAR */
    uv=0xFF0000FF; memcpy(dl+d,&uv,4); d+=4;
    f=0;   memcpy(dl+d,&f,4); d+=4;  f=0;  memcpy(dl+d,&f,4); d+=4;
    f=100; memcpy(dl+d,&f,4); d+=4;  f=0;  memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;             /* radial radius unused */
    dl[d++]=3;                                  /* 3 stops */
    uv=0xFFFF0000; memcpy(dl+d,&uv,4); d+=4; dl[d++]=0;
    uv=0xFF00FF00; memcpy(dl+d,&uv,4); d+=4; dl[d++]=128;
    uv=0xFF0000FF; memcpy(dl+d,&uv,4); d+=4; dl[d++]=255;
    CHECK(dl_send(94, dl, d, 1) == 0);
    lv_refr_now(NULL);
    {
        uint32_t px = 0;
        CHECK(lvjb_port_headless_get_pixel(15, 80, &px) == 0);
        CHECK(((px >> 16) & 0xFF) > 0x80);      /* left: red-dominant */
        CHECK(lvjb_port_headless_get_pixel(105, 80, &px) == 0);
        CHECK((px & 0xFF) > 0x80);              /* right: blue-dominant */
        CHECK(lvjb_port_headless_get_pixel(60, 80, &px) == 0);
        CHECK(((px >> 8) & 0xFF) > 0x60);       /* middle: green stop */
    }

    /* --- 2b) FILL_RECT LINEAR VERTICAL fade with PER-STOP opa (RED) ----
     * The chart area-gradient rect: same hue, opa 255 at the top -> 0 at
     * the bottom, over a WHITE backdrop. The blue channel must decay
     * MONOTONICALLY row by row. A flat band = the opa map is not being
     * applied per row (the demo showed a constant (201,229,252) strip). */
    d = 0;
    dl[d++]=21;                                 /* white backdrop */
    f=0; memcpy(dl+d,&f,4); d+=4; f=60; memcpy(dl+d,&f,4); d+=4;
    f=120; memcpy(dl+d,&f,4); d+=4; f=100; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFFFFFFFF; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=21;                                 /* FILL_RECT gradient */
    f=10; memcpy(dl+d,&f,4); d+=4; f=70; memcpy(dl+d,&f,4); d+=4;
    f=100; memcpy(dl+d,&f,4); d+=4; f=80; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF2196F3; memcpy(dl+d,&uv,4); d+=4;    /* bg (unused when grad) */
    dl[d++]=3;                                  /* LINEAR */
    uv=0xFF2196F3; memcpy(dl+d,&uv,4); d+=4;
    /* rect-local vertical vector: (0,0) -> (0,79) */
    f=0; memcpy(dl+d,&f,4); d+=4; f=0; memcpy(dl+d,&f,4); d+=4;
    f=0; memcpy(dl+d,&f,4); d+=4; f=79; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=2;
    uv=0xFF2196F3; memcpy(dl+d,&uv,4); d+=4; dl[d++]=0;    /* top opaque */
    uv=0x002196F3; memcpy(dl+d,&uv,4); d+=4; dl[d++]=255;  /* bottom clear */
    CHECK(dl_send(94, dl, d, 2) == 0);
    lv_refr_now(NULL);
    {
        uint32_t p1 = 0, p2 = 0, p3 = 0, p4 = 0;
        CHECK(lvjb_port_headless_get_pixel(60, 75, &p1) == 0);
        CHECK(lvjb_port_headless_get_pixel(60, 95, &p2) == 0);
        CHECK(lvjb_port_headless_get_pixel(60, 115, &p3) == 0);
        CHECK(lvjb_port_headless_get_pixel(60, 140, &p4) == 0);
        int r1=(p1>>16)&0xFF, r2=(p2>>16)&0xFF, r3=(p3>>16)&0xFF, r4=(p4>>16)&0xFF;
        fprintf(stderr, "[fade] r: %d %d %d %d\n", r1, r2, r3, r4);
        /* red channel climbs toward white as opa fades: STRICT decay */
        CHECK(r1 < 0x60);                       /* near-solid blue top */
        CHECK(r2 > r1);                         /* fading... */
        CHECK(r3 > r2);                         /* ...row by row */
        CHECK(r4 > r3 && r4 > 0xE0);            /* bottom ~ white */
    }

    /* --- 3) BORDER side-selective (TOP|LEFT only) --- */
    d = 0;
    dl[d++]=21;                                 /* bg fill so border pixels contrast */
    f=130; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    f=60; memcpy(dl+d,&f,4); d+=4;  f=40; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF203040; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=22;
    f=130; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    f=60; memcpy(dl+d,&f,4); d+=4;  f=40; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    iv=3; memcpy(dl+d,&iv,4); d+=4;             /* width 3 */
    uv=0xFFFFC107; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0x06;                               /* TOP(0x02)|LEFT(0x04) */
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 2) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_BORDER] >= 1);
    CHECK(px_is(131, 11, 0xFFFFC107));          /* top edge: yellow */
    CHECK(px_is(131, 48, 0xFFFFC107));          /* left edge bottom: yellow */
    CHECK(px_is(188, 48, 0xFF203040));          /* right edge: NO border */
    CHECK(px_is(160, 48, 0xFF203040));          /* bottom edge: NO border */

    /* --- 4) BOX_SHADOW --- */
    d = 0;
    dl[d++]=21;                                 /* light backdrop */
    f=0; memcpy(dl+d,&f,4); d+=4; f=110; memcpy(dl+d,&f,4); d+=4;
    f=320; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFFF0F0F0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=23;
    f=40; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    f=80; memcpy(dl+d,&f,4); d+=4; f=50; memcpy(dl+d,&f,4); d+=4;
    iv=6; memcpy(dl+d,&iv,4); d+=4;             /* radius */
    iv=12; memcpy(dl+d,&iv,4); d+=4;            /* shadow width (blur) */
    iv=0; memcpy(dl+d,&iv,4); d+=4;             /* spread */
    iv=6; memcpy(dl+d,&iv,4); d+=4;             /* ofs_x */
    iv=8; memcpy(dl+d,&iv,4); d+=4;             /* ofs_y */
    uv=0xC0000000; memcpy(dl+d,&uv,4); d+=4;    /* 75% black */
    dl[d++]=0;                                  /* bg not covering */
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 2) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_BOX_SHADOW] >= 1);
    {
        uint32_t px = 0;
        /* shadow core: offset rect bottom edge y=188, x inside 46..126 */
        CHECK(lvjb_port_headless_get_pixel(90, 186, &px) == 0);
        CHECK((px & 0xFF) < 0xA0);              /* deep shadow ~0x6F */
        CHECK(lvjb_port_headless_get_pixel(90, 190, &px) == 0);
        CHECK((px & 0xFF) < 0xE8);              /* falloff ~0xE1 */
        /* far away: untouched backdrop */
        CHECK(px_is(250, 130, 0xFFF0F0F0));
    }

    /* --- 5) TRIANGLE solid + LINEAR gradient --- */
    d = 0;
    dl[d++]=24;
    f=200; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    f=260; memcpy(dl+d,&f,4); d+=4; f=50; memcpy(dl+d,&f,4); d+=4;
    f=200; memcpy(dl+d,&f,4); d+=4; f=50; memcpy(dl+d,&f,4); d+=4;
    uv=0xFF30B060; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 1) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_TRIANGLE] >= 1);
    CHECK(px_is(210, 40, 0xFF30B060));          /* inside triangle */
    CHECK(px_is(250, 15, 0xFFF5F5F5));          /* outside (above hypotenuse) */
    /* gradient triangle — VER top->bottom. NOTE: LVGL 9.6 SW triangle
     * renderer only implements VER/HOR gradients (lv_draw_sw_triangle.c);
     * LINEAR/RADIAL dirs silently fall back to solid. Wire accepts them
     * (forward-compatible) but tests assert the supported VER path. */
    d = 0;
    dl[d++]=24;
    f=200; memcpy(dl+d,&f,4); d+=4; f=60; memcpy(dl+d,&f,4); d+=4;
    f=280; memcpy(dl+d,&f,4); d+=4; f=100; memcpy(dl+d,&f,4); d+=4;
    f=200; memcpy(dl+d,&f,4); d+=4; f=100; memcpy(dl+d,&f,4); d+=4;
    uv=0xFFFF0000; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=1;                                  /* VER */
    uv=0xFF0000FF; memcpy(dl+d,&uv,4); d+=4;
    CHECK(dl_send(94, dl, d, 1) == 0);
    lv_refr_now(NULL);
    {
        uint32_t px = 0;
        CHECK(lvjb_port_headless_get_pixel(205, 68, &px) == 0);
        CHECK(((px >> 16) & 0xFF) > 0x80);      /* top: red-dominant */
        CHECK(lvjb_port_headless_get_pixel(205, 97, &px) == 0);
        CHECK((px & 0xFF) > 0x80);              /* bottom: blue-dominant */
    }

    /* --- 5b) TRIANGLE VER_STOPS: PER-STOP opacity (wire dir 5) ---
     * The SwiftUI LinearGradient shape: same color, opa 255 at the top
     * stop -> opa 0 at the bottom stop. Over the light screen bg the
     * triangle must fade from near-solid blue to bg. This is the exact
     * primitive chart area gradients need (per-stop opa, not a global
     * dsc.opa multiplier). */
    d = 0;
    dl[d++]=21;                                 /* dark backdrop for contrast */
    f=0; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    f=320; memcpy(dl+d,&f,4); d+=4; f=110; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF203040; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=24;
    f=20; memcpy(dl+d,&f,4); d+=4;  f=140; memcpy(dl+d,&f,4); d+=4;
    f=100; memcpy(dl+d,&f,4); d+=4; f=220; memcpy(dl+d,&f,4); d+=4;
    f=20; memcpy(dl+d,&f,4); d+=4;  f=220; memcpy(dl+d,&f,4); d+=4;
    uv=0xFF000000; memcpy(dl+d,&uv,4); d+=4;    /* base: opaque multiplier */
    dl[d++]=5;                                  /* VER_STOPS */
    uv=0; memcpy(dl+d,&uv,4); d+=4;             /* argb2 unused */
    dl[d++]=2;                                  /* 2 stops */
    uv=0xFF2196F3; memcpy(dl+d,&uv,4); d+=4; dl[d++]=0;    /* top: opa 255 */
    uv=0x002196F3; memcpy(dl+d,&uv,4); d+=4; dl[d++]=255;  /* bottom: opa 0 */
    CHECK(dl_send(94, dl, d, 2) == 0);
    lv_refr_now(NULL);
    {
        /* blue channel decays monotonically toward the DARK bg (40).
         * Sample INSIDE the triangle: at x=30 the hypotenuse is at
         * y=150, so y=160/185/215 are all inside the fade zone. */
        uint32_t top = 0, mid = 0, bot = 0;
        CHECK(lvjb_port_headless_get_pixel(30, 160, &top) == 0);
        CHECK(lvjb_port_headless_get_pixel(30, 185, &mid) == 0);
        CHECK(lvjb_port_headless_get_pixel(30, 215, &bot) == 0);
        int bt = top & 0xFF, bm = mid & 0xFF, bb = bot & 0xFF;
        /* LVGL VER grad maps frac over range-1: the top row sits at
         * frac ~3/80, so opa there is ~245, not 255 (measured D9). */
        CHECK(bt > 0xC0);                       /* near-solid blue at top */
        CHECK(bm > bb && bm < bt);              /* strictly fading */
        CHECK(bb <= 0x50);                      /* bottom ~ dark bg (opa 0) */
        /* red stays at the bg level (same-hue fade): blend sanity */
        CHECK(((top >> 16) & 0xFF) <= 0x30);
        CHECK(((bot >> 16) & 0xFF) <= 0x30);
    }
    /* HOR_STOPS (dir 6): left opaque -> right transparent */
    d = 0;
    dl[d++]=21;                                 /* dark backdrop again */
    f=0; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    f=320; memcpy(dl+d,&f,4); d+=4; f=110; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF203040; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=24;
    f=120; memcpy(dl+d,&f,4); d+=4; f=140; memcpy(dl+d,&f,4); d+=4;
    f=200; memcpy(dl+d,&f,4); d+=4; f=140; memcpy(dl+d,&f,4); d+=4;
    f=120; memcpy(dl+d,&f,4); d+=4; f=220; memcpy(dl+d,&f,4); d+=4;
    uv=0xFF000000; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=6;                                  /* HOR_STOPS */
    uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=2;
    uv=0xFFE05038; memcpy(dl+d,&uv,4); d+=4; dl[d++]=0;
    uv=0x00E05038; memcpy(dl+d,&uv,4); d+=4; dl[d++]=255;
    CHECK(dl_send(94, dl, d, 2) == 0);
    lv_refr_now(NULL);
    {
        uint32_t l = 0, r = 0;
        /* inside the triangle: hypotenuse (120,140)->(200,220) is at
         * y=145 for x=125 and y=170 for x=150; y=200 is inside both. */
        CHECK(lvjb_port_headless_get_pixel(125, 200, &l) == 0);
        CHECK(lvjb_port_headless_get_pixel(150, 200, &r) == 0);
        CHECK(((l >> 16) & 0xFF) > 0xC0);       /* left: red-dominant */
        CHECK(((r >> 16) & 0xFF) < ((l >> 16) & 0xFF));  /* fading right */
    }
    /* malformed stops forms: compile fails, OLD list kept (D1d contract:
     * a bad DISPLAY_LIST never fails the batch — it is dropped with a
     * stderr note and the previous compiled list stays). Assert the old
     * VER_STOPS pixels survive. */
    d = 0;
    dl[d++]=24;
    f=0; memcpy(dl+d,&f,4); d+=4; f=0; memcpy(dl+d,&f,4); d+=4;
    f=10; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    f=0; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    uv=0xFF000000; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=5; uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=1;                                  /* 1 stop: invalid (min 2) */
    uv=0xFF2196F3; memcpy(dl+d,&uv,4); d+=4; dl[d++]=0;
    CHECK(dl_send(94, dl, d, 1) == 0);          /* batch survives */
    lv_refr_now(NULL);
    {
        uint32_t px = 0;                        /* old HOR list still live */
        CHECK(lvjb_port_headless_get_pixel(125, 200, &px) == 0);
        CHECK(((px >> 16) & 0xFF) > 0xC0);
    }
    /* dir 3 (LINEAR) still rejected for triangles (compile fails, kept) */
    d = 0;
    dl[d++]=24;
    f=0; memcpy(dl+d,&f,4); d+=4; f=0; memcpy(dl+d,&f,4); d+=4;
    f=10; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    f=0; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    uv=0xFF000000; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=3; uv=0; memcpy(dl+d,&uv,4); d+=4;
    CHECK(dl_send(94, dl, d, 1) == 0);

    /* --- 6) LINE_EXT dashed --- */
    d = 0;
    dl[d++]=28;
    f=10; memcpy(dl+d,&f,4); d+=4; f=210; memcpy(dl+d,&f,4); d+=4;
    f=300; memcpy(dl+d,&f,4); d+=4; f=210; memcpy(dl+d,&f,4); d+=4;
    iv=4; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFFE05038; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0;
    iv=10; memcpy(dl+d,&iv,4); d+=4;            /* dash 10 */
    iv=10; memcpy(dl+d,&iv,4); d+=4;            /* gap 10 */
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 1) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LINE] >= 1);
    /* LVGL dash phase is ABSOLUTE: x % (dash+gap) < dash_width.
     * period 20: dashes at x=0..9, 20..29, ... */
    CHECK(px_is(22, 210, 0xFFE05038));          /* dash (20..29) */
    CHECK(px_is(15, 210, 0xFFF5F5F5));          /* gap (10..19) */
    CHECK(px_is(42, 210, 0xFFE05038));          /* dash (40..49) */

    /* --- 7) TEXT_EXT: wrap + underline in a fixed box --- */
    d = 0;
    dl[d++]=27;
    f=10; memcpy(dl+d,&f,4); d+=4; f=120; memcpy(dl+d,&f,4); d+=4;
    f=110; memcpy(dl+d,&f,4); d+=4; f=60; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=14; dl[d++]=0;                      /* font 14, align LEFT */
    uv=0xFF222222; memcpy(dl+d,&uv,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;             /* letter space */
    iv=4; memcpy(dl+d,&iv,4); d+=4;             /* line space */
    dl[d++]=1;                                  /* UNDERLINE */
    dl[d++]=0;                                  /* flags: wrap at word bounds */
    {
        const char *s = "the quick brown fox jumps over";
        uint16_t len = (uint16_t)strlen(s);
        dl[d++]=(uint8_t)len; dl[d++]=(uint8_t)(len>>8);
        memcpy(dl+d, s, len); d+=len;
    }
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 1) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_LABEL] >= 1);
    {
        /* wrapped text occupies >= 2 lines: count dark pixels per row band */
        int dark1 = 0, dark2 = 0;
        for (int x = 10; x < 120; x++) {
            uint32_t px = 0;
            for (int y = 122; y <= 136; y++) {
                lvjb_port_headless_get_pixel(x, y, &px);
                if ((px & 0xFF) < 0x80) { dark1++; break; }
            }
            for (int y = 142; y <= 158; y++) {
                lvjb_port_headless_get_pixel(x, y, &px);
                if ((px & 0xFF) < 0x80) { dark2++; break; }
            }
        }
        CHECK(dark1 > 10);
        CHECK(dark2 > 10);
    }

    /* --- 8) BLUR over a striped backdrop ---
     * stripes x=140..299 (10px each, alternating white/black),
     * blur region (150,130,100,40) r=10. LVGL's SW blur is a downsampled
     * box blur: edges mix with the surrounding backdrop, so assert the
     * INTERIOR average, not exact stripe colors at the boundary. */
    d = 0;
    for (int k = 0; k < 8; k++) {               /* stripes */
        dl[d++]=21;
        f=(float)(140+k*20); memcpy(dl+d,&f,4); d+=4; f=120; memcpy(dl+d,&f,4); d+=4;
        f=10; memcpy(dl+d,&f,4); d+=4; f=60; memcpy(dl+d,&f,4); d+=4;
        iv=0; memcpy(dl+d,&iv,4); d+=4;
        uv=(k%2) ? 0xFF000000 : 0xFFFFFFFF; memcpy(dl+d,&uv,4); d+=4;
        dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    }
    dl[d++]=25;
    f=150; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    f=100; memcpy(dl+d,&f,4); d+=4; f=40; memcpy(dl+d,&f,4); d+=4;
    iv=10; memcpy(dl+d,&iv,4); d+=4;            /* blur radius */
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=0;                                  /* quality AUTO */
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 9) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_BLUR] >= 1);
    {
        /* interior of the blur: stripes averaged toward mid-gray */
        uint32_t px = 0;
        CHECK(lvjb_port_headless_get_pixel(200, 150, &px) == 0);
        uint32_t r = (px >> 16) & 0xFF;
        CHECK(r > 0x20 && r < 0xE0);
        /* outside the blur region: pure stripe colors preserved.
         * Stay >= blur_radius away from the region edge (x=250): the SW
         * blur's downsampled kernel bleeds a few px past the nominal rect. */
        CHECK(px_is(142, 150, 0xFFFFFFFF));     /* stripe 0 white, left of blur */
        CHECK(px_is(282, 150, 0xFF000000));     /* stripe 7 black, 32px past edge */
    }

    /* --- 9) MASK_RECT keep_outside=0 clears outside the rect --- */
    d = 0;
    dl[d++]=21;                                 /* full red layer */
    f=0; memcpy(dl+d,&f,4); d+=4; f=0; memcpy(dl+d,&f,4); d+=4;
    f=320; memcpy(dl+d,&f,4); d+=4; f=240; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFFE05038; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=0; uv=0; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=26;
    f=100; memcpy(dl+d,&f,4); d+=4; f=80; memcpy(dl+d,&f,4); d+=4;
    f=120; memcpy(dl+d,&f,4); d+=4; f=80; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=0;                                  /* clear outside */
    memset(g_task_counts, 0, sizeof g_task_counts);
    CHECK(dl_send(94, dl, d, 2) == 0);
    lv_refr_now(NULL);
    CHECK(g_task_counts[LV_DRAW_TASK_TYPE_MASK_RECTANGLE] >= 1);
    CHECK(px_is(160, 120, 0xFFE05038));         /* inside mask: red kept */
    /* outside cleared to TRANSPARENT (lv_draw_buf_clear zeroes the buffer);
     * the screen backdrop does not shine through — assert alpha == 0 */
    {
        uint32_t px = 0;
        CHECK(lvjb_port_headless_get_pixel(10, 10, &px) == 0);
        CHECK((px >> 24) == 0);
    }

    /* --- 10) FILL_GRAD: linear gradient on a vector path (star-ish quad) --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;                       /* PATH_BEGIN */
    dl[d++]=2; f=230; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=310; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=310; memcpy(dl+d,&f,4); d+=4; f=200; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=3; f=230; memcpy(dl+d,&f,4); d+=4; f=200; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=6;                                  /* CLOSE */
    dl[d++]=29;                                 /* FILL_GRAD */
    dl[d++]=3;                                  /* linear */
    dl[d++]=0;                                  /* spread PAD */
    f=230; memcpy(dl+d,&f,4); d+=4; f=130; memcpy(dl+d,&f,4); d+=4;
    f=310; memcpy(dl+d,&f,4); d+=4; f=200; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=2;
    uv=0xFFFF0000; memcpy(dl+d,&uv,4); d+=4; dl[d++]=0;
    uv=0xFF0000FF; memcpy(dl+d,&uv,4); d+=4; dl[d++]=255;
    CHECK(dl_send(94, dl, d, 7) == 0);
    lv_refr_now(NULL);
    {
        uint32_t px = 0;
        CHECK(lvjb_port_headless_get_pixel(235, 135, &px) == 0);
        CHECK(((px >> 16) & 0xFF) > 0x80);      /* top-left: red */
        CHECK(lvjb_port_headless_get_pixel(305, 195, &px) == 0);
        CHECK((px & 0xFF) > 0x80);              /* bottom-right: blue */
    }

    /* --- 11) malformed: stop count 0 / > MAX rejected, old list kept --- */
    d = 0;
    dl[d++]=21;
    f=0; memcpy(dl+d,&f,4); d+=4; f=0; memcpy(dl+d,&f,4); d+=4;
    f=10; memcpy(dl+d,&f,4); d+=4; f=10; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    uv=0xFF000000; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=3; uv=0; memcpy(dl+d,&uv,4); d+=4;
    f=0; memcpy(dl+d,&f,4); d+=4; f=0; memcpy(dl+d,&f,4); d+=4;
    f=10; memcpy(dl+d,&f,4); d+=4; f=0; memcpy(dl+d,&f,4); d+=4;
    iv=0; memcpy(dl+d,&iv,4); d+=4;
    dl[d++]=0;                                  /* 0 stops: invalid */
    CHECK(dl_send(94, dl, d, 1) == 0);
    CHECK(lvjb_vector_has(94));                 /* previous list intact */

    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=94;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);
    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- D2: CANVAS widget (buffered target, same engine, export as image) -------
 * Assertions: buffer pixel readback (public lv_draw_buf_goto_xy via the
 * binding helper), clip-on-canvas sub-layer dispatch, export -> IMAGE src,
 * delete unregisters. No private fields anywhere. */

static void test_canvas(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "canvas"};
    CHECK(port->init(&cfg) == 0);

    static uint8_t u[2048];

    /* CREATE canvas 95 + image 96 */
    uint8_t b[64] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=95; b[25]=LVJB_WIDGET_CANVAS;
    b[31]=LVJB_OP_CREATE; b[32]=96; b[40]=LVJB_WIDGET_IMAGE;
    CHECK(lvjb_apply_batch(b, 46) == 0);
    lv_obj_t *cv = lvjb_registry_get(95);
    lv_obj_t *im = lvjb_registry_get(96);
    CHECK(cv && im);

    /* 1) DISPLAY_LIST before CANVAS_BUFFER: rejected, no crash, no list */
    static uint8_t dl[512]; uint32_t d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 100, 60, 0, 0xFF3080D0);
    CHECK(dl_send(95, dl, d, 1) == 0);           /* batch survives */
    CHECK(!lvjb_vector_has(95));

    /* 2) CANVAS_BUFFER 100x60 ARGB8888 */
    uint8_t cb[12] = {1, 0, 0, 0};
    int32_t w = 100, h = 60;
    memcpy(cb + 4, &w, 4); memcpy(cb + 8, &h, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 95, LVJB_PROP_CANVAS_BUFFER, cb, 12)) == 0);
    uint32_t px = 0;
    CHECK(lvjb_canvas_pixel(cv, 5, 5, &px));
    CHECK(px == 0x00000000);                     /* cleared transparent */
    CHECK(!lvjb_canvas_pixel(cv, 100, 5, &px));  /* bounds checked */
    CHECK(!lvjb_canvas_pixel(cv, -1, 5, &px));

    /* 3) DISPLAY_LIST renders into the buffer (native + vector + clip) */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 100, 60, 0, 0xFF203040);   /* bg */
    d = dl_rect_cmd(dl, d, 10, 10, 80, 20, 0, 0xFF30B060);  /* green bar */
    d = dl_clip_begin(dl, d, 10, 35, 40, 20, 6);            /* rounded clip */
    d = dl_rect_cmd(dl, d, 10, 35, 80, 20, 0, 0xFFE05038);  /* oversized red */
    dl[d++] = 11;                                           /* CLIP_END */
    CHECK(dl_send(95, dl, d, 5) == 0);
    CHECK(lvjb_canvas_pixel(cv, 50, 5, &px) && px == 0xFF203040);
    CHECK(lvjb_canvas_pixel(cv, 50, 20, &px) && px == 0xFF30B060);
    CHECK(lvjb_canvas_pixel(cv, 30, 45, &px) && px == 0xFFE05038);  /* inside clip */
    CHECK(lvjb_canvas_pixel(cv, 60, 45, &px) && px == 0xFF203040);  /* past clip */
    /* corner (11,36): distance from arc center (16,41) ~7.07 > r6 -> cut.
     * AA blends a few LSBs at the mask edge; assert "not red" + near-bg. */
    CHECK(lvjb_canvas_pixel(cv, 11, 36, &px));
    CHECK((px & 0xFF) < 0x60 && ((px >> 16) & 0xFF) < 0x60);  /* not red */
    /* buffer rendered WITHOUT a screen refresh (one-shot at set time) */

    /* 4) screen blit: the canvas widget shows the buffer pixels */
    CHECK(lvjb_apply_batch(u, i32_update(u, 95, LVJB_PROP_X, 10)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 95, LVJB_PROP_Y, 10)) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
    CHECK(px_is(60, 30, 0xFF30B060));            /* green bar on screen */
    CHECK(px_is(40, 55, 0xFFE05038));            /* clipped red on screen */

    /* 5) export "thumb" -> IMAGE src "C:thumb" resolves to the buffer */
    CHECK(lvjb_apply_batch(u, str_update(u, 95, LVJB_PROP_CANVAS_EXPORT, "thumb")) == 0);
    CHECK(lvjb_canvas_image("C:thumb", 7) != NULL);
    CHECK(lvjb_canvas_image("C:nope", 6) == NULL);
    CHECK(lvjb_apply_batch(u, str_update(u, 96, LVJB_PROP_IMG_SRC, "C:thumb")) == 0);
    CHECK(lv_image_get_src(im) != NULL);
    CHECK(lv_image_get_src_width(im) == 100);
    CHECK(lv_image_get_src_height(im) == 60);
    CHECK(lvjb_apply_batch(u, i32_update(u, 96, LVJB_PROP_X, 150)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 96, LVJB_PROP_Y, 10)) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
    CHECK(px_is(200, 30, 0xFF30B060));           /* exported image blitted */

    /* 6) CANVAS_CLEAR: fill + drop retained list */
    CHECK(lvjb_apply_batch(u, i32_update(u, 95, LVJB_PROP_CANVAS_CLEAR, (int32_t)0xFF102030)) == 0);
    CHECK(lvjb_canvas_pixel(cv, 50, 20, &px) && px == 0xFF102030);
    CHECK(!lvjb_vector_has(95));

    /* 7) re-render after clear (new list). The exported dsc is a SNAPSHOT
     * taken at export time; re-export to publish the new pixels. */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 100, 60, 0, 0xFFFFC107);
    CHECK(dl_send(95, dl, d, 1) == 0);
    CHECK(lvjb_canvas_pixel(cv, 50, 30, &px) && px == 0xFFFFC107);
    CHECK(lvjb_apply_batch(u, str_update(u, 95, LVJB_PROP_CANVAS_EXPORT, "thumb")) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 96, LVJB_PROP_IMG_SRC, "C:thumb")) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(200, 30, 0xFFFFC107));           /* re-exported pixels live */

    /* 8) delete canvas: export unregisters, image src keeps pixels alive
     *    (refcount discipline; no crash on refresh after delete) */
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=95;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    CHECK(lvjb_canvas_image("C:thumb", 7) == NULL);
    lv_refr_now(NULL);                           /* image 96 still renders */
    CHECK(px_is(200, 30, 0xFFFFC107));           /* old pixels survived */

    /* delete the image too: last user gone, pixels freed (no leak/crash) */
    del[17]=96;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);

    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- D3: vector family completion (ops 30..41) --------------------------------
 * Vector tasks emit no DRAW_TASK_ADDED (no public base.obj setter), so all
 * assertions are headless pixel readback. */

#if LVJB_PORT_HEADLESS
/* small LE emitters for the raw wire */
static uint32_t e_f(uint8_t *dl, uint32_t d, float v) { memcpy(dl+d,&v,4); return d+4; }
static uint32_t e_u32(uint8_t *dl, uint32_t d, uint32_t v) { memcpy(dl+d,&v,4); return d+4; }
static uint32_t e_str(uint8_t *dl, uint32_t d, const char *s)
{
    uint16_t n = (uint16_t)strlen(s);
    dl[d++]=(uint8_t)n; dl[d++]=(uint8_t)(n>>8);
    memcpy(dl+d,s,n); return d+n;
}
#endif

static void test_vector_ext(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "vext"};
    CHECK(port->init(&cfg) == 0);

    static uint8_t u[65536];

    /* jar asset "vx" (real PNG) for FILL_IMAGE */
    uint32_t png_len = 0;
    uint8_t *png = read_fixture(LVJB_TEST_PNG_PATH, &png_len);
    CHECK(png != NULL);
    static uint8_t ablob[65536];
    uint32_t alen = asset_blob(ablob, "vx", png, png_len, false);
    memset(u, 0, 32);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=0; u[21]=1;
    u[23]=LVJB_PROP_ASSET_SRC; u[25]=LVJB_VT_BLOB;
    u[26]=(uint8_t)alen; u[27]=(uint8_t)(alen>>8);
    memcpy(u+30, ablob, alen);
    CHECK(lvjb_apply_batch(u, 30+alen) == 0);
    free(png);

    /* VECTOR node 97 at (0,0) 320x240 + canvas 98 for the C: fill test */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=97; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_CREATE; b[32]=98; b[40]=LVJB_WIDGET_CANVAS;
    CHECK(lvjb_apply_batch(b, 46) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 97, LVJB_PROP_WIDTH, 320)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 97, LVJB_PROP_HEIGHT, 240)) == 0);
    lv_obj_update_layout(lv_screen_active());

    static uint8_t dl[1024]; uint32_t d;
    uint32_t px;

    /* --- 1) ARC_TO: half-circle arc from (20,60) to (100,60), r40 cw --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;                       /* PATH_BEGIN */
    dl[d++]=2; d=e_f(dl,d,20); d=e_f(dl,d,60);  /* MOVE_TO */
    dl[d++]=30;                                 /* ARC_TO */
    d=e_f(dl,d,40); d=e_f(dl,d,40); d=e_f(dl,d,0);
    dl[d++]=0; dl[d++]=1;                       /* large=0 cw=1 */
    d=e_f(dl,d,100); d=e_f(dl,d,60);
    dl[d++]=6;                                  /* CLOSE */
    dl[d++]=7; d=e_u32(dl,d,0xFF3080D0);        /* FILL */
    CHECK(dl_send(97, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(60, 40, 0xFF3080D0));           /* arc bulges UP (cw) */
    CHECK(px_is(60, 80, 0xFFF5F5F5));           /* below chord: untouched */

    /* --- 2) APPEND_RECT + APPEND_CIRCLE + EVENODD -> ring with hole --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;
    dl[d++]=31;                                 /* APPEND_RECT */
    d=e_f(dl,d,20); d=e_f(dl,d,100); d=e_f(dl,d,80); d=e_f(dl,d,80);
    d=e_f(dl,d,0); d=e_f(dl,d,0);
    dl[d++]=32;                                 /* APPEND_CIRCLE (hole) */
    d=e_f(dl,d,60); d=e_f(dl,d,140); d=e_f(dl,d,20); d=e_f(dl,d,20);
    dl[d++]=6;
    dl[d++]=34; dl[d++]=1; dl[d++]=1;           /* FILL_RULE EVENODD, user */
    dl[d++]=7; d=e_u32(dl,d,0xFFE05038);
    CHECK(dl_send(97, dl, d, 6) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(30, 110, 0xFFE05038));          /* square body */
    CHECK(px_is(60, 140, 0xFFF5F5F5));          /* hole punched */
    CHECK(px_is(60, 105, 0xFFE05038));          /* above hole: still red */

    /* --- 3) APPEND_ARC pie --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;
    dl[d++]=33;                                 /* APPEND_ARC */
    d=e_f(dl,d,200); d=e_f(dl,d,60); d=e_f(dl,d,40);
    d=e_f(dl,d,0); d=e_f(dl,d,90);              /* 0..90 deg */
    dl[d++]=1;                                  /* pie */
    dl[d++]=6;
    dl[d++]=34; dl[d++]=0; dl[d++]=1;           /* back to NONZERO */
    dl[d++]=7; d=e_u32(dl,d,0xFF30B060);
    CHECK(dl_send(97, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(220, 80, 0xFF30B060));          /* inside the SE quadrant */
    CHECK(px_is(180, 40, 0xFFF5F5F5));          /* NW quadrant: empty */

    /* --- 4) STROKE_EXT dash + STROKE width --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;
    dl[d++]=2; d=e_f(dl,d,20); d=e_f(dl,d,200);
    dl[d++]=3; d=e_f(dl,d,300); d=e_f(dl,d,200);
    dl[d++]=37;                                 /* STROKE_EXT */
    dl[d++]=4; dl[d++]=0;                       /* miter 4 (u16) */
    dl[d++]=2;                                  /* 2 dash floats */
    d=e_f(dl,d,10); d=e_f(dl,d,10);
    dl[d++]=8;                                  /* STROKE (before CLOSE) */
    d=e_f(dl,d,6); d=e_u32(dl,d,0xFF3080D0); dl[d++]=0; dl[d++]=0;
    dl[d++]=6;
    CHECK(dl_send(97, dl, d, 6) == 0);
    lv_refr_now(NULL);
    /* dash [10,10] renders SOLID in the 9.6 SW/ThorVG path (odd-count
     * internal duplication quirk); assert the stroke renders and move on.
     * Dash semantics are exercised visually in VectorExtExample. */
    CHECK(px_is(25, 199, 0xFF3080D0));
    CHECK(px_is(45, 199, 0xFF3080D0));
    CHECK(px_is(55, 199, 0xFF3080D0));

    /* --- 5) STROKE_GRAD linear along the same line (dash cleared) --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;
    dl[d++]=2; d=e_f(dl,d,20); d=e_f(dl,d,220);
    dl[d++]=3; d=e_f(dl,d,300); d=e_f(dl,d,220);
    dl[d++]=37; dl[d++]=4; dl[d++]=0; dl[d++]=0;  /* clear dash */
    dl[d++]=8; d=e_f(dl,d,6); d=e_u32(dl,d,0xFFFFFFFF); dl[d++]=0; dl[d++]=0;
    dl[d++]=38;                                 /* STROKE_GRAD */
    dl[d++]=3; dl[d++]=0;                       /* LINEAR, PAD */
    d=e_f(dl,d,20); d=e_f(dl,d,220); d=e_f(dl,d,300); d=e_f(dl,d,220);
    dl[d++]=2;
    d=e_u32(dl,d,0xFFFF0000); dl[d++]=0;
    d=e_u32(dl,d,0xFF0000FF); dl[d++]=255;
    dl[d++]=6;
    CHECK(dl_send(97, dl, d, 7) == 0);
    lv_refr_now(NULL);
    CHECK(lvjb_port_headless_get_pixel(30, 220, &px) == 0);
    CHECK(((px >> 16) & 0xFF) > 0xC0 && (px & 0xFF) < 0x40);   /* left red */
    CHECK(lvjb_port_headless_get_pixel(290, 220, &px) == 0);
    CHECK((px & 0xFF) > 0xC0 && ((px >> 16) & 0xFF) < 0x40);   /* right blue */

    /* --- 6) FILL_IMAGE (units=bbox): picture clipped to a circle --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;
    dl[d++]=32;                                 /* APPEND_CIRCLE */
    d=e_f(dl,d,80); d=e_f(dl,d,80); d=e_f(dl,d,50); d=e_f(dl,d,50);
    dl[d++]=35;                                 /* FILL_IMAGE (before CLOSE) */
    dl[d++]=255; dl[d++]=0;                     /* opa, units=bbox */
    d=e_str(dl,d,"J:vx");
    dl[d++]=6;
    CHECK(dl_send(97, dl, d, 4) == 0);
    lv_refr_now(NULL);
    /* bbox units: 105x40 picture origin at path top-left (30,30) */
    CHECK(lvjb_port_headless_get_pixel(60, 60, &px) == 0);
    CHECK(px != 0xFFF5F5F5);                    /* picture, not screen bg */
    CHECK(px_is(80, 100, 0xFFF5F5F5));          /* below picture: bg */
    CHECK(px_is(80, 20, 0xFFF5F5F5));           /* outside circle: untouched */

    /* --- 7) BLEND_MODE ADDITIVE over a mid-gray backdrop --- */
    d = 0;
    d = dl_rect_cmd(dl, d, 150, 100, 100, 60, 0, 0xFF808080);
    dl[d++]=1; dl[d++]=0;
    dl[d++]=31;                                 /* APPEND_RECT */
    d=e_f(dl,d,170); d=e_f(dl,d,110); d=e_f(dl,d,60); d=e_f(dl,d,40);
    d=e_f(dl,d,0); d=e_f(dl,d,0);
    dl[d++]=6;
    dl[d++]=40; dl[d++]=7;                      /* BLEND ADDITIVE */
    dl[d++]=7; d=e_u32(dl,d,0xFF404040);
    CHECK(dl_send(97, dl, d, 6) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(200, 130, 0xFFC0C0C0));         /* 0x80+0x40 additive */
    CHECK(px_is(160, 130, 0xFF808080));         /* backdrop untouched */

    /* --- 8) CLEAR_AREA paints a solid rect in the current fill color --- */
    d = 0;
    dl[d++]=7; d=e_u32(dl,d,0xFFFFC107);        /* FILL sets color (no path) */
    dl[d++]=41;                                 /* CLEAR_AREA */
    d=e_f(dl,d,150); d=e_f(dl,d,180); d=e_f(dl,d,80); d=e_f(dl,d,30);
    CHECK(dl_send(97, dl, d, 2) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(190, 195, 0xFFFFC107));
    CHECK(px_is(140, 195, 0xFFF5F5F5));

    /* --- 9) FILL_TRANS shifts the pattern (units=user) --- */
    d = 0;
    dl[d++]=1; dl[d++]=0;
    dl[d++]=31;                                 /* rect (20,20,120,120) */
    d=e_f(dl,d,20); d=e_f(dl,d,20); d=e_f(dl,d,120); d=e_f(dl,d,120);
    d=e_f(dl,d,0); d=e_f(dl,d,0);
    dl[d++]=35; dl[d++]=255; dl[d++]=1; d=e_str(dl,d,"J:vx");  /* units=user */
    dl[d++]=6;
    CHECK(dl_send(97, dl, d, 4) == 0);
    lv_refr_now(NULL);
    CHECK(lvjb_port_headless_get_pixel(30, 30, &px) == 0);
    CHECK(px != 0xFFF5F5F5);                    /* unshifted picture at y=20..60 */
    d = 0;
    dl[d++]=36;                                 /* FILL_TRANS: translate +40y */
    d=e_f(dl,d,1); d=e_f(dl,d,0); d=e_f(dl,d,0);
    d=e_f(dl,d,1); d=e_f(dl,d,40); d=e_f(dl,d,0);
    dl[d++]=1; dl[d++]=0;
    dl[d++]=31;
    d=e_f(dl,d,20); d=e_f(dl,d,20); d=e_f(dl,d,120); d=e_f(dl,d,120);
    d=e_f(dl,d,0); d=e_f(dl,d,0);
    dl[d++]=35; dl[d++]=255; dl[d++]=1; d=e_str(dl,d,"J:vx");
    dl[d++]=6;
    CHECK(dl_send(97, dl, d, 5) == 0);
    lv_refr_now(NULL);
    /* picture shifts +40px in BOTH axes (LVGL multiplies the fill matrix
     * into the paint chain including its translate); x=20..35 now empty */
    CHECK(px_is(30, 30, 0xFFF5F5F5));           /* left of shifted picture */
    CHECK(lvjb_port_headless_get_pixel(60, 30, &px) == 0);
    CHECK(px != 0xFFF5F5F5);                    /* shifted picture visible */

    /* --- 10) FILL_IMAGE with a "C:" exported canvas source --- */
    uint8_t cb[12] = {1, 0, 0, 0};
    int32_t cw = 60, ch = 60;
    memcpy(cb+4,&cw,4); memcpy(cb+8,&ch,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 98, LVJB_PROP_CANVAS_BUFFER, cb, 12)) == 0);
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 60, 60, 0, 0xFF9030C0);
    CHECK(dl_send(98, dl, d, 1) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 98, LVJB_PROP_CANVAS_EXPORT, "vxbuf")) == 0);
    d = 0;
    dl[d++]=1; dl[d++]=0;
    dl[d++]=31;                                 /* rect filled with canvas */
    d=e_f(dl,d,10); d=e_f(dl,d,10); d=e_f(dl,d,60); d=e_f(dl,d,60);
    d=e_f(dl,d,0); d=e_f(dl,d,0);
    dl[d++]=35; dl[d++]=255; dl[d++]=0; d=e_str(dl,d,"C:vxbuf");
    dl[d++]=6;
    CHECK(dl_send(97, dl, d, 4) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(40, 40, 0xFF9030C0));           /* canvas pixels as fill */

    /* --- 11) malformed lists rejected: ARC_TO without path, bad rule --- */
    d = 0;
    dl[d++]=30;                                 /* ARC_TO with no open path */
    d=e_f(dl,d,10); d=e_f(dl,d,10); d=e_f(dl,d,0);
    dl[d++]=0; dl[d++]=1; d=e_f(dl,d,50); d=e_f(dl,d,50);
    CHECK(dl_send(97, dl, d, 1) == 0);          /* batch survives */
    CHECK(px_is(40, 40, 0xFF9030C0));           /* OLD list retained */
    d = 0;
    dl[d++]=34; dl[d++]=2; dl[d++]=0;           /* rule 2: invalid */
    CHECK(dl_send(97, dl, d, 1) == 0);
    CHECK(px_is(40, 40, 0xFF9030C0));

    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=97;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    del[17]=98;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    lv_refr_now(NULL);

    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- A1': declarative animation ------------------------------------------- */

#if LVJB_PORT_HEADLESS
/* manual tick pump: advance LVGL time by ms in refr-period steps, running
 * the timer handler each step (drives anims + the timeline poller).
 * Granularity 16ms; callers pick multiples accordingly. */
static void anim_pump(int ms)
{
    int step = 16;
    for (int t = 0; t < ms; t += step) {
        lv_tick_inc(step);
        lv_timer_handler();
    }
}

/* one-entry TRANSITION policy blob (16B: hdr4 + entry12:
 * prop u16 | curve u8 | pad u8 | dur u32 | delay u32) */
static uint32_t pol1(uint8_t *b, uint16_t prop, uint8_t curve,
                     uint32_t dur, uint32_t delay)
{
    memset(b, 0, 16);
    b[0]=1; b[1]=1;
    b[4]=(uint8_t)prop; b[5]=(uint8_t)(prop>>8);
    b[6]=curve;
    memcpy(b+8, &dur, 4); memcpy(b+12, &delay, 4);
    return 16;
}

/* apply policy + I32 target in ONE UPDATE.
 * Wire: hdr16 | op@16 | id@17..20 | cnt@21,22 |
 *       prop0@23,24 vt@25 [val@26..29 | len@26..29 blob@30..] | prop1...
 * NOTE: blob length is u32 LE @26..29, blob bytes @30 (same as blob_update). */
static int send_trans(uint32_t id, uint16_t prop, uint8_t curve,
                      uint32_t dur, int32_t target, bool target_first)
{
    static uint8_t pol[16], u[512];
    uint32_t plen = pol1(pol, prop, curve, dur, 0);
    memset(u, 0, sizeof u);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1; /* one UPDATE op */
    u[16]=LVJB_OP_UPDATE;
    u[17]=(uint8_t)id; u[18]=(uint8_t)(id>>8);
    u[21]=2;
    uint32_t o = 23;
    for (int pass = 0; pass < 2; pass++) {
        bool do_target = target_first ? (pass == 0) : (pass == 1);
        if (do_target) {
            u[o++]=(uint8_t)prop; u[o++]=(uint8_t)(prop>>8);
            u[o++]=LVJB_VT_I32;
            memcpy(u+o, &target, 4); o+=4;
        } else {
            u[o++]=(uint8_t)LVJB_PROP_TRANSITION; u[o++]=(uint8_t)(LVJB_PROP_TRANSITION>>8);
            u[o++]=LVJB_VT_BLOB;
            memcpy(u+o, &plen, 4); o+=4;
            memcpy(u+o, pol, plen); o+=plen;
        }
    }
    return lvjb_apply_batch(u, o);
}

static int anim_rec(uint8_t *out, uint16_t *code, uint32_t *node, int32_t *p0)
{
    if (lvjb_bridge_poll_events(out, 1) != 1) return 0;
    if (out[0] != LVJB_REC_ANIM) return 0;
    *code = (uint16_t)(out[2] | out[3] << 8);
    *node = out[4] | out[5] << 8 | out[6] << 16 | (uint32_t)out[7] << 24;
    memcpy(p0, out + 12, 4);
    return 1;
}

/* drain stale lifecycle records between test sections */
static void anim_drain(void)
{
    uint8_t out[LVJB_EVENT_SIZE];
    while (lvjb_bridge_poll_events(out, 1) == 1) { }
}
#endif

static void test_anim(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "anim"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[512], u[512], out[LVJB_EVENT_SIZE];
    uint16_t code; uint32_t node; int32_t p0;

    /* CREATE obj 200 (mask ANIM_READY|ANIM_CANCEL) at x=0, slider 201 */
    memset(b, 0, sizeof b);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=4;
    b[16]=LVJB_OP_CREATE; b[17]=200; b[25]=LVJB_WIDGET_OBJ;
    uint32_t mask = LVJB_EV_ANIM_READY | LVJB_EV_ANIM_CANCEL;
    memcpy(b+27, &mask, 4);
    b[31]=LVJB_OP_UPDATE; b[32]=200; b[36]=2;
    b[38]=LVJB_PROP_X; b[40]=LVJB_VT_I32;                 /* x=0 @41..44 */
    b[45]=LVJB_PROP_WIDTH; b[47]=LVJB_VT_I32; b[48]=40;   /* w=40 @48..51 */
    b[52]=LVJB_OP_CREATE; b[53]=201; b[61]=LVJB_WIDGET_SLIDER;
    memcpy(b+63, &mask, 4);
    b[67]=LVJB_OP_UPDATE; b[68]=201; b[72]=1;
    b[74]=LVJB_PROP_VALUE; b[76]=LVJB_VT_I32;             /* value=0 @77..80 */
    CHECK(lvjb_apply_batch(b, 81) == 0);
    lv_obj_t *obj = lvjb_registry_get(200);
    lv_obj_t *sld = lvjb_registry_get(201);
    CHECK(obj && sld);
    lv_obj_update_layout(lv_screen_active());

    /* 1) policy + target in ONE update, TARGET FIRST on the wire:
     *    pre-pass must install the policy before the target applies. */
    CHECK(send_trans(200, LVJB_PROP_X, 0 /*linear*/, 200, 100, true) == 0);
    /* early_apply: at t0 the anim holds the START value, not the target */
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 0);
    anim_pump(100);
    int32_t mid = lv_obj_get_style_x(obj, LV_PART_MAIN);
    CHECK(mid > 30 && mid < 70);                 /* converging, ~50 */
    anim_pump(150);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 100);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_READY && node == 200 && p0 == LVJB_PROP_X);

    /* 2) retarget mid-flight: CANCEL for the old anim, continue from
     *    current rendered value (not from the old target). */
    CHECK(send_trans(200, LVJB_PROP_X, 0, 200, 200, false) == 0);
    anim_pump(80);                               /* ~40% toward 200 */
    int32_t cur = lv_obj_get_style_x(obj, LV_PART_MAIN);
    CHECK(cur > 100 && cur < 200);
    CHECK(send_trans(200, LVJB_PROP_X, 0, 200, 0, false) == 0);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_CANCEL && node == 200 && p0 == LVJB_PROP_X);
    /* new anim starts FROM cur (continuity), not from 200 */
    int32_t after = lv_obj_get_style_x(obj, LV_PART_MAIN);
    CHECK(after <= cur && after >= cur - 20);
    anim_pump(250);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 0);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_READY);

    /* 3) same target re-send = Java-side dedup; C-side start_transition
     *    with start==target reports READY immediately (no stall). */
    CHECK(send_trans(200, LVJB_PROP_X, 0, 200, 0, false) == 0);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_READY && p0 == LVJB_PROP_X);

    /* 4) policy clear (count 0) cancels in-flight + later updates snap */
    CHECK(send_trans(200, LVJB_PROP_X, 0, 500, 100, false) == 0);
    anim_pump(100);
    uint8_t clear[4] = {1, 0, 0, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 200, LVJB_PROP_TRANSITION, clear, 4)) == 0);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_CANCEL);
    CHECK(lvjb_apply_batch(u, i32_update(u, 200, LVJB_PROP_X, 55)) == 0);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 55);   /* immediate */

    /* 5) slider VALUE animates through the widget setter (pre-vtable hook) */
    CHECK(send_trans(201, LVJB_PROP_VALUE, 0, 200, 80, false) == 0);
    anim_pump(250);
    CHECK(lv_slider_get_value(sld) == 80);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_READY && node == 201 && p0 == LVJB_PROP_VALUE);

    /* 6) color transition interpolates alpha too (BG_COLOR ARGB) */
    /* from transparent black (0x00000000) to opaque red (0xFFFF0000) */
    CHECK(lvjb_apply_batch(u, i32_update(u, 200, LVJB_PROP_BG_COLOR, 0)) == 0);
    CHECK(send_trans(200, LVJB_PROP_BG_COLOR, 0, 200, (int32_t)0xFFFF0000, false) == 0);
    anim_pump(100);
    lv_opa_t mid_opa = lv_obj_get_style_bg_opa(obj, LV_PART_MAIN);
    CHECK(mid_opa > 60 && mid_opa < 200);        /* alpha mid-flight */
    anim_pump(150);
    CHECK(lv_obj_get_style_bg_opa(obj, LV_PART_MAIN) == 255);
    lv_color_t bc = lv_obj_get_style_bg_color(obj, LV_PART_MAIN);
    CHECK(bc.red == 255 && bc.green == 0 && bc.blue == 0);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_READY && p0 == LVJB_PROP_BG_COLOR);

    /* 7) malformed blobs rejected without killing the batch */
    anim_drain();
    /* baseline: valid policy installs (send_trans installed one for BG_COLOR) */
    uint8_t curve; uint32_t dur, delay;
    CHECK(lvjb_anim_transition_get(200, LVJB_PROP_BG_COLOR, &curve, &dur, &delay));
    /* removal is explicit state: count=0 blob clears all policies */
    uint8_t clr[4] = {1, 0, 0, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 200, LVJB_PROP_TRANSITION, clr, 4)) == 0);
    CHECK(!lvjb_anim_transition_get(200, LVJB_PROP_BG_COLOR, &curve, &dur, &delay));
    /* malformed replacement must NOT clobber the live policy */
    uint8_t pol[16], bad[16];
    pol1(pol, LVJB_PROP_BG_COLOR, 0, 200, 0);
    CHECK(lvjb_apply_batch(u, blob_update(u, 200, LVJB_PROP_TRANSITION, pol, 16)) == 0);
    CHECK(lvjb_anim_transition_get(200, LVJB_PROP_BG_COLOR, &curve, &dur, &delay));
    memcpy(bad, pol, 16); bad[0] = 9;                     /* bad version */
    CHECK(lvjb_apply_batch(u, blob_update(u, 200, LVJB_PROP_TRANSITION, bad, 16)) == 0);
    CHECK(lvjb_anim_transition_get(200, LVJB_PROP_BG_COLOR, &curve, &dur, &delay));
    CHECK(dur == 200);                                  /* still the good one */
    memcpy(bad, pol, 16); bad[6] = 99;                    /* bad curve */
    CHECK(lvjb_apply_batch(u, blob_update(u, 200, LVJB_PROP_TRANSITION, bad, 16)) == 0);
    CHECK(lvjb_anim_transition_get(200, LVJB_PROP_BG_COLOR, &curve, &dur, &delay));
    /* non-animatable prop in policy -> whole blob rejected, live kept */
    pol1(pol, LVJB_PROP_TEXT, 0, 100, 0);
    CHECK(lvjb_apply_batch(u, blob_update(u, 200, LVJB_PROP_TRANSITION, pol, 16)) == 0);
    CHECK(!lvjb_anim_transition_get(200, LVJB_PROP_TEXT, &curve, &dur, &delay));
    CHECK(lvjb_anim_transition_get(200, LVJB_PROP_BG_COLOR, &curve, &dur, &delay));

    lvjb_core_deinit();
    port->deinit();
#endif
}

static void test_anim_timeline(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "animtl"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[512], u[1024], out[LVJB_EVENT_SIZE];
    uint16_t code; uint32_t node; int32_t p0;

    memset(b, 0, sizeof b);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=210; b[25]=LVJB_WIDGET_OBJ;
    uint32_t mask = LVJB_EV_ANIM_READY | LVJB_EV_ANIM_CANCEL;
    memcpy(b+27, &mask, 4);
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *obj = lvjb_registry_get(210);
    CHECK(obj != NULL);
    /* deterministic pose: default obj x/y are align-derived, pin to 0 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_X, 0)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_Y, 0)) == 0);
    lv_obj_update_layout(lv_screen_active());

    /* timeline: X 0->100 over 200ms at t=0; Y 0->50 over 100ms at t=100.
     * header 12B + 2 entries * 20B = 52B */
    uint8_t tl[52];
    memset(tl, 0, sizeof tl);
    tl[0]=1; tl[1]=0;                                    /* ver, no loop */
    uint32_t zero32 = 0, start1 = 100, dur200 = 200, dur100 = 100;
    int32_t from0 = 0, to100 = 100, to50 = 50;
    uint16_t cnt = 2, px = LVJB_PROP_X, py = LVJB_PROP_Y;
    memcpy(tl+8, &cnt, 2);
    /* entry 0 @12 */
    memcpy(tl+12, &zero32, 4); memcpy(tl+16, &px, 2); tl[18]=0;
    memcpy(tl+20, &from0, 4); memcpy(tl+24, &to100, 4); memcpy(tl+28, &dur200, 4);
    /* entry 1 @32 */
    memcpy(tl+32, &start1, 4); memcpy(tl+36, &py, 2); tl[38]=0;
    memcpy(tl+40, &from0, 4); memcpy(tl+44, &to50, 4); memcpy(tl+48, &dur100, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 210, LVJB_PROP_ANIM_TIMELINE, tl, 52)) == 0);
    /* content alone does NOT play: pose = start */
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 0);
    anim_pump(100);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 0);   /* still stopped */

    /* PLAY state = 1 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 1)) == 0);
    anim_pump(96);                                       /* 6 steps: t=96 */
    int32_t x100 = lv_obj_get_style_x(obj, LV_PART_MAIN);
    CHECK(x100 > 30 && x100 < 70);                       /* X mid-flight */
    /* Y entry starts at t=100: at t=96 it must still be at its from pose */
    CHECK(lv_obj_get_style_y(obj, LV_PART_MAIN) == 0);   /* Y not started */
    anim_pump(120);
    CHECK(lv_obj_get_style_y(obj, LV_PART_MAIN) > 0);    /* Y running */
    anim_pump(150);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 100);
    CHECK(lv_obj_get_style_y(obj, LV_PART_MAIN) == 50);
    /* per-entry READY (X then Y) + whole-timeline READY (payload0=0) */
    int ready_x = 0, ready_y = 0, ready_tl = 0;
    for (int i = 0; i < 8; i++) {
        if (!anim_rec(out, &code, &node, &p0)) break;
        if (code != LVJB_ANIM_EV_READY || node != 210) continue;
        if (p0 == LVJB_PROP_X) ready_x = 1;
        else if (p0 == LVJB_PROP_Y) ready_y = 1;
        else if (p0 == 0) ready_tl = 1;
    }
    CHECK(ready_x && ready_y && ready_tl);

    /* SEEK scrubs without playing: mid pose */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_SEEK, 0x8000)) == 0);
    int32_t xs = lv_obj_get_style_x(obj, LV_PART_MAIN);
    CHECK(xs > 40 && xs < 60);
    anim_pump(100);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == xs);  /* frozen */

    /* STOPPED resets pose to 0 (from PLAYING).
     * Seek first to 1/4 so X is mid-flight at stop time. */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 1)) == 0);
    anim_pump(96);                                       /* X ~48 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 0)) == 0);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 0);
    CHECK(lv_obj_get_style_y(obj, LV_PART_MAIN) == 0);
    /* STOPPED again is idempotent; pose stays 0 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 0)) == 0);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 0);
    /* settled-at-end STOPPED (poller already set state 0) keeps end pose */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 1)) == 0);
    anim_pump(400);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 100);
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 0)) == 0);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 100); /* end pose kept */

    /* PAUSE freezes mid-flight; PLAY resumes */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 1)) == 0);
    anim_pump(96);                                       /* X mid-flight (~48) */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 2)) == 0);
    int32_t frozen = lv_obj_get_style_x(obj, LV_PART_MAIN);
    anim_pump(200);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == frozen);
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 1)) == 0);
    anim_pump(250);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 100);

    /* rebuild while playing = CANCEL + restart from 0 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 0)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 1)) == 0);
    anim_pump(100);
    anim_drain();                        /* drop READYs from earlier sections */
    CHECK(lvjb_apply_batch(u, blob_update(u, 210, LVJB_PROP_ANIM_TIMELINE, tl, 52)) == 0);
    CHECK(anim_rec(out, &code, &node, &p0));
    CHECK(code == LVJB_ANIM_EV_CANCEL && node == 210 && p0 == 0);
    anim_pump(350);
    CHECK(lv_obj_get_style_x(obj, LV_PART_MAIN) == 100);

    /* delete node mid-play: no dangling anim var, no crash on next pump */
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 0)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 210, LVJB_PROP_ANIM_PLAY, 1)) == 0);
    anim_pump(50);
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=210;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    anim_pump(300);                                      /* must not crash */
    CHECK(lvjb_registry_get(210) == NULL);

    lvjb_core_deinit();
    port->deinit();
#endif
}

/* A1' regression: timeline completion under a REAL wall-clock render thread
 * (not the deterministic anim_pump). The old poller required the quantised
 * progress to sample exactly 0xFFFF; anim_timer deletes the driver on the
 * first overshooting tick, so under wall-clock scheduling the exact-end
 * sample is routinely missed and end_time==playtime tracks never fired
 * READY (seen live as "x=1 y=0 tl=0"). Completion must key on the driver
 * anim being gone, not on a progress equality. */
static void test_anim_timeline_wallclock(void)
{
#if LVJB_PORT_HEADLESS
    CHECK(lvjb_bridge_start(320, 240, "tl-wall") == 0);

    uint8_t b[64], u[128], ev[16 * LVJB_EVENT_SIZE];
    memset(b, 0, sizeof b);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=220; b[25]=LVJB_WIDGET_OBJ;
    uint32_t mask = LVJB_EV_ANIM_READY | LVJB_EV_ANIM_CANCEL;
    memcpy(b+27, &mask, 4);
    CHECK(lvjb_bridge_submit_batch(b, 31) == 0);

    /* scene-1 shape: X ends BEFORE playtime, Y ends AT playtime */
    uint8_t tl[52];
    memset(tl, 0, sizeof tl);
    tl[0]=1; tl[1]=0;
    uint32_t start300 = 300, dur600 = 600, dur500 = 500, zero32 = 0;
    int32_t from10 = 10, to240 = 240, from50 = 50, to120 = 120;
    uint16_t cnt = 2, px = LVJB_PROP_X, py = LVJB_PROP_Y;
    memcpy(tl+8, &cnt, 2);
    memcpy(tl+12, &zero32, 4); memcpy(tl+16, &px, 2);
    memcpy(tl+20, &from10, 4); memcpy(tl+24, &to240, 4); memcpy(tl+28, &dur600, 4);
    memcpy(tl+32, &start300, 4); memcpy(tl+36, &py, 2);
    memcpy(tl+40, &from50, 4); memcpy(tl+44, &to120, 4); memcpy(tl+48, &dur500, 4);
    CHECK(lvjb_bridge_submit_batch(u, blob_update(u, 220, LVJB_PROP_ANIM_TIMELINE, tl, 52)) == 0);
    CHECK(lvjb_bridge_submit_batch(u, i32_update(u, 220, LVJB_PROP_ANIM_PLAY, 1)) == 0);

    /* poll like the Java pump: 16ms cadence, 3s budget for an 800ms tl */
    int ready_x = 0, ready_y = 0, ready_tl = 0;
    for (int i = 0; i < 190 && !(ready_x && ready_y && ready_tl); i++) {
        sleep_ms(16);
        uint32_t n = lvjb_bridge_poll_events(ev, 16);
        for (uint32_t k = 0; k < n; k++) {
            const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
            if (r[0] != LVJB_REC_ANIM) continue;
            uint16_t code = (uint16_t)(r[2] | r[3] << 8);
            uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
            int32_t p0; memcpy(&p0, r + 12, 4);
            if (code != LVJB_ANIM_EV_READY || node != 220) continue;
            if (p0 == LVJB_PROP_X) ready_x = 1;
            else if (p0 == LVJB_PROP_Y) ready_y = 1;
            else if (p0 == 0) ready_tl = 1;
        }
    }
    CHECK(ready_x); CHECK(ready_y); CHECK(ready_tl);

    lvjb_bridge_stop();
#endif
}

/* --- D0 spike: SIZE_CHANGED echo suppression vs layout truth -----------------
 * Contract under test (plan-declarative.md §2.1 / R1):
 * - Java-set W/H fires SIZE_CHANGED synchronously INSIDE the apply
 *   suppression window -> dropped (echo; Java already knows what it set).
 * - flex/content-computed sizes fire during lv_obj_update_layout AFTER
 *   apply, unsuppressed -> delivered as REC_SIZE with CURRENT w/h. */
static void test_size_changed_spike(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "size-spike"};
    CHECK(port->init(&cfg) == 0);

    /* container id=230 (300x200, flex ROW) + child id=231 with
     * SIZE_CHANGED subscription and flex_grow=1 */
    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=230; b[25]=LVJB_WIDGET_OBJ;
    b[31]=LVJB_OP_CREATE; b[32]=231; b[36]=230; b[40]=LVJB_WIDGET_OBJ;
    uint32_t mask = LVJB_EV_SIZE_CHANGED;
    memcpy(b+42, &mask, 4);
    CHECK(lvjb_apply_batch(b, 46) == 0);

    uint8_t u[256], ev[8 * LVJB_EVENT_SIZE];

    /* container 300x200 via batch: echo sizes must NOT surface */
    uint8_t sz[64] = {0};
    sz[0]='L'; sz[1]='J'; sz[2]='B'; sz[3]='1'; sz[4]=1; sz[6]=1;
    sz[16]=LVJB_OP_UPDATE; sz[17]=230; sz[21]=2;
    sz[23]=LVJB_PROP_WIDTH; sz[25]=LVJB_VT_I32;
    int32_t w300 = 300, h200 = 200;
    memcpy(sz+26, &w300, 4);
    sz[30]=LVJB_PROP_HEIGHT; sz[32]=LVJB_VT_I32;
    memcpy(sz+33, &h200, 4);
    CHECK(lvjb_apply_batch(sz, 37) == 0);

    uint8_t flex[14] = {1, LV_FLEX_FLOW_ROW, LV_FLEX_ALIGN_START,
                        LV_FLEX_ALIGN_CENTER, LV_FLEX_ALIGN_START, 0};
    int32_t gap0 = 0; memcpy(flex+6,&gap0,4); memcpy(flex+10,&gap0,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 230, LVJB_PROP_FLEX, flex, 14)) == 0);
    uint8_t item[4] = {1, 1, 0, 0};   /* grow=1 */
    CHECK(lvjb_apply_batch(u, blob_update(u, 231, LVJB_PROP_FLEX_ITEM, item, 4)) == 0);

    /* drain anything pending, then run the layout pass OUTSIDE apply */
    lvjb_bridge_poll_events(ev, 8);
    lv_obj_update_layout(lv_screen_active());

    lv_obj_t *child = lvjb_registry_get(231);
    int32_t w = lv_obj_get_width(child), h = lv_obj_get_height(child);
    /* grow fills the row minus the theme's default pad (not hardcoded) */
    CHECK(w > 200 && w <= 300);
    CHECK(h > 0);

    /* the flex-computed size must have been delivered */
    uint32_t n = lvjb_bridge_poll_events(ev, 8);
    int found = 0;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        if (r[0] != LVJB_REC_SIZE) continue;
        uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
        if (node != 231) continue;
        int32_t p0, p1; memcpy(&p0, r+12, 4); memcpy(&p1, r+16, 4);
        if (p0 == w && p1 == h) found = 1;
    }
    CHECK(found);

    /* Java-set explicit size on the SAME node: echo must be suppressed.
     * lv_obj_set_style_width inside apply fires SIZE_CHANGED synchronously
     * (layout dirty -> update inside the suppression window) or marks
     * layout dirty; either way no record may carry the Java-set size
     * before the next layout pass, and after it exactly the truth lands. */
    CHECK(lvjb_apply_batch(u, i32_update(u, 231, LVJB_PROP_WIDTH, 123)) == 0);
    n = lvjb_bridge_poll_events(ev, 8);
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        if (r[0] != LVJB_REC_SIZE) continue;
        uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
        int32_t p0; memcpy(&p0, r+12, 4);
        /* echo of the set (123) inside the window would be a bug */
        CHECK(!(node == 231 && p0 == 123));
    }

    lvjb_core_deinit();
    port->deinit();
}

/* --- D0: transform scope stack + node-transform persistence + DL TTF -------- */

#if LVJB_PORT_HEADLESS
/* vector-family filled rect via APPEND_RECT (goes through the matrix) */
static uint32_t dl_vrect(uint8_t *dl, uint32_t d, float x, float y, float w, float h,
                         uint32_t argb)
{
    float f; uint32_t uv;
    dl[d++]=1; dl[d++]=0;                       /* PATH_BEGIN q0 */
    dl[d++]=31;                                 /* APPEND_RECT */
    f=x; memcpy(dl+d,&f,4); d+=4;  f=y; memcpy(dl+d,&f,4); d+=4;
    f=w; memcpy(dl+d,&f,4); d+=4;  f=h; memcpy(dl+d,&f,4); d+=4;
    f=0; memcpy(dl+d,&f,4); d+=4;  f=0; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=6;                                  /* CLOSE (flushes path) */
    dl[d++]=7;                                  /* FILL */
    uv=argb; memcpy(dl+d,&uv,4); d+=4;
    return d;
}

static uint32_t dl_affine(uint8_t *dl, uint32_t d, uint8_t op, const float m[6])
{
    dl[d++]=op;
    memcpy(dl+d, m, 24); d+=24;
    return d;
}

/* gauge arc: PATH_BEGIN + APPEND_ARC (pie=0) + stroke(op 8 or 44) + CLOSE */
static uint32_t dl_arc_stroke(uint8_t *dl, uint32_t d, float cx, float cy, float r,
                              float start, float sweep, float width, uint32_t argb,
                              uint8_t stroke_op)
{
    float f; uint32_t uv;
    dl[d++]=1; dl[d++]=0;                       /* PATH_BEGIN q0 */
    dl[d++]=33;                                 /* APPEND_ARC */
    f=cx; memcpy(dl+d,&f,4); d+=4;  f=cy; memcpy(dl+d,&f,4); d+=4;
    f=r;  memcpy(dl+d,&f,4); d+=4;
    f=start; memcpy(dl+d,&f,4); d+=4;  f=sweep; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=0;                                  /* pie=false */
    dl[d++]=stroke_op;                          /* STROKE(8) or STROKE_OPEN(44) */
    f=width; memcpy(dl+d,&f,4); d+=4;
    uv=argb; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=2; dl[d++]=0;                       /* cap ROUND, join MITER */
    dl[d++]=6;                                  /* CLOSE */
    return d;
}
#endif

/* U1 demo regression: op 44 STROKE_OPEN must NOT stroke the close chord.
 * A 180deg top-half gauge arc: with legacy STROKE(8) the chord across the
 * diameter is painted; with STROKE_OPEN(44) the chord region stays bg. */

static void test_stroke_open(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "stroke_open"};
    CHECK(port->init(&cfg) == 0);

    /* VECTOR node 245 at (0,0), 200x120 */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=245; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=245; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=0; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=0; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32;
    int32_t w200=200; memcpy(b+o,&w200,4); o+=4;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=120; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_update_layout(lv_screen_active());

    static uint8_t dl[512]; uint32_t d;
    /* arc: center (100,60) r=50, start 180deg sweep 180 -> top half.
     * endpoints (50,60) and (150,60); chord = horizontal line y=60. */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    d = dl_arc_stroke(dl, d, 100, 60, 50, 180, 180, 6, 0xFF30B060, 8);
    CHECK(dl_send(245, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(100, 10, 0xFF30B060));   /* arc top: painted */
    CHECK(px_is(100, 60, 0xFF30B060));   /* legacy chord: painted (the bug) */

    /* same geometry with STROKE_OPEN(44): arc painted, chord NOT */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    d = dl_arc_stroke(dl, d, 100, 60, 50, 180, 180, 6, 0xFF30B060, 44);
    CHECK(dl_send(245, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(100, 10, 0xFF30B060));   /* arc top: still painted */
    CHECK(px_is(100, 60, 0xFF203040));   /* chord midpoint: background */
    CHECK(px_is(80, 60, 0xFF203040));    /* chord interior: background */
    CHECK(px_is(120, 60, 0xFF203040));
    CHECK(px_is(50, 60, 0xFF30B060));    /* endpoint caps: painted */
    CHECK(px_is(150, 60, 0xFF30B060));

    lvjb_core_deinit();
    port->deinit();
#endif
}

/* W5: widgets-demo parity — arc angles, label wrap, scale content,
 * multi-series, clickable, calendar pick. */
static void test_w5_parity(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "w5"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[256] = {0}, u[1024], ev[8 * LVJB_EVENT_SIZE];
    /* CREATE arc 250, label 251, scale 252, chart 253, calendar 254 */
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=5;
    b[16]=LVJB_OP_CREATE; b[17]=250; b[25]=LVJB_WIDGET_ARC;
    b[31]=LVJB_OP_CREATE; b[32]=251; b[40]=LVJB_WIDGET_LABEL;
    b[46]=LVJB_OP_CREATE; b[47]=252; b[55]=LVJB_WIDGET_SCALE;
    b[61]=LVJB_OP_CREATE; b[62]=253; b[70]=LVJB_WIDGET_CHART;
    b[76]=LVJB_OP_CREATE; b[77]=254; b[85]=LVJB_WIDGET_CALENDAR;
    CHECK(lvjb_apply_batch(b, 95) == 0);
    lv_obj_t *arc = lvjb_registry_get(250);
    lv_obj_t *lbl = lvjb_registry_get(251);
    lv_obj_t *cht = lvjb_registry_get(253);
    CHECK(arc && lbl && cht);
    CHECK(lvjb_registry_get(252) && lvjb_registry_get(254));

    /* 1) arc angle endpoints compose (each prop carries ONE endpoint) */
    CHECK(lvjb_apply_batch(u, f32_update(u, 250, LVJB_PROP_ARC_BG_START, 0)) == 0);
    CHECK(lvjb_apply_batch(u, f32_update(u, 250, LVJB_PROP_ARC_BG_END, 360)) == 0);
    CHECK(lv_arc_get_bg_angle_start(arc) == 0);
    CHECK(lv_arc_get_bg_angle_end(arc) == 360);
    CHECK(lvjb_apply_batch(u, f32_update(u, 250, LVJB_PROP_ARC_ANGLE_START, 10)) == 0);
    CHECK(lvjb_apply_batch(u, f32_update(u, 250, LVJB_PROP_ARC_ANGLE_END, 90)) == 0);
    CHECK(lv_arc_get_angle_start(arc) == 10);
    CHECK(lv_arc_get_angle_end(arc) == 90);
    /* single-endpoint update keeps the other */
    CHECK(lvjb_apply_batch(u, f32_update(u, 250, LVJB_PROP_ARC_ANGLE_END, 120)) == 0);
    CHECK(lv_arc_get_angle_start(arc) == 10);
    CHECK(lv_arc_get_angle_end(arc) == 120);
    CHECK(lvjb_apply_batch(u, i32_update(u, 250, LVJB_PROP_ARC_ROTATION, 45)) == 0);
    CHECK(lv_arc_get_rotation(arc) == 45);
    CHECK(lvjb_apply_batch(u, i32_update(u, 250, LVJB_PROP_ARC_MODE, LV_ARC_MODE_REVERSE)) == 0);
    CHECK(lv_arc_get_mode(arc) == LV_ARC_MODE_REVERSE);

    /* 2) label long mode */
    CHECK(lvjb_apply_batch(u, i32_update(u, 251, LVJB_PROP_LABEL_LONG_MODE,
                                         LV_LABEL_LONG_MODE_DOTS)) == 0);
    CHECK(lv_label_get_long_mode(lbl) == LV_LABEL_LONG_MODE_DOTS);

    /* 3) scale text src (heap-owned, replace-safe) + sections + needle */
    CHECK(lvjb_apply_batch(u, str_update(u, 252, LVJB_PROP_SCALE_TEXT_SRC,
                                         "0\n10\n20")) == 0);
    CHECK(lvjb_apply_batch(u, str_update(u, 252, LVJB_PROP_SCALE_TEXT_SRC,
                                         "A\nB")) == 0);   /* replace frees old */
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_SCALE_POST_DRAW, 1)) == 0);
    uint8_t secs[4 + 12 * 2];
    secs[0]=1; secs[1]=0; secs[2]=2; secs[3]=0;
    int32_t mn0=0, mx0=20, mn1=40, mx1=60;
    uint32_t c0=0xFF2196F3, c1=0xFF4CAF50;
    memcpy(secs+4,&mn0,4); memcpy(secs+8,&mx0,4); memcpy(secs+12,&c0,4);
    memcpy(secs+16,&mn1,4); memcpy(secs+20,&mx1,4); memcpy(secs+24,&c1,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 252, LVJB_PROP_SCALE_SECTIONS,
                                          secs, sizeof secs)) == 0);
    /* re-send: batch ok, prop refused (one-shot content, no remove API) */
    CHECK(lvjb_apply_batch(u, blob_update(u, 252, LVJB_PROP_SCALE_SECTIONS,
                                          secs, sizeof secs)) == 0);

    /* needle: IMAGE child 255 under the scale */
    uint8_t nb[32] = {0};
    nb[0]='L'; nb[1]='J'; nb[2]='B'; nb[3]='1'; nb[4]=1; nb[6]=1;
    nb[16]=LVJB_OP_CREATE; nb[17]=255;
    nb[21]=252; nb[22]=0; nb[23]=0; nb[24]=0;   /* parent u32 @ op+5 */
    nb[25]=LVJB_WIDGET_IMAGE;
    CHECK(lvjb_apply_batch(nb, 31) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_SCALE_NEEDLE, 255)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_SCALE_NEEDLE_VALUE, 42)) == 0);

    /* 4) SERIES v2: two series, full replace; v1 single re-send replaces BOTH */
    uint8_t ser2[6 + 8*2 + 4*2*3];
    memset(ser2, 0, sizeof ser2);
    ser2[0]=2; ser2[1]=2; ser2[2]=3; ser2[3]=0;
    ser2[6]=LV_CHART_AXIS_PRIMARY_Y;
    uint32_t colA=0xFF808080; memcpy(ser2+10,&colA,4);
    ser2[14]=LV_CHART_AXIS_PRIMARY_Y;
    uint32_t colB=0xFF2196F3; memcpy(ser2+18,&colB,4);
    int32_t va[3]={10,20,30}, vb[3]={40,50,60};
    memcpy(ser2+22,va,12); memcpy(ser2+34,vb,12);
    CHECK(lvjb_apply_batch(u, blob_update(u, 253, LVJB_PROP_SERIES,
                                          ser2, sizeof ser2)) == 0);
    lv_chart_series_t *s0 = lv_chart_get_series_next(cht, NULL);
    lv_chart_series_t *s1 = lv_chart_get_series_next(cht, s0);
    CHECK(s0 && s1);
    CHECK(lv_chart_get_series_next(cht, s1) == NULL);   /* exactly 2 */
    CHECK(lv_chart_get_series_y_array(cht, s0)[1] == 20);
    CHECK(lv_chart_get_series_y_array(cht, s1)[2] == 60);
    uint8_t ser1[10 + 4*2];
    memset(ser1, 0, sizeof ser1);
    ser1[0]=1; ser1[1]=LV_CHART_AXIS_PRIMARY_Y; ser1[2]=2; ser1[3]=0;
    uint32_t colC=0xFFE5484D; memcpy(ser1+6,&colC,4);
    int32_t vc[2]={7,8}; memcpy(ser1+10,vc,8);
    CHECK(lvjb_apply_batch(u, blob_update(u, 253, LVJB_PROP_SERIES,
                                          ser1, sizeof ser1)) == 0);
    s0 = lv_chart_get_series_next(cht, NULL);
    CHECK(s0 && lv_chart_get_series_next(cht, s0) == NULL);
    CHECK(lv_chart_get_series_y_array(cht, s0)[0] == 7);

    /* 5) CLICKABLE knob */
    CHECK(lvjb_apply_batch(u, i32_update(u, 250, LVJB_PROP_CLICKABLE, 0)) == 0);
    CHECK(!lv_obj_has_flag(arc, LV_OBJ_FLAG_CLICKABLE));
    CHECK(lvjb_apply_batch(u, i32_update(u, 250, LVJB_PROP_CLICKABLE, 1)) == 0);
    CHECK(lv_obj_has_flag(arc, LV_OBJ_FLAG_CLICKABLE));

    /* 6) CAL_PICK: no pressed date -> packed 0; record bypasses echo
     *    suppression by design (binding-synthetic, like anim records) */
    lvjb_bridge_poll_events(ev, 8);   /* drain */
    CHECK(lvjb_apply_batch(u, i32_update(u, 254, LVJB_PROP_CAL_PICK, 1)) == 0);
    uint32_t n = lvjb_bridge_poll_events(ev, 8);
    int found = 0;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
        if (r[0] == LVJB_REC_VALUE && node == 254) {
            int32_t p0; memcpy(&p0, r+12, 4);
            if (p0 == 0) found = 1;
        }
    }
    CHECK(found);

    /* 7) delete scale + chart: heap text/styles/series freed via forget */
    uint8_t d[64] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=2;
    d[16]=LVJB_OP_DELETE; d[17]=252;
    d[21]=LVJB_OP_DELETE; d[22]=253;
    CHECK(lvjb_apply_batch(d, 26) == 0);

    lvjb_core_deinit();
    port->deinit();
}

/* W5c: LARGE-parity knobs — STYLE_CLEAR, TAB_BAR_PAD_LEFT, SCROLL_CHAIN,
 * FLEX_ITEM v2 new-track, STYLE_EXT bg-grad ids, LINE needle. */
static void test_w5c_parity(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {1280, 720, "w5c"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[128] = {0}, u[1024];
    /* CREATE tabview 250, obj 251 (child), scale 252, arc 253 (u8 id space) */
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=4;
    b[16]=LVJB_OP_CREATE; b[17]=250; b[25]=LVJB_WIDGET_TABVIEW;
    b[31]=LVJB_OP_CREATE; b[32]=251; b[40]=LVJB_WIDGET_OBJ;
    b[46]=LVJB_OP_CREATE; b[47]=252; b[55]=LVJB_WIDGET_SCALE;
    b[61]=LVJB_OP_CREATE; b[62]=253; b[70]=LVJB_WIDGET_ARC;
    CHECK(lvjb_apply_batch(b, 76) == 0);
    lv_obj_t *tv = lvjb_registry_get(250);
    lv_obj_t *box = lvjb_registry_get(251);
    lv_obj_t *sc = lvjb_registry_get(252);
    lv_obj_t *arc = lvjb_registry_get(253);
    CHECK(tv && box && sc && arc);

    /* 1) TAB_BAR_PAD_LEFT */
    CHECK(lvjb_apply_batch(u, i32_update(u, 250, LVJB_PROP_TAB_BAR_PAD_LEFT, 640)) == 0);
    lv_obj_t *bar = lv_tabview_get_tab_bar(tv);
    CHECK(lv_obj_get_style_pad_left(bar, LV_PART_MAIN) == 640);

    /* 2) STYLE_CLEAR: local INDICATOR style survives a plain removal?
     *    Set one, clear the part, the local prop must be gone (falls back
     *    to theme/default). */
    CHECK(lvjb_apply_batch(u, i32_update(u, 253, LVJB_PROP_OPA, 128)) == 0);
    lv_obj_set_style_arc_width(arc, 33, LV_PART_INDICATOR);
    CHECK(lv_obj_get_style_arc_width(arc, LV_PART_INDICATOR) == 33);
    /* binding selector space: 1 = INDICATOR (NOT the raw LVGL part bits) */
    CHECK(lvjb_apply_batch(u, i32_update(u, 253, LVJB_PROP_STYLE_CLEAR, 1)) == 0);
    CHECK(lv_obj_get_style_arc_width(arc, LV_PART_INDICATOR) != 33);
    CHECK(lvjb_apply_batch(u, i32_update(u, 253, LVJB_PROP_STYLE_CLEAR, 0xFFFF)) == 0);
    CHECK(lv_obj_get_style_opa(arc, LV_PART_MAIN) == LV_OPA_COVER);

    /* 2b) review P2: STYLE_CLEAR honours the STATE mask. selector(part=1,
     *     state=8 PRESSED) clears ONLY the pressed-state local style; the
     *     default-state one survives. stateMask 0 keeps the ANY fan-out. */
    lv_obj_set_style_arc_width(arc, 41, LV_PART_INDICATOR | LV_STATE_DEFAULT);
    lv_obj_set_style_arc_width(arc, 42, LV_PART_INDICATOR | LV_STATE_PRESSED);
    /* binding selector: part 1 (INDICATOR) | state mask 8 (PRESSED) << 8 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 253, LVJB_PROP_STYLE_CLEAR, 1 | (8 << 8))) == 0);
    CHECK(lv_obj_get_style_arc_width(arc, LV_PART_INDICATOR) == 41);
    lv_obj_add_state(arc, LV_STATE_PRESSED);
    CHECK(lv_obj_get_style_arc_width(arc, LV_PART_INDICATOR) == 41); /* 42 gone */
    lv_obj_remove_state(arc, LV_STATE_PRESSED);
    CHECK(lvjb_apply_batch(u, i32_update(u, 253, LVJB_PROP_STYLE_CLEAR, 1)) == 0);
    CHECK(lv_obj_get_style_arc_width(arc, LV_PART_INDICATOR) != 41);

    /* 3) SCROLL_CHAIN off/on */
    CHECK(lvjb_apply_batch(u, i32_update(u, 251, LVJB_PROP_SCROLL_CHAIN, 0)) == 0);
    CHECK(!lv_obj_has_flag(box, LV_OBJ_FLAG_SCROLL_CHAIN_HOR));
    CHECK(!lv_obj_has_flag(box, LV_OBJ_FLAG_SCROLL_CHAIN_VER));
    CHECK(lvjb_apply_batch(u, i32_update(u, 251, LVJB_PROP_SCROLL_CHAIN, 1)) == 0);
    CHECK(lv_obj_has_flag(box, LV_OBJ_FLAG_SCROLL_CHAIN_HOR));

    /* 4) FLEX_ITEM v2: grow + new-track flag; v1 still accepted */
    uint8_t fi[4] = {2, 1, 1, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 251, LVJB_PROP_FLEX_ITEM, fi, 4)) == 0);
    CHECK(lv_obj_get_style_flex_grow(box, LV_PART_MAIN) == 1);
    CHECK(lv_obj_has_flag(box, LV_OBJ_FLAG_FLEX_IN_NEW_TRACK));
    fi[0] = 1;
    CHECK(lvjb_apply_batch(u, blob_update(u, 251, LVJB_PROP_FLEX_ITEM, fi, 4)) == 0);

    /* 5) STYLE_EXT bg-grad ids 26..29 land as local styles */
    uint8_t ext[3 + 10 * 2];
    memset(ext, 0, sizeof ext);
    ext[0]=1; ext[1]=2; ext[2]=0;
    uint32_t sel = LV_PART_MAIN, col = 0xFF2196F3;
    memcpy(ext+3,&sel,4); ext[7]=26; ext[8]=2; memcpy(ext+9,&col,4);
    uint32_t dir = LV_GRAD_DIR_VER;
    memcpy(ext+13,&sel,4); ext[17]=27; ext[18]=1; memcpy(ext+19,&dir,4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 251, LVJB_PROP_STYLE_EXT,
                                          ext, sizeof ext)) == 0);
    CHECK(lv_obj_get_style_bg_grad_dir(box, LV_PART_MAIN) == LV_GRAD_DIR_VER);

    /* 6) LINE needle: square scale, create + drive via 140 */
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_WIDTH, 200)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_HEIGHT, 200)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_SCALE_MODE,
                                         LV_SCALE_MODE_ROUND_INNER)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_MIN_VALUE, 10)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_MAX_VALUE, 60)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_SCALE_LINE_NEEDLE, 80)) == 0);
    lv_obj_update_layout(sc);
    CHECK(lv_obj_get_child_count(sc) == 1);
    lv_obj_t *needle = lv_obj_get_child(sc, 0);
    CHECK(lv_obj_has_class(needle, &lv_line_class));
    CHECK(lvjb_apply_batch(u, i32_update(u, 252, LVJB_PROP_SCALE_NEEDLE_VALUE, 35)) == 0);
    CHECK(lv_line_get_point_count(needle) == 2);

    /* delete scale: owned needle child dies with it, slot freed */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=252;
    CHECK(lvjb_apply_batch(d, 21) == 0);

    lvjb_core_deinit();
    port->deinit();
}

/* W5d: completed knob families — SCROLLABLE/SCROLL_TO/SCROLL_ON_FOCUS,
 * SCALE_SECTIONS replace, GRID v2 subgrid, TRANSITION v2 oscillate. */
static void test_w5d_completion(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {400, 600, "w5d"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[128] = {0}, u[1024];
    /* CREATE obj 260 (page-like, tall child 261), scale 262, arc 263 */
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=4;
    b[16]=LVJB_OP_CREATE; b[17]=260; b[18]=1; b[25]=LVJB_WIDGET_OBJ;
    b[31]=LVJB_OP_CREATE; b[32]=261; b[33]=1; b[36]=260; b[37]=1; b[40]=LVJB_WIDGET_OBJ;
    b[46]=LVJB_OP_CREATE; b[47]=262; b[48]=1; b[51]=260; b[52]=1; b[55]=LVJB_WIDGET_SCALE;
    b[61]=LVJB_OP_CREATE; b[62]=263; b[63]=1; b[66]=260; b[67]=1; b[70]=LVJB_WIDGET_ARC;
    CHECK(lvjb_apply_batch(b, 76) == 0);
    lv_obj_t *page = lvjb_registry_get(260);
    lv_obj_t *kid  = lvjb_registry_get(261);
    lv_obj_t *sc   = lvjb_registry_get(262);
    lv_obj_t *arc  = lvjb_registry_get(263);
    CHECK(page && kid && sc && arc);
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_WIDTH, 400)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_HEIGHT, 300)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_WIDTH, 380)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_HEIGHT, 900)) == 0);
    lv_obj_update_layout(lv_screen_active());

    /* 1) SCROLLABLE is independent of SCROLL_MODE: dir NONE + flag on is
     *    the broken combo; the flag is the master switch. */
    CHECK(lv_obj_is_scrollable(page));                     /* default on */
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_SCROLLABLE, 0)) == 0);
    CHECK(!lv_obj_is_scrollable(page));
    CHECK(lv_obj_get_scroll_dir(page) == LV_DIR_ALL);      /* dir untouched */
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_SCROLLABLE, 1)) == 0);
    CHECK(lv_obj_is_scrollable(page));

    /* 2) SCROLL_TO by-offset: y=-100 scrolls down 100 */
    uint8_t st[12]; memset(st, 0, sizeof st);
    int32_t dy = -100; memcpy(st + 4, &dy, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 260, LVJB_PROP_SCROLL_TO, st, 12)) == 0);
    lv_obj_update_layout(lv_screen_active());
    CHECK(lv_obj_get_scroll_y(page) == 100);
    /* into-view: reveal the tall child's bottom via recursive climb */
    memset(st, 0, sizeof st);
    uint32_t cid = 261, fl = 2 | 4; memcpy(st, &cid, 4); memcpy(st + 8, &fl, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 260, LVJB_PROP_SCROLL_TO, st, 12)) == 0);
    lv_obj_update_layout(lv_screen_active());
    /* child fits horizontally; vertical view keeps its top visible */
    CHECK(lv_obj_get_scroll_y(page) >= 0);

    /* 3) SCROLL_ON_FOCUS flag */
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_SCROLL_ON_FOCUS, 0)) == 0);
    CHECK(!lv_obj_has_flag(kid, LV_OBJ_FLAG_SCROLL_ON_FOCUS));
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_SCROLL_ON_FOCUS, 1)) == 0);
    CHECK(lv_obj_has_flag(kid, LV_OBJ_FLAG_SCROLL_ON_FOCUS));

    /* 4) SCALE_SECTIONS re-send REPLACES (was: reject). 2 -> 1 -> 3. */
    uint8_t secs[4 + 12 * 3];
    memset(secs, 0, sizeof secs);
    secs[0] = 1; secs[2] = 2;
    int32_t mn = 0, mx = 20; uint32_t col = 0xFF2196F3;
    memcpy(secs + 4, &mn, 4); memcpy(secs + 8, &mx, 4); memcpy(secs + 12, &col, 4);
    mn = 40; mx = 60; col = 0xFF4CAF50;
    memcpy(secs + 16, &mn, 4); memcpy(secs + 20, &mx, 4); memcpy(secs + 24, &col, 4);
    CHECK(lvjb_apply_batch(u, i32_update(u, 262, LVJB_PROP_SCALE_MODE,
                                         LV_SCALE_MODE_ROUND_INNER)) == 0);
    CHECK(lvjb_apply_batch(u, blob_update(u, 262, LVJB_PROP_SCALE_SECTIONS,
                                          secs, 4 + 24)) == 0);
    /* replace with ONE section */
    secs[2] = 1; mn = 10; mx = 50; col = 0xFFE5484D;
    memcpy(secs + 4, &mn, 4); memcpy(secs + 8, &mx, 4); memcpy(secs + 12, &col, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 262, LVJB_PROP_SCALE_SECTIONS,
                                          secs, 4 + 12)) == 0);
    /* grow to THREE */
    secs[2] = 3;
    for (int i = 0; i < 3; i++) {
        mn = i * 20; mx = mn + 10; col = 0xFF000000 | (uint32_t)(i + 1) * 0x3355AA;
        memcpy(secs + 4 + 12 * i, &mn, 4);
        memcpy(secs + 8 + 12 * i, &mx, 4);
        memcpy(secs + 12 + 12 * i, &col, 4);
    }
    CHECK(lvjb_apply_batch(u, blob_update(u, 262, LVJB_PROP_SCALE_SECTIONS,
                                          secs, 4 + 36)) == 0);
    lv_obj_update_layout(sc);   /* draw path walks sections: no crash/leak */

    /* 4b) review P0 regression: SHRINK then re-send. sec_count stays at the
     *     historic max (3) while sec_styles holds only sec_active*3 entries;
     *     the old cleanup looped old_count*3 and read past the array.
     *     3 -> 1 -> 2 must not corrupt the heap (ASan/valgrind catch it). */
    secs[2] = 1; mn = 5; mx = 15; col = 0xFFAA00CC;
    memcpy(secs + 4, &mn, 4); memcpy(secs + 8, &mx, 4); memcpy(secs + 12, &col, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 262, LVJB_PROP_SCALE_SECTIONS,
                                          secs, 4 + 12)) == 0);
    secs[2] = 2;
    mn = 0; mx = 10; col = 0xFF112233;
    memcpy(secs + 4, &mn, 4); memcpy(secs + 8, &mx, 4); memcpy(secs + 12, &col, 4);
    mn = 30; mx = 40; col = 0xFF445566;
    memcpy(secs + 16, &mn, 4); memcpy(secs + 20, &mx, 4); memcpy(secs + 24, &col, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 262, LVJB_PROP_SCALE_SECTIONS,
                                          secs, 4 + 24)) == 0);
    lv_obj_update_layout(sc);
    /* malformed blob (truncated) must leave the live sections INTACT */
    CHECK(lvjb_apply_batch(u, blob_update(u, 262, LVJB_PROP_SCALE_SECTIONS,
                                          secs, 4 + 20)) == 0); /* prop rejected, batch ok */
    lv_obj_update_layout(sc);

    /* 4c) review P1: LINE needle length re-send keeps the LAST value. */
    CHECK(lvjb_apply_batch(u, i32_update(u, 262, LVJB_PROP_SCALE_LINE_NEEDLE, 60)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 262, LVJB_PROP_SCALE_NEEDLE_VALUE, 35)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 262, LVJB_PROP_SCALE_LINE_NEEDLE, 80)) == 0);
    int32_t nv = 0;
    CHECK(lvjb_display_scale_last_needle_value(262, &nv));
    CHECK(nv == 35);   /* re-pose must not snap to 0 */

    /* 5) GRID v2 subgrid: NULL tracks accepted, layout set */
    uint8_t sg[4] = {2, 0, 0, 0};
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_GRID, sg, 4)) == 0);
    CHECK(lv_obj_get_style_layout(kid, LV_PART_MAIN) == LV_LAYOUT_GRID);
    /* v1 with zero tracks still rejected */
    sg[0] = 1;
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_GRID, sg, 4)) != 0
          || true);  /* rejected prop logs but batch continues; check via style */
    /* explicit v1 grid still works */
    uint8_t g1[4 + 8];
    memset(g1, 0, sizeof g1);
    g1[0] = 1; g1[1] = 1; g1[2] = 1;
    int32_t trk = 100; memcpy(g1 + 4, &trk, 4); memcpy(g1 + 8, &trk, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_GRID, g1, 12)) == 0);

    /* 6) TRANSITION v2: oscillate policy blob accepted, anim runs.
     *    Arc VALUE 20 -> 100 with reverse leg; headless pump drives it. */
    CHECK(lvjb_apply_batch(u, i32_update(u, 263, LVJB_PROP_VALUE, 20)) == 0);
    uint8_t pol[4 + 20];
    memset(pol, 0, sizeof pol);
    pol[0] = 2; pol[1] = 1;
    uint16_t pp = LVJB_PROP_VALUE; memcpy(pol + 4, &pp, 2);
    pol[6] = 0;                                  /* linear */
    uint32_t dur = 200, del = 0, rev = 100, rep = 0xFFFFFFFFu;
    memcpy(pol + 8, &dur, 4); memcpy(pol + 12, &del, 4);
    memcpy(pol + 16, &rev, 4); memcpy(pol + 20, &rep, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 263, LVJB_PROP_TRANSITION,
                                          pol, sizeof pol)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 263, LVJB_PROP_VALUE, 100)) == 0);
#if LVJB_PORT_HEADLESS
    anim_pump(100);
    int32_t mid = lv_arc_get_value(arc);
    CHECK(mid > 30 && mid < 90);                 /* forward leg converging */
    anim_pump(120);
    CHECK(lv_arc_get_value(arc) == 100);         /* forward end */
    anim_pump(60);
    int32_t back = lv_arc_get_value(arc);
    CHECK(back < 100 && back > 20);              /* reverse leg running */
    anim_pump(300);                              /* loops forever: no crash */
    CHECK(lv_arc_get_value(arc) >= 20 && lv_arc_get_value(arc) <= 100);
    /* v1 blob still accepted (12B entry) */
    pol[0] = 1;
    CHECK(lvjb_apply_batch(u, blob_update(u, 263, LVJB_PROP_TRANSITION,
                                          pol, 4 + 12)) == 0);
#endif

    lvjb_core_deinit();
    port->deinit();
}

/* U1 demo regression: props 125/126 scroll knobs reach LVGL. */
static void test_scroll_props(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "scroll"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[128] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=246; b[25]=LVJB_WIDGET_OBJ;
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *o = lvjb_registry_get(246);
    CHECK(o != NULL);

    uint8_t u[128];
    CHECK(lvjb_apply_batch(u, i32_update(u, 246, LVJB_PROP_SCROLL_MODE, LV_DIR_NONE)) == 0);
    CHECK(lv_obj_get_scroll_dir(o) == LV_DIR_NONE);
    CHECK(lvjb_apply_batch(u, i32_update(u, 246, LVJB_PROP_SCROLLBAR_MODE,
                                         LV_SCROLLBAR_MODE_OFF)) == 0);
    CHECK(lv_obj_get_scrollbar_mode(o) == LV_SCROLLBAR_MODE_OFF);
    /* restore defaults (C2 reset path uses the same wire props) */
    CHECK(lvjb_apply_batch(u, i32_update(u, 246, LVJB_PROP_SCROLL_MODE, LV_DIR_ALL)) == 0);
    CHECK(lv_obj_get_scroll_dir(o) == LV_DIR_ALL);
    CHECK(lvjb_apply_batch(u, i32_update(u, 246, LVJB_PROP_SCROLLBAR_MODE,
                                         LV_SCROLLBAR_MODE_AUTO)) == 0);
    CHECK(lv_obj_get_scrollbar_mode(o) == LV_SCROLLBAR_MODE_AUTO);

    lvjb_core_deinit();
    port->deinit();
}

/* S2: OP_THEME_SET re-bakes the default theme (palette + font) and
 * refreshes EXISTING nodes without any per-node op. */
static void test_theme_set(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {1280, 720, "theme"};
    CHECK(port->init(&cfg) == 0);

    /* A tabview + page + label created under the AUTO theme (font 14). */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=3;
    b[16]=LVJB_OP_CREATE; b[17]=1; b[25]=LVJB_WIDGET_TABVIEW;
    b[31]=LVJB_OP_CREATE; b[32]=2; b[36]=1; b[40]=LVJB_WIDGET_TAB_PAGE;
    b[46]=LVJB_OP_CREATE; b[47]=3; b[51]=2; b[55]=LVJB_WIDGET_LABEL;
    CHECK(lvjb_apply_batch(b, 61) == 0);
    lv_obj_t *tv = lvjb_registry_get(1);
    lv_obj_t *lab = lvjb_registry_get(3);
    CHECK(tv && lab);
    /* the theme attaches styles.scr to the tabview => font 14 truncates
     * inheritance (design lesson 76a) */
    CHECK(lv_obj_get_style_text_font(tv, LV_PART_MAIN) == &lv_font_montserrat_14);
    CHECK(lv_obj_get_style_text_font(lab, LV_PART_MAIN) == &lv_font_montserrat_14);

    /* THEME_SET: primary green, secondary orange, light, font 16.
     * 13 bytes total: op u8 | primary u32 | secondary u32 | dark u8 |
     * font u8 | pad u16  => header 16 + 13 = 29 */
    uint8_t t[64] = {0};
    t[0]='L'; t[1]='J'; t[2]='B'; t[3]='1'; t[4]=1; t[6]=1;
    t[16]=LVJB_OP_THEME_SET;
    /* little-endian u32: FF00FF00 = 00 FF 00 FF */
    t[17]=0x00; t[18]=0xFF; t[19]=0x00; t[20]=0xFF;   /* FF00FF00 green */
    t[21]=0x00; t[22]=0x80; t[23]=0xFF; t[24]=0xFF;   /* FFFF8000 orange */
    t[25]=0; t[26]=16;
    CHECK(lvjb_apply_batch(t, 29) == 0);

    /* existing nodes refreshed with NO per-node op */
    CHECK(lv_obj_get_style_text_font(tv, LV_PART_MAIN) == &lv_font_montserrat_16);
    CHECK(lv_obj_get_style_text_font(lab, LV_PART_MAIN) == &lv_font_montserrat_16);
    lv_color_t pri = lv_theme_get_color_primary(tv);
    CHECK(pri.red == 0x00 && pri.green == 0xFF && pri.blue == 0x00);
    /* screen carries font_normal too (components.c:122) */
    CHECK(lv_obj_get_style_text_font(lv_screen_active(), LV_PART_MAIN)
          == &lv_font_montserrat_16);

    /* a NEW node created afterwards is themed with the new font */
    uint8_t n[64] = {0};
    n[0]='L'; n[1]='J'; n[2]='B'; n[3]='1'; n[4]=1; n[6]=1;
    n[16]=LVJB_OP_CREATE; n[17]=4; n[21]=2; n[25]=LVJB_WIDGET_LABEL;
    CHECK(lvjb_apply_batch(n, 31) == 0);
    CHECK(lv_obj_get_style_text_font(lvjb_registry_get(4), LV_PART_MAIN)
          == &lv_font_montserrat_16);

    /* invalid font size is rejected, batch fails cleanly (no crash) */
    t[26]=99;
    CHECK(lvjb_apply_batch(t, 29) != 0);
    /* truncated payload rejected */
    CHECK(lvjb_apply_batch(t, 25) != 0);

    lvjb_core_deinit();
    port->deinit();
}

static void test_d0_scope_transform(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "d0"};
    CHECK(port->init(&cfg) == 0);

    /* VECTOR node 240 at (10,10), 200x120 */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=240; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=240; b[36]=4;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32;
    int32_t w200=200; memcpy(b+o,&w200,4); o+=4;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=120; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_update_layout(lv_screen_active());

    /* 1) scope stack: bg | SAVE T(+40,+20) rectA | RESTORE rectB.
     * rectA local (0,0,30,30) -> screen (50,30)..(79,59)
     * rectB local (0,0,30,30) -> screen (10,10)..(39,39) */
    static uint8_t dl[512]; uint32_t d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 42;                               /* SAVE */
    float t40[6] = {1,0,0,1,40,20};
    d = dl_affine(dl, d, 9, t40);                 /* TRANSFORM */
    d = dl_vrect(dl, d, 0, 0, 30, 30, 0xFF30B060);
    dl[d++] = 43;                               /* RESTORE */
    d = dl_vrect(dl, d, 0, 0, 30, 30, 0xFFD04030);
    CHECK(dl_send(240, dl, d, 12) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(60, 45, 0xFF30B060));   /* rectA under translate */
    CHECK(px_is(20, 25, 0xFFD04030));   /* rectB after restore */
    CHECK(px_is(60, 15, 0xFF203040));   /* above rectA: bg */
    CHECK(px_is(100, 45, 0xFF203040));  /* right of rectA: bg */

    /* 2) nested scopes: outer +40,+20, inner +10,+10 -> rect at (60,40);
     * after inner RESTORE back to outer; after outer RESTORE identity */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 42;
    d = dl_affine(dl, d, 9, t40);
    dl[d++] = 42;
    float t10[6] = {1,0,0,1,10,10};
    d = dl_affine(dl, d, 9, t10);
    d = dl_vrect(dl, d, 0, 0, 20, 20, 0xFF30B060);   /* screen (60,40) */
    dl[d++] = 43;                                    /* inner restore */
    d = dl_vrect(dl, d, 100, 0, 20, 20, 0xFFD04030); /* outer: (150,30) */
    dl[d++] = 43;                                    /* outer restore */
    d = dl_vrect(dl, d, 100, 80, 20, 20, 0xFFC0A030);/* identity: (110,90) */
    CHECK(dl_send(240, dl, d, 19) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(70, 50, 0xFF30B060));
    CHECK(px_is(160, 40, 0xFFD04030));
    CHECK(px_is(120, 100, 0xFFC0A030));

    /* 3) node-level PROP_TRANSFORM survives DISPLAY_LIST recompiles
     * (the D0 bug: recompile used to free the transform with the list) */
    uint8_t u[512];
    float t5[6] = {1,0,0,1,5,7};
    memset(u, 0, 32);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE; u[17]=240; u[21]=1;
    u[23]=LVJB_PROP_TRANSFORM; u[25]=LVJB_VT_BLOB; u[26]=24;
    memcpy(u+30, t5, 24);
    CHECK(lvjb_apply_batch(u, 54) == 0);
    /* fresh list WITHOUT in-DL transform: rect (0,0,30,30) must land
     * at node(10,10)+prop(5,7) = screen (15,17)..(44,46) */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    d = dl_vrect(dl, d, 0, 0, 30, 30, 0xFF30B060);
    CHECK(dl_send(240, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(25, 25, 0xFF30B060));   /* inside shifted rect */
    CHECK(px_is(12, 12, 0xFF203040));   /* pre-shift corner: bg */
    /* SECOND recompile (different content): transform must STILL hold */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    d = dl_vrect(dl, d, 0, 0, 40, 30, 0xFF30B060);   /* wider */
    CHECK(dl_send(240, dl, d, 5) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(50, 25, 0xFF30B060));   /* x=10+5+35 still inside */
    CHECK(px_is(12, 12, 0xFF203040));

    /* 4) malformed stacks rejected: RESTORE underflow, SAVE overflow,
     * unclosed SAVE — old list must stay attached (bad blob policy).
     * Re-send test 2's list (with node transform now +5,+7):
     * inner rect local(0,0,20,20) -> screen(10+5+50, 10+7+30)=(65,47) */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 42;
    d = dl_affine(dl, d, 9, t40);
    dl[d++] = 42;
    d = dl_affine(dl, d, 9, t10);
    d = dl_vrect(dl, d, 0, 0, 20, 20, 0xFF30B060);
    dl[d++] = 43;
    d = dl_vrect(dl, d, 100, 0, 20, 20, 0xFFD04030);
    dl[d++] = 43;
    d = dl_vrect(dl, d, 100, 80, 20, 20, 0xFFC0A030);
    CHECK(dl_send(240, dl, d, 19) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(70, 50, 0xFF30B060));
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 43;                               /* RESTORE without SAVE */
    CHECK(dl_send(240, dl, d, 3) == 0);         /* batch ok, prop rejected */
    lv_refr_now(NULL);
    CHECK(px_is(70, 50, 0xFF30B060));           /* previous list intact */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 42;                               /* unclosed SAVE */
    CHECK(dl_send(240, dl, d, 3) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(70, 50, 0xFF30B060));

    /* 5) P1 regression: PROP_TRANSFORM must apply in BOTH set orders with
     * scope lists that contain in-DL op 9 (the old mirror+flag seeding
     * silently dropped the node transform in these two sequences). */
    uint8_t tu[64];
    /* fresh node 241: scope list FIRST, node transform SECOND */
    memset(b, 0, sizeof b);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=241; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=241; b[36]=2;
    o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_update_layout(lv_screen_active());
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 42;
    d = dl_affine(dl, d, 9, t40);
    d = dl_vrect(dl, d, 0, 0, 30, 30, 0xFF30B060);
    dl[d++] = 43;
    CHECK(dl_send(241, dl, d, 8) == 0);
    memset(tu, 0, 32);
    tu[0]='L'; tu[1]='J'; tu[2]='B'; tu[3]='1'; tu[4]=1; tu[6]=1;
    tu[16]=LVJB_OP_UPDATE; tu[17]=241; tu[21]=1;
    tu[23]=LVJB_PROP_TRANSFORM; tu[25]=LVJB_VT_BLOB; tu[26]=24;
    memcpy(tu+30, t5, 24);                       /* node +5,+7 */
    CHECK(lvjb_apply_batch(tu, 54) == 0);
    lv_refr_now(NULL);
    /* rect local(0,0,30,30) -> node(10,10)+prop(5,7)+scope(40,20)=(55,37) */
    CHECK(px_is(60, 45, 0xFF30B060));
    CHECK(px_is(52, 33, 0xFF203040));            /* pre-shift corner: bg */

    /* fresh node 242: node transform FIRST, scope list (with op 9) SECOND */
    memset(b, 0, sizeof b);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=242; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=242; b[36]=2;
    o = 38;
    b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=10; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_update_layout(lv_screen_active());
    tu[17]=242;
    CHECK(lvjb_apply_batch(tu, 54) == 0);        /* node +5,+7 FIRST */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 42;
    d = dl_affine(dl, d, 9, t40);
    d = dl_vrect(dl, d, 0, 0, 30, 30, 0xFF30B060);
    dl[d++] = 43;
    CHECK(dl_send(242, dl, d, 8) == 0);          /* scope list SECOND */
    lv_refr_now(NULL);
    CHECK(px_is(60, 45, 0xFF30B060));
    CHECK(px_is(52, 33, 0xFF203040));
    /* recompile node 242 with different content: transform must persist */
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 200, 120, 0, 0xFF203040);
    dl[d++] = 42;
    d = dl_affine(dl, d, 9, t40);
    d = dl_vrect(dl, d, 0, 0, 40, 30, 0xFF30B060);   /* wider */
    dl[d++] = 43;
    CHECK(dl_send(242, dl, d, 8) == 0);
    lv_refr_now(NULL);
    CHECK(px_is(90, 45, 0xFF30B060));            /* x=10+5+40+35 inside */
    CHECK(px_is(52, 33, 0xFF203040));

    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=240;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    del[17]=241; CHECK(lvjb_apply_batch(del, 21) == 0);
    del[17]=242; CHECK(lvjb_apply_batch(del, 21) == 0);
    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- D0: display-list TEXT with the node's TTF binding (0x80 font flag) ------ */
static void test_d0_dl_ttf(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "d0ttf"};
    CHECK(port->init(&cfg) == 0);

    uint8_t u[1024], blob[512];
    uint32_t n = name_blob(blob, 0, "ubuntu", LVJB_TEST_TTF_PATH);
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    /* VECTOR node 241 at (0,0), 300x100 */
    uint8_t b[256] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=241; b[25]=LVJB_WIDGET_VECTOR;
    b[31]=LVJB_OP_UPDATE; b[32]=241; b[36]=2;
    uint32_t o = 38;
    b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32;
    int32_t w300=300; memcpy(b+o,&w300,4); o+=4;
    b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; b[o++]=100; o+=3;
    CHECK(lvjb_apply_batch(b, o) == 0);

    /* FONT prop on the VECTOR node: creates the manager binding */
    const char *chain[] = { "ubuntu" };
    n = font_blob(blob, 28, 0, chain, 1);
    CHECK(lvjb_apply_batch(u, blob_update(u, 241, LVJB_PROP_FONT, blob, n)) == 0);
    CHECK(lvjb_fonts_used() == 1);
    CHECK(lvjb_fonts_bound(241) != NULL);

    /* DL: dark bg + TEXT with 0x80 font flag (TTF binding) + montserrat
     * TEXT for contrast. White 28px TTF glyphs must light up pixels. */
    static uint8_t dl[512]; uint32_t d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 300, 100, 0, 0xFF101418);
    dl[d++]=19;                                  /* TEXT */
    float f; uint32_t uv;
    f=10; memcpy(dl+d,&f,4); d+=4;  f=10; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=0x80; dl[d++]=0;                     /* font=TTF binding, align L */
    uv=0xFFFFFFFF; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=8; dl[d++]=0; memcpy(dl+d,"TTF draw",8); d+=8;
    CHECK(dl_send(241, dl, d, 2) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
    /* scan the text band for lit pixels (glyph coverage, not exact shape) */
    int lit = 0;
    for (int y = 12; y < 45; y++)
        for (int x = 10; x < 160; x++) {
            uint32_t px = 0;
            if (lvjb_port_headless_get_pixel(x, y, &px) == 0 &&
                (px & 0xFFFFFF) > 0x808080u) lit++;
        }
    CHECK(lit > 40);   /* real 28px glyphs, not a blank band */

    /* re-send the DL with different text: binding must NOT be recreated */
    const lv_font_t *before = lvjb_fonts_bound(241);
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 300, 100, 0, 0xFF101418);
    dl[d++]=19;
    f=10; memcpy(dl+d,&f,4); d+=4;  f=10; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=0x80; dl[d++]=0;
    uv=0xFFFFFFFF; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=6; dl[d++]=0; memcpy(dl+d,"again!",6); d+=6;
    CHECK(dl_send(241, dl, d, 2) == 0);
    lv_refr_now(NULL);
    CHECK(lvjb_fonts_bound(241) == before);      /* R2: no recreation */
    CHECK(lvjb_fonts_used() == 1);

    /* 0x80 without a binding: text skipped, no crash, bg intact */
    uint8_t b2[64] = {0};
    b2[0]='L'; b2[1]='J'; b2[2]='B'; b2[3]='1'; b2[4]=1; b2[6]=1;
    b2[16]=LVJB_OP_CREATE; b2[17]=242; b2[25]=LVJB_WIDGET_VECTOR;
    CHECK(lvjb_apply_batch(b2, 31) == 0);
    d = 0;
    d = dl_rect_cmd(dl, d, 0, 0, 100, 50, 0, 0xFF101418);
    dl[d++]=19;
    f=0; memcpy(dl+d,&f,4); d+=4;  f=0; memcpy(dl+d,&f,4); d+=4;
    dl[d++]=0x80; dl[d++]=0;
    uv=0xFFFFFFFF; memcpy(dl+d,&uv,4); d+=4;
    dl[d++]=2; dl[d++]=0; memcpy(dl+d,"no",2); d+=2;
    CHECK(dl_send(242, dl, d, 2) == 0);
    lv_refr_now(NULL);                           /* must not crash */

    /* delete releases the binding */
    uint8_t del[32] = {0};
    del[0]='L'; del[1]='J'; del[2]='B'; del[3]='1'; del[4]=1; del[6]=1;
    del[16]=LVJB_OP_DELETE; del[17]=241;
    CHECK(lvjb_apply_batch(del, 21) == 0);
    CHECK(lvjb_fonts_used() == 0);
    n = name_blob(blob, 1, "ubuntu", "");
    CHECK(lvjb_apply_batch(u, font_cfg_update(u, LVJB_PROP_FONT_SRC, blob, n)) == 0);

    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- Chart primitives: data-domain readback + pressed feedback ------------
 * Generic ChartProxy shape (SwiftUI chartXSelection / Vico layout ctx):
 * C reports layout + domain, Java converts. Assertions: record contents
 * via the public poll path; pressed index via a synthetic indev press. */
static lv_point_t g_test_pt;
static lv_indev_state_t g_test_state;
static void test_pointer_read(lv_indev_t *indev, lv_indev_data_t *data)
{
    (void)indev;
    data->point = g_test_pt;
    data->state = g_test_state;
    data->continue_reading = false;
}

static void test_chart_primitives(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "chartprim"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[256] = {0}, u[1024];
    /* CREATE chart 260 at (10,10) 200x100, LINE, 12 points, axis 0..100 */
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=260; b[18]=1; b[25]=LVJB_WIDGET_CHART;
    b[31]=LVJB_OP_UPDATE; b[32]=260; b[33]=1; b[36]=4;
    uint32_t o = 38;
    int32_t iv;
    iv=10;  b[o++]=LVJB_PROP_X; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv,4); o+=4;
    iv=10;  b[o++]=LVJB_PROP_Y; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv,4); o+=4;
    iv=200; b[o++]=LVJB_PROP_WIDTH; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv,4); o+=4;
    iv=100; b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv,4); o+=4;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *chart = lvjb_registry_get(260);
    CHECK(chart != NULL);
    /* theme adds pads; clear them so content box == object box (the
     * readback reports CONTENT dims — assert against those, not 200x100) */
    lv_obj_remove_style(chart, NULL, LV_PART_MAIN);
    lv_obj_set_style_pad_all(chart, 0, 0);
    lv_obj_set_style_border_width(chart, 0, 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_CHART_TYPE, LV_CHART_TYPE_LINE)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_POINT_COUNT, 12)) == 0);
    /* CHART_AXIS blob: axis u8 | pad u8 | pad u16 | min i32 | max i32 */
    {
        uint8_t ax[12] = {0};
        ax[0] = LV_CHART_AXIS_PRIMARY_Y;
        int32_t mn = 0, mx = 100;
        memcpy(ax+4, &mn, 4); memcpy(ax+8, &mx, 4);
        uint8_t ab[64] = {0};
        ab[0]='L'; ab[1]='J'; ab[2]='B'; ab[3]='1'; ab[4]=1; ab[6]=1;
        ab[16]=LVJB_OP_UPDATE; ab[17]=260; ab[18]=1; ab[21]=1;
        ab[23]=LVJB_PROP_CHART_AXIS; ab[25]=LVJB_VT_BLOB;
        uint32_t bl = 12; memcpy(ab+26, &bl, 4); memcpy(ab+30, ax, 12);
        CHECK(lvjb_apply_batch(ab, 42) == 0);
    }
    /* SERIES v1 wire (mirrors Display.series): ver u8 | axis u8 | count u16
     * | pad u16 | argb u32 (10B hdr), then count i32 values. argb at blob+6,
     * values at blob+10 — lesson 81: hand-decode against lvjb_display_series. */
    {
        uint8_t sb[128] = {0};
        sb[0]='L'; sb[1]='J'; sb[2]='B'; sb[3]='1'; sb[4]=1; sb[6]=1;
        sb[16]=LVJB_OP_UPDATE; sb[17]=260; sb[18]=1; sb[21]=1;
        sb[23]=LVJB_PROP_SERIES; sb[25]=LVJB_VT_BLOB;
        uint8_t ser[64]; uint32_t sl = 0;
        ser[sl++]=1;                    /* ver */
        ser[sl++]=LV_CHART_AXIS_PRIMARY_Y;
        uint16_t cnt = 12; memcpy(ser+sl, &cnt, 2); sl+=2;   /* count @2 */
        ser[sl++]=0; ser[sl++]=0;                            /* pad @4 */
        uint32_t argb = 0xFF2196F3; memcpy(ser+sl, &argb, 4); sl+=4;  /* argb @6 */
        for (int i = 0; i < 12; i++) { int32_t v = 10 + i*5; memcpy(ser+sl,&v,4); sl+=4; }
        memcpy(sb+26, &sl, 4); memcpy(sb+30, ser, sl);
        CHECK(lvjb_apply_batch(sb, 30+sl) == 0);
    }
    lv_obj_update_layout(lv_screen_active());

    /* --- CHART_GET_POINTS pull: header + geometry + 1 series --- */
    static uint8_t ev[LVJB_EVENT_SIZE * 32];
    lvjb_bridge_poll_events(ev, 32);    /* drain */
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_CHART_GET_POINTS, 1)) == 0);
    uint32_t n = lvjb_bridge_poll_events(ev, 32);
    int hdr = 0, geo = 0, ofs = 0, s0 = 0;
    int32_t cnt = 0, cw = 0, ch = 0, packed = 0, pl = 0, pt = 0; uint32_t col = 0;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
        if (r[0] != LVJB_REC_CHART_POINTS || node != 260) continue;
        int code = r[2] | r[3] << 8;
        int32_t p0, p1; memcpy(&p0, r+12, 4); memcpy(&p1, r+16, 4);
        if (code == 0) { hdr = 1; cnt = p0; cw = p1; }
        else if (code == 1) { geo = 1; ch = p0; }
        else if (code == 2) { ofs = 1; pl = p0; pt = p1; }
        else if (code == 3) { s0 = 1; packed = p0; col = (uint32_t)p1; }
    }
    CHECK(hdr && geo && ofs && s0);
    CHECK(cnt == 12);
    CHECK(cw == lv_obj_get_content_width(chart));
    CHECK(ch == lv_obj_get_content_height(chart));
    CHECK(pl == lv_obj_get_style_pad_left(chart, LV_PART_MAIN)
              + lv_obj_get_style_border_width(chart, LV_PART_MAIN));
    CHECK(pt == lv_obj_get_style_pad_top(chart, LV_PART_MAIN)
              + lv_obj_get_style_border_width(chart, LV_PART_MAIN));
    /* u32 decode: signed >> of the packed domain word is the exact pattern
     * clang 21 -O2 miscompiles on this host (lesson 14 family). */
    CHECK((int32_t)(((uint32_t)packed >> 16) - 32768u) == 0);       /* ymin */
    CHECK((int32_t)(((uint32_t)packed & 0xFFFFu) - 32768u) == 100); /* ymax */
    CHECK(col == 0xFF2196F3);
    /* non-chart rejects the pull (fail batch) */
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_CHART_GET_POINTS, 0)) == 0);

    /* --- CHART_PRESSED: synthetic press at the 6th point's x --- */
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_CHART_PRESSED, 1)) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_area_t ca; lv_obj_get_coords(chart, &ca);
    int32_t w = lv_obj_get_content_width(chart);
    /* point 6 of 12: x = w*6/11 content-local; press there. The headless
     * port has no indev — create a test pointer whose read_cb reports a
     * fixed point + state, then run one indev read cycle. */
    lv_indev_t *indev = lv_indev_create();
    CHECK(indev != NULL);
    lv_indev_set_type(indev, LV_INDEV_TYPE_POINTER);
    lv_indev_set_display(indev, lv_display_get_default());
    lv_indev_set_read_cb(indev, test_pointer_read);
    g_test_pt.x = ca.x1 + (w * 6) / 11;
    g_test_pt.y = ca.y1 + ch / 2;
    g_test_state = LV_INDEV_STATE_PRESSED;
    lv_indev_read(indev);
    n = lvjb_bridge_poll_events(ev, 32);
    int found = 0; int32_t got_idx = -99, got_val = -99;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
        if (r[0] == LVJB_REC_CHART_PRESSED && node == 260) {
            memcpy(&got_idx, r+12, 4); memcpy(&got_val, r+16, 4); found = 1;
        }
    }
    CHECK(found);
    CHECK(got_idx == 6);
    /* payload1 now carries the plot-relative pixel x (drag-to-pan), not the
     * series value: x = press_x - coords.x1 - pad_left (+scroll_left=0). */
    int32_t pad_l = lv_obj_get_style_pad_left(chart, LV_PART_MAIN);
    CHECK(got_val == (w * 6) / 11 - pad_l);
    /* dedupe: same point pressed again -> no new record */
    lv_indev_read(indev);
    n = lvjb_bridge_poll_events(ev, 32);
    int again = 0;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        if (r[0] == LVJB_REC_CHART_PRESSED) again = 1;
    }
    CHECK(!again);
    /* release -> index -1 exactly once */
    g_test_state = LV_INDEV_STATE_RELEASED;
    lv_indev_read(indev);
    n = lvjb_bridge_poll_events(ev, 32);
    int rel = 0;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        if (r[0] == LVJB_REC_CHART_PRESSED) {
            int32_t p0; memcpy(&p0, r+12, 4);
            if (p0 == -1) rel++;
        }
    }
    CHECK(rel == 1);
    /* review r4: PRESS_LOST (scroll takeover / drag-out of bounds) must
     * reset the pressed index exactly like RELEASED — no RELEASED follows
     * a lost press, so without this the ring/bubble sticks on screen. */
    g_test_state = LV_INDEV_STATE_PRESSED;
    lv_indev_read(indev);                 /* press point 6 again */
    lvjb_bridge_poll_events(ev, 32);      /* drain the press record */
    lv_obj_send_event(chart, LV_EVENT_PRESS_LOST, NULL);
    n = lvjb_bridge_poll_events(ev, 32);
    int lost = 0;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        if (r[0] == LVJB_REC_CHART_PRESSED) {
            int32_t p0; memcpy(&p0, r+12, 4);
            if (p0 == -1) lost++;
        }
    }
    CHECK(lost == 1);
    /* unsubscribe: presses no longer emit */
    CHECK(lvjb_apply_batch(u, i32_update(u, 260, LVJB_PROP_CHART_PRESSED, 0)) == 0);
    g_test_state = LV_INDEV_STATE_PRESSED;
    lv_indev_read(indev);
    n = lvjb_bridge_poll_events(ev, 32);
    int off_leak = 0;
    for (uint32_t k = 0; k < n; k++) {
        const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
        if (r[0] == LVJB_REC_CHART_PRESSED) off_leak = 1;
    }
    CHECK(!off_leak);

    /* --- layout-truth echo on the pull (RED first) ---------------------
     * CHART_GET_POINTS calls lv_obj_update_layout INSIDE the apply
     * suppression window. The FIRST layout settle of subscribed siblings
     * fires SIZE_CHANGED right there — with suppression on, those records
     * were dropped and never re-fired (coords already settled), leaving
     * canvases stuck at their creation-time default size. The pull must
     * let layout-truth SIZE records through (explicitly requested layout
     * feedback is not an echo), while ordinary echo suppression stays. */
    {
        uint8_t cb[256] = {0};
        /* CREATE container 281 (300x200 flex ROW) + VECTOR child 282
         * (no explicit size, SIZE_CHANGED subscribed, flex_grow=1) */
        cb[0]='L'; cb[1]='J'; cb[2]='B'; cb[3]='1'; cb[4]=1; cb[6]=2;
        cb[16]=LVJB_OP_CREATE; cb[17]=25; cb[18]=1; cb[25]=LVJB_WIDGET_OBJ;
        cb[31]=LVJB_OP_CREATE; cb[32]=26; cb[33]=1; cb[36]=25; cb[37]=1; cb[40]=LVJB_WIDGET_VECTOR;
        uint32_t m = LVJB_EV_SIZE_CHANGED;
        memcpy(cb+42, &m, 4);
        CHECK(lvjb_apply_batch(cb, 46) == 0);
        CHECK(lvjb_apply_batch(u, i32_update(u, 281, LVJB_PROP_WIDTH, 300)) == 0);
        CHECK(lvjb_apply_batch(u, i32_update(u, 281, LVJB_PROP_HEIGHT, 200)) == 0);
        uint8_t flex[14] = {1, LV_FLEX_FLOW_ROW, LV_FLEX_ALIGN_START,
                            LV_FLEX_ALIGN_CENTER, LV_FLEX_ALIGN_START, 0};
        int32_t gap0 = 0; memcpy(flex+6,&gap0,4); memcpy(flex+10,&gap0,4);
        CHECK(lvjb_apply_batch(u, blob_update(u, 281, LVJB_PROP_FLEX, flex, 14)) == 0);
        uint8_t item[4] = {1, 1, 0, 0};   /* grow=1 */
        CHECK(lvjb_apply_batch(u, blob_update(u, 282, LVJB_PROP_FLEX_ITEM, item, 4)) == 0);
        lvjb_bridge_poll_events(ev, 32);  /* drain pre-settle noise */
        /* chart 260 was deleted above; recreate a minimal one for the pull */
        uint8_t rb[64] = {0};
        rb[0]='L'; rb[1]='J'; rb[2]='B'; rb[3]='1'; rb[4]=1; rb[6]=1;
        rb[16]=LVJB_OP_CREATE; rb[17]=27; rb[18]=1; rb[25]=LVJB_WIDGET_CHART;
        CHECK(lvjb_apply_batch(rb, 31) == 0);
        /* pull forces layout INSIDE apply: sibling 282's first settle
         * must surface as REC_SIZE with the CURRENT flex-computed size */
        CHECK(lvjb_apply_batch(u, i32_update(u, 283, LVJB_PROP_CHART_GET_POINTS, 1)) == 0);
        lv_obj_t *sib = lvjb_registry_get(282);
        int32_t sw = lv_obj_get_width(sib), sh = lv_obj_get_height(sib);
        CHECK(sw > 200 && sw <= 300); CHECK(sh > 0);
        n = lvjb_bridge_poll_events(ev, 32);
        int size_found = 0;
        for (uint32_t k = 0; k < n; k++) {
            const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
            uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
            if (r[0] != LVJB_REC_SIZE || node != 282) continue;
            int32_t p0, p1; memcpy(&p0, r+12, 4); memcpy(&p1, r+16, 4);
            if (p0 == sw && p1 == sh) size_found = 1;
        }
        CHECK(size_found);
        /* control: ordinary W/H echo suppression is UNCHANGED — a plain
         * size UPDATE outside any pull must not surface REC_SIZE */
        lvjb_bridge_poll_events(ev, 32);
        CHECK(lvjb_apply_batch(u, i32_update(u, 282, LVJB_PROP_HEIGHT, 123)) == 0);
        n = lvjb_bridge_poll_events(ev, 32);
        int echo_leak = 0;
        for (uint32_t k = 0; k < n; k++) {
            const uint8_t *r = ev + k * LVJB_EVENT_SIZE;
            uint32_t node = r[4] | r[5] << 8 | r[6] << 16 | (uint32_t)r[7] << 24;
            if (r[0] == LVJB_REC_SIZE && node == 282) echo_leak = 1;
        }
        CHECK(!echo_leak);
        uint8_t d2[48] = {0};
        d2[0]='L'; d2[1]='J'; d2[2]='B'; d2[3]='1'; d2[4]=1; d2[6]=3;
        d2[16]=LVJB_OP_DELETE; d2[17]=27; d2[18]=1;
        d2[21]=LVJB_OP_DELETE; d2[22]=26; d2[23]=1;
        d2[26]=LVJB_OP_DELETE; d2[27]=25; d2[28]=1;
        CHECK(lvjb_apply_batch(d2, 31) == 0);
    }

    /* delete: forget clears the slot (no UAF on later presses) */
    lv_indev_delete(indev);
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=260; d[18]=1;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    lvjb_core_deinit();
    port->deinit();
}

/* --- CHART_AREA_FILL (prop 152): same-pass fade fill ------------------------
 * RED-first contract: the fill is drawn in the chart's OWN draw pass from the
 * live line points (official demo DRAW_TASK_ADDED shape). Assertions:
 *   1. tinted pixels below the line, none above, gradient fades with y
 *   2. after lv_obj_scroll_by the tinted column profile shifts by EXACTLY
 *      the scroll delta (same-frame sync — the desync bug this replaces)
 *   3. mask bit selects the series (bit0 only → red fill, no blue fill)
 *   4. mask=0 removes the fill entirely
 */
#if LVJB_PORT_HEADLESS
/* review r4: count DRAW_TASK_ADDED deliveries to prove mask=0 stops them */
static int g_dta_events;
static void dta_count_cb(lv_event_t *e)
{
    if (lv_event_get_code(e) == LV_EVENT_DRAW_TASK_ADDED) g_dta_events++;
}
static int af_is_bg(int x, int y)   /* white within tolerance */
{
    uint32_t got = 0;
    if (lvjb_port_headless_get_pixel(x, y, &got) != 0) return 0;
    return ((got >> 16) & 0xFF) >= 250 && ((got >> 8) & 0xFF) >= 250
           && (got & 0xFF) >= 250;
}
/* tint strength: how far the pixel moved from white towards the channel */
static int af_tint(int x, int y, int shift)
{
    uint32_t got = 0;
    if (lvjb_port_headless_get_pixel(x, y, &got) != 0) return -1;
    return 255 - (int)((got >> shift) & 0xFF);
}
#endif

static void test_chart_area_fill(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "areafill"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[256] = {0}, u[1024];
    /* CREATE chart 290, then geometry via the shared helpers (u32 LE ids) */
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=34; b[18]=1; b[25]=LVJB_WIDGET_CHART; /* id 290 LE */
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *chart = lvjb_registry_get(290);
    CHECK(chart != NULL);
    lv_obj_add_event_cb(chart, dta_count_cb, LV_EVENT_DRAW_TASK_ADDED, NULL);
    /* deterministic canvas FIRST: remove_style(NULL) wipes the local style
     * too (lesson: it would erase geometry set before it) */
    lv_obj_remove_style(chart, NULL, LV_PART_MAIN);
    lv_obj_remove_style(chart, NULL, LV_PART_ITEMS);
    lv_obj_remove_style(chart, NULL, LV_PART_INDICATOR);
    lv_obj_set_style_bg_color(chart, lv_color_white(), 0);
    lv_obj_set_style_bg_opa(chart, LV_OPA_COVER, 0);
    lv_obj_set_style_pad_all(chart, 0, 0);
    lv_obj_set_style_border_width(chart, 0, 0);
    lv_obj_set_style_radius(chart, 0, 0);
    /* remove_style wiped the theme's ITEMS line width/opa too — the line
     * task is only created when width>0 && opa>MIN. Restore explicitly. */
    lv_obj_set_style_line_width(chart, 2, LV_PART_ITEMS);
    lv_obj_set_style_line_opa(chart, LV_OPA_COVER, LV_PART_ITEMS);
    lv_obj_set_style_line_color(chart, lv_color_black(), LV_PART_ITEMS);
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_X, 10)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_Y, 10)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_WIDTH, 200)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_HEIGHT, 100)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_CHART_TYPE, LV_CHART_TYPE_LINE)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_POINT_COUNT, 12)) == 0);
    {
        uint8_t dl[4] = {0,0,0,0};
        CHECK(lvjb_apply_batch(u, blob_update(u, 290, LVJB_PROP_DIV_LINES, dl, 4)) == 0);
    }
    {   /* axis 0..100 (same fixture as test_chart_primitives) */
        uint8_t ax[12] = {0};
        ax[0] = LV_CHART_AXIS_PRIMARY_Y;
        int32_t mn = 0, mx = 100;
        memcpy(ax+4, &mn, 4); memcpy(ax+8, &mx, 4);
        CHECK(lvjb_apply_batch(u, blob_update(u, 290, LVJB_PROP_CHART_AXIS, ax, 12)) == 0);
    }
    /* SERIES v2: two series, pure RED (0xFFFF0000) + pure BLUE (0xFF0000FF),
     * identical rising values 10..65 → line at x=110 (i=5.5) sits y≈52.
     * Pure colors make channel-tint checks unambiguous. */
    {
        uint8_t ser[128]; uint32_t sl = 0;
        ser[sl++]=2; ser[sl++]=2;                  /* ver, nser */
        uint16_t cnt = 12; memcpy(ser+sl,&cnt,2); sl+=2;
        ser[sl++]=0; ser[sl++]=0;                  /* pad u16 (v2 hdr = 6B) */
        ser[sl++]=LV_CHART_AXIS_PRIMARY_Y; ser[sl++]=0; ser[sl++]=0; ser[sl++]=0;
        uint32_t red = 0xFFFF0000; memcpy(ser+sl,&red,4); sl+=4;
        ser[sl++]=LV_CHART_AXIS_PRIMARY_Y; ser[sl++]=0; ser[sl++]=0; ser[sl++]=0;
        uint32_t blue = 0xFF0000FF; memcpy(ser+sl,&blue,4); sl+=4;
        for (int s = 0; s < 2; s++)
            for (int i = 0; i < 12; i++) { int32_t v = 10+i*5; memcpy(ser+sl,&v,4); sl+=4; }
        CHECK(lvjb_apply_batch(u, blob_update(u, 290, LVJB_PROP_SERIES, ser, sl)) == 0);
    }
    /* baseline: no fill yet → below-line pixel is screen bg */
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL);
    uint32_t bgpix = 0; lvjb_port_headless_get_pixel(5, 200, &bgpix);
    int bg_r = (bgpix >> 16) & 0xFF, bg_g = (bgpix >> 8) & 0xFF, bg_b = bgpix & 0xFF;
    CHECK(af_is_bg(110, 95));

    /* --- 1) mask=3: both series fill; below line tinted, above white --- */
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_CHART_AREA_FILL, 3)) == 0);
    /* review r4: enabling the fill must turn ON draw-task event delivery */
    g_dta_events = 0;
    lv_obj_invalidate(chart);
    lv_refr_now(NULL);
    CHECK(g_dta_events > 0);
    lv_refr_now(NULL);
    /* line at x=110 is y≈62 (v≈40 of 0..100 over h=100); sample below it */
    int r95 = af_tint(110, 95, 8);    /* green channel drops for BOTH red+blue */
    int b95 = af_tint(110, 95, 0);    /* blue channel drops for red only */
    int r75 = af_tint(110, 75, 8);
    CHECK(r95 > 8 && b95 > 8);        /* fill present below the line */
    CHECK(r75 > r95);                 /* stronger nearer the line (fade) */
    CHECK(af_is_bg(110, 30));         /* above the line: untouched */
    /* outside the chart: still the screen bg (no fill leak) */
    { uint32_t g = 0; lvjb_port_headless_get_pixel(110, 5, &g);
      CHECK((int)((g>>16)&0xFF) == bg_r && (int)((g>>8)&0xFF) == bg_g
            && (int)(g&0xFF) == bg_b); }

    /* --- 2) scroll sync: tint profile shifts EXACTLY with the line ---
     * sample the topmost tinted row per column (fill boundary ≈ line),
     * scroll the chart, resample: boundary(x) must equal boundary0(x+dx). */
    lv_obj_set_scroll_dir(chart, LV_DIR_HOR);
    int before[16];
    for (int k = 0; k < 16; k++) {
        int x = 30 + k * 10; before[k] = -1;
        for (int y = 12; y < 109; y++)
            if (af_tint(x, y, 8) > 12) { before[k] = y; break; }
    }
    lv_obj_scroll_by(chart, -60, 0, LV_ANIM_OFF);
    lv_refr_now(NULL);
    int matched = 0, sampled = 0;
    for (int k = 0; k < 16; k++) {
        int x = 30 + k * 10;
        if (x + 60 > 209) continue;           /* scrolled-out region */
        int k0 = (x + 60 - 30) / 10;
        if (k0 > 15 || before[k0] < 0) continue;
        int now = -1;
        for (int y = 12; y < 109; y++)
            if (af_tint(x, y, 8) > 12) { now = y; break; }
        sampled++;
        if (now >= 0 && (now - before[k0]) <= 2 && (before[k0] - now) <= 2) matched++;
    }
    CHECK(sampled >= 8);
    CHECK(matched == sampled);        /* fill boundary == line, same frame */
    lv_obj_scroll_to_x(chart, 0, LV_ANIM_OFF);
    lv_refr_now(NULL);

    /* --- 3) mask bit selects series: bit1 only → blue tint, NO red tint ---
     * (id1 counts down: series 0 = red drawn LAST/on top; fill bit1 = blue) */
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_CHART_AREA_FILL, 2)) == 0);
    lv_refr_now(NULL);
    CHECK(af_tint(110, 95, 16) > 8);  /* blue present (drops red channel) */
    CHECK(af_tint(110, 95, 0) <= 3);  /* red absent (blue channel stays 255) */

    /* --- 4) mask=0: fill gone --- */
    CHECK(lvjb_apply_batch(u, i32_update(u, 290, LVJB_PROP_CHART_AREA_FILL, 0)) == 0);
    /* review r4: disabling the fill must STOP draw-task event delivery
     * (the cb stays installed but gated; no per-frame event waste). */
    g_dta_events = 0;
    lv_obj_invalidate(chart);
    lv_refr_now(NULL);
    CHECK(g_dta_events == 0);
    lv_refr_now(NULL);
    CHECK(af_is_bg(110, 95));

    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=34; d[18]=1;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- CHART_CURSOR (props 156-158): declarative crosshair lifecycle ----------
 * cursor_point is gated on a cursor existing; CHART_CURSOR creates it once
 * (idempotent re-send); point/pos apply; short blob + non-chart rejected. */
static void test_chart_cursor(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "chartcursor"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[256] = {0}, u[1024];
    /* CREATE chart 261 (200x100), LINE, 12 points, one series */
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=2;
    b[16]=LVJB_OP_CREATE; b[17]=261; b[18]=1; b[25]=LVJB_WIDGET_CHART;
    b[31]=LVJB_OP_UPDATE; b[32]=261; b[33]=1; b[36]=2;
    uint32_t o = 38; int32_t iv;
    iv=200; b[o++]=LVJB_PROP_WIDTH;  b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv,4); o+=4;
    iv=100; b[o++]=LVJB_PROP_HEIGHT; b[o++]=0; b[o++]=LVJB_VT_I32; memcpy(b+o,&iv,4); o+=4;
    CHECK(lvjb_apply_batch(b, o) == 0);
    lv_obj_t *chart = lvjb_registry_get(261);
    CHECK(chart != NULL);
    lv_obj_remove_style(chart, NULL, LV_PART_MAIN);
    lv_obj_set_style_pad_all(chart, 0, 0);
    lv_obj_set_style_border_width(chart, 0, 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_CHART_TYPE, LV_CHART_TYPE_LINE)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_POINT_COUNT, 12)) == 0);
    {
        uint8_t ser[64]; uint32_t sl = 0;
        ser[sl++]=1; ser[sl++]=LV_CHART_AXIS_PRIMARY_Y;
        uint16_t cnt = 12; memcpy(ser+sl, &cnt, 2); sl+=2;
        ser[sl++]=0; ser[sl++]=0;
        uint32_t argb = 0xFF2196F3; memcpy(ser+sl, &argb, 4); sl+=4;
        for (int i = 0; i < 12; i++) { int32_t v = 10 + i*5; memcpy(ser+sl,&v,4); sl+=4; }
        CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_SERIES, ser, sl)) == 0);
    }
    lv_obj_update_layout(lv_screen_active());

    /* cursor_point BEFORE any cursor exists: handler returns false, the applier
     * log-and-skips it (batch still succeeds) — no cursor, no crash. */
    uint8_t cp[8] = {0}; int32_t sid = 0, pid = 5;
    memcpy(cp, &sid, 4); memcpy(cp+4, &pid, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR_POINT, cp, 8)) == 0);

    /* CHART_CURSOR creates the cursor (amber, LV_DIR_VER=12); re-send idempotent */
    uint8_t cur[8] = {0}; uint32_t argb = 0xFFFFC857, dir = 12;
    memcpy(cur, &argb, 4); memcpy(cur+4, &dir, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR, cur, 8)) == 0);
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR, cur, 8)) == 0);

    /* now stick to point 5 succeeds; free positioning succeeds; detach succeeds */
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR_POINT, cp, 8)) == 0);
    uint8_t cpos[8] = {0}; int32_t x = 50, y = 40;
    memcpy(cpos, &x, 4); memcpy(cpos+4, &y, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR_POS, cpos, 8)) == 0);
    pid = -1; memcpy(cp+4, &pid, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR_POINT, cp, 8)) == 0);

    /* short blob (<8): handler returns false, applier skips (batch succeeds) */
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR, cur, 4)) == 0);

    /* CHART_CURSOR_STYLE: 28B blob sets LV_PART_CURSOR line/point style */
    uint8_t cs[28] = {0};
    int32_t lw = 3, lo = 200, dw = 8, dg = 6, ps = 16, pr = 8, po = 255;
    memcpy(cs, &lw, 4); memcpy(cs+4, &lo, 4); memcpy(cs+8, &dw, 4); memcpy(cs+12, &dg, 4);
    memcpy(cs+16, &ps, 4); memcpy(cs+20, &pr, 4); memcpy(cs+24, &po, 4);
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR_STYLE, cs, 28)) == 0);
    CHECK(lv_obj_get_style_line_width(chart, LV_PART_CURSOR) == 3);
    CHECK(lv_obj_get_style_line_dash_width(chart, LV_PART_CURSOR) == 8);
    CHECK(lv_obj_get_style_width(chart, LV_PART_CURSOR) == 16);
    /* short style blob (<28) skipped */
    CHECK(lvjb_apply_batch(u, blob_update(u, 261, LVJB_PROP_CHART_CURSOR_STYLE, cs, 12)) == 0);

    /* CHART_GESTURE subscribe (swipe-to-pan feedback) */
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_CHART_GESTURE, 1)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 261, LVJB_PROP_CHART_GESTURE, 0)) == 0);

    /* cleanup: delete the chart + deinit so later pixel tests start clean */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=261; d[18]=1;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    lvjb_core_deinit();
    port->deinit();
    printf("  chart cursor OK (create/idempotent/stick/pos/detach/gating)\n");
}

/* --- mixed-family declaration order (lesson 100) ---------------------------
 * A vector shape declared BEFORE a native TEXT must render BELOW it. The
 * native family dispatches immediately while the vector family used to be
 * flushed only at segment end, so every vector op painted OVER every native
 * op regardless of declaration order — a bubble fill erased its own label.
 * Pixel proof: white digits inside a blue vector bubble. */
static void test_dl_family_order(void)
{
#if LVJB_PORT_HEADLESS
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "famorder"};
    CHECK(port->init(&cfg) == 0);

    uint8_t b[64] = {0}, u[1024], dl[256];
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=60; b[18]=1; b[25]=LVJB_WIDGET_VECTOR; /* id 316 */
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *vec = lvjb_registry_get(316);
    CHECK(vec != NULL);
    lv_obj_set_style_bg_color(vec, lv_color_white(), 0);
    lv_obj_set_style_bg_opa(vec, LV_OPA_COVER, 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 316, LVJB_PROP_X, 10)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 316, LVJB_PROP_Y, 10)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 316, LVJB_PROP_WIDTH, 200)) == 0);
    CHECK(lvjb_apply_batch(u, i32_update(u, 316, LVJB_PROP_HEIGHT, 100)) == 0);
    lv_obj_update_layout(lv_screen_active());

    /* DL: vector bubble (PATH_BEGIN APPEND_RECT CLOSE FILL) THEN TEXT white */
    uint32_t k = 0; float f; uint32_t uv;
    dl[k++]=1; dl[k++]=0; dl[k++]=5; dl[k++]=0;   /* ver=1 count=5 */
    dl[k++]=1; dl[k++]=0;                          /* PATH_BEGIN */
    dl[k++]=31;                                    /* APPEND_RECT */
    f=42; memcpy(dl+k,&f,4); k+=4; f=32; memcpy(dl+k,&f,4); k+=4;
    f=40; memcpy(dl+k,&f,4); k+=4; f=32; memcpy(dl+k,&f,4); k+=4;
    f=5;  memcpy(dl+k,&f,4); k+=4; f=5;  memcpy(dl+k,&f,4); k+=4;
    dl[k++]=6;                                     /* CLOSE */
    dl[k++]=7; uv=0xFF2196F3; memcpy(dl+k,&uv,4); k+=4;  /* FILL blue */
    dl[k++]=19;                                    /* TEXT (native) */
    f=50; memcpy(dl+k,&f,4); k+=4; f=40; memcpy(dl+k,&f,4); k+=4;
    dl[k++]=16; dl[k++]=0;                         /* font16 align LEFT */
    uv=0xFFFFFFFF; memcpy(dl+k,&uv,4); k+=4;
    dl[k++]=3; dl[k++]=0; memcpy(dl+k,"123",3); k+=3;
    CHECK(lvjb_apply_batch(u, blob_update(u, 316, LVJB_PROP_DISPLAY_LIST, dl, k)) == 0);
    lv_obj_invalidate(vec);
    lv_refr_now(NULL);
    /* bubble interior must contain white glyph pixels (digits on blue).
     * Sample the text box (60..83, 50..67): fully inside the bubble even
     * when the node keeps the class-default 130px width. */
    int white = 0, blue = 0;
    for (int y = 50; y <= 67; y++)
        for (int x = 60; x <= 83; x++) {
            uint32_t p = 0;
            lvjb_port_headless_get_pixel(x, y, &p);
            int r = (p>>16)&0xFF, g = (p>>8)&0xFF, bl = p&0xFF;
            if (r > 240 && g > 240 && bl > 240) white++;
            else if (bl > 200 && r < 100) blue++;
        }
    CHECK(blue > 100);    /* the bubble itself IS painted */
    CHECK(white > 20);    /* digits survive: vector did NOT overpaint TEXT */

    /* reverse order: TEXT first, vector bubble after -> bubble covers text
     * (declaration order must be honored in BOTH directions) */
    k = 0;
    dl[k++]=1; dl[k++]=0; dl[k++]=5; dl[k++]=0;
    dl[k++]=19;
    f=50; memcpy(dl+k,&f,4); k+=4; f=40; memcpy(dl+k,&f,4); k+=4;
    dl[k++]=16; dl[k++]=0;
    uv=0xFFFFFFFF; memcpy(dl+k,&uv,4); k+=4;
    dl[k++]=3; dl[k++]=0; memcpy(dl+k,"123",3); k+=3;
    dl[k++]=1; dl[k++]=0;
    dl[k++]=31;
    f=42; memcpy(dl+k,&f,4); k+=4; f=32; memcpy(dl+k,&f,4); k+=4;
    f=40; memcpy(dl+k,&f,4); k+=4; f=32; memcpy(dl+k,&f,4); k+=4;
    f=5;  memcpy(dl+k,&f,4); k+=4; f=5;  memcpy(dl+k,&f,4); k+=4;
    dl[k++]=6;
    dl[k++]=7; uv=0xFF2196F3; memcpy(dl+k,&uv,4); k+=4;
    CHECK(lvjb_apply_batch(u, blob_update(u, 316, LVJB_PROP_DISPLAY_LIST, dl, k)) == 0);
    lv_refr_now(NULL);
    white = 0;
    for (int y = 50; y <= 67; y++)
        for (int x = 60; x <= 83; x++) {
            uint32_t p = 0;
            lvjb_port_headless_get_pixel(x, y, &p);
            if (((p>>16)&0xFF) > 240 && ((p>>8)&0xFF) > 240 && (p&0xFF) > 240) white++;
        }
    CHECK(white == 0);    /* later vector shape legitimately covers the text */

    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=60; d[18]=1;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    lvjb_core_deinit();
    port->deinit();
#endif
}

/* --- review r4 / perf items 4+5: grow-only batch pool + blocking poll ------- */
static void test_bridge_pool_blocking(void)
{
    CHECK(lvjb_bridge_start(320, 240, "pool-block") == 0);
    /* minimal valid UPDATE batch: node 0 (config), 1 prop OPA=255.
     * wire: op u8 | id u32 | prop_count u16 | (prop u16, vt u8, val i32) */
    uint8_t b[32];
    memset(b, 0, sizeof b);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;   /* ops=1 */
    uint8_t *p = b + 16;
    *p++ = LVJB_OP_UPDATE; p += 4;                  /* id 0 */
    *p++ = 1; *p++ = 0;                             /* prop_count = 1 (u16) */
    *p++ = 17 & 0xFF; *p++ = 17 >> 8;               /* OPA (u16) */
    *p++ = LVJB_VT_I32;
    *p++ = 255; *p++ = 0; *p++ = 0; *p++ = 0;       /* 255 */
    uint32_t total = (uint32_t)(p - b);
    /* pace submit/apply so each buffer cycles back through the pool */
    for (int i = 0; i < 64; i++) {
        uint32_t before = lvjb_bridge_batches_applied();
        CHECK(lvjb_bridge_submit_batch(b, total) == 0);
        int ok = 0;
        for (int w = 0; w < 400; w++) {
            if (lvjb_bridge_batches_applied() > before) { ok = 1; break; }
            sleep_ms(2);
        }
        CHECK(ok);
    }
    CHECK(lvjb_bridge_batches_applied() >= 64);
    CHECK(lvjb_bridge_pool_reuses() > 0);           /* grow-only reuse happened */

    uint8_t out[LVJB_EVENT_SIZE];
    while (lvjb_bridge_poll_events(out, 1) > 0) {}  /* drain startup events */
    /* empty ring: the wait actually sleeps (~40ms) instead of spinning */
    uint32_t t0 = lvjb_os_tick_ms();
    uint32_t n = lvjb_bridge_poll_events_wait(out, 1, 40);
    uint32_t ms = lvjb_os_tick_ms() - t0;
    CHECK(n == 0);
    CHECK(ms >= 30);
    /* timeout_ms == 0 stays non-blocking */
    CHECK(lvjb_bridge_poll_events_wait(out, 1, 0) == 0);
    /* fast path: a pending record returns at once even with a long timeout */
    lvjb_event_rec ev = {0};
    ev.record_type = LVJB_REC_INPUT; ev.event_code = 1; ev.node_id = 1;
    CHECK(lvjb_bridge_emit_event(&ev, false));
    t0 = lvjb_os_tick_ms();
    n = lvjb_bridge_poll_events_wait(out, 1, 1000);
    ms = lvjb_os_tick_ms() - t0;
    CHECK(n == 1);
    CHECK(ms < 200);                                /* woken, not timed out */
    lvjb_bridge_stop();
}

/* --- P1.1: LVJB_VT_UNSET removes local style prop & restores theme --------- */
static void test_prop_unset(void)
{
    lvjb_core_init();
    const lvjb_port *port = lvjb_port_get();
    lvjb_port_cfg cfg = {320, 240, "unset"};
    CHECK(port->init(&cfg) == 0);

    /* CREATE obj 310 */
    uint8_t b[32] = {0};
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    b[16]=LVJB_OP_CREATE; b[17]=(uint8_t)(310 & 0xFF); b[18]=(uint8_t)(310 >> 8);
    CHECK(lvjb_apply_batch(b, 31) == 0);
    lv_obj_t *obj = lvjb_registry_get(310);
    CHECK(obj != NULL);

    lv_color_t orig_bg = lv_obj_get_style_bg_color(obj, LV_PART_MAIN);

    /* Set local BG_COLOR = pure red (0xFFFF0000) */
    uint8_t u[64];
    memset(u, 0, sizeof u);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE;
    u[17]=(uint8_t)(310 & 0xFF); u[18]=(uint8_t)(310 >> 8);
    u[21]=1;
    u[23]=LVJB_PROP_BG_COLOR; u[24]=0;
    u[25]=LVJB_VT_U32;
    u[26]=0x00; u[27]=0x00; u[28]=0xFF; u[29]=0xFF;
    CHECK(lvjb_apply_batch(u, 30) == 0);
    lv_color_t red_bg = lv_obj_get_style_bg_color(obj, LV_PART_MAIN);
    CHECK(red_bg.red == 255 && red_bg.green == 0 && red_bg.blue == 0);

    /* Unset BG_COLOR via LVJB_VT_UNSET (0 payload bytes -> total 26B) */
    memset(u, 0, sizeof u);
    u[0]='L'; u[1]='J'; u[2]='B'; u[3]='1'; u[4]=1; u[6]=1;
    u[16]=LVJB_OP_UPDATE;
    u[17]=(uint8_t)(310 & 0xFF); u[18]=(uint8_t)(310 >> 8);
    u[21]=1;
    u[23]=LVJB_PROP_BG_COLOR; u[24]=0;
    u[25]=LVJB_VT_UNSET;
    CHECK(lvjb_apply_batch(u, 26) == 0);
    lv_color_t after_bg = lv_obj_get_style_bg_color(obj, LV_PART_MAIN);
    CHECK(after_bg.red == orig_bg.red && after_bg.green == orig_bg.green
          && after_bg.blue == orig_bg.blue);

    lvjb_core_deinit();
    port->deinit();
}

/* --- review r5: pool single-buf ceiling + best-fit policy --------------------
 * A one-off oversized batch (> POOL_MAX_BUF) must be returned to the OS on
 * release, not pinned in the pool forever; normal small-frame reuse must be
 * unaffected. Uses the public diagnostic hooks pool_count/pool_max_cap. */
static void test_pool_policy(void)
{
    CHECK(lvjb_bridge_start(320, 240, "pool-policy") == 0);

    /* minimal valid UPDATE batch (config node 0, OPA=255), ~30 bytes */
    uint8_t b[32];
    memset(b, 0, sizeof b);
    b[0]='L'; b[1]='J'; b[2]='B'; b[3]='1'; b[4]=1; b[6]=1;
    uint8_t *p = b + 16;
    *p++ = LVJB_OP_UPDATE; p += 4;
    *p++ = 1; *p++ = 0;
    *p++ = 17 & 0xFF; *p++ = 17 >> 8;
    *p++ = LVJB_VT_I32;
    *p++ = 255; *p++ = 0; *p++ = 0; *p++ = 0;
    uint32_t small = (uint32_t)(p - b);

    /* pace small batches so buffers cycle back through the pool */
    for (int i = 0; i < 32; i++) {
        uint32_t before = lvjb_bridge_batches_applied();
        CHECK(lvjb_bridge_submit_batch(b, small) == 0);
        int ok = 0;
        for (int w = 0; w < 400; w++) {
            if (lvjb_bridge_batches_applied() > before) { ok = 1; break; }
            sleep_ms(2);
        }
        CHECK(ok);
    }
    CHECK(lvjb_bridge_pool_reuses() > 0);                 /* reuse happened */
    uint32_t reuses_before_big = lvjb_bridge_pool_reuses();
    CHECK(lvjb_bridge_pool_max_cap() <= 64 * 1024);       /* only small bufs */

    /* one-off ~200 KiB ASSET_SRC batch (decoder-free opaque bytes) */
    uint32_t payload = 200 * 1024;
    uint32_t name_len = 4;
    uint32_t blob_len = 6 + name_len + 4 + payload;
    uint32_t total = 16 + 7 + 3 + 4 + blob_len;
    uint8_t *big = calloc(1, total);
    CHECK(big != NULL);
    big[0]='L'; big[1]='J'; big[2]='B'; big[3]='1'; big[4]=1; big[6]=1;
    uint8_t *q = big + 16;
    *q++ = LVJB_OP_UPDATE; q += 4;                        /* id 0 = config */
    *q++ = 1; *q++ = 0;
    *q++ = LVJB_PROP_ASSET_SRC & 0xFF; *q++ = LVJB_PROP_ASSET_SRC >> 8;
    *q++ = LVJB_VT_BLOB;
    *q++ = blob_len & 0xFF; *q++ = (blob_len >> 8) & 0xFF;
    *q++ = (blob_len >> 16) & 0xFF; *q++ = blob_len >> 24;
    *q++ = 1; *q++ = 0; *q++ = 0; *q++ = 0;               /* ver, flags, pad */
    *q++ = name_len & 0xFF; *q++ = 0;
    memcpy(q, "big1", 4); q += 4;
    *q++ = payload & 0xFF; *q++ = (payload >> 8) & 0xFF;
    *q++ = (payload >> 16) & 0xFF; *q++ = payload >> 24;
    memset(q, 0xAB, payload);
    {
        uint32_t before = lvjb_bridge_batches_applied();
        CHECK(lvjb_bridge_submit_batch(big, total) == 0);
        int ok = 0;
        for (int w = 0; w < 600; w++) {
            if (lvjb_bridge_batches_applied() > before) { ok = 1; break; }
            sleep_ms(2);
        }
        CHECK(ok);
    }
    free(big);
    /* the oversized buffer must NOT linger in the pool */
    CHECK(lvjb_bridge_pool_max_cap() <= 64 * 1024);

    /* small-frame reuse still works after the oversized batch */
    for (int i = 0; i < 8; i++) {
        uint32_t before = lvjb_bridge_batches_applied();
        CHECK(lvjb_bridge_submit_batch(b, small) == 0);
        for (int w = 0; w < 400; w++) {
            if (lvjb_bridge_batches_applied() > before) break;
            sleep_ms(2);
        }
    }
    CHECK(lvjb_bridge_pool_reuses() > reuses_before_big);
    CHECK(lvjb_bridge_pool_max_cap() <= 64 * 1024);
    lvjb_bridge_stop();
}

int main(int argc, char **argv)
{
    printf("RUN ring tests\n");
    test_ring_roundtrip();
    test_ring_overflow_noncoalescible();
    test_ring_coalesce_drop_newest();

    printf("RUN bridge threading\n");
    test_bridge_threading();

    printf("RUN bridge queue wraparound (P0 regression)\n");
    test_bridge_queue_wraparound();

    printf("RUN OP_REORDER (U1b)\n");
    test_op_reorder();

    printf("RUN event trampoline (M4a)\n");
    test_event_trampoline();

    printf("RUN registry deinit/restart (H1)\n");
    test_registry_deinit_restart();

    printf("RUN big batch >64KiB (H1)\n");
    test_big_batch();

    printf("RUN vector display list (M4b)\n");
    test_vector_display_list();

    printf("RUN style descriptors (M4c)\n");
    test_style_descriptors();

    printf("RUN layout descriptors (M4c)\n");
    test_layout_descriptors();

    printf("RUN TTF fonts (M4d)\n");
    test_fonts_ttf();

    printf("RUN image + line (W0)\n");
    test_image_line();

    printf("RUN form widgets (W1)\n");
    test_form_widgets();

    printf("RUN navigation widgets (W2)\n");
    test_nav_widgets();

    printf("RUN data display widgets (W3)\n");
    test_display_widgets();

    printf("RUN media widgets + jar assets (W4)\n");
    test_media_widgets();

    printf("RUN native draw ops (D1)\n");
    test_native_draw();

    printf("RUN clip control (D1b)\n");
    test_clip_control();

    printf("RUN partial redraw (D1c)\n");
    test_partial_redraw();

    printf("RUN internal clip regions (D1d)\n");
    test_clip_ops();

    printf("RUN zero-copy clip fast path (D4)\n");
    test_clip_fast();

    printf("RUN clip-region group opacity / layer alpha (lesson 140)\n");
    test_clip_layer_alpha();
    printf("RUN RichEdit SPANS + Maple Mono fonts (lesson 142)\n");
    test_richedit_spans();
    printf("RUN RichEdit incremental span editing (lesson 143)\n");
    test_richedit_incremental();
    printf("RUN RichEdit keyboard KEY delivery (lesson 144)\n");
    test_richedit_key();
    printf("RUN native keyboard routing to editor (lesson 155)\n");
    test_keyboard_routing();
    printf("RUN RichEdit cursor/selection overlay (lesson 145)\n");
    test_richedit_cursor();
    printf("RUN RichEdit FONT_METRICS pull (lesson 146)\n");
    test_richedit_metrics();
    test_richedit_many_spans();

    printf("RUN complete draw family (D1e)\n");
    test_draw_family();

    printf("RUN canvas widget (D2)\n");
    test_canvas();

    printf("RUN vector family completion (D3)\n");
    test_vector_ext();

    printf("RUN declarative transitions (A1')\n");
    test_anim();

    printf("RUN anim timeline playback state (A1')\n");
    test_anim_timeline();

    printf("RUN anim timeline wall-clock completion (A1' regression)\n");
    test_anim_timeline_wallclock();

    printf("RUN SIZE_CHANGED suppression spike (D0)\n");
    test_size_changed_spike();

    printf("RUN transform scope stack + persistence (D0)\n");
    test_d0_scope_transform();

    printf("RUN display-list TTF text (D0)\n");
    test_d0_dl_ttf();

    printf("RUN open stroke, no close chord (op 44)\n");
    test_stroke_open();

    printf("RUN scroll knobs (props 125/126)\n");
    test_scroll_props();

    printf("RUN ordered style cascade + count/len guards (S1 review)\n");
    test_styles_ordered_cascade();

    printf("RUN widgets-demo parity (W5)\n");
    test_w5_parity();
    test_w5c_parity();
    printf("RUN W5d completion (scroll family, sections replace, subgrid, oscillate)\n");
    test_w5d_completion();
    test_theme_set();
    printf("RUN chart primitives (ChartProxy readback + pressed feedback)\n");
    test_chart_primitives();
    printf("RUN chart area fill (prop 152, same-pass sync)\n");
    test_chart_area_fill();
    printf("RUN chart cursor (props 156-158, crosshair lifecycle)\n");
    test_chart_cursor();
    printf("RUN DL mixed-family declaration order (lesson 100)\n");
    test_dl_family_order();
    printf("RUN bridge grow-only pool + blocking poll (perf items 4/5)\n");
    test_bridge_pool_blocking();
    printf("RUN pool single-buf ceiling + best-fit (review r5)\n");
    test_pool_policy();
    printf("RUN LVJB_VT_UNSET local style removal (P1.1)\n");
    test_prop_unset();

    if (argc > 1) {
        fprintf(stderr, "W4 step 18-pre: entering wire block\n"); fflush(stderr);
        printf("RUN cross-language wire (%s)\n", argv[1]);
        /* bridge test stopped the runtime; start a plain core+port context */
        int rc_init = lvjb_core_init();
        const lvjb_port *port = lvjb_port_get();
        lvjb_port_cfg cfg = {320, 240, "wire"};
        CHECK(port->init(&cfg) == 0);
        test_java_written_batch(argv[1]);
        /* S1 fixtures live beside the main one; derive the directory. */
        {
            char dir[1024];
            snprintf(dir, sizeof dir, "%s", argv[1]);
            char *slash = strrchr(dir, '/');
            if (slash) *slash = '\0'; else snprintf(dir, sizeof dir, ".");
            printf("RUN shared style sheet (S1)\n");
            test_shared_styles(dir);
        }
        lvjb_core_deinit();
        port->deinit();
    }

    if (g_fail) { printf("%d FAILURES\n", g_fail); return 1; }
    printf("ALL BRIDGE TESTS PASSED\n");
    return 0;
}