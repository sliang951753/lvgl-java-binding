package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.demo.editor.EditorState.ProblemItem;
import io.lvjb.demo.editor.EditorState.SearchHit;
import io.lvjb.demo.editor.syntax.SyntaxPalette;
import io.lvjb.ui.KeyCode;
import io.lvjb.ui.ReadState;
import io.lvjb.ui.State;
import io.lvjb.ui.Store;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * MVI Store for the Fluent UI 2 CodeEditorApp. Supports both real local-filesystem
 * workspaces ({@link LocalFileOps}) and pure in-memory doubles ({@link InMemoryFileOps})
 * for zero-I/O JUnit 5 testing (guideline Rules 1-6).
 */
public final class EditorStore implements Store<EditorState, EditorIntent> {

    /** A workspace file entry (used in in-memory mode & view compatibility). */
    public static final class FileEntry {
        public final String name, lang;
        public final String source;
        public FileEntry(String name, String lang, String source) {
            this.name = name; this.lang = lang; this.source = source;
        }
        public FileEntry withName(String newName) { return new FileEntry(newName, lang, source); }
    }

    /** Command palette entry. */
    public static final class CommandEntry {
        public final String id, label, shortcut, category;
        public CommandEntry(String id, String label, String shortcut, String category) {
            this.id = id; this.label = label; this.shortcut = shortcut; this.category = category;
        }
    }

    private final State<EditorState> state;
    private final List<FileEntry> files = new ArrayList<>();
    private int untitledSeq = 0;
    private int fontLineHeight = 25, fontAdvance = 11; // sensible immediate defaults for 18px; refined by FONT_METRICS pull
    private boolean metricsMeasured = false;
    private final FileOps fileOps;
    private Consumer<Boolean> onThemeChanged;
    private Consumer<String> onGitRefreshNeeded; // async background git loader hook
    private java.util.function.BiConsumer<String, String> onTerminalCommand; // (cwd, cmd) async runner
    private List<int[]> currentFindMatches = Collections.emptyList();
    private final List<String> terminalHistory = new ArrayList<>();
    private int terminalHistoryPos = -1;
    private boolean kbDragging = false;
    private int kbDragOffX = 0, kbDragOffY = 0;
    private String inputFocus = "editor"; // "editor", "find", "replace", "sidebarSearch", "terminal"

    public EditorStore() { this(new InMemoryFileOps()); }

    public EditorStore(FileOps fileOps) {
        this.fileOps = fileOps != null ? fileOps : new InMemoryFileOps();
        EditorState.Builder init = EditorState.initial().toBuilder();
        if (this.fileOps.isRealFilesystem()) {
            String root = this.fileOps.initialWorkspaceRoot();
            loadLocalWorkspace(init, root, true);
        } else {
            Collections.addAll(this.files, sampleFiles());
            for (FileEntry f : this.files) {
                init.workspaceNames.add(f.name);
                init.workspaceItems.add(new WorkspaceItem(f.name, f.name, false, f.lang));
            }
        }
        this.state = State.of(init.build());
    }

    public void setOnThemeChanged(Consumer<Boolean> listener) { this.onThemeChanged = listener; }
    public void setOnGitRefreshNeeded(Consumer<String> listener) { this.onGitRefreshNeeded = listener; }
    public void setOnTerminalCommand(java.util.function.BiConsumer<String, String> listener) { this.onTerminalCommand = listener; }
    public boolean isMetricsMeasured() { return metricsMeasured; }
    public FileOps fileOps() { return fileOps; }
    @Override public ReadState<EditorState> state() { return state; }
    public FileEntry[] files() { return files.toArray(new FileEntry[0]); }

    /** Apply the measured monospace grid to every open doc and remember it for new ones. */
    public void setFontMetrics(int lineHeight, int advance) {
        this.fontLineHeight = lineHeight; this.fontAdvance = advance;
        this.metricsMeasured = true;
        EditorState s = state.peek();
        EditorState.Builder b = s.toBuilder();
        for (Doc d : b.docs) { d.ctl.lineHeight = lineHeight; d.ctl.advance = advance; }
        b.fontLineHeight = lineHeight; b.fontAdvance = advance;
        state.set(b.build());
    }

