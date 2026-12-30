package io.lvjb.runtime;

/**
 * Binding-level property IDs (u16 wire space). Deliberately NOT LVGL style
 * property IDs: LVGL-derived constants (LvAlign etc.) are used as VALUES,
 * so this space stays stable when LVGL is upgraded.
 */
public final class PropId {
    private PropId() {}

    public static final int X            = 1;   // I32
    public static final int Y            = 2;   // I32
    public static final int WIDTH        = 3;   // I32
    public static final int HEIGHT       = 4;   // I32
    public static final int ALIGN        = 5;   // I32 (LvAlign value)
    public static final int TEXT         = 6;   // STR
    public static final int VALUE        = 7;   // I32
    public static final int VALUE_F      = 8;   // F32
    public static final int MIN_VALUE    = 9;   // I32
    public static final int MAX_VALUE    = 10;  // I32
    public static final int BG_COLOR     = 11;  // U32 ARGB
    public static final int TEXT_COLOR   = 12;  // U32 ARGB
    public static final int RADIUS       = 13;  // I32
    public static final int BORDER_WIDTH = 14;  // I32
    public static final int BORDER_COLOR = 15;  // U32 ARGB
    public static final int PAD_ALL      = 16;  // I32
    public static final int OPA          = 17;  // I32 0..255
    public static final int HIDDEN       = 18;  // I32 0/1
    public static final int DISABLED     = 19;  // I32 0/1
    public static final int CHECKED      = 20;  // I32 0/1
    public static final int DISPLAY_LIST = 21;  // BLOB (vector display list)
    public static final int TRANSFORM    = 22;  // BLOB (6 x F32 affine matrix)
    public static final int EVENT_MASK   = 23;  // I32 (EventMask bits, re-subscribe)
    // --- M4c: style descriptors (append-only) ---
    public static final int BG_GRAD      = 24;  // BLOB StyleDescriptor.gradient
    public static final int SHADOW       = 25;  // BLOB StyleDescriptor.shadow
    public static final int TEXT_STYLE   = 26;  // BLOB StyleDescriptor.text (font size id/align/spaces)
    public static final int STYLE_EXT    = 27;  // BLOB StyleDescriptor.props (part/state scoped entries)
    public static final int STYLES       = 149; // BLOB shared-style binding list (StyleBinding)
    // --- M4c: layout descriptors ---
    public static final int FLEX         = 28;  // BLOB Layout.flexContainer
    public static final int FLEX_ITEM    = 29;  // BLOB Layout.flexItem
    public static final int GRID         = 30;  // BLOB Layout.gridContainer
    public static final int GRID_CELL    = 31;  // BLOB Layout.gridCell
    // --- M4d: TTF fonts (append-only). Engine is a platform decision. ---
    public static final int FONT_SRC     = 32;  // BLOB FontRegistry (pseudo node 0)
    public static final int FONT_ALIAS   = 33;  // BLOB FontRegistry (pseudo node 0)
    public static final int FONT         = 34;  // BLOB FontRegistry.font (fallback chain)
    // --- W0: image + line (append-only) ---
    public static final int IMG_SRC      = 35;  // STR LVGL fs path ("A:/abs/path.png")
    public static final int IMG_ANGLE    = 36;  // I32 0.1-degree units
    public static final int IMG_ZOOM     = 37;  // I32 256 = 100%
    public static final int IMG_PIVOT    = 38;  // BLOB Media.pivot
    public static final int LINE_POINTS  = 39;  // BLOB Media.linePoints
    // --- W1: form widgets (append-only) ---
    public static final int OPTIONS      = 40;  // STR "\n"-joined (dropdown/roller)
    public static final int SELECTED     = 41;  // I32 option/button index
    public static final int ONE_LINE     = 42;  // I32 0/1 (textarea)
    public static final int PASSWORD     = 43;  // I32 0/1 (textarea)
    public static final int PLACEHOLDER  = 44;  // STR (textarea)
    public static final int MAX_LENGTH   = 45;  // I32 (textarea)
    public static final int ACCEPTED_CHARS = 46;// STR (textarea)
    public static final int KB_TEXTAREA  = 47;  // I32 node id of textarea (keyboard)
    public static final int KB_MODE      = 48;  // I32 LvKeyboardMode
    public static final int ROLLER_MODE  = 49;  // I32 LvRollerMode (sticky; applies with OPTIONS)
    public static final int VISIBLE_ROWS = 50;  // I32 (roller)
    public static final int DIGIT_FORMAT = 51;  // BLOB Forms.digitFormat (spinbox)
    public static final int STEP         = 52;  // I32 (spinbox)
    public static final int BTN_MAP      = 53;  // STR Forms.btnMap (buttonmatrix)
    public static final int BTN_CTRL     = 54;  // BLOB Forms.btnCtrl
    public static final int ONE_CHECKED  = 55;  // I32 0/1 (buttonmatrix)
    // --- W2: navigation (append-only) ---
    public static final int TAB_BAR_POS  = 56;  // I32 LvDir (tabview)
    public static final int TAB_BAR_SIZE = 57;  // I32 px (tabview)
    public static final int ACTIVE       = 58;  // I32 index (tabview active tab)
    public static final int TILE_DESC    = 59;  // BLOB Nav.tileDesc
    public static final int ACTIVE_TILE  = 60;  // BLOB Nav.activeTile
    public static final int MSG_TITLE    = 62;  // STR (msgbox)
    public static final int MSG_BODY     = 63;  // STR (msgbox)
    public static final int MSG_BUTTONS  = 64;  // STR "\n"-joined footer buttons
    public static final int MSG_CLOSE    = 65;  // I32 1: add close button
    public static final int CAL_TODAY    = 66;  // BLOB Nav.date
    public static final int CAL_SHOWN    = 67;  // BLOB Nav.date (day byte ignored)
    public static final int CAL_HEADER   = 68;  // I32 Nav.HEADER_* (adds once)
    public static final int CAL_HIGHLIGHT= 69;  // BLOB Nav.highlight
    // --- W3: data display (append-only) ---
    public static final int CHART_TYPE   = 70;  // I32 LvChartType
    public static final int POINT_COUNT  = 71;  // I32 (chart)
    public static final int CHART_AXIS   = 72;  // BLOB Display.chartAxis
    public static final int DIV_LINES    = 73;  // BLOB Display.divLines
    public static final int SERIES       = 74;  // BLOB Display.series (full replace)
    public static final int ROW_COUNT    = 75;  // I32 (table)
    public static final int COL_COUNT    = 76;  // I32 (table)
    public static final int COL_WIDTH    = 77;  // BLOB Display.colWidth
    public static final int CELL         = 78;  // BLOB Display.cell
    public static final int SCALE_MODE   = 79;  // I32 LvScaleMode
    public static final int TICK_COUNT   = 80;  // I32 total ticks (scale)
    public static final int MAJOR_EVERY  = 81;  // I32 (scale)
    public static final int LABEL_SHOW   = 82;  // I32 0/1 (scale)
    public static final int ANGLE_RANGE  = 83;  // I32 deg (round scale)
    public static final int ROTATION     = 84;  // I32 deg (round scale)
    public static final int SPANS        = 85;  // BLOB Display.spans: argb+fontSize+flags+text (full replace)
    public static final int ARC_START    = 86;  // F32 deg (arclabel)
    public static final int ARC_SIZE     = 87;  // F32 deg (arclabel)
    public static final int ARC_RADIUS   = 88;  // I32 px (arclabel)
    public static final int ARC_DIR      = 89;  // I32 LvArclabelDir
    public static final int BRIGHTNESS   = 90;  // I32 0..255 (led)
    public static final int LED_COLOR    = 91;  // U32 ARGB (led)
    public static final int SPIN_TIME    = 92;  // I32 ms (spinner)
    public static final int SPIN_ARC     = 93;  // I32 deg sweep (spinner)
    // --- W4: media & code widgets (append-only) ---
    public static final int ASSET_SRC    = 94;  // BLOB AssetRegistry (pseudo node 0, 'J:' fs)
    public static final int ANIM_FRAMES  = 95;  // BLOB Media2.animFrames
    public static final int ANIM_DURATION= 96;  // I32 ms (animimage)
    public static final int ANIM_REPEAT  = 97;  // I32 count, 0xFFFFFFFF infinite
    public static final int ANIM_START   = 98;  // I32 1: (re)start playback
    public static final int IMGBTN_SRC   = 99;  // BLOB Media2.imageButtonSrc
    public static final int QR_DATA      = 100; // STR payload (qrcode)
    public static final int QR_SIZE      = 101; // I32 px (qrcode)
    public static final int QR_DARK      = 102; // U32 ARGB (qrcode)
    public static final int QR_LIGHT     = 103; // U32 ARGB (qrcode)
    public static final int BC_DATA      = 104; // STR CODE128 payload (barcode)
    public static final int BC_SCALE     = 105; // I32 (barcode)
    public static final int BC_DIR       = 106; // I32 LvDir (barcode)
    public static final int BC_DARK      = 107; // U32 ARGB (barcode)
    public static final int BC_LIGHT     = 108; // U32 ARGB (barcode)
    public static final int GIF_SRC      = 109; // STR fs path (gif)
    public static final int GIF_RESTART  = 110; // I32 1: restart
    public static final int GIF_PAUSE    = 111; // I32 1 pause / 0 resume
    public static final int LOTTIE_SRC   = 112; // STR fs path to .json (lottie)
    public static final int LOTTIE_SIZE  = 113; // BLOB Media2.lottieSize
    // --- D1b: clip control for custom-drawn widgets (append-only) ---
    /** 0/1: let this obj's draw tasks exceed its coords (LVGL default: clip
     *  to coords). Applies to the node's own DRAW_MAIN replay too. */
    public static final int OVERFLOW_VISIBLE = 114; // I32 0/1
    /** Extra draw margin in px around the node's coords. Use for glow,
     *  stroke overshoot, needle tips that exceed the widget box. */
    public static final int EXT_DRAW_SIZE    = 115; // I32 px
    /** 0/1: clip children to this obj's rounded corners (RADIUS must be > 0). */
    public static final int CLIP_CORNER      = 116; // I32 0/1
    // --- D1c: partial redraw (append-only) ---
    /** BLOB {@link #invalidateArea}: mark ONLY this object-local rect dirty.
     *  LVGL replays the display list but rasterizes just the dirty pixels;
     *  areas outside are untouched this refresh. Typical use: re-send the
     *  (changed) display list AND the dirty rect in the same update — the
     *  list change alone would invalidate the whole node. */
    public static final int INVALIDATE_AREA  = 117; // BLOB 16B: x|y|w|h i32

