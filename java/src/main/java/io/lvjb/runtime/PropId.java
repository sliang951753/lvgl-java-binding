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
}