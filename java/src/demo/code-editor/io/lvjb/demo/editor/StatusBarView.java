package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Status Bar (26px): de-saturated dark/light base matching the window surface;
 * brand-blue pill for Git branch, semantic badges for diagnostics, amber warning pill
 * (#F59E0B) when Read-only is ON, and clickable Flyout triggers for every item (Spec Module D).
 */
public final class StatusBarView {
    private StatusBarView() {}

    public static El render(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        int y = H - FluentTokens.STATUS_H;
        Doc d = s.activeDoc();
        String lnCol = d != null ? ("Ln " + (d.cursorLine + 1) + ", Col " + (d.cursorCol + 1)) : "Ln -, Col -";
        String indent = d != null ? (d.useSpaces ? ("Spaces: " + d.indentSpaces) : ("Tabs: " + d.indentSpaces)) : "Spaces: 4";
        String enc = d != null ? d.encoding : "UTF-8";
        String lang = d != null ? d.lang : "Plain Text";

        List<El> kids = new ArrayList<>();

        // Left: Git branch brand pill (#0078D4)
        String branchTxt = s.gitBranch;
        int branchW = Math.max(72, Math.min(130, 32 + branchTxt.length() * 7));
        kids.add(El.button().x(8).y(3).width(branchW).height(20)
                .bgColor(t.accentBrand).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("branch")))
                .children(
                        FluentTokens.icon(FluentTokens.IC_GIT, 10, t.accentOnBrand).x(8).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiBoldLabel(branchTxt, 11, t.accentOnBrand).x(22).y(0).align(LvAlign.LEFT_MID)));

        // Left: Diagnostics button (opens PROBLEMS drawer)
        int diagX = 14 + branchW;
        int errs = s.errorCount(), warns = s.warningCount();
        kids.add(El.button().x(diagX).y(3).width(82).height(20)
                .bgColor("problems".equals(s.bottomPanel) ? t.fillHover : t.surfaceStatusBar)
                .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.TogglePanel("problems")))
                .children(
                        FluentTokens.icon(FluentTokens.IC_ERR, 10, errs > 0 ? t.semanticDanger : t.textSecondary)
                                .x(6).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(String.valueOf(errs), 11, t.textSecondary).x(20).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.icon(FluentTokens.IC_WARN, 10, warns > 0 ? t.semanticWarning : t.textSecondary)
                                .x(42).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(String.valueOf(warns), 11, t.textSecondary).x(56).y(0).align(LvAlign.LEFT_MID)));

        // Left: Transient toast message
        if (s.toast != null && !s.toast.isEmpty()) {
            kids.add(FluentTokens.uiLabel(s.toast, 11, t.semanticSuccess)
                    .x(diagX + 92).y(0).align(LvAlign.LEFT_MID));
        }

        // Right items laid out right-to-left
        int rx = W - 8;

        // Read-only pill (amber warning state when ON)
        int roW = s.readOnly ? 114 : 108;
        rx -= roW;
        boolean roOpen = "readonly".equals(s.statusFlyout);
        kids.add(El.button().x(rx).y(3).width(roW).height(20)
                .bgColor(s.readOnly ? t.semanticWarningBg : (roOpen ? t.fillHover : t.surfaceStatusBar))
                .borderWidth(s.readOnly ? 1 : 0).borderColor(t.semanticWarning)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("readonly")))
                .children(
                        FluentTokens.icon(s.readOnly ? FluentTokens.IC_LOCK : FluentTokens.IC_UNLOCK,
                                10, s.readOnly ? t.semanticWarning : t.textSecondary)
                                .x(7).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(s.readOnly ? "Read-only: ON" : "Read-only: OFF",
                                11, s.readOnly ? t.semanticWarning : t.textSecondary)
                                .x(21).y(0).align(LvAlign.LEFT_MID)));

        // Scroll vs Text Select mode toggle pill
        rx -= 76;
        kids.add(El.button().x(rx).y(3).width(72).height(20)
                .bgColor(s.selectMode ? t.fillSelected : t.surfaceStatusBar)
                .borderWidth(s.selectMode ? 1 : 0).borderColor(t.accentPrimary)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleSelectMode()))
                .children(
                        FluentTokens.icon(s.selectMode ? FluentTokens.IC_IBEAM : FluentTokens.IC_HAND, 10,
                                s.selectMode ? t.accentPrimary : t.textSecondary)
                                .x(7).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(s.selectMode ? "Select" : "Scroll", 11,
                                s.selectMode ? t.textPrimary : t.textSecondary)
                                .x(22).y(0).align(LvAlign.LEFT_MID)));

        // Virtual Keyboard toggle pill
        rx -= 88;
        kids.add(El.button().x(rx).y(3).width(84).height(20)
                .bgColor(s.keyboardVisible ? t.fillSelected : t.surfaceStatusBar)
                .borderWidth(s.keyboardVisible ? 1 : 0).borderColor(t.accentPrimary)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleKeyboard()))
                .children(
                        FluentTokens.icon(FluentTokens.IC_KEYBOARD, 10,
                                s.keyboardVisible ? t.accentPrimary : t.textSecondary)
                                .x(7).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel("Keyboard", 11,
                                s.keyboardVisible ? t.textPrimary : t.textSecondary)
                                .x(23).y(0).align(LvAlign.LEFT_MID)));

        // Language mode button
        rx -= 84;
        kids.add(statusItem(lang, rx, 80, "language".equals(s.statusFlyout), t,
                () -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("language"))));

        // Encoding button
        rx -= 68;
        kids.add(statusItem(enc, rx, 64, "encoding".equals(s.statusFlyout), t,
                () -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("encoding"))));

        // Indentation button
        rx -= 78;
        kids.add(statusItem(indent, rx, 74, "indent".equals(s.statusFlyout), t,
                () -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("indent"))));

        // Cursor Ln/Col (clicks open Go to Line)
        rx -= 96;
        kids.add(statusItem(lnCol, rx, 92, false, t,
                () -> dispatch.accept(new EditorIntent.MenuAction("gotoLine"))));

        return El.box().x(0).y(y).width(W).height(FluentTokens.STATUS_H)
                .bgColor(t.surfaceStatusBar).borderWidth(0).radius(0).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El statusItem(String label, int x, int w, boolean active, FluentTokens t, El.Handler onClick) {
        return El.button().x(x).y(3).width(w).height(20)
                .bgColor(active ? t.fillHover : t.surfaceStatusBar)
                .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(onClick)
                .children(FluentTokens.uiLabel(label, 11, active ? t.textPrimary : t.textSecondary)
                        .align(LvAlign.CENTER));
    }
}
