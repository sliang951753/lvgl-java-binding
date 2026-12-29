/**
 * @file test_batch.c
 * @brief M2 applier tests: hand-built wire batches (same bytes the Java
 *        BatchWriter unit tests assert) applied to a real headless LVGL,
 *        verified via LVGL getters. Minimal assert harness, no deps.
 */
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_port.h"

#include <stdio.h>
#include <string.h>
#include <stdlib.h>

static int g_fail;
#define CHECK(cond) do { \
    if (!(cond)) { printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); g_fail++; } \
} while (0)

/* --- little-endian batch builder (mirrors BatchWriter.java) --------------- */

typedef struct {
    uint8_t buf[4096];
    uint32_t len;
    uint16_t ops;
} bb;

static void bb_init(bb *b) { memset(b, 0, sizeof *b); b->len = 16; }
static void put8(bb *b, uint8_t v) { b->buf[b->len++] = v; }
static void put16(bb *b, uint16_t v) { put8(b, v & 0xFF); put8(b, v >> 8); }
static void put32(bb *b, uint32_t v) { put16(b, v & 0xFFFF); put16(b, v >> 16); }
static void putf(bb *b, float f) { uint32_t u; memcpy(&u, &f, 4); put32(b, u); }

static void bb_create(bb *b, uint32_t id, uint32_t parent, uint16_t type, uint32_t mask)
{
    put8(b, LVJB_OP_CREATE); put32(b, id); put32(b, parent); put16(b, type); put32(b, mask);
    b->ops++;
}
static void bb_update_hdr(bb *b, uint32_t id, uint16_t n)
{
    put8(b, LVJB_OP_UPDATE); put32(b, id); put16(b, n); b->ops++;
}
static void bb_i32(bb *b, uint16_t prop, int32_t v)
{
    put16(b, prop); put8(b, LVJB_VT_I32); put32(b, (uint32_t)v);
}
static void bb_u32(bb *b, uint16_t prop, uint32_t v)
{
    put16(b, prop); put8(b, LVJB_VT_U32); put32(b, v);
}
static void bb_f32(bb *b, uint16_t prop, float v)
{
    put16(b, prop); put8(b, LVJB_VT_F32); putf(b, v);
}
static void bb_str(bb *b, uint16_t prop, const char *s)
{
    uint16_t n = (uint16_t)strlen(s);
    put16(b, prop); put8(b, LVJB_VT_STR); put16(b, n);
    memcpy(b->buf + b->len, s, n); b->len += n;
}
static void bb_blob(bb *b, uint16_t prop, const uint8_t *data, uint32_t n)
{
    put16(b, prop); put8(b, LVJB_VT_BLOB); put32(b, n);
    memcpy(b->buf + b->len, data, n); b->len += n;
}
static void bb_delete(bb *b, uint32_t id)
{
    put8(b, LVJB_OP_DELETE); put32(b, id); b->ops++;
}
static void bb_reparent(bb *b, uint32_t id, uint32_t parent, uint16_t idx)
{
    put8(b, LVJB_OP_REPARENT); put32(b, id); put32(b, parent); put16(b, idx); b->ops++;
}
static int bb_apply(bb *b, uint32_t seq)
{
    /* patch header */
    b->buf[0] = 'L'; b->buf[1] = 'J'; b->buf[2] = 'B'; b->buf[3] = '1';
    b->buf[4] = LVJB_BATCH_SCHEMA_VERSION; b->buf[5] = 0;
    b->buf[6] = b->ops & 0xFF; b->buf[7] = b->ops >> 8;
    b->buf[8] = seq & 0xFF; b->buf[9] = (seq >> 8) & 0xFF;
    b->buf[10] = (seq >> 16) & 0xFF; b->buf[11] = (seq >> 24) & 0xFF;
    return lvjb_apply_batch(b->buf, b->len);
}

/* --- tests ---------------------------------------------------------------- */

