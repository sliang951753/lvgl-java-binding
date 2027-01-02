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
 * - Batch slots are heap-owned: submit acquires+copies under the mutex,
 *   the loop detaches the queue under the mutex and applies OUTSIDE it
 *   (a large batch no longer blocks the Java submitter).
 * - BATCH_MAX_LEN raised to 16 MiB (jar assets: TTF/PNG/GIF/Lottie);
 *   BatchWriter.ensure() grows unboundedly, the old 64 KiB cap silently
 *   rejected anything bigger with -1.
 *
 * Portability: this file is platform independent. Threads, mutexes, the
 * event condvar, the init semaphore, sleep, the fallback tick and the
 * atomics all come from lvjb_os.h (implemented per OS in native/src/port/os/).
 *
 * LVGL locking: every LVGL access made here (batch apply, core deinit) is
 * wrapped in lv_lock()/lv_unlock(). With LV_USE_OS == LV_OS_NONE those are
 * no-ops; ports whose LVGL driver touches LVGL from its own thread (the
 * Win32 window/message thread, LV_OS_WINDOWS) rely on it. lv_timer_handler
 * takes the same lock internally.
 */
#include "lvjb/lvjb_bridge.h"
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_focus.h"
#include "lvjb/lvjb_core.h"
#include "lvjb/lvjb_os.h"
#include "lvjb/lvjb_port.h"
#include "lvjb/lvjb_registry.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

/* --- batch queue (bounded slot count, heap-owned payloads) -----------------
 * Slot lifetime: submit acquires under g_pool_mutex and enqueues under
 * g_q_mutex; the render loop moves the pending span out under the mutex,
 * then applies + returns to the pool WITHOUT the mutex. The producer never
 * sees a slot the consumer owns. */

#define BATCH_QUEUE_CAP 16
#define BATCH_MAX_LEN (16u * 1024u * 1024u)

typedef struct {
    uint8_t *data;      /* heap-owned; NULL = empty slot */
    uint32_t len;
    uint32_t cap;       /* allocated capacity (>= len); for pool return */
} batch_slot;

static batch_slot g_queue[BATCH_QUEUE_CAP];
static uint32_t g_q_head, g_q_tail;
/* created once by the first lvjb_bridge_start() and kept for the process
 * lifetime (submit/stop/poll only lock them after start has run) */
static lvjb_mutex *g_q_mutex;

/* --- grow-only batch buffer pool (review r4 / perf item 4) -----------------
 * submit used to malloc+free a fresh copy for EVERY batch; steady-state UI
 * submits same-sized frames forever, churning the allocator. The pool keeps
 * freed buffers and reuses one whose capacity fits; it only grows (a buffer
 * is never shrunk), and discards overflow beyond POOL_CAP. Ownership is
 * unchanged: a buffer lives in exactly one of {pool, queue, consumer} at a
 * time — the queue still transfers ownership under g_q_mutex (H1). Wire
 * bytes are identical (same memcpy); this is purely an allocation change. */
#define POOL_CAP 32
/* review r5: a single pooled buffer above this byte ceiling is returned to
 * the OS on release instead of lingering forever (a one-off 200 KiB asset
 * batch must not pin a huge block for the life of the process). */
#define POOL_MAX_BUF (64 * 1024)
typedef struct { uint8_t *data; uint32_t cap; } pool_buf;
static pool_buf g_pool[POOL_CAP];
static uint32_t g_pool_n;
static lvjb_mutex *g_pool_mutex;
static lvjb_atomic_u32 g_pool_reuses;   /* diagnostic: acquire hits */

static uint8_t *pool_acquire(uint32_t len, uint32_t *cap_out)
{
    lvjb_mutex_lock(g_pool_mutex);
    /* review r5: best-fit within a 4x size band. First-fit let a few-dozen-
     * byte frame grab (and keep) the largest pooled block; pick the SMALLEST
     * buffer that fits, and refuse one more than 4x the request so tiny
     * frames never squat on a big block (malloc a right-sized one instead). */
    uint32_t max_fit = (len > 0xFFFFFFFFu / 4) ? 0xFFFFFFFFu : len * 4;
    uint32_t best = 0xFFFFFFFFu;
    int bi = -1;
    for (uint32_t i = 0; i < g_pool_n; i++) {
        uint32_t c = g_pool[i].cap;
        if (c >= len && c <= max_fit && c < best) { best = c; bi = (int)i; }
    }
    if (bi >= 0) {
        pool_buf b = g_pool[bi];
        g_pool[bi] = g_pool[--g_pool_n];
        lvjb_mutex_unlock(g_pool_mutex);
        lvjb_atomic_fetch_add(&g_pool_reuses, 1);
        *cap_out = b.cap;
        return b.data;
    }
    lvjb_mutex_unlock(g_pool_mutex);
    uint8_t *d = malloc(len);
    *cap_out = d ? len : 0;
    return d;
}

