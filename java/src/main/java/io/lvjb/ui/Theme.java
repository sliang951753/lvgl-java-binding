package io.lvjb.ui;

/**
 * Immutable theme token (review r4 architecture). A small bundle of
 * semantic color tokens a component reads to style itself. Tokens are
 * values, not side effects: a subtree picks them up implicitly through
 * {@link ThemeScope} rather than calling a global theme setter from the
 * view layer.
 *
 * <p>For LVGL shared-style re-skinning, a token can also name StyleSlots
 * (see StateStore.setStyle / THEME_SET); the colors here are the minimal
 * semantic set used by the ThemeScope example.
 */
public final class Theme {
    public final String name;
    public final int bg;        // ARGB surface color
    public final int text;      // ARGB primary text color
    public final int accent;    // ARGB accent color

    public Theme(String name, int bg, int text, int accent) {
        this.name = name;
        this.bg = bg;
        this.text = text;
        this.accent = accent;
    }

    public static final Theme LIGHT =
            new Theme("light", 0xFFFFFFFF, 0xFF202024, 0xFF2196F3);
    public static final Theme DARK =
            new Theme("dark", 0xFF1E1E28, 0xFFF0F0F5, 0xFF64B5F6);

    @Override public String toString() { return "Theme(" + name + ")"; }
}
