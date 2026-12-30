package io.lvjb.demo.editor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Pure immutable UI state snapshot for the Fluent UI 2 CodeEditorApp (MVI model).
 *
 * <p>Views receive a read-only {@code EditorState} and cannot mutate any field; all
 * updates flow through {@link EditorStore#dispatch(EditorIntent)} (UDF/MVI, guideline
 * Rules 1-4). Value equality over all observable fields drives recomposition with zero
 * manual revision counters.
 */
public final class EditorState {

    /** One open document: domain buffer/scroll + immutable observable projections. */
    public static final class Doc {
        public final String name, fullPath, lang;
        public final SyntaxHighlighter hl;
        public final EditorModel model;          // domain buffer (Store-owned)
        public final RichEditController ctl;     // domain scroll (Store-owned)
        public final int cursorLine, cursorCol, scrollLine;
        public final long editSeq;               // buffer mutation count (reducer-managed)
        public final long savedEditSeq;          // editSeq at last save (dirty = editSeq != savedEditSeq)
        public final String encoding;            // "UTF-8", "UTF-16 LE", "ASCII"
        public final int indentSpaces;           // 2, 4, 8
        public final boolean useSpaces;          // true = Spaces, false = Tabs

        Doc(String name, String fullPath, String lang, SyntaxHighlighter hl, EditorModel model, RichEditController ctl,
            int cursorLine, int cursorCol, int scrollLine, long editSeq, long savedEditSeq,
            String encoding, int indentSpaces, boolean useSpaces) {
            this.name = name; this.fullPath = fullPath == null ? name : fullPath;
            this.lang = lang; this.hl = hl; this.model = model; this.ctl = ctl;
            this.cursorLine = cursorLine; this.cursorCol = cursorCol; this.scrollLine = scrollLine;
            this.editSeq = editSeq; this.savedEditSeq = savedEditSeq;
            this.encoding = encoding; this.indentSpaces = indentSpaces; this.useSpaces = useSpaces;
        }

        public boolean isDirty() { return editSeq != savedEditSeq; }

        Doc withCursor(int line, int col, int scroll, long seq) {
            return new Doc(name, fullPath, lang, hl, model, ctl, line, col, scroll, seq, savedEditSeq,
                    encoding, indentSpaces, useSpaces);
        }

        Doc withSaved() {
            return new Doc(name, fullPath, lang, hl, model, ctl, cursorLine, cursorCol, scrollLine, editSeq, editSeq,
                    encoding, indentSpaces, useSpaces);
        }

        Doc withName(String newName, String newFullPath) {
            return new Doc(newName, newFullPath, lang, hl, model, ctl, cursorLine, cursorCol, scrollLine, editSeq, savedEditSeq,
                    encoding, indentSpaces, useSpaces);
        }

        Doc withLanguage(String newLang, SyntaxHighlighter newHl) {
            return new Doc(name, fullPath, newLang, newHl, model, ctl, cursorLine, cursorCol, scrollLine, editSeq, savedEditSeq,
                    encoding, indentSpaces, useSpaces);
        }

        Doc withIndent(int spaces, boolean useSp) {
            return new Doc(name, fullPath, lang, hl, model, ctl, cursorLine, cursorCol, scrollLine, editSeq, savedEditSeq,
                    encoding, spaces, useSp);
        }

