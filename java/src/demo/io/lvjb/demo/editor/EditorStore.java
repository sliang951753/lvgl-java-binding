package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.demo.editor.syntax.CppHighlighter;
import io.lvjb.demo.editor.syntax.HtmlHighlighter;
import io.lvjb.demo.editor.syntax.JavaHighlighter;
import io.lvjb.demo.editor.syntax.PythonHighlighter;
import io.lvjb.demo.editor.syntax.ShellHighlighter;
import io.lvjb.demo.editor.EditorModel;
import io.lvjb.ui.KeyCode;
import io.lvjb.ui.ReadState;
import io.lvjb.demo.editor.RichEditController;
import io.lvjb.demo.editor.RichEditView;
import io.lvjb.ui.State;
import io.lvjb.ui.Store;
import io.lvjb.demo.editor.SyntaxHighlighter;

import java.util.ArrayList;
import java.util.List;

/**
 * Lesson 158: MVI Store for the VSCode editor. Owns the private {@link State}{@code <EditorState>}
 * cell, exposes only {@link ReadState}, and centralizes every invariant inside
 * {@link #dispatch(EditorIntent)}: multi-document open/close/activate, menu actions,
 * read-only gating, and cross-cutting policies (editing/navigation dismiss the open menu;
 * toggling the keyboard closes menus). The performant {@link EditorModel} buffers and
 * {@link RichEditController} scroll handles are domain objects owned here; the immutable
 * snapshot carries their observable projections (guideline Rules 1–6).
 */
public final class EditorStore implements Store<EditorState, EditorIntent> {

    /** A sample explorer entry: name, language label, highlighter, source. */
    public static final class FileEntry {
        public final String name, lang; public final SyntaxHighlighter hl; public final String source;
        FileEntry(String name, String lang, SyntaxHighlighter hl, String source) {
            this.name = name; this.lang = lang; this.hl = hl; this.source = source;
        }
    }

    private final State<EditorState> state = State.of(EditorState.initial());
    private final FileEntry[] files = sampleFiles();
    private int untitledSeq = 0;
    private int fontLineHeight = 0, fontAdvance = 0;   // shared mono metrics (all docs same font)
    private final FileOps fileOps;

    public EditorStore() { this(new InMemoryFileOps()); }
    public EditorStore(FileOps fileOps) { this.fileOps = fileOps; }
    public FileOps fileOps() { return fileOps; }

    @Override public ReadState<EditorState> state() { return state; }
    public FileEntry[] files() { return files; }

    /** Apply the measured monospace grid to every open doc and remember it for new ones. */
    public void setFontMetrics(int lineHeight, int advance) {
        this.fontLineHeight = lineHeight; this.fontAdvance = advance;
        EditorState s = state.peek();
        EditorState.Builder b = s.toBuilder();
        for (Doc d : b.docs) { d.ctl.lineHeight = lineHeight; d.ctl.advance = advance; }
        b.fontLineHeight = lineHeight; b.fontAdvance = advance;   // observable grid drives recomposition
        state.set(b.build());
    }

