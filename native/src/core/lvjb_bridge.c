/**
 * @file lvjb_bridge.c
 * @brief Render-thread loop + batch queue + event ring plumbing.
 *
 * Threading contract (design.md §3): LVGL is ONLY touched on the render
 * thread. Java submits batches; the loop applies them then services LVGL.
 *
 * H1 hardening:
 * - g_running/g_stop_req are atomics (volatile bool gives no ordering
 *   on aarch64).
 * - start() waits for the render thread's core+port init result via a
 *   semaphore handshake — port init failure is now visible to Java.
 * - Batch slots are heap-owned: submit mallocs+copies under the mutex,
 *   the loop detaches the queue under the mutex and applies OUTSIDE it
 *   (a large batch no longer blocks the Java submitter).
 * - BATCH_MAX_LEN raised to 16 MiB (jar assets: TTF/PNG/GIF/Lottie);
 *   BatchWriter.ensure() grows unboundedly, the old 64 KiB cap silently
 *   rejected anything bigger with -1.
 *
 * Portability: this file is platform independent. Threads, the queue
 * mutex, the init semaphore, sleep, the fallback tick and the atomics all
 * come from lvjb_os.h (implemented per OS in native/src/port/os/).
 *
 * LVGL locking: every LVGL access made here (batch apply, core deinit) is
 * wrapped in lv_lock()/lv_unlock(). With LV_USE_OS == LV_OS_NONE those are
 * no-ops; ports whose LVGL driver touches LVGL from its own thread (the
 * Win32 window/message thread, LV_OS_WINDOWS) rely on it. lv_timer_handler
 * takes the same lock internally.
 */
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_os.h"
#include "lvjb/lvjb_port.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* --- batch queue (bounded slot count, heap-owned payloads) -----------------
 * Slot lifetime: submit allocates under g_q_mutex; the render loop moves
 * the pending span out under the mutex, then applies + frees WITHOUT the
 * mutex. The producer never sees a slot the consumer owns. */

#define BATCH_QUEUE_CAP 16
#define BATCH_MAX_LEN (16u * 1024u * 1024u)

typedef struct {
    uint8_t *data;      /* heap-owned; NULL = empty slot */
    uint32_t len;
} batch_slot;

static batch_slot g_queue[BATCH_QUEUE_CAP];
static uint32_t g_q_head, g_q_tail;
/* created once by the first lvjb_bridge_start() and kept for the process
 * lifetime (submit/stop only lock it after start has run) */
static lvjb_mutex *g_q_mutex;

/* --- runtime state --------------------------------------------------------- */

static lvjb_event_ring g_ring;
static lvjb_thread *g_thread;
static lvjb_atomic_u32 g_running;    /* bool */
static lvjb_atomic_u32 g_stop_req;   /* bool */
static lvjb_atomic_u32 g_applied;
static int g_width, g_height;
static char g_title[64];

/* init handshake: render thread posts 0 (ok) / -1 (init failed) */
static lvjb_sem *g_init_sem;
static lvjb_atomic_u32 g_init_result;   /* int stored as u32 */

/* Wall-clock tick source for ports that don't install their own (headless).
 * The SDL/Win32 ports install theirs while creating the window; only
 * install ours when nothing is set yet, so the driver keeps its source.
 * Without this the headless render loop never advances LVGL time:
 * timers/anims freeze. (lvjb_os_tick_ms matches lv_tick_get_cb_t.) */

/* --- render loop ------------------------------------------------------------ */

static void render_main(void *arg)
{
    (void)arg;
    const lvjb_port *port = lvjb_port_get();
    int rc = lvjb_core_init();
    lvjb_port_cfg cfg = { g_width, g_height, g_title };
    if (rc == 0) rc = port->init(&cfg);
    lvjb_atomic_store(&g_init_result, (uint32_t)rc);
    lvjb_sem_post(g_init_sem);
    if (rc != 0) { lvjb_atomic_store(&g_running, 0); return; }
    /* Save/restore the tick source: unit tests mix the bridge (wall clock)
     * with manual lv_tick_inc pumps; the callback must not leak past stop. */
    lv_tick_get_cb_t prev_tick = lv_tick_get_cb();
    if (!prev_tick) lv_tick_set_cb(lvjb_os_tick_ms);

    while (!lvjb_atomic_load(&g_stop_req)) {
        /* 1) detach the pending span under the mutex: COPY the (data,len)
         * pairs to a stack-local array and clear the slots BEFORE unlocking.
         * Advancing tail inside the lock frees the slots for the producer —
         * reading them after unlock raced a wrap-around producer into
         * UAF/double-free when 16+ batches queued up. */
        batch_slot local[BATCH_QUEUE_CAP];
        uint32_t n = 0;
        lvjb_mutex_lock(g_q_mutex);
        while (g_q_tail != g_q_head) {
            batch_slot *s = &g_queue[g_q_tail % BATCH_QUEUE_CAP];
            local[n++] = *s;
            s->data = NULL; s->len = 0;
            g_q_tail++;
        }
        lvjb_mutex_unlock(g_q_mutex);
        if (n) {
            lv_lock();
            for (uint32_t i = 0; i < n; i++) {
                lvjb_apply_batch(local[i].data, local[i].len);
                free(local[i].data);
                lvjb_atomic_fetch_add(&g_applied, 1);
            }
            lv_unlock();
        }
        /* 2) service LVGL (timers, refresh, input) */
        lv_timer_handler();
        lvjb_os_sleep_ms(5);
    }

    lv_lock();
    lvjb_core_deinit();
    lv_unlock();
    port->deinit();
    lv_tick_set_cb(prev_tick);
    lvjb_atomic_store(&g_running, 0);
}