static void test_create_and_props(void)
{
    bb b; bb_init(&b);
    bb_create(&b, 1, LVJB_PARENT_SCREEN, LVJB_WIDGET_OBJ, 0);
    bb_create(&b, 2, 1, LVJB_WIDGET_LABEL, 0);
    bb_update_hdr(&b, 2, 4);
    bb_str(&b, LVJB_PROP_TEXT, "hello");
    bb_i32(&b, LVJB_PROP_X, 10);
    bb_i32(&b, LVJB_PROP_Y, 20);
    bb_u32(&b, LVJB_PROP_TEXT_COLOR, 0xFF112233);
    CHECK(bb_apply(&b, 1) == 0);

    lv_obj_t *label = lvjb_registry_get(2);
    CHECK(label != NULL);
    CHECK(strcmp(lv_label_get_text(label), "hello") == 0);
    lv_obj_update_layout(label);
    CHECK(lv_obj_get_x(label) == 10);
    CHECK(lv_obj_get_y(label) == 20);
    lv_color_t tc = lv_obj_get_style_text_color(label, LV_PART_MAIN);
    CHECK(tc.red == 0x11 && tc.green == 0x22 && tc.blue == 0x33);
    CHECK(lv_obj_get_parent(label) == lvjb_registry_get(1));
    CHECK(lvjb_registry_count() == 2);
}

static void test_slider_value_range(void)
{
    bb b; bb_init(&b);
    bb_create(&b, 10, LVJB_PARENT_SCREEN, LVJB_WIDGET_SLIDER, 0);
    bb_update_hdr(&b, 10, 3);
    bb_i32(&b, LVJB_PROP_MIN_VALUE, -50);
    bb_i32(&b, LVJB_PROP_MAX_VALUE, 150);
    bb_i32(&b, LVJB_PROP_VALUE, 40);
    CHECK(bb_apply(&b, 2) == 0);
    lv_obj_t *s = lvjb_registry_get(10);
    CHECK(s != NULL);
    CHECK(lv_slider_get_min_value(s) == -50);
    CHECK(lv_slider_get_max_value(s) == 150);
    CHECK(lv_slider_get_value(s) == 40);
}

static void test_generic_states(void)
{
    bb b; bb_init(&b);
    bb_create(&b, 20, LVJB_PARENT_SCREEN, LVJB_WIDGET_BUTTON, 0);
    bb_update_hdr(&b, 20, 3);
    bb_i32(&b, LVJB_PROP_HIDDEN, 1);
    bb_i32(&b, LVJB_PROP_DISABLED, 1);
    bb_i32(&b, LVJB_PROP_CHECKED, 1);
    CHECK(bb_apply(&b, 3) == 0);
    lv_obj_t *o = lvjb_registry_get(20);
    CHECK(lv_obj_has_flag(o, LV_OBJ_FLAG_HIDDEN));
    CHECK(lv_obj_has_state(o, LV_STATE_DISABLED));
    CHECK(lv_obj_has_state(o, LV_STATE_CHECKED));

    /* toggle off — explicit add/remove, not set_state(DEFAULT) (LVGL9 trap) */
    bb b2; bb_init(&b2);
    bb_update_hdr(&b2, 20, 3);
    bb_i32(&b2, LVJB_PROP_HIDDEN, 0);
    bb_i32(&b2, LVJB_PROP_DISABLED, 0);
    bb_i32(&b2, LVJB_PROP_CHECKED, 0);
    CHECK(bb_apply(&b2, 4) == 0);
    CHECK(!lv_obj_has_flag(o, LV_OBJ_FLAG_HIDDEN));
    CHECK(!lv_obj_has_state(o, LV_STATE_DISABLED));
    CHECK(!lv_obj_has_state(o, LV_STATE_CHECKED));
}

static void test_delete_subtree(void)
{
    bb b; bb_init(&b);
    bb_create(&b, 30, LVJB_PARENT_SCREEN, LVJB_WIDGET_OBJ, 0);
    bb_create(&b, 31, 30, LVJB_WIDGET_LABEL, 0);
    bb_create(&b, 32, 31, LVJB_WIDGET_BUTTON, 0);
    CHECK(bb_apply(&b, 5) == 0);
    uint32_t before = lvjb_registry_count();

    bb b2; bb_init(&b2);
    bb_delete(&b2, 30); /* children-first not required: LVGL deletes subtree */
    CHECK(bb_apply(&b2, 6) == 0);
    CHECK(lvjb_registry_get(30) == NULL);
    CHECK(lvjb_registry_get(31) == NULL);
    CHECK(lvjb_registry_get(32) == NULL);
    CHECK(lvjb_registry_count() == before - 3);
}

