package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontMetrics;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.Host;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.KeyCode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fluent UI 2 (Windows 11 Dark &amp; Light Mode) multi-document Code Editor backed by
 * real local folders and files ({@link LocalFileOps}):
 * <ul>
 *   <li>Instant startup on the Fluent Welcome Screen (0 blocking git/process calls on UI thread).</li>
 *   <li>When launched with a single file path ({@code args[0]} or {@code -Dlvjb.editor.path}),
 *       opens that file's parent directory as the workspace and opens the file immediately.</li>
 *   <li>Unified event pump captures {@code FONT_METRICS} lazily without losing records,
 *       and drains async background Git status updates cleanly on the single state thread.</li>
 * </ul>
 */
public final class CodeEditorApp {
    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int W = Integer.getInteger("lvjb.demo.width", 1280);
        int H = Integer.getInteger("lvjb.demo.height", 720);

        String pathArg = (args != null && args.length > 0 && args[0] != null && !args[0].isEmpty())
                ? args[0] : System.getProperty("lvjb.editor.path", "");
        Path initialPath = pathArg.isEmpty()
                ? Paths.get("").toAbsolutePath().normalize()
                : Paths.get(pathArg).toAbsolutePath().normalize();

        NativeBridge.loadLibrary();
        NativeBridge.start(W, H, "LVJB RichEdit Studio — Fluent UI 2 (MVI)");
        FluentTokens.initFonts();

        StateStore stateStore = new StateStore();
        stateStore.setTheme(0xFF0078D4, 0xFF60CDFF, true, 16);
        EventDispatcher dispatcher = new EventDispatcher();

        FileOps ops = selftest ? new InMemoryFileOps() : new LocalFileOps(initialPath);
        EditorStore store = new EditorStore(ops);
        store.setOnThemeChanged(dark ->
                stateStore.setTheme(0xFF0078D4, dark ? 0xFF60CDFF : 0xFF0067C0, dark, 16));