static void pool_release(uint8_t *data, uint32_t cap)
{
    if (!data) return;
    if (cap > POOL_MAX_BUF) { free(data); return; }  /* oversized: back to OS */
    lvjb_mutex_lock(g_pool_mutex);
    if (g_pool_n < POOL_CAP) {
        g_pool[g_pool_n].data = data;
        g_pool[g_pool_n].cap = cap;
        g_pool_n++;
        lvjb_mutex_unlock(g_pool_mutex);
        return;
    }
    lvjb_mutex_unlock(g_pool_mutex);
    free(data);   /* pool full: discard rather than grow unbounded */
}

static void pool_drain(void)
{
    lvjb_mutex_lock(g_pool_mutex);
    for (uint32_t i = 0; i < g_pool_n; i++) free(g_pool[i].data);
    g_pool_n = 0;
    lvjb_mutex_unlock(g_pool_mutex);
}

/* --- blocking poll wakeup (review r4 / perf item 5) ------------------------
 * The lock-free ring stays the hot path; a condvar lets an idle consumer
 * sleep instead of spinning. emit_event signals only when a consumer is
 * actually waiting (atomic flag), so the producer hot path takes the mutex
 * only when someone is blocked. timedwait bounds the worst case — no lost
 * wakeup can deadlock (the wait loop re-checks emptiness under the mutex). */
static lvjb_mutex *g_ev_mutex;
static lvjb_cond *g_ev_cond;
static lvjb_atomic_u32 g_ev_waiting;
static lvjb_atomic_u32 g_frame_seq;   /* bool */

/* --- runtime state --------------------------------------------------------- */

static lvjb_event_ring g_ring;
static lvjb_thread *g_thread;
static lvjb_atomic_u32 g_running;      /* bool */
static lvjb_atomic_u32 g_stop_req;     /* bool */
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

/* --- display resize notification (platform-independent) -------------------- */

static void on_disp_resized(lv_event_t *e)
{
    lv_display_t *disp = (lv_display_t *)lv_event_get_target(e);
    if (!disp) return;
    int32_t w = lv_display_get_horizontal_resolution(disp);
    int32_t h = lv_display_get_vertical_resolution(disp);
    if (w <= 0 || h <= 0) return;
    lvjb_event_rec rec;
    memset(&rec, 0, sizeof rec);
    rec.record_type = LVJB_REC_SIZE;
    rec.event_code = (uint16_t)LV_EVENT_SIZE_CHANGED;
    rec.node_id = LVJB_PARENT_SCREEN;   /* 0 = screen/viewport resize */
    rec.payload0 = w;
    rec.payload1 = h;
    rec.timestamp_ms = lv_tick_get();
    lvjb_bridge_emit_event(&rec, true); /* coalescible while dragging edge */
}

/* --- render loop ------------------------------------------------------------ */

