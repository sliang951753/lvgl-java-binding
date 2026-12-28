package io.lvjb.demo.explorer;

import io.lvjb.demo.explorer.FileOps.FileEntry;
import io.lvjb.demo.explorer.FileOps.FolderStats;
import io.lvjb.demo.explorer.FileOps.ListResult;
import io.lvjb.demo.explorer.FileOps.SortBy;
import io.lvjb.ui.State;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Pure reactive state for {@code Win11ExplorerApp}:
 * multi-tab navigation stacks, touch-friendly selection, Copy/Cut/Paste
 * clipboard, Move-to target picker, Details/Tiles view mode, and declarative
 * modal dialogs.
 */
public final class ExplorerState {

    public enum ViewMode { DETAILS, TILES }
    public enum ClipboardMode { NONE, COPY, CUT }

    public static final class ExplorerTab {
        public final int id;
        public final Path currentDir;
        public final List<Path> backStack;
        public final List<Path> forwardStack;
        public final List<FileEntry> entries;
        public final int totalEntries;
        public final Path selectedPath;
        public final String error;
        public final boolean loading;

        public ExplorerTab(int id, Path currentDir, List<Path> backStack, List<Path> forwardStack,
                           List<FileEntry> entries, int totalEntries, Path selectedPath, String error) {
            this(id, currentDir, backStack, forwardStack, entries, totalEntries, selectedPath, error, false);
        }

        public ExplorerTab(int id, Path currentDir, List<Path> backStack, List<Path> forwardStack,
                           List<FileEntry> entries, int totalEntries, Path selectedPath, String error,
                           boolean loading) {
            this.id = id;
            this.currentDir = currentDir;
            this.backStack = backStack;
            this.forwardStack = forwardStack;
            this.entries = entries;
            this.totalEntries = totalEntries;
            this.selectedPath = selectedPath;
            this.error = error;
            this.loading = loading;
        }

        public String title() {
            return FileOps.segmentLabel(currentDir);
        }

        public FileEntry selectedEntry() {
            if (selectedPath == null) return null;
            for (FileEntry e : entries) {
                if (e.path.equals(selectedPath)) return e;
            }
            return null;
        }
    }

    public static final class ModalDialog {
        public enum Kind { ACTION_SHEET, PROPERTIES, NEW_FOLDER, RENAME, MOVE_TO, CONFIRM_DELETE }

        public final Kind kind;
        public final FileEntry target;
        public final FolderStats folderStats;

        private ModalDialog(Kind kind, FileEntry target, FolderStats folderStats) {
            this.kind = kind;
            this.target = target;
            this.folderStats = folderStats;
        }

        public static ModalDialog actionSheet(FileEntry e)               { return new ModalDialog(Kind.ACTION_SHEET, e, null); }
        public static ModalDialog properties(FileEntry e, FolderStats s) { return new ModalDialog(Kind.PROPERTIES, e, s); }
        public static ModalDialog newFolder()                            { return new ModalDialog(Kind.NEW_FOLDER, null, null); }
        public static ModalDialog rename(FileEntry e)                    { return new ModalDialog(Kind.RENAME, e, null); }
        public static ModalDialog moveTo(FileEntry e)                    { return new ModalDialog(Kind.MOVE_TO, e, null); }
        public static ModalDialog confirmDelete(FileEntry e)             { return new ModalDialog(Kind.CONFIRM_DELETE, e, null); }
    }

    private static final int INITIAL_VIEWPORT_HYDRATE = 32;
    private static final int LAZY_PAGE_SIZE = 48;

    private final AtomicInteger nextTabId = new AtomicInteger(1);
    private final FileRepository repo = new FileRepository.Nio();
    private final Map<Integer, Long> tabLoadGen = new HashMap<>();
    private final Set<Long> inFlightPages = new HashSet<>();
    private long loadGenSeq = 0L;
    private Consumer<Runnable> uiDispatcher;
    private ExecutorService ioExecutor;

