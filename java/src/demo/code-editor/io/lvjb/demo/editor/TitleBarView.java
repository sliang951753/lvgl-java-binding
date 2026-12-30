package io.lvjb.demo.editor;

import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Unified Title Bar (38px): top-left menu bar, centered Command Center
 * search pill (triggers Command Palette), theme quick toggle, and window controls.
 */
public final class TitleBarView {
    private TitleBarView() {}

    public static final String[] MENUS = {"File", "Edit", "Selection", "View", "Go", "Run", "Terminal", "Help"};
    public static final int[] MENU_X   = {10, 48, 86, 152, 194, 228, 266, 328};
    public static final int[] MENU_W   = {36, 36, 64, 40, 32, 36, 60, 40};

    public static El render(EditorState s, Consumer<EditorIntent> dispatch, int W, FluentTokens t) {
        List<El> kids = new ArrayList<>();

        // Left: Fluent UI 2 menu buttons (distinct Light/Dark open pill)
        for (int i = 0; i < MENUS.length; i++) {
            final String name = MENUS[i];
            boolean open = name.equals(s.openMenu);
            kids.add(El.button().x(MENU_X[i]).y(5).width(MENU_W[i]).height(28)
                    .bgColor(open ? (t.dark ? t.fillControlHover : t.surfaceCard) : t.surfaceBase)
                    .borderWidth(open ? 1 : 0).borderColor(t.strokeFlyout)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ToggleMenu(name)))
                    .children(FluentTokens.uiLabel(name, 12, open ? t.textPrimary : t.textSecondary)
                            .align(LvAlign.CENTER)));
        }

        // Center: Fluent Command Center search pill (min 280, max 460)
        int cmdW = Math.max(280, Math.min(460, W - 560));
        int cmdX = Math.max(380, (W - cmdW) / 2);
        String activeName = s.activeDoc() != null ? s.activeDoc().name : "lvjb-editor";
        String cmdText = activeName + "  -  Search files or commands...";
        kids.add(El.button().x(cmdX).y(5).width(cmdW).height(28)
                .bgColor(t.surfaceInput)
                .borderWidth(1).borderColor(t.strokeInput)
                .radius(6).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.OpenCommandPalette("")))
                .children(
                        FluentTokens.icon(FluentTokens.IC_SEARCH, 11, t.textSecondary)
                                .x(10).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(cmdText, 12, t.textSecondary)
                                .x(28).y(0).align(LvAlign.LEFT_MID)));

        // Right: Dark/Light theme toggle + Find quick trigger + Window controls
        int rightX = W - 182;
        kids.add(El.button().x(rightX).y(5).width(32).height(28)
                .bgColor(t.surfaceBase).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.OpenFind(false)))
                .children(FluentTokens.icon(FluentTokens.IC_SEARCH, 12, t.textSecondary).align(LvAlign.CENTER)));

        kids.add(El.button().x(rightX + 34).y(5).width(32).height(28)
                .bgColor(t.surfaceBase).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleTheme()))
                .children(FluentTokens.icon(s.darkMode ? FluentTokens.IC_SUN : FluentTokens.IC_MOON,
                        13, t.accentPrimary).align(LvAlign.CENTER)));

        kids.add(winBtn(FluentTokens.IC_MIN, rightX + 74, t.surfaceBase, t.textSecondary,
                () -> dispatch.accept(new EditorIntent.MenuAction("minimize"))));
        kids.add(winBtn(FluentTokens.IC_MAX, rightX + 108, t.surfaceBase, t.textSecondary,
                () -> dispatch.accept(new EditorIntent.MenuAction("maximize"))));
        kids.add(winBtn(FluentTokens.IC_CLOSE, rightX + 142, t.surfaceBase, t.textSecondary,
                () -> dispatch.accept(new EditorIntent.MenuAction("closeApp"))));

        return El.box().x(0).y(0).width(W).height(FluentTokens.TITLE_H)
                .bgColor(t.surfaceBase).borderWidth(0).radius(0).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El winBtn(String glyph, int x, int bg, int fg, El.Handler onClick) {
        return El.button().x(x).y(5).width(32).height(28)
                .bgColor(bg).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(onClick)
                .children(FluentTokens.icon(glyph, 11, fg).align(LvAlign.CENTER));
    }
}
