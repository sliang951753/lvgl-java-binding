package io.lvjb.demo.editor;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * B4 (lesson 145): a pure-Java code-editor model (Plan A, T2 composite). Java owns
 * the buffer/cursor/selection/undo/tokenizer; the RichEdit (SPAN) widget is only a
 * display + input surface driven via props.
 *
 * <p>Performance design (the hot paths):
 * <ul>
 *   <li>Editing a char re-tokenizes ONLY the changed line (per-line token cache keyed
 *       by content; unchanged lines are cache hits even after index shifts).</li>
 *   <li>The view renders a changed line with {@code SPAN_SET_AT} (one span), never a
 *       full {@code SPANS} rebuild; cursor moves emit only {@code CURSOR_POS}; selection
 *       only {@code SELECTION_RECTS} (C draws the overlay from font metrics).</li>
 *   <li>Undo coalesces consecutive single-char inserts/deletes into one entry.</li>
 * </ul>
 * Undo uses coalesced line-list snapshots (simple + correct; fine for source files —
 * the render/tokenize hot paths above are where incrementalism matters).
 */
public final class EditorModel {
    /** A colored run of text within a line (argb + bold/italic/underline flags). */
    public static final class Span {
        public final String text; public final int argb; public final int flags;
        public Span(String text, int argb, int flags) { this.text = text; this.argb = argb; this.flags = flags; }
    }

    private final ArrayList<StringBuilder> lines = new ArrayList<>();
    private int curLine, curCol;
    private int anchorLine, anchorCol;             // selection anchor (== cursor when collapsed)
    private final Deque<Snapshot> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private boolean coalescing;                    // merge consecutive char edits
    private boolean readOnly;                      // B6: read-only mode blocks edits, allows navigation
    private final Map<Integer, CachedLine> tokenCache = new HashMap<>();
    private int tokenizeCalls;                     // perf counter (actual tokenizations)
    private int carryFrontier = -1;                // lesson 162: highest line with valid block-carry

    private static final class CachedLine { String text; List<Span> spans; int carryIn, carryOut; }
    private static final class Snapshot {
        final ArrayList<String> text; final int cl, cc, al, ac;
        Snapshot(ArrayList<StringBuilder> ls, int cl, int cc, int al, int ac) {
            text = new ArrayList<>(ls.size());
            for (StringBuilder b : ls) text.add(b.toString());
            this.cl = cl; this.cc = cc; this.al = al; this.ac = ac;
        }
    }

    private SyntaxHighlighter highlighter;           // lesson 156: pluggable, language-agnostic

    public EditorModel() { this(SyntaxHighlighter.PLAIN); }
    public EditorModel(SyntaxHighlighter highlighter) {
        this.highlighter = highlighter != null ? highlighter : SyntaxHighlighter.PLAIN;
        lines.add(new StringBuilder());
    }

    /** Swap highlighter (theme or language switch) and invalidate cached spans. */
    public void setHighlighter(SyntaxHighlighter hl) {
        this.highlighter = hl != null ? hl : SyntaxHighlighter.PLAIN;
        tokenCache.clear();
        carryFrontier = -1;
    }

    public static EditorModel of(String source) { return of(source, SyntaxHighlighter.PLAIN); }
    public static EditorModel of(String source, SyntaxHighlighter highlighter) {
        EditorModel m = new EditorModel(highlighter);
        m.lines.clear();
        for (String l : source.split("\n", -1)) m.lines.add(new StringBuilder(l));
        if (m.lines.isEmpty()) m.lines.add(new StringBuilder());
        return m;
    }

    // --- cursor / selection -------------------------------------------------
    public int cursorLine() { return curLine; }
    public int cursorCol() { return curCol; }
    public int lineCount() { return lines.size(); }
    public String lineText(int i) { return lines.get(i).toString(); }
    public boolean hasSelection() { return curLine != anchorLine || curCol != anchorCol; }

    public void moveCursor(int dLine, int dCol, boolean extend) {
        if (!extend) { anchorLine = curLine; anchorCol = curCol; }
        int nl = curLine;
        int nc = curCol;
        if (dLine == 0 && dCol == -1 && curCol == 0 && curLine > 0) {
            nl = curLine - 1;
            nc = lines.get(nl).length();
        } else if (dLine == 0 && dCol == 1 && curCol == lines.get(curLine).length() && curLine + 1 < lines.size()) {
            nl = curLine + 1;
            nc = 0;
        } else {
            nl = clamp(curLine + dLine, 0, lines.size() - 1);
            nc = clamp(curCol + dCol, 0, lines.get(nl).length());
            if (nl != curLine && dCol == 0) nc = clamp(curCol, 0, lines.get(nl).length());
        }
        curLine = nl; curCol = nc;
        if (!extend) { anchorLine = curLine; anchorCol = curCol; }
        coalescing = false;
    }

