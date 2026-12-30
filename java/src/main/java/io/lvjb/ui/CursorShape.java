package io.lvjb.ui;

/**
 * Plan Item 5: OS pointer cursor shapes applied on hover via {@link El#cursor(int)}
 * ({@link io.lvjb.runtime.PropId#CURSOR_SHAPE}). Wire values are append-only and
 * mapped in native port backends (Win32 / SDL; no-op on headless).
 */
public final class CursorShape {
    private CursorShape() {}

    public static final int DEFAULT     = 0;
    public static final int POINTER     = 1;
    public static final int TEXT        = 2;
    public static final int MOVE        = 3;
    public static final int EW_RESIZE   = 4;
    public static final int NS_RESIZE   = 5;
    public static final int CROSSHAIR   = 6;
    public static final int NOT_ALLOWED = 7;
}
