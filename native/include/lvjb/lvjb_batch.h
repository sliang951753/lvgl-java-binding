/**
 * @file lvjb_batch.h
 * @brief Declarative state-batch contract between Java and C (wire v1).
 *
 * Java owns state; each frame it serializes dirty nodes into a batch and
 * calls NativeBridge.applyBatch(ByteBuffer). C decodes and applies it to LVGL.
 * Byte-level spec: docs/design.md §7.2. Java encoder: BatchWriter.java
 * (unit-tested byte-for-byte against this header).
 *
 * All integers little-endian.
 */
#ifndef LVJB_BATCH_H
#define LVJB_BATCH_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Bump on ANY layout change; C hard-fails a batch with a stale version. */
#define LVJB_BATCH_SCHEMA_VERSION 1u
#define LVJB_BATCH_MAGIC 0x31424A4Cu /* 'LJB1' LE */

/** Batch header (16 bytes). */
typedef struct {
    uint32_t magic;
    uint16_t version;
    uint16_t op_count;
    uint32_t seq;
    uint32_t reserved;
} lvjb_batch_header;

/** Op codes (u8 on wire). */
enum lvjb_op {
    LVJB_OP_CREATE   = 1,  /* id u32 | parent u32 | type u16 | event_mask u32 */
    LVJB_OP_UPDATE   = 2,  /* id u32 | prop_count u16 | (prop u16, vt u8, val)... */
    LVJB_OP_DELETE   = 3,  /* id u32 */
    LVJB_OP_REPARENT = 4,  /* id u32 | new_parent u32 | index u16 */
    LVJB_OP_REORDER  = 5,  /* id u32 | index u16 */
};

/** UPDATE value types (u8 on wire). */
enum lvjb_value_type {
    LVJB_VT_I32  = 1,   /* i32 */
    LVJB_VT_U32  = 2,   /* u32 (colors: ARGB) */
    LVJB_VT_F32  = 3,   /* f32 raw bits */
    LVJB_VT_STR  = 4,   /* len u16 + utf8 */
    LVJB_VT_BLOB = 5,   /* len u32 + bytes */
};

/** Binding-level widget types (u16; mirrors WidgetType.java). */
enum lvjb_widget_type {
    LVJB_WIDGET_OBJ      = 0,
    LVJB_WIDGET_LABEL    = 1,
    LVJB_WIDGET_BUTTON   = 2,
    LVJB_WIDGET_SLIDER   = 3,
    LVJB_WIDGET_ARC      = 4,
    LVJB_WIDGET_BAR      = 5,
    LVJB_WIDGET_SWITCH   = 6,
    LVJB_WIDGET_CHECKBOX = 7,
    LVJB_WIDGET_IMAGE    = 8,
    LVJB_WIDGET_LINE     = 9,
    LVJB_WIDGET_VECTOR   = 10,
    /* W1: form widgets (append-only) */
    LVJB_WIDGET_DROPDOWN     = 11,
    LVJB_WIDGET_TEXTAREA     = 12,
    LVJB_WIDGET_KEYBOARD     = 13,
    LVJB_WIDGET_ROLLER       = 14,
    LVJB_WIDGET_SPINBOX      = 15,
    LVJB_WIDGET_BUTTONMATRIX = 16,
    /* W2: containers & navigation (append-only).
     * 17/18 are CONTAINER kinds: CREATE materializes the internal
     * lv object (tab page / tile) and registers it, so children parent
     * to it normally. list/menu/win are DEPRECATED in LVGL 9.6 ->
     * T2 composites in Java instead (see plan-widgets.md W2). */
    LVJB_WIDGET_TABVIEW      = 21,
    LVJB_WIDGET_TILEVIEW     = 22,
    LVJB_WIDGET_MSGBOX       = 25,
    LVJB_WIDGET_CALENDAR     = 26,
    LVJB_WIDGET_TAB_PAGE     = 17,  /* parent must be TABVIEW; TEXT = tab name */
    LVJB_WIDGET_TILE         = 18,  /* parent must be TILEVIEW; TILE_DESC */
};

