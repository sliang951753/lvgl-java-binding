/**
 * @file lvjb_event_ring.c
 * @brief SPSC ring implementation. Single producer (render thread), single
 *        consumer (JNI poll on state thread). head/tail are lvjb_atomic_u32
 *        (lvjb_os.h, seq_cst — stronger than the acquire/release needed).
 *        Ordering: producer publishes head AFTER writing the slot (release),
 *        consumer advances tail AFTER copying (release).
 *
 * H1 overflow policy: full ring drops the NEWEST record. The producer
 * NEVER writes tail — drop-oldest from the producer side violates SPSC
 * (two writers on tail => lost/duplicated records). Coalescible drops are
 * silent (a sticky flag records that it happened); non-coalescible drops
 * surface a synthetic OVERFLOW record on the next pop.
 */
#include "lvjb/lvjb_event_ring.h"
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
    memset(r->buf, 0, sizeof r->buf);
    lvjb_atomic_init(&r->head, 0);
    lvjb_atomic_init(&r->tail, 0);
    lvjb_atomic_init(&r->seq_counter, 0);
    lvjb_atomic_init(&r->overflow_sticky, 0);
    lvjb_atomic_init(&r->drop_sticky, 0);
}

bool lvjb_ring_push(lvjb_event_ring *r, const lvjb_event_rec *rec, bool coalescible)
{
    uint32_t h = lvjb_atomic_load(&r->head);
    uint32_t t = lvjb_atomic_load(&r->tail);
    if (h - t == LVJB_EVENT_RING_CAP) {
        /* full: drop the NEWEST (this record). Producer must not advance
         * tail — that field belongs to the consumer (SPSC). */
        if (coalescible) {
            lvjb_atomic_store(&r->drop_sticky, 1);
            return true;   /* coalescible loss is acceptable by contract */
        }
        lvjb_atomic_store(&r->overflow_sticky, 1);
        return false;
    }
    lvjb_event_rec out = *rec;
    out.seq = lvjb_atomic_fetch_add(&r->seq_counter, 1) + 1;
    encode(r->buf[h & (LVJB_EVENT_RING_CAP - 1)], &out);
    lvjb_atomic_store(&r->head, h + 1);
    return true;
}

uint32_t lvjb_ring_pop(lvjb_event_ring *r, uint8_t *dst, uint32_t max)
{
    /* max == 0 cannot carry any record: return WITHOUT exchanging the
     * sticky flags, or an overflow signal would be silently swallowed. */
    if (max == 0) return 0;
    uint32_t t = lvjb_atomic_load(&r->tail);
    uint32_t h = lvjb_atomic_load(&r->head);
    uint32_t n = h - t;
    /* clamp BEFORE the overflow branch: take = n > max-1 ... underflows
     * when n == 0 and max == 1 (take = 0xFFFFFFFF), corrupting the ring. */
    if (n > max) n = max;
    /* exchange: consumer clears, producer may concurrently set — no lost
     * flag (a set racing the exchange re-arms for the NEXT pop). */
    bool overflow = lvjb_atomic_exchange(&r->overflow_sticky, 0) != 0;
    if (overflow && max > 0) {
        /* synthetic OVERFLOW record must arrive FIRST. Emit it as a
         * standalone prefix of this pop WITHOUT touching the ring slots
         * (consumer-owned output only — producer may be writing at head). */
        lvjb_event_rec ov = {0};
        ov.record_type = LVJB_REC_OVERFLOW;
        ov.seq = lvjb_atomic_load(&r->seq_counter) + 1;
        encode(dst, &ov);
        uint32_t take = n > max - 1 ? max - 1 : n;
        for (uint32_t i = 0; i < take; i++)
            memcpy(dst + (size_t)(i + 1) * LVJB_EVENT_SIZE,
                   r->buf[(t + i) & (LVJB_EVENT_RING_CAP - 1)], LVJB_EVENT_SIZE);
        lvjb_atomic_store(&r->tail, t + take);
        return take + 1;
    }
    /* drain the coalescible-drop flag too (diagnostic; no synthetic record:
     * losing intermediate moves is the documented coalescible contract) */
    (void)lvjb_atomic_exchange(&r->drop_sticky, 0);
    for (uint32_t i = 0; i < n; i++)
        memcpy(dst + (size_t)i * LVJB_EVENT_SIZE,
               r->buf[(t + i) & (LVJB_EVENT_RING_CAP - 1)], LVJB_EVENT_SIZE);
    lvjb_atomic_store(&r->tail, t + n);
    return n;
}