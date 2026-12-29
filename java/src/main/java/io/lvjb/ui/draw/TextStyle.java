package io.lvjb.ui.draw;

import io.lvjb.runtime.Color;

/**
 * Text paint style (U1c + Phase 2). Three font modes:
 * <ul>
 *   <li>{@link #builtin(int, int)}: built-in Montserrat size id (12/14/16/18/20/24/28);</li>
 *   <li>{@link #bound(int)}: canvas node's bound TTF ({@code PropId.FONT});</li>
 *   <li>{@link #ttf(int, int, String...)}: arbitrary pixel-size TTF with fallback chain
 *       (e.g. {@code TextStyle.ttf(48, 0xFF000000, "sans", "cjk")}) — honors
 *       {@link DrawScope#withTransform} (translate/rotate/scale).</li>
 * </ul>
 * align: LvTextAlign value (LEFT=0, CENTER=1, RIGHT=2).
 */
public final class TextStyle {
    public final int montserratSize;    // 0 = use bound TTF or fontFamily
    public final int align;
    public final Color color;
    /** Comma-separated FontRegistry names/aliases (null for builtin/bound). */
    public final String fontFamily;
    /** Arbitrary pixel size for TTF mode (0 for builtin/bound). */
    public final int fontSize;
    /** FreeType style flags (bit0=ITALIC, bit1=BOLD). */
    public final int fontStyle;

    private TextStyle(int montserratSize, int align, Color color,
                      String fontFamily, int fontSize, int fontStyle) {
        this.montserratSize = montserratSize;
        this.align = align;
        this.color = color;
        this.fontFamily = fontFamily;
        this.fontSize = fontSize;
        this.fontStyle = fontStyle;
    }

    /** Built-in font. sizeId: 12/14/16/18/20/24/28. */
    public static TextStyle builtin(int sizeId, int argb) {
        switch (sizeId) {
            case 12: case 14: case 16: case 18: case 20: case 24: case 28: break;
            default: throw new IllegalArgumentException("montserrat size " + sizeId);
        }
        return new TextStyle(sizeId, 0, Color.of(argb), null, 0, 0);
    }

    /** Node-bound TTF (canvas element must carry fontName + fontSize). */
    public static TextStyle bound(int argb) {
        return new TextStyle(0, 0, Color.of(argb), null, 0, 0);
    }

    /** Arbitrary-size TTF with ordered fallback chain (registered FontRegistry names/aliases). */
    public static TextStyle ttf(int sizePx, int argb, String... fontNames) {
        if (sizePx <= 0 || sizePx > 0xFFFF) throw new IllegalArgumentException("sizePx 1..65535");
        if (fontNames == null || fontNames.length == 0)
            throw new IllegalArgumentException("at least one font name required");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fontNames.length; i++) {
            if (fontNames[i] == null || fontNames[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(fontNames[i]);
        }
        if (sb.length() == 0) throw new IllegalArgumentException("empty font names");
        return new TextStyle(0, 0, Color.of(argb), sb.toString(), sizePx, 0);
    }

    public TextStyle align(int lvTextAlign) {
        if (lvTextAlign < 0 || lvTextAlign > 2) throw new IllegalArgumentException("align 0..2");
        return new TextStyle(montserratSize, lvTextAlign, color, fontFamily, fontSize, fontStyle);
    }

    public TextStyle bold() {
        return new TextStyle(montserratSize, align, color, fontFamily, fontSize, fontStyle | 2);
    }

    public TextStyle italic() {
        return new TextStyle(montserratSize, align, color, fontFamily, fontSize, fontStyle | 1);
    }
}