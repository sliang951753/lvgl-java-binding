package io.lvjb.demo.editor;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontMetrics;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.syntax.CppHighlighter;
import io.lvjb.syntax.DarkPlus;
import io.lvjb.syntax.HtmlHighlighter;
import io.lvjb.syntax.JavaHighlighter;
import io.lvjb.syntax.PythonHighlighter;
import io.lvjb.syntax.ShellHighlighter;
import io.lvjb.ui.EditorModel;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.KeyCode;
import io.lvjb.ui.RichEditController;
import io.lvjb.ui.RichEditView;
import io.lvjb.ui.State;
import io.lvjb.ui.SyntaxHighlighter;
import io.lvjb.ui.VirtualKeyboard;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Lesson 156: a VSCode-styled code editor built on the generic RichEdit framework.
 *
 * <p>Layout mirrors VSCode (Dark+): title bar, left activity bar, explorer side bar,
 * editor group with a tab bar, the RichEdit (gutter + code), and a blue status bar.
 * The explorer lists one sample file per supported language — Java, C/C++, shell,
 * HTML, Python — and clicking a file swaps the buffer and its pluggable
 * {@link SyntaxHighlighter}. The framework editor ({@code io.lvjb.ui}) is language-
 * agnostic; all coloring lives in {@code io.lvjb.syntax} (Plan A extraction).
 *
 * <p>Keys: arrows/HOME/END navigate (auto-scroll), type/backspace/enter edit.
 * Status-bar buttons toggle the optional native keyboard and read-only mode.
 * Run: {@code java -Djava.library.path=build/cm-sdl -cp build/classes:build/demo-classes
 * io.lvjb.demo.editor.CodeEditorApp}; CI: {@code DEMO_SELFTEST=1 -Dlvjb.demo.frames=3}.
 */
public final class CodeEditorApp {
    private static final int SIZE = 16, GUTTER = 56;
    private static final int TITLE_H = 30, ACT_W = 48, SIDE_W = 210, TAB_H = 36, STATUS_H = 22;
    private static final int KB_H = 200;

    /** One explorer entry: a file name, its language label, highlighter and source. */
    private static final class EditorFile {
        final String name, lang; final SyntaxHighlighter hl; final String source;
        EditorFile(String name, String lang, SyntaxHighlighter hl, String source) {
            this.name = name; this.lang = lang; this.hl = hl; this.source = source;
        }
    }

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int W = Integer.getInteger("lvjb.demo.width", 1280);
        int H = Integer.getInteger("lvjb.demo.height", 720);
        int editorX = ACT_W + SIDE_W, editorY = TITLE_H + TAB_H;
        int editorW = W - editorX, contentW = editorW - GUTTER;
        int baseVpH = H - editorY - STATUS_H;

        NativeBridge.loadLibrary();
        NativeBridge.start(W, H, "VSCode — lvjb RichEdit");
        String dir = System.getProperty("lvjb.maple.dir", "assets/fonts");
        FontRegistry fonts = new FontRegistry();
        fonts.register("mono", dir + "/MapleMono-Regular.ttf")
             .register("mono-bold", dir + "/MapleMono-Bold.ttf")
             .register("mono-italic", dir + "/MapleMono-Italic.ttf")
             .register("mono-bolditalic", dir + "/MapleMono-BoldItalic.ttf");
        ByteBuffer cfg = fonts.collectDiff();
        if (cfg != null) RuntimePump.submit(cfg);

        StateStore store = new StateStore();
        store.setTheme(0xFF007ACC, 0xFF4EC9B0, true, 16);
        EventDispatcher dispatcher = new EventDispatcher();

        EditorFile[] files = sampleFiles();
        EditorModel[] models = new EditorModel[files.length];
        for (int i = 0; i < files.length; i++) models[i] = EditorModel.of(files[i].source, files[i].hl);

        RichEditController ctl = new RichEditController();
        ctl.bg = DarkPlus.EDITOR_BG; ctl.gutterBg = DarkPlus.EDITOR_BG;
        ctl.text = DarkPlus.TEXT; ctl.gutterText = DarkPlus.LINENUM;
        VirtualKeyboard kb = new VirtualKeyboard();
        State<Integer> current = State.of(0);
        State<Integer> rev = State.of(0);
        State<Boolean> readOnly = State.of(false);
        State<Boolean> pulling = State.of(true);
        State<Integer> kbTargetId = State.of(0);

