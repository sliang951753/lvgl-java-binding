package io.lvjb.demo.editor;

import io.lvjb.ui.EditorModel;
import io.lvjb.ui.RichEditController;
import io.lvjb.ui.SyntaxHighlighter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Lesson 158: pure immutable UI state snapshot for the VSCode editor (MVI model).
 *
 * <p>Views receive a read-only {@code EditorState} and cannot mutate any field; all
 * updates flow through {@link EditorStore#dispatch(EditorIntent)} (UDF/MVI, guideline
 * Rules 1–4). The snapshot carries every observable field — open documents, active tab,
 * menu, toggles, and per-document cursor/scroll — so a new snapshot automatically
 * triggers recomposition with <em>no manual revision bump in the view</em>.
 *
 * <p>Each {@link Doc} wraps the performant domain buffer ({@link EditorModel}) and scroll
 * handle ({@link RichEditController}) owned by the Store, plus immutable cursor/scroll
 * projections the view reads for display. The buffer text itself is read from the model
 * during render; the reducer refreshes the projections and {@code editSeq} after edits.
 */
public final class EditorState {

    /** One open document: domain buffer/scroll + immutable observable projections. */
    public static final class Doc {
        public final String name, lang;
        public final SyntaxHighlighter hl;
        public final EditorModel model;          // domain buffer (Store-owned)
        public final RichEditController ctl;     // domain scroll (Store-owned)
        public final int cursorLine, cursorCol, scrollLine;
        public final long editSeq;               // buffer mutation count (reducer-managed)

        Doc(String name, String lang, SyntaxHighlighter hl, EditorModel model, RichEditController ctl,
            int cursorLine, int cursorCol, int scrollLine, long editSeq) {
            this.name = name; this.lang = lang; this.hl = hl; this.model = model; this.ctl = ctl;
            this.cursorLine = cursorLine; this.cursorCol = cursorCol; this.scrollLine = scrollLine;
            this.editSeq = editSeq;
        }
        Doc withCursor(int line, int col, int scroll, long seq) {
            return new Doc(name, lang, hl, model, ctl, line, col, scroll, seq);
        }
    }

    public final List<Doc> docs;          // unmodifiable, in tab order
    public final int active;              // active tab index, -1 when none open
    public final boolean sidebarVisible;
    public final boolean keyboardVisible;
    public final boolean readOnly;
    public final boolean selecting;       // long-press drag selection in progress
    public final String openMenu;         // null, or "File"/"Edit"/"Selection"/"View"/...
    public final int activity;            // 0 explorer, 1 search, 2 git, 3 run, 4 extensions
    public final String toast;            // transient status message (e.g. "Saved Main.java"), null otherwise
    public final boolean gotoLineVisible; // Go to Line modal open
    public final String gotoLineText;     // digits typed in the Go to Line modal
    public final boolean aboutVisible;    // About modal open
    public final String bottomPanel;      // null, "output" (Run) or "terminal"
    public final String panelText;        // content shown in the bottom panel
    public final long rev;                // reducer revision (distinct snapshot per dispatch)

    private EditorState(Builder b) {
        this.docs = Collections.unmodifiableList(new ArrayList<>(b.docs));
        this.active = b.active;
        this.sidebarVisible = b.sidebarVisible;
        this.keyboardVisible = b.keyboardVisible;
        this.readOnly = b.readOnly;
        this.selecting = b.selecting;
        this.openMenu = b.openMenu;
        this.activity = b.activity;
        this.toast = b.toast;
        this.gotoLineVisible = b.gotoLineVisible;
        this.gotoLineText = b.gotoLineText;
        this.aboutVisible = b.aboutVisible;
        this.bottomPanel = b.bottomPanel;
        this.panelText = b.panelText;
        this.rev = b.rev;
    }

    public static EditorState initial() { return new Builder().build(); }

    /** The active document, or null when no tab is open. */
    public Doc activeDoc() { return active >= 0 && active < docs.size() ? docs.get(active) : null; }

    Builder toBuilder() {
        Builder b = new Builder();
        b.docs = new ArrayList<>(docs);
        b.active = active;
        b.sidebarVisible = sidebarVisible;
        b.keyboardVisible = keyboardVisible;
        b.readOnly = readOnly;
        b.selecting = selecting;
        b.openMenu = openMenu;
        b.activity = activity;
        b.toast = toast;
        b.gotoLineVisible = gotoLineVisible;
        b.gotoLineText = gotoLineText;
        b.aboutVisible = aboutVisible;
        b.bottomPanel = bottomPanel;
        b.panelText = panelText;
        b.rev = rev;
        return b;
    }

    static final class Builder {
        List<Doc> docs = new ArrayList<>();
        int active = -1;
        boolean sidebarVisible = true;
        boolean keyboardVisible = false;
        boolean readOnly = false;
        boolean selecting = false;
        String openMenu = null;
        int activity = 0;
        String toast = null;
        boolean gotoLineVisible = false;
        String gotoLineText = "";
        boolean aboutVisible = false;
        String bottomPanel = null;
        String panelText = "";
        long rev = 0;
        Builder() {}
        EditorState build() { return new EditorState(this); }
    }
}