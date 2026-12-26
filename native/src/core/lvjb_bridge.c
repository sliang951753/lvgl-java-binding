/**
 * @file lvjb_bridge.c
 * @brief Render-thread loop + batch queue + event ring plumbing.
 *
 * Threading contract (design.md §3): LVGL is ONLY touched on the render
 * thread. Java submits batches; the loop applies them then services LVGL.
 *
 * H1 hardening:
 * - g_running/g_stop_req are C11 atomics (volatile bool gives no ordering
 *   on aarch64).
 * - start() waits for the render thread's core+port init result via a
 *   semaphore handshake — port init failure is now visible to Java.
 * - Batch slots are heap-owned: submit mallocs+copies under the mutex,
 *   the loop detaches the queue under the mutex and applies OUTSIDE it
 *   (a large batch no longer blocks the Java submitter).
 * - BATCH_MAX_LEN raised to 16 MiB (jar assets: TTF/PNG/GIF/Lottie);
 *   BatchWriter.ensure() grows unboundedly, the old 64 KiB cap silently
 *   rejected anything bigger with -1.
 */
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_port.h"

#include <pthread.h>
#include <semaphore.h>
#include <stdatomic.h>
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

/* --- batch queue (bounded slot count, heap-owned payloads) -----------------
 * Slot lifetime: submit allocates under g_q_mutex; the render loop moves
 * the pending span out under the mutex, then applies + frees WITHOUT the
 * mutex. The producer never sees a slot the consumer owns. */

#define BATCH_QUEUE_CAP 16
#define BATCH_MAX_LEN (16u * 1024u * 1024u)

typedef struct {
    uint8_t *data;      /* heap-owned; NULL = empty slot */
    uint32_t len;
    uint32_t cap;       /* allocated capacity (>= len); for pool return */
} batch_slot;

static batch_slot g_queue[BATCH_QUEUE_CAP];
static uint32_t g_q_head, g_q_tail;
static pthread_mutex_t g_q_mutex = PTHREAD_MUTEX_INITIALIZER;

/* --- grow-only batch buffer pool (review r4 / perf item 4) -----------------
 * submit used to malloc+free a fresh copy for EVERY batch; steady-state UI
 * submits same-sized frames forever, churning the allocator. The pool keeps
 * freed buffers and reuses one whose capacity fits; it only grows (a buffer
 * is never shrunk), and discards overflow beyond POOL_CAP. Ownership is
 * unchanged: a buffer lives in exactly one of {pool, queue, consumer} at a
 * time — the queue still transfers ownership under g_q_mutex (H1). Wire
 * bytes are identical (same memcpy); this is purely an allocation change. */
#define POOL_CAP 32
typedef struct { uint8_t *data; uint32_t cap; } pool_buf;
static pool_buf g_pool[POOL_CAP];
static uint32_t g_pool_n;
static pthread_mutex_t g_pool_mutex = PTHREAD_MUTEX_INITIALIZER;
static _Atomic uint32_t g_pool_reuses;   /* diagnostic: acquire hits */

static uint8_t *pool_acquire(uint32_t len, uint32_t *cap_out)
{
    pthread_mutex_lock(&g_pool_mutex);
    for (uint32_t i = 0; i < g_pool_n; i++) {
        if (g_pool[i].cap >= len) {
            pool_buf b = g_pool[i];
            g_pool[i] = g_pool[--g_pool_n];
            pthread_mutex_unlock(&g_pool_mutex);
            atomic_fetch_add(&g_pool_reuses, 1);
            *cap_out = b.cap;
            return b.data;
        }
    }
    pthread_mutex_unlock(&g_pool_mutex);
    uint8_t *d = malloc(len);
    *cap_out = d ? len : 0;
    return d;
}

static void pool_release(uint8_t *data, uint32_t cap)
{
    if (!data) return;
    pthread_mutex_lock(&g_pool_mutex);
    if (g_pool_n < POOL_CAP) {
        g_pool[g_pool_n].data = data;
        g_pool[g_pool_n].cap = cap;
        g_pool_n++;
        pthread_mutex_unlock(&g_pool_mutex);
        return;
    }
    pthread_mutex_unlock(&g_pool_mutex);
    free(data);   /* pool full: discard rather than grow unbounded */
}

static void pool_drain(void)
{
    pthread_mutex_lock(&g_pool_mutex);
    for (uint32_t i = 0; i < g_pool_n; i++) free(g_pool[i].data);
    g_pool_n = 0;
    pthread_mutex_unlock(&g_pool_mutex);
}

