package io.lvjb.ui;

/**
 * Standard LVGL keypad / keyboard codes delivered via {@link El#onKey}
 * ({@code EventMask.KEY}, mirrors {@code lv_key_t}).
 */
public final class KeyCode {
    private KeyCode() {}

    public static final int HOME      = 2;
    public static final int END       = 3;
    public static final int BACKSPACE = 8;
    public static final int NEXT      = 9;   // Tab
    public static final int ENTER     = 10;
    public static final int PREV      = 11;  // Shift+Tab
    public static final int UP        = 17;
    public static final int DOWN      = 18;
    public static final int RIGHT     = 19;
    public static final int LEFT      = 20;
    public static final int ESC       = 27;
    public static final int DEL       = 127;
}