    /** Move cursor to start of current line (HOME). */
    public void moveToLineStart(boolean extend) { setCursor(curLine, 0, extend); }

    /** Move cursor to end of current line (END). */
    public void moveToLineEnd(boolean extend) { setCursor(curLine, lines.get(curLine).length(), extend); }

    /** Absolute cursor placement (pointer tap / selection). extend keeps the anchor. */
    public void setCursor(int line, int col, boolean extend) {
        int nl = clamp(line, 0, lines.size() - 1);
        int nc = clamp(col, 0, lines.get(nl).length());
        if (!extend) { anchorLine = nl; anchorCol = nc; }
        curLine = nl; curCol = nc;
        coalescing = false;
    }

    /** Selection rectangles {line, c0, c1} for SELECTION_RECTS (empty when collapsed). */
    public List<int[]> selectionRects() {
        List<int[]> out = new ArrayList<>();
        if (!hasSelection()) return out;
        int l0 = curLine, c0 = curCol, l1 = anchorLine, c1 = anchorCol;
        if (l0 > l1 || (l0 == l1 && c0 > c1)) { int t = l0; l0 = l1; l1 = t; t = c0; c0 = c1; c1 = t; }
        for (int l = l0; l <= l1; l++) {
            int start = (l == l0) ? c0 : 0;
            int end = (l == l1) ? c1 : lines.get(l).length();
            if (end > start) out.add(new int[]{l, start, end});
        }
        return out;
    }

    // --- editing ------------------------------------------------------------
    /** B6 (lesson 155): read-only mode — edits become no-ops; cursor navigation still works. */
    public boolean isReadOnly() { return readOnly; }
    public void setReadOnly(boolean ro) { readOnly = ro; }

    public void insertChar(char c) {
        if (readOnly) return;
        if (c == '\n') { insertNewline(); return; }
        beginEdit();
        lines.get(curLine).insert(curCol, c);
        curCol++; anchorLine = curLine; anchorCol = curCol;
        invalidate(curLine);
    }