    @Override
    public void dispatch(EditorIntent intent) {
        if (intent == null) return;
        EditorState s = state.peek();
        EditorState.Builder b = s.toBuilder();

        if (intent instanceof EditorIntent.OpenFile) {
            openFile(b, ((EditorIntent.OpenFile) intent).fileIndex);
            b.openMenu = null;
        } else if (intent instanceof EditorIntent.ActivateTab) {
            int i = ((EditorIntent.ActivateTab) intent).docIndex;
            if (i >= 0 && i < b.docs.size()) { b.active = i; applyReadOnly(b); }
            b.openMenu = null;
        } else if (intent instanceof EditorIntent.CloseTab) {
            closeTab(b, ((EditorIntent.CloseTab) intent).docIndex);
            b.openMenu = null;
        } else if (intent instanceof EditorIntent.Key) {
            handleKey(b, ((EditorIntent.Key) intent).keyCode);
            b.openMenu = null; b.toast = null;
        } else if (intent instanceof EditorIntent.SetCursor) {
            EditorIntent.SetCursor sc = (EditorIntent.SetCursor) intent;
            Doc d = active(b);
            if (d != null) { d.model.setCursor(sc.line, sc.col, sc.extend); syncDoc(b, b.active, false); }
            b.toast = null;
        } else if (intent instanceof EditorIntent.StartSelect) {
            b.selecting = true;
            Doc d = active(b); if (d != null) d.ctl.selecting.set(true);
        } else if (intent instanceof EditorIntent.EndSelect) {
            b.selecting = false;
            Doc d = active(b); if (d != null) d.ctl.selecting.set(false);
        } else if (intent instanceof EditorIntent.ToggleMenu) {
            String name = ((EditorIntent.ToggleMenu) intent).name;
            b.openMenu = name.equals(s.openMenu) ? null : name;
        } else if (intent instanceof EditorIntent.MenuAction) {
            menuAction(b, ((EditorIntent.MenuAction) intent).action);
            b.openMenu = null;
        } else if (intent instanceof EditorIntent.SetActivity) {
            b.activity = ((EditorIntent.SetActivity) intent).index;
            b.sidebarVisible = true;
            b.openMenu = null;
        } else if (intent instanceof EditorIntent.ToggleSidebar) {
            b.sidebarVisible = !s.sidebarVisible; b.openMenu = null;
        } else if (intent instanceof EditorIntent.ToggleKeyboard) {
            b.keyboardVisible = !s.keyboardVisible; b.openMenu = null;
        } else if (intent instanceof EditorIntent.ToggleReadOnly) {
            b.readOnly = !s.readOnly; applyReadOnly(b); b.openMenu = null;
        } else if (intent instanceof EditorIntent.ScrollBy) {
            Doc d = active(b);
            if (d != null) { d.ctl.scrollByLines(((EditorIntent.ScrollBy) intent).lines); syncDoc(b, b.active, false); }
        } else if (intent instanceof EditorIntent.Undo) {
            Doc d = active(b); if (d != null) { d.model.undo(); syncDoc(b, b.active, true); }
            b.openMenu = null;
        } else if (intent instanceof EditorIntent.Redo) {
            Doc d = active(b); if (d != null) { d.model.redo(); syncDoc(b, b.active, true); }
            b.openMenu = null;
        } else if (intent instanceof EditorIntent.MetricsReady) {
            // projections refreshed by main after the FONT_METRICS pull; just recompose
        } else if (intent instanceof EditorIntent.GotoLineInput) {
            String key = ((EditorIntent.GotoLineInput) intent).key;
            if ("back".equals(key)) {
                if (!b.gotoLineText.isEmpty()) b.gotoLineText = b.gotoLineText.substring(0, b.gotoLineText.length() - 1);
            } else if (b.gotoLineText.length() < 6) {
                b.gotoLineText = b.gotoLineText + key;
            }
        } else if (intent instanceof EditorIntent.GotoLineConfirm) {
            Doc d = active(b);
            if (d != null && !b.gotoLineText.isEmpty()) {
                int line;
                try { line = Integer.parseInt(b.gotoLineText); } catch (NumberFormatException e) { line = 1; }
                line = Math.max(1, Math.min(line, d.model.lineCount()));
                d.model.setCursor(line - 1, 0, false);
                int vc = Math.max(1, d.ctl.visibleCount());
                d.ctl.scrollToLine(RichEditView.scrollToCursor(d.ctl.scrollLine(), line - 1, d.model.lineCount(), vc));
                syncDoc(b, b.active, false);
                b.toast = "Ln " + line;
            }
            b.gotoLineVisible = false; b.gotoLineText = "";
        } else if (intent instanceof EditorIntent.DismissDialog) {
            b.gotoLineVisible = false; b.aboutVisible = false; b.gotoLineText = "";
        } else if (intent instanceof EditorIntent.TogglePanel) {
            String which = ((EditorIntent.TogglePanel) intent).which;
            if (which.equals(s.bottomPanel)) { b.bottomPanel = null; }
            else { b.bottomPanel = which; b.panelText = panelContent(b, which); }
        }

        state.set(b.build());
    }

    // --- multi-document management ------------------------------------------
    private void openFile(EditorState.Builder b, int fileIndex) {
        if (fileIndex < 0 || fileIndex >= files.length) return;
        FileEntry f = files[fileIndex];
        for (int i = 0; i < b.docs.size(); i++) {
            if (b.docs.get(i).name.equals(f.name)) { b.active = i; applyReadOnly(b); return; }
        }
        EditorModel m = EditorModel.of(f.source, f.hl);
        m.setReadOnly(b.readOnly);
        RichEditController ctl = new RichEditController();
        ctl.bg = io.lvjb.demo.editor.syntax.DarkPlus.EDITOR_BG; ctl.gutterBg = io.lvjb.demo.editor.syntax.DarkPlus.EDITOR_BG;
        ctl.text = io.lvjb.demo.editor.syntax.DarkPlus.TEXT; ctl.gutterText = io.lvjb.demo.editor.syntax.DarkPlus.LINENUM;
        ctl.lineHeight = fontLineHeight; ctl.advance = fontAdvance;   // shared metrics (0 until measured)
        ctl.showMinimap = true;   // lesson 163: VSCode-style document overview
        ctl.gutterActive = 0xFFFFFFFF;   // active line number clearly brighter
        b.docs.add(new Doc(f.name, f.lang, f.hl, m, ctl, 0, 0, 0, 0));
        b.active = b.docs.size() - 1;
    }

