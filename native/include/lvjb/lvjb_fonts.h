/**
 * @file lvjb_fonts.h
 * @brief M4d TTF font subsystem (render thread only).
 *
 * Java registers fonts declaratively: name -> file path, optional aliases,
 * optional fallback chains. The FONT ENGINE IS A PLATFORM DECISION: this
 * port uses LVGL's font manager with the FreeType class; Java never sees
 * the engine, only names/paths/descriptors.
 *
 * Descriptor blobs (VT_BLOB, wire v1, LE, all start u8 version=1):
 *
 * FONT_SRC (prop 32): register/replace a font resource
 *   ver u8 | flags u8 (bit0=remove) | pad u16 |
 *   name_len u16 | name utf8 | path_len u16 | path utf8
 *   (flags=1: name-only unregister, path empty)
 *
 * FONT_ALIAS (prop 33): alias -> existing resource name
 *   ver u8 | flags u8 (bit0=remove) | pad u16 |
 *   alias_len u16 | alias utf8 | target_len u16 | target utf8
 *   (target may itself be an alias; resolution happens at font creation)
 *
 * FONT (prop 34): attach a font to a node's MAIN part text style
 *   ver u8 | style u8 (bit0 ITALIC, bit1 BOLD) | kerning u8 (0 normal,1 none)
 *   | render_mode u8 (0 bitmap; platform may ignore) | size u16 |
 *   name_count u16 | (name_len u16 + name utf8)...   <- ordered fallback chain
 *
 * Names are <= 31 bytes UTF-8 (LV_FONT_MANAGER_NAME_MAX_LEN-1).
 * Fonts are reference-counted by LVGL's font manager; the binding drops
 * its reference when the node is deleted or FONT is re-sent.
 */
#ifndef LVJB_FONTS_H
#define LVJB_FONTS_H

#include <stdint.h>
#include <lvgl.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Create the font manager (call from lvjb_core_init, after lv_init). */
int lvjb_fonts_init(void);

/** Release every held font reference, then delete the manager. */
void lvjb_fonts_deinit(void);

/** FONT_SRC blob: register/replace/unregister a name -> path resource. */
bool lvjb_fonts_src(const uint8_t *blob, uint32_t len);

/** FONT_ALIAS blob: add/remove an alias pointing at a resource name. */
bool lvjb_fonts_alias(const uint8_t *blob, uint32_t len);

/** FONT blob: resolve chain, create font, set as obj MAIN text font.
 * Re-sending replaces (and releases) the previous binding-held font. */
bool lvjb_fonts_apply(lv_obj_t *obj, uint32_t node_id,
                      const uint8_t *blob, uint32_t len);

/** Drop the held font reference for a node (registry remove hook). */
void lvjb_fonts_forget(uint32_t node_id);

/** Test/diagnostics: currently held per-node font references. */
uint32_t lvjb_fonts_used(void);

/** D0: the node's bound manager font (FONT prop), or NULL. Display-list
 * TEXT/TEXT_EXT with the 0x80 font flag resolves through this — one
 * manager font per node, created/replaced only by the FONT prop. */
const lv_font_t *lvjb_fonts_bound(uint32_t node_id);

/** Phase 2: acquire a ref-counted manager font for a comma-separated family
 *  chain (names or aliases) at any pixel size. Release with lvjb_fonts_release. */
lv_font_t *lvjb_fonts_acquire_family(const char *family_csv, uint16_t size, uint8_t style);

/** Release a font acquired via lvjb_fonts_acquire_family (NULL-safe). */
void lvjb_fonts_release(lv_font_t *font);

#ifdef __cplusplus
}
#endif
#endif /* LVJB_FONTS_H */