    public final Map<String, Path> quickAccess;
    public final List<Path> drives;

    public final State<List<ExplorerTab>> tabs;
    public final State<Integer> activeTabId;

    // Compact (small-screen) Edge-style vertical tabs: a narrow icon rail is
    // always shown; expanding slides out a named-tab panel that OVERLAYS the
    // content (animated). false = collapsed rail, true = expanded overlay.
    // Desktop ignores this (horizontal tab strip is used instead).
    public final State<Boolean> tabRailExpanded = State.of(false);

    public final State<Boolean> darkMode = State.of(false);
    public final State<ViewMode> viewMode = State.of(ViewMode.DETAILS);
    public final State<SortBy> sortBy = State.of(SortBy.NAME);
    public final State<Boolean> sortAsc = State.of(true);

    // Clipboard state (Copy / Cut / Paste across tabs & directories)
    public final State<ClipboardMode> clipboardMode = State.of(ClipboardMode.NONE);
    public final State<Path> clipboardPath = State.of(null);

    // Declarative modal dialog & form scratch state + Fluent Touch Keyboard
    public final State<ModalDialog> activeDialog = State.of(null);
    public final State<String> dialogDraftName = State.of("New Folder");
    public final State<Boolean> keyboardOpen = State.of(false);
    public final State<Boolean> kbShift = State.of(false);
    public final State<Boolean> kbNumbers = State.of(false);
    public final State<String> statusMessage = State.of("Ready • Tap item to select, tap again to open folder");

    public ExplorerState(Path initialDir) {
        Path start = initialDir.toAbsolutePath().normalize();
        this.quickAccess = FileOps.detectQuickAccess(start);
        this.drives = FileOps.listDrives();
        ExplorerTab first = buildTab(nextTabId.getAndIncrement(), start,
                Collections.emptyList(), Collections.emptyList(), null);
        this.tabs = State.of(Collections.singletonList(first));
        this.activeTabId = State.of(first.id);
    }

