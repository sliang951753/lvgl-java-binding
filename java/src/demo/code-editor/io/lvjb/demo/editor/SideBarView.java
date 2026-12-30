package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.demo.editor.EditorState.SearchHit;
import io.lvjb.generated.LvAlign;
import io.lvjb.runtime.EventMask;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Side Bar Card (8px radius, 1px subtle border):
 * <ul>
 *   <li>0 Explorer: 28px rows, blue pill indicator, inline rename (textArea + bottom focus line),
 *       long-press &amp; ellipsis context menu, New File button.</li>
 *   <li>1 Search: live cross-file search input + case toggle + clickable jump results.</li>
 *   <li>2 Source Control: modified/dirty files list + Commit All action.</li>
 *   <li>3 Run &amp; Debug: quick launch profiles.</li>
 *   <li>4 Extensions: installed syntax highlighters &amp; RichEdit capabilities.</li>
 * </ul>
 */
public final class SideBarView {
    private SideBarView() {}

    private static final int DIR_VER = (1 << 2) | (1 << 3);

    private static final String[] HEADERS = {
        "EXPLORER", "SEARCH", "SOURCE CONTROL", "RUN AND DEBUG", "EXTENSIONS"
    };

    public static El render(EditorState s, Consumer<EditorIntent> dispatch,
                            int x, int y, int w, int h, FluentTokens t) {
        List<El> kids = new ArrayList<>();

        // Header row
        kids.add(FluentTokens.uiBoldLabel(HEADERS[Math.max(0, Math.min(s.activity, 4))], 13, t.textSecondary)
                .x(14).y(11));
        if (s.activity == 0) {
            kids.add(FluentTokens.flatButton().x(w - 64).y(6).width(26).height(26)
                    .bgColor(t.surfaceCard).borderWidth(0).radius(5).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.OpenNewFileDialog()))
                    .children(FluentTokens.icon(FluentTokens.IC_PLUS, 13, t.textSecondary).align(LvAlign.CENTER)));
        }
        // Width cycle button (220 / 270 / 340px resize helper)
        kids.add(FluentTokens.flatButton().x(w - 34).y(6).width(26).height(26)
                .bgColor(t.surfaceCard).borderWidth(0).radius(5).padAll(0)
                .onClicked(() -> {
                    int next = s.sidebarWidth < 260 ? 270 : (s.sidebarWidth < 330 ? 340 : 220);
                    dispatch.accept(new EditorIntent.ResizeSidebar(next));
                })
                .children(FluentTokens.icon(FluentTokens.IC_ELLIPSIS, 13, t.textSecondary).align(LvAlign.CENTER)));

        if (s.activity == 0) renderExplorer(s, dispatch, w, h, t, kids);
        else if (s.activity == 1) renderSearch(s, dispatch, w, h, t, kids);
        else if (s.activity == 2) renderSourceControl(s, dispatch, w, h, t, kids);
        else if (s.activity == 3) renderRunDebug(s, dispatch, w, t, kids);
        else renderExtensions(w, t, kids);

        return El.box().x(x).y(y).width(w).height(h)
                .bgColor(t.surfaceCard).borderWidth(1).borderColor(t.strokeCard)
                .radius(FluentTokens.RADIUS_CARD).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }

    private static void renderExplorer(EditorState s, Consumer<EditorIntent> dispatch,
                                       int w, int h, FluentTokens t, List<El> kids) {
        String folderTitle = folderName(s.workspaceDir);
        kids.add(FluentTokens.icon(FluentTokens.IC_CHEV_D, 11, t.textSecondary).x(12).y(42));
        kids.add(FluentTokens.uiBoldLabel(folderTitle, 13, t.textPrimary).x(28).y(39).width(w - 64));
        // Open Folder button in section header
        kids.add(FluentTokens.flatButton().x(w - 34).y(35).width(26).height(24)
                .bgColor(t.surfaceCard).borderWidth(0).radius(4).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.OpenFileBrowser("folder")))
                .children(FluentTokens.icon(FluentTokens.IC_FOLDER_OP, 13, t.accentPrimary).align(LvAlign.CENTER)));

        List<El> rows = new ArrayList<>();
        // Only show ".." when inside a subdirectory BELOW workspaceRoot (cannot escape root!)
        if (!s.workspaceDir.isEmpty() && !s.workspaceDir.equals(s.workspaceRoot)) {
            rows.add(FluentTokens.flatButton().width(w - 16).height(30)
                    .bgColor(t.surfaceCard).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.NavigateUpDir()))
                    .children(
                            FluentTokens.icon(FluentTokens.IC_LEVEL_UP, 13, t.textSecondary).x(12).y(0).align(LvAlign.LEFT_MID),
                            FluentTokens.uiLabel(".. (Back)", 14, t.textSecondary).x(32).y(0).align(LvAlign.LEFT_MID)));
        }

        for (int i = 0; i < s.workspaceItems.size(); i++) {
            final int idx = i;
            WorkspaceItem item = s.workspaceItems.get(i);
            String name = item.name;
            boolean active = !item.directory && s.activeDoc() != null && s.activeDoc().fullPath.equals(item.fullPath);
            boolean dirty = !item.directory && isDirty(s, item.fullPath);

            if (s.renamingFileIndex == i && !item.directory) {
                rows.add(El.box().width(w - 16).height(32)
                        .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                        .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                        .children(
                                El.textArea().x(4).y(2).width(w - 76).height(26).oneLine(true)
                                        .text(s.renameText).bgColor(t.surfaceInput).textColor(t.textPrimary)
                                        .borderWidth(0).padAll(2).focusable().autoFocus(1)
                                        .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateRenameText(v)))
                                        .onKey(k -> {
                                            if (k == io.lvjb.ui.KeyCode.ENTER) dispatch.accept(new EditorIntent.CommitRename());
                                            else if (k == io.lvjb.ui.KeyCode.ESC) dispatch.accept(new EditorIntent.CancelRename());
                                        }),
                                El.box().x(0).y(30).width(w - 16).height(2).bgColor(t.strokeFocus)
                                        .borderWidth(0).radius(0).padAll(0).clickable(false),
                                FluentTokens.flatButton().x(w - 68).y(3).width(24).height(24)
                                        .bgColor(t.accentBrand).borderWidth(0).radius(4).padAll(0)
                                        .onClicked(() -> dispatch.accept(new EditorIntent.CommitRename()))
                                        .children(FluentTokens.icon(FluentTokens.IC_CHECK, 11, t.accentOnBrand).align(LvAlign.CENTER)),
                                FluentTokens.flatButton().x(w - 42).y(3).width(24).height(24)
                                        .bgColor(t.fillControl).borderWidth(0).radius(4).padAll(0)
                                        .onClicked(() -> dispatch.accept(new EditorIntent.CancelRename()))
                                        .children(FluentTokens.icon(FluentTokens.IC_CLOSE, 11, t.textPrimary).align(LvAlign.CENTER))));
            } else {
                List<El> rowKids = new ArrayList<>();
                if (active) {
                    rowKids.add(El.box().x(2).y(7).width(3).height(18)
                            .bgColor(t.accentPrimary).borderWidth(0).radius(2).padAll(0).clickable(false));
                }
                rowKids.add(FluentTokens.icon(item.directory ? FluentTokens.IC_FOLDER : FluentTokens.IC_FILE, 13,
                        item.directory ? t.semanticWarning : (active ? t.accentPrimary : t.textSecondary))
                        .x(12).y(0).align(LvAlign.LEFT_MID));
                rowKids.add(FluentTokens.uiLabel(name, 14, active ? t.textPrimary : t.textSecondary)
                        .x(32).y(0).align(LvAlign.LEFT_MID));
                if (dirty) {
                    rowKids.add(El.box().x(w - 52).y(13).width(7).height(7)
                            .bgColor(t.accentPrimary).borderWidth(0).radius(4).padAll(0).clickable(false));
                }
                if (!item.directory) {
                    rowKids.add(FluentTokens.flatButton().x(w - 42).y(3).width(24).height(26)
                            .bgColor(active ? t.fillSelected : t.surfaceCard)
                            .borderWidth(0).radius(4).padAll(0)
                            .onClicked(() -> dispatch.accept(new EditorIntent.OpenContextMenu(idx)))
                            .children(FluentTokens.icon(FluentTokens.IC_ELLIPSIS, 11, t.textSecondary).align(LvAlign.CENTER)));
                }

                rows.add(FluentTokens.flatButton().width(w - 16).height(32)
                        .bgColor(active ? t.fillSelected : t.surfaceCard)
                        .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                        .onClicked(() -> dispatch.accept(new EditorIntent.OpenFile(idx)))
                        .onValue(EventMask.LONG_PRESSED, (px, py) -> {
                            if (!item.directory) dispatch.accept(new EditorIntent.OpenContextMenu(idx));
                        })
                        .children(rowKids.toArray(new El[0])));
            }
        }
        // Vertically scrollable Explorer file tree!
        kids.add(El.column(2).x(8).y(64).width(w - 14).height(Math.max(60, h - 70))
                .bgColor(t.surfaceCard).borderWidth(0).radius(0).padAll(0)
                .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                .children(rows.toArray(new El[0])));
    }

    private static String folderName(String dir) {
        if (dir == null || dir.isEmpty()) return "LVJB-WORKSPACE";
        String clean = dir.endsWith("\\") || dir.endsWith("/") ? dir.substring(0, dir.length() - 1) : dir;
        int sep = Math.max(clean.lastIndexOf('\\'), clean.lastIndexOf('/'));
        String base = sep >= 0 ? clean.substring(sep + 1) : clean;
        return base.isEmpty() ? clean : base.toUpperCase();
    }

    private static void renderSearch(EditorState s, Consumer<EditorIntent> dispatch,
                                     int w, int h, FluentTokens t, List<El> kids) {
        // Search input + Case toggle
        kids.add(El.box().x(10).y(38).width(w - 20).height(30)
                .bgColor(t.surfaceInput).borderWidth(1).borderColor(t.strokeInput)
                .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                .children(
                        El.textArea().x(4).y(2).width(w - 54).height(24).oneLine(true)
                                .text(s.searchQuery).bgColor(t.surfaceInput).textColor(t.textPrimary)
                                .borderWidth(0).padAll(2).focusable().autoFocus(1)
                                .onFocused(() -> dispatch.accept(new EditorIntent.SetInputFocus("sidebarSearch")))
                                .onTextChanged(v -> dispatch.accept(new EditorIntent.UpdateSidebarSearch(v)))
                                .onKey(k -> {
                                    if (k == io.lvjb.ui.KeyCode.ENTER && !s.searchResults.isEmpty()) {
                                        SearchHit first = s.searchResults.get(0);
                                        dispatch.accept(new EditorIntent.JumpToLocation(first.fileName, first.line, first.col));
                                    }
                                }),
                        FluentTokens.flatButton().x(w - 48).y(3).width(24).height(24)
                                .bgColor(s.searchCaseSensitive ? t.accentBrand : t.fillControl)
                                .borderWidth(0).radius(3).padAll(0)
                                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleSidebarSearchCase()))
                                .children(FluentTokens.uiBoldLabel("Aa", 11,
                                        s.searchCaseSensitive ? t.accentOnBrand : t.textSecondary).align(LvAlign.CENTER))));

        String summary = s.searchQuery.isEmpty()
                ? "Type to search across workspace"
                : (s.searchResults.size() + " result(s)");
        kids.add(FluentTokens.uiLabel(summary, 12, t.textSecondary).x(12).y(76));

        List<El> hitRows = new ArrayList<>();
        Doc curDoc = s.activeDoc();
        String qTrim = s.searchQuery == null ? "" : s.searchQuery.trim();
        int rowW = w - 20;
        for (int i = 0; i < s.searchResults.size(); i++) {
            SearchHit hit = s.searchResults.get(i);
            boolean activeHit = curDoc != null && curDoc.name.equals(hit.fileName) && curDoc.cursorLine == hit.line;
            List<El> rk = new ArrayList<>();
            // Left accent bar for highlighted candidate
            rk.add(El.box().x(0).y(6).width(3).height(34)
                    .bgColor(activeHit ? t.accentPrimary : t.strokeCard)
                    .borderWidth(0).radius(2).padAll(0).clickable(false));
            rk.add(FluentTokens.uiBoldLabel(hit.fileName + ":" + (hit.line + 1), 13,
                    activeHit ? t.accentPrimary : t.textPrimary).x(10).y(4));
            if (!qTrim.isEmpty()) {
                String badge = qTrim.length() > 10 ? qTrim.substring(0, 10) : qTrim;
                int bw = Math.min(82, Math.max(28, badge.length() * 8 + 12));
                rk.add(El.box().x(rowW - bw - 6).y(4).width(bw).height(18)
                        .bgColor(activeHit ? t.accentBrand : t.fillSelected)
                        .borderWidth(0).radius(4).padAll(0).clickable(false)
                        .children(FluentTokens.monoLabel(badge, 11,
                                activeHit ? t.accentOnBrand : t.accentPrimary).align(LvAlign.CENTER)));
            }
            rk.add(FluentTokens.monoLabel(hit.preview, 12,
                    activeHit ? t.textPrimary : t.textSecondary).x(10).y(24).width(rowW - 18));

            hitRows.add(FluentTokens.flatButton().width(rowW).height(46)
                    .bgColor(activeHit ? t.fillSelected : t.surfaceCardAlt)
                    .borderWidth(activeHit ? 1 : 0).borderColor(t.accentPrimary)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.JumpToLocation(hit.fileName, hit.line, hit.col)))
                    .children(rk.toArray(new El[0])));
        }
        kids.add(El.column(3).x(8).y(98).width(w - 14).height(Math.max(60, h - 104))
                .bgColor(t.surfaceCard).borderWidth(0).radius(0).padAll(0)
                .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                .children(hitRows.toArray(new El[0])));
    }

    private static void renderSourceControl(EditorState s, Consumer<EditorIntent> dispatch,
                                            int w, int h, FluentTokens t, List<El> kids) {
        kids.add(FluentTokens.uiLabel("Branch: " + s.gitBranch + "  (commits: " + s.commitCount + ")",
                12, t.textSecondary).x(12).y(38));

        kids.add(FluentTokens.flatButton().x(12).y(62).width(w - 24).height(30)
                .bgColor(t.accentBrand).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.GitCommitAll()))
                .children(FluentTokens.uiBoldLabel("Commit All Changes", 12, t.accentOnBrand).align(LvAlign.CENTER)));

        kids.add(FluentTokens.uiBoldLabel("CHANGES", 11, t.textSecondary).x(12).y(104));
        int ry = 124;
        int shown = 0;
        for (int i = 0; i < s.docs.size(); i++) {
            Doc d = s.docs.get(i);
            if (!d.isDirty()) continue;
            final int docIdx = i;
            kids.add(FluentTokens.flatButton().x(8).y(ry).width(w - 16).height(26)
                    .bgColor(t.surfaceCard).borderWidth(0).radius(4).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.ActivateTab(docIdx)))
                    .children(
                            FluentTokens.uiLabel(d.name, 12, t.textPrimary).x(10).y(0).align(LvAlign.LEFT_MID),
                            FluentTokens.uiBoldLabel("M", 11, t.semanticWarning).x(w - 34).y(0).align(LvAlign.LEFT_MID)));
            ry += 28;
            shown++;
            if (ry > h - 30) break;
        }
        // Real git status entries from workspace (shortened to single-line basename)
        for (String line : s.gitStatusLines) {
            if (ry > h - 26) break;
            String code = line.length() >= 2 ? line.substring(0, 2).trim() : "M";
            String file = line.length() > 3 ? line.substring(3).trim() : line;
            int slash = Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'));
            String shortName = slash >= 0 ? file.substring(slash + 1) : file;
            if (shortName.length() > 22) shortName = shortName.substring(0, 20) + "..";
            kids.add(El.box().x(8).y(ry).width(w - 16).height(24)
                    .bgColor(t.surfaceCard).borderWidth(0).radius(4).padAll(0).scrollable(false)
                    .children(
                            FluentTokens.uiLabel(shortName, 11, t.textSecondary).x(10).y(0).width(w - 56).align(LvAlign.LEFT_MID),
                            FluentTokens.uiBoldLabel(code, 10, t.accentPrimary).x(w - 38).y(0).align(LvAlign.LEFT_MID)));
            ry += 25;
            shown++;
        }
        if (shown == 0) {
            kids.add(FluentTokens.uiLabel("No uncommitted changes.", 12, t.textDisabled).x(12).y(126));
        }
    }

    private static void renderRunDebug(EditorState s, Consumer<EditorIntent> dispatch,
                                       int w, FluentTokens t, List<El> kids) {
        String active = s.activeDoc() != null ? s.activeDoc().name : "(no file)";
        kids.add(FluentTokens.uiLabel("Active Target: " + active, 12, t.textSecondary).x(12).y(38));
        kids.add(actionCard("Run Active File", FluentTokens.IC_RUN, 12, 66, w - 24, t.accentBrand, t.accentOnBrand,
                () -> dispatch.accept(new EditorIntent.MenuAction("run"))));
        kids.add(actionCard("Open Debug Console", FluentTokens.IC_BOLT, 12, 104, w - 24, t.fillControl, t.textPrimary,
                () -> dispatch.accept(new EditorIntent.MenuAction("debug"))));
        kids.add(actionCard("Open Terminal", FluentTokens.IC_TERMINAL, 12, 142, w - 24, t.fillControl, t.textPrimary,
                () -> dispatch.accept(new EditorIntent.MenuAction("terminal"))));
    }

    private static void renderExtensions(int w, FluentTokens t, List<El> kids) {
        String[][] exts = {
            {"Java Language Pack", "Keyword + Block Comments"},
            {"C/C++ Highlighter", "Preproc + STL Types"},
            {"Python Support", "Decorators + Strings"},
            {"HTML/XML Pack", "Tags + Attrs + Comments"},
            {"Shell Script Pack", "$VAR + Bash Keywords"},
            {"LVJB RichEdit Engine", "Hybrid Virtualization"}
        };
        int ry = 40;
        for (String[] ex : exts) {
            kids.add(El.box().x(10).y(ry).width(w - 20).height(44)
                    .bgColor(t.surfaceCardAlt).borderWidth(1).borderColor(t.strokeCard)
                    .radius(FluentTokens.RADIUS_CONTROL).padAll(0).scrollable(false)
                    .children(
                            FluentTokens.uiBoldLabel(ex[0], 12, t.textPrimary).x(10).y(6),
                            FluentTokens.uiLabel(ex[1], 11, t.textSecondary).x(10).y(23)));
            ry += 50;
        }
    }

    private static El actionCard(String label, String glyph, int x, int y, int w, int bg, int fg, El.Handler onClick) {
        return FluentTokens.flatButton().x(x).y(y).width(w).height(34)
                .bgColor(bg).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(onClick)
                .children(
                        FluentTokens.icon(glyph, 13, fg).x(12).y(0).align(LvAlign.LEFT_MID),
                        FluentTokens.uiBoldLabel(label, 13, fg).x(32).y(0).align(LvAlign.LEFT_MID));
    }

    private static boolean isDirty(EditorState s, String fullPath) {
        for (Doc d : s.docs) if (d.fullPath.equals(fullPath) && d.isDirty()) return true;
        return false;
    }
}
