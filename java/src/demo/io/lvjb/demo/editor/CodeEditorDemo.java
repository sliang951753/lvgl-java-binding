package io.lvjb.demo.editor;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontMetrics;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.demo.editor.EditorModel;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.KeyCode;
import io.lvjb.demo.editor.RichEditController;
import io.lvjb.demo.editor.RichEditView;
import io.lvjb.ui.State;
import io.lvjb.ui.VirtualKeyboard;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: RichEdit B5 (lesson 146) + native-scroll fix (lesson 147) — a virtualized,
 * scrolling, line-numbered code editor demo. Only the visible window of lines is
 * rendered; the viewport scrolls NATIVELY (mouse wheel / drag / scrollbar / inertia)
 * over a full-document-height spacer content; FONT_METRICS supplies the monospace grid;
 * the gutter shows visible line numbers; cursor/selection are window-relative;
 * auto-scroll keeps the cursor visible.
 *
 * Keys: arrows move (auto-scroll), HOME/END top/bottom, type/backspace/enter edit.
 * Buttons: PgUp/PgDn scroll a page, Undo/Redo. Resolution: -Dcodeeditor.width/height
 * (default 960x640). Hold for SDL inspection: -Dcodeeditor.hold=1.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes:build/example-classes \
 *      io.lvjb.examples.CodeEditorDemo
 */
public final class CodeEditorDemo {
    private static final int SIZE = 18, GUTTER = 56;

