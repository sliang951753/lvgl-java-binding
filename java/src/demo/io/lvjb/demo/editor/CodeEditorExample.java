package io.lvjb.demo.editor;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.demo.editor.EditorModel;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.KeyCode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Feature: RichEdit B4 (lesson 145) — a code-editor foundation.
 *
 * EditorModel (pure Java T2) owns buffer/cursor/selection/undo/tokenizer; the
 * RichEdit (SPAN) widget is a display + input surface. PERFORMANCE: a cursor move
 * emits ONLY CURSOR_POS (the spans blob is unchanged — no SPANS rebuild); the C
 * caret/selection overlay is drawn from font metrics; the per-line tokenizer caches
 * unchanged lines. This example asserts the cursor-move-emits-no-SPANS contract
 * headlessly, then exercises typing / undo / selection.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes:build/example-classes \
 *      io.lvjb.examples.CodeEditorExample   (-Dcodeeditor.hold=1 for SDL inspection)
 */
public final class CodeEditorExample {
    private static final int SIZE = 18;

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(560, 320, "lvjb-codeeditor");

        String dir = System.getProperty("lvjb.maple.dir", "assets/fonts");
        FontRegistry fonts = new FontRegistry();
        fonts.register("mono", dir + "/MapleMono-Regular.ttf")
             .register("mono-bold", dir + "/MapleMono-Bold.ttf")
             .register("mono-italic", dir + "/MapleMono-Italic.ttf")
             .register("mono-bolditalic", dir + "/MapleMono-BoldItalic.ttf");
        ByteBuffer cfg = fonts.collectDiff();
        if (cfg != null) RuntimePump.submit(cfg);

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        EditorModel model = EditorModel.of(
                "public class Demo {\n    String s = \"hi\";\n    int n = 42; // note\n}",
                new io.lvjb.demo.editor.syntax.JavaHighlighter());
        // EditorModel is a plain mutable object (not a State); bump a revision State
        // after each edit so the Host re-renders (render lambda subscribes to rev).
        io.lvjb.ui.State<Integer> rev = io.lvjb.ui.State.of(0);

        Host host = new Host(store, dispatcher, () -> {
                rev.get();   // subscribe: edit bumps rev -> re-render
                return El.box().width(560).height(320).bgColor(0xFF1E1E2E).padAll(12)
                        .children(
                                El.label().x(0).y(0).text("CodeEditor (B4): arrows move, type edits")
                                        .textColor(0xFFCDD6F4),
                                El.richEdit().x(0).y(28).width(520).height(230)
                                        .fontFamily("mono")
                                        .spans(buildSpans(model))
                                        .cursorPos(io.lvjb.runtime.Display.cursorPos(
                                                model.cursorLine(), model.cursorCol(), true, SIZE))
                                        .selectionRects(io.lvjb.runtime.Display.selectionRects(
                                                model.selectionRects().toArray(new int[0][])))
                                        .focusable()
                                        .onKey(k -> {
                                            if (k == KeyCode.LEFT) model.moveCursor(0, -1, false);
                                            else if (k == KeyCode.RIGHT) model.moveCursor(0, 1, false);
                                            else if (k == KeyCode.UP) model.moveCursor(-1, 0, false);
                                            else if (k == KeyCode.DOWN) model.moveCursor(1, 0, false);
                                            else if (k == KeyCode.BACKSPACE) model.deleteBackward();
                                            else if (k == KeyCode.ENTER) model.insertNewline();
                                            else if (k >= 32 && k < 127) model.insertChar((char) k);
                                            rev.set(rev.get() + 1);   // trigger re-render
                                        }),
                                El.button().x(0).y(270).width(90).height(34)
                                        .onClicked(() -> { model.undo(); rev.set(rev.get() + 1); })
                                        .children(El.label().text("Undo")));
        });

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        Node re = host.rootNode().children().get(1);
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(10); }
        submit(host.frame(null));

        // PERFORMANCE CONTRACT: a cursor move emits ONLY CURSOR_POS, never SPANS.
        ByteBuffer moveDiff = host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.RIGHT) });
        Set<Integer> props = updatedProps(moveDiff, re.id());
        if (!props.contains(PropId.CURSOR_POS))
            throw new AssertionError("cursor move must emit CURSOR_POS, got " + props);
        if (props.contains(PropId.SPANS))
            throw new AssertionError("cursor move must NOT rebuild SPANS (perf), got " + props);
        submit(moveDiff);
        if (model.cursorCol() != 1) throw new AssertionError("cursor should be at col 1");

        // typing edits the buffer (spans legitimately change)
        String before = model.text();
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), 'X') }));
        if (!model.text().equals(before.substring(0, 1) + "X" + before.substring(1)))
            throw new AssertionError("insert X at col1 failed: " + model.text());
        // undo restores
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.BACKSPACE) }));
        if (!model.text().equals(before)) throw new AssertionError("backspace should restore");

        // selection overlay (programmatic extend) emits SELECTION_RECTS
        model.moveCursor(0, 0, false);
        model.moveCursor(0, 6, true);
        rev.set(rev.get() + 1);
        ByteBuffer selDiff = host.frame(null);
        Set<Integer> selProps = updatedProps(selDiff, re.id());
        if (!selProps.contains(PropId.SELECTION_RECTS))
            throw new AssertionError("selection must emit SELECTION_RECTS, got " + selProps);
        submit(selDiff);
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(10); }

        if (System.getProperty("codeeditor.hold") != null) {
            for (int i = 0; i < 100000; i++) { pump(host, eventBuf); Thread.sleep(16); }
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CodeEditorExample (cursor move = CURSOR_POS only, no SPANS rebuild; edit/undo/selection)");
    }

    /** Flatten the model's per-line token spans (+ newline spans) into a SPANS blob. */
    private static byte[] buildSpans(EditorModel m) {
        List<String> texts = new ArrayList<>();
        List<Integer> argbs = new ArrayList<>(), sizes = new ArrayList<>(), flags = new ArrayList<>();
        for (int l = 0; l < m.lineCount(); l++) {
            for (EditorModel.Span sp : m.lineSpans(l)) {
                texts.add(sp.text); argbs.add(sp.argb); sizes.add(SIZE); flags.add(sp.flags);
            }
            if (l < m.lineCount() - 1) {
                texts.add("\n"); argbs.add(0xFFCDD6F4); sizes.add(SIZE); flags.add(0);
            }
        }
        if (texts.isEmpty()) { texts.add(" "); argbs.add(0xFFCDD6F4); sizes.add(SIZE); flags.add(0); }
        int n = texts.size();
        int[] a = new int[n], sz = new int[n], fl = new int[n];
        for (int i = 0; i < n; i++) { a[i] = argbs.get(i); sz[i] = sizes.get(i); fl[i] = flags.get(i); }
        return io.lvjb.runtime.Display.spans(texts.toArray(new String[0]), a, sz, fl);
    }

    /** Set of prop ids UPDATEd on nodeId in a batch diff (null-safe). */
    private static Set<Integer> updatedProps(ByteBuffer batch, int nodeId) {
        Set<Integer> out = new HashSet<>();
        if (batch == null) return out;
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort(); int vt = b.get();
                    if (id == nodeId) out.add(prop);
                    if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else b.getInt();
                }
            } else if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 3) { }
            else break;
        }
        return out;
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
}