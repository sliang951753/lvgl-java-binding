package io.lvjb.demo.editor.syntax;

/**
 * Lesson 156: the VSCode "Dark+" theme palette (default dark theme), shared by the
 * language highlighters. Values are packed ARGB. Keeping them in one place lets the
 * editor demo and any host app reuse the exact VSCode look.
 */
public final class DarkPlus {
    private DarkPlus() {}
    public static final int TEXT       = 0xFFD4D4D4; // editor foreground
    public static final int KEYWORD    = 0xFF569CD6; // blue (public, int, return, def, ...)
    public static final int CONTROL    = 0xFFC586C0; // purple (if, else, for, return, ...)
    public static final int TYPE       = 0xFF4EC9B0; // teal (String, List, class names)
    public static final int STRING     = 0xFFCE9178; // orange
    public static final int COMMENT    = 0xFF6A9955; // green (italic)
    public static final int NUMBER     = 0xFFB5CEA8; // light green
    public static final int PREPROC    = 0xFFC586C0; // purple (#include, #define)
    public static final int VARIABLE   = 0xFF9CDCFE; // light blue ($VAR, attributes)
    public static final int TAG        = 0xFF569CD6; // blue (html tag names)
    public static final int DECORATOR  = 0xFFDCDCAA; // yellow (@override, fn names)

    // VSCode chrome (used by the demo layout)
    public static final int EDITOR_BG     = 0xFF1E1E1E;
    public static final int SIDEBAR_BG    = 0xFF252526;
    public static final int ACTIVITY_BG   = 0xFF333333;
    public static final int TITLEBAR_BG   = 0xFF3C3C3C;
    public static final int STATUSBAR_BG  = 0xFF007ACC;
    public static final int TAB_ACTIVE_BG = 0xFF1E1E1E;
    public static final int TAB_IDLE_BG   = 0xFF2D2D2D;
    public static final int LINENUM       = 0xFF858585;
    public static final int LINENUM_ACT   = 0xFFC6C6C6;
    public static final int BORDER        = 0xFF474747;
}