    /** Object-local dirty rect for {@link #INVALIDATE_AREA}.
     *  NOTE: Node.set dedups by content — re-invalidating the SAME rect
     *  twice in a row without an intervening different value is a no-op.
     *  In practice the accompanying display list differs each time, so
     *  the batch flows anyway; for pure re-invalidation vary the rect. */
    public static byte[] invalidateArea(int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
        return java.nio.ByteBuffer.allocate(16)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(x).putInt(y).putInt(w).putInt(h).array();
    }

    // --- D2: CANVAS widget (append-only) ---
    /** BLOB {@link #canvasBuffer}: allocate the canvas draw buffer.
     *  MUST be sent before DISPLAY_LIST on a CANVAS node (the C renderer
     *  rejects a list without a buffer). Re-sending re-allocates and
     *  re-renders the retained list. */
    public static final int CANVAS_BUFFER = 118; // BLOB 12B: ver|cf|pad16|w|h
    /** U32 ARGB {@link #CANVAS_CLEAR}: fill the buffer, drop the retained
     *  display list. The buffer itself stays allocated. */
    public static final int CANVAS_CLEAR  = 119; // U32 ARGB
    /** STR {@link #CANVAS_EXPORT}: publish the buffer as image "C:name".
     *  Empty string unregisters. The export is a SNAPSHOT: after changing
     *  the buffer contents, re-export (and re-set IMG_SRC) to publish. */
    public static final int CANVAS_EXPORT = 120; // STR name ("" = unregister)