/* --- blocking poll wakeup (review r4 / perf item 5) ------------------------
 * The lock-free ring stays the hot path; a condvar lets an idle consumer
 * sleep instead of spinning. emit_event signals only when a consumer is
 * actually waiting (atomic flag), so the producer hot path takes the mutex
 * only when someone is blocked. timedwait bounds the worst case — no lost
 * wakeup can deadlock (the wait loop re-checks emptiness under the mutex). */
static pthread_mutex_t g_ev_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_ev_cond = PTHREAD_COND_INITIALIZER;
static _Atomic bool g_ev_waiting;

/* --- runtime state --------------------------------------------------------- */

static lvjb_event_ring g_ring;
static pthread_t g_thread;
static _Atomic bool g_running;
static _Atomic bool g_stop_req;
static _Atomic uint32_t g_applied;
static int g_width, g_height;
static char g_title[64];

/* init handshake: render thread posts 0 (ok) / -1 (init failed) */
static sem_t g_init_sem;
static _Atomic int g_init_result;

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
    int rc = lvjb_core_init();
    lvjb_port_cfg cfg = { g_width, g_height, g_title };
    if (rc == 0) rc = port->init(&cfg);
    atomic_store(&g_init_result, rc);
    sem_post(&g_init_sem);
    if (rc != 0) { atomic_store(&g_running, false); return NULL; }
    /* Save/restore the tick source: unit tests mix the bridge (wall clock)
     * with manual lv_tick_inc pumps; the callback must not leak past stop. */
    lv_tick_get_cb_t prev_tick = lv_tick_get_cb();
    if (!prev_tick) lv_tick_set_cb(monotonic_ms);

    while (!atomic_load(&g_stop_req)) {
        /* 1) detach the pending span under the mutex: COPY the (data,len)
         * pairs to a stack-local array and clear the slots BEFORE unlocking.
         * Advancing tail inside the lock frees the slots for the producer —
         * reading them after unlock raced a wrap-around producer into
         * UAF/double-free when 16+ batches queued up. */
        batch_slot local[BATCH_QUEUE_CAP];
        uint32_t n = 0;
        pthread_mutex_lock(&g_q_mutex);
        while (g_q_tail != g_q_head) {
            batch_slot *s = &g_queue[g_q_tail % BATCH_QUEUE_CAP];
            local[n++] = *s;
            s->data = NULL; s->len = 0;
            g_q_tail++;
        }
        pthread_mutex_unlock(&g_q_mutex);
        for (uint32_t i = 0; i < n; i++) {
            lvjb_apply_batch(local[i].data, local[i].len);
            pool_release(local[i].data, local[i].cap);
            atomic_fetch_add(&g_applied, 1);
        }
        /* 2) service LVGL (timers, refresh, input) */
        lv_timer_handler();
        sleep_ms(5);
    }

    lvjb_core_deinit();
    port->deinit();
    lv_tick_set_cb(prev_tick);
    atomic_store(&g_running, false);
    return NULL;
}

/* --- public API -------------------------------------------------------------- */

int lvjb_bridge_start(int width, int height, const char *title)
{
    if (atomic_load(&g_running)) return -1;
    g_width = width; g_height = height;
    snprintf(g_title, sizeof g_title, "%s", title ? title : "lvjb");
    lvjb_ring_init(&g_ring);
    pthread_mutex_lock(&g_q_mutex);
    g_q_head = g_q_tail = 0;
    for (int i = 0; i < BATCH_QUEUE_CAP; i++) {
        free(g_queue[i].data);
        g_queue[i].data = NULL; g_queue[i].len = 0; g_queue[i].cap = 0;
    }
    pthread_mutex_unlock(&g_q_mutex);
    pool_drain();
    atomic_store(&g_pool_reuses, 0);
    atomic_store(&g_ev_waiting, false);
    atomic_store(&g_applied, 0);
    atomic_store(&g_stop_req, false);
    if (sem_init(&g_init_sem, 0, 0) != 0) return -1;
    atomic_store(&g_running, true);
    if (pthread_create(&g_thread, NULL, render_main, NULL) != 0) {
        atomic_store(&g_running, false);
        sem_destroy(&g_init_sem);
        return -1;
    }
    /* H1: wait for core+port init — failure must be visible to the caller */
    sem_wait(&g_init_sem);
    sem_destroy(&g_init_sem);
    int rc = atomic_load(&g_init_result);
    if (rc != 0) {
        pthread_join(g_thread, NULL);
        atomic_store(&g_running, false);
        return -1;
    }
    return 0;
}

