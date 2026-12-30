package io.lvjb.demo;

import io.lvjb.demo.explorer.ExplorerChrome;
import io.lvjb.demo.explorer.ExplorerDialogs;
import io.lvjb.demo.explorer.ExplorerIcons;
import io.lvjb.demo.explorer.ExplorerKeyboard;
import io.lvjb.demo.explorer.ExplorerState;
import io.lvjb.demo.explorer.ExplorerState.ExplorerTab;
import io.lvjb.demo.explorer.ExplorerState.ModalDialog;
import io.lvjb.demo.explorer.ExplorerState.ViewMode;
import io.lvjb.demo.explorer.ExplorerTheme;
import io.lvjb.demo.explorer.FileOps;
import io.lvjb.demo.explorer.FileOps.FileEntry;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import java.util.Objects;
import io.lvjb.demo.explorer.FileViews;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Scaffold;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static io.lvjb.demo.explorer.ExplorerTheme.*;

/**
 * Multi-platform, touch-friendly Windows 11 File Explorer built with
 * {@code io.lvjb.ui} (Fluent Design 2 Light/Dark, TTF fonts, vector &amp; symbol
 * icons, multi-tab browsing, real {@code java.nio.file} Copy/Cut/Paste/Move/Rename/Delete,
 * and Properties modal dialog).
 *
 * <p>Touch-first design (zero right-click context menus):
 * <ul>
 *   <li>Single tap selects an item; tapping a selected folder opens it (or tap "Open").</li>
 *   <li>All file actions live in the touch-sized Command Bar (+ New, Cut, Copy, Paste, Move to, Rename, Delete, Properties).</li>
 *   <li>"Move to" opens a one-tap destination picker listing other open tabs, subfolders, parent, and Quick Access.</li>
 * </ul>
 *
 * <p>Run interactively on Windows:
 * <pre>{@code
 * java -Djava.library.path=bin -cp "bin/lvjb.jar;build/demo-classes" io.lvjb.demo.Win11ExplorerApp
 * }</pre>
 */