    // --- A1': declarative animation (append-only). docs/plan-animation.md ---
    /** BLOB {@link Transition#of}: per-prop convergence POLICIES. Once set,
     *  later UPDATEs of whitelisted props animate current->target. The Java
     *  store keeps the TARGET; count-0 blob clears (cancels in-flight). */
    public static final int TRANSITION    = 121; // BLOB Transition.of
    /** BLOB {@link Transition.Timeline}: keyframe content (CSS-@keyframes
     *  style). Does NOT start playback — see ANIM_PLAY. */
    public static final int ANIM_TIMELINE = 122; // BLOB Transition.timeline()
    /** I32 playback STATE: 0 stopped/reset, 1 playing, 2 paused. */
    public static final int ANIM_PLAY     = 123; // I32 Transition.STOPPED/PLAYING/PAUSED
    /** I32 scrub position 0..65535; applies the pose, keeps play state. */
    public static final int ANIM_SEEK     = 124; // I32 progress
    /** I32 lv_dir_t mask: 0 NONE, 1 TOP, 2 BOTTOM, 4 LEFT, 8 RIGHT, 15 ALL. */
    public static final int SCROLL_MODE   = 125; // I32
    /** I32 lv_scrollbar_mode_t: 0 OFF, 1 ON, 2 ACTIVE, 3 AUTO. */
    public static final int SCROLLBAR_MODE = 126; // I32
    // --- W5: widgets-demo parity (append-only) ---
    public static final int ARC_ANGLE_START = 127; // F32 deg indicator start
    public static final int ARC_ANGLE_END   = 128; // F32 deg indicator end
    public static final int ARC_BG_START    = 129; // F32 deg background start
    public static final int ARC_BG_END      = 130; // F32 deg background end
    public static final int ARC_ROTATION    = 131; // I32 deg
    public static final int ARC_MODE        = 132; // I32 0 normal/1 symmetrical/2 reverse
    public static final int LABEL_LONG_MODE = 133; // I32 lv_label_long_mode_t (0 WRAP)
    public static final int SCALE_TEXT_SRC  = 134; // STR "\n"-joined major labels
    public static final int SCALE_POST_DRAW = 135; // I32 0/1
    public static final int SCALE_SECTIONS  = 136; // BLOB Display.scaleSections
    public static final int SCALE_NEEDLE    = 137; // I32 needle IMAGE node id
    public static final int CLICKABLE       = 138; // I32 0/1
    public static final int CAL_PICK        = 139; // I32 1: emit pressed date
    public static final int SCALE_NEEDLE_VALUE = 140; // I32 needle target value
    /** I32 0/1: LV_OBJ_FLAG_FLOATING — out of flex/grid flow AND scroll
     *  extent. ALIGN alone does NOT remove a child from layout flow. */
    public static final int FLOATING        = 141;
    // --- W5c: original-demo LARGE parity (append-only) ---
    /** I32 selector (part|state<<8): remove ALL styles for it (theme+local).
     *  0xFFFF clears every part/state. Use SELECTOR_ALL. */
    public static final int STYLE_CLEAR     = 142;
    public static final int SELECTOR_ALL    = 0xFFFF;
    /** I32 px: pad_left on the tabview's tab bar (LARGE branding half). */
    public static final int TAB_BAR_PAD_LEFT = 143;
    /** I32 0/1: scroll chaining to parent (default ON). OFF keeps inner
     *  scrolls (chart horizontal pan) local to the widget. */
    public static final int SCROLL_CHAIN    = 144;
    /** I32 px length: create an owned LINE needle on a round scale (no image
     *  asset). Drive with SCALE_NEEDLE_VALUE. */
    public static final int SCALE_LINE_NEEDLE = 145;
    // --- W5d: scroll knob family completed (append-only) ---
    /** I32 0/1: LV_OBJ_FLAG_SCROLLABLE — the master switch for indev
     *  scrolling. INDEPENDENT of SCROLL_MODE (direction mask): to disable
     *  scrolling on a container send scrollable(false), NOT scrollMode(0)
     *  (dir NONE leaves the flag on but kills direction tests). */
    public static final int SCROLLABLE      = 146;
    /** BLOB {@link #scrollTo}: command-shaped scroll. Use Node.command /
     *  Host command path — same value re-fires. */
    public static final int SCROLL_TO       = 147;
    /** I32 0/1: LV_OBJ_FLAG_SCROLL_ON_FOCUS (default true). */
    public static final int SCROLL_ON_FOCUS = 148;
    // --- Chart primitives (append-only): data-domain readback ---
    /** I32 1: command-shaped pull (Node.command). C emits TYPE_CHART_POINTS
     *  records describing layout + data domain; assemble a ChartProxy from
     *  them. Generic for any chart — not demo-specific. */
    public static final int CHART_GET_POINTS = 150;
    /** I32 0/1: subscribe pressed-point feedback (TYPE_CHART_PRESSED
     *  records: data-domain index + first-series value; -1 on release).
     *  The chart version of VALUE_CHANGED — SwiftUI chartXSelection shape. */
    public static final int CHART_PRESSED = 151;
    /** I32 bitmask: bit i = fade area fill under series i (LINE/CURVE).
     *  C draws it in the chart's OWN draw pass from the live line points
     *  (official demo DRAW_TASK_ADDED shape): same frame, same coords and
     *  scroll as the line — desync impossible by construction. The
     *  SwiftUI {@code AreaMark.foregroundStyle(LinearGradient)} / Compose
     *  {@code drawBehind} equivalent: a declarative style of the series,
     *  NOT a sibling overlay mirroring geometry through events. */
    public static final int CHART_AREA_FILL = 152;