    @Override
    public void dispatch(EditorIntent intent) {
        if (intent == null) return;
        EditorState s = state.peek();
        EditorState.Builder b = s.toBuilder();

        if (intent instanceof EditorIntent.OpenFile) {
            clearTransientOverlays(b);
            openFile(b, ((EditorIntent.OpenFile) intent).fileIndex);
        } else if (intent instanceof EditorIntent.OpenLocalPath) {
            clearAllOverlays(b);
            openLocalPath(b, ((EditorIntent.OpenLocalPath) intent).path);
        } else if (intent instanceof EditorIntent.NavigateUpDir) {
            clearTransientOverlays(b);
            if (fileOps.isRealFilesystem() && !b.workspaceDir.isEmpty()
                    && !b.workspaceDir.equals(b.workspaceRoot)) {
                String parent = fileOps.parentDir(b.workspaceDir);
                if (parent != null && isWithinRoot(parent, b.workspaceRoot)) {
                    loadLocalWorkspace(b, parent, false);
                }
            }
        } else if (intent instanceof EditorIntent.OpenFileBrowser) {
            String mode = ((EditorIntent.OpenFileBrowser) intent).mode;
            clearAllOverlays(b);
            b.fileBrowserMode = mode;
            String startDir = !b.workspaceDir.isEmpty() ? b.workspaceDir
                    : (fileOps.initialWorkspaceRoot() != null ? fileOps.initialWorkspaceRoot() : "");
            b.browserDir = startDir;
            b.browserPathInput = startDir;
            b.browserItems = new ArrayList<>(fileOps.listDirectory(startDir));
        } else if (intent instanceof EditorIntent.BrowseDir) {
            String dir = ((EditorIntent.BrowseDir) intent).dirPath;
            if (dir != null && fileOps.isDirectory(dir)) {
                b.browserDir = dir;
                b.browserPathInput = dir;
                b.browserItems = new ArrayList<>(fileOps.listDirectory(dir));
            }
        } else if (intent instanceof EditorIntent.UpdateBrowserPath) {
            b.browserPathInput = ((EditorIntent.UpdateBrowserPath) intent).path;
        } else if (intent instanceof EditorIntent.ConfirmBrowserPath) {
            String p = b.browserPathInput == null ? "" : b.browserPathInput.trim();
            clearAllOverlays(b);
            if (!p.isEmpty()) openLocalPath(b, p);
        } else if (intent instanceof EditorIntent.GitInfoLoaded) {
            EditorIntent.GitInfoLoaded g = (EditorIntent.GitInfoLoaded) intent;
            if (g.branch != null && !g.branch.isEmpty()) b.gitBranch = g.branch;
            if (g.branches != null && !g.branches.isEmpty()) b.gitBranches = new ArrayList<>(g.branches);
            if (g.statusLines != null) b.gitStatusLines = new ArrayList<>(g.statusLines);
        } else if (intent instanceof EditorIntent.ToggleSelectMode) {
            b.selectMode = !s.selectMode;
            b.selecting = false;
            for (Doc d : b.docs) {
                d.ctl.dragSelect = b.selectMode;
                d.ctl.selecting.set(false);
            }
            b.toast = b.selectMode ? "Mode: Text Select (drag selects)" : "Mode: Scroll (drag scrolls)";
        } else if (intent instanceof EditorIntent.StartDragKeyboard) {
            EditorIntent.StartDragKeyboard d = (EditorIntent.StartDragKeyboard) intent;
            kbDragging = true;
            kbDragOffX = d.screenX - d.curX;
            kbDragOffY = d.screenY - d.curY;
            return; // internal drag anchor only, no recomposition needed
        } else if (intent instanceof EditorIntent.MoveKeyboard) {
            if (!kbDragging) return;
            EditorIntent.MoveKeyboard m = (EditorIntent.MoveKeyboard) intent;
            int minY = FluentTokens.TITLE_H + 4;
            int nx = Math.max(4, Math.min(Math.max(4, m.maxX), m.screenX - kbDragOffX));
            int ny = Math.max(minY, Math.min(Math.max(minY, m.maxY), m.screenY - kbDragOffY));
            b.kbX = nx;
            b.kbY = ny;
        } else if (intent instanceof EditorIntent.EndDragKeyboard) {
            kbDragging = false;
            return;
        } else if (intent instanceof EditorIntent.SetInputFocus) {
            inputFocus = ((EditorIntent.SetInputFocus) intent).target;
            return;
        } else if (intent instanceof EditorIntent.VirtualKey) {
            handleVirtualKey(b, s, ((EditorIntent.VirtualKey) intent).keyCode);
        } else if (intent instanceof EditorIntent.OpenNewFileDialog) {
            clearAllOverlays(b);
            b.newFileVisible = true;
            b.newFileLang = "Java";
            b.newFileName = "NewFile.java";
        } else if (intent instanceof EditorIntent.UpdateNewFileName) {
            b.newFileName = ((EditorIntent.UpdateNewFileName) intent).name;
        } else if (intent instanceof EditorIntent.SelectNewFileType) {
            String lang = ((EditorIntent.SelectNewFileType) intent).lang;
            b.newFileLang = lang;
            b.newFileName = replaceExtension(b.newFileName, extForLang(lang));
        } else if (intent instanceof EditorIntent.ConfirmNewFile) {
            confirmNewFile(b);
        } else if (intent instanceof EditorIntent.TerminalKey) {
            handleTerminalKey(b, ((EditorIntent.TerminalKey) intent).keyCode);
        } else if (intent instanceof EditorIntent.FocusTerminal) {
            b.terminalFocusSeq++;
            inputFocus = "terminal";
        } else if (intent instanceof EditorIntent.UpdateTerminalInput) {
            b.terminalInput = ((EditorIntent.UpdateTerminalInput) intent).input;
        } else if (intent instanceof EditorIntent.RunTerminalCommand) {
            runTerminalCommand(b);
        } else if (intent instanceof EditorIntent.TerminalOutput) {
            EditorIntent.TerminalOutput to = (EditorIntent.TerminalOutput) intent;
            if (to.newCwd != null && !to.newCwd.isEmpty()) b.terminalCwd = to.newCwd;
            StringBuilder log = new StringBuilder(b.terminalLog == null ? "" : b.terminalLog);
            if (log.length() > 0 && log.charAt(log.length() - 1) != '\n') log.append('\n');
            if (to.output != null && !to.output.isEmpty()) log.append(to.output).append('\n');
            String res = log.toString();
            if (res.length() > 6000) res = res.substring(res.length() - 6000);
            b.terminalLog = res;
            b.panelText = res;
        } else if (intent instanceof EditorIntent.ActivateTab) {
            clearTransientOverlays(b);
            int i = ((EditorIntent.ActivateTab) intent).docIndex;
            if (i >= 0 && i < b.docs.size()) {
                if (b.splitOpen && b.focusedPane == 1) b.splitDocIndex = i;
                else b.active = i;
                applyReadOnly(b);
                if (b.findOpen) recomputeFindMatches(b, false);
            }
        } else if (intent instanceof EditorIntent.CloseTab) {
            clearTransientOverlays(b);
            closeTab(b, ((EditorIntent.CloseTab) intent).docIndex);
        } else if (intent instanceof EditorIntent.Key) {
            b.openMenu = null; b.statusFlyout = null; b.contextMenuFileIndex = -1; b.toast = null;
            handleKey(b, ((EditorIntent.Key) intent).keyCode);
        } else if (intent instanceof EditorIntent.SetCursor) {
            inputFocus = "editor";
            EditorIntent.SetCursor sc = (EditorIntent.SetCursor) intent;
            int idx = activeIndex(b);
            Doc d = docAt(b, idx);
            if (d != null) { d.model.setCursor(sc.line, sc.col, sc.extend); syncDoc(b, idx, false); }
            b.toast = null; b.intelliSenseOpen = false;
        } else if (intent instanceof EditorIntent.StartSelect) {
            b.selecting = true;
            Doc d = active(b); if (d != null) d.ctl.selecting.set(true);
        } else if (intent instanceof EditorIntent.EndSelect) {
            b.selecting = false;
            Doc d = active(b); if (d != null) d.ctl.selecting.set(false);
        } else if (intent instanceof EditorIntent.ToggleMenu) {
            String name = ((EditorIntent.ToggleMenu) intent).name;
            String next = name.equals(s.openMenu) ? null : name;
            clearTransientOverlays(b);
            b.openMenu = next;
        } else if (intent instanceof EditorIntent.MenuAction) {
            clearTransientOverlays(b);
            menuAction(b, ((EditorIntent.MenuAction) intent).action);
        } else if (intent instanceof EditorIntent.SetActivity) {
            int idx = ((EditorIntent.SetActivity) intent).index;
            clearTransientOverlays(b);
            b.activity = idx;
            b.sidebarVisible = true;
            inputFocus = (idx == 1) ? "sidebarSearch" : "editor";
            if (idx == 2 && fileOps.isRealFilesystem()) refreshGitInfo(b);
        } else if (intent instanceof EditorIntent.ToggleSidebar) {
            b.sidebarVisible = !s.sidebarVisible; clearTransientOverlays(b);
        } else if (intent instanceof EditorIntent.ToggleKeyboard) {
            b.keyboardVisible = !s.keyboardVisible; clearTransientOverlays(b);
        } else if (intent instanceof EditorIntent.ToggleReadOnly) {
            b.readOnly = !s.readOnly; applyReadOnly(b); clearTransientOverlays(b);
            b.toast = b.readOnly ? "Read-only mode enabled" : "Editing unlocked";
        } else if (intent instanceof EditorIntent.ToggleTheme) {
            b.darkMode = !s.darkMode;
            applyThemeToAllDocs(b);
            clearTransientOverlays(b);
            b.toast = b.darkMode ? "Theme: Fluent Dark" : "Theme: Fluent Light";
            if (onThemeChanged != null) onThemeChanged.accept(b.darkMode);
        } else if (intent instanceof EditorIntent.ToggleMinimap) {
            b.showMinimap = !s.showMinimap;
            for (Doc d : b.docs) d.ctl.showMinimap = b.showMinimap;
            clearTransientOverlays(b);
        } else if (intent instanceof EditorIntent.ToggleSplit) {
            clearTransientOverlays(b);
            if (b.splitOpen) {
                b.splitOpen = false; b.focusedPane = 0;
            } else if (!b.docs.isEmpty()) {
                b.splitOpen = true;
                b.splitDocIndex = b.docs.size() > 1 ? (b.active + 1) % b.docs.size() : b.active;
                b.focusedPane = 1;
            }
        } else if (intent instanceof EditorIntent.FocusPane) {
            EditorIntent.FocusPane fp = (EditorIntent.FocusPane) intent;
            b.focusedPane = fp.pane == 1 && b.splitOpen ? 1 : 0;
            if (fp.docIndex >= 0 && fp.docIndex < b.docs.size()) {
                if (b.focusedPane == 1) b.splitDocIndex = fp.docIndex;
                else b.active = fp.docIndex;
            }
            applyReadOnly(b);
        } else if (intent instanceof EditorIntent.ScrollBy) {
            int idx = activeIndex(b);
            Doc d = docAt(b, idx);
            if (d != null) { d.ctl.scrollByLines(((EditorIntent.ScrollBy) intent).lines); syncDoc(b, idx, false); }
        } else if (intent instanceof EditorIntent.Undo) {
            int idx = activeIndex(b);
            Doc d = docAt(b, idx); if (d != null) { d.model.undo(); syncDoc(b, idx, true); refreshProblems(b); }
            clearTransientOverlays(b);
        } else if (intent instanceof EditorIntent.Redo) {
            int idx = activeIndex(b);
            Doc d = docAt(b, idx); if (d != null) { d.model.redo(); syncDoc(b, idx, true); refreshProblems(b); }
            clearTransientOverlays(b);
        } else if (intent instanceof EditorIntent.MetricsReady) {
            // projections refreshed after FONT_METRICS pull
        } else if (intent instanceof EditorIntent.ApplyFontMetrics) {
            EditorIntent.ApplyFontMetrics fm = (EditorIntent.ApplyFontMetrics) intent;
            this.fontLineHeight = fm.lineHeight;
            this.fontAdvance = fm.advance;
            this.metricsMeasured = true;
            for (Doc d : b.docs) { d.ctl.lineHeight = fm.lineHeight; d.ctl.advance = fm.advance; }
            b.fontLineHeight = fm.lineHeight;
            b.fontAdvance = fm.advance;
        } else if (intent instanceof EditorIntent.GotoLineInput) {
            String key = ((EditorIntent.GotoLineInput) intent).key;
            if ("back".equals(key)) {
                if (!b.gotoLineText.isEmpty()) b.gotoLineText = b.gotoLineText.substring(0, b.gotoLineText.length() - 1);
            } else if (b.gotoLineText.length() < 6) {
                b.gotoLineText = b.gotoLineText + key;
            }
        } else if (intent instanceof EditorIntent.GotoLineConfirm) {
            int idx = activeIndex(b);
            Doc d = docAt(b, idx);
            if (d != null && !b.gotoLineText.isEmpty()) {
                int line;
                try { line = Integer.parseInt(b.gotoLineText); } catch (NumberFormatException e) { line = 1; }
                line = Math.max(1, Math.min(line, d.model.lineCount()));
                d.model.setCursor(line - 1, 0, false);
                int vc = Math.max(1, d.ctl.visibleCount());
                d.ctl.scrollToLine(RichEditView.scrollToCursor(d.ctl.scrollLine(), line - 1, d.model.lineCount(), vc));
                syncDoc(b, idx, false);
                b.toast = "Ln " + line;
            }
            b.gotoLineVisible = false; b.gotoLineText = "";
        } else if (intent instanceof EditorIntent.DismissDialog) {
            clearAllOverlays(b);
            Doc d = active(b); if (d != null) d.ctl.focusSeq++;
        } else if (intent instanceof EditorIntent.TogglePanel) {
            String which = ((EditorIntent.TogglePanel) intent).which;
            if (which.equals(s.bottomPanel)) { b.bottomPanel = null; b.panelMaximized = false; inputFocus = "editor"; }
            else {
                b.bottomPanel = which;
                b.panelText = panelContent(b, which);
                if ("terminal".equals(which)) { b.terminalFocusSeq++; inputFocus = "terminal"; }
            }
        } else if (intent instanceof EditorIntent.TogglePanelMaximize) {
            if (b.bottomPanel != null) b.panelMaximized = !b.panelMaximized;
        } else if (intent instanceof EditorIntent.ResizePanel) {
            b.panelHeight = Math.max(140, Math.min(420, b.panelHeight + ((EditorIntent.ResizePanel) intent).deltaPx));
        } else if (intent instanceof EditorIntent.ClearPanel) {
            b.panelText = "";
            if ("terminal".equals(b.bottomPanel)) b.terminalLog = "";
        } else if (intent instanceof EditorIntent.ResizeSidebar) {
            b.sidebarWidth = Math.max(180, Math.min(420, ((EditorIntent.ResizeSidebar) intent).widthPx));
        } else if (intent instanceof EditorIntent.OpenContextMenu) {
            int fi = ((EditorIntent.OpenContextMenu) intent).fileIndex;
            clearTransientOverlays(b);
            b.contextMenuFileIndex = (fi == s.contextMenuFileIndex) ? -1 : fi;
        } else if (intent instanceof EditorIntent.StartRename) {
            int fi = ((EditorIntent.StartRename) intent).fileIndex;
            clearTransientOverlays(b);
            if (fi >= 0 && fi < b.workspaceItems.size() && !b.workspaceItems.get(fi).directory) {
                b.renamingFileIndex = fi;
                b.renameText = b.workspaceItems.get(fi).name;
            }
        } else if (intent instanceof EditorIntent.UpdateRenameText) {
            b.renameText = ((EditorIntent.UpdateRenameText) intent).text;
        } else if (intent instanceof EditorIntent.CommitRename) {
            commitRename(b);
        } else if (intent instanceof EditorIntent.CancelRename) {
            b.renamingFileIndex = -1; b.renameText = "";
        } else if (intent instanceof EditorIntent.DeleteFile) {
            clearTransientOverlays(b);
            deleteFile(b, ((EditorIntent.DeleteFile) intent).fileIndex);
        } else if (intent instanceof EditorIntent.OpenCommandPalette) {
            boolean wasOpen = s.commandPaletteOpen;
            String q = ((EditorIntent.OpenCommandPalette) intent).initialQuery;
            clearAllOverlays(b);
            if (!wasOpen || !q.isEmpty()) {
                b.commandPaletteOpen = true;
                b.commandQuery = q;
                b.commandSelectedIndex = 0;
            }
        } else if (intent instanceof EditorIntent.UpdateCommandQuery) {
            b.commandQuery = ((EditorIntent.UpdateCommandQuery) intent).query;
            b.commandSelectedIndex = 0;
        } else if (intent instanceof EditorIntent.SelectCommandIndex) {
            int total = filterCommands(b.commandQuery, b.workspaceNames).size();
            if (total > 0) {
                b.commandSelectedIndex = Math.floorMod(b.commandSelectedIndex + ((EditorIntent.SelectCommandIndex) intent).delta, total);
            }
        } else if (intent instanceof EditorIntent.ExecuteCommand) {
            String cmdId = ((EditorIntent.ExecuteCommand) intent).commandId;
            clearAllOverlays(b);
            executePaletteCommand(b, cmdId);
        } else if (intent instanceof EditorIntent.OpenFind) {
            boolean withRep = ((EditorIntent.OpenFind) intent).withReplace;
            clearTransientOverlays(b);
            b.findOpen = true;
            b.replaceOpen = withRep;
            inputFocus = "find";
            recomputeFindMatches(b, false);
        } else if (intent instanceof EditorIntent.CloseFind) {
            b.findOpen = false; b.replaceOpen = false;
            b.findMatchCount = 0; b.findMatchIndex = -1;
            clearFindHighlights(b);
            inputFocus = "editor";
            Doc d = active(b); if (d != null) d.ctl.focusSeq++;
        } else if (intent instanceof EditorIntent.UpdateFindQuery) {
            b.findQuery = ((EditorIntent.UpdateFindQuery) intent).query;
            recomputeFindMatches(b, true);
        } else if (intent instanceof EditorIntent.UpdateReplaceQuery) {
            b.replaceQuery = ((EditorIntent.UpdateReplaceQuery) intent).query;
        } else if (intent instanceof EditorIntent.ToggleFindOption) {
            String opt = ((EditorIntent.ToggleFindOption) intent).option;
            if ("case".equals(opt)) b.findCaseSensitive = !b.findCaseSensitive;
            else if ("word".equals(opt)) b.findWholeWord = !b.findWholeWord;
            else if ("regex".equals(opt)) b.findRegex = !b.findRegex;
            recomputeFindMatches(b, true);
        } else if (intent instanceof EditorIntent.FindStep) {
            stepFindMatch(b, ((EditorIntent.FindStep) intent).delta);
        } else if (intent instanceof EditorIntent.ReplaceCurrent) {
            replaceCurrentMatch(b);
        } else if (intent instanceof EditorIntent.ReplaceAll) {
            replaceAllMatches(b);
        } else if (intent instanceof EditorIntent.UpdateSidebarSearch) {
            b.searchQuery = ((EditorIntent.UpdateSidebarSearch) intent).query;
            recomputeSidebarSearch(b);
        } else if (intent instanceof EditorIntent.ToggleSidebarSearchCase) {
            b.searchCaseSensitive = !b.searchCaseSensitive;
            recomputeSidebarSearch(b);
        } else if (intent instanceof EditorIntent.JumpToLocation) {
            EditorIntent.JumpToLocation j = (EditorIntent.JumpToLocation) intent;
            jumpToLocation(b, j.fileName, j.line, j.col);
        } else if (intent instanceof EditorIntent.GitCommitAll) {
            int dirty = 0;
            for (int i = 0; i < b.docs.size(); i++) {
                Doc d = b.docs.get(i);
                if (d.isDirty()) {
                    fileOps.save(d.fullPath, d.model.text());
                    b.docs.set(i, d.withSaved());
                    dirty++;
                }
            }
            b.commitCount++;
            if (fileOps.isRealFilesystem()) refreshGitInfo(b);
            b.toast = dirty > 0 ? ("Saved " + dirty + " file(s) on " + b.gitBranch) : "Working tree clean";
        } else if (intent instanceof EditorIntent.ToggleStatusFlyout) {
            String which = ((EditorIntent.ToggleStatusFlyout) intent).which;
            String next = which.equals(s.statusFlyout) ? null : which;
            clearTransientOverlays(b);
            b.statusFlyout = next;
        } else if (intent instanceof EditorIntent.SelectBranch) {
            b.gitBranch = ((EditorIntent.SelectBranch) intent).branch;
            b.statusFlyout = null;
            b.toast = "Branch: " + b.gitBranch;
        } else if (intent instanceof EditorIntent.CreateBranch) {
            String nb = ((EditorIntent.CreateBranch) intent).branch;
            if (nb != null && !nb.trim().isEmpty()) {
                nb = nb.trim();
                if (!b.gitBranches.contains(nb)) b.gitBranches.add(nb);
                b.gitBranch = nb;
                b.toast = "Created branch " + nb;
            }
            b.statusFlyout = null;
        } else if (intent instanceof EditorIntent.SetIndent) {
            EditorIntent.SetIndent si = (EditorIntent.SetIndent) intent;
            int idx = activeIndex(b);
            Doc d = docAt(b, idx);
            if (d != null) b.docs.set(idx, d.withIndent(si.spaces, si.useSpaces));
            b.statusFlyout = null;
        } else if (intent instanceof EditorIntent.SetEncoding) {
            int idx = activeIndex(b);
            Doc d = docAt(b, idx);
            if (d != null) b.docs.set(idx, d.withEncoding(((EditorIntent.SetEncoding) intent).encoding));
            b.statusFlyout = null;
        } else if (intent instanceof EditorIntent.SetLanguage) {
            String lang = ((EditorIntent.SetLanguage) intent).lang;
            int idx = activeIndex(b);
            Doc d = docAt(b, idx);
            if (d != null) {
                SyntaxHighlighter hl = SyntaxPalette.forLanguage(lang, b.darkMode);
                d.model.setHighlighter(hl);
                b.docs.set(idx, d.withLanguage(lang, hl));
                refreshProblems(b);
                b.toast = "Language: " + lang;
            }
            b.statusFlyout = null;
        } else if (intent instanceof EditorIntent.SetEditorFontSize) {
            int sz = Math.max(12, Math.min(24, ((EditorIntent.SetEditorFontSize) intent).sizePx));
            if (sz != b.editorFontSize) {
                b.editorFontSize = sz;
                this.fontLineHeight = Math.max(14, Math.round(sz * 1.4f));
                this.fontAdvance = Math.max(7, Math.round(sz * 0.6f));
                this.metricsMeasured = false;
                for (Doc d : b.docs) { d.ctl.lineHeight = this.fontLineHeight; d.ctl.advance = this.fontAdvance; }
                b.fontLineHeight = 0;
                b.toast = "Font size: " + sz + "px";
            }
            b.statusFlyout = null;
        } else if (intent instanceof EditorIntent.TriggerIntelliSense) {
            openIntelliSense(b);
        } else if (intent instanceof EditorIntent.SelectIntelliSense) {
            int i = ((EditorIntent.SelectIntelliSense) intent).index;
            if (i >= 0 && i < b.intelliSenseItems.size()) b.intelliSenseSelected = i;
        } else if (intent instanceof EditorIntent.AcceptIntelliSense) {
            acceptIntelliSense(b, ((EditorIntent.AcceptIntelliSense) intent).index);
        }

        state.set(b.build());
    }

