package io.lvjb.ui.draw;

import io.lvjb.runtime.Color;

/**
 * Text paint style (U1c). Two font modes:
 * - built-in montserrat size id (12/14/16/18/20/24/28) — no setup needed;
 * - bound TTF: the canvas element's fontName (FontRegistry) is sent as
 *   the node's FONT prop; drawText then uses the FONT_BOUND 0x80 flag.
 * align: LvTextAlign value (LEFT=0, CENTER=1, RIGHT=2).
 */
public final class TextStyle {
    public final int montserratSize;    // 0 = use bound TTF
    public final int align;
    public final Color color;

    private TextStyle(int montserratSize, int align, Color color) {
        this.montserratSize = montserratSize;
        this.align = align;
        this.color = color;
    }

    /** Built-in font. sizeId: 12/14/16/18/20/24/28. */
    public static TextStyle builtin(int sizeId, int argb) {
        switch (sizeId) {
            case 12: case 14: case 16: case 18: case 20: case 24: case 28: break;
            default: throw new IllegalArgumentException("montserrat size " + sizeId);
        }
        return new TextStyle(sizeId, 0, Color.of(argb));
    }

    /** Node-bound TTF (canvas element must carry fontName + fontSize). */
    public static TextStyle bound(int argb) {
        return new TextStyle(0, 0, Color.of(argb));
    }

    public TextStyle align(int lvTextAlign) {
        if (lvTextAlign < 0 || lvTextAlign > 2) throw new IllegalArgumentException("align 0..2");
        return new TextStyle(montserratSize, lvTextAlign, color);
    }
}