/** Binding-level property IDs (u16; mirrors PropId.java). */
enum lvjb_prop_id {
    LVJB_PROP_X            = 1,
    LVJB_PROP_Y            = 2,
    LVJB_PROP_WIDTH        = 3,
    LVJB_PROP_HEIGHT       = 4,
    LVJB_PROP_ALIGN        = 5,
    LVJB_PROP_TEXT         = 6,
    LVJB_PROP_VALUE        = 7,
    LVJB_PROP_VALUE_F      = 8,
    LVJB_PROP_MIN_VALUE    = 9,
    LVJB_PROP_MAX_VALUE    = 10,
    LVJB_PROP_BG_COLOR     = 11,
    LVJB_PROP_TEXT_COLOR   = 12,
    LVJB_PROP_RADIUS       = 13,
    LVJB_PROP_BORDER_WIDTH = 14,
    LVJB_PROP_BORDER_COLOR = 15,
    LVJB_PROP_PAD_ALL      = 16,
    LVJB_PROP_OPA          = 17,
    LVJB_PROP_HIDDEN       = 18,
    LVJB_PROP_DISABLED     = 19,
    LVJB_PROP_CHECKED      = 20,
    LVJB_PROP_DISPLAY_LIST = 21,
    LVJB_PROP_TRANSFORM    = 22,
    LVJB_PROP_EVENT_MASK   = 23,
    /* M4c: style + layout descriptors (BLOB payloads; append-only) */
    LVJB_PROP_BG_GRAD      = 24,
    LVJB_PROP_SHADOW       = 25,
    LVJB_PROP_TEXT_STYLE   = 26,
    LVJB_PROP_STYLE_EXT    = 27,
    LVJB_PROP_FLEX         = 28,
    LVJB_PROP_FLEX_ITEM    = 29,
    LVJB_PROP_GRID         = 30,
    LVJB_PROP_GRID_CELL    = 31,
    /* M4d: TTF fonts (BLOB payloads; append-only). Engine = platform. */
    LVJB_PROP_FONT_SRC     = 32,
    LVJB_PROP_FONT_ALIAS   = 33,
    LVJB_PROP_FONT         = 34,
    /* W0: image + line props (append-only) */
    LVJB_PROP_IMG_SRC      = 35,  /* STR: LVGL fs path, e.g. "A:/abs/path.png" */
    LVJB_PROP_IMG_ANGLE    = 36,  /* I32: 0.1 deg units (LVGL rotation) */
    LVJB_PROP_IMG_ZOOM     = 37,  /* I32: 256 = 100% (LVGL scale) */
    LVJB_PROP_IMG_PIVOT    = 38,  /* BLOB: x i32 | y i32 */
    LVJB_PROP_LINE_POINTS  = 39,  /* BLOB: ver u8|pad u8|count u16|f32 x,y pairs */
    /* W1: form widget props (append-only) */
    LVJB_PROP_OPTIONS      = 40,  /* STR "\n"-joined (dropdown/roller) */
    LVJB_PROP_SELECTED     = 41,  /* I32 option/button index */
    LVJB_PROP_ONE_LINE     = 42,  /* I32 0/1 (textarea) */
    LVJB_PROP_PASSWORD     = 43,  /* I32 0/1 (textarea) */
    LVJB_PROP_PLACEHOLDER  = 44,  /* STR (textarea) */
    LVJB_PROP_MAX_LENGTH   = 45,  /* I32 (textarea) */
    LVJB_PROP_ACCEPTED_CHARS = 46,/* STR (textarea) */
    LVJB_PROP_KB_TEXTAREA  = 47,  /* I32 node id of textarea (keyboard) */
    LVJB_PROP_KB_MODE      = 48,  /* I32 LvKeyboardMode */
    LVJB_PROP_ROLLER_MODE  = 49,  /* I32 LvRollerMode (applies with OPTIONS) */
    LVJB_PROP_VISIBLE_ROWS = 50,  /* I32 (roller) */
    LVJB_PROP_DIGIT_FORMAT = 51,  /* BLOB: digits u8 | sep_pos u8 (spinbox) */
    LVJB_PROP_STEP         = 52,  /* I32 (spinbox) */
    LVJB_PROP_BTN_MAP      = 53,  /* STR "\n"=row break, ""=end (buttonmatrix) */
    LVJB_PROP_BTN_CTRL     = 54,  /* BLOB: ver|pad|count u16|u32 ctrl per button */
    LVJB_PROP_ONE_CHECKED  = 55,  /* I32 0/1 (buttonmatrix) */
    /* W2: navigation props (append-only) */
    LVJB_PROP_TAB_BAR_POS  = 56,  /* I32 LvDir (tabview) */
    LVJB_PROP_TAB_BAR_SIZE = 57,  /* I32 px (tabview) */
    LVJB_PROP_ACTIVE       = 58,  /* I32 index (tabview active tab) */
    LVJB_PROP_TILE_DESC    = 59,  /* BLOB: col u8 | row u8 | dir u8 | pad u8 */
    LVJB_PROP_ACTIVE_TILE  = 60,  /* BLOB: col u8 | row u8 (tileview) */
    LVJB_PROP_MSG_TITLE    = 62,  /* STR (msgbox: adds title) */
    LVJB_PROP_MSG_BODY     = 63,  /* STR (msgbox: adds text) */
    LVJB_PROP_MSG_BUTTONS  = 64,  /* STR "\n"-joined footer buttons */
    LVJB_PROP_MSG_CLOSE    = 65,  /* I32 1: add close button */
    LVJB_PROP_CAL_TODAY    = 66,  /* BLOB: year u16 | month u8 | day u8 */
    LVJB_PROP_CAL_SHOWN    = 67,  /* BLOB: year u16 | month u8 | pad u8 */
    LVJB_PROP_CAL_HEADER   = 68,  /* I32: 0 none, 1 arrow, 2 dropdown */
    LVJB_PROP_CAL_HIGHLIGHT= 69,  /* BLOB: ver|pad|count u16|dates(y u16,m u8,d u8) */
};

/** Event mask bits (mirrors EventMask.java). */
enum lvjb_event_bit {
    LVJB_EV_CLICKED       = 1u << 0,
    LVJB_EV_PRESSED       = 1u << 1,
    LVJB_EV_RELEASED      = 1u << 2,
    LVJB_EV_VALUE_CHANGED = 1u << 3,
    LVJB_EV_LONG_PRESSED  = 1u << 4,
    LVJB_EV_KEY           = 1u << 5,
    LVJB_EV_FOCUSED       = 1u << 6,
    LVJB_EV_DEFOCUSED     = 1u << 7,
    LVJB_EV_CHECKED       = 1u << 8,
    LVJB_EV_UNCHECKED     = 1u << 9,
    /* W1 (append-only) */
    LVJB_EV_READY         = 1u << 10,
    LVJB_EV_CANCEL        = 1u << 11,
};

/** Root parent id (screen). */
#define LVJB_PARENT_SCREEN 0

#ifdef __cplusplus
}
#endif
#endif /* LVJB_BATCH_H */