    /** Phase 3 (A3b) I32: &gt;0 joins the lv_group lazily created for that id;
     *  0 leaves. The group is recycled when its last member leaves or the
     *  node is deleted (UAF-safe). Append-only after CHART_AREA_FILL. */
    public static final int FOCUS_GROUP = 153;
    /** Phase 3 I32 0/1: 1 binds the node's group to every keypad/encoder
     *  indev (the active input group); 0 unbinds. */
    public static final int FOCUS_DEFAULT = 154;
    /** Phase 3 I32 single-shot trigger: send an incrementing value to call
     *  lv_group_focus_obj(obj) for modal / page initial focus. Not persistent
     *  style state — a hint; LVGL owns the actual focus and reports it back
     *  via FOCUSED / DEFOCUSED events. */
    public static final int FOCUS_REQUEST = 155;

    /** Batch 4.3 BLOB 8B (argb u32 | dir u32): lazily creates ONE chart cursor
     *  with this color + direction (LV_DIR_VER=12 for a vertical crosshair).
     *  Re-send is idempotent; the cursor dies with the chart. */
    public static final int CHART_CURSOR = 156;
    /** Batch 4.3 BLOB 8B (series u32 | point_id i32): sticks the cursor to a
     *  data point (line + marker). point_id = -1 detaches. */
    public static final int CHART_CURSOR_POINT = 157;
    /** Batch 4.3 BLOB 8B (x i32 | y i32): free cursor positioning relative to
     *  the chart plot (not point-snapped). */
    public static final int CHART_CURSOR_POS = 158;
    /** Batch 4.3 BLOB 28B: cursor line/point style on LV_PART_CURSOR —
     *  line_width, line_opa, dash_width, dash_gap, point_size, point_radius,
     *  point_opa (each i32). Color stays from CHART_CURSOR; dash_width 0 = solid. */
    public static final int CHART_CURSOR_STYLE = 159;
    /** Batch 4.3 I32 0/1: subscribe chart swipe gestures (TYPE_GESTURE, payload0
     *  = lv_dir_t direction). A fast flick pans; a slow drag still moves the cursor. */
    public static final int CHART_GESTURE = 160;
    // --- Phase 1: visual offsets & widget transforms (append-only) ---
    /** I32 px: visual X offset (preserves layout X; Compose offset / SwiftUI offset). */
    public static final int TRANSLATE_X        = 161;
    /** I32 px: visual Y offset (preserves layout Y). */
    public static final int TRANSLATE_Y        = 162;
    /** I32 0.1-degree units (e.g. 450 = 45.0 deg). */
    public static final int TRANSFORM_ROTATION = 163;
    /** I32 256 = 1.0x horizontal scale. */
    public static final int TRANSFORM_SCALE_X  = 164;
    /** I32 256 = 1.0x vertical scale. */
    public static final int TRANSFORM_SCALE_Y  = 165;
    /** I32 px or Layout.pct(): transform pivot X. */
    public static final int TRANSFORM_PIVOT_X  = 166;
    /** I32 px or Layout.pct(): transform pivot Y. */
    public static final int TRANSFORM_PIVOT_Y  = 167;
    // --- Phase 3: anchored popovers & widget-local pointer coordinates ---
    /** BLOB 16B: anchor_id u32 | align u8 | clamp u8 | pad u16 | ofs_x i32 | ofs_y i32. */
    public static final int ALIGN_TO           = 168;
    /** I32 0/1: report pointer events (PRESSED/PRESSING/RELEASED/CLICKED) in widget-local coords. */
    public static final int POINTER_LOCAL      = 169;
    // --- B1 (lesson 142): RichEdit font family (append-only) ---
    /** STR: FontRegistry name/chain for a RichEdit (default "mono"). */
    public static final int FONT_FAMILY        = 175;
    // --- B2 (lesson 143): incremental span editing (append-only) ---
    /** BLOB: index u16|argb u32|fontSize u16|flags u16|len u16|utf8. Replace span at
     *  index (index==count appends). Use {@link Display#spanAt}. */
    public static final int SPAN_SET_AT        = 176;
    /** I32 index: delete the span at index (shifts others). */
    public static final int SPAN_DELETE_AT     = 177;
    // --- B4 (lesson 145): cursor/selection overlay (append-only) ---
    /** BLOB 8B: line u16|col u16|flags u16(bit0=visible)|fontSize u16. C draws the
     *  caret from font metrics; moving the cursor emits ONLY this prop (no SPANS rebuild). */
    public static final int CURSOR_POS         = 178;
    /** BLOB: count u16|count*(line u16|colStart u16|colEnd u16). Selection highlights. */
    public static final int SELECTION_RECTS    = 179;
    /** B5 (lesson 146): I32 fontSize — pull advance/line_height (TYPE_FONT_METRICS record). */
    public static final int FONT_METRICS       = 180;
    /** B6 (lesson 155): I32 node id — native keyboard emits KEY events to this editor node
     *  (or {@link #KB_TARGET_FOCUSED} to auto-route to whichever widget holds focus). */
    public static final int KB_TARGET          = 181;
    /** Plan Item 1: sentinel for {@link #KB_TARGET} — auto-route to focused widget. */
    public static final int KB_TARGET_FOCUSED  = -1;
    /** Plan Item 4: I32 packed ARGB — native C current-line highlight band on RichEdit
     *  (alpha 0 = disabled, 1..255 = lv_opa_t). */
    public static final int CURRENT_LINE_BG    = 182;
    /** Plan Item 5: I32 {@link io.lvjb.ui.CursorShape} — OS pointer cursor on hover. */
    public static final int CURSOR_SHAPE       = 183;