    public static void main(String[] args) throws Exception {
        int W = Integer.getInteger("codeeditor.width", 960);
        int H = Integer.getInteger("codeeditor.height", 640);
        int viewportH = H - 140;
        int contentW = W - 24 - GUTTER;

        NativeBridge.loadLibrary();
        NativeBridge.start(W, H, "lvjb-codeeditor-demo");

        String dir = System.getProperty("lvjb.maple.dir", "assets/fonts");
        FontRegistry fonts = new FontRegistry();
        fonts.register("mono", dir + "/MapleMono-Regular.ttf")
             .register("mono-bold", dir + "/MapleMono-Bold.ttf")
             .register("mono-italic", dir + "/MapleMono-Italic.ttf")
             .register("mono-bolditalic", dir + "/MapleMono-BoldItalic.ttf");
        ByteBuffer cfg = fonts.collectDiff();
        if (cfg != null) RuntimePump.submit(cfg);

        StateStore store = new StateStore();
        // Dark theme so default/screen backgrounds are dark — no white flash on re-render
        // (lesson 152: the flicker was bg white->dark, not text lag).
        store.setTheme(0xFF89B4FA, 0xFFA6E3A1, true, 14);
        EventDispatcher dispatcher = new EventDispatcher();
        EditorModel model = EditorModel.of(sampleSource(Integer.getInteger("codeeditor.lines", 279)),
                new io.lvjb.demo.editor.syntax.JavaHighlighter());

        RichEditController ctl = new RichEditController();   // lineHeight provisional 24
        VirtualKeyboard kb = new VirtualKeyboard();          // B6: native keyboard (lesson 155)
        final int kbHeight = 200;
        State<Integer> rev = State.of(0);
        State<Boolean> pulling = State.of(true);
        State<Boolean> readOnly = State.of(false);           // B6: read-only / edit mode
        State<Integer> kbTargetId = State.of(0);             // editor node id (set after mount)

        El.IntHandler keyHandler = k -> {
            if (k == KeyCode.ESC) { kb.visible.set(false); return; }   // native close -> hide tray
            int vc = RichEditView.visibleCount(viewportH, ctl.lineHeight);
            if (k == KeyCode.LEFT) model.moveCursor(0, -1, false);
            else if (k == KeyCode.RIGHT) model.moveCursor(0, 1, false);
            else if (k == KeyCode.UP) model.moveCursor(-1, 0, false);
            else if (k == KeyCode.DOWN) model.moveCursor(1, 0, false);
            else if (k == KeyCode.BACKSPACE) model.deleteBackward();
            else if (k == KeyCode.ENTER) model.insertNewline();
            else if (k == KeyCode.HOME) model.moveCursor(-model.lineCount(), 0, false);
            else if (k == KeyCode.END) model.moveCursor(model.lineCount(), 0, false);
            else if (k >= 32 && k < 127) model.insertChar((char) k);   // no-op when readOnly
            ctl.scrollToLine(RichEditView.scrollToCursor(ctl.scrollLine(), model.cursorLine(),
                    model.lineCount(), vc));
            rev.set(rev.get() + 1);
        };

        // pointer interaction (lesson 153): tap places cursor; long-press+drag selects text
        ctl.onTap = (x, y) -> {
            int[] p = RichEditView.pointerToPosition(ctl, model, viewportH, x, y);
            model.setCursor(p[0], p[1], false);
            rev.set(rev.get() + 1);
        };
        ctl.onLongPress = (x, y) -> {
            int[] p = RichEditView.pointerToPosition(ctl, model, viewportH, x, y);
            model.setCursor(p[0], p[1], false);   // selection anchor
            ctl.selecting.set(true);
            rev.set(rev.get() + 1);
        };
        ctl.onPressing = (x, y) -> {
            if (!ctl.selecting.get()) return;
            int[] p = RichEditView.pointerToPosition(ctl, model, viewportH, x, y);
            model.setCursor(p[0], p[1], true);    // extend from anchor
            rev.set(rev.get() + 1);
        };
        ctl.onReleased = (x, y) -> {
            if (ctl.selecting.get()) { ctl.selecting.set(false); rev.set(rev.get() + 1); }
        };

        Host host = new Host(store, dispatcher, () -> {
            rev.get(); ctl.scrollLineState().get(); pulling.get();
            readOnly.get(); kbTargetId.get();
            model.setReadOnly(readOnly.get());
            boolean kbOn = kb.visible.get();
            int vpH = kbOn ? viewportH - kbHeight - 20 : viewportH;   // shrink editor for the tray
            int vc = RichEditView.visibleCount(vpH, ctl.lineHeight);
            El editor = RichEditView.render(ctl, model, SIZE, vpH, GUTTER, contentW,
                    pulling.get() ? SIZE : 0, keyHandler).x(0).y(24);
            String status = "Ln " + (model.cursorLine() + 1) + ", Col " + (model.cursorCol() + 1)
                    + "  |  top " + (ctl.scrollLine() + 1) + "  |  " + model.lineCount()
                    + " lines  |  window " + vc + (readOnly.get() ? "  |  READ-ONLY" : "");
            int by = 24 + vpH + 34;
            java.util.List<El> kids = new java.util.ArrayList<>();
            kids.add(El.label().x(0).y(0).text("CodeEditorDemo (B6) - scroll + touch + native keyboard + read-only")
                    .textColor(0xFFCDD6F4));
            kids.add(editor);
            kids.add(El.label().x(0).y(24 + vpH + 8).text(status).textColor(0xFFA6ADC8));
            kids.add(El.button().x(0).y(by).width(70).height(28)
                    .onClicked(() -> ctl.scrollByLines(-vc)).children(El.label().text("PgUp")));
            kids.add(El.button().x(78).y(by).width(70).height(28)
                    .onClicked(() -> ctl.scrollByLines(vc)).children(El.label().text("PgDn")));
            kids.add(El.button().x(156).y(by).width(70).height(28)
                    .onClicked(() -> { model.undo(); rev.set(rev.get() + 1); }).children(El.label().text("Undo")));
            kids.add(El.button().x(234).y(by).width(70).height(28)
                    .onClicked(() -> { model.redo(); rev.set(rev.get() + 1); }).children(El.label().text("Redo")));
            kids.add(El.button().x(312).y(by).width(70).height(28)
                    .onClicked(() -> kb.visible.set(!kb.visible.get())).children(El.label().text("Kbd")));
            kids.add(El.button().x(390).y(by).width(90).height(28)
                    .onClicked(() -> readOnly.set(!readOnly.get()))
                    .children(El.label().text(readOnly.get() ? "Edit mode" : "Read-only")));
            if (kbOn) kids.add(kb.render(GUTTER + contentW, kbHeight, kbTargetId.get()));
            return El.box().width(W).height(H).bgColor(0xFF1E1E2E).padAll(12)
                    .children(kids.toArray(new El[0]));
        });

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(64 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        // richEdit node: full mode = viewport>re; virtualized = viewport>content>[spacer,re,spacer]
        Node editor = host.rootNode().children().get(1);
        Node viewport = editor.children().get(1);
        Node re = model.lineCount() > RichEditView.FULL_RENDER_MAX
                ? viewport.children().get(0).children().get(1)
                : viewport.children().get(0);
        kbTargetId.set(re.id());   // native keyboard routes KEY events to this editor node
        // pollMetrics pumps the mount frame AND reads the FONT_METRICS record (do not
        // pre-pump here — that would consume the metrics record before we read it).

        // FONT_METRICS pull result -> set the real line height, stop pulling
        FontMetrics fm = pollMetrics(host, eventBuf, re.id());
        if (fm == null || fm.advance <= 0 || fm.lineHeight < SIZE)
            throw new AssertionError("FONT_METRICS pull failed: " + (fm == null ? "null" : fm.advance + "/" + fm.lineHeight));
        ctl.lineHeight = fm.lineHeight;
        ctl.advance = fm.advance;
        pulling.set(false);
        rev.set(rev.get() + 1);
        submit(host.frame(null));
        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(10); }

        int vc = RichEditView.visibleCount(viewportH, fm.lineHeight);
        if (vc >= model.lineCount())
            throw new AssertionError("virtualization inactive: window " + vc + " >= " + model.lineCount());

        // END -> cursor to last line, auto-scroll to bottom
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.END) }));
        if (model.cursorLine() != model.lineCount() - 1)
            throw new AssertionError("END should reach last line, got " + model.cursorLine());
        int expectScroll = RichEditView.clampScroll(model.lineCount() - vc, model.lineCount(), vc);
        if (ctl.scrollLine() != expectScroll)
            throw new AssertionError("auto-scroll bottom: expected " + expectScroll + " got " + ctl.scrollLine());

        // HOME -> cursor to top, scroll to top
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.HOME) }));
        if (model.cursorLine() != 0 || ctl.scrollLine() != 0)
            throw new AssertionError("HOME should reach top: cur=" + model.cursorLine() + " scroll=" + ctl.scrollLine());

        // typing edits + virtualization stays bounded
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), 'X') }));
        if (!model.lineText(0).startsWith("X")) throw new AssertionError("insert X failed: " + model.lineText(0));
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.BACKSPACE) }));
        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(10); }

        // pointer (lesson 153): tap places cursor; long-press+drag selects
        int tapX = 5 * fm.advance, tapY = 3 * fm.lineHeight + fm.lineHeight / 2;
        submit(host.frame(new EventRecord[]{ pointerRecord(re.id(), io.lvjb.generated.LvEventCode.CLICKED, tapX, tapY) }));
        if (model.cursorLine() != 3 || model.cursorCol() != 5)
            throw new AssertionError("tap should place cursor at 3,5 got " + model.cursorLine() + "," + model.cursorCol());
        int selY = 3 * fm.lineHeight + 1;
        submit(host.frame(new EventRecord[]{ pointerRecord(re.id(), io.lvjb.generated.LvEventCode.LONG_PRESSED, 0, selY) }));
        submit(host.frame(new EventRecord[]{ pointerRecord(re.id(), io.lvjb.generated.LvEventCode.PRESSING, 8 * fm.advance, selY) }));
        if (!model.hasSelection()) throw new AssertionError("long-press drag should create a selection");
        submit(host.frame(new EventRecord[]{ pointerRecord(re.id(), io.lvjb.generated.LvEventCode.RELEASED, 8 * fm.advance, selY) }));
        for (int i = 0; i < 5; i++) { pump(host, eventBuf); Thread.sleep(10); }

        // native keyboard (lesson 155): KEY events route to the editor; read-only blocks edits
        model.setCursor(0, 0, false);
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), 'z') }));   // the KEY path the keyboard emits
        if (model.cursorCol() != 1 || model.lineText(0).charAt(0) != 'z')
            throw new AssertionError("KEY path must insert (native keyboard routes through it)");
        // read-only mode: edits no-op, navigation still works
        readOnly.set(true); submit(host.frame(null));
        for (int i = 0; i < 3; i++) { pump(host, eventBuf); Thread.sleep(10); }
        String roBefore = model.lineText(0);
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), 'x') }));            // blocked
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.BACKSPACE) })); // blocked
        if (!model.lineText(0).equals(roBefore)) throw new AssertionError("read-only must block edits");
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.RIGHT) }));  // navigation allowed
        readOnly.set(false); submit(host.frame(null));
        for (int i = 0; i < 3; i++) { pump(host, eventBuf); Thread.sleep(10); }
        // optional keyboard: show renders the native tray; ESC (native close) hides it
        kb.visible.set(true); submit(host.frame(null));
        for (int i = 0; i < 5; i++) { pump(host, eventBuf); Thread.sleep(10); }
        if (!kb.visible.get()) throw new AssertionError("keyboard should be visible");
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.ESC) }));
        if (kb.visible.get()) throw new AssertionError("ESC must hide the keyboard");
        submit(host.frame(null));
        for (int i = 0; i < 5; i++) { pump(host, eventBuf); Thread.sleep(10); }

        if (System.getProperty("codeeditor.hold") != null) {
            for (int i = 0; i < 100000; i++) { pump(host, eventBuf); Thread.sleep(16); }
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CodeEditorDemo (virtualized " + model.lineCount()
                + " lines, window " + vc + ", metrics " + fm.advance + "/" + fm.lineHeight
                + ", native scroll + auto-scroll + edit)");
    }

    private static FontMetrics pollMetrics(Host host, ByteBuffer eventBuf, int reId) {
        for (int i = 0; i < 30; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            FontMetrics fm = FontMetrics.fromRecords(rs, reId);
            submit(host.frame(rs));
            if (fm != null) return fm;
            try { Thread.sleep(10); } catch (InterruptedException ignored) {}
        }
        return null;
    }

    private static void pump(Host host, ByteBuffer eventBuf) {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        submit(host.frame(rs));
    }

    private static void submit(ByteBuffer batch) { if (batch != null) RuntimePump.submit(batch); }

    private static EventRecord keyRecord(int nodeId, int key) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.KEY)
         .putInt(nodeId).putInt(1).putInt(key).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static EventRecord pointerRecord(int nodeId, int eventCode, int x, int y) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) eventCode)
         .putInt(nodeId).putInt(1).putInt(x).putInt(y).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    /** A Java source file of ~targetLines lines (default 279; raise to exercise virtualization). */
    private static String sampleSource(int targetLines) {
        StringBuilder sb = new StringBuilder();
        sb.append("package demo;\n\n");
        sb.append("import java.util.List;\nimport java.util.ArrayList;\n\n");
        sb.append("public class Sample {\n");
        sb.append("    private final List<String> items = new ArrayList<>();\n");
        sb.append("    private int count = 0;\n\n");
        int methods = Math.max(24, (targetLines - 13) / 11);
        for (int i = 0; i < methods; i++) {
            sb.append("    public int method").append(i).append("(int x) {\n");
            sb.append("        // compute step ").append(i).append("\n");
            sb.append("        int result = x * ").append(i + 1).append(";\n");
            sb.append("        String label = \"item").append(i).append("\";\n");
            sb.append("        if (result > ").append(i * 10).append(") {\n");
            sb.append("            items.add(label);\n");
            sb.append("            count = count + 1;\n");
            sb.append("        }\n");
            sb.append("        return result;\n");
            sb.append("    }\n\n");
        }
        sb.append("    public static void main(String[] args) {\n");
        sb.append("        Sample s = new Sample();\n");
        sb.append("        System.out.println(s.method0(5));\n");
        sb.append("    }\n");
        sb.append("}\n");
        return sb.toString();
    }
}