    /** Insert a multi-character string (indentation, completion, replace) at the cursor. */
    public void insertString(String s) {
        if (readOnly || s == null || s.isEmpty()) return;
        coalescing = false;
        beginEdit();
        if (hasSelection()) deleteSelectionNoUndo();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n') {
                StringBuilder cur = lines.get(curLine);
                String tail = cur.substring(curCol);
                cur.delete(curCol, cur.length());
                lines.add(curLine + 1, new StringBuilder(tail));
                curLine++; curCol = 0;
            } else {
                lines.get(curLine).insert(curCol, c);
                curCol++;
            }
        }
        anchorLine = curLine; anchorCol = curCol;
        invalidateFrom(0);
        coalescing = false;
    }

    /** Delete the character after the cursor (KeyCode.DEL). */
    public void deleteForward() {
        if (readOnly) return;
        if (hasSelection()) { deleteSelection(); return; }
        StringBuilder cur = lines.get(curLine);
        if (curCol < cur.length()) {
            beginEdit();
            cur.deleteCharAt(curCol);
            anchorLine = curLine; anchorCol = curCol;
            invalidate(curLine);
        } else if (curLine + 1 < lines.size()) {
            beginEdit();
            cur.append(lines.get(curLine + 1));
            lines.remove(curLine + 1);
            anchorLine = curLine; anchorCol = curCol;
            invalidateFrom(curLine);
        }
    }

    private void deleteSelectionNoUndo() {
        int l0 = curLine, c0 = curCol, l1 = anchorLine, c1 = anchorCol;
        if (l0 > l1 || (l0 == l1 && c0 > c1)) { int t = l0; l0 = l1; l1 = t; t = c0; c0 = c1; c1 = t; }
        StringBuilder first = lines.get(l0);
        String tail = lines.get(l1).substring(c1);
        first.delete(c0, first.length());
        first.append(tail);
        for (int l = l1; l > l0; l--) lines.remove(l);
        curLine = l0; curCol = c0; anchorLine = l0; anchorCol = c0;
    }

    public void deleteBackward() {
        if (readOnly) return;
        if (curCol > 0) {
            beginEdit();
            lines.get(curLine).deleteCharAt(curCol - 1);
            curCol--; anchorLine = curLine; anchorCol = curCol;
            invalidate(curLine);
        } else if (curLine > 0) {
            beginEdit();
            int prevLen = lines.get(curLine - 1).length();
            lines.get(curLine - 1).append(lines.get(curLine));
            lines.remove(curLine);
            curLine--; curCol = prevLen; anchorLine = curLine; anchorCol = curCol;
            invalidateFrom(curLine);
        }
    }

    public void insertNewline() {
        if (readOnly) return;
        beginEdit();
        StringBuilder cur = lines.get(curLine);
        String tail = cur.substring(curCol);
        cur.delete(curCol, cur.length());
        lines.add(curLine + 1, new StringBuilder(tail));
        curLine++; curCol = 0; anchorLine = curLine; anchorCol = curCol;
        invalidateFrom(curLine - 1);
    }

    /** Delete the selection (or no-op when collapsed); returns true if it deleted. */
    public boolean deleteSelection() {
        if (readOnly) return false;
        if (!hasSelection()) return false;
        beginEdit();
        int l0 = curLine, c0 = curCol, l1 = anchorLine, c1 = anchorCol;
        if (l0 > l1 || (l0 == l1 && c0 > c1)) { int t = l0; l0 = l1; l1 = t; t = c0; c0 = c1; c1 = t; }
        StringBuilder first = lines.get(l0);
        String tail = lines.get(l1).substring(c1);
        first.delete(c0, first.length());
        first.append(tail);
        for (int l = l1; l > l0; l--) lines.remove(l);
        curLine = l0; curCol = c0; anchorLine = l0; anchorCol = c0;
        invalidateFrom(l0);
        return true;
    }

    // --- undo / redo (coalesced) -------------------------------------------
    private void beginEdit() {
        if (!coalescing) { undo.push(new Snapshot(lines, curLine, curCol, anchorLine, anchorCol)); redo.clear(); }
        coalescing = true;
    }
    public void endCoalesce() { coalescing = false; }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }
    public void undo() {
        if (undo.isEmpty()) return;
        redo.push(new Snapshot(lines, curLine, curCol, anchorLine, anchorCol));
        restore(undo.pop()); coalescing = false;
    }
    public void redo() {
        if (redo.isEmpty()) return;
        undo.push(new Snapshot(lines, curLine, curCol, anchorLine, anchorCol));
        restore(redo.pop()); coalescing = false;
    }
    private void restore(Snapshot s) {
        lines.clear();
        for (String t : s.text) lines.add(new StringBuilder(t));
        curLine = s.cl; curCol = s.cc; anchorLine = s.al; anchorCol = s.ac;
        tokenCache.clear();
        carryFrontier = -1;
    }

    // --- tokenizer (per-line, content-cached, block-carry chain) -------------
    private void invalidate(int line) { tokenCache.remove(line); carryFrontier = Math.min(carryFrontier, line - 1); }
    private void invalidateFrom(int line) {
        for (int i = line; i < lines.size(); i++) tokenCache.remove(i);
        carryFrontier = Math.min(carryFrontier, line - 1);
    }
    public int tokenizeCalls() { return tokenizeCalls; }

    /**
     * Lesson 162: advance the block-comment carry chain through {@code line}. Lines whose
     * cached text AND carry-in still match are reused (no re-tokenize); only invalidated or
     * carry-changed lines are re-highlighted. The frontier makes repeated calls O(1) until
     * an edit invalidates a suffix.
     */
    private void ensureComputed(int line) {
        for (int i = carryFrontier + 1; i <= line; i++) {
            String text = lines.get(i).toString();
            int carryIn = (i == 0) ? 0 : tokenCache.get(i - 1).carryOut;
            CachedLine c = tokenCache.get(i);
            if (c == null || !c.text.equals(text) || c.carryIn != carryIn) {
                SyntaxHighlighter.Highlighted h = highlighter.highlightStateful(text, carryIn);
                tokenizeCalls++;
                CachedLine nc = new CachedLine();
                nc.text = text; nc.spans = h.spans; nc.carryIn = carryIn; nc.carryOut = h.carry;
                tokenCache.put(i, nc);
            }
            carryFrontier = i;
        }
    }

    /** Colored spans for a line (cache hit when text and block-carry are unchanged). */
    public List<Span> lineSpans(int line) {
        ensureComputed(line);
        return tokenCache.get(line).spans;
    }

    public String text() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) { if (i > 0) sb.append('\n'); sb.append(lines.get(i)); }
        return sb.toString();
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}