/**
 * @file lvjb_bridge.h
 * @brief Thread boundary between Java state thread and native render thread.
 *
 * - Java -> C: batch queue (mutex-protected; batches are rare, small).
 * - C -> Java: SPSC event ring (lock-free hot path).
 * - Render thread owns ALL LVGL calls (loop: drain batches, lv_timer_handler).
 */
#ifndef LVJB_BRIDGE_H
#define LVJB_BRIDGE_H

#include <stdbool.h>
#include <stdint.h>
#include "lvjb/lvjb_event_ring.h"

#ifdef __cplusplus
extern "C" {
#endif

/** Start render thread (init core+port inside it). 0 on success. */
int lvjb_bridge_start(int width, int height, const char *title);

/** Stop render thread and tear down. Blocks until joined. */
void lvjb_bridge_stop(void);

/** Java side: enqueue a copy of one wire batch. 0 ok, -1 full/not running. */
int lvjb_bridge_submit_batch(const void *data, uint32_t len);

/** Java side: pop up to max events (32B records) into dst. Returns count. */
uint32_t lvjb_bridge_poll_events(uint8_t *dst, uint32_t max);

/** Java side: thread-safe UTF-8 text readback for textarea/label nodes.
 *  Copies NUL-terminated text into out (cap >= 1). Returns byte length,
 *  or -1 if not running / node missing / unsupported widget. */
int32_t lvjb_bridge_get_text(uint32_t node_id, char *out, uint32_t cap);

/** Blocking variant (perf item 5): when the ring is empty, sleep up to
 *  timeout_ms for a producer wakeup instead of spinning. Returns immediately
 *  when records are pending or on stop; timeout_ms == 0 is non-blocking.
 *  The JNI pollEvents uses this so an idle state thread costs ~0% CPU. */
uint32_t lvjb_bridge_poll_events_wait(uint8_t *dst, uint32_t max, uint32_t timeout_ms);

/** Render-thread side: emit an event (used by trampolines/tests). */
bool lvjb_bridge_emit_event(const lvjb_event_rec *rec, bool coalescible);

/** True while the render thread runs. */
bool lvjb_bridge_running(void);

/** Test/diagnostic hook: number of batches applied so far. */
uint32_t lvjb_bridge_batches_applied(void);

/** Test/diagnostic hook: batch-buffer pool reuse hits (perf item 4). */
uint32_t lvjb_bridge_pool_reuses(void);
/** Test/diagnostic hooks (review r5): number of pooled buffers and the
 *  largest pooled capacity, to assert the oversized-buf ceiling. */
uint32_t lvjb_bridge_pool_count(void);
uint32_t lvjb_bridge_pool_max_cap(void);

/** Wake any consumer blocked in lvjb_bridge_poll_events_wait (e.g. right after VSync swap). */
void     lvjb_bridge_notify_frame_presented(void);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_BRIDGE_H */