    /** Encode an {@link #ALIGN_TO} descriptor blob. */
    public static byte[] alignTo(int anchorNodeId, int lvAlign, int ofsX, int ofsY, boolean clamp) {
        return java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(anchorNodeId)
                .put((byte) (lvAlign & 0xFF))
                .put((byte) (clamp ? 1 : 0))
                .putShort((short) 0)
                .putInt(ofsX)
                .putInt(ofsY)
                .array();
    }

    /** CHART_CURSOR descriptor: argb color + direction (LV_DIR_VER=12). */
    public static byte[] chartCursor(int argb, int dir) {
        return java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(argb).putInt(dir).array();
    }
    /** CHART_CURSOR_POINT descriptor: series index + point id (-1 detaches). */
    public static byte[] chartCursorPoint(int series, int pointId) {
        return java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(series).putInt(pointId).array();
    }
    /** CHART_CURSOR_POS descriptor: x/y relative to the chart plot. */
    public static byte[] chartCursorPos(int x, int y) {
        return java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(x).putInt(y).array();
    }
    /** CHART_CURSOR_STYLE descriptor: line width/opa/dash + point size/radius/opa. */
    public static byte[] chartCursorStyle(int lineWidth, int lineOpa, int dashWidth, int dashGap,
                                         int pointSize, int pointRadius, int pointOpa) {
        return java.nio.ByteBuffer.allocate(28).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(lineWidth).putInt(lineOpa).putInt(dashWidth).putInt(dashGap)
                .putInt(pointSize).putInt(pointRadius).putInt(pointOpa).array();
    }

