/**
 * @file lvjb_assets.h
 * @brief W4 Plan A: jar-packed assets served through an in-memory LVGL
 *        fs driver (letter 'J'). Java reads its own classpath resources
 *        and registers name->bytes via ASSET_SRC on pseudo node 0;
 *        C owns the bytes and the driver. ZERO C->Java upcalls: all
 *        fs callbacks are pure C memory ops.
 *
 * Usage from Java: node.set(PropId.IMG_SRC, "J:logo") — decoders
 * (lodepng, gif, lottie json, ...) go through the normal fs path.
 */
#ifndef LVJB_ASSETS_H
#define LVJB_ASSETS_H

#include <stdint.h>
#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Register the 'J:' driver (idempotent; call after lv_init). */
int  lvjb_assets_init(void);
/** Drop all assets + unregister driver (core deinit). */
void lvjb_assets_deinit(void);

/** ASSET_SRC blob v1: ver u8 | flags u8 (bit0 = unregister) | pad u16 |
 *  nameLen u16 | name utf8 | dataLen u32 | encoded bytes.
 *  Replace-while-registered is allowed: bytes are swapped under the same
 *  name; open file cursors keep the OLD buffer alive until closed
 *  (refcounted), so mid-decode replacement is safe. */
bool lvjb_assets_src(const uint8_t *blob, uint32_t len);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_ASSETS_H */