    // --- real local workspace loading ---------------------------------------
    private void loadLocalWorkspace(EditorState.Builder b, String dirPath, boolean setAsRoot) {
        if (dirPath == null || !fileOps.isDirectory(dirPath)) return;
        if (setAsRoot) {
            b.workspaceRoot = dirPath;
            b.terminalCwd = dirPath;
        }
        b.workspaceDir = dirPath;
        List<WorkspaceItem> items = fileOps.listDirectory(dirPath);
        b.workspaceItems = new ArrayList<>(items);
        b.workspaceNames = new ArrayList<>(items.size());
        for (WorkspaceItem it : items) b.workspaceNames.add(it.name);
        refreshGitInfo(b);
    }

    private static boolean isWithinRoot(String candidate, String root) {
        if (root == null || root.isEmpty()) return true;
        String c = candidate.replace('\\', '/').toLowerCase();
        String r = root.replace('\\', '/').toLowerCase();
        if (r.endsWith("/") && r.length() > 1) r = r.substring(0, r.length() - 1);
        return c.equals(r) || c.startsWith(r + "/");
    }

    private void refreshGitInfo(EditorState.Builder b) {
        if (!fileOps.isRealFilesystem() || b.workspaceDir.isEmpty()) return;
        // Always offload git subprocesses to background thread when hook is registered
        // so the UI thread never stalls on startup or folder switch!
        if (onGitRefreshNeeded != null) {
            onGitRefreshNeeded.accept(b.workspaceDir);
        }
    }

    private void openLocalPath(EditorState.Builder b, String path) {
        if (path == null || path.trim().isEmpty()) return;
        String p = path.trim();
        if (fileOps.isDirectory(p)) {
            loadLocalWorkspace(b, p, true);
            b.toast = "Opened folder";
            return;
        }
        if (fileOps.isRegularFile(p)) {
            String parent = fileOps.parentDir(p);
            if (parent != null) loadLocalWorkspace(b, parent, true);
            for (int i = 0; i < b.workspaceItems.size(); i++) {
                if (b.workspaceItems.get(i).fullPath.equals(p)) {
                    openFile(b, i);
                    return;
                }
            }
            int sep = Math.max(p.lastIndexOf('/'), p.lastIndexOf('\\'));
            String name = sep >= 0 ? p.substring(sep + 1) : p;
            String lang = WorkspaceItem.detectLanguage(name);
            openDocumentWithContent(b, name, p, lang, fileOps.readFile(p));
            return;
        }
        b.toast = "Path not found";
    }

