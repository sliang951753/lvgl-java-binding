package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.ProblemItem;
import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Collapsible Bottom Drawer Panel (Spec Module C):
 * 12px top radius card, 4 Fluent Pivot tabs (PROBLEMS with red error count badge,
 * OUTPUT, TERMINAL, DEBUG CONSOLE) with 2px accent underline, height resize controls,
 * Clear, Maximize/Restore, and Close actions.
 */
public final class BottomPanelView {
    private BottomPanelView() {}

    private static final String[][] TABS = {
        {"problems", "PROBLEMS"},
        {"output",   "OUTPUT"},
        {"terminal", "TERMINAL"},
        {"debug",    "DEBUG CONSOLE"}
    };

    public static El render(EditorState s, Consumer<EditorIntent> dispatch,
                            int x, int y, int w, int h, FluentTokens t) {
        List<El> kids = new ArrayList<>();

        // Top resize grip indicator (34px x 2px blue handle)
        kids.add(El.box().x((w - 34) / 2).y(3).width(34).height(2)
                .bgColor(t.accentPrimary).opa(140).borderWidth(0).radius(1).padAll(0).clickable(false));

        // Pivot tab header (32px tall)
        int tx = 10;
        int errCount = s.errorCount();
        for (String[] tab : TABS) {
            final String id = tab[0];
            String label = tab[1];
            boolean active = id.equals(s.bottomPanel);
            int tw = id.equals("problems") ? 104 : (id.equals("debug") ? 114 : 78);

            List<El> tabKids = new ArrayList<>();
            tabKids.add(FluentTokens.uiBoldLabel(label, 11, active ? t.textPrimary : t.textSecondary)
                    .x(6).y(0).align(LvAlign.LEFT_MID));
            if (id.equals("problems") && errCount > 0) {
                tabKids.add(El.box().x(76).y(6).width(18).height(16)
                        .bgColor(t.semanticDanger).borderWidth(0).radius(8).padAll(0).clickable(false)
                        .children(FluentTokens.uiBoldLabel(String.valueOf(errCount), 10, 0xFFFFFFFF).align(LvAlign.CENTER)));
            }
            if (active) {
                tabKids.add(El.box().x(4).y(26).width(tw - 8).height(2)
                        .bgColor(t.accentPrimary).borderWidth(0).radius(1).padAll(0).clickable(false));
            }

            kids.add(El.button().x(tx).y(6).width(tw).height(28)
                    .bgColor(t.surfaceCardAlt).borderWidth(0).radius(4).padAll(0)
                    .onClicked(() -> {
                        if (!active) dispatch.accept(new EditorIntent.TogglePanel(id));
                    })
                    .children(tabKids.toArray(new El[0])));
            tx += tw + 4;
        }

        // Right toolbar: resize shorter/taller, clear, maximize, close
        int rx = w - 134;
        kids.add(toolBtn(FluentTokens.IC_ARROW_UP, rx, t, () -> dispatch.accept(new EditorIntent.ResizePanel(40))));
        kids.add(toolBtn(FluentTokens.IC_ARROW_DN, rx + 26, t, () -> dispatch.accept(new EditorIntent.ResizePanel(-40))));
        kids.add(toolBtn(FluentTokens.IC_TRASH, rx + 52, t, () -> dispatch.accept(new EditorIntent.ClearPanel())));
        kids.add(toolBtn(FluentTokens.IC_MAX, rx + 78, t, () -> dispatch.accept(new EditorIntent.TogglePanelMaximize())));
        final String cur = s.bottomPanel;
        kids.add(toolBtn(FluentTokens.IC_CLOSE, rx + 104, t, () -> dispatch.accept(new EditorIntent.TogglePanel(cur))));

        // Header separator
        kids.add(El.box().x(0).y(35).width(w).height(1)
                .bgColor(t.strokeCard).borderWidth(0).radius(0).padAll(0).clickable(false));

        // Body
        int dirVer = (1 << 2) | (1 << 3);
        if ("problems".equals(s.bottomPanel)) {
            List<El> pRows = new ArrayList<>();
            for (ProblemItem p : s.problems) {
                boolean isErr = "error".equals(p.severity);
                pRows.add(El.button().width(w - 20).height(26)
                        .bgColor(t.surfaceCard).borderWidth(0).radius(4).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.JumpToLocation(p.fileName, p.line, p.col)))
                        .children(
                                FluentTokens.icon(isErr ? FluentTokens.IC_ERR : FluentTokens.IC_WARN, 11,
                                        isErr ? t.semanticDanger : t.semanticWarning).x(8).y(0).align(LvAlign.LEFT_MID),
                                FluentTokens.uiLabel(p.message, 12, t.textPrimary).x(26).y(0).align(LvAlign.LEFT_MID),
                                FluentTokens.uiLabel(p.fileName + " [" + (p.line + 1) + ", " + (p.col + 1) + "]",
                                        11, t.textSecondary).x(w - 190).y(0).align(LvAlign.LEFT_MID)));
            }
            if (pRows.isEmpty()) {
                pRows.add(FluentTokens.uiLabel("No problems detected in open files.", 12, t.textDisabled));
            }
            kids.add(El.column(2).x(8).y(40).width(w - 16).height(Math.max(40, h - 46))
                    .bgColor(t.surfaceCardAlt).borderWidth(0).radius(0).padAll(2)
                    .scrollable(true).scrollMode(dirVer).scrollOnFocus(false)
                    .children(pRows.toArray(new El[0])));
        } else if ("terminal".equals(s.bottomPanel)) {
            // Real interactive terminal: scrollable output log + bottom command prompt
            int logH = Math.max(40, h - 82);
            String logTxt = (s.terminalLog != null && !s.terminalLog.isEmpty()) ? s.terminalLog : s.panelText;
            kids.add(El.column(0).x(10).y(40).width(w - 20).height(logH)
                    .bgColor(t.surfaceCard).borderWidth(1).borderColor(t.strokeCard)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(6)
                    .scrollable(true).scrollMode(dirVer).scrollOnFocus(false)
                    .children(FluentTokens.monoLabel(logTxt.isEmpty() ? "(ready)" : logTxt, 12, t.textPrimary)
                            .width(w - 36)));

            int barY = h - 36;
            String cwdShort = s.terminalCwd.isEmpty() ? "~" : shortCwd(s.terminalCwd);
            int promptW = Math.min(180, Math.max(60, cwdShort.length() * 7 + 16));
            kids.add(FluentTokens.monoLabel(cwdShort + " $", 11, t.accentPrimary)
                    .x(12).y(barY + 8).width(promptW));
            int inX = 14 + promptW;
            int inW = Math.max(120, w - inX - 74);
            kids.add(El.box().x(inX).y(barY).width(inW).height(28)
                    .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                    .children(
                            El.textArea().x(4).y(2).width(inW - 8).height(22).oneLine(true)
                                    .text(s.terminalInput).bgColor(t.surfaceInput).textColor(t.textPrimary)
                                    .borderWidth(0).padAll(2).focusable().autoFocus(1)
                                    .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateTerminalInput(v)))
                                    .onKey(k -> {
                                        if (k == io.lvjb.ui.KeyCode.ENTER || k == 13)
                                            dispatch.accept(new EditorIntent.RunTerminalCommand());
                                    })));
            kids.add(El.button().x(w - 64).y(barY).width(54).height(28)
                    .bgColor(t.accentBrand).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.RunTerminalCommand()))
                    .children(FluentTokens.uiBoldLabel("Run", 11, t.accentOnBrand).align(LvAlign.CENTER)));
        } else {
            kids.add(El.column(0).x(10).y(40).width(w - 20).height(Math.max(40, h - 46))
                    .bgColor(t.surfaceCardAlt).borderWidth(0).radius(0).padAll(4)
                    .scrollable(true).scrollMode(dirVer).scrollOnFocus(false)
                    .children(FluentTokens.monoLabel(s.panelText.isEmpty() ? "(empty)" : s.panelText, 12, t.textPrimary)
                            .width(w - 32)));
        }

        return El.box().x(x).y(y).width(w).height(h)
                .bgColor(t.surfaceCardAlt).borderWidth(1).borderColor(t.strokeCard)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El toolBtn(String glyph, int x, FluentTokens t, El.Handler onClick) {
        return El.button().x(x).y(7).width(24).height(24)
                .bgColor(t.surfaceCardAlt).borderWidth(0).radius(4).padAll(0)
                .onClicked(onClick)
                .children(FluentTokens.icon(glyph, 11, t.textSecondary).align(LvAlign.CENTER));
    }

    private static String shortCwd(String cwd) {
        if (cwd == null || cwd.isEmpty()) return "~";
        String clean = cwd.endsWith("\\") || cwd.endsWith("/") ? cwd.substring(0, cwd.length() - 1) : cwd;
        int sep = Math.max(clean.lastIndexOf('\\'), clean.lastIndexOf('/'));
        String base = sep >= 0 ? clean.substring(sep + 1) : clean;
        return base.isEmpty() ? clean : base;
    }
}