static void render_main(void *arg)
{
    (void)arg;
    const lvjb_port *port = lvjb_port_get();
    int rc = lvjb_core_init();
    lvjb_port_cfg cfg = { g_width, g_height, g_title };
    if (rc == 0) rc = port->init(&cfg);
    if (rc == 0) {
        lv_lock();
        lv_display_t *disp = lv_display_get_default();
        if (disp) lv_display_add_event_cb(disp, on_disp_resized, LV_EVENT_RESOLUTION_CHANGED, NULL);
        lv_unlock();
    }
    lvjb_atomic_store(&g_init_result, (uint32_t)rc);
    lvjb_sem_post(g_init_sem);
    if (rc != 0) { lvjb_atomic_store(&g_running, 0); return; }
    /* Save/restore the tick source: unit tests mix the bridge (wall clock)
     * with manual lv_tick_inc pumps; the callback must not leak past stop. */
    lv_tick_get_cb_t prev_tick = lv_tick_get_cb();
    if (!prev_tick) lv_tick_set_cb(lvjb_os_tick_ms);

    /* Benchmark hooks (env-triggered, inert when unset):
     *  LVJB_PERF=<N>   log average lv_timer_handler time every N frames.
     *  LVJB_DUMP=<N>   dump the composed frame to LVJB_DUMP_PATH at frame N. */
    const char *perf_env = getenv("LVJB_PERF");
    const char *dump_env = getenv("LVJB_DUMP");
    const char *dump_path = getenv("LVJB_DUMP_PATH");
    int perf_interval = perf_env ? atoi(perf_env) : 0;
    int dump_frame = dump_env ? atoi(dump_env) : 0;
    uint64_t perf_acc_ns = 0; int perf_count = 0; int frame_no = 0;
    uint64_t perf_win_wall0 = perf_interval ? lvjb_os_now_ns() : 0;
    uint64_t perf_win_cpu0  = perf_interval ? lvjb_os_cpu_ns() : 0;

    /* LVJB_FPS=<N>: use LVGL's own sysmon FPS measurement (real refresh rate on
     * the actual display port, e.g. Termux:GUI zero-copy), dumped every N frames. */
    const char *fps_env = getenv("LVJB_FPS");
    int fps_interval = fps_env ? atoi(fps_env) : 0;
    int fps_count = 0;
#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
    if (fps_interval) { lv_lock(); lv_sysmon_show_performance(NULL); lv_unlock(); }
#endif

    while (!lvjb_atomic_load(&g_stop_req)) {
        /* 1) detach the pending span under the mutex: COPY the (data,len,cap)
         * tuples to a stack-local array and clear the slots BEFORE unlocking.
         * Advancing tail inside the lock frees the slots for the producer —
         * reading them after unlock raced a wrap-around producer into
         * UAF/double-free when 16+ batches queued up. */
        batch_slot local[BATCH_QUEUE_CAP];
        uint32_t n = 0;
        lvjb_mutex_lock(g_q_mutex);
        while (g_q_tail != g_q_head) {
            batch_slot *s = &g_queue[g_q_tail % BATCH_QUEUE_CAP];
            local[n++] = *s;
            s->data = NULL; s->len = 0; s->cap = 0;
            g_q_tail++;
        }
        lvjb_mutex_unlock(g_q_mutex);
        if (n) {
            lv_lock();
            for (uint32_t i = 0; i < n; i++) {
                lvjb_apply_batch(local[i].data, local[i].len);
                pool_release(local[i].data, local[i].cap);
                lvjb_atomic_fetch_add(&g_applied, 1);
            }
            lv_unlock();
        }
        /* 2) service LVGL (timers, refresh, input) */
        if (perf_interval || dump_frame || fps_interval) {
            uint64_t t0 = lvjb_os_now_ns();
            lv_timer_handler();
            uint64_t ns = lvjb_os_now_ns() - t0;
            frame_no++;
            if (perf_interval) {
                perf_acc_ns += ns; perf_count++;
                if (perf_count >= perf_interval) {
                    uint64_t wall_now = lvjb_os_now_ns();
                    uint64_t cpu_now  = lvjb_os_cpu_ns();
                    double win_s   = (wall_now > perf_win_wall0) ? (double)(wall_now - perf_win_wall0) / 1e9 : 0.0;
                    double cpu_ms  = (cpu_now >= perf_win_cpu0)  ? (double)(cpu_now - perf_win_cpu0) / 1e6 : 0.0;
                    double fps     = (win_s > 1e-6) ? ((double)perf_count / win_s) : 0.0;
                    double cpu_pct = (win_s > 1e-6) ? (100.0 * (cpu_ms / 1000.0) / win_s) : 0.0;
                    fprintf(stderr, "PERF avg=%.3f ms/frame cpu=%.3f ms/frame fps=%.1f cpu%%=%.1f%% over %d frames\n",
                            (double)perf_acc_ns / 1e6 / perf_count,
                            cpu_ms / perf_count, fps, cpu_pct, perf_count);
                    perf_acc_ns = 0; perf_count = 0;
                    perf_win_wall0 = wall_now;
                    perf_win_cpu0  = cpu_now;
                }
            }
#if defined(LV_USE_PERF_MONITOR) && LV_USE_PERF_MONITOR
            if (fps_interval) {
                fps_count++;
                if (fps_count >= fps_interval) {
                    lv_lock(); lv_sysmon_performance_dump(NULL); lv_unlock();
                    fps_count = 0;
                }
            }
#endif
            if (dump_frame && frame_no == dump_frame && dump_path) {
                lv_lock();
                int dr = lvjb_port_headless_dump_ppm(dump_path);
                lv_unlock();
                fprintf(stderr, "DUMP frame %d -> %s (%s)\n", frame_no, dump_path,
                        dr == 0 ? "ok" : "fail");
            }
        } else {
            lv_timer_handler();
        }
        /* Wake pollEvents on EVERY backend (SW win32/sdl, headless, GL) once a
         * submitted batch has been rendered, so HostPump.runLoop(targetFps) can
         * pace cleanly to 60/120 FPS without waiting out the idle poll timeout. */
        if (n) lvjb_bridge_notify_frame_presented();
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
    if (!g_pool_mutex && !(g_pool_mutex = lvjb_mutex_create())) return -1;
    if (!g_ev_mutex && !(g_ev_mutex = lvjb_mutex_create())) return -1;
    if (!g_ev_cond && !(g_ev_cond = lvjb_cond_create())) return -1;
    g_width = width; g_height = height;
    snprintf(g_title, sizeof g_title, "%s", title ? title : "lvjb");
    lvjb_ring_init(&g_ring);
    lvjb_mutex_lock(g_q_mutex);
    g_q_head = g_q_tail = 0;
    for (int i = 0; i < BATCH_QUEUE_CAP; i++) {
        free(g_queue[i].data);
        g_queue[i].data = NULL; g_queue[i].len = 0; g_queue[i].cap = 0;
    }
    lvjb_mutex_unlock(g_q_mutex);
    pool_drain();
    lvjb_atomic_store(&g_pool_reuses, 0);
    lvjb_atomic_store(&g_ev_waiting, 0);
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
    /* wake a consumer blocked in poll_events_wait so it can observe stop */
    if (g_ev_mutex && g_ev_cond) {
        lvjb_mutex_lock(g_ev_mutex);
        lvjb_cond_broadcast(g_ev_cond);
        lvjb_mutex_unlock(g_ev_mutex);
    }
    lvjb_thread_join(g_thread); g_thread = NULL;
    /* drop any undrained batches (heap-owned now) */
    lvjb_mutex_lock(g_q_mutex);
    for (uint32_t i = g_q_tail; i != g_q_head; i++) {
        batch_slot *s = &g_queue[i % BATCH_QUEUE_CAP];
        free(s->data);
        s->data = NULL; s->len = 0; s->cap = 0;
    }
    g_q_tail = g_q_head;
    lvjb_mutex_unlock(g_q_mutex);
    pool_drain();
    lvjb_focus_reset();   /* Phase 3: recycle groups + unbind indevs */
    lvjb_atomic_store(&g_stop_req, 0);
}

int lvjb_bridge_submit_batch(const void *data, uint32_t len)
{
    if (!lvjb_atomic_load(&g_running) || !data || len == 0 || len > BATCH_MAX_LEN) return -1;
    uint32_t cap = 0;
    uint8_t *copy = pool_acquire(len, &cap);
    if (!copy) return -1;
    memcpy(copy, data, len);
    lvjb_mutex_lock(g_q_mutex);
    if (g_q_head - g_q_tail == BATCH_QUEUE_CAP) {
        lvjb_mutex_unlock(g_q_mutex);
        pool_release(copy, cap);
        return -1;
    }
    batch_slot *s = &g_queue[g_q_head % BATCH_QUEUE_CAP];
    s->data = copy;
    s->len = len;
    s->cap = cap;
    g_q_head++;
    lvjb_mutex_unlock(g_q_mutex);
    return 0;
}

uint32_t lvjb_bridge_poll_events(uint8_t *dst, uint32_t max)
{
    return lvjb_ring_pop(&g_ring, dst, max);
}

int32_t lvjb_bridge_get_text(uint32_t node_id, char *out, uint32_t cap)
{
    if (!out || cap == 0) return -1;
    out[0] = '\0';
    if (!lvjb_atomic_load(&g_running)) return -1;
    int32_t res = -1;
    lv_lock();
    lv_obj_t *obj = lvjb_registry_get(node_id);
    if (obj) {
        const char *txt = NULL;
        if (lv_obj_has_class(obj, &lv_textarea_class))
            txt = lv_textarea_get_text(obj);
        else if (lv_obj_has_class(obj, &lv_label_class))
            txt = lv_label_get_text(obj);
        if (txt) {
            size_t len = strlen(txt);
            if (len >= cap) len = cap - 1;
            memcpy(out, txt, len);
            out[len] = '\0';
            res = (int32_t)len;
        }
    }
    lv_unlock();
    return res;
}

uint32_t lvjb_bridge_poll_events_wait(uint8_t *dst, uint32_t max, uint32_t timeout_ms)
{
    if (max == 0) return 0;
    /* fast path: records already pending — never block */
    if (!lvjb_ring_empty(&g_ring)) return lvjb_ring_pop(&g_ring, dst, max);
    if (timeout_ms == 0 || !g_ev_mutex || !g_ev_cond)
        return lvjb_ring_pop(&g_ring, dst, max);

    uint32_t start_ms = lvjb_os_tick_ms();
    uint32_t start_seq = lvjb_atomic_load(&g_frame_seq);
    lvjb_mutex_lock(g_ev_mutex);
    lvjb_atomic_store(&g_ev_waiting, 1);
    /* re-check emptiness UNDER the mutex after arming the flag: a push that
     * landed between the fast path and here is observed here (no lost
     * wakeup), and timedwait bounds the worst case even if a signal races. */
    while (lvjb_ring_empty(&g_ring) && lvjb_atomic_load(&g_running)
           && !lvjb_atomic_load(&g_stop_req)
           && lvjb_atomic_load(&g_frame_seq) == start_seq) {
        uint32_t elapsed = lvjb_os_tick_ms() - start_ms;
        if (elapsed >= timeout_ms) break;
        if (!lvjb_cond_timedwait(g_ev_cond, g_ev_mutex, timeout_ms - elapsed))
            break;
    }
    lvjb_atomic_store(&g_ev_waiting, 0);
    lvjb_mutex_unlock(g_ev_mutex);
    return lvjb_ring_pop(&g_ring, dst, max);
}

void lvjb_bridge_notify_frame_presented(void)
{
    lvjb_atomic_fetch_add(&g_frame_seq, 1);
    if (lvjb_atomic_load(&g_ev_waiting) && g_ev_mutex && g_ev_cond) {
        lvjb_mutex_lock(g_ev_mutex);
        lvjb_cond_broadcast(g_ev_cond);
        lvjb_mutex_unlock(g_ev_mutex);
    }
}

bool lvjb_bridge_emit_event(const lvjb_event_rec *rec, bool coalescible)
{
    bool ok = lvjb_ring_push(&g_ring, rec, coalescible);
    /* wake a blocked poller; the producer hot path takes the mutex only
     * when a consumer is actually waiting (atomic flag gate). */
    if (ok && lvjb_atomic_load(&g_ev_waiting) && g_ev_mutex && g_ev_cond) {
        lvjb_mutex_lock(g_ev_mutex);
        lvjb_cond_signal(g_ev_cond);
        lvjb_mutex_unlock(g_ev_mutex);
    }
    return ok;
}

bool lvjb_bridge_running(void) { return lvjb_atomic_load(&g_running) != 0; }
uint32_t lvjb_bridge_batches_applied(void) { return lvjb_atomic_load(&g_applied); }
uint32_t lvjb_bridge_pool_reuses(void) { return lvjb_atomic_load(&g_pool_reuses); }
uint32_t lvjb_bridge_pool_count(void)
{
    lvjb_mutex_lock(g_pool_mutex);
    uint32_t n = g_pool_n;
    lvjb_mutex_unlock(g_pool_mutex);
    return n;
}
uint32_t lvjb_bridge_pool_max_cap(void)
{
    lvjb_mutex_lock(g_pool_mutex);
    uint32_t m = 0;
    for (uint32_t i = 0; i < g_pool_n; i++)
        if (g_pool[i].cap > m) m = g_pool[i].cap;
    lvjb_mutex_unlock(g_pool_mutex);
    return m;
}