    private void closeTab(EditorState.Builder b, int i) {
        if (i < 0 || i >= b.docs.size()) return;
        b.docs.remove(i);
        if (b.docs.isEmpty()) b.active = -1;
        else b.active = Math.min(b.active >= i ? b.active - 1 : b.active, b.docs.size() - 1);
        if (b.active < 0) b.active = 0;
    }

    private Doc active(EditorState.Builder b) {
        return b.active >= 0 && b.active < b.docs.size() ? b.docs.get(b.active) : null;
    }

    private void applyReadOnly(EditorState.Builder b) {
        Doc d = active(b); if (d != null) d.model.setReadOnly(b.readOnly);
    }

    private void syncDoc(EditorState.Builder b, int i, boolean bufferChanged) {
        Doc d = b.docs.get(i);
        long seq = bufferChanged ? d.editSeq + 1 : d.editSeq;
        b.docs.set(i, d.withCursor(d.model.cursorLine(), d.model.cursorCol(), d.ctl.scrollLine(), seq));
    }

    // --- editing / navigation -----------------------------------------------
    private void handleKey(EditorState.Builder b, int k) {
        Doc d = active(b);
        if (d == null) { if (k == KeyCode.ESC) b.keyboardVisible = false; return; }
        EditorModel m = d.model;
        boolean edited = false;
        if (k == KeyCode.ESC) b.keyboardVisible = false;
        else if (k == KeyCode.LEFT) m.moveCursor(0, -1, false);
        else if (k == KeyCode.RIGHT) m.moveCursor(0, 1, false);
        else if (k == KeyCode.UP) m.moveCursor(-1, 0, false);
        else if (k == KeyCode.DOWN) m.moveCursor(1, 0, false);
        else if (k == KeyCode.BACKSPACE) { m.deleteBackward(); edited = true; }
        else if (k == KeyCode.ENTER) { m.insertNewline(); edited = true; }
        else if (k == KeyCode.HOME) m.moveCursor(-m.lineCount(), 0, false);
        else if (k == KeyCode.END) m.moveCursor(m.lineCount(), 0, false);
        else if (k >= 32 && k < 127) { m.insertChar((char) k); edited = true; }
        int vc = Math.max(1, d.ctl.visibleCount());
        d.ctl.scrollToLine(RichEditView.scrollToCursor(d.ctl.scrollLine(), m.cursorLine(), m.lineCount(), vc));
        syncDoc(b, b.active, edited);
    }

    private void menuAction(EditorState.Builder b, String action) {
        Doc d = active(b);
        switch (action) {
            case "undo": if (d != null) { d.model.undo(); syncDoc(b, b.active, true); } break;
            case "redo": if (d != null) { d.model.redo(); syncDoc(b, b.active, true); } break;
            case "selectAll":
                if (d != null) {
                    int last = d.model.lineCount() - 1;
                    d.model.setCursor(0, 0, false);
                    d.model.setCursor(last, d.model.lineText(last).length(), true);
                    syncDoc(b, b.active, false);
                }
                break;
            case "closeTab": closeTab(b, b.active); break;
            case "closeAll": b.docs.clear(); b.active = -1; break;
            case "newFile": {
                untitledSeq++;
                String name = "Untitled-" + untitledSeq + ".txt";
                EditorModel m = EditorModel.of("", SyntaxHighlighter.PLAIN);
                m.setReadOnly(b.readOnly);
                RichEditController ctl = new RichEditController();
                ctl.bg = io.lvjb.demo.editor.syntax.DarkPlus.EDITOR_BG; ctl.gutterBg = io.lvjb.demo.editor.syntax.DarkPlus.EDITOR_BG;
                ctl.text = io.lvjb.demo.editor.syntax.DarkPlus.TEXT; ctl.gutterText = io.lvjb.demo.editor.syntax.DarkPlus.LINENUM;
        ctl.lineHeight = fontLineHeight; ctl.advance = fontAdvance;   // shared metrics (0 until measured)
        ctl.showMinimap = true;   // lesson 163: VSCode-style document overview
        ctl.gutterActive = 0xFFFFFFFF;   // active line number clearly brighter
                b.docs.add(new Doc(name, "Plain Text", SyntaxHighlighter.PLAIN, m, ctl, 0, 0, 0, 0));
                b.active = b.docs.size() - 1;
                break;
            }
            case "toggleSidebar": b.sidebarVisible = !b.sidebarVisible; break;
            case "toggleKeyboard": b.keyboardVisible = !b.keyboardVisible; break;
            case "toggleReadOnly": b.readOnly = !b.readOnly; applyReadOnly(b); break;
            case "save":
                if (d != null) { fileOps.save(d.name, d.model.text()); b.toast = "Saved " + d.name; }
                break;
            case "gotoLine":
                if (d != null) { b.gotoLineVisible = true; b.gotoLineText = ""; }
                break;
            case "run":
                b.bottomPanel = "output".equals(b.bottomPanel) ? null : "output";
                b.panelText = panelContent(b, "output");
                break;
            case "terminal":
                b.bottomPanel = "terminal".equals(b.bottomPanel) ? null : "terminal";
                b.panelText = panelContent(b, "terminal");
                break;
            case "about": b.aboutVisible = true; break;
            default: break;
        }
    }

