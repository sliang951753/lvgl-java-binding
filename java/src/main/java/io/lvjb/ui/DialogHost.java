package io.lvjb.ui;

import io.lvjb.generated.LvAlign;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Reusable modal dialog host — the Jetpack Compose {@code Dialog} analog.
 *
 * <p>Renders a full-screen floating translucent scrim that blocks background
 * clicks, invokes {@code onDismiss} when the scrim is tapped, and centers the
 * modal content with smooth enter/exit transitions. Optionally isolates
 * keyboard/encoder focus via {@link FocusGroupScope}.
 */
public final class DialogHost {

    public static final int DEFAULT_SCRIM_ARGB = 0x88000000;
    private static final AnimTimeline SCRIM_ENTER = AnimTimeline.fadeIn(140);
    private static final TransitionSpec SCRIM_EXIT = TransitionSpec.opacity(120);
    private static final AnimTimeline CARD_ENTER = AnimTimeline.fadeSlideY(12, 160);

    private DialogHost() {}

    /** Show a modal overlay when {@code visible} is true, with default dark scrim. */
    public static El show(boolean visible, El.Handler onDismiss, Supplier<El> content) {
        return show(visible, DEFAULT_SCRIM_ARGB, 0, onDismiss, null, content);
    }

    /** Show a modal overlay with custom scrim color. */
    public static El show(boolean visible, int scrimArgb, El.Handler onDismiss, Supplier<El> content) {
        return show(visible, scrimArgb, 0, onDismiss, null, content);
    }

    /**
     * Show a modal overlay with optional {@link FocusGroupScope} isolation
     * ({@code focusGroupId > 0} pushes a dedicated focus group while open).
     * Pressing {@link KeyCode#ESC} invokes {@code onDismiss}.
     */
    public static El show(boolean visible, int scrimArgb, int focusGroupId,
                          El.Handler onDismiss, Supplier<El> content) {
        return show(visible, scrimArgb, focusGroupId, onDismiss, null, content);
    }

    /**
     * Show a modal overlay with optional {@link FocusGroupScope} isolation and
     * keyboard shortcuts ({@link KeyCode#ESC} invokes {@code onDismiss},
     * {@link KeyCode#ENTER} invokes {@code onConfirm}).
     */
    public static El show(boolean visible, int scrimArgb, int focusGroupId,
                          El.Handler onDismiss, El.Handler onConfirm, Supplier<El> content) {
        Objects.requireNonNull(content, "content");
        if (!visible) return null;
        Supplier<El> buildScrim = () -> {
            El inner = content.get();
            El scrim = El.stack()
                    .fillMaxSize()
                    .floating(true)
                    .align(LvAlign.CENTER)
                    .padAll(0)
                    .radius(0)
                    .borderWidth(0)
                    .bgColor(scrimArgb)
                    .clickable(true)
                    .scrollable(false)
                    .scrollbarMode(0)
                    .enterAnimation(SCRIM_ENTER)
                    .transition(SCRIM_EXIT)
                    .children(inner);
            if (onDismiss != null) {
                scrim = scrim.onClicked(onDismiss).onCancel(onDismiss);
            }
            if (onDismiss != null || onConfirm != null) {
                scrim = scrim.onKey(k -> {
                    if (k == KeyCode.ESC && onDismiss != null) onDismiss.onEvent();
                    else if (k == KeyCode.ENTER && onConfirm != null) onConfirm.onEvent();
                });
            }
            return scrim;
        };
        return focusGroupId > 0
                ? FocusGroupScope.provide(focusGroupId, buildScrim)
                : buildScrim.get();
    }

    /**
     * Convenience themed dialog card container centered inside {@link #show}.
     * Marks itself clickable so taps inside the card do not bubble to the scrim.
     */
    public static El card(int widthPx, El... children) {
        Theme t = ThemeScope.current();
        boolean dark = isDark(t.bg);
        int surface = dark ? 0xFF2B2B30 : 0xFFFFFFFF;
        int border = dark ? 0xFF42424A : 0xFFE0E0E4;
        return El.column(12)
                .width(widthPx)
                .wrapContentHeight()
                .padAll(20)
                .radius(10)
                .align(LvAlign.CENTER)
                .bgColor(surface)
                .borderWidth(1)
                .borderColor(border)
                .shadow(28, 0, 10, 0, 0xFF000000, 115)
                .clickable(true)
                .scrollable(false)
                .scrollbarMode(0)
                .enterAnimation(CARD_ENTER)
                .children(children);
    }

    private static boolean isDark(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) < 128_000;
    }
}
