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
    // --- A1' (append-only): animation lifecycle (TYPE_ANIM records).
    // Binding-synthetic codes, NOT LvEventCode values: ANIM_READY = reached
    // the declared target / timeline end (payload0 = PropId, 0 = timeline);
    // ANIM_CANCEL = retargeted / policy removed / node deleted.
    public static final int ANIM_READY    = 1 << 12; // Transition lifecycle
    public static final int ANIM_CANCEL   = 1 << 13;
    // --- D0 (append-only): declarative foundations ---
    /** Layout size feedback for self-drawn canvases (TYPE_SIZE records;
     *  payload0 = current width, payload1 = current height). Java-set
     *  sizes are suppressed as echoes inside the apply window; only
     *  layout-computed sizes arrive. Coalescible (drop-newest). */
    public static final int SIZE_CHANGED  = 1 << 14; // LvEventCode.SIZE_CHANGED
    /** Continuous pointer stream while pressed (TYPE_INPUT, payload =
     *  point). Coalescible (drop-newest): intermediate moves may be
     *  dropped under ring pressure; PRESSED/RELEASED always land. */
    public static final int PRESSING      = 1 << 15; // LvEventCode.PRESSING
    /** Scroll feedback (TYPE_SCROLL records; payload0/1 = scroll_x/y of
     *  the scrolled object). Content-anchored overlays subtract these —
     *  lv_chart draw_series_line does x_ofs -= scroll_left. Coalescible. */
    public static final int SCROLL        = 1 << 16; // LvEventCode.SCROLL

    /** LVGL event code for a single-bit mask; -1 if not exactly one bit.
     *  A1' ANIM_* bits map to BINDING-synthetic TYPE_ANIM codes (1/2),
     *  not LvEventCode values — EventDispatcher routes on them the same
     *  way because the codes live in a disjoint numeric space. */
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
            case ANIM_READY:    return EventRecord.ANIM_READY;
            case ANIM_CANCEL:   return EventRecord.ANIM_CANCEL;
            case SIZE_CHANGED:  return LvEventCode.SIZE_CHANGED;
            case PRESSING:      return LvEventCode.PRESSING;
            case SCROLL:        return LvEventCode.SCROLL;
            default:            return -1;
        }
    }
}