package io.lvjb.runtime;

/**
 * Packed ARGB color, {@code java.base}-only replacement for java.awt.Color.
 * Layout: 0xAARRGGBB. Immutable value type.
 */
public final class Color {
    public final int argb;

    private Color(int argb) { this.argb = argb; }

    public static Color of(int argb) { return new Color(argb); }

    public static Color rgb(int r, int g, int b) {
        return new Color(0xFF000000 | (check(r) << 16) | (check(g) << 8) | check(b));
    }

    public static Color rgba(int r, int g, int b, int a) {
        return new Color((check(a) << 24) | (check(r) << 16) | (check(g) << 8) | check(b));
    }

    public int alpha() { return (argb >>> 24) & 0xFF; }
    public int red()   { return (argb >>> 16) & 0xFF; }
    public int green() { return (argb >>> 8) & 0xFF; }
    public int blue()  { return argb & 0xFF; }

    /** LVGL lv_color32_t wire order is BGRA in memory; batch sends raw ARGB u32. */
    public int toBatchU32() { return argb; }

    private static int check(int c) {
        if (c < 0 || c > 255) throw new IllegalArgumentException("channel out of range: " + c);
        return c;
    }

    @Override public boolean equals(Object o) {
        return o instanceof Color && ((Color) o).argb == argb;
    }
    @Override public int hashCode() { return argb; }
    @Override public String toString() { return String.format("#%08X", argb); }
}