/* --- public API -------------------------------------------------------------- */

int lvjb_bridge_start(int width, int height, const char *title)
{
    if (lvjb_atomic_load(&g_running)) return -1;
    if (!g_q_mutex && !(g_q_mutex = lvjb_mutex_create())) return -1;
    g_width = width; g_height = height;
    snprintf(g_title, sizeof g_title, "%s", title ? title : "lvjb");
    lvjb_ring_init(&g_ring);
    lvjb_mutex_lock(g_q_mutex);
    g_q_head = g_q_tail = 0;
    for (int i = 0; i < BATCH_QUEUE_CAP; i++) {
        free(g_queue[i].data);
        g_queue[i].data = NULL; g_queue[i].len = 0;
    }
    lvjb_mutex_unlock(g_q_mutex);
    lvjb_atomic_store(&g_applied, 0);
    lvjb_atomic_store(&g_stop_req, 0);
    if (!(g_init_sem = lvjb_sem_create(0))) return -1;
    lvjb_atomic_store(&g_running, 1);
    if (lvjb_thread_create(&g_thread, render_main, NULL) != 0) {
        lvjb_atomic_store(&g_running, 0);
        lvjb_sem_destroy(g_init_sem); g_init_sem = NULL;
        return -1;
    }
    /* H1: wait for core+port init — failure must be visible to the caller */
    lvjb_sem_wait(g_init_sem);
    lvjb_sem_destroy(g_init_sem); g_init_sem = NULL;
    int rc = (int)lvjb_atomic_load(&g_init_result);
    if (rc != 0) {
        lvjb_thread_join(g_thread); g_thread = NULL;
        lvjb_atomic_store(&g_running, 0);
        return -1;
    }
    return 0;
}

void lvjb_bridge_stop(void)
{
    if (!lvjb_atomic_load(&g_running) && !lvjb_atomic_load(&g_stop_req)) return;
    lvjb_atomic_store(&g_stop_req, 1);
    lvjb_thread_join(g_thread); g_thread = NULL;
    /* drop any undrained batches (heap-owned now) */
    lvjb_mutex_lock(g_q_mutex);
    for (uint32_t i = g_q_tail; i != g_q_head; i++) {
        batch_slot *s = &g_queue[i % BATCH_QUEUE_CAP];
        free(s->data);
        s->data = NULL; s->len = 0;
    }
    g_q_tail = g_q_head;
    lvjb_mutex_unlock(g_q_mutex);
    lvjb_atomic_store(&g_stop_req, 0);
}

int lvjb_bridge_submit_batch(const void *data, uint32_t len)
{
    if (!lvjb_atomic_load(&g_running) || !data || len == 0 || len > BATCH_MAX_LEN) return -1;
    uint8_t *copy = malloc(len);
    if (!copy) return -1;
    memcpy(copy, data, len);
    lvjb_mutex_lock(g_q_mutex);
    if (g_q_head - g_q_tail == BATCH_QUEUE_CAP) {
        lvjb_mutex_unlock(g_q_mutex);
        free(copy);
        return -1;
    }
    batch_slot *s = &g_queue[g_q_head % BATCH_QUEUE_CAP];
    s->data = copy;
    s->len = len;
    g_q_head++;
    lvjb_mutex_unlock(g_q_mutex);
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

bool lvjb_bridge_running(void) { return lvjb_atomic_load(&g_running) != 0; }
uint32_t lvjb_bridge_batches_applied(void) { return lvjb_atomic_load(&g_applied); }