        // Async background executor for real Git queries (zero UI thread stall!)
        ConcurrentLinkedQueue<EditorIntent> pendingIntents = new ConcurrentLinkedQueue<>();
        ExecutorService bg = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "lvjb-git-bg");
            t.setDaemon(true);
            return t;
        });
        store.setOnGitRefreshNeeded(dir -> bg.submit(() -> {
            String branch = ops.gitCurrentBranch(dir);
            List<String> branches = ops.gitBranches(dir);
            List<String> status = ops.gitStatus(dir);
            pendingIntents.add(new EditorIntent.GitInfoLoaded(branch, branches, status));
        }));
        store.setOnTerminalCommand((cwd, cmd) -> bg.submit(() -> {
            String out = ops.runCommand(cwd, cmd);
            pendingIntents.add(new EditorIntent.TerminalOutput(cmd, out, null));
        }));

        // If a single file was passed on CLI, open its parent folder AND open that file;
        // otherwise stay on the Welcome Screen (0 open tabs).
        if (!selftest && !pathArg.isEmpty() && Files.isRegularFile(initialPath)) {
            store.dispatch(new EditorIntent.OpenLocalPath(initialPath.toString()));
        } else if (!selftest && ops.isRealFilesystem()) {
            // Kick off initial async Git refresh without blocking Frame 1
            String root = store.state().peek().workspaceDir;
            if (!root.isEmpty()) bg.submit(() -> {
                String branch = ops.gitCurrentBranch(root);
                List<String> branches = ops.gitBranches(root);
                List<String> status = ops.gitStatus(root);
                pendingIntents.add(new EditorIntent.GitInfoLoaded(branch, branches, status));
            });
        }

        final Host[] hostRef = new Host[1];
        try (HostPump pump = new HostPump(stateStore, dispatcher, () -> {
                    int liveW = hostRef[0] != null ? hostRef[0].viewportWidth().get() : 0;
                    int liveH = hostRef[0] != null ? hostRef[0].viewportHeight().get() : 0;
                    int curW = liveW > 0 ? liveW : W;
                    int curH = liveH > 0 ? liveH : H;
                    return EditorView.render(store.state().get(), store, curW, curH, store.files());
                },
                HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
            Host host = pump.host();
            hostRef[0] = host;
            ByteBuffer buf = ByteBuffer.allocateDirect(128 * EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);

            submit(host.frame(null));   // mount Frame 1 immediately!

            if (selftest) runSelfTest(host, buf, store);

            System.out.println("VSCODE RUNNING");
            int frame = 0;
            while (!store.state().peek().exitRequested && (maxFrames <= 0 || frame < maxFrames)) {
                frame++;
                drainAsyncIntents(pendingIntents, store);
                pump.tick(); // Plan Item 6: TYPE_FONT_METRICS now routes first-class through HostPump!
                Thread.sleep(16);
            }
        } finally {
            bg.shutdownNow();
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CodeEditorApp (Fluent UI 2 Dark/Light, Welcome Screen, "
                + "LocalFileOps, MVI, Split, Command Palette, Find/Replace, IntelliSense)");
    }

    private static void drainAsyncIntents(ConcurrentLinkedQueue<EditorIntent> q, EditorStore store) {
        EditorIntent in;
        while ((in = q.poll()) != null) store.dispatch(in);
    }

    /** Single unified poll -> metrics inspect -> host.frame -> submit (never loses REC_FONT_METRICS!). */
    private static void tickUnified(Host host, ByteBuffer buf, EditorStore store) {
        int n = NativeBridge.pollEvents(buf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(buf, n) : null;
        if (rs != null && store.state().peek().fontLineHeight <= 0) {
            Doc d = store.state().peek().activeDoc();
            if (d != null && d.ctl.editorNode != null) {
                FontMetrics fm = FontMetrics.fromRecords(rs, d.ctl.editorNode.id());
                if (fm != null && fm.advance > 0 && fm.lineHeight >= 10) {
                    store.setFontMetrics(fm.lineHeight, fm.advance);
                    store.dispatch(new EditorIntent.MetricsReady());
                }
            }
        }
        submit(host.frame(rs));
    }

    // --- CI selftest: Welcome Screen + MVI + Fluent UI 2 rendered frames -----
    private static void runSelfTest(Host host, ByteBuffer buf, EditorStore store) throws Exception {
        // 0. Starts on Welcome Screen (0 open tabs)
        if (!store.state().peek().docs.isEmpty()) throw new AssertionError("should start on Welcome Screen");
        tickUnified(host, buf, store);

        // 1. Open files + wait for FONT_METRICS via unified tick
        store.dispatch(new EditorIntent.OpenFile(0));   // Main.java
        for (int i = 0; i < 60 && store.state().peek().fontLineHeight <= 0; i++) {
            tickUnified(host, buf, store);
            Thread.sleep(10);
        }
        if (store.state().peek().fontLineHeight <= 0) throw new AssertionError("FONT_METRICS pull failed");

        store.dispatch(new EditorIntent.OpenFile(1));   // main.cpp
        store.dispatch(new EditorIntent.OpenFile(4));   // main.py
        tickUnified(host, buf, store);
        if (store.state().peek().docs.size() != 3) throw new AssertionError("expected 3 open docs");

        // 2. Newline + type on new line (regression check)
        store.dispatch(new EditorIntent.ActivateTab(0));
        store.dispatch(new EditorIntent.SetCursor(0, 13, false));
        store.dispatch(new EditorIntent.Key(KeyCode.ENTER));
        store.dispatch(new EditorIntent.Key('X'));
        if (store.state().peek().activeDoc().cursorLine != 1
                || !store.state().peek().activeDoc().model.lineText(1).startsWith("X")) {
            throw new AssertionError("newline + type failed");
        }
        store.dispatch(new EditorIntent.MenuAction("undo"));

        // 3. Dark <-> Light theme toggle
        store.dispatch(new EditorIntent.ToggleTheme());
        tickUnified(host, buf, store);
        if (store.state().peek().darkMode) throw new AssertionError("should be Light mode");
        store.dispatch(new EditorIntent.ToggleTheme());
        tickUnified(host, buf, store);

        // 4. Split, Command Palette, Find & Replace, IntelliSense, File Browser, LargeBenchmark
        store.dispatch(new EditorIntent.ToggleSplit());
        tickUnified(host, buf, store);
        store.dispatch(new EditorIntent.ToggleSplit());

        store.dispatch(new EditorIntent.OpenCommandPalette(">theme"));
        tickUnified(host, buf, store);
        store.dispatch(new EditorIntent.DismissDialog());

        store.dispatch(new EditorIntent.OpenFind(true));
        store.dispatch(new EditorIntent.UpdateFindQuery("count"));
        tickUnified(host, buf, store);
        if (store.state().peek().findMatchCount <= 0) throw new AssertionError("find should match 'count'");
        store.dispatch(new EditorIntent.CloseFind());

        store.dispatch(new EditorIntent.TriggerIntelliSense());
        tickUnified(host, buf, store);
        store.dispatch(new EditorIntent.DismissDialog());

        store.dispatch(new EditorIntent.OpenFileBrowser("folder"));
        tickUnified(host, buf, store);
        store.dispatch(new EditorIntent.DismissDialog());

        store.dispatch(new EditorIntent.OpenFile(5));   // LargeBenchmark.java (2000 lines)
        tickUnified(host, buf, store);
        if (store.state().peek().activeDoc().model.lineCount() <= RichEditView.FULL_RENDER_MAX) {
            throw new AssertionError("LargeBenchmark should exceed FULL_RENDER_MAX");
        }
    }

    private static void submit(ByteBuffer b) { if (b != null) RuntimePump.submit(b); }
}