public final class Win11ExplorerApp {

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1280);
        int vh = Integer.getInteger("lvjb.demo.height", 720);

        Path sandboxDir = null;
        Path initialDir;
        if (selftest) {
            sandboxDir = Files.createTempDirectory("lvjb-explorer-selftest-");
            seedSandbox(sandboxDir);
            initialDir = sandboxDir;
        } else {
            String custom = System.getProperty("lvjb.explorer.dir", "");
            initialDir = custom.isEmpty() ? Paths.get("").toAbsolutePath() : Paths.get(custom);
        }

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "File Explorer");

        try {
            // Register cross-platform TTF fonts (Segoe UI / Lato / DejaVu + NotoSansSC fallback)
            ExplorerTheme.initFonts();

            ExplorerState state = new ExplorerState(initialDir);
            StateStore store = new StateStore();
            EventDispatcher dispatcher = new EventDispatcher();
            final io.lvjb.ui.Host[] hostRef = new io.lvjb.ui.Host[1];

            try (HostPump pump = new HostPump(store, dispatcher, () -> {
                boolean dark = state.darkMode.get();
                Theme theme = dark ? DARK : LIGHT;
                int accent = theme.accent;
                ExplorerTheme.apply(store, dark);

                int liveW = hostRef[0] != null ? hostRef[0].viewportWidth().get() : 0;
                int liveH = hostRef[0] != null ? hostRef[0].viewportHeight().get() : 0;
                int curW = liveW > 0 ? liveW : vw;
                int curH = liveH > 0 ? liveH : vh;

                ExplorerTab tab = state.activeTab();
                ModalDialog dlg = state.activeDialog.get();
                // Small-screen (embedded) layout: collapse the sidebar and
                // compact the chrome below 600x380. Larger viewports keep
                // the exact desktop layout (compact == false).
                boolean compact = curW < 600 || curH < 380;

                return ThemeScope.provide(theme, () -> {
                    El workspace = compact
                            ? El.stack().key("exp-workspace")
                                    .style(PLAIN_SLOT)
                                    .fillMaxWidth().flexGrow(1)
                                    .scrollable(false).scrollbarMode(0)
                                    .children(
                                            // base layer: icon rail + content (full width)
                                            El.row(0).key("exp-base").style(PLAIN_SLOT)
                                                    .fillMaxSize()
                                                    .scrollable(false).scrollbarMode(0)
                                                    .children(
                                                            ExplorerChrome.tabRail(state, accent),
                                                            FileViews.mainPane(state, tab, accent, true)),
                                            // Edge-style expanded tab panel overlays the content
                                            ExplorerChrome.tabRailOverlay(state, accent))
                            : El.row(0).key("exp-workspace")
                                    .style(PLAIN_SLOT)
                                    .fillMaxWidth().flexGrow(1)
                                    .scrollable(false).scrollbarMode(0)
                                    .children(
                                            FileViews.sidebar(state, tab, accent),
                                            El.box().key("exp-vdiv").width(1).fillMaxHeight()
                                                    .padAll(0).radius(0).borderWidth(0).bgColor(dividerColor(theme)),
                                            FileViews.mainPane(state, tab, accent, false, curW - 211));

                    boolean hasSel = tab.selectedEntry() != null;

                    // Single fixed-height 50px action bar slot: switches in-place
                    // between Primary Command Bar and Contextual Selection Bar so
                    // selecting an item NEVER shifts the file list position.
                    El actionBar = hasSel
                            ? ExplorerChrome.selectionBar(state, tab, accent, compact)
                            : ExplorerChrome.commandBar(state, tab, accent, compact);

                    // Compact moves tabs into the side rail, so the top tab
                    // strip (and its divider) are dropped to reserve height
                    // for the file list. Desktop keeps the full chrome stack.
                    java.util.List<El> shellKids = new java.util.ArrayList<>();
                    if (!compact) {
                        shellKids.add(ExplorerChrome.tabStrip(state, accent, false));
                    }
                    shellKids.add(ExplorerChrome.addressBar(state, tab, accent, compact));
                    shellKids.add(ExplorerIcons.hDivider(dividerColor(theme)).key("exp-d1"));
                    shellKids.add(actionBar);
                    shellKids.add(ExplorerIcons.hDivider(dividerColor(theme)).key("exp-d2"));
                    shellKids.add(workspace);
                    shellKids.add(ExplorerIcons.hDivider(dividerColor(theme)).key("exp-d3"));
                    shellKids.add(ExplorerChrome.statusBar(state, tab, accent, compact));

                    El shell = El.column(0).key("exp-shell")
                            .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                            .bgColor(theme.bg)
                            .scrollable(false).scrollbarMode(0)
                            .children(shellKids.toArray(new El[0]));

                    El scaffold = Scaffold.builder()
                            .background(theme.bg)
                            .body(shell)
                            .dialog(El.when(dlg != null, () ->
                                    ExplorerDialogs.render(state, dlg, accent, curW, curH)))
                            .build()
                            .key("exp-scaffold");

                    // Keep the on-screen keyboard ABOVE Scaffold's dialog scrim so
                    // New Folder / Rename modals never cover or block the keyboard.
                    return El.stack().key("exp-root-stack")
                            .fillMaxSize().padAll(0).borderWidth(0).radius(0)
                            .bgColor(theme.bg).scrollable(false).scrollbarMode(0)
                            .children(
                                    scaffold,
                                    El.when(state.keyboardOpen.get(), () ->
                                            ExplorerKeyboard.overlay(state, accent, curW)));
                });
            }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
                hostRef[0] = pump.host();
                pump.tick(); // initial mount

                if (selftest) {
                    runSelfTest(pump, state, sandboxDir);
                }
                state.enableAsync(pump::post);

                System.out.println("WIN11 EXPLORER RUNNING (font=" + ExplorerTheme.loadedFontName() + ")");
                int frame = 0;
                while (maxFrames <= 0 || frame < maxFrames) {
                    frame++;
                    pump.tick();
                    Thread.sleep(16);
                }
            } finally {
                state.shutdownAsync();
            }
        } finally {
            NativeBridge.stop();
            if (sandboxDir != null) {
                try { FileOps.deleteRecursive(sandboxDir); } catch (Exception ignored) {}
            }
        }
        System.out.println("EXAMPLE OK: Win11ExplorerApp (multi-tab, TTF fonts, icons, Copy/Cut/Paste/Move/Rename/Delete, Properties)");
    }

    private static void seedSandbox(Path root) throws Exception {
        Files.createDirectories(root.resolve("Projects"));
        Files.createDirectories(root.resolve("Archive"));
        Files.write(root.resolve("README.md"), "# LVJB File Explorer\nHello world!\n".getBytes(StandardCharsets.UTF_8));
        Files.write(root.resolve("App.java"), "class App {}\n".getBytes(StandardCharsets.UTF_8));
        Files.write(root.resolve("文档_日本語_한국어.txt"), "Multi-language font fallback test\n".getBytes(StandardCharsets.UTF_8));
    }

    // --- Sandboxed CI selftest (DEMO_SELFTEST=1) -----------------------------

    private static void runSelfTest(HostPump pump, ExplorerState state, Path sandbox) throws Exception {
        // 1) Initial mount + Details sticky header
        if (pump.host().node("exp-det-hdr") == null || pump.host().node("exp-det-body") == null)
            throw new AssertionError("Details sticky header and scrollable body must mount");

        // 1b) Compact (small-screen) layout: sidebar collapses, tabs move to a
        // vertical side rail, top tab strip is dropped to reserve content height.
        boolean compact = Integer.getInteger("lvjb.demo.width", 1280) < 600
                || Integer.getInteger("lvjb.demo.height", 720) < 380;
        if (compact) {
            if (pump.host().node("exp-sidebar") != null)
                throw new AssertionError("Compact layout must collapse the sidebar");
            if (pump.host().node("exp-tab-rail") == null)
                throw new AssertionError("Compact layout must mount the vertical tab rail");
            if (pump.host().node("exp-tabs") != null)
                throw new AssertionError("Compact layout must drop the top tab strip");
            // Edge-style vertical tabs: collapsed icon rail by default; expanding
            // mounts the named overlay panel, collapsing removes it.
            if (pump.host().node("exp-rail-panel") != null)
                throw new AssertionError("Compact tab panel must start collapsed");
            state.tabRailExpanded.set(true);
            pump.tick();
            if (pump.host().node("exp-rail-panel") == null
                    || pump.host().node("exp-rail-name-" + state.activeTab().id) == null)
                throw new AssertionError("Expanding must mount the named tab overlay panel");
            state.tabRailExpanded.set(false);
            pump.tick();
            if (pump.host().node("exp-rail-panel") != null)
                throw new AssertionError("Collapsing must remove the tab overlay panel");
        } else {
            if (pump.host().node("exp-sidebar") == null)
                throw new AssertionError("Desktop layout must keep the sidebar");
            if (pump.host().node("exp-tabs") == null)
                throw new AssertionError("Desktop layout must keep the top tab strip");
            // Narrow desktop panes drop the secondary Details columns so Name
            // stays readable; wide panes keep them. Pin both sides of the break.
            int vwSelf = Integer.getInteger("lvjb.demo.width", 1280);
            boolean expectCols = (vwSelf - 211) >= 560;
            boolean hasDate = pump.host().node("exp-det-date-hdr") != null;
            if (hasDate != expectCols)
                throw new AssertionError("Details secondary columns must match pane width (vw=" + vwSelf + ")");
        }

        // 2) Multi-tab: open second tab into Projects subfolder, switch back to Tab 1
        int tab1 = state.activeTab().id;
        int tab2 = state.openNewTab(sandbox.resolve("Projects"));
        pump.tick();
        if (state.tabs.get().size() != 2 || state.activeTab().id != tab2)
            throw new AssertionError("Second tab must open and become active");
        state.switchTab(tab1);
        pump.tick();

        // 3) Select README -> Contextual Selection Bar mounts + Touch Action Sheet opens/dismisses
        FileEntry readme = FileOps.inspect(sandbox.resolve("README.md"));
        state.tapEntry(readme);
        pump.tick();
        if (pump.host().node("exp-sel-bar") == null)
            throw new AssertionError("Contextual selection bar must mount when an item is selected");
        state.openActionSheet(readme);
        pump.tick();
        if (pump.host().node("exp-modal") == null)
            throw new AssertionError("Touch Action Sheet modal must mount");
        state.dismissDialog();
        pump.tick();

        // 3b) Copy & Paste in same folder (conflict-safe "- Copy" rename)
        state.copySelected();
        state.pasteHere();
        pump.tick();
        Path copyPath = sandbox.resolve("README - Copy.md");
        if (!Files.exists(copyPath))
            throw new AssertionError("Copy/Paste must create 'README - Copy.md'");
        state.clearClipboard();
        state.clearSelection();
        pump.tick();
        if (pump.host().node("exp-sel-bar") != null)
            throw new AssertionError("Selection bar must unmount when selection is cleared");
        state.tapEntry(FileOps.inspect(copyPath));
        pump.tick();

        // 4) Rename the copy via Rename modal + Fluent Touch Keyboard input
        state.openRenameDialog();
        pump.tick();
        if (pump.host().node("exp-modal") == null)
            throw new AssertionError("Rename modal must mount");
        state.keyboardOpen.set(true);
        state.clearDraft();
        state.appendDraftChar("N");
        state.appendDraftChar("o");
        state.appendDraftChar("t");
        state.appendDraftChar("e");
        state.appendDraftChar("s");
        state.appendDraftChar(".");
        state.appendDraftChar("m");
        state.appendDraftChar("d");
        pump.tick();
        if (pump.host().node("exp-kb-dock") == null)
            throw new AssertionError("Explorer Fluent keyboard must mount when editing input");
        state.confirmRename();
        pump.tick();
        Path notesPath = sandbox.resolve("Notes.md");
        if (!Files.exists(notesPath))
            throw new AssertionError("Rename must create Notes.md");

        // 5) Move to... modal -> move Notes.md into Archive subfolder
        state.openMoveToDialog();
        pump.tick();
        state.moveSelectedTo(sandbox.resolve("Archive"));
        pump.tick();
        if (!Files.exists(sandbox.resolve("Archive").resolve("Notes.md")))
            throw new AssertionError("Move-to must move Notes.md into Archive");

        // 6) Cut & Paste across tabs: cut App.java in Tab 1, switch to Tab 2 (Projects), paste
        state.tapEntry(FileOps.inspect(sandbox.resolve("App.java")));
        state.cutSelected();
        state.switchTab(tab2);
        state.pasteHere();
        pump.tick();
        if (!Files.exists(sandbox.resolve("Projects").resolve("App.java")) || Files.exists(sandbox.resolve("App.java")))
            throw new AssertionError("Cross-tab Cut/Paste must move App.java to Projects");

        // 7) New Folder modal + Properties modal + Tiles view + Dark mode
        state.openNewFolderDialog();
        pump.tick();
        state.dialogDraftName.set("Docs");
        state.confirmNewFolder();
        pump.tick();
        if (!Files.isDirectory(sandbox.resolve("Projects").resolve("Docs")))
            throw new AssertionError("New Folder modal must create Docs");

        state.openProperties();
        pump.tick();
        if (pump.host().node("exp-modal") == null)
            throw new AssertionError("Properties modal must mount");
        state.dismissDialog();
        pump.tick();

        state.viewMode.set(ViewMode.TILES);
        state.darkMode.set(true);
        pump.tick();
        if (pump.host().node("exp-main-tiles") == null)
            throw new AssertionError("Tiles view must mount");

        // 8) Touch tap-to-open on already-selected Docs -> enters Docs -> goUp -> select & Delete modal
        state.tapEntry(FileOps.inspect(sandbox.resolve("Projects").resolve("Docs")));
        pump.tick();
        if (!sandbox.resolve("Projects").resolve("Docs").equals(state.activeTab().currentDir))
            throw new AssertionError("Second tap on selected folder must open it");
        state.goUp();
        state.tapEntry(FileOps.inspect(sandbox.resolve("Projects").resolve("Docs")));
        state.openDeleteDialog();
        pump.tick();
        state.confirmDelete();
        pump.tick();
        if (Files.exists(sandbox.resolve("Projects").resolve("Docs")))
            throw new AssertionError("Delete modal must remove Docs folder");

        // 9) Viewport-first lazy loading + scroll-triggered page hydration on 1200 files
        state.enableAsync(pump::post);
        state.viewMode.set(ViewMode.DETAILS);
        Path big = sandbox.resolve("BigDir");
        Files.createDirectories(big);
        for (int i = 0; i < 1200; i++) Files.write(big.resolve("file-" + i + ".txt"), new byte[0]);
        state.navigate(big);
        if (state.activeTab().loading)
            throw new AssertionError("NAME sort navigate must open immediately without a loading spinner");
        if (state.activeTab().totalEntries != 1200 || state.activeTab().entries.size() != 1200)
            throw new AssertionError("BigDir must expose all 1200 entries immediately");
        if (!state.activeTab().entries.get(0).metadataLoaded)
            throw new AssertionError("Initial viewport slice must be hydrated immediately");
        if (state.activeTab().entries.get(500).metadataLoaded)
            throw new AssertionError("Far offscreen entry 500 must stay unhydrated until scrolled");

        // Trigger on-demand hydration for page containing index 500 (simulating scroll)
        state.ensureRangeLoaded(state.activeTab().id, 500);
        long hydrateDeadline = System.nanoTime() + 3_000_000_000L;
        while (!state.activeTab().entries.get(500).metadataLoaded && System.nanoTime() < hydrateDeadline) {
            pump.tick();
            try { Thread.sleep(4); } catch (InterruptedException ignored) {}
        }
        if (!state.activeTab().entries.get(500).metadataLoaded)
            throw new AssertionError("Scroll-triggered page hydration must load entry 500 asynchronously");

        for (int i = 0; i < 10; i++) { pump.tick(); try { Thread.sleep(2); } catch (InterruptedException ignored) {} }
        int mounted = countLazy(pump.host().dumpTree());
        if (mounted <= 0 || mounted >= 100)
            throw new AssertionError("LazyColumn must virtualize 1200 files, mounted=" + mounted);
        FileEntry first = state.activeTab().entries.get(0);
        Object styleBefore = pump.host().node("row-" + first.path).get(PropId.STYLES);
        state.tapEntry(first);
        pump.tick();
        if (!first.path.equals(state.activeTab().selectedPath))
            throw new AssertionError("tap must select the first BigDir entry");
        if (pump.host().node("exp-sel-bar") == null)
            throw new AssertionError("selection bar must mount in the virtualized list");
        Object styleAfter = pump.host().node("row-" + first.path).get(PropId.STYLES);
        if (Objects.equals(styleBefore, styleAfter))
            throw new AssertionError("selected row must re-render (memo dep must carry selection)");

        // Also verify Tiles view virtualizes 1200 files via LazyList.grid
        state.viewMode.set(ViewMode.TILES);
        for (int i = 0; i < 10; i++) { pump.tick(); try { Thread.sleep(2); } catch (InterruptedException ignored) {} }
        int tileRowsMounted = countLazy(pump.host().dumpTree());
        if (tileRowsMounted <= 0 || tileRowsMounted >= 50)
            throw new AssertionError("LazyGrid must virtualize 1200 tiles, rowsMounted=" + tileRowsMounted);

        state.goUp();
        waitLoaded(pump, state);

        state.closeTab(tab2);
        pump.tick();
        if (state.tabs.get().size() != 1)
            throw new AssertionError("Closing tab2 must leave 1 tab");
    }

    private static void waitLoaded(HostPump pump, ExplorerState state) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (state.activeTab().loading && System.nanoTime() < deadline) {
            pump.tick();
            try { Thread.sleep(4); } catch (InterruptedException ignored) {}
        }
        if (state.activeTab().loading)
            throw new AssertionError("Async directory load timed out");
        pump.tick();
    }

    private static int countLazy(String dump) {
        int n = 0, i = 0;
        while ((i = dump.indexOf("key=lazy-item-", i)) >= 0) { n++; i += 14; }
        return n;
    }
}
