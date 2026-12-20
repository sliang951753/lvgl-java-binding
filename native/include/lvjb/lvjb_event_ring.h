/**
 * @file lvjb_event_ring.h
 * @brief Fixed 32-byte event records, SPSC ring (render thread produces,
 *        Java state thread polls). design-events-and-vector.md §1.
 *
 * Overflow policy: coalescible records (POINTER_MOVE-like, flagged by
 * producer) drop the oldest move; non-coalescible overflow raises a sticky
 * OVERFLOW flag surfaced as a synthetic record.
 */
#ifndef LVJB_EVENT_RING_H
#define LVJB_EVENT_RING_H

#include <stdbool.h>
#include <stdint.h>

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
    uint32_t head;          /* producer writes at head */
    uint32_t tail;          /* consumer reads at tail */
    uint32_t seq_counter;
    bool overflow_sticky;
} lvjb_event_ring;

void lvjb_ring_init(lvjb_event_ring *r);

/** Producer side. coalescible=true allows drop-oldest of same-kind moves. */
bool lvjb_ring_push(lvjb_event_ring *r, const lvjb_event_rec *rec, bool coalescible);

/** Consumer side: copy up to max records into dst (32B each). Returns count. */
uint32_t lvjb_ring_pop(lvjb_event_ring *r, uint8_t *dst, uint32_t max);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_EVENT_RING_H */