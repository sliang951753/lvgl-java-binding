/**
 * @file lvjb_richedit.h
 * @brief B1 (lesson 142): RichEdit — editable rich-text widget extending the
 *        native lv_spangroup via PUBLIC API only (T1 wrap, no LVGL source edits,
 *        no *_private.h). Plan A: Java owns the editor logic; C provides
 *        per-span styled display + (later batches) input surface.
 *
 * B1 scope: SPANS_V2 (per-span text + ARGB color + pixel font size + bold/italic/
 * underline flags) and FONT_FAMILY (FontRegistry name/chain, default "mono").
 * Fonts are acquired through lvjb_fonts_acquire_family (real Maple Mono variants
 * when registered, else base family + FreeType style synthesis).
 */
#ifndef LVJB_RICHEDIT_H
#define LVJB_RICHEDIT_H

#include "lvjb/lvjb_widget.h"

#ifdef __cplusplus
extern "C" {
#endif

/** Widget vtable entry (class_p = &lv_spangroup_class; registered as RICHEDIT=41). */
extern const lvjb_widget_vt lvjb_vt_richedit;

#ifdef __cplusplus
}
#endif
#endif /* LVJB_RICHEDIT_H */