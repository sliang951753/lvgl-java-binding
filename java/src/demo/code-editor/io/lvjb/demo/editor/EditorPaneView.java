package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Editor Card (8px radius, 1px subtle border):
 * <ul>
 *   <li>36px Tab Bar with top 2px accent bar (#60CDFF), 6px dirty blue dot,
 *       '+' New File button, Split Right toggle, and IntelliSense quick trigger.</li>
 *   <li>Single or side-by-side Split Right {@link RichEditView} panes.</li>
 * </ul>
 */
public final class EditorPaneView {
    private EditorPaneView() {}

    private static final int GUTTER = 52;

    public static El render(EditorState s, Consumer<EditorIntent> dispatch,
                            int x, int y, int w, int h, FluentTokens t) {
        List<El> kids = new ArrayList<>();
        int innerW = Math.max(100, w - 2);
        int innerH = Math.max(60, h - 2);
        int vpH = Math.max(40, innerH - FluentTokens.TAB_H);

        // Top 36px Tab Bar
        kids.add(tabBar(s, dispatch, innerW, t));

        // Editor body (Welcome screen when no tabs open, else single or split)
        Doc primary = s.primaryDoc();
        if (primary == null) {
            kids.add(welcome(s, dispatch, innerW, vpH, t));
        } else if (!s.splitOpen || s.splitDoc() == null) {
            kids.add(renderDocPane(s, dispatch, primary, 0, FluentTokens.TAB_H, innerW, vpH, 0));
        } else {
            int gap = 4;
            int leftW = (innerW - gap) / 2;
            int rightW = innerW - gap - leftW;
            kids.add(renderDocPane(s, dispatch, primary, 0, FluentTokens.TAB_H, leftW, vpH, 0));
            // Split divider line
            kids.add(El.box().x(leftW).y(FluentTokens.TAB_H).width(gap).height(vpH)
                    .bgColor(t.surfaceBase).borderWidth(0).radius(0).padAll(0).clickable(false));
            // Right split pane header indicator + RichEdit
            Doc rightDoc = s.splitDoc();
            kids.add(renderDocPane(s, dispatch, rightDoc, leftW + gap, FluentTokens.TAB_H, rightW, vpH, 1));
        }

        return El.box().x(x).y(y).width(w).height(h)
                .bgColor(t.surfaceCard).borderWidth(1).borderColor(t.strokeCard)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El tabBar(EditorState s, Consumer<EditorIntent> dispatch, int w, FluentTokens t) {
        List<El> tabs = new ArrayList<>();
        int actionsW = 92; // '+' + Split + Suggest
        int maxTabArea = Math.max(120, w - actionsW);
        int tabW = Math.min(156, Math.max(96, maxTabArea / Math.max(1, s.docs.size())));
        int tx = 4;

        for (int i = 0; i < s.docs.size(); i++) {
            if (tx + tabW > maxTabArea + 4) break;
            final int idx = i;
            Doc doc = s.docs.get(i);
            boolean active = (s.splitOpen && s.focusedPane == 1) ? (i == s.splitDocIndex) : (i == s.active);
            int tabBg = active ? t.surfaceCard : t.surfaceCardAlt;

            List<El> tabKids = new ArrayList<>();
            tabKids.add(El.button().x(0).y(0).width(tabW - 24).height(FluentTokens.TAB_H - 4)
                    .bgColor(tabBg).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ActivateTab(idx)))
                    .children(
                            FluentTokens.icon(FluentTokens.IC_FILE, 12,
                                    active ? t.accentPrimary : t.textSecondary).x(8).y(0).align(LvAlign.LEFT_MID),
                            FluentTokens.uiLabel(doc.name, 12, active ? t.textPrimary : t.textSecondary)
                                    .x(25).y(0).align(LvAlign.LEFT_MID)));

            // Dirty state: 6px blue dot vs Close 'x' button (clicking closes tab)
            if (doc.isDirty()) {
                tabKids.add(El.button().x(tabW - 24).y(4).width(22).height(24)
                        .bgColor(tabBg).borderWidth(0).radius(11).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.CloseTab(idx)))
                        .children(El.box().width(6).height(6).bgColor(t.accentPrimary)
                                .borderWidth(0).radius(3).padAll(0).align(LvAlign.CENTER).clickable(false)));
            } else {
                tabKids.add(El.button().x(tabW - 24).y(4).width(22).height(24)
                        .bgColor(tabBg).borderWidth(0).radius(11).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.CloseTab(idx)))
                        .children(FluentTokens.icon(FluentTokens.IC_CLOSE, 10, t.textSecondary).align(LvAlign.CENTER)));
            }

            tabs.add(El.box().x(tx).y(4).width(tabW).height(FluentTokens.TAB_H - 4)
                    .bgColor(tabBg).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                    .children(tabKids.toArray(new El[0])));

            if (active) {
                tabs.add(El.box().x(tx + 4).y(4).width(tabW - 8).height(2)
                        .bgColor(t.accentPrimary).borderWidth(0).radius(1).padAll(0).clickable(false));
            }
            tx += tabW + 2;
        }

        // Right toolbar: '+' New File, Scroll/Select Mode, IntelliSense Suggest, Split Right
        int rx = w - actionsW - 24;
        tabs.add(El.button().x(rx).y(6).width(26).height(24)
                .bgColor(t.surfaceCardAlt).borderWidth(0).radius(4).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.OpenNewFileDialog()))
                .children(FluentTokens.icon(FluentTokens.IC_PLUS, 11, t.textSecondary).align(LvAlign.CENTER)));

        tabs.add(El.button().x(rx + 28).y(6).width(26).height(24)
                .bgColor(s.selectMode ? t.fillSelected : t.surfaceCardAlt)
                .borderWidth(s.selectMode ? 1 : 0).borderColor(t.accentPrimary).radius(4).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleSelectMode()))
                .children(FluentTokens.icon(s.selectMode ? FluentTokens.IC_IBEAM : FluentTokens.IC_HAND, 11,
                        s.selectMode ? t.accentPrimary : t.textSecondary).align(LvAlign.CENTER)));

        tabs.add(El.button().x(rx + 56).y(6).width(26).height(24)
                .bgColor(s.intelliSenseOpen ? t.fillSelected : t.surfaceCardAlt)
                .borderWidth(0).radius(4).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.TriggerIntelliSense()))
                .children(FluentTokens.icon(FluentTokens.IC_CODE, 11,
                        s.intelliSenseOpen ? t.accentPrimary : t.textSecondary).align(LvAlign.CENTER)));

        tabs.add(El.button().x(rx + 84).y(6).width(26).height(24)
                .bgColor(s.splitOpen ? t.fillSelected : t.surfaceCardAlt)
                .borderWidth(0).radius(4).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleSplit()))
                .children(FluentTokens.icon(FluentTokens.IC_SPLIT, 11,
                        s.splitOpen ? t.accentPrimary : t.textSecondary).align(LvAlign.CENTER)));

        // Subtle bottom separator under tab bar
        tabs.add(El.box().x(0).y(FluentTokens.TAB_H - 1).width(w).height(1)
                .bgColor(t.strokeCard).borderWidth(0).radius(0).padAll(0).clickable(false));

        return El.box().x(0).y(0).width(w).height(FluentTokens.TAB_H)
                .bgColor(t.surfaceCardAlt).borderWidth(0).radius(0).padAll(0).scrollable(false)
                .children(tabs.toArray(new El[0]));
    }

    private static El renderDocPane(EditorState s, Consumer<EditorIntent> dispatch, Doc d,
                                    int x, int y, int paneW, int vpH, int paneIndex) {
        final int vh = vpH;
        final int pIdx = paneIndex;
        int contentW = Math.max(80, paneW - GUTTER);
        d.ctl.dragSelect = s.selectMode;
        d.ctl.onLongPress = null; // LV_EVENT_LONG_PRESSED has (0,0) payload in C
        if (s.selectMode) {
            // Select Mode: drag selects text cleanly (SCROLL_CHAIN=0, viewport scroll disabled)
            d.ctl.onTap = null;
            d.ctl.onPress = (px, py) -> {
                if (px < 0 || py < 0) return; // ignore keypad LV_KEY_ENTER synthetic PRESSED
                if (s.splitOpen && s.focusedPane != pIdx) dispatch.accept(new EditorIntent.FocusPane(pIdx, -1));
                int[] p = RichEditView.pointerToPosition(d.ctl, d.model, vh, px, py);
                dispatch.accept(new EditorIntent.SetCursor(p[0], p[1], false));
                dispatch.accept(new EditorIntent.StartSelect());
            };
            d.ctl.onPressing = (px, py) -> {
                if (!d.ctl.selecting.get() || px < 0 || py < 0) return;
                int[] p = RichEditView.pointerToPosition(d.ctl, d.model, vh, px, py);
                if (p[0] != d.model.cursorLine() || p[1] != d.model.cursorCol()) {
                    dispatch.accept(new EditorIntent.SetCursor(p[0], p[1], true));
                }
            };
            d.ctl.onReleased = (px, py) -> dispatch.accept(new EditorIntent.EndSelect());
        } else {
            // Scroll Mode: drag smoothly scrolls viewport; single tap places cursor
            d.ctl.onPress = null;
            d.ctl.onPressing = null;
            d.ctl.onReleased = null;
            d.ctl.onTap = (px, py) -> {
                if (px < 0 || py < 0) return; // ignore keypad LV_KEY_ENTER synthetic CLICKED
                if (s.splitOpen && s.focusedPane != pIdx) dispatch.accept(new EditorIntent.FocusPane(pIdx, -1));
                int[] p = RichEditView.pointerToPosition(d.ctl, d.model, vh, px, py);
                dispatch.accept(new EditorIntent.SetCursor(p[0], p[1], false));
            };
        }
        int metricsPull = s.fontLineHeight <= 0 ? s.editorFontSize : 0;
        return RichEditView.render(d.ctl, d.model, s.editorFontSize, vpH, GUTTER, contentW, metricsPull,
                k -> dispatch.accept(new EditorIntent.Key(k))).x(x).y(y);
    }

    private static El welcome(EditorState s, Consumer<EditorIntent> dispatch, int w, int h, FluentTokens t) {
        List<El> kids = new ArrayList<>();
        int cx = Math.max(40, (w - 560) / 2);
        int topY = Math.max(36, (h - 360) / 2);

        // Hero title
        kids.add(FluentTokens.icon(FluentTokens.IC_CODE, 28, t.accentPrimary).x(cx).y(topY));
        kids.add(FluentTokens.uiBoldLabel("LVJB RichEdit Studio", 22, t.textPrimary).x(cx + 42).y(topY));
        kids.add(FluentTokens.uiLabel("Fluent UI 2  |  MVI Architecture  |  LVGL 9.6.1 RichEdit Engine",
                12, t.textSecondary).x(cx + 42).y(topY + 30));

        // Left column: Start actions
        int colY = topY + 76;
        kids.add(FluentTokens.uiBoldLabel("Start", 14, t.textPrimary).x(cx).y(colY));
        kids.add(welcomeBtn("Open Folder...", FluentTokens.IC_FOLDER_OP, cx, colY + 28, 240, t.accentBrand, t.accentOnBrand,
                () -> dispatch.accept(new EditorIntent.OpenFileBrowser("folder"))));
        kids.add(welcomeBtn("Open File...", FluentTokens.IC_FILE, cx, colY + 68, 240, t.fillControl, t.textPrimary,
                () -> dispatch.accept(new EditorIntent.OpenFileBrowser("file"))));
        kids.add(welcomeBtn("New File...", FluentTokens.IC_PLUS, cx, colY + 108, 240, t.fillControl, t.textPrimary,
                () -> dispatch.accept(new EditorIntent.OpenNewFileDialog())));
        kids.add(welcomeBtn(s.darkMode ? "Switch to Light Theme" : "Switch to Dark Theme",
                s.darkMode ? FluentTokens.IC_SUN : FluentTokens.IC_MOON,
                cx, colY + 148, 240, t.fillControl, t.textPrimary,
                () -> dispatch.accept(new EditorIntent.ToggleTheme())));

        // Right column: Current workspace files (quick open)
        int rx = cx + 280;
        String wsLabel = s.workspaceDir.isEmpty() ? "Workspace Files" : shortenPath(s.workspaceDir, 36);
        kids.add(FluentTokens.uiBoldLabel("Workspace", 14, t.textPrimary).x(rx).y(colY));
        kids.add(FluentTokens.monoLabel(wsLabel, 11, t.textSecondary).x(rx).y(colY + 22).width(280));
        int fy = colY + 46;
        int shown = 0;
        for (int i = 0; i < s.workspaceItems.size() && shown < 7; i++) {
            WorkspaceItem it = s.workspaceItems.get(i);
            final int idx = i;
            kids.add(El.button().x(rx).y(fy).width(276).height(26)
                    .bgColor(t.surfaceCard).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.OpenFile(idx)))
                    .children(
                            FluentTokens.icon(it.directory ? FluentTokens.IC_FOLDER : FluentTokens.IC_FILE, 11,
                                    it.directory ? t.semanticWarning : t.accentPrimary).x(8).y(0).align(LvAlign.LEFT_MID),
                            FluentTokens.uiLabel(it.name, 12, t.textPrimary).x(26).y(0).align(LvAlign.LEFT_MID)));
            fy += 28;
            shown++;
        }
        if (shown == 0) {
            kids.add(FluentTokens.uiLabel("No files in this folder yet.", 12, t.textDisabled).x(rx).y(fy));
        }

        return El.box().x(0).y(FluentTokens.TAB_H).width(w).height(h)
                .bgColor(t.surfaceCard).borderWidth(0).radius(0).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El welcomeBtn(String label, String glyph, int x, int y, int w, int bg, int fg, El.Handler onClick) {
        return El.button().x(x).y(y).width(w).height(32)
                .bgColor(bg).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(onClick)
                .children(
                        FluentTokens.icon(glyph, 12, fg).x(12).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiBoldLabel(label, 12, fg).x(32).y(0).align(LvAlign.LEFT_MID));
    }

    private static String shortenPath(String p, int max) {
        if (p == null || p.length() <= max) return p == null ? "" : p;
        return "..." + p.substring(p.length() - (max - 3));
    }
}