    /** Simulated Run output / terminal banner for the bottom panel (demo, no real I/O). */
    private String panelContent(EditorState.Builder b, String which) {
        Doc d = active(b);
        String name = d != null ? d.name : "(no file)";
        String lang = d != null ? d.lang : "Plain Text";
        if ("terminal".equals(which)) {
            return "lvjb-editor:~/workspace$ echo \"Hello from " + name + "\"\n"
                 + "Hello from " + name + "\nlvjb-editor:~/workspace$ ";
        }
        switch (lang) {
            case "Java":   return "> javac " + name + "\n> java demo.Main\nhi\n[Process exited 0]";
            case "C++":    return "> g++ -std=c++17 " + name + " -o main\n> ./main\ncount = 5\n[Process exited 0]";
            case "Shell":  return "> bash " + name + "\nBuilding in /workspace/build\nDone: /workspace/build\n[Process exited 0]";
            case "Python": return "> python3 " + name + "\ncount = 5\n[Process exited 0]";
            case "HTML":   return "> open " + name + "\nServing on http://localhost:8080\n[Process running]";
            default:       return "> run " + name + "\n(no runner for " + lang + ")\n[Process exited 0]";
        }
    }

    // --- sample files (one per language) -------------------------------------
    private static FileEntry[] sampleFiles() {
        return new FileEntry[]{
            new FileEntry("Main.java", "Java", new JavaHighlighter(),
                "package demo;\n\nimport java.util.List;\nimport java.util.ArrayList;\n\n"
                + "public class Main {\n    private final List<String> items = new ArrayList<>();\n"
                + "    private int count = 0;\n\n    public int add(String label) {\n"
                + "        // store the label and bump the counter\n"
                + "        items.add(label);\n        count = count + 1;\n"
                + "        if (count > 10) { return -1; }\n        return count;\n    }\n\n"
                + "    public static void main(String[] args) {\n"
                + "        Main m = new Main();\n        System.out.println(m.add(\"hi\"));\n    }\n}\n"),
            new FileEntry("main.cpp", "C++", new CppHighlighter(),
                "#include <iostream>\n#include <vector>\n#include <string>\n\n"
                + "// A tiny C++ program\nint main(int argc, char** argv) {\n"
                + "    std::vector<std::string> items;\n    int count = 0;\n"
                + "    for (int i = 0; i < 5; ++i) {\n        items.push_back(\"item\");\n"
                + "        count += 1;\n    }\n    /* print the total */\n"
                + "    std::cout << \"count = \" << count << std::endl;\n    return 0;\n}\n"),
            new FileEntry("build.sh", "Shell", new ShellHighlighter(),
                "#!/usr/bin/env bash\n# Build the project\nset -euo pipefail\n\n"
                + "ROOT=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\nBUILD_DIR=\"${ROOT}/build\"\n"
                + "echo \"Building in $BUILD_DIR\"\n\nif [ ! -d \"$BUILD_DIR\" ]; then\n"
                + "    mkdir -p \"$BUILD_DIR\"\nfi\n\ncd \"$BUILD_DIR\"\ncmake .. && make -j4\n"
                + "for target in all test; do\n    make \"$target\"\ndone\n\n"
                + "export PATH=\"$BUILD_DIR/bin:$PATH\"\necho \"Done: ${BUILD_DIR}\"\n"),
            new FileEntry("index.html", "HTML", new HtmlHighlighter(),
                "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n"
                + "    <meta charset=\"UTF-8\">\n    <title>lvjb editor</title>\n"
                + "    <link rel=\"stylesheet\" href=\"style.css\">\n</head>\n"
                + "<body>\n    <!-- main content -->\n    <h1 class=\"title\">Hello</h1>\n"
                + "    <p id=\"intro\">A VSCode-style editor.</p>\n"
                + "    <a href=\"https://example.com\">link</a>\n"
                + "    <script src=\"app.js\"></script>\n</body>\n</html>\n"),
            new FileEntry("main.py", "Python", new PythonHighlighter(),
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