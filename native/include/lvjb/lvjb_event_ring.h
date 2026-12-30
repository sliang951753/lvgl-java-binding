/**
 * @file lvjb_event_ring.h
 * @brief Fixed 32-byte event records, SPSC ring (render thread produces,
 *        Java state thread polls). design-events-and-vector.md §1.
 *
 * Overflow policy (H1): full ring drops the NEWEST record. Coalescible
 * records (POINTER_MOVE-like) drop silently with a producer-owned sticky
 * flag; non-coalescible overflow raises a sticky OVERFLOW flag surfaced
 * as a synthetic record. The producer never touches tail (SPSC).
 */
#ifndef LVJB_EVENT_RING_H
#define LVJB_EVENT_RING_H

#include <stdbool.h>
#include <stdint.h>

#include "lvjb/lvjb_os.h"   /* lvjb_atomic_u32 (port-implemented) */

#ifdef __cplusplus
extern "C" {
#endif

#define LVJB_EVENT_SIZE 32
#define LVJB_EVENT_RING_CAP 256   /* power of two */

/* record_type values (mirror EventRecord.java) */
enum lvjb_record_type {
    LVJB_REC_INPUT     = 1,
    LVJB_REC_VALUE     = 2,
    LVJB_REC_GESTURE   = 3,
    LVJB_REC_LIFECYCLE = 4,
    LVJB_REC_OVERFLOW  = 5,
    LVJB_REC_ANIM      = 6,   /* A1': animation lifecycle (append-only) */
    LVJB_REC_SIZE      = 7,   /* D0: layout size feedback (payload = w,h) */
    /* Chart primitives (append-only): data-domain readback, ChartProxy shape */
    LVJB_REC_CHART_POINTS  = 8,  /* CHART_GET_POINTS pull result (see batch.h 150) */
    LVJB_REC_CHART_PRESSED = 9,  /* pressed point: p0 = index (-1 none), p1 = value */
    LVJB_REC_SCROLL        = 10, /* scroll feedback: p0/p1 = scroll_x/y (coalescible) */
    LVJB_REC_FONT_METRICS  = 11, /* B5: FONT_METRICS pull result p0=advance p1=line_height, code=size */
};

/* A1' synthetic anim event codes (binding-level, NOT lv_event_code_t;
 * valid only when record_type == LVJB_REC_ANIM). payload0 = PropId of the
 * animated property (transition) or 0 (timeline). */
enum lvjb_anim_event {
    LVJB_ANIM_EV_READY  = 1,   /* reached the declared target / timeline end */
    LVJB_ANIM_EV_CANCEL = 2,   /* retargeted, policy cleared, or node deleted */
};

typedef struct {
    uint16_t record_type;
    uint16_t event_code;
    uint32_t node_id;
    uint32_t seq;
    int32_t payload0;
    int32_t payload1;
    uint64_t timestamp_ms;
} lvjb_event_rec;   /* 24 bytes padded; wire encoding is explicit, see ring.c */

typedef struct {
    uint8_t buf[LVJB_EVENT_RING_CAP][LVJB_EVENT_SIZE];
    /* H1: real atomics, never plain loads/stores on shared fields.
     * Portable lvjb_atomic_u32 (lvjb_os.h) instead of C11 _Atomic so the
     * core builds on toolchains without <stdatomic.h> (MSVC).
     * SPSC contract: ONLY the producer writes head/seq_counter/drop flags,
     * ONLY the consumer writes tail. Cross-thread fields are all atomic. */
    lvjb_atomic_u32 head;            /* producer-owned */
    lvjb_atomic_u32 tail;            /* consumer-owned */
    lvjb_atomic_u32 seq_counter;     /* producer-owned; consumer reads (info) */
    lvjb_atomic_u32 overflow_sticky; /* 0/1: producer sets, consumer exchanges out */
    lvjb_atomic_u32 drop_sticky;     /* 0/1: producer sets (coalescible drop-newest) */
} lvjb_event_ring;

void lvjb_ring_init(lvjb_event_ring *r);

/** Producer side. Full ring: coalescible records are DROPPED (newest) with
 *  a sticky drop flag; non-coalescible pushes fail with sticky OVERFLOW.
 *  The producer NEVER advances tail (drop-oldest would break SPSC). */
bool lvjb_ring_push(lvjb_event_ring *r, const lvjb_event_rec *rec, bool coalescible);

/** Consumer side: copy up to max records into dst (32B each). Returns count. */
uint32_t lvjb_ring_pop(lvjb_event_ring *r, uint8_t *dst, uint32_t max);

/** True when no records are pending (head == tail). Used by the blocking
 *  poll fast path; acquire on head pairs with the producer's release. */
static inline bool lvjb_ring_empty(const lvjb_event_ring *r)
{
    uint32_t t = lvjb_atomic_load(&r->tail);
    uint32_t h = lvjb_atomic_load(&r->head);
    return h == t;
}

#ifdef __cplusplus
}
#endif
#endif /* LVJB_EVENT_RING_H */