    private void confirmNewFile(EditorState.Builder b) {
        String name = b.newFileName == null ? "" : b.newFileName.trim();
        String lang = b.newFileLang == null ? "Plain Text" : b.newFileLang;
        b.newFileVisible = false;
        if (name.isEmpty()) return;
        String starter = starterTemplate(name, lang);
        String fullPath = name;
        if (fileOps.isRealFilesystem() && !b.workspaceDir.isEmpty()) {
            String created = fileOps.createFile(b.workspaceDir, name);
            if (created != null) {
                fullPath = created;
                if (!starter.isEmpty()) fileOps.save(fullPath, starter);
                loadLocalWorkspace(b, b.workspaceDir, false);
            }
        } else {
            files.add(new FileEntry(name, lang, starter));
            b.workspaceNames.add(name);
            b.workspaceItems.add(new WorkspaceItem(name, name, false, lang));
        }
        openDocumentWithContent(b, name, fullPath, lang, starter);
        b.toast = "Created " + name + " (" + lang + ")";
    }

    private static String extForLang(String lang) {
        if ("Java".equals(lang)) return ".java";
        if ("C++".equals(lang)) return ".cpp";
        if ("Python".equals(lang)) return ".py";
        if ("HTML".equals(lang)) return ".html";
        if ("Shell".equals(lang)) return ".sh";
        if ("Markdown".equals(lang)) return ".md";
        return ".txt";
    }

    private static String replaceExtension(String name, String ext) {
        String base = (name == null || name.trim().isEmpty()) ? "NewFile" : name.trim();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        return base + ext;
    }

    private static String starterTemplate(String name, String lang) {
        String cls = name;
        int dot = cls.lastIndexOf('.');
        if (dot > 0) cls = cls.substring(0, dot);
        if ("Java".equals(lang)) {
            return "public class " + cls + " {\n    public static void main(String[] args) {\n        System.out.println(\"Hello " + cls + "\");\n    }\n}\n";
        }
        if ("Markdown".equals(lang)) {
            return "# " + cls + "\n\n## Overview\n\n- [ ] Write notes\n\n```java\nSystem.out.println(\"Hello\");\n```\n";
        }
        if ("C++".equals(lang)) {
            return "#include <iostream>\n\nint main() {\n    std::cout << \"Hello " + cls + "\" << std::endl;\n    return 0;\n}\n";
        }
        if ("Python".equals(lang)) {
            return "#!/usr/bin/env python3\n\ndef main():\n    print(\"Hello " + cls + "\")\n\nif __name__ == \"__main__\":\n    main()\n";
        }
        if ("HTML".equals(lang)) {
            return "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n    <meta charset=\"UTF-8\">\n    <title>" + cls + "</title>\n</head>\n<body>\n    <h1>" + cls + "</h1>\n</body>\n</html>\n";
        }
        if ("Shell".equals(lang)) {
            return "#!/usr/bin/env bash\nset -euo pipefail\necho \"Hello " + cls + "\"\n";
        }
        return "";
    }

    private void handleTerminalKey(EditorState.Builder b, int k) {
        if (k == KeyCode.ENTER || k == 13) {
            runTerminalCommand(b);
        } else if (k == KeyCode.BACKSPACE) {
            if (!b.terminalInput.isEmpty()) {
                b.terminalInput = b.terminalInput.substring(0, b.terminalInput.length() - 1);
            }
        } else if (k == KeyCode.UP) {
            if (!terminalHistory.isEmpty()) {
                if (terminalHistoryPos < 0) terminalHistoryPos = terminalHistory.size() - 1;
                else if (terminalHistoryPos > 0) terminalHistoryPos--;
                b.terminalInput = terminalHistory.get(terminalHistoryPos);
            }
        } else if (k == KeyCode.DOWN) {
            if (terminalHistoryPos >= 0) {
                terminalHistoryPos++;
                if (terminalHistoryPos >= terminalHistory.size()) {
                    terminalHistoryPos = -1;
                    b.terminalInput = "";
                } else {
                    b.terminalInput = terminalHistory.get(terminalHistoryPos);
                }
            }
        } else if (k == KeyCode.ESC) {
            b.terminalInput = "";
            terminalHistoryPos = -1;
        } else if (k >= 32 && k < 127) {
            b.terminalInput = b.terminalInput + (char) k;
        }
    }

    private void runTerminalCommand(EditorState.Builder b) {
        String cmd = b.terminalInput == null ? "" : b.terminalInput.trim();
        b.terminalInput = "";
        terminalHistoryPos = -1;
        if (cmd.isEmpty()) return;
        terminalHistory.add(cmd);
        String cwd = !b.terminalCwd.isEmpty() ? b.terminalCwd : b.workspaceDir;
        if ("clear".equalsIgnoreCase(cmd) || "cls".equalsIgnoreCase(cmd)) {
            b.terminalLog = "";
            b.panelText = "";
            return;
        }
        StringBuilder log = new StringBuilder(b.terminalLog == null ? "" : b.terminalLog);
        if (log.length() > 0 && log.charAt(log.length() - 1) != '\n') log.append('\n');
        log.append("PS ").append(cwd.isEmpty() ? "~" : cwd).append("> ").append(cmd).append('\n');
        if (cmd.startsWith("cd ")) {
            String target = cmd.substring(3).trim();
            String resolved = "..".equals(target) ? fileOps.parentDir(cwd) : resolveChildDir(cwd, target);
            if (resolved != null && fileOps.isDirectory(resolved)) {
                b.terminalCwd = resolved;
                log.append(resolved).append('\n');
            } else {
                log.append("cd: directory not found: ").append(target).append('\n');
            }
            b.terminalLog = log.toString();
            b.panelText = b.terminalLog;
            return;
        }
        b.terminalLog = log.toString();
        b.panelText = b.terminalLog;
        if (onTerminalCommand != null) {
            onTerminalCommand.accept(cwd, cmd);
        } else {
            String out = fileOps.runCommand(cwd, cmd);
            if (out != null && !out.isEmpty()) {
                b.terminalLog = b.terminalLog + out + "\n";
                b.panelText = b.terminalLog;
            }
        }
    }

    private static String resolveChildDir(String cwd, String sub) {
        if (sub.contains(":") || sub.startsWith("/") || sub.startsWith("\\")) return sub;
        if (cwd == null || cwd.isEmpty()) return sub;
        String sep = cwd.contains("\\") ? "\\" : "/";
        return cwd + (cwd.endsWith(sep) ? "" : sep) + sub;
    }

    // --- overlay hygiene ----------------------------------------------------
    private static String applyTextKey(String cur, int keyCode) {
        String s = cur == null ? "" : cur;
        if (keyCode == KeyCode.BACKSPACE) {
            return s.isEmpty() ? s : s.substring(0, s.length() - 1);
        }
        if (keyCode >= 32 && keyCode <= 126) {
            return s + (char) keyCode;
        }
        return s;
    }

    private void handleVirtualKey(EditorState.Builder b, EditorState s, int keyCode) {
        if (keyCode == KeyCode.ESC) {
            if (b.commandPaletteOpen || b.fileBrowserMode != null || b.newFileVisible
                    || b.gotoLineVisible || b.aboutVisible) {
                clearAllOverlays(b);
                inputFocus = "editor";
            } else if (b.renamingFileIndex >= 0) {
                b.renamingFileIndex = -1; b.renameText = "";
                inputFocus = "editor";
            } else if (b.findOpen) {
                b.findOpen = false; b.replaceOpen = false;
                b.findMatchCount = 0; b.findMatchIndex = -1;
                clearFindHighlights(b);
                inputFocus = "editor";
            } else {
                b.keyboardVisible = false;
            }
            return;
        }
        // 1. Active modal dialogs take top focus priority
        if (b.commandPaletteOpen) {
            if (keyCode == KeyCode.ENTER || keyCode == 13) {
                List<CommandEntry> m = filterCommands(b.commandQuery, b.workspaceNames);
                if (!m.isEmpty()) {
                    int idx = Math.max(0, Math.min(b.commandSelectedIndex, m.size() - 1));
                    clearAllOverlays(b);
                    executePaletteCommand(b, m.get(idx).id);
                }
            } else if (keyCode == KeyCode.UP || keyCode == KeyCode.DOWN) {
                int total = filterCommands(b.commandQuery, b.workspaceNames).size();
                if (total > 0) b.commandSelectedIndex = Math.floorMod(
                        b.commandSelectedIndex + (keyCode == KeyCode.DOWN ? 1 : -1), total);
            } else {
                b.commandQuery = applyTextKey(b.commandQuery, keyCode);
                b.commandSelectedIndex = 0;
            }
            return;
        }
        if (b.fileBrowserMode != null) {
            if (keyCode == KeyCode.ENTER || keyCode == 13) {
                String p = b.browserPathInput == null ? "" : b.browserPathInput.trim();
                clearAllOverlays(b);
                if (!p.isEmpty()) openLocalPath(b, p);
            } else {
                b.browserPathInput = applyTextKey(b.browserPathInput, keyCode);
            }
            return;
        }
        if (b.newFileVisible) {
            if (keyCode == KeyCode.ENTER || keyCode == 13) confirmNewFile(b);
            else b.newFileName = applyTextKey(b.newFileName, keyCode);
            return;
        }
        if (b.gotoLineVisible) {
            if (keyCode == KeyCode.ENTER || keyCode == 13) {
                int idx = activeIndex(b);
                Doc d = docAt(b, idx);
                if (d != null && !b.gotoLineText.isEmpty()) {
                    int line;
                    try { line = Integer.parseInt(b.gotoLineText); } catch (NumberFormatException e) { line = 1; }
                    line = Math.max(1, Math.min(line, d.model.lineCount()));
                    d.model.setCursor(line - 1, 0, false);
                    int vc = Math.max(1, d.ctl.visibleCount());
                    d.ctl.scrollToLine(RichEditView.scrollToCursor(d.ctl.scrollLine(), line - 1, d.model.lineCount(), vc));
                    syncDoc(b, idx, false);
                    b.toast = "Ln " + line;
                }
                b.gotoLineVisible = false; b.gotoLineText = "";
            } else if (keyCode == KeyCode.BACKSPACE) {
                if (!b.gotoLineText.isEmpty()) b.gotoLineText = b.gotoLineText.substring(0, b.gotoLineText.length() - 1);
            } else if (keyCode >= '0' && keyCode <= '9' && b.gotoLineText.length() < 6) {
                b.gotoLineText = b.gotoLineText + (char) keyCode;
            }
            return;
        }
        if (b.renamingFileIndex >= 0) {
            if (keyCode == KeyCode.ENTER || keyCode == 13) commitRename(b);
            else b.renameText = applyTextKey(b.renameText, keyCode);
            return;
        }
        // 2. Find & Replace widget
        if (b.findOpen && ("find".equals(inputFocus) || "replace".equals(inputFocus))) {
            if ("replace".equals(inputFocus) && b.replaceOpen) {
                if (keyCode == KeyCode.ENTER || keyCode == 13) replaceCurrentMatch(b);
                else b.replaceQuery = applyTextKey(b.replaceQuery, keyCode);
            } else {
                if (keyCode == KeyCode.ENTER || keyCode == 13) stepFindMatch(b, 1);
                else {
                    b.findQuery = applyTextKey(b.findQuery, keyCode);
                    recomputeFindMatches(b, true);
                }
            }
            return;
        }
        // 3. Sidebar cross-file Search
        if (b.sidebarVisible && b.activity == 1 && "sidebarSearch".equals(inputFocus)) {
            if (keyCode == KeyCode.ENTER || keyCode == 13) {
                if (!b.searchResults.isEmpty()) {
                    SearchHit first = b.searchResults.get(0);
                    jumpToLocation(b, first.fileName, first.line, first.col);
                    inputFocus = "editor";
                }
            } else {
                b.searchQuery = applyTextKey(b.searchQuery, keyCode);
                recomputeSidebarSearch(b);
            }
            return;
        }
        // 4. Terminal console
        if ("terminal".equals(b.bottomPanel) && "terminal".equals(inputFocus)) {
            handleTerminalKey(b, keyCode);
            return;
        }
        // 5. Active code editor
        handleKey(b, keyCode);
    }

