package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Status Bar (30px): scaled readable pills, brand-blue Git branch pill,
 * diagnostics badges, Scroll/Select mode toggle, Virtual Keyboard toggle, and amber
 * Read-only warning state.
 */
public final class StatusBarView {
    private StatusBarView() {}

    /** Plan Item 7: live Node anchors for El.popover StatusBar flyouts. */
    static final java.util.Map<String, io.lvjb.runtime.Node> ANCHORS = new java.util.HashMap<>();

    private static El bindAnchor(El el, String key) {
        return el.ref(n -> {
            if (n == null) ANCHORS.remove(key);
            else ANCHORS.put(key, n);
        });
    }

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
        int branchW = Math.max(82, Math.min(144, 34 + branchTxt.length() * 8));
        kids.add(bindAnchor(FluentTokens.flatButton().x(8).y(4).width(branchW).height(22)
                .bgColor(t.accentBrand).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("branch")))
                .children(
                        FluentTokens.icon(FluentTokens.IC_GIT, 11, t.accentOnBrand).x(8).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiBoldLabel(branchTxt, 12, t.accentOnBrand).x(24).y(0).align(LvAlign.LEFT_MID)), "branch"));

        // Left: Diagnostics button
        int diagX = 14 + branchW;
        int errs = s.errorCount(), warns = s.warningCount();
        kids.add(FluentTokens.flatButton().x(diagX).y(4).width(88).height(22)
                .bgColor("problems".equals(s.bottomPanel) ? t.fillHover : t.surfaceStatusBar)
                .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.TogglePanel("problems")))
                .children(
                        FluentTokens.icon(FluentTokens.IC_ERR, 11, errs > 0 ? t.semanticDanger : t.textSecondary)
                                .x(6).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(String.valueOf(errs), 12, t.textSecondary).x(22).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.icon(FluentTokens.IC_WARN, 11, warns > 0 ? t.semanticWarning : t.textSecondary)
                                .x(46).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(String.valueOf(warns), 12, t.textSecondary).x(62).y(0).align(LvAlign.LEFT_MID)));

        // Left: Transient toast message
        if (s.toast != null && !s.toast.isEmpty()) {
            kids.add(FluentTokens.uiLabel(s.toast, 12, t.semanticSuccess)
                    .x(diagX + 96).y(0).align(LvAlign.LEFT_MID));
        }

        // Right items laid out right-to-left
        int rx = W - 8;

        // Read-only pill
        int roW = s.readOnly ? 124 : 118;
        rx -= roW;
        boolean roOpen = "readonly".equals(s.statusFlyout);
        kids.add(bindAnchor(FluentTokens.flatButton().x(rx).y(4).width(roW).height(22)
                .bgColor(s.readOnly ? t.semanticWarningBg : (roOpen ? t.fillHover : t.surfaceStatusBar))
                .borderWidth(s.readOnly ? 1 : 0).borderColor(t.semanticWarning)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("readonly")))
                .children(
                        FluentTokens.icon(s.readOnly ? FluentTokens.IC_LOCK : FluentTokens.IC_UNLOCK,
                                11, s.readOnly ? t.semanticWarning : t.textSecondary)
                                .x(8).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(s.readOnly ? "Read-only: ON" : "Read-only: OFF",
                                12, s.readOnly ? t.semanticWarning : t.textSecondary)
                                .x(23).y(0).align(LvAlign.LEFT_MID)), "readonly"));

        // Scroll vs Text Select mode toggle pill
        rx -= 84;
        kids.add(FluentTokens.flatButton().x(rx).y(4).width(80).height(22)
                .bgColor(s.selectMode ? t.fillSelected : t.surfaceStatusBar)
                .borderWidth(s.selectMode ? 1 : 0).borderColor(t.accentPrimary)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleSelectMode()))
                .children(
                        FluentTokens.icon(s.selectMode ? FluentTokens.IC_IBEAM : FluentTokens.IC_HAND, 11,
                                s.selectMode ? t.accentPrimary : t.textSecondary)
                                .x(8).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(s.selectMode ? "Select" : "Scroll", 12,
                                s.selectMode ? t.textPrimary : t.textSecondary)
                                .x(24).y(0).align(LvAlign.LEFT_MID)));

        // Virtual Keyboard toggle pill
        rx -= 96;
        kids.add(FluentTokens.flatButton().x(rx).y(4).width(92).height(22)
                .bgColor(s.keyboardVisible ? t.fillSelected : t.surfaceStatusBar)
                .borderWidth(s.keyboardVisible ? 1 : 0).borderColor(t.accentPrimary)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleKeyboard()))
                .children(
                        FluentTokens.icon(FluentTokens.IC_KEYBOARD, 11,
                                s.keyboardVisible ? t.accentPrimary : t.textSecondary)
                                .x(8).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel("Keyboard", 12,
                                s.keyboardVisible ? t.textPrimary : t.textSecondary)
                                .x(25).y(0).align(LvAlign.LEFT_MID)));

        // Language mode button
        rx -= 88;
        kids.add(bindAnchor(statusItem(lang, rx, 84, "language".equals(s.statusFlyout), t,
                () -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("language"))), "language"));

        // Encoding button
        rx -= 72;
        kids.add(bindAnchor(statusItem(enc, rx, 68, "encoding".equals(s.statusFlyout), t,
                () -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("encoding"))), "encoding"));

        // Indentation button
        rx -= 84;
        kids.add(bindAnchor(statusItem(indent, rx, 80, "indent".equals(s.statusFlyout), t,
                () -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("indent"))), "indent"));

        // Cursor Ln/Col
        rx -= 104;
        kids.add(statusItem(lnCol, rx, 100, false, t,
                () -> dispatch.accept(new EditorIntent.MenuAction("gotoLine"))));

        return El.box().x(0).y(y).width(W).height(FluentTokens.STATUS_H)
                .bgColor(t.surfaceStatusBar).borderWidth(0).radius(0).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El statusItem(String label, int x, int w, boolean active, FluentTokens t, El.Handler onClick) {
        return FluentTokens.flatButton().x(x).y(4).width(w).height(22)
                .bgColor(active ? t.fillHover : t.surfaceStatusBar)
                .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(onClick)
                .children(FluentTokens.uiLabel(label, 12, active ? t.textPrimary : t.textSecondary)
                        .align(LvAlign.CENTER));
    }
}