void lvjb_bridge_stop(void)
{
    if (!atomic_load(&g_running) && !atomic_load(&g_stop_req)) return;
    atomic_store(&g_stop_req, true);
    /* wake a consumer blocked in poll_events_wait so it can observe stop */
    pthread_mutex_lock(&g_ev_mutex);
    pthread_cond_broadcast(&g_ev_cond);
    pthread_mutex_unlock(&g_ev_mutex);
    pthread_join(g_thread, NULL);
    /* drop any undrained batches (heap-owned now) */
    pthread_mutex_lock(&g_q_mutex);
    for (uint32_t i = g_q_tail; i != g_q_head; i++) {
        batch_slot *s = &g_queue[i % BATCH_QUEUE_CAP];
        free(s->data);
        s->data = NULL; s->len = 0; s->cap = 0;
    }
    g_q_tail = g_q_head;
    pthread_mutex_unlock(&g_q_mutex);
    pool_drain();
    atomic_store(&g_stop_req, false);
}

int lvjb_bridge_submit_batch(const void *data, uint32_t len)
{
    if (!atomic_load(&g_running) || !data || len == 0 || len > BATCH_MAX_LEN) return -1;
    uint32_t cap = 0;
    uint8_t *copy = pool_acquire(len, &cap);
    if (!copy) return -1;
    memcpy(copy, data, len);
    pthread_mutex_lock(&g_q_mutex);
    if (g_q_head - g_q_tail == BATCH_QUEUE_CAP) {
        pthread_mutex_unlock(&g_q_mutex);
        pool_release(copy, cap);
        return -1;
    }
    batch_slot *s = &g_queue[g_q_head % BATCH_QUEUE_CAP];
    s->data = copy;
    s->len = len;
    s->cap = cap;
    g_q_head++;
    pthread_mutex_unlock(&g_q_mutex);
    return 0;
}

uint32_t lvjb_bridge_poll_events(uint8_t *dst, uint32_t max)
{
    return lvjb_ring_pop(&g_ring, dst, max);
}

uint32_t lvjb_bridge_poll_events_wait(uint8_t *dst, uint32_t max, uint32_t timeout_ms)
{
    if (max == 0) return 0;
    /* fast path: records already pending — never block */
    if (!lvjb_ring_empty(&g_ring)) return lvjb_ring_pop(&g_ring, dst, max);
    if (timeout_ms == 0) return lvjb_ring_pop(&g_ring, dst, max);

    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    ts.tv_sec += timeout_ms / 1000;
    ts.tv_nsec += (long)(timeout_ms % 1000) * 1000000L;
    if (ts.tv_nsec >= 1000000000L) { ts.tv_sec++; ts.tv_nsec -= 1000000000L; }

    pthread_mutex_lock(&g_ev_mutex);
    atomic_store(&g_ev_waiting, true);
    /* re-check emptiness UNDER the mutex after arming the flag: a push that
     * landed between the fast path and here is observed here (no lost
     * wakeup), and timedwait bounds the worst case even if a signal races. */
    while (lvjb_ring_empty(&g_ring) && atomic_load(&g_running)
           && !atomic_load(&g_stop_req)) {
        if (pthread_cond_timedwait(&g_ev_cond, &g_ev_mutex, &ts) == ETIMEDOUT)
            break;
    }
    atomic_store(&g_ev_waiting, false);
    pthread_mutex_unlock(&g_ev_mutex);
    return lvjb_ring_pop(&g_ring, dst, max);
}

bool lvjb_bridge_emit_event(const lvjb_event_rec *rec, bool coalescible)
{
    bool ok = lvjb_ring_push(&g_ring, rec, coalescible);
    /* wake a blocked poller; the producer hot path takes the mutex only
     * when a consumer is actually waiting (atomic flag gate). */
    if (ok && atomic_load(&g_ev_waiting)) {
        pthread_mutex_lock(&g_ev_mutex);
        pthread_cond_signal(&g_ev_cond);
        pthread_mutex_unlock(&g_ev_mutex);
    }
    return ok;
}

bool lvjb_bridge_running(void) { return atomic_load(&g_running); }
uint32_t lvjb_bridge_batches_applied(void) { return atomic_load(&g_applied); }
uint32_t lvjb_bridge_pool_reuses(void) { return atomic_load(&g_pool_reuses); }