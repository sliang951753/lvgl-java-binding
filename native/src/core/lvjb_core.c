/**
 * @file lvjb_core.c
 * @brief Renderer core skeleton: registry + batch applier (M2 fills this in).
 */
#include "lvjb/lvjb_batch.h"
#include "lvjb/lvjb_port.h"
#include <lvgl.h>
#include <string.h>
#include <stdio.h>

/* --- object registry (javaId -> lv_obj_t*), placeholder map for M0 --- */

int lvjb_apply_batch(const void *buf, uint32_t len)
{
    if (len < sizeof(lvjb_batch_header)) return -1;
    lvjb_batch_header h;
    memcpy(&h, buf, sizeof h);
    if (h.magic != 0x31424A4Cu /* 'LJB1' LE */) return -2;
    if (h.version != LVJB_BATCH_SCHEMA_VERSION) {
        fprintf(stderr, "lvjb: batch schema mismatch (%u != %u)\n",
                h.version, LVJB_BATCH_SCHEMA_VERSION);
        return -3;
    }
    /* TODO(M2): decode ops, reconcile registry, apply to LVGL. */
    return 0;
}