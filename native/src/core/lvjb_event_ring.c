/**
 * @file lvjb_event_ring.c
 * @brief SPSC ring implementation. Single producer (render thread), single
 *        consumer (JNI poll on state thread). head/tail are plain uint32
 *        with wraparound masking; ordering relies on: producer publishes
 *        head AFTER writing the slot, consumer advances tail AFTER copying.
 *        On weakly-ordered aarch64 we use C11 atomics for head/tail.
 */
#include "lvjb/lvjb_event_ring.h"
#include <stdatomic.h>
#include <string.h>

/* wire encoding: explicit LE, matches EventRecord.decode */
static void encode(uint8_t *dst, const lvjb_event_rec *r)
{
    dst[0] = r->record_type & 0xFF; dst[1] = r->record_type >> 8;
    dst[2] = r->event_code & 0xFF;  dst[3] = r->event_code >> 8;
    dst[4] = r->node_id & 0xFF; dst[5] = (r->node_id >> 8) & 0xFF;
    dst[6] = (r->node_id >> 16) & 0xFF; dst[7] = r->node_id >> 24;
    dst[8] = r->seq & 0xFF; dst[9] = (r->seq >> 8) & 0xFF;
    dst[10] = (r->seq >> 16) & 0xFF; dst[11] = r->seq >> 24;
    uint32_t p0 = (uint32_t)r->payload0, p1 = (uint32_t)r->payload1;
    dst[12] = p0 & 0xFF; dst[13] = (p0 >> 8) & 0xFF; dst[14] = (p0 >> 16) & 0xFF; dst[15] = p0 >> 24;
    dst[16] = p1 & 0xFF; dst[17] = (p1 >> 8) & 0xFF; dst[18] = (p1 >> 16) & 0xFF; dst[19] = p1 >> 24;
    uint64_t t = r->timestamp_ms;
    for (int i = 0; i < 8; i++) dst[20 + i] = (t >> (8 * i)) & 0xFF;
    memset(dst + 28, 0, 4);
}

void lvjb_ring_init(lvjb_event_ring *r)
{
    memset(r, 0, sizeof *r);
}

/* atomics overlay on the plain fields (same layout, C11 _Atomic uint32_t
 * is lock-free and layout-compatible on our targets) */
#define HEAD(r) (*(atomic_uint *)&(r)->head)
#define TAIL(r) (*(atomic_uint *)&(r)->tail)

bool lvjb_ring_push(lvjb_event_ring *r, const lvjb_event_rec *rec, bool coalescible)
{
    uint32_t h = atomic_load_explicit(&HEAD(r), memory_order_relaxed);
    uint32_t t = atomic_load_explicit(&TAIL(r), memory_order_acquire);
    if (h - t == LVJB_EVENT_RING_CAP) {
        /* full: drop-oldest only if that slot AND incoming are coalescible */
        uint32_t old_type = r->buf[t & (LVJB_EVENT_RING_CAP - 1)][0];
        if (coalescible && old_type == LVJB_REC_INPUT) {
            atomic_store_explicit(&TAIL(r), t + 1, memory_order_release);
        } else {
            r->overflow_sticky = true;
            return false;
        }
    }
    lvjb_event_rec out = *rec;
    out.seq = ++r->seq_counter;
    encode(r->buf[h & (LVJB_EVENT_RING_CAP - 1)], &out);
    atomic_store_explicit(&HEAD(r), h + 1, memory_order_release);
    return true;
}

uint32_t lvjb_ring_pop(lvjb_event_ring *r, uint8_t *dst, uint32_t max)
{
    uint32_t t = atomic_load_explicit(&TAIL(r), memory_order_relaxed);
    uint32_t h = atomic_load_explicit(&HEAD(r), memory_order_acquire);
    uint32_t n = h - t;
    /* clamp BEFORE the overflow branch: take = n > max-1 ... underflows
     * when n == 0 and max == 1 (take = 0xFFFFFFFF), corrupting the ring. */
    if (n > max) n = max;
    if (r->overflow_sticky && max > 0) {
        /* synthetic OVERFLOW record must arrive FIRST. Emit it as a
         * standalone prefix of this pop WITHOUT touching the ring slots
         * (consumer-owned output only — producer may be writing at head). */
        lvjb_event_rec ov = {0};
        ov.record_type = LVJB_REC_OVERFLOW;
        ov.seq = r->seq_counter + 1; /* informational; real seqs unaffected */
        encode(dst, &ov);
        r->overflow_sticky = false;
        uint32_t take = n > max - 1 ? max - 1 : n;
        for (uint32_t i = 0; i < take; i++)
            memcpy(dst + (size_t)(i + 1) * LVJB_EVENT_SIZE,
                   r->buf[(t + i) & (LVJB_EVENT_RING_CAP - 1)], LVJB_EVENT_SIZE);
        atomic_store_explicit(&TAIL(r), t + take, memory_order_release);
        return take + 1;
    }
    if (n > max) n = max;
    for (uint32_t i = 0; i < n; i++)
        memcpy(dst + (size_t)i * LVJB_EVENT_SIZE,
               r->buf[(t + i) & (LVJB_EVENT_RING_CAP - 1)], LVJB_EVENT_SIZE);
    atomic_store_explicit(&TAIL(r), t + n, memory_order_release);
    return n;
}