    /** Scroll-by descriptor: raw pixel offsets, optional animation. */
    public static byte[] scrollTo(int dx, int dy, boolean anim) {
        return scrollBlob(dx, dy, anim ? 1 : 0);
    }

    /** Scroll-child-into-view descriptor: childNodeId is revealed by
     *  scrolling its ancestors. recursive climbs all scrollable ancestors
     *  (lv_obj_scroll_to_view_recursive). */
    public static byte[] scrollIntoView(int childNodeId, boolean recursive, boolean anim) {
        return scrollBlob(childNodeId, 0, (anim ? 1 : 0) | 2 | (recursive ? 4 : 0));
    }

    private static byte[] scrollBlob(int x, int y, int flags) {
        return java.nio.ByteBuffer.allocate(12)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(x).putInt(y).putInt(flags).array();
    }

    /** Buffer descriptor for {@link #CANVAS_BUFFER}. v1: ARGB8888 only. */
    public static byte[] canvasBuffer(int w, int h) {
        if (w <= 0 || h <= 0 || w > 4096 || h > 4096)
            throw new IllegalArgumentException("canvas size 1..4096");
        return java.nio.ByteBuffer.allocate(12)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put((byte) 1).put((byte) 0).putShort((short) 0)
                .putInt(w).putInt(h).array();
    }
}