    private void clearTransientOverlays(EditorState.Builder b) {
        b.openMenu = null;
        b.statusFlyout = null;
        b.contextMenuFileIndex = -1;
        b.intelliSenseOpen = false;
    }

    private void clearAllOverlays(EditorState.Builder b) {
        clearTransientOverlays(b);
        b.gotoLineVisible = false; b.gotoLineText = "";
        b.aboutVisible = false;
        b.commandPaletteOpen = false;
        b.fileBrowserMode = null;
        b.newFileVisible = false;
        b.renamingFileIndex = -1; b.renameText = "";
    }

    // --- multi-document management ------------------------------------------
    private void openFile(EditorState.Builder b, int fileIndex) {
        if (fileIndex < 0 || fileIndex >= b.workspaceItems.size()) return;
        WorkspaceItem item = b.workspaceItems.get(fileIndex);
        if (item.directory) {
            loadLocalWorkspace(b, item.fullPath, false);
            return;
        }
        for (int i = 0; i < b.docs.size(); i++) {
            if (b.docs.get(i).fullPath.equals(item.fullPath)) {
                if (b.splitOpen && b.focusedPane == 1) b.splitDocIndex = i;
                else b.active = i;
                applyReadOnly(b);
                b.docs.get(i).ctl.focusSeq++;
                return;
            }
        }
        String content = fileOps.isRealFilesystem()
                ? fileOps.readFile(item.fullPath)
                : (fileIndex < files.size() ? files.get(fileIndex).source : "");
        openDocumentWithContent(b, item.name, item.fullPath, item.lang, content);
    }

    private void openDocumentWithContent(EditorState.Builder b, String name, String fullPath, String lang, String content) {
        SyntaxHighlighter hl = SyntaxPalette.forLanguage(lang, b.darkMode);
        EditorModel m = EditorModel.of(content == null ? "" : content, hl);
        m.setReadOnly(b.readOnly);
        RichEditController ctl = createController(b.darkMode, b.showMinimap, b.selectMode);
        b.docs.add(new Doc(name, fullPath, lang, hl, m, ctl, 0, 0, 0, 0, 0, "UTF-8", 4, true));
        int newIdx = b.docs.size() - 1;
        if (b.splitOpen && b.focusedPane == 1) b.splitDocIndex = newIdx;
        else b.active = newIdx;
        refreshProblems(b);
    }

    private RichEditController createController(boolean dark, boolean minimap, boolean selectMode) {
        RichEditController ctl = new RichEditController();
        applyPaletteToController(ctl, dark);
        ctl.lineHeight = fontLineHeight;
        ctl.advance = fontAdvance;
        ctl.showMinimap = minimap;
        ctl.dragSelect = selectMode;
        return ctl;
    }

    private static void applyPaletteToController(RichEditController ctl, boolean dark) {
        FluentTokens t = FluentTokens.of(dark);
        ctl.bg = t.editorBg;
        ctl.gutterBg = t.editorGutterBg;
        ctl.text = t.editorText;
        ctl.gutterText = t.editorGutterText;
        ctl.gutterActive = t.editorGutterActive;
        ctl.currentLineBg = t.editorCurrentLineBg;
        ctl.currentLineOpa = t.editorCurrentLineOpa;
        ctl.minimapSliderBg = t.editorMinimapSlider;
    }

    private void applyThemeToAllDocs(EditorState.Builder b) {
        for (int i = 0; i < b.docs.size(); i++) {
            Doc d = b.docs.get(i);
            applyPaletteToController(d.ctl, b.darkMode);
            SyntaxHighlighter hl = SyntaxPalette.forLanguage(d.lang, b.darkMode);
            d.model.setHighlighter(hl);
            b.docs.set(i, d.withLanguage(d.lang, hl));
        }
    }

    private void closeTab(EditorState.Builder b, int i) {
        if (i < 0 || i >= b.docs.size()) return;
        b.docs.remove(i);
        if (b.docs.isEmpty()) {
            b.active = -1; b.splitOpen = false; b.splitDocIndex = -1; b.focusedPane = 0;
        } else {
            b.active = Math.min(b.active >= i ? b.active - 1 : b.active, b.docs.size() - 1);
            if (b.active < 0) b.active = 0;
            if (b.splitOpen) {
                b.splitDocIndex = Math.min(b.splitDocIndex >= i ? b.splitDocIndex - 1 : b.splitDocIndex, b.docs.size() - 1);
                if (b.splitDocIndex < 0) b.splitDocIndex = 0;
            }
        }
        refreshProblems(b);
    }

    private void refreshProblems(EditorState.Builder b) {
        b.problems = new ArrayList<>(DocumentAnalyzer.analyze(b.docs));
    }

    private int activeIndex(EditorState.Builder b) {
        return (b.splitOpen && b.focusedPane == 1 && b.splitDocIndex >= 0 && b.splitDocIndex < b.docs.size())
                ? b.splitDocIndex : b.active;
    }

    private Doc docAt(EditorState.Builder b, int idx) {
        return idx >= 0 && idx < b.docs.size() ? b.docs.get(idx) : null;
    }

    private Doc active(EditorState.Builder b) { return docAt(b, activeIndex(b)); }

    private void applyReadOnly(EditorState.Builder b) {
        for (Doc d : b.docs) d.model.setReadOnly(b.readOnly);
    }

    private void syncDoc(EditorState.Builder b, int i, boolean bufferChanged) {
        Doc d = b.docs.get(i);
        long seq = bufferChanged ? d.editSeq + 1 : d.editSeq;
        b.docs.set(i, d.withCursor(d.model.cursorLine(), d.model.cursorCol(), d.ctl.scrollLine(), seq));
    }

    // --- editing / navigation -----------------------------------------------
    private void handleKey(EditorState.Builder b, int k) {
        if (k == KeyCode.ESC) {
            if (b.intelliSenseOpen || b.commandPaletteOpen || b.gotoLineVisible || b.aboutVisible
                    || b.fileBrowserMode != null || b.openMenu != null || b.statusFlyout != null
                    || b.contextMenuFileIndex >= 0) {
                clearAllOverlays(b);
            } else if (b.findOpen) {
                b.findOpen = false; b.replaceOpen = false; clearFindHighlights(b);
            } else {
                b.keyboardVisible = false;
            }
            return;
        }
        if (b.intelliSenseOpen) {
            if (k == KeyCode.DOWN) {
                int n = b.intelliSenseItems.size();
                if (n > 0) b.intelliSenseSelected = (b.intelliSenseSelected + 1) % n;
                return;
            } else if (k == KeyCode.UP) {
                int n = b.intelliSenseItems.size();
                if (n > 0) b.intelliSenseSelected = Math.floorMod(b.intelliSenseSelected - 1, n);
                return;
            } else if (k == KeyCode.ENTER || k == 13 || k == KeyCode.NEXT) {
                acceptIntelliSense(b, b.intelliSenseSelected);
                return;
            }
            b.intelliSenseOpen = false;
        }
        int idx = activeIndex(b);
        Doc d = docAt(b, idx);
        if (d == null) return;
        EditorModel m = d.model;
        boolean edited = false;
        if (k == KeyCode.LEFT) m.moveCursor(0, -1, false);
        else if (k == KeyCode.RIGHT) m.moveCursor(0, 1, false);
        else if (k == KeyCode.UP) m.moveCursor(-1, 0, false);
        else if (k == KeyCode.DOWN) m.moveCursor(1, 0, false);
        else if (k == KeyCode.BACKSPACE) {
            if (!m.isReadOnly()) {
                if (m.hasSelection()) m.deleteSelection();
                else m.deleteBackward();
                edited = true;
            }
        } else if (k == KeyCode.DEL) {
            if (!m.isReadOnly()) { m.deleteForward(); edited = true; }
        } else if (k == KeyCode.ENTER || k == 13) {
            if (!m.isReadOnly()) {
                if (m.hasSelection()) m.deleteSelection();
                String indent = computeNewlineIndent(m.lineText(m.cursorLine()), m.cursorCol(), d.useSpaces, d.indentSpaces);
                m.insertNewline();
                if (!indent.isEmpty()) m.insertString(indent);
                edited = true;
            }
        } else if (k == KeyCode.NEXT) {
            if (!m.isReadOnly()) {
                String indent = d.useSpaces ? spaces(d.indentSpaces) : "\t";
                m.insertString(indent);
                edited = true;
            }
        } else if (k == KeyCode.HOME) m.moveToLineStart(false);
        else if (k == KeyCode.END) m.moveToLineEnd(false);
        else if (k >= 32 && k < 127) {
            if (!m.isReadOnly()) {
                if (m.hasSelection()) m.deleteSelection();
                m.insertChar((char) k);
                edited = true;
                if (k == '.' || ("Markdown".equals(d.lang) && (k == '#' || k == '['))) {
                    openIntelliSense(b);
                }
            }
        }
        int vc = Math.max(1, d.ctl.visibleCount());
        d.ctl.scrollToLine(RichEditView.scrollToCursor(d.ctl.scrollLine(), m.cursorLine(), m.lineCount(), vc));
        syncDoc(b, idx, edited);
        if (edited) {
            refreshProblems(b);
            if (b.findOpen) recomputeFindMatches(b, false);
        }
    }

