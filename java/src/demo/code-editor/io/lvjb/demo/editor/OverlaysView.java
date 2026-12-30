package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.demo.editor.EditorStore.CommandEntry;
import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * All mutually exclusive Fluent UI 2 Flyouts &amp; Modals (Spec Modules A, B, C, D):
 * degraded Acrylic surface (#2B2B2B / #F9F9F9) + 1px bright border + 8px radius.
 */
public final class OverlaysView {
    private OverlaysView() {}

    private static final int DIR_VER = (1 << 2) | (1 << 3);

    public static void appendOverlays(EditorState s, Consumer<EditorIntent> dispatch,
                                      int W, int H, int editorX, int editorY, int editorW,
                                      FluentTokens t, List<El> out) {
        if (s.findOpen) out.add(findReplaceWidget(s, dispatch, editorX, editorY, editorW, t));
        if (s.intelliSenseOpen && !s.intelliSenseItems.isEmpty()) {
            out.add(intelliSensePopup(s, dispatch, W, H, editorX, editorY, t));
        }
        if (s.openMenu != null) out.add(menuDropdown(s, dispatch, W, H, t));
        if (s.contextMenuFileIndex >= 0 && s.contextMenuFileIndex < s.workspaceNames.size()) {
            out.add(explorerContextMenu(s, dispatch, W, H, t));
        }
        if (s.statusFlyout != null) out.add(statusFlyout(s, dispatch, W, H, t));
        if (s.commandPaletteOpen) out.add(commandPalette(s, dispatch, W, H, t));
        if (s.fileBrowserMode != null) out.add(fileBrowserModal(s, dispatch, W, H, t));
        if (s.newFileVisible) out.add(newFileModal(s, dispatch, W, H, t));
        if (s.gotoLineVisible) out.add(gotoLineModal(s, dispatch, W, H, t));
        if (s.aboutVisible) out.add(aboutModal(dispatch, W, H, t));
    }

    // --- 1. Title-Bar Dropdown Menu (Fluent UI 2 Dark & Light MenuFlyout) ---
    private static El menuDropdown(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        int mi = 0;
        for (int i = 0; i < TitleBarView.MENUS.length; i++) {
            if (TitleBarView.MENUS[i].equals(s.openMenu)) mi = i;
        }
        String[][] items = menuItems(s.openMenu);
        List<El> rows = new ArrayList<>();
        int cardW = 248;
        int y = 6;
        for (String[] it : items) {
            if ("---".equals(it[0])) {
                rows.add(El.box().x(10).y(y + 4).width(cardW - 20).height(1)
                        .bgColor(t.strokeCard).borderWidth(0).radius(0).padAll(0).clickable(false));
                y += 9;
                continue;
            }
            final String action = it[1];
            rows.add(FluentTokens.flatButton().x(6).y(y).width(cardW - 12).height(34)
                    .bgColor(t.surfaceFlyout).hoveredBgColor(t.fillHover)
                    .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.MenuAction(action)))
                    .children(
                            FluentTokens.uiLabel(it[0], 14, t.textPrimary).x(12).y(0).align(LvAlign.LEFT_MID),
                            FluentTokens.uiLabel(it[2], 12, t.textSecondary).x(cardW - 76).y(0).align(LvAlign.LEFT_MID)));
            y += 34;
        }
        int cardH = y + 6;
        int mx = Math.max(4, Math.min(W - cardW - 4, TitleBarView.MENU_X[mi]));
        int my = Math.max(FluentTokens.TITLE_H + 2, Math.min(H - FluentTokens.STATUS_H - cardH - 4, FluentTokens.TITLE_H + 3));
        El card = El.box().x(mx).y(my).width(cardW).height(cardH)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(rows.toArray(new El[0]));
        El wrapper = El.box().x(0).y(0).width(W).height(H).bgColor(0x00000000).borderWidth(0).padAll(0)
                .scrollable(false)
                .children(
                        FluentTokens.flatButton().x(0).y(0).width(W).height(H).bgColor(0x00000000).borderWidth(0).radius(0).padAll(0)
                                .onClicked(() -> dispatch.accept(new EditorIntent.DismissDialog())),
                        card);
        return wrapper;
    }

    private static String[][] menuItems(String menu) {
        switch (menu) {
            case "File": return new String[][]{
                {"New File...", "newFileDialog", "Ctrl+N"},
                {"Open Folder...", "openFolder", ""},
                {"Open File...", "openFileDialog", ""},
                {"---", "", ""},
                {"Save", "save", "Ctrl+S"},
                {"Toggle Read-only", "toggleReadOnly", ""},
                {"---", "", ""},
                {"Close Tab", "closeTab", "Ctrl+W"},
                {"Close All", "closeAll", ""}
            };
            case "Edit": return new String[][]{
                {"Undo", "undo", "Ctrl+Z"},
                {"Redo", "redo", "Ctrl+Y"},
                {"---", "", ""},
                {"Find...", "find", "Ctrl+F"},
                {"Replace...", "replace", "Ctrl+H"},
                {"Trigger Suggest", "triggerSuggest", "Ctrl+Sp"}
            };
            case "Selection": return new String[][]{{"Select All", "selectAll", "Ctrl+A"}};
            case "View": return new String[][]{
                {"Command Palette...", "commandPalette", "Ctrl+P"},
                {"Toggle Dark / Light", "toggleTheme", ""},
                {"---", "", ""},
                {"Split Editor Right", "toggleSplit", "Ctrl+\\"},
                {"Toggle Side Bar", "toggleSidebar", "Ctrl+B"},
                {"Toggle Minimap", "toggleMinimap", ""},
                {"Toggle Keyboard", "toggleKeyboard", ""},
                {"---", "", ""},
                {"Zoom In (+2px)", "zoomIn", "Ctrl++"},
                {"Zoom Out (-2px)", "zoomOut", "Ctrl+-"}
            };
            case "Go": return new String[][]{{"Go to Line...", "gotoLine", "Ctrl+G"}};
            case "Run": return new String[][]{
                {"Start Debugging", "run", "F5"},
                {"Debug Console", "debug", ""}
            };
            case "Terminal": return new String[][]{
                {"New Terminal", "terminal", "Ctrl+`"},
                {"Problems Drawer", "problems", ""}
            };
            case "Help": return new String[][]{{"About LVJB Editor", "about", ""}};
            default: return new String[][]{};
        }
    }

    // --- 2. Explorer Context Menu (Module A) --------------------------------
    private static El explorerContextMenu(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        final int fi = s.contextMenuFileIndex;
        int cardW = 184, cardH = 104;
        int mx = Math.max(8, Math.min(W - cardW - 8, FluentTokens.ACT_W + s.sidebarWidth - 40));
        int my = Math.max(FluentTokens.TITLE_H + 8,
                Math.min(H - FluentTokens.STATUS_H - cardH - 6, FluentTokens.TITLE_H + 68 + fi * 34));

        El card = El.box().x(mx).y(my).width(cardW).height(cardH)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(
                        ctxRow("New File...", FluentTokens.IC_PLUS, 6, t.textPrimary, t,
                                () -> dispatch.accept(new EditorIntent.MenuAction("newFile"))),
                        ctxRow("Rename (F2)", FluentTokens.IC_PEN, 38, t.textPrimary, t,
                                () -> dispatch.accept(new EditorIntent.StartRename(fi))),
                        ctxRow("Delete", FluentTokens.IC_TRASH, 70, t.semanticDanger, t,
                                () -> dispatch.accept(new EditorIntent.DeleteFile(fi))));
        return dismissibleShell(W, H, 0x00000000, dispatch, card);
    }

    private static El ctxRow(String label, String glyph, int y, int fg, FluentTokens t, El.Handler onClick) {
        return FluentTokens.flatButton().x(4).y(y).width(176).height(30)
                .bgColor(t.surfaceFlyout).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(onClick)
                .children(
                        FluentTokens.icon(glyph, 12, fg).x(10).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiLabel(label, 13, fg).x(30).y(0).align(LvAlign.LEFT_MID));
    }

    // --- 3. Command Palette (Module B: 580x360 centered below Title Bar) ----
    private static El commandPalette(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        return io.lvjb.ui.FocusGroupScope.provide(2, () -> {
            int pw = Math.min(600, W - 40);
            int ph = Math.min(360, Math.max(160, H - FluentTokens.TITLE_H - FluentTokens.STATUS_H - 20));
            int px = Math.max(8, (W - pw) / 2);
            int py = FluentTokens.TITLE_H + 8;

        List<CommandEntry> matches = EditorStore.filterCommands(s.commandQuery, s.workspaceNames);
        List<El> kids = new ArrayList<>();

        // Controlled input box with 2px focus bottom accent
        kids.add(El.box().x(10).y(10).width(pw - 20).height(34)
                .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                .children(
                        FluentTokens.icon(FluentTokens.IC_SEARCH, 12, t.accentPrimary).x(10).y(0).align(LvAlign.LEFT_MID),
                        El.textArea().x(28).y(3).width(pw - 56).height(26).oneLine(true)
                                .text(s.commandQuery).bgColor(t.surfaceInput).textColor(t.textPrimary)
                                .borderWidth(0).padAll(2).focusable().autoFocus(1)
                                .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateCommandQuery(v)))
                                .onKey(k -> {
                                    if (k == io.lvjb.ui.KeyCode.ESC) dispatch.accept(new EditorIntent.DismissDialog());
                                    else if (k == io.lvjb.ui.KeyCode.DOWN) dispatch.accept(new EditorIntent.SelectCommandIndex(1));
                                    else if (k == io.lvjb.ui.KeyCode.UP) dispatch.accept(new EditorIntent.SelectCommandIndex(-1));
                                    else if (k == io.lvjb.ui.KeyCode.ENTER && !matches.isEmpty()) {
                                        int idx = Math.max(0, Math.min(s.commandSelectedIndex, matches.size() - 1));
                                        dispatch.accept(new EditorIntent.ExecuteCommand(matches.get(idx).id));
                                    }
                                }),
                        El.box().x(0).y(32).width(pw - 20).height(2).bgColor(t.strokeFocus)
                                .borderWidth(0).radius(0).padAll(0).clickable(false)));

        // Results list (34px row height)
        int ry = 52;
        int shown = Math.min(matches.size(), 8);
        for (int i = 0; i < shown; i++) {
            CommandEntry ce = matches.get(i);
            boolean sel = i == s.commandSelectedIndex;
            final String cmdId = ce.id;
            List<El> rowKids = new ArrayList<>();
            if (sel) {
                rowKids.add(El.box().x(2).y(9).width(3).height(16)
                        .bgColor(t.accentPrimary).borderWidth(0).radius(2).padAll(0).clickable(false));
            }
            rowKids.add(FluentTokens.icon("File".equals(ce.category) ? FluentTokens.IC_FILE : FluentTokens.IC_BOLT,
                    11, sel ? t.accentPrimary : t.textSecondary).x(12).y(0).align(LvAlign.LEFT_MID));
            rowKids.add(FluentTokens.uiLabel(ce.label, 12, sel ? t.textPrimary : t.textSecondary)
                    .x(30).y(0).align(LvAlign.LEFT_MID));
            if (ce.shortcut != null && !ce.shortcut.isEmpty()) {
                rowKids.add(El.box().x(pw - 98).y(7).width(68).height(20)
                        .bgColor(t.fillControl).borderWidth(0).radius(4).padAll(0).clickable(false)
                        .children(FluentTokens.uiLabel(ce.shortcut, 10, t.textSecondary).align(LvAlign.CENTER)));
            }
            kids.add(FluentTokens.flatButton().x(10).y(ry).width(pw - 20).height(34)
                    .bgColor(sel ? t.fillSelected : t.surfaceFlyout)
                    .borderWidth(sel ? 1 : 0).borderColor(t.accentPrimary)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ExecuteCommand(cmdId)))
                    .children(rowKids.toArray(new El[0])));
            ry += 35;
        }
        if (shown == 0) {
            kids.add(FluentTokens.uiLabel("No matching files or commands", 12, t.textDisabled).x(18).y(62));
        }

        El card = El.box().x(px).y(py).width(pw).height(ph)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
        return dismissibleShell(W, H, t.fillScrim, dispatch, card);
        });
    }

    // --- 4. Find & Replace Widget (Module B: 360px top-right of editor) -----
    private static El findReplaceWidget(EditorState s, Consumer<EditorIntent> dispatch,
                                        int editorX, int editorY, int editorW, FluentTokens t) {
        int fw = 376;
        int fh = s.replaceOpen ? 84 : 44;
        int fx = Math.max(editorX + 8, editorX + editorW - fw - (s.showMinimap ? 74 : 14));
        int fy = editorY + 6;

        List<El> kids = new ArrayList<>();
        // Expand replace chevron
        kids.add(FluentTokens.flatButton().x(4).y(10).width(20).height(24)
                .bgColor(t.surfaceFlyout).borderWidth(0).radius(4).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.OpenFind(!s.replaceOpen)))
                .children(FluentTokens.icon(s.replaceOpen ? FluentTokens.IC_CHEV_D : FluentTokens.IC_CHEV_R,
                        10, t.textSecondary).align(LvAlign.CENTER)));

        // Find textArea (stable key + autoFocus + Enter->Next / Esc->Close)
        kids.add(El.box().x(26).y(7).width(142).height(30)
                .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                .children(El.textArea().key("find-input").x(4).y(2).width(134).height(24).oneLine(true)
                        .text(s.findQuery).bgColor(t.surfaceInput).textColor(t.textPrimary)
                        .borderWidth(0).padAll(2).focusable().autoFocus(1)
                        .onFocused(() -> dispatch.accept(new EditorIntent.SetInputFocus("find")))
                        .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateFindQuery(v)))
                        .onKey(k -> {
                            if (k == io.lvjb.ui.KeyCode.ENTER) dispatch.accept(new EditorIntent.FindStep(1));
                            else if (k == io.lvjb.ui.KeyCode.ESC) dispatch.accept(new EditorIntent.CloseFind());
                        })));

        // 3 toggle buttons: Aa (case), ab (word), .* (regex)
        kids.add(optToggle("Aa", 172, 10, s.findCaseSensitive, t,
                () -> dispatch.accept(new EditorIntent.ToggleFindOption("case"))));
        kids.add(optToggle("ab", 198, 10, s.findWholeWord, t,
                () -> dispatch.accept(new EditorIntent.ToggleFindOption("word"))));
        kids.add(optToggle(".*", 224, 10, s.findRegex, t,
                () -> dispatch.accept(new EditorIntent.ToggleFindOption("regex"))));

        // Match count "2 of 14"
        String countTxt = s.findQuery.isEmpty() ? "Find"
                : (s.findMatchCount == 0 ? "0/0" : ((s.findMatchIndex + 1) + "/" + s.findMatchCount));
        kids.add(FluentTokens.uiLabel(countTxt, 11, s.findMatchCount > 0 ? t.textPrimary : t.textDisabled)
                .x(252).y(14));

        // Prev / Next / Close
        kids.add(miniIconBtn(FluentTokens.IC_ARROW_UP, 298, 10, t, () -> dispatch.accept(new EditorIntent.FindStep(-1))));
        kids.add(miniIconBtn(FluentTokens.IC_ARROW_DN, 322, 10, t, () -> dispatch.accept(new EditorIntent.FindStep(1))));
        kids.add(miniIconBtn(FluentTokens.IC_CLOSE, 346, 10, t, () -> dispatch.accept(new EditorIntent.CloseFind())));

        // Optional Replace row
        if (s.replaceOpen) {
            kids.add(El.box().x(26).y(45).width(222).height(30)
                    .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                    .children(El.textArea().key("replace-input").x(4).y(2).width(214).height(24).oneLine(true)
                            .text(s.replaceQuery).bgColor(t.surfaceInput).textColor(t.textPrimary)
                            .borderWidth(0).padAll(2).focusable()
                            .onFocused(() -> dispatch.accept(new EditorIntent.SetInputFocus("replace")))
                            .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateReplaceQuery(v)))
                            .onKey(k -> {
                                if (k == io.lvjb.ui.KeyCode.ENTER) dispatch.accept(new EditorIntent.ReplaceCurrent());
                                else if (k == io.lvjb.ui.KeyCode.ESC) dispatch.accept(new EditorIntent.CloseFind());
                            })));
            kids.add(FluentTokens.flatButton().x(254).y(47).width(54).height(26)
                    .bgColor(t.fillControl).borderWidth(0).radius(4).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ReplaceCurrent()))
                    .children(FluentTokens.uiLabel("Replace", 11, t.textPrimary).align(LvAlign.CENTER)));
            kids.add(FluentTokens.flatButton().x(312).y(47).width(56).height(26)
                    .bgColor(t.accentBrand).borderWidth(0).radius(4).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ReplaceAll()))
                    .children(FluentTokens.uiBoldLabel("All", 11, t.accentOnBrand).align(LvAlign.CENTER)));
        }

        return El.box().x(fx).y(fy).width(fw).height(fh)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static El optToggle(String label, int x, int y, boolean on, FluentTokens t, El.Handler onClick) {
        return FluentTokens.flatButton().x(x).y(y).width(24).height(24)
                .bgColor(on ? t.accentBrand : t.fillControl)
                .borderWidth(0).radius(4).padAll(0).onClicked(onClick)
                .children(FluentTokens.uiBoldLabel(label, 10, on ? t.accentOnBrand : t.textSecondary)
                        .align(LvAlign.CENTER));
    }

    private static El miniIconBtn(String glyph, int x, int y, FluentTokens t, El.Handler onClick) {
        return FluentTokens.flatButton().x(x).y(y).width(22).height(24)
                .bgColor(t.surfaceFlyout).borderWidth(0).radius(4).padAll(0).onClicked(onClick)
                .children(FluentTokens.icon(glyph, 10, t.textSecondary).align(LvAlign.CENTER));
    }

    // --- 5. IntelliSense Popup + Side Documentation Card (Module C) ---------
    private static El intelliSensePopup(EditorState s, Consumer<EditorIntent> dispatch,
                                        int W, int H, int editorX, int editorY, FluentTokens t) {
        Doc d = s.activeDoc();
        int lh = d != null && d.ctl.lineHeight > 0 ? d.ctl.lineHeight : 25;
        int adv = d != null && d.ctl.advance > 0 ? d.ctl.advance : 11;
        int scrollPx = d != null ? d.ctl.scrollY : 0;
        int cursorScreenY = d != null ? (editorY + d.cursorLine * lh - scrollPx) : (editorY + 2 * lh);
        int col = d != null ? d.cursorCol : 4;

        int listW = 268, docW = 304;
        int totalItems = s.intelliSenseItems.size();
        int visibleRows = Math.min(totalItems, 6);
        int listH = visibleRows * 32 + 10;
        int docH = Math.max(142, listH);

        int px = Math.max(8, Math.min(W - listW - 12, editorX + 60 + col * adv));
        int belowY = cursorScreenY + lh + 4;
        int aboveY = cursorScreenY - listH - 4;
        int maxBottom = H - FluentTokens.STATUS_H - 8;
        int py = (belowY + listH <= maxBottom) ? belowY
                : (aboveY >= FluentTokens.TITLE_H + 4 ? aboveY : Math.max(FluentTokens.TITLE_H + 4, maxBottom - listH));

        int rowW = listW - 12;
        List<El> rows = new ArrayList<>();
        for (int i = 0; i < totalItems; i++) {
            final int idx = i;
            IntelliSenseProvider.Item it = s.intelliSenseItems.get(i);
            boolean sel = i == s.intelliSenseSelected;
            List<El> rk = new ArrayList<>();
            if (sel) {
                rk.add(El.box().x(2).y(6).width(3).height(18)
                        .bgColor(t.accentPrimary).borderWidth(0).radius(2).padAll(0).clickable(false));
            }
            rk.add(FluentTokens.icon(FluentTokens.IC_CODE, 10,
                    sel ? t.accentPrimary : t.textSecondary).x(10).y(0).align(LvAlign.LEFT_MID));
            String lbl = it.label.length() > 22 ? (it.label.substring(0, 20) + "..") : it.label;
            rk.add(FluentTokens.monoLabel(lbl, 12, sel ? t.textPrimary : t.textSecondary)
                    .x(26).y(0).width(rowW - 90).align(LvAlign.LEFT_MID));
            rk.add(FluentTokens.uiLabel(it.returnType, 10, t.textDisabled)
                    .x(rowW - 60).y(0).align(LvAlign.LEFT_MID));

            rows.add(FluentTokens.flatButton().width(rowW).height(30)
                    .bgColor(sel ? t.fillSelected : t.surfaceFlyout)
                    .borderWidth(sel ? 1 : 0).borderColor(t.accentPrimary).radius(4).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.AcceptIntelliSense(idx)))
                    .children(rk.toArray(new El[0])));
        }

        El listCard = El.column(2).x(px).y(py).width(listW).height(listH)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(4)
                .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                .children(rows.toArray(new El[0]));

        // Documentation Flyout next to listCard (auto-flip left if right overflows; clamp Y)
        int docX = (px + listW + 4 + docW <= W - 8) ? (px + listW + 4) : Math.max(8, px - docW - 4);
        int docY = Math.max(FluentTokens.TITLE_H + 4, Math.min(maxBottom - docH, py));
        IntelliSenseProvider.Item selItem = s.intelliSenseItems.get(
                Math.max(0, Math.min(s.intelliSenseSelected, s.intelliSenseItems.size() - 1)));
        El docCard = El.box().x(docX).y(docY).width(docW).height(docH)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0)
                .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                .children(
                        FluentTokens.monoLabel(selItem.label + " : " + selItem.returnType, 12, t.accentPrimary)
                                .x(12).y(10).width(docW - 24),
                        El.box().x(12).y(32).width(docW - 24).height(1).bgColor(t.strokeCard).borderWidth(0),
                        FluentTokens.uiLabel(selItem.summary, 12, t.textPrimary).x(12).y(40).width(docW - 24),
                        FluentTokens.uiBoldLabel("Parameters", 11, t.textSecondary).x(12).y(78),
                        FluentTokens.uiLabel(selItem.params, 11, t.textPrimary).x(12).y(94).width(docW - 24),
                        FluentTokens.uiBoldLabel("Returns", 11, t.textSecondary).x(12).y(112),
                        FluentTokens.uiLabel(selItem.returns, 11, t.textPrimary).x(12).y(126).width(docW - 24));

        return El.box().x(0).y(0).width(W).height(H).bgColor(0x00000000).borderWidth(0).padAll(0)
                .clickable(false).scrollable(false).children(listCard, docCard);
    }

    // --- 6. Status Bar Flyouts (Module D) -----------------------------------
    private static El statusFlyout(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        String which = s.statusFlyout;
        List<El> rows = new ArrayList<>();
        int fw = 260, fh = 180, fx = 10;
        // Exact StatusBar right-to-left pill positions (mirrors StatusBarView.render)
        int roW = s.readOnly ? 124 : 118;
        int roX = W - 8 - roW;
        int langX = roX - 84 - 96 - 88;
        int encX = langX - 72;
        int indX = encX - 84;

        if ("branch".equals(which)) {
            fx = 8; fw = 250;
            rows.add(FluentTokens.uiBoldLabel("SWITCH GIT BRANCH", 11, t.textSecondary).x(12).y(10));
            int ry = 32;
            for (String br : s.gitBranches) {
                boolean cur = br.equals(s.gitBranch);
                rows.add(flyoutRow(br, cur, 4, ry, fw - 8, t,
                        () -> dispatch.accept(new EditorIntent.SelectBranch(br))));
                ry += 30;
            }
            rows.add(El.box().x(8).y(ry + 2).width(fw - 16).height(1).bgColor(t.strokeCard).borderWidth(0));
            rows.add(FluentTokens.flatButton().x(8).y(ry + 8).width(fw - 16).height(28)
                    .bgColor(t.accentBrand).borderWidth(0).radius(4).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.CreateBranch("feat/patch-" + (s.gitBranches.size() + 1))))
                    .children(FluentTokens.uiBoldLabel("+ Create New Branch", 11, t.accentOnBrand).align(LvAlign.CENTER)));
            fh = ry + 44;
        } else if ("indent".equals(which)) {
            fw = 230; fx = indX + 40 - fw / 2;
            rows.add(FluentTokens.uiBoldLabel("INDENTATION", 11, t.textSecondary).x(12).y(10));
            Doc d = s.activeDoc();
            int curSp = d != null ? d.indentSpaces : 4;
            boolean useSp = d == null || d.useSpaces;
            rows.add(flyoutRow("Spaces: 2", useSp && curSp == 2, 4, 32, fw - 8, t,
                    () -> dispatch.accept(new EditorIntent.SetIndent(2, true))));
            rows.add(flyoutRow("Spaces: 4", useSp && curSp == 4, 4, 62, fw - 8, t,
                    () -> dispatch.accept(new EditorIntent.SetIndent(4, true))));
            rows.add(flyoutRow("Spaces: 8", useSp && curSp == 8, 4, 92, fw - 8, t,
                    () -> dispatch.accept(new EditorIntent.SetIndent(8, true))));
            rows.add(flyoutRow("Indent Using Tabs", !useSp, 4, 122, fw - 8, t,
                    () -> dispatch.accept(new EditorIntent.SetIndent(4, false))));
            fh = 158;
        } else if ("encoding".equals(which)) {
            fw = 220; fx = encX + 34 - fw / 2;
            rows.add(FluentTokens.uiBoldLabel("FILE ENCODING", 11, t.textSecondary).x(12).y(10));
            Doc d = s.activeDoc();
            String enc = d != null ? d.encoding : "UTF-8";
            String[] encs = {"UTF-8", "UTF-16 LE", "ASCII"};
            int ry = 32;
            for (String e : encs) {
                rows.add(flyoutRow(e, e.equals(enc), 4, ry, fw - 8, t,
                        () -> dispatch.accept(new EditorIntent.SetEncoding(e))));
                ry += 30;
            }
            fh = ry + 8;
        } else if ("language".equals(which)) {
            fw = 240; fx = langX + 42 - fw / 2;
            rows.add(FluentTokens.uiBoldLabel("SELECT LANGUAGE MODE", 11, t.textSecondary).x(12).y(10));
            Doc d = s.activeDoc();
            String curLang = d != null ? d.lang : "Plain Text";
            String[] langs = {"Java", "C++", "Python", "HTML", "Shell", "Markdown", "Plain Text"};
            int ry = 32;
            for (String l : langs) {
                rows.add(flyoutRow(l, l.equals(curLang), 4, ry, fw - 8, t,
                        () -> dispatch.accept(new EditorIntent.SetLanguage(l))));
                ry += 28;
            }
            fh = ry + 8;
        } else if ("readonly".equals(which)) {
            fw = 268; fx = W - 8 - fw; fh = 136;
            rows.add(FluentTokens.uiBoldLabel("WRITE PROTECTION", 11, t.textSecondary).x(12).y(10));
            rows.add(FluentTokens.uiLabel(
                    s.readOnly ? "Editor is locked (Read-only ON)." : "Editor is writable (Read-only OFF).",
                    12, s.readOnly ? t.semanticWarning : t.textPrimary).x(12).y(36));
            rows.add(FluentTokens.uiLabel("Navigation and selection remain active.", 11, t.textSecondary).x(12).y(58));
            rows.add(FluentTokens.flatButton().x(12).y(88).width(fw - 24).height(34)
                    .bgColor(s.readOnly ? t.accentBrand : t.semanticWarningBg)
                    .borderWidth(s.readOnly ? 0 : 1).borderColor(t.semanticWarning)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ToggleReadOnly()))
                    .children(FluentTokens.uiBoldLabel(
                            s.readOnly ? "Unlock File (Make Writable)" : "Enable Read-only Protection",
                            12, s.readOnly ? t.accentOnBrand : t.semanticWarning).align(LvAlign.CENTER)));
        } else if ("settings".equals(which)) {
            fx = FluentTokens.ACT_W + 6; fw = 250;
            rows.add(FluentTokens.uiBoldLabel("APPEARANCE & EDITOR", 11, t.textSecondary).x(12).y(10));
            rows.add(flyoutRow("Theme: " + (s.darkMode ? "Fluent Dark" : "Fluent Light"), true, 4, 32, fw - 8, t,
                    () -> dispatch.accept(new EditorIntent.ToggleTheme())));
            rows.add(flyoutRow("Minimap: " + (s.showMinimap ? "Visible" : "Hidden"), s.showMinimap, 4, 62, fw - 8, t,
                    () -> dispatch.accept(new EditorIntent.ToggleMinimap())));
            rows.add(FluentTokens.uiBoldLabel("FONT SIZE (" + s.editorFontSize + "px)", 10, t.textSecondary).x(12).y(98));
            int[] sizes = {12, 14, 16, 18, 20};
            for (int i = 0; i < sizes.length; i++) {
                final int sz = sizes[i];
                boolean on = s.editorFontSize == sz;
                rows.add(FluentTokens.flatButton().x(12 + i * 45).y(118).width(40).height(26)
                        .bgColor(on ? t.accentBrand : t.fillControl).borderWidth(0).radius(4).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.SetEditorFontSize(sz)))
                        .children(FluentTokens.uiBoldLabel(String.valueOf(sz), 11,
                                on ? t.accentOnBrand : t.textPrimary).align(LvAlign.CENTER)));
            }
            fh = 156;
        }

        // Plan Item 7: anchor directly to the live StatusBar button via El.popover (ALIGN_TO + clamp)
        io.lvjb.runtime.Node anchor = StatusBarView.ANCHORS.get(which);
        if (anchor != null) {
            final int ffw = fw, ffh = fh;
            int align = "branch".equals(which) ? LvAlign.OUT_TOP_LEFT
                    : ("readonly".equals(which) ? LvAlign.OUT_TOP_RIGHT : LvAlign.OUT_TOP_MID);
            return El.popover(true, anchor, align, 0, -6,
                    () -> dispatch.accept(new EditorIntent.DismissDialog()),
                    () -> El.box().width(ffw).height(ffh)
                            .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                            .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                            .children(rows.toArray(new El[0])));
        }
        int fy = Math.max(FluentTokens.TITLE_H + 4, H - FluentTokens.STATUS_H - fh - 6);
        El card = El.box().x(Math.max(8, Math.min(fx, W - fw - 8))).y(fy).width(fw).height(fh)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(rows.toArray(new El[0]));
        return dismissibleShell(W, H, 0x00000000, dispatch, card);
    }

    private static El flyoutRow(String label, boolean checked, int x, int y, int w, FluentTokens t, El.Handler onClick) {
        List<El> kids = new ArrayList<>();
        if (checked) {
            kids.add(FluentTokens.icon(FluentTokens.IC_CHECK, 10, t.accentPrimary).x(10).y(0).align(LvAlign.LEFT_MID));
        }
        kids.add(FluentTokens.uiLabel(label, 12, checked ? t.textPrimary : t.textSecondary)
                .x(28).y(0).align(LvAlign.LEFT_MID));
        return FluentTokens.flatButton().x(x).y(y).width(w).height(26)
                .bgColor(checked ? t.fillSelected : t.surfaceFlyout)
                .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(onClick).children(kids.toArray(new El[0]));
    }

    // --- 7. Local File / Folder Browser Modal (scrollable directory list) ---
    private static El fileBrowserModal(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        return io.lvjb.ui.FocusGroupScope.provide(2, () -> {
            boolean folderMode = "folder".equals(s.fileBrowserMode);
            int dw = Math.min(640, W - 40);
            int dh = Math.min(500, H - FluentTokens.TITLE_H - FluentTokens.STATUS_H - 24);
            int dx = Math.max(8, (W - dw) / 2);
            int dy = Math.max(FluentTokens.TITLE_H + 6, Math.min(H - FluentTokens.STATUS_H - dh - 6, (H - dh) / 2));

            List<El> kids = new ArrayList<>();
            kids.add(FluentTokens.uiBoldLabel(folderMode ? "Open Local Folder" : "Open Local File", 16, t.textPrimary)
                    .x(18).y(14));
            kids.add(FluentTokens.flatButton().x(dw - 40).y(10).width(28).height(28)
                    .bgColor(t.surfaceFlyout).borderWidth(0).radius(5).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.DismissDialog()))
                    .children(FluentTokens.icon(FluentTokens.IC_CLOSE, 13, t.textSecondary).align(LvAlign.CENTER)));

            // Path input bar + Open button
            kids.add(El.box().x(18).y(48).width(dw - 104).height(36)
                    .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                    .children(
                            El.textArea().x(8).y(4).width(dw - 120).height(26).oneLine(true)
                                    .text(s.browserPathInput).bgColor(t.surfaceInput).textColor(t.textPrimary)
                                    .borderWidth(0).padAll(2).focusable().autoFocus(1)
                                    .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateBrowserPath(v)))
                                    .onKey(k -> {
                                        if (k == io.lvjb.ui.KeyCode.ENTER) dispatch.accept(new EditorIntent.ConfirmBrowserPath());
                                        else if (k == io.lvjb.ui.KeyCode.ESC) dispatch.accept(new EditorIntent.DismissDialog());
                                    }),
                            El.box().x(0).y(34).width(dw - 104).height(2).bgColor(t.strokeFocus).borderWidth(0).clickable(false)));
            kids.add(FluentTokens.flatButton().x(dw - 78).y(48).width(60).height(36)
                    .bgColor(t.fillControl).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ConfirmBrowserPath()))
                    .children(FluentTokens.uiBoldLabel("Open", 13, t.textPrimary).align(LvAlign.CENTER)));

            // Vertically scrollable directory entries list
            List<El> rows = new ArrayList<>();
            int rowW = dw - 48;
            if (!s.browserDir.isEmpty()) {
                int sep = Math.max(s.browserDir.lastIndexOf('\\'), s.browserDir.lastIndexOf('/'));
                String parent = sep > 2 ? s.browserDir.substring(0, sep) : (sep == 2 ? s.browserDir.substring(0, 3) : "");
                if (!parent.isEmpty() && !parent.equals(s.browserDir)) {
                    final String up = parent;
                    rows.add(FluentTokens.flatButton().width(rowW).height(32)
                            .bgColor(t.surfaceCard).borderWidth(0).radius(5).padAll(0)
                            .onClicked(() -> dispatch.accept(new EditorIntent.BrowseDir(up)))
                            .children(
                                    FluentTokens.icon(FluentTokens.IC_LEVEL_UP, 13, t.textSecondary).x(12).y(0).align(LvAlign.LEFT_MID),
                                    FluentTokens.uiLabel(".. (Up one level)", 14, t.textSecondary).x(34).y(0).align(LvAlign.LEFT_MID)));
                }
            }
            for (int i = 0; i < s.browserItems.size(); i++) {
                WorkspaceItem it = s.browserItems.get(i);
                if (folderMode && !it.directory) continue;
                final String target = it.fullPath;
                final boolean isDir = it.directory;
                rows.add(FluentTokens.flatButton().width(rowW).height(32)
                        .bgColor(t.surfaceCard).borderWidth(0).radius(5).padAll(0)
                        .onClicked(() -> {
                            if (isDir) dispatch.accept(new EditorIntent.BrowseDir(target));
                            else dispatch.accept(new EditorIntent.OpenLocalPath(target));
                        })
                        .children(
                                FluentTokens.icon(isDir ? FluentTokens.IC_FOLDER : FluentTokens.IC_FILE, 13,
                                        isDir ? t.semanticWarning : t.accentPrimary).x(12).y(0).align(LvAlign.LEFT_MID),
                                FluentTokens.uiLabel(it.name, 14, t.textPrimary).x(34).y(0).align(LvAlign.LEFT_MID)));
            }
            kids.add(El.column(2).x(18).y(94).width(dw - 36).height(Math.max(100, dh - 156))
                    .bgColor(t.surfaceCard).borderWidth(1).borderColor(t.strokeCard)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(4)
                    .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                    .children(rows.toArray(new El[0])));

            // Footer buttons
            if (folderMode) {
                final String curDir = s.browserDir;
                kids.add(FluentTokens.flatButton().x(dw - 188).y(dh - 48).width(170).height(36)
                        .bgColor(t.accentBrand).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.OpenLocalPath(curDir)))
                        .children(FluentTokens.uiBoldLabel("Select This Folder", 14, t.accentOnBrand).align(LvAlign.CENTER)));
            }
            kids.add(FluentTokens.flatButton().x(18).y(dh - 48).width(96).height(36)
                    .bgColor(t.fillControl).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.DismissDialog()))
                    .children(FluentTokens.uiLabel("Cancel", 14, t.textPrimary).align(LvAlign.CENTER)));

            El dialog = El.box().x(dx).y(dy).width(dw).height(dh)
                    .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                    .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                    .children(kids.toArray(new El[0]));
            return dismissibleShell(W, H, t.fillScrim, dispatch, dialog);
        });
    }

    // --- 7b. New File Modal (with file-type selector) -----------------------
    private static El newFileModal(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        return io.lvjb.ui.FocusGroupScope.provide(2, () -> {
            int dw = 440, dh = 276;
            int dx = Math.max(8, (W - dw) / 2);
            int dy = Math.max(FluentTokens.TITLE_H + 6, Math.min(H - FluentTokens.STATUS_H - dh - 6, (H - dh) / 2));
            List<El> kids = new ArrayList<>();
            kids.add(FluentTokens.uiBoldLabel("Create New File", 15, t.textPrimary).x(18).y(14));
            kids.add(FluentTokens.uiLabel("File name", 11, t.textSecondary).x(18).y(44));
            kids.add(El.box().x(18).y(62).width(dw - 36).height(32)
                    .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                    .children(
                            El.textArea().x(6).y(3).width(dw - 48).height(24).oneLine(true)
                                    .text(s.newFileName).bgColor(t.surfaceInput).textColor(t.textPrimary)
                                    .borderWidth(0).padAll(2).focusable().autoFocus(1)
                                    .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateNewFileName(v)))
                                    .onKey(k -> {
                                        if (k == io.lvjb.ui.KeyCode.ENTER || k == 13)
                                            dispatch.accept(new EditorIntent.ConfirmNewFile());
                                        else if (k == io.lvjb.ui.KeyCode.ESC)
                                            dispatch.accept(new EditorIntent.DismissDialog());
                                    }),
                            El.box().x(0).y(30).width(dw - 36).height(2).bgColor(t.strokeFocus).borderWidth(0).clickable(false)));

            kids.add(FluentTokens.uiLabel("File type (auto-sets extension & starter template)", 11, t.textSecondary)
                    .x(18).y(104));
            String[][] types = {
                {"Java", "Java (.java)"}, {"C++", "C++ (.cpp)"}, {"Python", "Python (.py)"},
                {"HTML", "HTML (.html)"}, {"Shell", "Shell (.sh)"}, {"Markdown", "Markdown (.md)"},
                {"Plain Text", "Text (.txt)"}
            };
            for (int i = 0; i < types.length; i++) {
                final String lang = types[i][0];
                boolean sel = lang.equals(s.newFileLang);
                int col = i % 3, row = i / 3;
                kids.add(FluentTokens.flatButton().x(18 + col * 136).y(124 + row * 32).width(130).height(26)
                        .bgColor(sel ? t.accentBrand : t.fillControl)
                        .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.SelectNewFileType(lang)))
                        .children(FluentTokens.uiBoldLabel(types[i][1], 11,
                                sel ? t.accentOnBrand : t.textPrimary).align(LvAlign.CENTER)));
            }

            kids.add(FluentTokens.flatButton().x(18).y(dh - 42).width(88).height(30)
                    .bgColor(t.fillControl).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.DismissDialog()))
                    .children(FluentTokens.uiLabel("Cancel", 12, t.textPrimary).align(LvAlign.CENTER)));
            kids.add(FluentTokens.flatButton().x(dw - 124).y(dh - 42).width(106).height(30)
                    .bgColor(t.accentBrand).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ConfirmNewFile()))
                    .children(FluentTokens.uiBoldLabel("Create File", 12, t.accentOnBrand).align(LvAlign.CENTER)));

            El dialog = El.box().x(dx).y(dy).width(dw).height(dh)
                    .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                    .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                    .children(kids.toArray(new El[0]));
            return dismissibleShell(W, H, t.fillScrim, dispatch, dialog);
        });
    }

    // --- 8. Go to Line Modal & About Modal (Fluent UI 2 restyled) -----------
    private static El gotoLineModal(EditorState s, Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        int dw = 246, dh = 354;
        int dx = Math.max(8, (W - dw) / 2);
        int dy = Math.max(FluentTokens.TITLE_H + 6, Math.min(H - FluentTokens.STATUS_H - dh - 6, (H - dh) / 2));
        List<El> kids = new ArrayList<>();
        kids.add(centeredLabel(dw, 14, "Go to Line", 15, t.textPrimary));
        kids.add(El.box().x(16).y(44).width(dw - 32).height(36)
                .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .children(
                        FluentTokens.monoLabel(s.gotoLineText.isEmpty() ? "_" : s.gotoLineText, 18, t.textPrimary)
                                .align(LvAlign.CENTER),
                        El.box().x(0).y(34).width(dw - 32).height(2).bgColor(t.strokeFocus).borderWidth(0).clickable(false)));
        String[][] rows = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"back", "0", "ok"}};
        for (int r = 0; r < 4; r++) for (int c = 0; c < 3; c++) {
            String k = rows[r][c];
            String label = k.equals("back") ? "Del" : k.equals("ok") ? "OK" : k;
            EditorIntent intent = k.equals("ok") ? new EditorIntent.GotoLineConfirm() : new EditorIntent.GotoLineInput(k);
            int bg = k.equals("ok") ? t.accentBrand : t.fillControl;
            int fg = k.equals("ok") ? t.accentOnBrand : t.textPrimary;
            kids.add(FluentTokens.flatButton().x(16 + c * 74).y(94 + r * 52).width(66).height(44)
                    .bgColor(bg).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(intent))
                    .children(FluentTokens.uiBoldLabel(label, 14, fg).align(LvAlign.CENTER)));
        }
        kids.add(FluentTokens.flatButton().x(16).y(306).width(dw - 32).height(32)
                .bgColor(t.fillControl).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.DismissDialog()))
                .children(FluentTokens.uiLabel("Cancel", 13, t.textPrimary).align(LvAlign.CENTER)));

        El dialog = El.box().x(dx).y(dy).width(dw).height(dh)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
        return dismissibleShell(W, H, t.fillScrim, dispatch, dialog);
    }

    private static El aboutModal(Consumer<EditorIntent> dispatch, int W, int H, FluentTokens t) {
        int dw = 400, dh = 220;
        int dx = Math.max(8, (W - dw) / 2);
        int dy = Math.max(FluentTokens.TITLE_H + 6, Math.min(H - FluentTokens.STATUS_H - dh - 6, (H - dh) / 2));
        El dialog = El.box().x(dx).y(dy).width(dw).height(dh)
                .bgColor(t.surfaceFlyout).borderWidth(1).borderColor(t.strokeFlyout)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(
                        centeredLabel(dw, 20, "LVJB RichEdit Studio (Fluent UI 2)", 16, t.textPrimary),
                        centeredLabel(dw, 54, "MVI Architecture - LVGL 9.6.1 + Java 11 (java.base)", 12, t.textSecondary),
                        centeredLabel(dw, 78, "Dark & Light Themes - 5 Languages - Hybrid Virtualization", 12, t.textSecondary),
                        centeredLabel(dw, 102, "Split View - Command Palette - Find/Replace - IntelliSense", 12, t.accentPrimary),
                        FluentTokens.flatButton().x((dw - 110) / 2).y(156).width(110).height(36)
                                .bgColor(t.accentBrand).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                                .onClicked(() -> dispatch.accept(new EditorIntent.DismissDialog()))
                                .children(FluentTokens.uiBoldLabel("OK", 13, t.accentOnBrand).align(LvAlign.CENTER)));
        return dismissibleShell(W, H, t.fillScrim, dispatch, dialog);
    }

    private static El dismissibleShell(int W, int H, int scrimColor, Consumer<EditorIntent> dispatch, El card) {
        return El.box().x(0).y(0).width(W).height(H).bgColor(0x00000000).borderWidth(0).padAll(0).scrollable(false)
                .children(
                        FluentTokens.flatButton().x(0).y(0).width(W).height(H).bgColor(scrimColor).borderWidth(0).radius(0).padAll(0)
                                .onClicked(() -> dispatch.accept(new EditorIntent.DismissDialog())),
                        card);
    }

    private static El centeredLabel(int w, int y, String text, int px, int color) {
        return El.box().x(0).y(y).width(w).height(px + 10).bgColor(0x00000000).borderWidth(0).padAll(0)
                .children(FluentTokens.uiBoldLabel(text, px, color).align(LvAlign.CENTER));
    }
}
