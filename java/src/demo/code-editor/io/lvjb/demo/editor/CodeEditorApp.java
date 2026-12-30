package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontMetrics;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.demo.editor.syntax.DarkPlus;
import io.lvjb.demo.editor.EditorModel;
import io.lvjb.ui.Host;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.KeyCode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Lesson 158: VSCode-styled multi-document code editor, rebuilt as a pure MVI app
 * (guideline UDF/MVI). {@link EditorStore} owns the immutable {@link EditorState} and
 * all invariants; {@link EditorView} is a pure function of (state, dispatch); every
 * menu, tab, activity-bar icon, window control and status-bar toggle dispatches a
 * typed {@link EditorIntent}. No mutable State is exposed to the view and there is no
 * manual revision bump — a new immutable snapshot per dispatch drives recomposition.
 *
 * <p>Features: multi-document tabs (open/activate/close), functional drop-down menus
 * (File/Edit/Selection/View/...), 5-language pluggable highlighting (Java/C++/Shell/
 * HTML/Python), optional native keyboard, read-only mode, activity-bar view switching.
 *
 * <p>Run: {@code java -Djava.library.path=build/cm-sdl -cp build/classes:build/demo-classes
 * io.lvjb.demo.editor.CodeEditorApp}; CI: {@code DEMO_SELFTEST=1 -Dlvjb.demo.frames=3}.
 */
public final class CodeEditorApp {
    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int W = Integer.getInteger("lvjb.demo.width", 1280);
        int H = Integer.getInteger("lvjb.demo.height", 720);

        NativeBridge.loadLibrary();
        NativeBridge.start(W, H, "VSCode — lvjb RichEdit (MVI)");
        String dir = System.getProperty("lvjb.maple.dir", "assets/fonts");
        FontRegistry fonts = new FontRegistry();
        fonts.register("mono", dir + "/MapleMono-Regular.ttf")
             .register("mono-bold", dir + "/MapleMono-Bold.ttf")
             .register("mono-italic", dir + "/MapleMono-Italic.ttf")
             .register("mono-bolditalic", dir + "/MapleMono-BoldItalic.ttf")
             .register("fa", dir + "/fa-solid-900.ttf");
        ByteBuffer cfg = fonts.collectDiff();
        if (cfg != null) RuntimePump.submit(cfg);

        StateStore stateStore = new StateStore();
        stateStore.setTheme(0xFF007ACC, 0xFF4EC9B0, true, 16);
        EventDispatcher dispatcher = new EventDispatcher();
        EditorStore store = new EditorStore();
        store.dispatch(new EditorIntent.OpenFile(0));   // open Main.java initially