        El.IntHandler keyHandler = k -> {
            EditorModel m = models[current.get()];
            if (k == KeyCode.ESC) { kb.visible.set(false); return; }
            int vc = RichEditView.visibleCount(baseVpH, ctl.lineHeight);
            if (k == KeyCode.LEFT) m.moveCursor(0, -1, false);
            else if (k == KeyCode.RIGHT) m.moveCursor(0, 1, false);
            else if (k == KeyCode.UP) m.moveCursor(-1, 0, false);
            else if (k == KeyCode.DOWN) m.moveCursor(1, 0, false);
            else if (k == KeyCode.BACKSPACE) m.deleteBackward();
            else if (k == KeyCode.ENTER) m.insertNewline();
            else if (k == KeyCode.HOME) m.moveCursor(-m.lineCount(), 0, false);
            else if (k == KeyCode.END) m.moveCursor(m.lineCount(), 0, false);
            else if (k >= 32 && k < 127) m.insertChar((char) k);
            ctl.scrollToLine(RichEditView.scrollToCursor(ctl.scrollLine(), m.cursorLine(), m.lineCount(), vc));
            rev.set(rev.get() + 1);
        };
        ctl.onTap = (x, y) -> {
            EditorModel m = models[current.get()];
            int[] p = RichEditView.pointerToPosition(ctl, m, baseVpH, x, y);
            m.setCursor(p[0], p[1], false); rev.set(rev.get() + 1);
        };
        ctl.onLongPress = (x, y) -> {
            EditorModel m = models[current.get()];
            int[] p = RichEditView.pointerToPosition(ctl, m, baseVpH, x, y);
            m.setCursor(p[0], p[1], false); ctl.selecting.set(true); rev.set(rev.get() + 1);
        };
        ctl.onPressing = (x, y) -> {
            if (!ctl.selecting.get()) return;
            EditorModel m = models[current.get()];
            int[] p = RichEditView.pointerToPosition(ctl, m, baseVpH, x, y);
            m.setCursor(p[0], p[1], true); rev.set(rev.get() + 1);
        };
        ctl.onReleased = (x, y) -> { if (ctl.selecting.get()) { ctl.selecting.set(false); rev.set(rev.get() + 1); } };

        Host host = new Host(store, dispatcher, () -> {
            current.get(); rev.get(); readOnly.get(); pulling.get();
            kb.visible.get(); kbTargetId.get(); ctl.scrollLineState().get();
            int ci = current.get();
            EditorModel m = models[ci];
            m.setReadOnly(readOnly.get());
            boolean kbOn = kb.visible.get();
            int vpH = kbOn ? baseVpH - KB_H - 10 : baseVpH;
            El editor = RichEditView.render(ctl, m, SIZE, vpH, GUTTER, contentW,
                    pulling.get() ? SIZE : 0, keyHandler).x(editorX).y(editorY);

            List<El> kids = new ArrayList<>();
            kids.add(titleBar(W));
            kids.add(activityBar(H));
            kids.add(sideBar(files, current, ctl, models, rev, H));
            kids.add(tabBar(files[ci], editorX, editorW));
            kids.add(editor);
            kids.add(statusBar(m, files[ci], readOnly, kb, W, H, rev));
            if (kbOn) kids.add(kb.render(editorW, KB_H, kbTargetId.get()));
            return El.box().width(W).height(H).bgColor(DarkPlus.EDITOR_BG).padAll(0)
                    .borderWidth(0).scrollable(false).children(kids.toArray(new El[0]));
        });

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(64 * EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        // lesson 156: capture the editor node via ref (no structural navigation)
        if (ctl.editorNode == null) throw new AssertionError("editorNode ref not captured");
        kbTargetId.set(ctl.editorNode.id());
        FontMetrics fm = pollMetrics(host, eventBuf, ctl.editorNode.id());
        if (fm == null || fm.advance <= 0 || fm.lineHeight < SIZE)
            throw new AssertionError("FONT_METRICS pull failed: " + (fm == null ? "null" : fm.advance + "/" + fm.lineHeight));
        ctl.lineHeight = fm.lineHeight; ctl.advance = fm.advance;
        pulling.set(false); rev.set(rev.get() + 1);
        submit(host.frame(null));
        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(10); }

