package io.lvjb.demo.editor;

import io.lvjb.runtime.Display;
import io.lvjb.runtime.PropId;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** B4 (lesson 145): EditorModel logic + cursor/selection wire + tokenizer-cache perf. */
class EditorModelTest {
    private static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }

    @Test void insertDeleteNewline() {
        EditorModel m = EditorModel.of("ab\ncd");
        m.moveCursor(0, 2, false);          // end of "ab"
        m.insertChar('X');
        assertEquals("abX\ncd", m.text());
        assertEquals(0, m.cursorLine()); assertEquals(3, m.cursorCol());
        m.deleteBackward();
        assertEquals("ab\ncd", m.text());
        m.insertNewline();
        assertEquals("ab\n\ncd", m.text());
        assertEquals(1, m.cursorLine()); assertEquals(0, m.cursorCol());
        m.deleteBackward();                 // join back
        assertEquals("ab\ncd", m.text());
        assertEquals(0, m.cursorLine()); assertEquals(2, m.cursorCol());
    }

    @Test void cursorClamp() {
        EditorModel m = EditorModel.of("abc\nde");
        m.moveCursor(0, 99, false);
        assertEquals(3, m.cursorCol());     // clamped to line length
        m.moveCursor(99, 0, false);
        assertEquals(1, m.cursorLine());
        m.moveCursor(-99, 0, false);
        assertEquals(0, m.cursorLine());
    }

    @Test void readOnlyBlocksEditsButAllowsNavigation() {
        EditorModel m = EditorModel.of("hello\nworld");
        m.setCursor(0, 5, false);
        m.setReadOnly(true);
        assertTrue(m.isReadOnly());
        m.insertChar('x');                 // blocked
        m.deleteBackward();                // blocked
        m.insertNewline();                 // blocked
        assertEquals("hello", m.lineText(0));
        assertEquals(2, m.lineCount());
        m.moveCursor(1, 0, false);         // navigation still works
        assertEquals(1, m.cursorLine());
        m.setReadOnly(false);
        m.insertChar('!');                 // editable again
        assertEquals("world!", m.lineText(1));
    }

    @Test void setCursorAbsoluteAndSelection() {
        EditorModel m = EditorModel.of("hello\nworld\nfoo");
        m.setCursor(1, 3, false);                 // tap places cursor, collapses selection
        assertEquals(1, m.cursorLine());
        assertEquals(3, m.cursorCol());
        assertFalse(m.hasSelection());
        m.setCursor(1, 5, true);                  // extend from anchor -> selection
        assertTrue(m.hasSelection());
        assertEquals(1, m.selectionRects().size());
        m.setCursor(99, 99, false);               // clamped to last line / length
        assertEquals(2, m.cursorLine());
        assertEquals(3, m.cursorCol());
        assertFalse(m.hasSelection());
    }

    @Test void selectionRectsSingleAndMultiLine() {
        EditorModel m = EditorModel.of("hello\nworld");
        m.moveCursor(0, 1, false);          // col 1
        m.moveCursor(0, 3, true);           // +3 -> col 4, select "ell"
        assertTrue(m.hasSelection());
        List<int[]> r = m.selectionRects();
        assertEquals(1, r.size());
        assertArrayEquals(new int[]{0, 1, 4}, r.get(0));
        // multi-line selection: line0 col2 -> line1 col3
        EditorModel m2 = EditorModel.of("hello\nworld");
        m2.moveCursor(0, 2, false);         // col 2
        m2.moveCursor(1, 1, true);          // line1, col 2+1=3
        List<int[]> r2 = m2.selectionRects();
        assertEquals(2, r2.size());
        assertArrayEquals(new int[]{0, 2, 5}, r2.get(0));
        assertArrayEquals(new int[]{1, 0, 3}, r2.get(1));
    }

    @Test void undoRedoCoalesce() {
        EditorModel m = EditorModel.of("");
        m.insertChar('a'); m.insertChar('b'); m.insertChar('c');   // coalesced into one edit
        assertEquals("abc", m.text());
        m.endCoalesce();
        m.insertChar('!');
        assertEquals("abc!", m.text());
        m.undo();                            // removes '!'
        assertEquals("abc", m.text());
        m.undo();                            // removes coalesced "abc"
        assertEquals("", m.text());
        m.redo();
        assertEquals("abc", m.text());
        m.redo();
        assertEquals("abc!", m.text());
    }

    @Test void deleteSelection() {
        EditorModel m = EditorModel.of("hello\nworld");
        m.moveCursor(0, 2, false);          // col 2
        m.moveCursor(1, 1, true);           // line1 col 3 -> selects "llo\nwor"
        assertTrue(m.deleteSelection());
        assertEquals("held", m.text());     // "he" + "ld"
        assertFalse(m.hasSelection());
    }

    @Test void tokenizerCacheOnlyRetokenizesChangedLine() {
        EditorModel m = EditorModel.of("int a = 1;\nint b = 2;\nint c = 3;");
        m.lineSpans(0); m.lineSpans(1); m.lineSpans(2);
        int base = m.tokenizeCalls();
        assertEquals(3, base);               // each line tokenized once
        m.lineSpans(0); m.lineSpans(1); m.lineSpans(2);
        assertEquals(base, m.tokenizeCalls());   // cache hits, no re-tokenize
        // edit line 1 only -> only line 1 re-tokenizes
        m.moveCursor(1, 0, false);
        m.insertChar('x');
        m.lineSpans(0); m.lineSpans(1); m.lineSpans(2);
        assertEquals(base + 1, m.tokenizeCalls());
    }

    @Test void tokenizerHighlights() {
        // lesson 156: highlighting is pluggable; Java rules live in io.lvjb.demo.editor.syntax (VSCode Dark+).
        EditorModel m = EditorModel.of("public class Demo { String s = \"hi\"; } // note",
                new io.lvjb.demo.editor.syntax.JavaHighlighter());
        List<EditorModel.Span> spans = m.lineSpans(0);
        boolean kw = false, str = false, comment = false, type = false;
        for (EditorModel.Span sp : spans) {
            if (sp.text.equals("public") && sp.argb == io.lvjb.demo.editor.syntax.DarkPlus.KEYWORD && sp.flags == 1) kw = true;
            if (sp.text.equals("String") && sp.argb == io.lvjb.demo.editor.syntax.DarkPlus.TYPE) type = true;
            if (sp.text.equals("\"hi\"") && sp.argb == io.lvjb.demo.editor.syntax.DarkPlus.STRING) str = true;
            if (sp.text.startsWith("//") && sp.argb == io.lvjb.demo.editor.syntax.DarkPlus.COMMENT && sp.flags == 2) comment = true;
        }
        assertTrue(kw); assertTrue(type); assertTrue(str); assertTrue(comment);
    }

    @Test void highlighterIsPluggableAndDefaultsToPlain() {
        // default model = plain (one neutral span); a supplied highlighter colors tokens.
        EditorModel plain = EditorModel.of("public int x;");
        assertEquals(1, plain.lineSpans(0).size());
        assertEquals(io.lvjb.demo.editor.SyntaxHighlighter.PLAIN.highlight("public int x;").get(0).argb,
                plain.lineSpans(0).get(0).argb);
        EditorModel java = EditorModel.of("public int x;", new io.lvjb.demo.editor.syntax.JavaHighlighter());
        assertTrue(java.lineSpans(0).size() > 1);   // keyword split out
    }

    @Test void cursorPosBytes() {
        byte[] b = Display.cursorPos(3, 7, true, 18);
        assertEquals(8, b.length);
        ByteBuffer bb = le(b);
        assertEquals(3, bb.getShort()); assertEquals(7, bb.getShort());
        assertEquals(1, bb.getShort()); assertEquals(18, bb.getShort());
        assertFalse(bb.hasRemaining());
        assertEquals(0, le(Display.cursorPos(0, 0, false, 16)).getShort(4));
    }

    @Test void selectionRectsBytes() {
        byte[] b = Display.selectionRects(new int[][]{{0, 1, 4}, {1, 0, 3}});
        assertEquals(2 + 12, b.length);
        ByteBuffer bb = le(b);
        assertEquals(2, bb.getShort());
        assertEquals(0, bb.getShort()); assertEquals(1, bb.getShort()); assertEquals(4, bb.getShort());
        assertEquals(1, bb.getShort()); assertEquals(0, bb.getShort()); assertEquals(3, bb.getShort());
        assertFalse(bb.hasRemaining());
        assertEquals(2, Display.selectionRects(new int[0][]).length);   // empty clears
    }

    @Test void cursorSelectionWireAppended() {
        assertEquals(178, PropId.CURSOR_POS);
        assertEquals(179, PropId.SELECTION_RECTS);
    }
}