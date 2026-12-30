package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.ProblemItem;
import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Collapsible Bottom Drawer Panel (Spec Module C):
 * <ul>
 *   <li>PROBLEMS: scrollable real diagnostics list with red error count badge</li>
 *   <li>OUTPUT / DEBUG CONSOLE: scrollable monospace output</li>
 *   <li>TERMINAL: Windows-Terminal-style direct-typing scrollable console (type directly
 *       on the console surface with inline prompt, Enter executes, Up/Down history)</li>
 * </ul>
 */
public final class BottomPanelView {
    private BottomPanelView() {}

    private static final int DIR_VER = (1 << 2) | (1 << 3);

    private static final String[][] TABS = {
        {"problems", "PROBLEMS"},
        {"output",   "OUTPUT"},
        {"terminal", "TERMINAL"},
        {"debug",    "DEBUG CONSOLE"}
    };

    public static El render(EditorState s, Consumer<EditorIntent> dispatch,
                            int x, int y, int w, int h, FluentTokens t) {
        List<El> kids = new ArrayList<>();

        // Top resize grip indicator
        kids.add(El.box().x((w - 38) / 2).y(3).width(38).height(2)
                .bgColor(t.accentPrimary).opa(140).borderWidth(0).radius(1).padAll(0).clickable(false));

        // Pivot tab header (36px tall)
        int tx = 12;
        int errCount = s.errorCount();
        for (String[] tab : TABS) {
            final String id = tab[0];
            String label = tab[1];
            boolean active = id.equals(s.bottomPanel);
            int tw = id.equals("problems") ? 116 : (id.equals("debug") ? 130 : 88);

            List<El> tabKids = new ArrayList<>();
            tabKids.add(FluentTokens.uiBoldLabel(label, 12, active ? t.textPrimary : t.textSecondary)
                    .x(6).y(0).align(LvAlign.LEFT_MID));
            if (id.equals("problems") && errCount > 0) {
                tabKids.add(El.box().x(86).y(7).width(20).height(18)
                        .bgColor(t.semanticDanger).borderWidth(0).radius(9).padAll(0).clickable(false)
                        .children(FluentTokens.uiBoldLabel(String.valueOf(errCount), 11, 0xFFFFFFFF).align(LvAlign.CENTER)));
            }
            if (active) {
                tabKids.add(El.box().x(4).y(30).width(tw - 8).height(2)
                        .bgColor(t.accentPrimary).borderWidth(0).radius(1).padAll(0).clickable(false));
            }

            kids.add(FluentTokens.flatButton().x(tx).y(6).width(tw).height(32)
                    .bgColor(t.surfaceCardAlt).borderWidth(0).radius(4).padAll(0)
                    .onClicked(() -> {
                        if (!active) dispatch.accept(new EditorIntent.TogglePanel(id));
                    })
                    .children(tabKids.toArray(new El[0])));
            tx += tw + 4;
        }

        // Right toolbar: resize, clear, maximize, close
        int rx = w - 144;
        kids.add(toolBtn(FluentTokens.IC_ARROW_UP, rx, t, () -> dispatch.accept(new EditorIntent.ResizePanel(40))));
        kids.add(toolBtn(FluentTokens.IC_ARROW_DN, rx + 28, t, () -> dispatch.accept(new EditorIntent.ResizePanel(-40))));
        kids.add(toolBtn(FluentTokens.IC_TRASH, rx + 56, t, () -> dispatch.accept(new EditorIntent.ClearPanel())));
        kids.add(toolBtn(FluentTokens.IC_MAX, rx + 84, t, () -> dispatch.accept(new EditorIntent.TogglePanelMaximize())));
        final String cur = s.bottomPanel;
        kids.add(toolBtn(FluentTokens.IC_CLOSE, rx + 112, t, () -> dispatch.accept(new EditorIntent.TogglePanel(cur))));

        // Header separator
        kids.add(El.box().x(0).y(40).width(w).height(1)
                .bgColor(t.strokeCard).borderWidth(0).radius(0).padAll(0).clickable(false));

        // Body
        if ("problems".equals(s.bottomPanel)) {
            List<El> pRows = new ArrayList<>();
            for (ProblemItem p : s.problems) {
                boolean isErr = "error".equals(p.severity);
                pRows.add(FluentTokens.flatButton().width(w - 20).height(30)
                        .bgColor(t.surfaceCard).borderWidth(0).radius(4).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.JumpToLocation(p.fileName, p.line, p.col)))
                        .children(
                                FluentTokens.icon(isErr ? FluentTokens.IC_ERR : FluentTokens.IC_WARN, 12,
                                        isErr ? t.semanticDanger : t.semanticWarning).x(8).y(0).align(LvAlign.LEFT_MID),
                                FluentTokens.uiLabel(p.message, 13, t.textPrimary).x(28).y(0).align(LvAlign.LEFT_MID),
                                FluentTokens.uiLabel(p.fileName + " [" + (p.line + 1) + ", " + (p.col + 1) + "]",
                                        12, t.textSecondary).x(w - 210).y(0).align(LvAlign.LEFT_MID)));
            }
            if (pRows.isEmpty()) {
                pRows.add(FluentTokens.uiLabel("No problems detected in open files.", 13, t.textDisabled));
            }
            kids.add(El.column(2).x(8).y(45).width(w - 16).height(Math.max(40, h - 51))
                    .bgColor(t.surfaceCardAlt).borderWidth(0).radius(0).padAll(2)
                    .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                    .children(pRows.toArray(new El[0])));
        } else if ("terminal".equals(s.bottomPanel)) {
            // Windows-Terminal-style direct-typing scrollable console (no separate input box!)
            String cwd = s.terminalCwd.isEmpty() ? "~" : s.terminalCwd;
            String baseLog = (s.terminalLog != null && !s.terminalLog.isEmpty()) ? s.terminalLog : "";
            StringBuilder full = new StringBuilder();
            if (!baseLog.isEmpty()) {
                full.append(baseLog);
                if (baseLog.charAt(baseLog.length() - 1) != '\n') full.append('\n');
            }
            full.append("PS ").append(cwd).append("> ").append(s.terminalInput).append("_");

            int termBg = t.dark ? 0xFF141414 : 0xFFFAFAFA;
            El console = El.column(0).x(10).y(45).width(w - 20).height(Math.max(50, h - 53))
                    .bgColor(termBg).borderWidth(1).borderColor(t.strokeCard)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(10)
                    .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                    .focusable()
                    .onClicked(() -> dispatch.accept(new EditorIntent.FocusTerminal()))
                    .onKey(k -> dispatch.accept(new EditorIntent.TerminalKey(k)))
                    .children(FluentTokens.monoLabel(full.toString(), 14, t.textPrimary).width(w - 44));
            if (s.terminalFocusSeq > 0) console = console.autoFocus(s.terminalFocusSeq);
            kids.add(console);
        } else {
            kids.add(El.column(0).x(10).y(45).width(w - 20).height(Math.max(40, h - 53))
                    .bgColor(t.surfaceCardAlt).borderWidth(0).radius(0).padAll(6)
                    .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                    .children(FluentTokens.monoLabel(s.panelText.isEmpty() ? "(empty)" : s.panelText, 13, t.textPrimary)
                            .width(w - 36)));
        }

        return El.box().x(x).y(y).width(w).height(h)
                .bgColor(t.surfaceCardAlt).borderWidth(1).borderColor(t.strokeCard)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El toolBtn(String glyph, int x, FluentTokens t, El.Handler onClick) {
        return FluentTokens.flatButton().x(x).y(8).width(26).height(26)
                .bgColor(t.surfaceCardAlt).borderWidth(0).radius(4).padAll(0)
                .onClicked(onClick)
                .children(FluentTokens.icon(glyph, 12, t.textSecondary).align(LvAlign.CENTER));
    }
}