    private static String computeNewlineIndent(String line, int col, boolean useSpaces, int indentSpaces) {
        if (line == null || line.isEmpty() || col <= 0) return "";
        int limit = Math.min(col, line.length());
        int ws = 0;
        while (ws < limit) {
            char c = line.charAt(ws);
            if (c == ' ' || c == '\t') ws++;
            else break;
        }
        String base = line.substring(0, ws);
        // Smart extra indent when line before cursor ends with an opening delimiter ('{', ':', '(')
        int lastNonWs = limit - 1;
        while (lastNonWs >= ws && (line.charAt(lastNonWs) == ' ' || line.charAt(lastNonWs) == '\t')) lastNonWs--;
        if (lastNonWs >= ws) {
            char end = line.charAt(lastNonWs);
            if (end == '{' || end == ':' || end == '(') {
                return base + (useSpaces ? spaces(indentSpaces) : "\t");
            }
        }
        return base;
    }

    private static String spaces(int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(' ');
        return sb.toString();
    }

    private void menuAction(EditorState.Builder b, String action) {
        int idx = activeIndex(b);
        Doc d = docAt(b, idx);
        switch (action) {
            case "openFolder":
                b.fileBrowserMode = "folder";
                b.browserDir = !b.workspaceDir.isEmpty() ? b.workspaceDir : "";
                b.browserPathInput = b.browserDir;
                b.browserItems = new ArrayList<>(fileOps.listDirectory(b.browserDir));
                break;
            case "openFileDialog":
                b.fileBrowserMode = "file";
                b.browserDir = !b.workspaceDir.isEmpty() ? b.workspaceDir : "";
                b.browserPathInput = b.browserDir;
                b.browserItems = new ArrayList<>(fileOps.listDirectory(b.browserDir));
                break;
            case "undo": if (d != null) { d.model.undo(); syncDoc(b, idx, true); refreshProblems(b); } break;
            case "redo": if (d != null) { d.model.redo(); syncDoc(b, idx, true); refreshProblems(b); } break;
            case "selectAll":
                if (d != null) {
                    int last = d.model.lineCount() - 1;
                    d.model.setCursor(0, 0, false);
                    d.model.setCursor(last, d.model.lineText(last).length(), true);
                    syncDoc(b, idx, false);
                }
                break;
            case "find":
                b.findOpen = true; b.replaceOpen = false; recomputeFindMatches(b, false);
                break;
            case "replace":
                b.findOpen = true; b.replaceOpen = true; recomputeFindMatches(b, false);
                break;
            case "commandPalette":
                b.commandPaletteOpen = true; b.commandQuery = ">"; b.commandSelectedIndex = 0;
                break;
            case "triggerSuggest":
                openIntelliSense(b);
                break;
            case "closeTab": closeTab(b, idx); break;
            case "closeAll": b.docs.clear(); b.active = -1; b.splitOpen = false; b.splitDocIndex = -1; refreshProblems(b); break;
            case "newFileDialog":
                b.newFileVisible = true;
                b.newFileLang = "Java";
                b.newFileName = "NewFile.java";
                break;
            case "newFile": {
                untitledSeq++;
                String name = "Untitled-" + untitledSeq + ".txt";
                String fullPath = name;
                if (fileOps.isRealFilesystem() && !b.workspaceDir.isEmpty()) {
                    String created = fileOps.createFile(b.workspaceDir, name);
                    if (created != null) {
                        fullPath = created;
                        loadLocalWorkspace(b, b.workspaceDir, false);
                    }
                } else {
                    files.add(new FileEntry(name, "Plain Text", ""));
                    b.workspaceNames.add(name);
                    b.workspaceItems.add(new WorkspaceItem(name, name, false, "Plain Text"));
                }
                openDocumentWithContent(b, name, fullPath, "Plain Text", "");
                break;
            }
            case "toggleSidebar": b.sidebarVisible = !b.sidebarVisible; break;
            case "toggleKeyboard": b.keyboardVisible = !b.keyboardVisible; break;
            case "toggleReadOnly": b.readOnly = !b.readOnly; applyReadOnly(b); break;
            case "toggleTheme":
                b.darkMode = !b.darkMode;
                applyThemeToAllDocs(b);
                b.toast = b.darkMode ? "Theme: Fluent Dark" : "Theme: Fluent Light";
                if (onThemeChanged != null) onThemeChanged.accept(b.darkMode);
                break;
            case "toggleMinimap":
                b.showMinimap = !b.showMinimap;
                for (Doc doc : b.docs) doc.ctl.showMinimap = b.showMinimap;
                break;
            case "toggleSplit":
                if (b.splitOpen) { b.splitOpen = false; b.focusedPane = 0; }
                else if (!b.docs.isEmpty()) {
                    b.splitOpen = true;
                    b.splitDocIndex = b.docs.size() > 1 ? (b.active + 1) % b.docs.size() : b.active;
                    b.focusedPane = 1;
                }
                break;
            case "zoomIn":
                b.editorFontSize = Math.min(24, b.editorFontSize + 2);
                this.fontLineHeight = Math.max(14, Math.round(b.editorFontSize * 1.4f));
                this.fontAdvance = Math.max(7, Math.round(b.editorFontSize * 0.6f));
                this.metricsMeasured = false;
                for (Doc doc : b.docs) { doc.ctl.lineHeight = this.fontLineHeight; doc.ctl.advance = this.fontAdvance; }
                b.fontLineHeight = 0;
                b.toast = "Font size: " + b.editorFontSize + "px";
                break;
            case "zoomOut":
                b.editorFontSize = Math.max(12, b.editorFontSize - 2);
                this.fontLineHeight = Math.max(14, Math.round(b.editorFontSize * 1.4f));
                this.fontAdvance = Math.max(7, Math.round(b.editorFontSize * 0.6f));
                this.metricsMeasured = false;
                for (Doc doc : b.docs) { doc.ctl.lineHeight = this.fontLineHeight; doc.ctl.advance = this.fontAdvance; }
                b.fontLineHeight = 0;
                b.toast = "Font size: " + b.editorFontSize + "px";
                break;
            case "save":
                if (d != null) {
                    fileOps.save(d.fullPath, d.model.text());
                    b.docs.set(idx, d.withSaved());
                    if (fileOps.isRealFilesystem()) refreshGitInfo(b);
                    b.toast = "Saved " + d.name;
                }
                break;
            case "gotoLine":
                if (d != null) { b.gotoLineVisible = true; b.gotoLineText = ""; }
                break;
            case "problems":
                b.bottomPanel = "problems".equals(b.bottomPanel) ? null : "problems";
                break;
            case "run":
                b.bottomPanel = "output".equals(b.bottomPanel) ? null : "output";
                b.panelText = panelContent(b, "output");
                break;
            case "terminal":
                b.bottomPanel = "terminal".equals(b.bottomPanel) ? null : "terminal";
                b.panelText = panelContent(b, "terminal");
                if ("terminal".equals(b.bottomPanel)) b.terminalFocusSeq++;
                break;
            case "debug":
                b.bottomPanel = "debug".equals(b.bottomPanel) ? null : "debug";
                b.panelText = panelContent(b, "debug");
                break;
            case "about": b.aboutVisible = true; break;
            case "minimize": b.toast = "Window minimized (simulated)"; break;
            case "maximize": b.sidebarVisible = !b.sidebarVisible; break;
            case "closeApp": b.exitRequested = true; break;
            default: break;
        }
    }

    // --- Explorer rename / delete -------------------------------------------
    private void commitRename(EditorState.Builder b) {
        int fi = b.renamingFileIndex;
        String newName = b.renameText == null ? "" : b.renameText.trim();
        b.renamingFileIndex = -1; b.renameText = "";
        if (fi < 0 || fi >= b.workspaceItems.size() || newName.isEmpty()) return;
        WorkspaceItem item = b.workspaceItems.get(fi);
        if (item.directory || item.name.equals(newName)) return;

        String newFullPath = newName;
        if (fileOps.isRealFilesystem() && !b.workspaceDir.isEmpty()) {
            String sep = b.workspaceDir.contains("\\") ? "\\" : "/";
            newFullPath = b.workspaceDir + (b.workspaceDir.endsWith(sep) ? "" : sep) + newName;
            fileOps.rename(item.fullPath, newFullPath);
            loadLocalWorkspace(b, b.workspaceDir, false);
        } else {
            fileOps.rename(item.name, newName);
            if (fi < files.size()) files.set(fi, files.get(fi).withName(newName));
            b.workspaceNames.set(fi, newName);
            b.workspaceItems.set(fi, new WorkspaceItem(newName, newName, false, WorkspaceItem.detectLanguage(newName)));
        }
        for (int i = 0; i < b.docs.size(); i++) {
            if (b.docs.get(i).fullPath.equals(item.fullPath)) {
                b.docs.set(i, b.docs.get(i).withName(newName, newFullPath));
            }
        }
        b.toast = "Renamed to " + newName;
    }

