package io.lvjb.ui;

import io.lvjb.generated.LvKeyboardMode;

/**
 * B6 (lesson 155): on-screen keyboard — a thin, State-driven wrapper around LVGL's
 * native {@code lv_keyboard} (方案 B). LVGL owns the key layout, layer switching
 * (lower/upper/special/number) and shift; the binding's C side attaches an extra
 * event callback that translates each pressed button to a key code and emits it
 * through the existing KEY event pipeline to {@code targetNodeId} (the RichEdit
 * editor node). Zero C&rarr;Java upcall, public-API-only, no LVGL source edits, no
 * textarea required.
 *
 * <p>Java only owns <em>visibility</em> and the initial <em>mode</em> (both {@link State}s,
 * so the host re-renders reactively). The keyboard is an optional feature: show it by
 * flipping {@link #visible}; the editor's read-only mode independently blocks edits.
 *
 * <p>The native close/keyboard/OK buttons emit {@link KeyCode#ESC}; the host hides the
 * tray on ESC.
 */
public final class VirtualKeyboard {
    /** Whether the keyboard tray is shown (optional feature). */
    public final State<Boolean> visible = State.of(false);
    /** Initial native layout mode ({@link LvKeyboardMode}); LVGL switches layers itself. */
    public final State<Integer> mode = State.of(LvKeyboardMode.MODE_TEXT_LOWER);

    /** Convenience layer constants (mirror {@link LvKeyboardMode}). */
    public static final int LETTERS = LvKeyboardMode.MODE_TEXT_LOWER;
    public static final int UPPER = LvKeyboardMode.MODE_TEXT_UPPER;
    public static final int SYMBOL = LvKeyboardMode.MODE_SPECIAL;
    public static final int NUMBER = LvKeyboardMode.MODE_NUMBER;

    /**
     * Render the native keyboard tray routed to {@code targetNodeId}.
     *
     * @param width        tray width in px
     * @param height       tray height in px
     * @param targetNodeId editor node that receives the KEY events
     */
    public El render(int width, int height, int targetNodeId) {
        // Floating + bottom-mid align matches the proven WidgetsDemo keyboard setup;
        // fontSize gives the internal buttons a valid inherited text font (lesson 155).
        return El.keyboard().width(width).height(height).fontSize(16)
                .floating(true).align(io.lvjb.generated.LvAlign.BOTTOM_MID)
                .kbTarget(targetNodeId).kbMode(mode.get());
    }
}
