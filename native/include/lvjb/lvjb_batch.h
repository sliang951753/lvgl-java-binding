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
    /* S2 (append-only): re-init the LVGL default theme. Not node-scoped.
     * primary_argb u32 | secondary_argb u32 | dark u8 | font_size u8 | pad u16
     * The default theme is auto-inited at display create with
     * LV_FONT_DEFAULT; this op re-bakes every theme style with the app's
     * palette + font (what lv_demo_widgets_components_init does). */
    LVJB_OP_THEME_SET = 6,
    /* S1 (append-only): shared style sheet. Not node-scoped.
     * style_id u32 | ver u8 | pad u8 | prop_count u16 |
     *   entries: style_prop u8 | value_type u8 | pad u16 | value u32
     * Idempotent create-or-update of a REAL lv_style_t. The declaration is
     * the FULL content: props absent from it are removed. Never resets the
     * style object (live nodes / transitions may be reading it). */
    LVJB_OP_STYLE_DEF = 7,
    /* S1: style_id u32. Unbinds from every user, then frees. Idempotent. */
    LVJB_OP_STYLE_DEL = 8,
};

/** UPDATE value types (u8 on wire). */
enum lvjb_value_type {
    LVJB_VT_I32  = 1,   /* i32 */
    LVJB_VT_U32  = 2,   /* u32 (colors: ARGB) */
    LVJB_VT_F32  = 3,   /* f32 raw bits */
    LVJB_VT_STR   = 4,   /* len u16 + utf8 */
    LVJB_VT_BLOB  = 5,   /* len u32 + bytes */
    LVJB_VT_UNSET = 6,   /* 0 payload bytes: remove local style / reset prop */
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
    /* W3: data display (append-only) */
    LVJB_WIDGET_CHART        = 27,
    LVJB_WIDGET_TABLE        = 28,
    LVJB_WIDGET_SCALE        = 29,
    LVJB_WIDGET_SPAN         = 30,
    LVJB_WIDGET_ARCLABEL     = 31,
    LVJB_WIDGET_LED          = 32,
    LVJB_WIDGET_SPINNER      = 33,
    /* W4: media & code widgets (append-only) */
    LVJB_WIDGET_ANIMIMAGE    = 34,
    LVJB_WIDGET_IMAGEBUTTON  = 35,
    LVJB_WIDGET_QRCODE       = 36,
    LVJB_WIDGET_BARCODE      = 37,
    LVJB_WIDGET_GIF          = 38,
    LVJB_WIDGET_LOTTIE       = 39,
    /* D2: buffered draw target (append-only) */
    LVJB_WIDGET_CANVAS       = 40,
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
    /* W3: data display props (append-only) */
    LVJB_PROP_CHART_TYPE   = 70,  /* I32 LvChartType */
    LVJB_PROP_POINT_COUNT  = 71,  /* I32 (chart) */
    LVJB_PROP_CHART_AXIS   = 72,  /* BLOB: axis u8|pad u8|pad u16|min i32|max i32 */
    LVJB_PROP_DIV_LINES    = 73,  /* BLOB: hdiv u16 | vdiv u16 */
    LVJB_PROP_SERIES       = 74,  /* BLOB 10B hdr: ver|axis u8|count u16|pad u16|argb u32; i32 values */
    LVJB_PROP_ROW_COUNT    = 75,  /* I32 (table) */
    LVJB_PROP_COL_COUNT    = 76,  /* I32 (table) */
    LVJB_PROP_COL_WIDTH    = 77,  /* BLOB: col u16 | pad u16 | width i32 */
    LVJB_PROP_CELL         = 78,  /* BLOB: row u16|col u16|ctrl u8|pad u8|len u16|utf8 */
    LVJB_PROP_SCALE_MODE   = 79,  /* I32 LvScaleMode */
    LVJB_PROP_TICK_COUNT   = 80,  /* I32 total ticks (scale) */
    LVJB_PROP_MAJOR_EVERY  = 81,  /* I32 (scale) */
    LVJB_PROP_LABEL_SHOW   = 82,  /* I32 0/1 (scale) */
    LVJB_PROP_ANGLE_RANGE  = 83,  /* I32 deg (round scale) */
    LVJB_PROP_ROTATION     = 84,  /* I32 deg (round scale) */
    LVJB_PROP_SPANS        = 85,  /* BLOB: ver|pad|count u16|spans(argb u32|fontSize u16|
                                   * flags u16|len u16|utf8); flags bit0=bold bit1=italic
                                   * bit2=underline. RichEdit (lesson 142 refactored in place). */
    LVJB_PROP_ARC_START    = 86,  /* F32 deg (arclabel) */
    LVJB_PROP_ARC_SIZE     = 87,  /* F32 deg (arclabel) */
    LVJB_PROP_ARC_RADIUS   = 88,  /* I32 px (arclabel) */
    LVJB_PROP_ARC_DIR      = 89,  /* I32 LvArclabelDir */
    LVJB_PROP_BRIGHTNESS   = 90,  /* I32 0..255 (led) */
    LVJB_PROP_LED_COLOR    = 91,  /* U32 ARGB (led) */
    LVJB_PROP_SPIN_TIME    = 92,  /* I32 ms (spinner) */
    LVJB_PROP_SPIN_ARC     = 93,  /* I32 deg sweep (spinner) */
    /* W4: media & code props (append-only) */
    LVJB_PROP_ASSET_SRC    = 94,  /* BLOB AssetRegistry (pseudo node 0, 'J:' fs) */
    LVJB_PROP_ANIM_FRAMES  = 95,  /* BLOB: ver|pad|count u16|count*(len u16|path) */
    LVJB_PROP_ANIM_DURATION= 96,  /* I32 ms (animimage) */
    LVJB_PROP_ANIM_REPEAT  = 97,  /* I32 count, 0xFFFFFFFF = infinite */
    LVJB_PROP_ANIM_START   = 98,  /* I32 1: (re)start playback */
    LVJB_PROP_IMGBTN_SRC   = 99,  /* BLOB: state u8|pad u8|pad u16|3*(len u16|path) */
    LVJB_PROP_QR_DATA      = 100, /* STR payload (qrcode) */
    LVJB_PROP_QR_SIZE      = 101, /* I32 px (qrcode) */
    LVJB_PROP_QR_DARK      = 102, /* U32 ARGB (qrcode) */
    LVJB_PROP_QR_LIGHT     = 103, /* U32 ARGB (qrcode) */
    LVJB_PROP_BC_DATA      = 104, /* STR payload CODE128 (barcode) */
    LVJB_PROP_BC_SCALE     = 105, /* I32 1..n (barcode) */
    LVJB_PROP_BC_DIR       = 106, /* I32 LvDir (barcode) */
    LVJB_PROP_BC_DARK      = 107, /* U32 ARGB (barcode) */
    LVJB_PROP_BC_LIGHT     = 108, /* U32 ARGB (barcode) */
    LVJB_PROP_GIF_SRC      = 109, /* STR fs path (gif) */
    LVJB_PROP_GIF_RESTART  = 110, /* I32 1: restart playback */
    LVJB_PROP_GIF_PAUSE    = 111, /* I32 1 pause / 0 resume */
    LVJB_PROP_LOTTIE_SRC   = 112, /* STR fs path to .json (lottie) */
    LVJB_PROP_LOTTIE_SIZE  = 113, /* BLOB: w i32 | h i32 (allocates draw buffer) */
    /* D1b: clip control for custom-drawn widgets (append-only) */
    LVJB_PROP_OVERFLOW_VISIBLE = 114, /* I32 0/1: draw beyond own coords (children clip relaxed) */
    LVJB_PROP_EXT_DRAW_SIZE    = 115, /* I32 px: extra draw margin around coords (glow/needle overshoot) */
    LVJB_PROP_CLIP_CORNER      = 116, /* I32 0/1: clip children to rounded corners (needs RADIUS > 0) */
    /* D1c: partial redraw (append-only) */
    LVJB_PROP_INVALIDATE_AREA  = 117, /* BLOB: x i32|y i32|w i32|h i32 (object-local).
                                       * Marks ONLY that rect dirty; commands outside
                                       * the area are not replayed this refresh. */
    /* D2: CANVAS widget (append-only) */
    LVJB_PROP_CANVAS_BUFFER    = 118, /* BLOB 12B: ver u8|cf u8|pad u16|w i32|h i32.
                                       * Allocates ARGB8888 buffer; must precede
                                       * DISPLAY_LIST on a CANVAS node. */
    LVJB_PROP_CANVAS_CLEAR     = 119, /* U32 ARGB: fill buffer + drop retained list */
    LVJB_PROP_CANVAS_EXPORT    = 120, /* STR name: register buffer as "C:<name>"
                                       * image source; empty string unregisters */
    /* A1': declarative animation (append-only). State-driven: TRANSITION is
     * a convergence POLICY, the animated prop keeps carrying the TARGET.
     * ANIM_TIMELINE is content (keyframes); ANIM_PLAY/SEEK are scrubber
     * state, never commands. docs/plan-animation.md */
    LVJB_PROP_TRANSITION       = 121, /* BLOB: ver u8|count u8|pad u16|
                                       * count*(prop u16|curve u8|pad u8|
                                       * dur u32|delay u32). count 0 clears. */
    LVJB_PROP_ANIM_TIMELINE    = 122, /* BLOB: keyframe timeline (see plan) */
    LVJB_PROP_ANIM_PLAY        = 123, /* I32 state: 0 stopped/reset, 1 play, 2 pause */
    LVJB_PROP_ANIM_SEEK        = 124, /* I32 progress 0..65535 (scrub, keeps state) */
    /* U1 demo fix (append-only): scrolling is layout chrome, not content.
     * Default theme leaves containers scrollable -> stray scrollbar tracks
     * and pad-driven content shifts. Explicit knobs, C2-resettable. */
    LVJB_PROP_SCROLL_MODE      = 125, /* I32 lv_dir_t mask: 0 NONE,1 TOP,2 BOTTOM,
                                       * 4 LEFT,8 RIGHT,15 ALL (LV_DIR_HOR|VER) */
    LVJB_PROP_SCROLLBAR_MODE   = 126, /* I32 lv_scrollbar_mode_t: 0 OFF,1 ON,
                                       * 2 ACTIVE,3 AUTO */
    /* W5: widgets-demo parity (append-only) */
    LVJB_PROP_ARC_ANGLE_START  = 127, /* F32 deg: indicator start (lv_arc_set_angles) */
    LVJB_PROP_ARC_ANGLE_END    = 128, /* F32 deg: indicator end */
    LVJB_PROP_ARC_BG_START     = 129, /* F32 deg: background start */
    LVJB_PROP_ARC_BG_END       = 130, /* F32 deg: background end */
    LVJB_PROP_ARC_ROTATION     = 131, /* I32 deg offset */
    LVJB_PROP_ARC_MODE         = 132, /* I32 lv_arc_mode_t 0 normal/1 sym/2 reverse */
    LVJB_PROP_LABEL_LONG_MODE  = 133, /* I32 lv_label_long_mode_t (0 WRAP) */
    LVJB_PROP_SCALE_TEXT_SRC   = 134, /* STR "\n"-joined major-tick labels */
    LVJB_PROP_SCALE_POST_DRAW  = 135, /* I32 0/1 */
    LVJB_PROP_SCALE_SECTIONS   = 136, /* BLOB ver|pad|count u16|count*(min i32|max i32|argb u32) */
    LVJB_PROP_SCALE_NEEDLE     = 137, /* I32 node id of needle IMAGE child */
    LVJB_PROP_CLICKABLE        = 138, /* I32 0/1 (LV_OBJ_FLAG_CLICKABLE) */
    LVJB_PROP_CAL_PICK         = 139, /* I32 1: read pressed date, emit REC_VALUE
                                       * payload0 = y*10000+m*100+d (0 = none) */
    LVJB_PROP_SCALE_NEEDLE_VALUE = 140, /* I32: drive registered needle to value */
    LVJB_PROP_FLOATING         = 141, /* I32 0/1: LV_OBJ_FLAG_FLOATING (out of
                                       * flex/grid flow AND scroll extent —
                                       * overlays/popups inside flex parents) */
    /* --- W5c: original-demo LARGE parity (append-only) --- */
    LVJB_PROP_STYLE_CLEAR      = 142, /* I32 selector (part|state<<8): remove
                                       * ALL styles for it (theme+local).
                                       * 0xFFFF = every part/state. Mirrors
                                       * lv_obj_remove_style(part). */
    LVJB_PROP_TAB_BAR_PAD_LEFT = 143, /* I32 px: pad_left on the tab bar —
                                       * branding occupies the left half,
                                       * buttons share the rest (LARGE demo) */
    LVJB_PROP_SCROLL_CHAIN     = 144, /* I32 0/1: LV_OBJ_FLAG_SCROLL_CHAIN_HOR|VER.
                                       * Default ON propagates inner scrolls to
                                       * the page; OFF keeps chart h-scroll local */
    LVJB_PROP_SCALE_LINE_NEEDLE = 145, /* I32 px length: create/drive a LINE
                                       * needle on a round scale (no image
                                       * asset needed); value via 140 */
    /* --- W5d: complete the scroll knob family (append-only) --- */
    LVJB_PROP_SCROLLABLE       = 146, /* I32 0/1: LV_OBJ_FLAG_SCROLLABLE.
                                       * INDEPENDENT of SCROLL_MODE (dir mask):
                                       * dir NONE only forbids directions, the
                                       * flag governs whether indev may scroll
                                       * the obj at all. Containers that must
                                       * not scroll: send 0 HERE, not dir 0. */
    LVJB_PROP_SCROLL_TO        = 147, /* BLOB 12B: x i32 | y i32 | flags u32.
                                       * Command-shaped (Node.command): scrolls
                                       * by raw offset; flags bit0 anim,
                                       * bit1 = scroll child (x,y = child node
                                       * id in x) into view, bit2 recursive. */
    LVJB_PROP_SCROLL_ON_FOCUS  = 148, /* I32 0/1: LV_OBJ_FLAG_SCROLL_ON_FOCUS */
    LVJB_PROP_STYLES           = 149, /* BLOB: ver u8 | count u8 | pad u16 |
                                       * entries: style_id u32 | selector u32.
                                       * Full ordered list of SHARED styles for
                                       * this node, applied as a minimal diff so
                                       * untouched bindings keep their running
                                       * transitions. Must be sent AFTER any
                                       * STYLE_CLEAR for the same node. */
    /* Chart primitives (append-only). Generic data-domain readback —
     * the ChartProxy shape (SwiftUI chartXSelection / Vico layout ctx):
     * C reports layout + domain parameters, Java converts both ways. */
    LVJB_PROP_CHART_GET_POINTS = 150, /* I32 1: command-shaped pull. Emits
                                       * REC_CHART_POINTS (8) records, event_code
                                       * 0 = header (p0 = point_count, p1 =
                                       * content w), 1 = geometry (p0 = content h,
                                       * p1 = type), 2 = content origin in the
                                       * object box (p0 = pad_left+border,
                                       * p1 = pad_top+border), 3+idx = series
                                       * (p0 = y-range packed
                                       * (min+32768)<<16|(max+32768),
                                       * p1 = ARGB color). Java ChartProxy maps
                                       * value<->pixel both ways. */
    LVJB_PROP_CHART_PRESSED    = 151, /* I32 0/1: subscribe pressed-point
                                       * feedback. While on, PRESSED/PRESSING
                                       * emit REC_CHART_PRESSED (9): payload0
                                       * = point index (data domain x),
                                       * payload1 = first-series value at it;
                                       * RELEASED emits index = -1. */
    LVJB_PROP_CHART_AREA_FILL  = 152, /* I32 bitmask: bit i = fade area fill
                                       * under series i (LINE/CURVE). C draws
                                       * it in the chart's OWN draw pass from
                                       * the live line points (official demo
                                       * DRAW_TASK_ADDED shape): same frame,
                                       * same coords/scroll as the line —
                                       * desync impossible. SwiftUI AreaMark /
                                       * Compose drawBehind equivalent. */
    /* Phase 3 (A3b): declarative input groups — append-only, reuse OP_UPDATE.
     * Focus feedback reuses FOCUSED/DEFOCUSED/KEY events + SCROLL_ON_FOCUS. */
    LVJB_PROP_FOCUS_GROUP      = 153, /* I32: >0 join the lv_group lazily
                                       * created for that id; 0 leave. Group
                                       * recycled when last member leaves or
                                       * the node is deleted (UAF-safe). */
    LVJB_PROP_FOCUS_DEFAULT    = 154, /* I32 0/1: 1 binds the node's group to
                                       * every keypad/encoder indev (active
                                       * input group); 0 unbinds. */
    LVJB_PROP_FOCUS_REQUEST    = 155, /* I32 single-shot trigger: an
                                       * incrementing value calls
                                       * lv_group_focus_obj(obj) for modal /
                                       * page initial focus; not persistent
                                       * style state. */
    LVJB_PROP_CHART_CURSOR     = 156, /* BLOB 8B: argb u32 | dir u32. Lazily
                                       * creates ONE lv_chart cursor with this
                                       * color + direction (LV_DIR_VER for a
                                       * vertical crosshair). Re-send updates
                                       * color/dir. Cursor dies with the chart. */
    LVJB_PROP_CHART_CURSOR_POINT = 157, /* BLOB 8B: series u32 | point_id i32.
                                       * Sticks the cursor to a data point
                                       * (line + marker). point_id = -1
                                       * (LV_CHART_POINT_NONE) detaches. */
    LVJB_PROP_CHART_CURSOR_POS = 158, /* BLOB 8B: x i32 | y i32. Sets the cursor
                                       * coordinate relative to the chart plot
                                       * (free positioning, not point-snapped). */
    LVJB_PROP_CHART_CURSOR_STYLE = 159, /* BLOB 28B: line_width i32 | line_opa i32
                                       * | dash_width i32 | dash_gap i32 |
                                       * point_size i32 | point_radius i32 |
                                       * point_opa i32. Applied to LV_PART_CURSOR
                                       * (line dsc + point rect dsc). Color stays
                                       * from CHART_CURSOR. dash_width 0 = solid. */
    LVJB_PROP_CHART_GESTURE  = 160, /* I32 0/1: subscribe LV_EVENT_GESTURE on the
                                       * chart; emits LVJB_REC_GESTURE with the
                                       * swipe direction (lv_dir_t) in payload0.
                                       * A fast flick pans; a slow drag still moves
                                       * the cursor (CHART_PRESSED). */
    /* Phase 1: non-clobbering visual offsets & widget transforms (append-only).
     * Mirrors Compose Modifier.graphicsLayer / SwiftUI .offset/.rotationEffect/.scaleEffect. */
    LVJB_PROP_TRANSLATE_X       = 161, /* I32 px: visual X offset (preserves layout X) */
    LVJB_PROP_TRANSLATE_Y       = 162, /* I32 px: visual Y offset (preserves layout Y) */
    LVJB_PROP_TRANSFORM_ROTATION= 163, /* I32 0.1-deg units (e.g. 450 = 45.0 deg) */
    LVJB_PROP_TRANSFORM_SCALE_X = 164, /* I32 256 = 1.0x */
    LVJB_PROP_TRANSFORM_SCALE_Y = 165, /* I32 256 = 1.0x */
    LVJB_PROP_TRANSFORM_PIVOT_X = 166, /* I32 px or LV_PCT */
    LVJB_PROP_TRANSFORM_PIVOT_Y = 167, /* I32 px or LV_PCT */
    /* Phase 3: anchored popovers & widget-local pointer coordinates (append-only). */
    LVJB_PROP_ALIGN_TO          = 168, /* BLOB 16B: anchor_id u32 | align u8 |
                                        * clamp u8 | pad u16 | ofs_x i32 | ofs_y i32 */
    LVJB_PROP_POINTER_LOCAL     = 169, /* I32 0/1: report pointer events in
                                        * widget-local (x - coords.x1, y - coords.y1) */
    /* B1 (lesson 142): RichEdit font family (append-only). */
    LVJB_PROP_FONT_FAMILY       = 175, /* STR: FontRegistry name/chain (default "mono") */
    /* B2 (lesson 143): incremental span editing (append-only). */
    LVJB_PROP_SPAN_SET_AT       = 176, /* BLOB: index u16|argb u32|fontSize u16|flags u16|
                                        * len u16|utf8. Replace span at index; index==count appends. */
    LVJB_PROP_SPAN_DELETE_AT    = 177, /* I32 index: delete span at index (shifts others). */
    /* B4 (lesson 145): cursor/selection overlay (append-only). Java owns line/col
     * state; C draws the caret/highlights from real font metrics (no SPANS rebuild
     * on cursor move — performance). */
    LVJB_PROP_CURSOR_POS        = 178, /* BLOB 8B: line u16|col u16|flags u16(bit0=visible)|fontSize u16 */
    LVJB_PROP_SELECTION_RECTS   = 179, /* BLOB: count u16|count*(line u16|colStart u16|colEnd u16) */
    /* B5 (lesson 146): font-metrics pull for Java virtualization (append-only). */
    LVJB_PROP_FONT_METRICS      = 180, /* I32 fontSize: emits REC_FONT_METRICS (advance, line_height) */
    /* B6 (lesson 155): native keyboard routes keys to this editor node id (append-only). */
    LVJB_PROP_KB_TARGET         = 181, /* I32 node id: keyboard emits KEY events to this node (-1 = focused) */
    /* Plan F2 (append-only): native current-line highlight & desktop hover cursor shape. */
    LVJB_PROP_CURRENT_LINE_BG   = 182, /* I32 packed ARGB: alpha=0 disables, 1..255 = lv_opa_t */
    LVJB_PROP_CURSOR_SHAPE      = 183, /* I32 CursorShape (0 default, 1 pointer, 2 text, 3 move, ...) */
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
    /* A1' (append-only): animation lifecycle, REC_ANIM records.
     * These bits gate BINDING-synthetic events (not lv_event_code_t):
     * READY = reached declared target / timeline end;
     * CANCEL = retargeted / policy removed / node deleted. */
    LVJB_EV_ANIM_READY    = 1u << 12,
    LVJB_EV_ANIM_CANCEL   = 1u << 13,
    /* D0 (append-only): layout size feedback (REC_SIZE, coalescible) and
     * continuous pointer stream (REC_INPUT, coalescible). */
    LVJB_EV_SIZE_CHANGED  = 1u << 14,
    LVJB_EV_PRESSING      = 1u << 15,
    /* Chart primitives (append-only): scroll feedback. LV_EVENT_SCROLL
     * on a subscribed object emits REC_SCROLL (10): payload0/1 = current
     * lv_obj_get_scroll_x/y. Coalescible (drop-newest) like SIZE. */
    LVJB_EV_SCROLL        = 1u << 16,
};

/** Root parent id (screen). */
#define LVJB_PARENT_SCREEN 0

#ifdef __cplusplus
}
#endif
#endif /* LVJB_BATCH_H */