static void test_reparent(void)
{
    bb b; bb_init(&b);
    bb_create(&b, 40, LVJB_PARENT_SCREEN, LVJB_WIDGET_OBJ, 0);
    bb_create(&b, 41, LVJB_PARENT_SCREEN, LVJB_WIDGET_OBJ, 0);
    bb_create(&b, 42, 40, LVJB_WIDGET_LABEL, 0);
    CHECK(bb_apply(&b, 7) == 0);
    CHECK(lv_obj_get_parent(lvjb_registry_get(42)) == lvjb_registry_get(40));

    bb b2; bb_init(&b2);
    bb_reparent(&b2, 42, 41, 0);
    CHECK(bb_apply(&b2, 8) == 0);
    CHECK(lv_obj_get_parent(lvjb_registry_get(42)) == lvjb_registry_get(41));
}

static void test_malformed_batches(void)
{
    /* truncated header */
    uint8_t tiny[4] = {'L', 'J', 'B', '1'};
    CHECK(lvjb_apply_batch(tiny, sizeof tiny) == -1);

    /* bad magic */
    bb b; bb_init(&b);
    bb_apply(&b, 1); /* valid empty */
    b.buf[0] = 'X';
    CHECK(lvjb_apply_batch(b.buf, b.len) == -2);

    /* schema mismatch */
    bb b2; bb_init(&b2);
    bb_apply(&b2, 1);
    b2.buf[4] = 99;
    CHECK(lvjb_apply_batch(b2.buf, b2.len) == -3);

    /* truncated op: CREATE claims 1 op but payload cut */
    bb b3; bb_init(&b3);
    bb_create(&b3, 50, LVJB_PARENT_SCREEN, LVJB_WIDGET_LABEL, 0);
    bb_apply(&b3, 1);
    CHECK(lvjb_apply_batch(b3.buf, b3.len - 3) == -4);

    /* truncated STR payload */
    bb b4; bb_init(&b4);
    bb_create(&b4, 51, LVJB_PARENT_SCREEN, LVJB_WIDGET_LABEL, 0);
    bb_update_hdr(&b4, 51, 1);
    bb_str(&b4, LVJB_PROP_TEXT, "abcdef");
    bb_apply(&b4, 1);
    CHECK(lvjb_apply_batch(b4.buf, b4.len - 2) == -4);

    /* unknown widget type: skipped, batch stays valid, props drained */
    bb b5; bb_init(&b5);
    bb_create(&b5, 52, LVJB_PARENT_SCREEN, 999, 0);
    bb_update_hdr(&b5, 52, 1);
    bb_i32(&b5, LVJB_PROP_X, 5);
    CHECK(bb_apply(&b5, 1) == 0);
    CHECK(lvjb_registry_get(52) == NULL);

    /* unknown prop on known node: ignored, batch succeeds */
    bb b6; bb_init(&b6);
    bb_create(&b6, 53, LVJB_PARENT_SCREEN, LVJB_WIDGET_LABEL, 0);
    bb_update_hdr(&b6, 53, 1);
    bb_i32(&b6, 60000, 1);
    CHECK(bb_apply(&b6, 1) == 0);
}

static void test_render_smoke(void)
{
    /* force a real render pass through the headless display */
    bb b; bb_init(&b);
    bb_create(&b, 60, LVJB_PARENT_SCREEN, LVJB_WIDGET_LABEL, 0);
    bb_update_hdr(&b, 60, 1);
    bb_str(&b, LVJB_PROP_TEXT, "render me");
    CHECK(bb_apply(&b, 20) == 0);
    lv_obj_update_layout(lv_screen_active());
    lv_refr_now(NULL); /* exercises draw pipeline incl. SW renderer */
    CHECK(lvjb_registry_get(60) != NULL);
}

