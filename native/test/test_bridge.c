/**
 * @file test_bridge.c
 * @brief M3 tests: SPSC ring semantics, overflow policy, bridge threading
 *        (submit from another thread, applied on render thread), and the
 *        cross-language wire test: apply a batch file written by the Java
 *        BatchWriter (path via argv[1], optional).
 */
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_port.h"
#include "lvjb/lvjb_events.h"
#include "lvjb/lvjb_vector.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static int g_fail;
#define CHECK(cond) do { \
    if (!(cond)) { printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); g_fail++; } \
} while (0)

static void sleep_ms(int ms)
{
    struct timespec ts = { ms / 1000, (long)(ms % 1000) * 1000000L };
    nanosleep(&ts, NULL);
}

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
}

static void test_ring_coalesce_drop_oldest(void)
{
    lvjb_event_ring r; lvjb_ring_init(&r);
    lvjb_event_rec in = {0};
    in.record_type = LVJB_REC_INPUT;
    for (int i = 0; i < LVJB_EVENT_RING_CAP; i++) {
        in.payload0 = i;
        CHECK(lvjb_ring_push(&r, &in, true));
    }
    in.payload0 = 9999;
    CHECK(lvjb_ring_push(&r, &in, true)); /* drops oldest (payload0=0) */
    uint8_t out[LVJB_EVENT_SIZE];
    CHECK(lvjb_ring_pop(&r, out, 1) == 1);
    int32_t p0 = out[12] | out[13] << 8 | out[14] << 16 | (uint32_t)out[15] << 24;
    CHECK(p0 == 1); /* oldest was dropped */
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

    /* delete drops subscriptions (no dangling trampoline) */
    uint8_t d[32] = {0};
    d[0]='L'; d[1]='J'; d[2]='B'; d[3]='1'; d[4]=1; d[6]=1;
    d[16]=LVJB_OP_DELETE; d[17]=70;
    CHECK(lvjb_apply_batch(d, 21) == 0);
    CHECK(lvjb_registry_get(70) == NULL);

    lvjb_core_deinit();
    port->deinit();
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

int main(int argc, char **argv)
{
    printf("RUN ring tests\n");
    test_ring_roundtrip();
    test_ring_overflow_noncoalescible();
    test_ring_coalesce_drop_oldest();

    printf("RUN bridge threading\n");
    test_bridge_threading();

    printf("RUN event trampoline (M4a)\n");
    test_event_trampoline();

    printf("RUN vector display list (M4b)\n");
    test_vector_display_list();

    if (argc > 1) {
        printf("RUN cross-language wire (%s)\n", argv[1]);
        /* bridge test stopped the runtime; start a plain core+port context */
        lvjb_core_init();
        const lvjb_port *port = lvjb_port_get();
        lvjb_port_cfg cfg = {320, 240, "wire"};
        CHECK(port->init(&cfg) == 0);
        test_java_written_batch(argv[1]);
        lvjb_core_deinit();
        port->deinit();
    }

    if (g_fail) { printf("%d FAILURES\n", g_fail); return 1; }
    printf("ALL BRIDGE TESTS PASSED\n");
    return 0;
}