        try (HostPump pump = new HostPump(stateStore, dispatcher,
                () -> EditorView.render(store.state().get(), store, W, H, store.files()),
                HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
            Host host = pump.host();
            ByteBuffer buf = ByteBuffer.allocateDirect(64 * EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);

            submit(host.frame(null));   // mount; the editor emits a FONT_METRICS pull
            Doc d0 = store.state().peek().activeDoc();
            if (d0 == null || d0.ctl.editorNode == null) throw new AssertionError("editor node ref not captured");
            FontMetrics fm = pollMetrics(host, buf, d0.ctl.editorNode.id());
            if (fm == null || fm.advance <= 0 || fm.lineHeight < 14)
                throw new AssertionError("FONT_METRICS pull failed: " + (fm == null ? "null" : fm.advance + "/" + fm.lineHeight));
            d0.ctl.lineHeight = fm.lineHeight; d0.ctl.advance = fm.advance;
            store.setFontMetrics(fm.lineHeight, fm.advance);   // share the grid across all docs
            store.dispatch(new EditorIntent.MetricsReady());
            pump.tick();

            if (selftest) runSelfTest(pump, store);

            System.out.println("VSCODE RUNNING");
            int frame = 0;
            while (maxFrames <= 0 || frame < maxFrames) { frame++; pump.tick(); Thread.sleep(16); }
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CodeEditorApp (MVI, multi-document tabs, functional menus, "
                + "5-language highlighting, native keyboard, read-only)");
    }

    // --- CI selftest: pure MVI state transitions + rendered frames ------------
    private static void runSelfTest(HostPump pump, EditorStore store) throws Exception {
        // multi-document: open several files -> tabs accumulate, active follows
        store.dispatch(new EditorIntent.OpenFile(1));   // main.cpp
        store.dispatch(new EditorIntent.OpenFile(4));   // main.py
        pump.tick();
        EditorState s = store.state().peek();
        if (s.docs.size() != 3) throw new AssertionError("expected 3 open docs, got " + s.docs.size());
        if (s.active != 2) throw new AssertionError("active should be last opened (2), got " + s.active);
        // each opened doc highlights distinctly
        for (Doc d : s.docs) {
            boolean colored = false;
            for (int l = 0; l < d.model.lineCount(); l++)
                for (EditorModel.Span sp : d.model.lineSpans(l))
                    if (sp.argb != DarkPlus.TEXT) colored = true;
            if (!colored) throw new AssertionError("no highlighting for " + d.lang);
        }
        // activate an earlier tab
        store.dispatch(new EditorIntent.ActivateTab(0));
        if (store.state().peek().active != 0) throw new AssertionError("ActivateTab failed");
        // edit the active doc via a Key intent
        store.dispatch(new EditorIntent.SetCursor(0, 0, false));
        store.dispatch(new EditorIntent.Key('Z'));
        if (store.state().peek().activeDoc().model.lineText(0).charAt(0) != 'Z')
            throw new AssertionError("Key edit failed");
        store.dispatch(new EditorIntent.Key(KeyCode.BACKSPACE));
        // read-only blocks edits
        store.dispatch(new EditorIntent.ToggleReadOnly());
        String before = store.state().peek().activeDoc().model.lineText(0);
        store.dispatch(new EditorIntent.Key('q'));
        if (!store.state().peek().activeDoc().model.lineText(0).equals(before))
            throw new AssertionError("read-only must block edits");
        store.dispatch(new EditorIntent.ToggleReadOnly());
        // menu open + action closes it
        store.dispatch(new EditorIntent.ToggleMenu("Edit"));
        if (!"Edit".equals(store.state().peek().openMenu)) throw new AssertionError("menu should open");
        store.dispatch(new EditorIntent.MenuAction("undo"));
        if (store.state().peek().openMenu != null) throw new AssertionError("menu action must close menu");
        // keyboard toggle
        store.dispatch(new EditorIntent.ToggleKeyboard());
        if (!store.state().peek().keyboardVisible) throw new AssertionError("keyboard should show");
        pump.tick();
        store.dispatch(new EditorIntent.Key(KeyCode.ESC));
        if (store.state().peek().keyboardVisible) throw new AssertionError("ESC must hide keyboard");
        // activity switching
        store.dispatch(new EditorIntent.SetActivity(1));
        if (store.state().peek().activity != 1) throw new AssertionError("activity switch failed");
        store.dispatch(new EditorIntent.SetActivity(0));
        // close a tab
        int n = store.state().peek().docs.size();
        store.dispatch(new EditorIntent.CloseTab(0));
        if (store.state().peek().docs.size() != n - 1) throw new AssertionError("CloseTab failed");
        pump.tick();
        // lesson 159: Save toast, Go to Line modal, About modal, Run panel
        store.dispatch(new EditorIntent.MenuAction("save"));
        String svToast = store.state().peek().toast;
        if (svToast == null || !svToast.startsWith("Saved ")) throw new AssertionError("save toast failed: " + svToast);
        store.dispatch(new EditorIntent.MenuAction("gotoLine"));
        pump.tick();   // render the keypad modal
        if (!store.state().peek().gotoLineVisible) throw new AssertionError("gotoLine modal should open");
        store.dispatch(new EditorIntent.GotoLineInput("5"));
        store.dispatch(new EditorIntent.GotoLineConfirm());
        if (store.state().peek().activeDoc().cursorLine != 4) throw new AssertionError("gotoLine jump failed");
        store.dispatch(new EditorIntent.MenuAction("about"));
        pump.tick();   // render the About modal
        if (!store.state().peek().aboutVisible) throw new AssertionError("about modal should open");
        store.dispatch(new EditorIntent.DismissDialog());
        store.dispatch(new EditorIntent.MenuAction("run"));
        pump.tick();   // render the output panel
        if (!"output".equals(store.state().peek().bottomPanel)) throw new AssertionError("run panel should open");
        store.dispatch(new EditorIntent.MenuAction("run"));
        // restore a clean state for interactive use
        store.dispatch(new EditorIntent.OpenFile(0));
        pump.tick();
    }

    // --- pump helpers ---------------------------------------------------------
    private static FontMetrics pollMetrics(Host host, ByteBuffer buf, int reId) {
        for (int i = 0; i < 30; i++) {
            int n = NativeBridge.pollEvents(buf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(buf, n) : null;
            FontMetrics fm = FontMetrics.fromRecords(rs, reId);
            submit(host.frame(rs));
            if (fm != null) return fm;
            try { Thread.sleep(10); } catch (InterruptedException ignored) {}
        }
        return null;
    }
    private static void submit(ByteBuffer b) { if (b != null) RuntimePump.submit(b); }
}