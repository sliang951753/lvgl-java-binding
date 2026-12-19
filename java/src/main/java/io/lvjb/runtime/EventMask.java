package io.lvjb.runtime;

import io.lvjb.generated.LvEventCode;

/**
 * Subscribable event subset. The batch event_mask uses one bit per constant
 * here (BIT index, not the LVGL code). C maps bit -> lv_event_code_t via a
 * generated table, so adding entries only appends bits.
 */
public final class EventMask {
    private EventMask() {}

    public static final int CLICKED       = 1 << 0;  // LvEventCode.CLICKED
    public static final int PRESSED       = 1 << 1;  // LvEventCode.PRESSED
    public static final int RELEASED      = 1 << 2;  // LvEventCode.RELEASED
    public static final int VALUE_CHANGED = 1 << 3;  // LvEventCode.VALUE_CHANGED
    public static final int LONG_PRESSED  = 1 << 4;  // LvEventCode.LONG_PRESSED
    public static final int KEY           = 1 << 5;  // LvEventCode.KEY
    public static final int FOCUSED       = 1 << 6;  // LvEventCode.FOCUSED
    public static final int DEFOCUSED     = 1 << 7;  // LvEventCode.DEFOCUSED
    public static final int CHECKED       = 1 << 8;  // LvEventCode.CHECKED
    public static final int UNCHECKED     = 1 << 9;  // LvEventCode.UNCHECKED
    // --- W1 (append-only) ---
    public static final int READY         = 1 << 10; // LvEventCode.READY
    public static final int CANCEL        = 1 << 11; // LvEventCode.CANCEL

    /** LVGL event code for a single-bit mask; -1 if not exactly one bit. */
    public static int toLvEventCode(int singleBit) {
        switch (singleBit) {
            case CLICKED:       return LvEventCode.CLICKED;
            case PRESSED:       return LvEventCode.PRESSED;
            case RELEASED:      return LvEventCode.RELEASED;
            case VALUE_CHANGED: return LvEventCode.VALUE_CHANGED;
            case LONG_PRESSED:  return LvEventCode.LONG_PRESSED;
            case KEY:           return LvEventCode.KEY;
            case FOCUSED:       return LvEventCode.FOCUSED;
            case DEFOCUSED:     return LvEventCode.DEFOCUSED;
            case CHECKED:       return LvEventCode.CHECKED;
            case UNCHECKED:     return LvEventCode.UNCHECKED;
            case READY:         return LvEventCode.READY;
            case CANCEL:        return LvEventCode.CANCEL;
            default:            return -1;
        }
    }
}