        if (selftest) runSelfTest(host, eventBuf, files, models, current, ctl, readOnly, kb, rev, fm);

        System.out.println("VSCODE RUNNING");
        int frame = 0;
        while (maxFrames <= 0 || frame < maxFrames) { frame++; pump(host, eventBuf); Thread.sleep(16); }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CodeEditorApp (VSCode layout, 5-language pluggable highlighting, "
                + "native keyboard, read-only, metrics " + fm.advance + "/" + fm.lineHeight + ")");
    }

    // --- VSCode chrome -------------------------------------------------------
    private static El titleBar(int W) {
        return El.box().x(0).y(0).width(W).height(TITLE_H).bgColor(DarkPlus.TITLEBAR_BG)
                .borderWidth(0).padAll(0).scrollable(false)
                .children(El.label().text("Visual Studio Code  -  lvjb RichEdit")
                        .textColor(0xFFCCCCCC).fontSize(16).align(io.lvjb.generated.LvAlign.CENTER));
    }

    private static El activityBar(int H) {
        String[] icons = {"Files", "Search", "Git", "Run", "Ext"};
        List<El> col = new ArrayList<>();
        for (int i = 0; i < icons.length; i++) {
            boolean sel = i == 0;
            col.add(El.box().x(0).y(i * 48).width(ACT_W).height(48)
                    .bgColor(sel ? DarkPlus.SIDEBAR_BG : DarkPlus.ACTIVITY_BG).borderWidth(0).padAll(0)
                    .children(El.label().text(icons[i]).fontSize(12)
                            .textColor(sel ? 0xFFFFFFFF : 0xFF858585).align(io.lvjb.generated.LvAlign.CENTER)));
        }
        return El.box().x(0).y(TITLE_H).width(ACT_W).height(H - TITLE_H - STATUS_H)
                .bgColor(DarkPlus.ACTIVITY_BG).borderWidth(0).padAll(0).scrollable(false)
                .children(col.toArray(new El[0]));
    }

    private static El sideBar(EditorFile[] files, State<Integer> current, RichEditController ctl,
                              EditorModel[] models, State<Integer> rev, int H) {
        List<El> col = new ArrayList<>();
        col.add(El.label().x(12).y(8).text("EXPLORER").textColor(0xFFBBBBBB).fontSize(12));
        col.add(El.label().x(12).y(28).text("LVJB-EDITOR").textColor(0xFF858585).fontSize(12));
        for (int i = 0; i < files.length; i++) {
            final int idx = i;
            boolean sel = current.get() == i;
            col.add(El.button().x(0).y(50 + i * 26).width(SIDE_W).height(26)
                    .bgColor(sel ? 0xFF37373D : DarkPlus.SIDEBAR_BG).borderWidth(0).radius(0).padAll(0)
                    .onClicked(() -> {
                        current.set(idx); ctl.scrollToLine(0);
                        models[idx].setCursor(0, 0, false); rev.set(rev.get() + 1);
                    })
                    .children(El.label().text((sel ? "> " : "   ") + files[i].name)
                            .textColor(sel ? 0xFFFFFFFF : 0xFFCCCCCC).fontSize(12)
                            .align(io.lvjb.generated.LvAlign.LEFT_MID)));
        }
        return El.box().x(ACT_W).y(TITLE_H).width(SIDE_W).height(H - TITLE_H - STATUS_H)
                .bgColor(DarkPlus.SIDEBAR_BG).borderWidth(0).padAll(0).scrollable(false)
                .children(col.toArray(new El[0]));
    }

    private static El tabBar(EditorFile f, int editorX, int editorW) {
        return El.box().x(editorX).y(TITLE_H).width(editorW).height(TAB_H)
                .bgColor(DarkPlus.TAB_IDLE_BG).borderWidth(0).padAll(0).scrollable(false)
                .children(El.box().x(0).y(0).width(220).height(TAB_H).bgColor(DarkPlus.TAB_ACTIVE_BG)
                        .borderWidth(0).padAll(0)
                        .children(El.label().text("  " + f.name + "  |  " + f.lang)
                                .textColor(0xFFFFFFFF).fontSize(12).align(io.lvjb.generated.LvAlign.LEFT_MID)));
    }

    private static El statusBar(EditorModel m, EditorFile f, State<Boolean> readOnly,
                                VirtualKeyboard kb, int W, int H, State<Integer> rev) {
        int y = H - STATUS_H;
        String left = "  Ln " + (m.cursorLine() + 1) + ", Col " + (m.cursorCol() + 1)
                + "    " + f.lang + "    UTF-8    Spaces: 4" + (readOnly.get() ? "    READ-ONLY" : "");
        return El.box().x(0).y(y).width(W).height(STATUS_H).bgColor(DarkPlus.STATUSBAR_BG)
                .borderWidth(0).padAll(0).scrollable(false)
                .children(
                        El.label().x(0).y(0).text(left).textColor(0xFFFFFFFF).fontSize(12)
                                .align(io.lvjb.generated.LvAlign.LEFT_MID),
                        El.button().x(W - 180).y(0).width(80).height(STATUS_H).bgColor(DarkPlus.STATUSBAR_BG)
                                .borderWidth(0).radius(0).padAll(0)
                                .onClicked(() -> kb.visible.set(!kb.visible.get()))
                                .children(El.label().text("Keyboard").textColor(0xFFFFFFFF).fontSize(12)
                                        .align(io.lvjb.generated.LvAlign.CENTER)),
                        El.button().x(W - 95).y(0).width(90).height(STATUS_H).bgColor(DarkPlus.STATUSBAR_BG)
                                .borderWidth(0).radius(0).padAll(0)
                                .onClicked(() -> readOnly.set(!readOnly.get()))
                                .children(El.label().text(readOnly.get() ? "Edit mode" : "Read-only")
                                        .textColor(0xFFFFFFFF).fontSize(12).align(io.lvjb.generated.LvAlign.CENTER)));
    }

    // --- CI selftest ---------------------------------------------------------
    private static void runSelfTest(Host host, ByteBuffer buf, EditorFile[] files, EditorModel[] models,
                                    State<Integer> current, RichEditController ctl, State<Boolean> readOnly,
                                    VirtualKeyboard kb, State<Integer> rev, FontMetrics fm) throws Exception {
        int reId = ctl.editorNode.id();
        // each language highlights distinctly (pluggable highlighter wired per file)
        for (int i = 0; i < files.length; i++) {
            current.set(i); submit(host.frame(null));
            for (int k = 0; k < 4; k++) { pump(host, buf); Thread.sleep(10); }
            EditorModel m = models[i];
            boolean colored = false;
            for (int l = 0; l < m.lineCount(); l++)
                for (EditorModel.Span sp : m.lineSpans(l))
                    if (sp.argb != DarkPlus.TEXT) colored = true;
            if (!colored) throw new AssertionError("no highlighting for " + files[i].lang);
        }
        // switching files swaps the buffer
        current.set(0); submit(host.frame(null));
        String javaFirst = models[0].lineText(0);
        current.set(3); submit(host.frame(null));
        for (int k = 0; k < 4; k++) { pump(host, buf); Thread.sleep(10); }
        if (models[3].lineText(0).equals(javaFirst)) throw new AssertionError("file switch must swap buffer");
        // edit on the current file
        current.set(0); models[0].setCursor(0, 0, false); submit(host.frame(null));
        submit(host.frame(new EventRecord[]{ keyRecord(reId, 'Z') }));
        if (models[0].lineText(0).charAt(0) != 'Z') throw new AssertionError("edit failed");
        submit(host.frame(new EventRecord[]{ keyRecord(reId, KeyCode.BACKSPACE) }));
        // read-only blocks edits
        readOnly.set(true); submit(host.frame(null));
        for (int k = 0; k < 3; k++) { pump(host, buf); Thread.sleep(10); }
        String before = models[0].lineText(0);
        submit(host.frame(new EventRecord[]{ keyRecord(reId, 'q') }));
        if (!models[0].lineText(0).equals(before)) throw new AssertionError("read-only must block edits");
        readOnly.set(false); submit(host.frame(null));
        // optional keyboard show / ESC hide
        kb.visible.set(true); submit(host.frame(null));
        for (int k = 0; k < 5; k++) { pump(host, buf); Thread.sleep(10); }
        if (!kb.visible.get()) throw new AssertionError("keyboard should show");
        submit(host.frame(new EventRecord[]{ keyRecord(reId, KeyCode.ESC) }));
        if (kb.visible.get()) throw new AssertionError("ESC must hide keyboard");
        submit(host.frame(null));
        for (int k = 0; k < 5; k++) { pump(host, buf); Thread.sleep(10); }
        current.set(0); rev.set(rev.get() + 1); submit(host.frame(null));
    }

    // --- pump helpers (mirror CodeEditorDemo) --------------------------------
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
    private static void pump(Host host, ByteBuffer buf) {
        int n = NativeBridge.pollEvents(buf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(buf, n) : null;
        submit(host.frame(rs));
    }
    private static void submit(ByteBuffer b) { if (b != null) RuntimePump.submit(b); }
    private static EventRecord keyRecord(int nodeId, int key) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT).putShort((short) io.lvjb.generated.LvEventCode.KEY)
         .putInt(nodeId).putInt(1).putInt(key).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    // --- sample files (one per language) -------------------------------------
    private static EditorFile[] sampleFiles() {
        return new EditorFile[]{
            new EditorFile("Main.java", "Java", new JavaHighlighter(),
                "package demo;\n\nimport java.util.List;\nimport java.util.ArrayList;\n\n"
                + "public class Main {\n    private final List<String> items = new ArrayList<>();\n"
                + "    private int count = 0;\n\n    public int add(String label) {\n"
                + "        // store the label and bump the counter\n"
                + "        items.add(label);\n        count = count + 1;\n"
                + "        if (count > 10) { return -1; }\n        return count;\n    }\n\n"
                + "    public static void main(String[] args) {\n"
                + "        Main m = new Main();\n        System.out.println(m.add(\"hi\"));\n    }\n}\n"),
            new EditorFile("main.cpp", "C++", new CppHighlighter(),
                "#include <iostream>\n#include <vector>\n#include <string>\n\n"
                + "// A tiny C++ program\nint main(int argc, char** argv) {\n"
                + "    std::vector<std::string> items;\n    int count = 0;\n"
                + "    for (int i = 0; i < 5; ++i) {\n        items.push_back(\"item\");\n"
                + "        count += 1;\n    }\n    /* print the total */\n"
                + "    std::cout << \"count = \" << count << std::endl;\n    return 0;\n}\n"),
            new EditorFile("build.sh", "Shell", new ShellHighlighter(),
                "#!/usr/bin/env bash\n# Build the project\nset -euo pipefail\n\n"
                + "ROOT=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\nBUILD_DIR=\"${ROOT}/build\"\n"
                + "echo \"Building in $BUILD_DIR\"\n\nif [ ! -d \"$BUILD_DIR\" ]; then\n"
                + "    mkdir -p \"$BUILD_DIR\"\nfi\n\ncd \"$BUILD_DIR\"\ncmake .. && make -j4\n"
                + "for target in all test; do\n    make \"$target\"\ndone\n\n"
                + "export PATH=\"$BUILD_DIR/bin:$PATH\"\necho \"Done: ${BUILD_DIR}\"\n"),
            new EditorFile("index.html", "HTML", new HtmlHighlighter(),
                "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n"
                + "    <meta charset=\"UTF-8\">\n    <title>lvjb editor</title>\n"
                + "    <link rel=\"stylesheet\" href=\"style.css\">\n</head>\n"
                + "<body>\n    <!-- main content -->\n    <h1 class=\"title\">Hello</h1>\n"
                + "    <p id=\"intro\">A VSCode-style editor.</p>\n"
                + "    <a href=\"https://example.com\">link</a>\n"
                + "    <script src=\"app.js\"></script>\n</body>\n</html>\n"),
            new EditorFile("main.py", "Python", new PythonHighlighter(),
                "#!/usr/bin/env python3\n\"\"\"A tiny Python module.\"\"\"\nimport os\n"
                + "from pathlib import Path\n\n\nclass Counter:\n    def __init__(self):\n"
                + "        self.count = 0\n\n    def add(self, label: str) -> int:\n"
                + "        # store and count\n        self.count += 1\n"
                + "        if self.count > 10:\n            return -1\n        return self.count\n\n\n"
                + "@staticmethod\ndef main():\n    c = Counter()\n"
                + "    for i in range(5):\n        c.add(f\"item{i}\")\n"
                + "    print(f\"count = {c.count}\")\n\n\nif __name__ == \"__main__\":\n    main()\n"),
        };
    }
}