        Doc withEncoding(String enc) {
            return new Doc(name, fullPath, lang, hl, model, ctl, cursorLine, cursorCol, scrollLine, editSeq, savedEditSeq,
                    enc, indentSpaces, useSpaces);
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Doc)) return false;
            Doc d = (Doc) o;
            return cursorLine == d.cursorLine && cursorCol == d.cursorCol
                    && scrollLine == d.scrollLine && editSeq == d.editSeq
                    && savedEditSeq == d.savedEditSeq && indentSpaces == d.indentSpaces
                    && useSpaces == d.useSpaces
                    && Objects.equals(name, d.name) && Objects.equals(fullPath, d.fullPath)
                    && Objects.equals(lang, d.lang) && Objects.equals(encoding, d.encoding);
        }

        @Override public int hashCode() {
            return Objects.hash(name, fullPath, lang, cursorLine, cursorCol, scrollLine, editSeq,
                    savedEditSeq, encoding, indentSpaces, useSpaces);
        }
    }

    /** A cross-file search hit displayed in the Search sidebar panel. */
    public static final class SearchHit {
        public final int fileIndex;
        public final String fileName;
        public final int line;       // 0-based
        public final int col;        // 0-based
        public final String preview;

        public SearchHit(int fileIndex, String fileName, int line, int col, String preview) {
            this.fileIndex = fileIndex; this.fileName = fileName;
            this.line = line; this.col = col; this.preview = preview;
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof SearchHit)) return false;
            SearchHit h = (SearchHit) o;
            return fileIndex == h.fileIndex && line == h.line && col == h.col
                    && Objects.equals(fileName, h.fileName) && Objects.equals(preview, h.preview);
        }
        @Override public int hashCode() { return Objects.hash(fileIndex, fileName, line, col, preview); }
    }

    /** A diagnostic entry displayed in the Bottom Drawer PROBLEMS tab. */
    public static final class ProblemItem {
        public final String severity; // "error" or "warning"
        public final String fileName;
        public final int line;        // 0-based
        public final int col;
        public final String message;

        public ProblemItem(String severity, String fileName, int line, int col, String message) {
            this.severity = severity; this.fileName = fileName;
            this.line = line; this.col = col; this.message = message;
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ProblemItem)) return false;
            ProblemItem p = (ProblemItem) o;
            return line == p.line && col == p.col && Objects.equals(severity, p.severity)
                    && Objects.equals(fileName, p.fileName) && Objects.equals(message, p.message);
        }
        @Override public int hashCode() { return Objects.hash(severity, fileName, line, col, message); }
    }

    // --- Core document & tab slice ---
    public final List<Doc> docs;          // unmodifiable, in tab order
    public final int active;              // active tab index (left/primary), -1 when none open
    public final boolean splitOpen;       // side-by-side split pane open
    public final int splitDocIndex;       // doc index shown in right split pane (-1 if none)
    public final int focusedPane;         // 0 = primary/left, 1 = split/right

    // --- Workspace & theme slice ---
    public final boolean darkMode;        // Fluent UI 2 Dark (true) / Light (false)
    public final boolean sidebarVisible;
    public final int sidebarWidth;        // resizable: 180..420 (default 240)
    public final boolean keyboardVisible;
    public final int kbX;                 // -1 = default bottom-center over editor
    public final int kbY;                 // -1 = default bottom-center over editor
    public final boolean readOnly;
    public final boolean selectMode;      // false = Scroll drag mode, true = Text Select drag mode
    public final boolean selecting;       // active drag selection in progress
    public final int activity;            // 0 explorer, 1 search, 2 git, 3 run, 4 extensions
    public final int editorFontSize;      // 12..24 (default 16)
    public final boolean showMinimap;
    public final boolean exitRequested;
    public final int fontLineHeight;      // shared monospace grid (0 until FONT_METRICS measured)
    public final int fontAdvance;

    // --- Explorer workspace, inline rename & context menu ---
    public final String workspaceRoot;           // locked root directory (cannot navigate above)
    public final String workspaceDir;            // current directory inside workspaceRoot
    public final List<WorkspaceItem> workspaceItems; // unmodifiable dir+file list
    public final List<String> workspaceNames;    // unmodifiable display names mirroring Explorer
    public final int renamingFileIndex;          // -1 when not renaming
    public final String renameText;
    public final int contextMenuFileIndex;       // -1 when closed

    // --- Open Folder / Open File Browser modal ---
    public final String fileBrowserMode;         // null, "folder", or "file"
    public final String browserDir;
    public final String browserPathInput;
    public final List<WorkspaceItem> browserItems;

    // --- New File dialog (with file-type selection) ---
    public final boolean newFileVisible;
    public final String newFileName;
    public final String newFileLang;

    // --- Bottom drawer slice ---
    public final String bottomPanel;      // null, "problems", "output", "terminal", "debug"
    public final int panelHeight;         // default 190
    public final boolean panelMaximized;
    public final String panelText;
    public final String terminalCwd;
    public final String terminalInput;
    public final String terminalLog;
    public final int terminalFocusSeq;

    // --- Mutually exclusive overlays slice ---
    public final String openMenu;         // null, or "File"/"Edit"/...
    public final String toast;            // transient status message
    public final boolean gotoLineVisible;
    public final String gotoLineText;
    public final boolean aboutVisible;
    public final boolean commandPaletteOpen;
    public final String commandQuery;
    public final int commandSelectedIndex;
    public final boolean findOpen;
    public final boolean replaceOpen;
    public final String findQuery;
    public final String replaceQuery;
    public final boolean findCaseSensitive;
    public final boolean findWholeWord;
    public final boolean findRegex;
    public final int findMatchCount;
    public final int findMatchIndex;      // 0-based active match, -1 when none
    public final String statusFlyout;     // null, "branch", "indent", "encoding", "language", "readonly", "settings"
    public final boolean intelliSenseOpen;
    public final int intelliSenseSelected;
    public final List<IntelliSenseProvider.Item> intelliSenseItems;

    // --- Git, Search & Diagnostics slice ---
    public final String gitBranch;
    public final List<String> gitBranches;
    public final List<String> gitStatusLines;
    public final int commitCount;
    public final String searchQuery;
    public final boolean searchCaseSensitive;
    public final List<SearchHit> searchResults;
    public final List<ProblemItem> problems;

    private EditorState(Builder b) {
        this.docs = Collections.unmodifiableList(new ArrayList<>(b.docs));
        this.active = b.active;
        this.splitOpen = b.splitOpen;
        this.splitDocIndex = b.splitDocIndex;
        this.focusedPane = b.focusedPane;
        this.darkMode = b.darkMode;
        this.sidebarVisible = b.sidebarVisible;
        this.sidebarWidth = b.sidebarWidth;
        this.keyboardVisible = b.keyboardVisible;
        this.kbX = b.kbX;
        this.kbY = b.kbY;
        this.readOnly = b.readOnly;
        this.selectMode = b.selectMode;
        this.selecting = b.selecting;
        this.activity = b.activity;
        this.editorFontSize = b.editorFontSize;
        this.showMinimap = b.showMinimap;
        this.exitRequested = b.exitRequested;
        this.fontLineHeight = b.fontLineHeight;
        this.fontAdvance = b.fontAdvance;
        this.workspaceRoot = b.workspaceRoot;
        this.workspaceDir = b.workspaceDir;
        this.workspaceItems = Collections.unmodifiableList(new ArrayList<>(b.workspaceItems));
        this.workspaceNames = Collections.unmodifiableList(new ArrayList<>(b.workspaceNames));
        this.renamingFileIndex = b.renamingFileIndex;
        this.renameText = b.renameText;
        this.contextMenuFileIndex = b.contextMenuFileIndex;
        this.fileBrowserMode = b.fileBrowserMode;
        this.browserDir = b.browserDir;
        this.browserPathInput = b.browserPathInput;
        this.browserItems = Collections.unmodifiableList(new ArrayList<>(b.browserItems));
        this.newFileVisible = b.newFileVisible;
        this.newFileName = b.newFileName;
        this.newFileLang = b.newFileLang;
        this.bottomPanel = b.bottomPanel;
        this.panelHeight = b.panelHeight;
        this.panelMaximized = b.panelMaximized;
        this.panelText = b.panelText;
        this.terminalCwd = b.terminalCwd;
        this.terminalInput = b.terminalInput;
        this.terminalLog = b.terminalLog;
        this.terminalFocusSeq = b.terminalFocusSeq;
        this.openMenu = b.openMenu;
        this.toast = b.toast;
        this.gotoLineVisible = b.gotoLineVisible;
        this.gotoLineText = b.gotoLineText;
        this.aboutVisible = b.aboutVisible;
        this.commandPaletteOpen = b.commandPaletteOpen;
        this.commandQuery = b.commandQuery;
        this.commandSelectedIndex = b.commandSelectedIndex;
        this.findOpen = b.findOpen;
        this.replaceOpen = b.replaceOpen;
        this.findQuery = b.findQuery;
        this.replaceQuery = b.replaceQuery;
        this.findCaseSensitive = b.findCaseSensitive;
        this.findWholeWord = b.findWholeWord;
        this.findRegex = b.findRegex;
        this.findMatchCount = b.findMatchCount;
        this.findMatchIndex = b.findMatchIndex;
        this.statusFlyout = b.statusFlyout;
        this.intelliSenseOpen = b.intelliSenseOpen;
        this.intelliSenseSelected = b.intelliSenseSelected;
        this.intelliSenseItems = Collections.unmodifiableList(new ArrayList<>(b.intelliSenseItems));
        this.gitBranch = b.gitBranch;
        this.gitBranches = Collections.unmodifiableList(new ArrayList<>(b.gitBranches));
        this.gitStatusLines = Collections.unmodifiableList(new ArrayList<>(b.gitStatusLines));
        this.commitCount = b.commitCount;
        this.searchQuery = b.searchQuery;
        this.searchCaseSensitive = b.searchCaseSensitive;
        this.searchResults = Collections.unmodifiableList(new ArrayList<>(b.searchResults));
        this.problems = Collections.unmodifiableList(new ArrayList<>(b.problems));
    }

    public static EditorState initial() { return new Builder().build(); }

    /** The active document in the primary pane (or focused pane when split). */
    public Doc activeDoc() {
        int idx = (splitOpen && focusedPane == 1 && splitDocIndex >= 0 && splitDocIndex < docs.size())
                ? splitDocIndex : active;
        return idx >= 0 && idx < docs.size() ? docs.get(idx) : null;
    }

    public Doc primaryDoc() { return active >= 0 && active < docs.size() ? docs.get(active) : null; }
    public Doc splitDoc() { return splitDocIndex >= 0 && splitDocIndex < docs.size() ? docs.get(splitDocIndex) : null; }

    public int dirtyDocCount() {
        int c = 0;
        for (Doc d : docs) if (d.isDirty()) c++;
        return c;
    }

    public int errorCount() {
        int c = 0;
        for (ProblemItem p : problems) if ("error".equals(p.severity)) c++;
        return c;
    }

    public int warningCount() {
        int c = 0;
        for (ProblemItem p : problems) if ("warning".equals(p.severity)) c++;
        return c;
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EditorState)) return false;
        EditorState s = (EditorState) o;
        return active == s.active && splitOpen == s.splitOpen && splitDocIndex == s.splitDocIndex
                && focusedPane == s.focusedPane && darkMode == s.darkMode
                && sidebarVisible == s.sidebarVisible && sidebarWidth == s.sidebarWidth
                && keyboardVisible == s.keyboardVisible && kbX == s.kbX && kbY == s.kbY && readOnly == s.readOnly
                && selectMode == s.selectMode && selecting == s.selecting && activity == s.activity
                && newFileVisible == s.newFileVisible
                && editorFontSize == s.editorFontSize && showMinimap == s.showMinimap
                && exitRequested == s.exitRequested
                && fontLineHeight == s.fontLineHeight && fontAdvance == s.fontAdvance
                && renamingFileIndex == s.renamingFileIndex && contextMenuFileIndex == s.contextMenuFileIndex
                && panelHeight == s.panelHeight && panelMaximized == s.panelMaximized
                && terminalFocusSeq == s.terminalFocusSeq
                && gotoLineVisible == s.gotoLineVisible && aboutVisible == s.aboutVisible
                && commandPaletteOpen == s.commandPaletteOpen && commandSelectedIndex == s.commandSelectedIndex
                && findOpen == s.findOpen && replaceOpen == s.replaceOpen
                && findCaseSensitive == s.findCaseSensitive && findWholeWord == s.findWholeWord
                && findRegex == s.findRegex && findMatchCount == s.findMatchCount && findMatchIndex == s.findMatchIndex
                && intelliSenseOpen == s.intelliSenseOpen && intelliSenseSelected == s.intelliSenseSelected
                && commitCount == s.commitCount && searchCaseSensitive == s.searchCaseSensitive
                && Objects.equals(docs, s.docs) && Objects.equals(workspaceRoot, s.workspaceRoot)
                && Objects.equals(workspaceDir, s.workspaceDir)
                && Objects.equals(newFileName, s.newFileName) && Objects.equals(newFileLang, s.newFileLang)
                && Objects.equals(terminalCwd, s.terminalCwd) && Objects.equals(terminalInput, s.terminalInput)
                && Objects.equals(terminalLog, s.terminalLog)
                && Objects.equals(workspaceItems, s.workspaceItems) && Objects.equals(workspaceNames, s.workspaceNames)
                && Objects.equals(fileBrowserMode, s.fileBrowserMode) && Objects.equals(browserDir, s.browserDir)
                && Objects.equals(browserPathInput, s.browserPathInput) && Objects.equals(browserItems, s.browserItems)
                && Objects.equals(renameText, s.renameText) && Objects.equals(bottomPanel, s.bottomPanel)
                && Objects.equals(panelText, s.panelText) && Objects.equals(openMenu, s.openMenu)
                && Objects.equals(toast, s.toast) && Objects.equals(gotoLineText, s.gotoLineText)
                && Objects.equals(commandQuery, s.commandQuery) && Objects.equals(findQuery, s.findQuery)
                && Objects.equals(replaceQuery, s.replaceQuery) && Objects.equals(statusFlyout, s.statusFlyout)
                && Objects.equals(intelliSenseItems, s.intelliSenseItems)
                && Objects.equals(gitBranch, s.gitBranch) && Objects.equals(gitBranches, s.gitBranches)
                && Objects.equals(gitStatusLines, s.gitStatusLines)
                && Objects.equals(searchQuery, s.searchQuery) && Objects.equals(searchResults, s.searchResults)
                && Objects.equals(problems, s.problems);
    }

    @Override public int hashCode() {
        return Objects.hash(docs, active, splitOpen, splitDocIndex, focusedPane, darkMode,
                sidebarVisible, sidebarWidth, keyboardVisible, kbX, kbY, readOnly, selecting, activity,
                editorFontSize, showMinimap, exitRequested, fontLineHeight, fontAdvance,
                workspaceRoot, workspaceDir, workspaceItems, workspaceNames, renamingFileIndex, renameText,
                contextMenuFileIndex, fileBrowserMode, browserDir, browserPathInput, browserItems,
                selectMode, newFileVisible, newFileName, newFileLang,
                bottomPanel, panelHeight, panelMaximized, panelText, terminalCwd, terminalInput, terminalLog,
                terminalFocusSeq, openMenu, toast,
                gotoLineVisible, gotoLineText, aboutVisible, commandPaletteOpen, commandQuery,
                commandSelectedIndex, findOpen, replaceOpen, findQuery, replaceQuery,
                findCaseSensitive, findWholeWord, findRegex, findMatchCount, findMatchIndex,
                statusFlyout, intelliSenseOpen, intelliSenseSelected, intelliSenseItems,
                gitBranch, gitBranches, gitStatusLines, commitCount, searchQuery, searchCaseSensitive,
                searchResults, problems);
    }

    Builder toBuilder() {
        Builder b = new Builder();
        b.docs = new ArrayList<>(docs);
        b.active = active;
        b.splitOpen = splitOpen;
        b.splitDocIndex = splitDocIndex;
        b.focusedPane = focusedPane;
        b.darkMode = darkMode;
        b.sidebarVisible = sidebarVisible;
        b.sidebarWidth = sidebarWidth;
        b.keyboardVisible = keyboardVisible;
        b.kbX = kbX;
        b.kbY = kbY;
        b.readOnly = readOnly;
        b.selectMode = selectMode;
        b.selecting = selecting;
        b.activity = activity;
        b.editorFontSize = editorFontSize;
        b.showMinimap = showMinimap;
        b.exitRequested = exitRequested;
        b.fontLineHeight = fontLineHeight;
        b.fontAdvance = fontAdvance;
        b.workspaceRoot = workspaceRoot;
        b.workspaceDir = workspaceDir;
        b.workspaceItems = new ArrayList<>(workspaceItems);
        b.workspaceNames = new ArrayList<>(workspaceNames);
        b.renamingFileIndex = renamingFileIndex;
        b.renameText = renameText;
        b.contextMenuFileIndex = contextMenuFileIndex;
        b.fileBrowserMode = fileBrowserMode;
        b.browserDir = browserDir;
        b.browserPathInput = browserPathInput;
        b.browserItems = new ArrayList<>(browserItems);
        b.newFileVisible = newFileVisible;
        b.newFileName = newFileName;
        b.newFileLang = newFileLang;
        b.bottomPanel = bottomPanel;
        b.panelHeight = panelHeight;
        b.panelMaximized = panelMaximized;
        b.panelText = panelText;
        b.terminalCwd = terminalCwd;
        b.terminalInput = terminalInput;
        b.terminalLog = terminalLog;
        b.terminalFocusSeq = terminalFocusSeq;
        b.openMenu = openMenu;
        b.toast = toast;
        b.gotoLineVisible = gotoLineVisible;
        b.gotoLineText = gotoLineText;
        b.aboutVisible = aboutVisible;
        b.commandPaletteOpen = commandPaletteOpen;
        b.commandQuery = commandQuery;
        b.commandSelectedIndex = commandSelectedIndex;
        b.findOpen = findOpen;
        b.replaceOpen = replaceOpen;
        b.findQuery = findQuery;
        b.replaceQuery = replaceQuery;
        b.findCaseSensitive = findCaseSensitive;
        b.findWholeWord = findWholeWord;
        b.findRegex = findRegex;
        b.findMatchCount = findMatchCount;
        b.findMatchIndex = findMatchIndex;
        b.statusFlyout = statusFlyout;
        b.intelliSenseOpen = intelliSenseOpen;
        b.intelliSenseSelected = intelliSenseSelected;
        b.intelliSenseItems = new ArrayList<>(intelliSenseItems);
        b.gitBranch = gitBranch;
        b.gitBranches = new ArrayList<>(gitBranches);
        b.gitStatusLines = new ArrayList<>(gitStatusLines);
        b.commitCount = commitCount;
        b.searchQuery = searchQuery;
        b.searchCaseSensitive = searchCaseSensitive;
        b.searchResults = new ArrayList<>(searchResults);
        b.problems = new ArrayList<>(problems);
        return b;
    }

    static final class Builder {
        List<Doc> docs = new ArrayList<>();
        int active = -1;
        boolean splitOpen = false;
        int splitDocIndex = -1;
        int focusedPane = 0;
        boolean darkMode = true;
        boolean sidebarVisible = true;
        int sidebarWidth = 270;
        boolean keyboardVisible = false;
        int kbX = -1;
        int kbY = -1;
        boolean readOnly = false;
        boolean selectMode = false;
        boolean selecting = false;
        int activity = 0;
        int editorFontSize = 18;
        boolean showMinimap = true;
        boolean exitRequested = false;
        int fontLineHeight = 0;
        int fontAdvance = 0;
        String workspaceRoot = "";
        String workspaceDir = "";
        List<WorkspaceItem> workspaceItems = new ArrayList<>();
        List<String> workspaceNames = new ArrayList<>();
        int renamingFileIndex = -1;
        String renameText = "";
        int contextMenuFileIndex = -1;
        String fileBrowserMode = null;
        String browserDir = "";
        String browserPathInput = "";
        List<WorkspaceItem> browserItems = new ArrayList<>();
        boolean newFileVisible = false;
        String newFileName = "NewFile.java";
        String newFileLang = "Java";
        String bottomPanel = null;
        int panelHeight = 220;
        boolean panelMaximized = false;
        String panelText = "";
        String terminalCwd = "";
        String terminalInput = "";
        String terminalLog = "";
        int terminalFocusSeq = 0;
        String openMenu = null;
        String toast = null;
        boolean gotoLineVisible = false;
        String gotoLineText = "";
        boolean aboutVisible = false;
        boolean commandPaletteOpen = false;
        String commandQuery = "";
        int commandSelectedIndex = 0;
        boolean findOpen = false;
        boolean replaceOpen = false;
        String findQuery = "";
        String replaceQuery = "";
        boolean findCaseSensitive = false;
        boolean findWholeWord = false;
        boolean findRegex = false;
        int findMatchCount = 0;
        int findMatchIndex = -1;
        String statusFlyout = null;
        boolean intelliSenseOpen = false;
        int intelliSenseSelected = 0;
        List<IntelliSenseProvider.Item> intelliSenseItems = new ArrayList<>();
        String gitBranch = "main";
        List<String> gitBranches = new ArrayList<>(java.util.Arrays.asList("main", "develop", "feat/fluent-ui"));
        List<String> gitStatusLines = new ArrayList<>();
        int commitCount = 0;
        String searchQuery = "";
        boolean searchCaseSensitive = false;
        List<SearchHit> searchResults = new ArrayList<>();
        List<ProblemItem> problems = new ArrayList<>();

        Builder() {}
        EditorState build() { return new EditorState(this); }
    }
}
