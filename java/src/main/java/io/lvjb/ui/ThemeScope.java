package io.lvjb.ui;

import java.util.function.Supplier;

/**
 * Implicit theme context (review r4 architecture) — the Compose
 * {@code MaterialTheme} / SwiftUI {@code @Environment(\.colorScheme)}
 * analog, built on {@link CompositionLocal}.
 *
 * <p>A subtree declares its theme locally; descendants read it without
 * prop-drilling. This is what expresses "dark sidebar, light main content"
 * in one tree:
 *
 * <pre>{@code
 * El.row().children(
 *     ThemeScope.provide(Theme.DARK, () -> sidebar()),   // dark here
 *     mainContent());                                    // light (default)
 *
 * // inside any component below a provider:
 * Theme t = ThemeScope.current();
 * El.box().bgColor(t.bg).children(El.label().textColor(t.text)...);
 * }</pre>
 *
 * <p>The default is {@link Theme#LIGHT}. Providers nest and shadow; a
 * provider runs its subtree inline (no state isolation) and descendant
 * scopes inherit the value (see {@link CompositionLocal}).
 */
public final class ThemeScope {
    /** The underlying context key; expose for advanced composition. */
    public static final CompositionLocal<Theme> LOCAL =
            new CompositionLocal<>(() -> Theme.LIGHT);

    private ThemeScope() {}

    /** The nearest provided theme, or {@link Theme#LIGHT} by default. */
    public static Theme current() {
        return LOCAL.current();
    }

    /** Provide a theme to a subtree. */
    public static El provide(Theme theme, Supplier<El> subtree) {
        return LOCAL.provide(theme, subtree);
    }
}