/* lesson 134 regression: ALIGN_TO must commit the popup's position with an explicit
 * lv_obj_update_layout after lv_obj_align_to. Without it obj->coords stay stale and
 * the popup renders at the container origin instead of beside its anchor. */
static void test_align_to_positions_popup_beside_anchor(void)
{
    bb b; bb_init(&b);
    bb_create(&b, 70, LVJB_PARENT_SCREEN, LVJB_WIDGET_OBJ, 0);   /* anchor button */
    bb_update_hdr(&b, 70, 4);
    bb_i32(&b, LVJB_PROP_X, 200);
    bb_i32(&b, LVJB_PROP_Y, 100);
    bb_i32(&b, LVJB_PROP_WIDTH, 80);
    bb_i32(&b, LVJB_PROP_HEIGHT, 30);
    bb_create(&b, 71, LVJB_PARENT_SCREEN, LVJB_WIDGET_OBJ, 0);   /* full-screen scrim */
    bb_update_hdr(&b, 71, 2);
    bb_i32(&b, LVJB_PROP_WIDTH, 320);
    bb_i32(&b, LVJB_PROP_HEIGHT, 240);
    bb_create(&b, 72, 71, LVJB_WIDGET_OBJ, 0);                   /* popup card */
    bb_update_hdr(&b, 72, 3);
    bb_i32(&b, LVJB_PROP_WIDTH, 60);
    bb_i32(&b, LVJB_PROP_HEIGHT, 40);
    uint8_t blob[16];
    uint32_t anchor_id = 70; memcpy(blob, &anchor_id, 4);
    blob[4] = 15;                       /* LV_ALIGN_OUT_BOTTOM_RIGHT */
    blob[5] = 0;                        /* clamp OFF: exercises the unconditional layout commit */
    blob[6] = blob[7] = 0;              /* pad */
    int32_t ofs_x = 0, ofs_y = 4;
    memcpy(blob + 8, &ofs_x, 4);
    memcpy(blob + 12, &ofs_y, 4);
    bb_blob(&b, LVJB_PROP_ALIGN_TO, blob, 16);
    CHECK(bb_apply(&b, 30) == 0);

    lv_obj_t *anchor = lvjb_registry_get(70);
    lv_obj_t *popup = lvjb_registry_get(72);
    CHECK(anchor != NULL && popup != NULL);
    /* No extra screen layout pass: apply_align_to_now must itself commit the popup
     * coords (the fix). Reading stale coords here is exactly the origin bug. */
    lv_area_t ac, pc;
    lv_obj_get_coords(anchor, &ac);
    lv_obj_get_coords(popup, &pc);
    /* popup must sit beside/below the anchor, NOT at the container origin */
    CHECK(pc.x1 > 100);                 /* regression: was ~0 */
    CHECK(pc.y1 > 80);                  /* regression: was ~-8 */
    CHECK(pc.x1 >= ac.x1);              /* aligned into the anchor's right region */
    CHECK(pc.y1 >= ac.y2 - 2);          /* just below the anchor's bottom edge */
}

int main(void)
{
    const lvjb_port *port = lvjb_port_get();
    lvjb_core_init();
    lvjb_port_cfg cfg = { 320, 240, "test" };
    if (port->init(&cfg) != 0) { printf("port init failed\n"); return 2; }

#define RUN(t) do { printf("RUN %s\n", #t); fflush(stdout); t(); } while (0)
    RUN(test_create_and_props);
    RUN(test_slider_value_range);
    RUN(test_generic_states);
    RUN(test_delete_subtree);
    RUN(test_reparent);
    RUN(test_malformed_batches);
    RUN(test_render_smoke);
    RUN(test_align_to_positions_popup_beside_anchor);

    lvjb_core_deinit();
    port->deinit();

    if (g_fail) { printf("%d FAILURES\n", g_fail); return 1; }
    printf("ALL C TESTS PASSED\n");
    return 0;
}