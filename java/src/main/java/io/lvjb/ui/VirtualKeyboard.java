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
    /** Plan Item 2: draggable overlay position (Integer.MIN_VALUE = default bottom-center). */
    public final State<Integer> posX = State.of(Integer.MIN_VALUE);
    public final State<Integer> posY = State.of(Integer.MIN_VALUE);
    private boolean dragging = false;
    private int dragOffX = 0, dragOffY = 0;

    private static final byte[] NO_SHADOW = io.lvjb.runtime.StyleDescriptor.shadow(
            0, 0, 0, 0, io.lvjb.runtime.Color.of(0), 0);

    /** Maximum keyboard dock dimensions (caps keycap width ~68px x 10 cols and height ~52px x 4 rows
     *  so the keyboard never stretches awkwardly on wide/ultrawide monitors). */
    public static final int MAX_DOCK_W = 720;
    public static final int MAX_DOCK_H = 220;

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
        int w = Math.min(width, MAX_DOCK_W);
        int h = Math.min(height, MAX_DOCK_H);
        // Floating + bottom-mid align matches the proven WidgetsDemo keyboard setup;
        // fontSize gives the internal buttons a valid inherited text font (lesson 155).
        return El.keyboard().width(w).height(h).fontSize(16)
                .floating(true).align(io.lvjb.generated.LvAlign.BOTTOM_MID)
                .kbTarget(targetNodeId).kbMode(mode.get());
    }

    /**
     * Plan Item 1: render the native keyboard auto-routing to whichever widget currently
     * holds focus (textarea directly in C, RichEdit/other via LV_EVENT_KEY).
     */
    public El renderFocused(int width, int height) {
        int w = Math.min(width, MAX_DOCK_W);
        int h = Math.min(height, MAX_DOCK_H);
        return El.keyboard().width(w).height(h).fontSize(16)
                .floating(true).align(io.lvjb.generated.LvAlign.BOTTOM_MID)
                .kbTargetFocused().kbMode(mode.get());
    }

    /**
     * Plan Item 2: render a reusable, touch- and mouse-draggable floating virtual keyboard
     * card clamped within {@code [4..viewportW-width-4, minY..maxBottomY]}.
     * Uses {@link El#kbTargetFocused()} when {@code targetNodeId == PropId.KB_TARGET_FOCUSED}.
     */
    public El renderDraggable(int viewportW, int viewportH, int width, int kbHeight,
                              int minY, int maxBottomY, int targetNodeId,
                              int cardBg, int headerBg, int borderColor, int textColor,
                              El.Handler onClose) {
        width = Math.min(width, MAX_DOCK_W);
        kbHeight = Math.min(kbHeight, MAX_DOCK_H);
        int headerH = 30;
        int totalH = headerH + kbHeight + 2;
        int maxX = Math.max(4, viewportW - width - 4);
        int maxY = Math.max(minY, maxBottomY - totalH);
        int defX = Math.max(4, (viewportW - width) / 2);
        int defY = maxY;
        int rx = posX.get();
        int ry = posY.get();
        final int cx = Math.max(4, Math.min(maxX, rx == Integer.MIN_VALUE ? defX : rx));
        final int cy = Math.max(minY, Math.min(maxY, ry == Integer.MIN_VALUE ? defY : ry));

        El dragBar = El.box().x(0).y(0).width(Math.max(40, width - 36)).height(headerH)
                .bgColor(headerBg).borderWidth(0).radius(0).padAll(0)
                .clickable(true).scrollable(false).cursor(CursorShape.MOVE)
                .onValue(io.lvjb.runtime.EventMask.PRESSED, (sx, sy) -> {
                    if (sx >= 0 && sy >= 0) {
                        dragging = true;
                        dragOffX = sx - cx;
                        dragOffY = sy - cy;
                    }
                })
                .onValue(io.lvjb.runtime.EventMask.PRESSING, (sx, sy) -> {
                    if (!dragging || sx < 0 || sy < 0) return;
                    int nx = Math.max(4, Math.min(maxX, sx - dragOffX));
                    int ny = Math.max(minY, Math.min(maxY, sy - dragOffY));
                    if (nx != posX.get()) posX.set(nx);
                    if (ny != posY.get()) posY.set(ny);
                })
                .onValue(io.lvjb.runtime.EventMask.RELEASED, (sx, sy) -> dragging = false)
                .children(
                        El.box().x(12).y(13).width(28).height(4).bgColor(textColor).opa(140)
                                .borderWidth(0).radius(2).padAll(0).clickable(false),
                        El.label().x(48).y(0).align(io.lvjb.generated.LvAlign.LEFT_MID)
                                .text("Virtual Keyboard  (Drag to move)").fontSize(12).textColor(textColor));

        El closeBtn = El.button().shadow(NO_SHADOW).x(width - 34).y(3).width(28).height(24)
                .bgColor(headerBg).borderWidth(0).radius(4).padAll(0).cursor(CursorShape.POINTER)
                .onClicked(onClose != null ? onClose : () -> visible.set(false))
                .children(El.label().text("x").fontSize(12).textColor(textColor)
                        .align(io.lvjb.generated.LvAlign.CENTER));

        El kb = El.keyboard().width(width - 2).height(kbHeight).fontSize(16)
                .floating(true).align(io.lvjb.generated.LvAlign.BOTTOM_MID)
                .kbTarget(targetNodeId).kbMode(mode.get());

        return El.box().x(cx).y(cy).width(width).height(totalH)
                .bgColor(cardBg).borderWidth(1).borderColor(borderColor)
                .radius(8).padAll(0).scrollable(false)
                .children(dragBar, closeBtn, kb);
    }
}