    private void deleteFile(EditorState.Builder b, int fi) {
        if (fi < 0 || fi >= b.workspaceItems.size()) return;
        WorkspaceItem item = b.workspaceItems.get(fi);
        if (item.directory) return;
        fileOps.delete(item.fullPath);
        if (fileOps.isRealFilesystem() && !b.workspaceDir.isEmpty()) {
            loadLocalWorkspace(b, b.workspaceDir, false);
        } else {
            if (fi < files.size()) files.remove(fi);
            b.workspaceNames.remove(fi);
            b.workspaceItems.remove(fi);
        }
        for (int i = b.docs.size() - 1; i >= 0; i--) {
            if (b.docs.get(i).fullPath.equals(item.fullPath)) closeTab(b, i);
        }
        b.toast = "Deleted " + item.name;
    }

    // --- Command Palette ----------------------------------------------------
    public static List<CommandEntry> allCommands() {
        List<CommandEntry> list = new ArrayList<>();
        list.add(new CommandEntry("cmd:openFolder", "File: Open Local Folder...", "Folder", "Command"));
        list.add(new CommandEntry("cmd:openFileDialog", "File: Open Local File...", "File", "Command"));
        list.add(new CommandEntry("cmd:save", "File: Save", "Ctrl+S", "Command"));
        list.add(new CommandEntry("cmd:newFile", "File: New Untitled File", "Ctrl+N", "Command"));
        list.add(new CommandEntry("cmd:toggleTheme", "Preferences: Toggle Dark / Light Theme", "Theme", "Command"));
        list.add(new CommandEntry("cmd:find", "Edit: Find in File", "Ctrl+F", "Command"));
        list.add(new CommandEntry("cmd:replace", "Edit: Replace in File", "Ctrl+H", "Command"));
        list.add(new CommandEntry("cmd:gotoLine", "Go: Go to Line...", "Ctrl+G", "Command"));
        list.add(new CommandEntry("cmd:toggleSplit", "View: Toggle Split Editor Right", "Ctrl+\\", "Command"));
        list.add(new CommandEntry("cmd:toggleSidebar", "View: Toggle Side Bar", "Ctrl+B", "Command"));
        list.add(new CommandEntry("cmd:toggleMinimap", "View: Toggle Minimap", "View", "Command"));
        list.add(new CommandEntry("cmd:toggleReadOnly", "File: Toggle Read-Only Mode", "Lock", "Command"));
        list.add(new CommandEntry("cmd:toggleKeyboard", "View: Toggle Virtual Keyboard", "Kbd", "Command"));
        list.add(new CommandEntry("cmd:zoomIn", "View: Editor Font Zoom In", "Ctrl++", "Command"));
        list.add(new CommandEntry("cmd:zoomOut", "View: Editor Font Zoom Out", "Ctrl+-", "Command"));
        list.add(new CommandEntry("cmd:triggerSuggest", "Edit: Trigger IntelliSense Suggest", "Ctrl+Sp", "Command"));
        list.add(new CommandEntry("cmd:run", "Run: Output Panel", "F5", "Command"));
        list.add(new CommandEntry("cmd:terminal", "Terminal: Integrated Terminal", "Ctrl+`", "Command"));
        list.add(new CommandEntry("cmd:problems", "View: Toggle Problems Drawer", "Diag", "Command"));
        return list;
    }

    public static List<CommandEntry> filterCommands(String query, List<String> workspaceNames) {
        String q = query == null ? "" : query.trim();
        boolean cmdOnly = q.startsWith(">");
        String needle = (cmdOnly ? q.substring(1) : q).trim().toLowerCase();
        List<CommandEntry> out = new ArrayList<>();
        if (!cmdOnly && workspaceNames != null) {
            for (int i = 0; i < workspaceNames.size(); i++) {
                String fn = workspaceNames.get(i);
                if (needle.isEmpty() || fuzzyMatch(fn.toLowerCase(), needle)) {
                    out.add(new CommandEntry("file:" + i, fn, "Open", "File"));
                }
            }
        }
        for (CommandEntry c : allCommands()) {
            if (needle.isEmpty() || fuzzyMatch(c.label.toLowerCase(), needle)) {
                out.add(c);
            }
        }
        return out;
    }

    private static boolean fuzzyMatch(String text, String needle) {
        if (text.contains(needle)) return true;
        int ti = 0;
        for (int ni = 0; ni < needle.length(); ni++) {
            char ch = needle.charAt(ni);
            ti = text.indexOf(ch, ti);
            if (ti < 0) return false;
            ti++;
        }
        return true;
    }

    private void executePaletteCommand(EditorState.Builder b, String cmdId) {
        if (cmdId == null) return;
        if (cmdId.startsWith("file:")) {
            try { openFile(b, Integer.parseInt(cmdId.substring(5))); } catch (NumberFormatException ignored) {}
        } else if (cmdId.startsWith("cmd:")) {
            menuAction(b, cmdId.substring(4));
        }
    }

    // --- Find & Replace Engine ----------------------------------------------
    private void clearFindHighlights(EditorState.Builder b) {
        currentFindMatches = Collections.emptyList();
        for (Doc d : b.docs) d.ctl.extraHighlights = Collections.emptyList();
    }

    private void recomputeFindMatches(EditorState.Builder b, boolean jumpFirst) {
        clearFindHighlights(b);
        int idx = activeIndex(b);
        Doc d = docAt(b, idx);
        if (d == null || b.findQuery == null || b.findQuery.isEmpty()) {
            b.findMatchCount = 0; b.findMatchIndex = -1;
            return;
        }
        Pattern pat = compileFindPattern(b.findQuery, b.findCaseSensitive, b.findWholeWord, b.findRegex);
        if (pat == null) {
            b.findMatchCount = 0; b.findMatchIndex = -1;
            b.toast = "Invalid regex";
            return;
        }
        List<int[]> hits = new ArrayList<>();
        EditorModel m = d.model;
        for (int l = 0; l < m.lineCount(); l++) {
            Matcher mat = pat.matcher(m.lineText(l));
            while (mat.find()) {
                if (mat.end() > mat.start()) hits.add(new int[]{l, mat.start(), mat.end()});
                if (hits.size() >= 500) break;
            }
            if (hits.size() >= 500) break;
        }
        currentFindMatches = hits;
        d.ctl.extraHighlights = hits;
        b.findMatchCount = hits.size();
        if (hits.isEmpty()) {
            b.findMatchIndex = -1;
        } else {
            b.findMatchIndex = jumpFirst ? 0 : Math.max(0, Math.min(b.findMatchIndex, hits.size() - 1));
            if (jumpFirst) focusMatch(b, idx, hits.get(b.findMatchIndex));
        }
    }

    private void stepFindMatch(EditorState.Builder b, int delta) {
        if (currentFindMatches.isEmpty()) { recomputeFindMatches(b, true); return; }
        int idx = activeIndex(b);
        b.findMatchIndex = Math.floorMod(b.findMatchIndex + delta, currentFindMatches.size());
        focusMatch(b, idx, currentFindMatches.get(b.findMatchIndex));
    }

    private void focusMatch(EditorState.Builder b, int docIdx, int[] hit) {
        Doc d = docAt(b, docIdx);
        if (d == null) return;
        d.model.setCursor(hit[0], hit[1], false);
        d.model.setCursor(hit[0], hit[2], true);
        int vc = Math.max(1, d.ctl.visibleCount());
        d.ctl.scrollToLine(RichEditView.scrollToCursor(d.ctl.scrollLine(), hit[0], d.model.lineCount(), vc));
        syncDoc(b, docIdx, false);
    }

    private void replaceCurrentMatch(EditorState.Builder b) {
        int idx = activeIndex(b);
        Doc d = docAt(b, idx);
        if (d == null || d.model.isReadOnly() || currentFindMatches.isEmpty() || b.findMatchIndex < 0) return;
        int[] hit = currentFindMatches.get(b.findMatchIndex);
        d.model.setCursor(hit[0], hit[1], false);
        d.model.setCursor(hit[0], hit[2], true);
        d.model.deleteSelection();
        if (b.replaceQuery != null && !b.replaceQuery.isEmpty()) d.model.insertString(b.replaceQuery);
        syncDoc(b, idx, true);
        refreshProblems(b);
        recomputeFindMatches(b, true);
    }

    private void replaceAllMatches(EditorState.Builder b) {
        int idx = activeIndex(b);
        Doc d = docAt(b, idx);
        if (d == null || d.model.isReadOnly() || currentFindMatches.isEmpty()) return;
        int replaced = currentFindMatches.size();
        for (int i = currentFindMatches.size() - 1; i >= 0; i--) {
            int[] hit = currentFindMatches.get(i);
            d.model.setCursor(hit[0], hit[1], false);
            d.model.setCursor(hit[0], hit[2], true);
            d.model.deleteSelection();
            if (b.replaceQuery != null && !b.replaceQuery.isEmpty()) d.model.insertString(b.replaceQuery);
        }
        syncDoc(b, idx, true);
        refreshProblems(b);
        recomputeFindMatches(b, false);
        b.toast = "Replaced " + replaced + " match(es)";
    }

    private static Pattern compileFindPattern(String q, boolean caseSens, boolean wholeWord, boolean regex) {
        String expr = regex ? q : Pattern.quote(q);
        if (wholeWord) expr = "\\b" + expr + "\\b";
        int flags = caseSens ? 0 : Pattern.CASE_INSENSITIVE;
        try { return Pattern.compile(expr, flags); } catch (PatternSyntaxException e) { return null; }
    }

