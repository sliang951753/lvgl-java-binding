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
    BUTTONMATRIX(16),
    // W2: navigation (append-only). TAB_PAGE/TILE are container kinds:
    // CREATE materializes the internal lv object under the Java node id.
    // Ids 19/20/23/24 reserved (list/menu/win deprecated upstream -> T2).
    TAB_PAGE(17),
    TILE(18),
    TABVIEW(21),
    TILEVIEW(22),
    MSGBOX(25),
    CALENDAR(26),
    // W3: data display (append-only)
    CHART(27),
    TABLE(28),
    SCALE(29),
    SPAN(30),
    ARCLABEL(31),
    LED(32),
    SPINNER(33),
    // W4: media & code widgets (append-only)
    ANIMIMAGE(34),
    IMAGEBUTTON(35),
    QRCODE(36),
    BARCODE(37),
    GIF(38),
    LOTTIE(39),
    // D2: buffered draw target (append-only). Reuses DISPLAY_LIST; the C
    // side renders into an owned ARGB8888 buffer (CANVAS_BUFFER first).
    CANVAS(40),
    // B1 (lesson 142): editable rich-text extending native spangroup (append-only).
    RICHEDIT(41);

    public final int wire;

    WidgetType(int wire) { this.wire = wire; }

    public static WidgetType fromWire(int w) {
        for (WidgetType t : values()) if (t.wire == w) return t;
        throw new IllegalArgumentException("unknown widget type wire: " + w);
    }
}