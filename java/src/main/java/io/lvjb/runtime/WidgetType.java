package io.lvjb.runtime;

/**
 * Binding-level widget types. Stable across LVGL upgrades; the C applier
 * maps these to lv_*_create calls. Values are the wire format (u16).
 */
public enum WidgetType {
    OBJ(0),
    LABEL(1),
    BUTTON(2),
    SLIDER(3),
    ARC(4),
    BAR(5),
    SWITCH(6),
    CHECKBOX(7),
    IMAGE(8),
    LINE(9),
    VECTOR(10),
    // W1: form widgets (append-only)
    DROPDOWN(11),
    TEXTAREA(12),
    KEYBOARD(13),
    ROLLER(14),
    SPINBOX(15),
    BUTTONMATRIX(16);

    public final int wire;

    WidgetType(int wire) { this.wire = wire; }

    public static WidgetType fromWire(int w) {
        for (WidgetType t : values()) if (t.wire == w) return t;
        throw new IllegalArgumentException("unknown widget type wire: " + w);
    }
}