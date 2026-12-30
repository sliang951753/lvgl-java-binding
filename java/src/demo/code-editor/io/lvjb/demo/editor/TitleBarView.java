package io.lvjb.demo.editor;

import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Unified Title Bar (44px): scaled menu bar, centered Command Center
 * search pill (triggers Command Palette), Find &amp; Dark/Light theme quick toggles.
 * Native OS window frame provides minimize/maximize/close controls.
 */
public final class TitleBarView {
    private TitleBarView() {}

    public static final String[] MENUS = {"File", "Edit", "Selection", "View", "Go", "Run", "Terminal", "Help"};
    public static final int[] MENU_X   = {12, 54, 96, 174, 222, 260, 304, 376};
    public static final int[] MENU_W   = {40, 40, 76, 46, 36, 42, 70, 46};

    public static El render(EditorState s, Consumer<EditorIntent> dispatch, int W, FluentTokens t) {
        List<El> kids = new ArrayList<>();

        // Left: Fluent UI 2 menu buttons (distinct Light/Dark open pill)
        for (int i = 0; i < MENUS.length; i++) {
            final String name = MENUS[i];
            boolean open = name.equals(s.openMenu);
            kids.add(FluentTokens.flatButton().x(MENU_X[i]).y(6).width(MENU_W[i]).height(32)
                    .bgColor(open ? (t.dark ? t.fillControlHover : t.surfaceCard) : t.surfaceBase)
                    .borderWidth(open ? 1 : 0).borderColor(t.strokeFlyout)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ToggleMenu(name)))
                    .children(FluentTokens.uiLabel(name, 14, open ? t.textPrimary : t.textSecondary)
                            .align(LvAlign.CENTER)));
        }

        // Center: Fluent Command Center search pill
        int cmdW = Math.max(260, Math.min(500, W - 560));
        int cmdX = Math.max(436, (W - cmdW) / 2);
        if (cmdX + cmdW > W - 96) cmdW = Math.max(180, W - 96 - cmdX);
        String activeName = s.activeDoc() != null ? s.activeDoc().name : "lvjb-editor";
        String cmdText = activeName + "  -  Search files or commands...";
        kids.add(FluentTokens.flatButton().x(cmdX).y(6).width(cmdW).height(32)
                .bgColor(t.surfaceInput)
                .borderWidth(1).borderColor(t.strokeInput)
                .radius(6).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.OpenCommandPalette("")))
                .children(
                        FluentTokens.icon(FluentTokens.IC_SEARCH, 13, t.textSecondary)
                                .x(12).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(cmdText, 13, t.textSecondary)
                                .x(32).y(0).align(LvAlign.LEFT_MID)));

        // Right: Find + Dark/Light theme toggle (no redundant OS window buttons)
        int rightX = W - 84;
        kids.add(FluentTokens.flatButton().x(rightX).y(6).width(36).height(32)
                .bgColor(t.surfaceBase).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.OpenFind(false)))
                .children(FluentTokens.icon(FluentTokens.IC_SEARCH, 14, t.textSecondary).align(LvAlign.CENTER)));

        kids.add(FluentTokens.flatButton().x(rightX + 40).y(6).width(36).height(32)
                .bgColor(t.surfaceBase).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleTheme()))
                .children(FluentTokens.icon(s.darkMode ? FluentTokens.IC_SUN : FluentTokens.IC_MOON,
                        15, t.accentPrimary).align(LvAlign.CENTER)));

        return El.box().x(0).y(0).width(W).height(FluentTokens.TITLE_H)
                .bgColor(t.surfaceBase).borderWidth(0).radius(0).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }
}
