/**
 * @file lvjb_batch.h
 * @brief Declarative state-batch contract between Java and C.
 *
 * Java owns state; each frame it serializes dirty nodes into a batch and
 * calls NativeBridge.applyBatch(ByteBuffer). C decodes and applies it to LVGL.
 * This header is the single schema definition; codegen reads it so Java
 * constants and C decoder can never drift.
 */
#ifndef LVJB_BATCH_H
#define LVJB_BATCH_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Bump on ANY layout change; C hard-fails a batch with a stale version. */
#define LVJB_BATCH_SCHEMA_VERSION 1u

/** Batch header (little-endian, 16 bytes). */
typedef struct {
    uint32_t magic;      /* 'L','J','B','1' */
    uint16_t version;    /* LVJB_BATCH_SCHEMA_VERSION */
    uint16_t op_count;
    uint32_t seq;        /* monotonic batch sequence */
    uint32_t reserved;
} lvjb_batch_header;

/** Op codes. */
enum lvjb_op {
    LVJB_OP_CREATE   = 1,  /* id, type, parent_id */
    LVJB_OP_UPDATE   = 2,  /* id, prop_count, (prop_id, value)... */
    LVJB_OP_DELETE   = 3,  /* id */
    LVJB_OP_REPARENT = 4,  /* id, new_parent_id, index */
    LVJB_OP_REORDER  = 5,  /* id, index */
};

/** Root parent id (screen). */
#define LVJB_PARENT_SCREEN 0

#ifdef __cplusplus
}
#endif
#endif /* LVJB_BATCH_H */