    // --- Sidebar cross-file search (real files in workspace) ----------------
    private void recomputeSidebarSearch(EditorState.Builder b) {
        b.searchResults.clear();
        String q = b.searchQuery == null ? "" : b.searchQuery.trim();
        if (q.isEmpty()) return;
        String needle = b.searchCaseSensitive ? q : q.toLowerCase();
        for (int fi = 0; fi < b.workspaceItems.size(); fi++) {
            WorkspaceItem item = b.workspaceItems.get(fi);
            if (item.directory) continue;
            String text = null;
            for (Doc d : b.docs) if (d.fullPath.equals(item.fullPath)) { text = d.model.text(); break; }
            if (text == null) {
                text = fileOps.isRealFilesystem()
                        ? fileOps.readFile(item.fullPath)
                        : (fi < files.size() ? files.get(fi).source : "");
            }
            String[] lines = text.split("\n", -1);
            for (int l = 0; l < lines.length; l++) {
                String hay = b.searchCaseSensitive ? lines[l] : lines[l].toLowerCase();
                int col = hay.indexOf(needle);
                if (col >= 0) {
                    String prev = lines[l].trim();
                    if (prev.length() > 24) prev = prev.substring(0, 24) + "..";
                    b.searchResults.add(new SearchHit(fi, item.name, l, col, prev));
                    if (b.searchResults.size() >= 40) return;
                }
            }
        }
    }

    private void jumpToLocation(EditorState.Builder b, String fileName, int line, int col) {
        for (int i = 0; i < b.workspaceItems.size(); i++) {
            if (!b.workspaceItems.get(i).directory && b.workspaceItems.get(i).name.equals(fileName)) {
                openFile(b, i);
                break;
            }
        }
        int idx = activeIndex(b);
        Doc d = docAt(b, idx);
        if (d != null) {
            int clamped = Math.max(0, Math.min(line, d.model.lineCount() - 1));
            d.model.setCursor(clamped, Math.max(0, col), false);
            int vc = Math.max(1, d.ctl.visibleCount());
            d.ctl.scrollToLine(RichEditView.scrollToCursor(d.ctl.scrollLine(), clamped, d.model.lineCount(), vc));
            syncDoc(b, idx, false);
        }
    }

    // --- IntelliSense (real document symbols + language APIs) ---------------
    private void openIntelliSense(EditorState.Builder b) {
        Doc d = active(b);
        if (d == null) return;
        List<IntelliSenseProvider.Item> items = IntelliSenseProvider.suggest(d.lang, "", d.model);
        b.intelliSenseOpen = !items.isEmpty();
        b.intelliSenseSelected = 0;
        b.intelliSenseItems = new ArrayList<>(items);
    }

    private void acceptIntelliSense(EditorState.Builder b, int selIdx) {
        b.intelliSenseOpen = false;
        int idx = activeIndex(b);
        Doc d = docAt(b, idx);
        if (d == null || d.model.isReadOnly() || selIdx < 0 || selIdx >= b.intelliSenseItems.size()) return;
        IntelliSenseProvider.Item item = b.intelliSenseItems.get(selIdx);
        d.model.insertString(item.insertText);
        syncDoc(b, idx, true);
        refreshProblems(b);
        b.toast = "Inserted " + item.label;
    }

    // --- Bottom panel content (real commands when LocalFileOps active) ------
    private String panelContent(EditorState.Builder b, String which) {
        Doc d = active(b);
        String name = d != null ? d.name : "(no file)";
        String lang = d != null ? d.lang : "Plain Text";
        if ("terminal".equals(which)) {
            if (b.terminalLog != null && !b.terminalLog.isEmpty()) return b.terminalLog;
            if (fileOps.isRealFilesystem() && !b.workspaceDir.isEmpty()) {
                return "LVJB Interactive Terminal  (" + b.workspaceDir + ")\nType any command below (e.g. dir, git status, java -version, cd <dir>, clear)\n";
            }
            return "lvjb-editor:~/workspace (" + b.gitBranch + ")$ ls\n"
                 + String.join("  ", b.workspaceNames) + "\n";
        }
        if ("debug".equals(which)) {
            return "[Debug Console] LVJB RichEdit MVI runtime\n"
                 + "Workspace: " + (b.workspaceDir.isEmpty() ? "(in-memory)" : b.workspaceDir) + "\n"
                 + "Active doc: " + name + " (" + lang + ", " + (d != null ? d.model.lineCount() : 0) + " lines), font="
                 + b.editorFontSize + "px, Theme=" + (b.darkMode ? "Fluent Dark" : "Fluent Light");
        }
        if (fileOps.isRealFilesystem() && d != null) {
            return "> File: " + d.fullPath + "\n"
                 + "> Language: " + lang + " | Lines: " + d.model.lineCount()
                 + " | Problems: " + b.problems.size() + "\n"
                 + "> Status: " + (d.isDirty() ? "Modified (unsaved)" : "Saved on disk");
        }
        switch (lang) {
            case "Java":   return "> javac --release 11 " + name + "\n> java demo.Main\nhi\n[Process exited 0]";
            case "C++":    return "> g++ -std=c++17 " + name + " -o main\n> ./main\ncount = 5\n[Process exited 0]";
            case "Shell":  return "> bash " + name + "\nBuilding in /workspace/build\nDone: /workspace/build\n[Process exited 0]";
            case "Python": return "> python3 " + name + "\ncount = 5\n[Process exited 0]";
            case "HTML":   return "> open " + name + "\nServing on http://localhost:8080\n[Process running]";
            default:       return "> run " + name + "\n(no runner for " + lang + ")\n[Process exited 0]";
        }
    }

    // --- in-memory sample files (for pure JUnit unit tests only) ------------
    private static FileEntry[] sampleFiles() {
        return new FileEntry[]{
            new FileEntry("Main.java", "Java",
                "package demo;\n\nimport java.util.List;\nimport java.util.ArrayList;\n\n"
                + "/* Multi-line block comment:\n * Demonstrates LVJB RichEdit MVI\n * with Fluent UI 2 Dark & Light themes.\n */\n"
                + "public class Main {\n    private final List<String> items = new ArrayList<>();\n"
                + "    private int count = 0;\n\n    public int add(String label) {\n"
                + "        // store the label and bump the counter\n        items.add(label);\n"
                + "        count = count + 1;\n        if (count > 10) { return -1; }\n        return count;\n    }\n\n"
                + "    public static void main(String[] args) {\n"
                + "        Main m = new Main();\n        System.out.println(m.add(\"hi\"));\n    }\n}\n"),
            new FileEntry("main.cpp", "C++",
                "#include <iostream>\n#include <vector>\n#include <string>\n\n"
                + "// A tiny C++ program\nint main(int argc, char** argv) {\n"
                + "    std::vector<std::string> items;\n    int count = 0;\n"
                + "    for (int i = 0; i < 5; ++i) {\n        items.push_back(\"item\");\n"
                + "        count += 1;\n    }\n    /* print the total */\n"
                + "    std::cout << \"count = \" << count << std::endl;\n    return 0;\n}\n"),
            new FileEntry("build.sh", "Shell",
                "#!/usr/bin/env bash\n# Build the project\nset -euo pipefail\n\n"
                + "ROOT=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\nBUILD_DIR=\"${ROOT}/build\"\n"
                + "echo \"Building in $BUILD_DIR\"\n\nif [ ! -d \"$BUILD_DIR\" ]; then\n"
                + "    mkdir -p \"$BUILD_DIR\"\nfi\n\ncd \"$BUILD_DIR\"\ncmake .. && make -j4\n"
                + "for target in all test; do\n    make \"$target\"\ndone\n\n"
                + "export PATH=\"$BUILD_DIR/bin:$PATH\"\necho \"Done: ${BUILD_DIR}\"\n"),
            new FileEntry("index.html", "HTML",
                "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n"
                + "    <meta charset=\"UTF-8\">\n    <title>lvjb editor</title>\n"
                + "    <link rel=\"stylesheet\" href=\"style.css\">\n</head>\n"
                + "<body>\n    <!--\n      Multi-line HTML comment\n      highlighting across lines\n    -->\n"
                + "    <h1 class=\"title\">Hello Fluent UI 2</h1>\n"
                + "    <p id=\"intro\">A Fluent UI 2 RichEdit code editor.</p>\n"
                + "    <a href=\"https://example.com\">link</a>\n"
                + "    <script src=\"app.js\"></script>\n</body>\n</html>\n"),
            new FileEntry("main.py", "Python",
                "#!/usr/bin/env python3\n\"\"\"A tiny Python module.\"\"\"\nimport os\n"
                + "from pathlib import Path\n\n\nclass Counter:\n    def __init__(self):\n"
                + "        self.count = 0\n\n    def add(self, label: str) -> int:\n"
                + "        # store and count\n        self.count += 1\n"
                + "        if self.count > 10:\n            return -1\n        return self.count\n\n\n"
                + "@staticmethod\ndef main():\n    c = Counter()\n"
                + "    for i in range(5):\n        c.add(f\"item{i}\")\n"
                + "    print(f\"count = {c.count}\")\n\n\nif __name__ == \"__main__\":\n    main()\n"),
            new FileEntry("LargeBenchmark.java", "Java", buildLargeSample(2000)),
        };
    }

    private static String buildLargeSample(int targetLines) {
        StringBuilder sb = new StringBuilder(targetLines * 48);
        sb.append("package demo.benchmark;\n\n");
        sb.append("/*\n * LargeBenchmark.java - 2000-line file demonstrating LVJB RichEdit\n");
        sb.append(" * hybrid lazy virtualization (FULL_RENDER_MAX = 1500).\n */\n");
        sb.append("public final class LargeBenchmark {\n");
        int line = 8, fn = 0;
        while (line < targetLines - 2) {
            sb.append("    // Section ").append(fn).append(" - fast virtualized scroll test\n");
            sb.append("    public static int computeStep").append(fn).append("(int input) {\n");
            sb.append("        int acc = input * ").append((fn % 17) + 3).append(";\n");
            sb.append("        if (acc > 1024) { return acc - 256; }\n");
            sb.append("        return acc + ").append(fn).append(";\n");
            sb.append("    }\n\n");
            line += 7; fn++;
        }
        sb.append("}\n");
        return sb.toString();
    }
}