    /**
     * Enable non-blocking background directory loading marshaled back onto the
     * UI thread via {@code uiDispatcher} (typically {@code pump::post}).
     */
    public void enableAsync(Consumer<Runnable> uiDispatcher) {
        this.uiDispatcher = Objects.requireNonNull(uiDispatcher, "uiDispatcher");
        if (this.ioExecutor == null) {
            AtomicInteger tid = new AtomicInteger(1);
            this.ioExecutor = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "lvjb-explorer-io-" + tid.getAndIncrement());
                t.setDaemon(true);
                return t;
            });
        }
    }

    /** Stop the background I/O pool on application exit. */
    public void shutdownAsync() {
        if (ioExecutor != null) {
            ioExecutor.shutdownNow();
            ioExecutor = null;
        }
        uiDispatcher = null;
    }

    public ExplorerTab activeTab() {
        int id = activeTabId.get();
        List<ExplorerTab> list = tabs.get();
        for (ExplorerTab t : list) if (t.id == id) return t;
        return list.get(0);
    }

    private ExplorerTab peekActiveTab() {
        int id = activeTabId.peek();
        List<ExplorerTab> list = tabs.peek();
        for (ExplorerTab t : list) if (t.id == id) return t;
        return list.get(0);
    }

    // --- Tab operations ---

    public int openNewTab(Path dir) {
        Path target = (dir != null && Files.isDirectory(dir)) ? dir.toAbsolutePath().normalize()
                : peekActiveTab().currentDir;
        ExplorerTab created = loadTab(nextTabId.getAndIncrement(), target,
                Collections.emptyList(), Collections.emptyList(), null);
        List<ExplorerTab> next = new ArrayList<>(tabs.peek());
        next.add(created);
        tabs.set(next);
        activeTabId.set(created.id);
        statusMessage.set(created.loading ? "Loading " + created.title() + "..." : "Opened new tab: " + created.title());
        return created.id;
    }

    public void switchTab(int tabId) {
        activeTabId.set(tabId);
    }

    public void closeTab(int tabId) {
        List<ExplorerTab> cur = tabs.peek();
        if (cur.size() <= 1) return; // always keep at least one tab
        List<ExplorerTab> next = new ArrayList<>();
        int removedIdx = 0;
        for (int i = 0; i < cur.size(); i++) {
            if (cur.get(i).id == tabId) removedIdx = i;
            else next.add(cur.get(i));
        }
        tabs.set(next);
        if (activeTabId.peek() == tabId) {
            int fallback = Math.min(removedIdx, next.size() - 1);
            activeTabId.set(next.get(fallback).id);
        }
    }

    // --- Navigation ---

    public void navigate(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;
        Path norm = dir.toAbsolutePath().normalize();
        ExplorerTab cur = peekActiveTab();
        if (norm.equals(cur.currentDir)) {
            refresh();
            return;
        }
        List<Path> back = new ArrayList<>(cur.backStack);
        back.add(cur.currentDir);
        ExplorerTab nextTab = loadTab(cur.id, norm, back, Collections.emptyList(), null);
        replaceTab(nextTab);
        statusMessage.set(nextTab.loading
                ? "Loading " + FileOps.segmentLabel(norm) + "..."
                : "Opened " + FileOps.segmentLabel(norm));
    }

    public void goBack() {
        ExplorerTab cur = peekActiveTab();
        if (cur.backStack.isEmpty()) return;
        List<Path> back = new ArrayList<>(cur.backStack);
        Path prev = back.remove(back.size() - 1);
        List<Path> fwd = new ArrayList<>(cur.forwardStack);
        fwd.add(cur.currentDir);
        replaceTab(loadTab(cur.id, prev, back, fwd, null));
    }

    public void goForward() {
        ExplorerTab cur = peekActiveTab();
        if (cur.forwardStack.isEmpty()) return;
        List<Path> fwd = new ArrayList<>(cur.forwardStack);
        Path next = fwd.remove(fwd.size() - 1);
        List<Path> back = new ArrayList<>(cur.backStack);
        back.add(cur.currentDir);
        replaceTab(loadTab(cur.id, next, back, fwd, null));
    }

    public void goUp() {
        ExplorerTab cur = peekActiveTab();
        Path parent = cur.currentDir.getParent();
        if (parent != null) navigate(parent);
    }

    public void refresh() {
        ExplorerTab cur = peekActiveTab();
        replaceTab(loadTab(cur.id, cur.currentDir, cur.backStack, cur.forwardStack, cur.selectedPath));
    }

    public void refreshAllTabs() {
        refreshAllTabs(null);
    }

    private void refreshAllTabs(Path selectInActive) {
        int activeId = activeTabId.peek();
        List<ExplorerTab> next = new ArrayList<>();
        for (ExplorerTab t : tabs.peek()) {
            Path sel = (t.id == activeId && selectInActive != null) ? selectInActive : t.selectedPath;
            next.add(loadTab(t.id, t.currentDir, t.backStack, t.forwardStack, sel));
        }
        tabs.set(next);
    }

    // --- Touch-friendly selection & open ---

    /**
     * Touch-friendly interaction (no right-click or double-click required):
     * first tap selects the item; tapping an already-selected folder opens it.
     */
    public void tapEntry(FileEntry entry) {
        FileEntry resolved = entry.metadataLoaded ? entry : FileOps.inspect(entry.path);
        ExplorerTab cur = peekActiveTab();
        if (resolved.path.equals(cur.selectedPath)) {
            if (resolved.isDirectory) {
                navigate(resolved.path);
            } else {
                openProperties();
            }
            return;
        }
        replaceTab(new ExplorerTab(cur.id, cur.currentDir, cur.backStack, cur.forwardStack,
                cur.entries, cur.totalEntries, resolved.path, cur.error, cur.loading));
        statusMessage.set("Selected " + resolved.name + " (" + (resolved.isDirectory ? "Folder" : FileOps.formatSize(resolved.size)) + ")");
    }

    public void clearSelection() {
        ExplorerTab cur = peekActiveTab();
        if (cur.selectedPath == null) return;
        replaceTab(new ExplorerTab(cur.id, cur.currentDir, cur.backStack, cur.forwardStack,
                cur.entries, cur.totalEntries, null, cur.error));
        statusMessage.set("Selection cleared");
    }

    public void clearClipboard() {
        clipboardMode.set(ClipboardMode.NONE);
        clipboardPath.set(null);
        statusMessage.set("Clipboard cleared");
    }

    public void openActionSheet(FileEntry entry) {
        if (entry == null) return;
        selectPathInActiveTab(entry.path);
        activeDialog.set(ModalDialog.actionSheet(entry));
    }

    public void openFolderProperties() {
        FileEntry target = FileOps.inspect(peekActiveTab().currentDir);
        FolderStats stats = FileOps.computeFolderStats(target.path);
        activeDialog.set(ModalDialog.properties(target, stats));
    }

    public void openSelected() {
        FileEntry sel = peekActiveTab().selectedEntry();
        if (sel == null) return;
        if (sel.isDirectory) navigate(sel.path);
        else openProperties();
    }

    public void toggleSort(SortBy col) {
        if (sortBy.peek() == col) {
            sortAsc.set(!sortAsc.peek());
        } else {
            sortBy.set(col);
            sortAsc.set(true);
        }
        refreshAllTabs();
    }

    // --- File operations (Copy / Cut / Paste / Move / New Folder / Rename / Delete) ---

    public void copySelected() {
        FileEntry sel = peekActiveTab().selectedEntry();
        if (sel == null) return;
        clipboardMode.set(ClipboardMode.COPY);
        clipboardPath.set(sel.path);
        statusMessage.set("Copied '" + sel.name + "' — navigate to any folder or tab and tap Paste");
    }

    public void cutSelected() {
        FileEntry sel = peekActiveTab().selectedEntry();
        if (sel == null) return;
        clipboardMode.set(ClipboardMode.CUT);
        clipboardPath.set(sel.path);
        statusMessage.set("Cut '" + sel.name + "' — navigate to destination and tap Paste");
    }

    public void pasteHere() {
        ClipboardMode mode = clipboardMode.peek();
        Path src = clipboardPath.peek();
        if (mode == ClipboardMode.NONE || src == null || !Files.exists(src)) {
            statusMessage.set("Clipboard is empty");
            return;
        }
        Path destDir = peekActiveTab().currentDir;
        try {
            Path result;
            if (mode == ClipboardMode.COPY) {
                result = FileOps.copyTo(src, destDir);
                statusMessage.set("Copied to '" + result.getFileName() + "'");
            } else {
                result = FileOps.moveTo(src, destDir);
                clipboardMode.set(ClipboardMode.NONE);
                clipboardPath.set(null);
                statusMessage.set("Moved '" + result.getFileName() + "' here");
            }
            refreshAllTabs();
            selectPathInActiveTab(result);
        } catch (IOException ex) {
            statusMessage.set("Paste failed: " + ex.getMessage());
        }
    }

    public void moveSelectedTo(Path destDir) {
        ModalDialog dlg = activeDialog.peek();
        FileEntry sel = (dlg != null && dlg.target != null) ? dlg.target : peekActiveTab().selectedEntry();
        if (sel == null || destDir == null) return;
        try {
            Path moved = FileOps.moveTo(sel.path, destDir);
            activeDialog.set(null);
            statusMessage.set("Moved '" + sel.name + "' -> " + FileOps.segmentLabel(destDir));
            if (sel.path.equals(clipboardPath.peek())) {
                clipboardMode.set(ClipboardMode.NONE);
                clipboardPath.set(null);
            }
            refreshAllTabs();
            if (destDir.equals(peekActiveTab().currentDir)) selectPathInActiveTab(moved);
        } catch (IOException ex) {
            statusMessage.set("Move failed: " + ex.getMessage());
            activeDialog.set(null);
        }
    }

    public void appendDraftChar(String ch) {
        String cur = dialogDraftName.peek();
        if (cur.length() < 64) dialogDraftName.set(cur + ch);
        if (kbShift.peek()) kbShift.set(false);
    }

    public void backspaceDraft() {
        String cur = dialogDraftName.peek();
        if (!cur.isEmpty()) dialogDraftName.set(cur.substring(0, cur.length() - 1));
    }

    public void clearDraft() {
        dialogDraftName.set("");
    }

    public void setDraftName(String name) {
        dialogDraftName.set(name == null ? "" : name);
    }

    public void toggleDarkMode() {
        darkMode.set(!darkMode.peek());
    }

    public void setTabRailExpanded(boolean expanded) {
        tabRailExpanded.set(expanded);
    }

    public void switchTabAndCollapse(int id) {
        switchTab(id);
        tabRailExpanded.set(false);
    }

    public void openNewTabAndCollapse(Path dir) {
        openNewTab(dir);
        tabRailExpanded.set(false);
    }

    public void setViewMode(ViewMode mode) {
        viewMode.set(mode);
    }

    public void openKeyboard() {
        keyboardOpen.set(true);
    }

    public void closeKeyboard() {
        keyboardOpen.set(false);
    }

    public void toggleKbShift() {
        kbShift.set(!kbShift.peek());
    }

    public void toggleKbNumbers() {
        kbNumbers.set(!kbNumbers.peek());
    }

    public void openNewFolderDialog() {
        dialogDraftName.set("New Folder");
        keyboardOpen.set(true);
        activeDialog.set(ModalDialog.newFolder());
    }

    public void confirmNewFolder() {
        try {
            Path created = repo.createFolder(peekActiveTab().currentDir, dialogDraftName.peek());
            keyboardOpen.set(false);
            activeDialog.set(null);
            refreshAllTabs(created);
            statusMessage.set("Created folder '" + created.getFileName() + "'");
        } catch (IOException ex) {
            statusMessage.set("Create folder failed: " + ex.getMessage());
            keyboardOpen.set(false);
            activeDialog.set(null);
        }
    }

    public void openRenameDialog() {
        FileEntry sel = peekActiveTab().selectedEntry();
        if (sel == null) return;
        dialogDraftName.set(sel.name);
        keyboardOpen.set(true);
        activeDialog.set(ModalDialog.rename(sel));
    }

    public void confirmRename() {
        ModalDialog dlg = activeDialog.peek();
        if (dlg == null || dlg.target == null) return;
        try {
            Path renamed = repo.rename(dlg.target.path, dialogDraftName.peek());
            keyboardOpen.set(false);
            activeDialog.set(null);
            refreshAllTabs(renamed);
            statusMessage.set("Renamed to '" + renamed.getFileName() + "'");
        } catch (IOException ex) {
            statusMessage.set("Rename failed: " + ex.getMessage());
            keyboardOpen.set(false);
            activeDialog.set(null);
        }
    }

    public void openMoveToDialog() {
        FileEntry sel = peekActiveTab().selectedEntry();
        if (sel == null) return;
        activeDialog.set(ModalDialog.moveTo(sel));
    }

    public void openDeleteDialog() {
        FileEntry sel = peekActiveTab().selectedEntry();
        if (sel == null) return;
        activeDialog.set(ModalDialog.confirmDelete(sel));
    }

    public void confirmDelete() {
        ModalDialog dlg = activeDialog.peek();
        if (dlg == null || dlg.target == null) return;
        try {
            FileOps.deleteRecursive(dlg.target.path);
            if (dlg.target.path.equals(clipboardPath.peek())) {
                clipboardMode.set(ClipboardMode.NONE);
                clipboardPath.set(null);
            }
            activeDialog.set(null);
            refreshAllTabs();
            statusMessage.set("Deleted '" + dlg.target.name + "'");
        } catch (IOException ex) {
            statusMessage.set("Delete failed: " + ex.getMessage());
            activeDialog.set(null);
        }
    }

    public void openProperties() {
        FileEntry sel = peekActiveTab().selectedEntry();
        FileEntry target = sel != null ? sel : FileOps.inspect(peekActiveTab().currentDir);
        FolderStats stats = target.isDirectory ? FileOps.computeFolderStats(target.path) : null;
        activeDialog.set(ModalDialog.properties(target, stats));
    }

    public void dismissDialog() {
        keyboardOpen.set(false);
        activeDialog.set(null);
    }

    // --- Internal helpers ---

    /**
     * Scroll-triggered lazy metadata hydration: when {@code LazyList} renders an
     * unhydrated placeholder at {@code index}, hydrate its enclosing page of
     * {@value #LAZY_PAGE_SIZE} entries asynchronously (or synchronously if async
     * is not enabled) and patch only that slice back into the tab.
     */
    public void ensureRangeLoaded(int tabId, int index) {
        ExplorerTab cur = findTab(tabId);
        if (cur == null || cur.loading || index < 0 || index >= cur.entries.size()) return;
        if (cur.entries.get(index).metadataLoaded) return;

        int pageIdx = index / LAZY_PAGE_SIZE;
        int start = pageIdx * LAZY_PAGE_SIZE;
        int end = Math.min(cur.entries.size(), start + LAZY_PAGE_SIZE);

        long gen = tabLoadGen.getOrDefault(tabId, 0L);
        long pageKey = (gen << 20) | (pageIdx & 0xFFFFFL);
        if (!inFlightPages.add(pageKey)) return;

        List<Path> toInspect = new ArrayList<>(end - start);
        for (int i = start; i < end; i++) {
            FileEntry e = cur.entries.get(i);
            toInspect.add(e.metadataLoaded ? null : e.path);
        }
        Path dir = cur.currentDir;

        if (uiDispatcher == null || ioExecutor == null) {
            List<FileEntry> hydrated = new ArrayList<>(toInspect.size());
            for (Path p : toInspect) hydrated.add(p == null ? null : FileOps.inspectFast(p));
            applyHydratedPage(tabId, gen, pageKey, dir, start, hydrated);
            return;
        }

        final Consumer<Runnable> dispatch = uiDispatcher;
        ioExecutor.submit(() -> {
            List<FileEntry> hydrated = new ArrayList<>(toInspect.size());
            for (Path p : toInspect) hydrated.add(p == null ? null : FileOps.inspectFast(p));
            dispatch.accept(() -> applyHydratedPage(tabId, gen, pageKey, dir, start, hydrated));
        });
    }

    private void applyHydratedPage(int tabId, long gen, long pageKey, Path dir,
                                   int start, List<FileEntry> hydrated) {
        inFlightPages.remove(pageKey);
        if (tabLoadGen.getOrDefault(tabId, 0L) != gen) return;
        ExplorerTab cur = findTab(tabId);
        if (cur == null || !cur.currentDir.equals(dir)) return;

        List<FileEntry> updated = new ArrayList<>(cur.entries);
        boolean changed = false;
        for (int i = 0; i < hydrated.size(); i++) {
            int idx = start + i;
            FileEntry h = hydrated.get(i);
            if (h != null && idx < updated.size() && !updated.get(idx).metadataLoaded) {
                updated.set(idx, h);
                changed = true;
            }
        }
        if (changed) {
            replaceTab(new ExplorerTab(cur.id, cur.currentDir, cur.backStack, cur.forwardStack,
                    updated, cur.totalEntries, cur.selectedPath, cur.error, false));
        }
    }

    private ExplorerTab findTab(int tabId) {
        for (ExplorerTab t : tabs.peek()) {
            if (t.id == tabId) return t;
        }
        return null;
    }

    private ExplorerTab loadTab(int id, Path dir, List<Path> back, List<Path> fwd, Path keepSelection) {
        final long gen = ++loadGenSeq;
        tabLoadGen.put(id, gen);
        final SortBy sort = sortBy.peek();
        final boolean asc = sortAsc.peek();

        // Default NAME sort: instant viewport-first lazy loading (zero spinner!).
        // Reads filenames in one sweep, hydrates only the first viewport slice,
        // and hydrates further pages on demand as the user scrolls.
        if (sort == SortBy.NAME) {
            ListResult res = FileOps.listLazyByName(dir, asc, INITIAL_VIEWPORT_HYDRATE);
            Path validSel = resolveSelection(res.entries, keepSelection);
            return new ExplorerTab(id, dir, back, fwd, res.entries, res.totalCount, validSel, res.error, false);
        }

        // SIZE / MODIFIED sort require reading metadata globally -> run off UI thread when async is enabled.
        if (uiDispatcher == null || ioExecutor == null) {
            return buildTab(id, dir, back, fwd, keepSelection);
        }
        final Consumer<Runnable> dispatch = uiDispatcher;
        ioExecutor.submit(() -> {
            ListResult res = repo.listDirectory(dir, sort, asc);
            dispatch.accept(() -> finishTabLoad(id, gen, dir, res, keepSelection));
        });
        return new ExplorerTab(id, dir, back, fwd, Collections.emptyList(), 0, null, null, true);
    }

    private static Path resolveSelection(List<FileEntry> entries, Path keepSelection) {
        if (keepSelection == null) return null;
        for (FileEntry e : entries) {
            if (e.path.equals(keepSelection)) return keepSelection;
        }
        return null;
    }

    private void finishTabLoad(int id, long gen, Path dir, ListResult res, Path keepSelection) {
        Long expected = tabLoadGen.get(id);
        if (expected == null || expected != gen) return; // superseded by newer navigation
        List<ExplorerTab> curList = tabs.peek();
        ExplorerTab cur = null;
        for (ExplorerTab t : curList) {
            if (t.id == id) { cur = t; break; }
        }
        if (cur == null || !cur.currentDir.equals(dir)) return;
        Path wantSel = keepSelection != null ? keepSelection : cur.selectedPath;
        Path validSel = null;
        if (wantSel != null) {
            for (FileEntry e : res.entries) {
                if (e.path.equals(wantSel)) { validSel = wantSel; break; }
            }
        }
        ExplorerTab loaded = new ExplorerTab(cur.id, cur.currentDir, cur.backStack, cur.forwardStack,
                res.entries, res.totalCount, validSel, res.error, false);
        replaceTab(loaded);
        if (id == activeTabId.peek()) {
            statusMessage.set("Opened " + loaded.title() + " (" + res.totalCount + " items)");
        }
    }

    private ExplorerTab buildTab(int id, Path dir, List<Path> back, List<Path> fwd, Path keepSelection) {
        ListResult res = repo.listDirectory(dir, sortBy.peek(), sortAsc.peek());
        Path validSel = null;
        if (keepSelection != null) {
            for (FileEntry e : res.entries) {
                if (e.path.equals(keepSelection)) { validSel = keepSelection; break; }
            }
        }
        return new ExplorerTab(id, dir, back, fwd, res.entries, res.totalCount, validSel, res.error, false);
    }

    private void replaceTab(ExplorerTab updated) {
        List<ExplorerTab> next = new ArrayList<>();
        for (ExplorerTab t : tabs.peek()) next.add(t.id == updated.id ? updated : t);
        tabs.set(next);
    }

    private void selectPathInActiveTab(Path p) {
        ExplorerTab cur = peekActiveTab();
        replaceTab(new ExplorerTab(cur.id, cur.currentDir, cur.backStack, cur.forwardStack,
                cur.entries, cur.totalEntries, p, cur.error));
    }
}
