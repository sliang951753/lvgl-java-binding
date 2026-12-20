/**
 * @file lvjb_bridge.c
 * @brief Render-thread loop + batch queue + event ring plumbing.
 *
 * Threading contract (design.md §3): LVGL is ONLY touched on the render
 * thread. Java submits batches; the loop applies them then services LVGL.
 */
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"

#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

/* --- batch queue (bounded, mutex; low-frequency path) ---------------------
 * Slots own a fixed max-size buffer: the consumer never frees a slot the
 * producer might reuse (classic ABA on lock-free-ish reuse avoided by
 * keeping allocation inside the mutex on both sides). */

#define BATCH_QUEUE_CAP 16
#define BATCH_MAX_LEN 65536

typedef struct {
    uint8_t data[BATCH_MAX_LEN];
    uint32_t len;
} batch_slot;

static batch_slot g_queue[BATCH_QUEUE_CAP];
static uint32_t g_q_head, g_q_tail;
static pthread_mutex_t g_q_mutex = PTHREAD_MUTEX_INITIALIZER;

/* --- runtime state --------------------------------------------------------- */

static lvjb_event_ring g_ring;
static pthread_t g_thread;
static volatile bool g_running;      /* written under start/stop only */
static volatile bool g_stop_req;
static uint32_t g_applied;
static int g_width, g_height;
static char g_title[64];

static void sleep_ms(int ms)
{
    struct timespec ts = { ms / 1000, (long)(ms % 1000) * 1000000L };
    nanosleep(&ts, NULL);
}

/* Wall-clock tick source for ports that don't install their own (headless).
 * The SDL port sets SDL_GetTicks inside lv_sdl_window_create; only install
 * ours when nothing is set yet, so SDL keeps its source. Without this the
 * headless render loop never advances LVGL time: timers/anims freeze. */
static uint32_t monotonic_ms(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint32_t)((uint64_t)ts.tv_sec * 1000u + (uint64_t)ts.tv_nsec / 1000000u);
}

/* --- render loop ------------------------------------------------------------ */

static void *render_main(void *arg)
{
    (void)arg;
    const lvjb_port *port = lvjb_port_get();
    lvjb_core_init();
    lvjb_port_cfg cfg = { g_width, g_height, g_title };
    if (port->init(&cfg) != 0) { g_running = false; return NULL; }
    /* Save/restore the tick source: unit tests mix the bridge (wall clock)
     * with manual lv_tick_inc pumps; the callback must not leak past stop. */
    lv_tick_get_cb_t prev_tick = lv_tick_get_cb();
    if (!prev_tick) lv_tick_set_cb(monotonic_ms);

    while (!g_stop_req) {
        /* 1) drain submitted batches (apply INSIDE the mutex: bounded work,
         * keeps slot lifetime trivial; batches are small and infrequent) */
        pthread_mutex_lock(&g_q_mutex);
        while (g_q_tail != g_q_head) {
            batch_slot *s = &g_queue[g_q_tail % BATCH_QUEUE_CAP];
            lvjb_apply_batch(s->data, s->len);
            g_applied++;
            g_q_tail++;
        }
        pthread_mutex_unlock(&g_q_mutex);
        /* 2) service LVGL (timers, refresh, input) */
        lv_timer_handler();
        sleep_ms(5);
    }

    lvjb_core_deinit();
    port->deinit();
    lv_tick_set_cb(prev_tick);
    g_running = false;
    return NULL;
}

/* --- public API -------------------------------------------------------------- */

int lvjb_bridge_start(int width, int height, const char *title)
{
    if (g_running) return -1;
    g_width = width; g_height = height;
    snprintf(g_title, sizeof g_title, "%s", title ? title : "lvjb");
    lvjb_ring_init(&g_ring);
    g_q_head = g_q_tail = 0;
    g_applied = 0;
    g_stop_req = false;
    g_running = true;
    if (pthread_create(&g_thread, NULL, render_main, NULL) != 0) {
        g_running = false;
        return -1;
    }
    return 0;
}

void lvjb_bridge_stop(void)
{
    if (!g_running && !g_stop_req) return;
    g_stop_req = true;
    pthread_join(g_thread, NULL);
    /* drop any undrained batches */
    pthread_mutex_lock(&g_q_mutex);
    g_q_tail = g_q_head;
    pthread_mutex_unlock(&g_q_mutex);
    g_stop_req = false;
}

int lvjb_bridge_submit_batch(const void *data, uint32_t len)
{
    if (!g_running || !data || len == 0 || len > BATCH_MAX_LEN) return -1;
    pthread_mutex_lock(&g_q_mutex);
    if (g_q_head - g_q_tail == BATCH_QUEUE_CAP) {
        pthread_mutex_unlock(&g_q_mutex);
        return -1;
    }
    batch_slot *s = &g_queue[g_q_head % BATCH_QUEUE_CAP];
    memcpy(s->data, data, len);
    s->len = len;
    g_q_head++;
    pthread_mutex_unlock(&g_q_mutex);
    return 0;
}

uint32_t lvjb_bridge_poll_events(uint8_t *dst, uint32_t max)
{
    return lvjb_ring_pop(&g_ring, dst, max);
}

bool lvjb_bridge_emit_event(const lvjb_event_rec *rec, bool coalescible)
{
    return lvjb_ring_push(&g_ring, rec, coalescible);
}

bool lvjb_bridge_running(void) { return g_running; }
uint32_t lvjb_bridge_batches_applied(void) { return g_applied; }