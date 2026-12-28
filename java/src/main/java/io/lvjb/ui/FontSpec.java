package io.lvjb.ui;

import io.lvjb.runtime.FontRegistry;

import java.util.Arrays;

/**
 * Immutable, strongly-typed TTF font descriptor for {@link El#font(FontSpec)}.
 * Prevents confusing a font wire blob with animation or shadow {@code byte[]} arrays.
 */
public final class FontSpec {

    public static final int NORMAL = FontRegistry.STYLE_NORMAL;
    public static final int ITALIC = FontRegistry.STYLE_ITALIC;
    public static final int BOLD   = FontRegistry.STYLE_BOLD;

    private final byte[] wire;

    private FontSpec(byte[] wire) {
        this.wire = wire;
    }

    public static FontSpec of(String family, int sizePx, int style, String... fallbacks) {
        return new FontSpec(FontRegistry.font(family, sizePx, style, FontRegistry.KERNING_NORMAL, fallbacks));
    }

    public static FontSpec regular(String family, int sizePx, String... fallbacks) {
        return of(family, sizePx, NORMAL, fallbacks);
    }

    public static FontSpec bold(String family, int sizePx, String... fallbacks) {
        return of(family, sizePx, BOLD, fallbacks);
    }

    public static FontSpec italic(String family, int sizePx, String... fallbacks) {
        return of(family, sizePx, ITALIC, fallbacks);
    }

    byte[] wire() {
        return wire;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof FontSpec && Arrays.equals(wire, ((FontSpec) o).wire));
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(wire);
    }
}
