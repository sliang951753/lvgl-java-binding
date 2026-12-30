package io.lvjb.demo.editor.syntax;

import io.lvjb.demo.editor.EditorModel;
import io.lvjb.demo.editor.EditorModel.Span;
import io.lvjb.demo.editor.SyntaxHighlighter;
import io.lvjb.demo.editor.SyntaxHighlighter.Highlighted;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lesson 162: cross-line block-comment highlighting. The stateful contract carries an
 * "inside block comment" state from line to line; the model maintains the carry chain.
 */
class BlockCommentTest {
    private static boolean allComment(List<Span> spans) {
        for (Span s : spans) if (s.argb != DarkPlus.COMMENT) return false;
        return true;
    }

    @Test void javaBlockCommentCarriesAcrossLines() {
        JavaHighlighter h = new JavaHighlighter();
        Highlighted l0 = h.highlightStateful("int x; /* start", 0);
        assertEquals(1, l0.carry);                       // block left open
        Highlighted l1 = h.highlightStateful("middle text", 1);
        assertEquals(1, l1.carry);
        assertTrue(allComment(l1.spans));                // whole line is comment
        Highlighted l2 = h.highlightStateful("end */ int y;", 1);
        assertEquals(0, l2.carry);                       // block closed
        assertEquals(DarkPlus.COMMENT, l2.spans.get(0).argb);   // "end */" comment
        // after the close, "int" is a keyword again (not comment)
        boolean sawKeyword = false;
        for (Span s : l2.spans) if (s.text.equals("int") && s.argb == DarkPlus.KEYWORD) sawKeyword = true;
        assertTrue(sawKeyword, "code after */ must be highlighted normally");
    }

    @Test void singleLineBlockDoesNotCarry() {
        JavaHighlighter h = new JavaHighlighter();
        Highlighted r = h.highlightStateful("/* a */ int b;", 0);
        assertEquals(0, r.carry);
    }

    @Test void modelColorsEveryLineOfBlock() {
        EditorModel m = EditorModel.of("/* a\nb\nc */ int d;", new JavaHighlighter());
        assertTrue(allComment(m.lineSpans(1)), "middle line must be fully comment");
        assertEquals(DarkPlus.COMMENT, m.lineSpans(2).get(0).argb);   // "c */" comment
        // line 0 opens with code then comment
        assertEquals(DarkPlus.COMMENT, m.lineSpans(0).get(m.lineSpans(0).size() - 1).argb);
    }

    @Test void htmlCommentCarriesAcrossLines() {
        HtmlHighlighter h = new HtmlHighlighter();
        Highlighted l0 = h.highlightStateful("<!-- start", 0);
        assertEquals(1, l0.carry);
        Highlighted l1 = h.highlightStateful("still comment", 1);
        assertTrue(allComment(l1.spans));
        Highlighted l2 = h.highlightStateful("done --> <p>", 1);
        assertEquals(0, l2.carry);
        assertEquals(DarkPlus.COMMENT, l2.spans.get(0).argb);
    }

    @Test void shellHasNoBlockCarry() {
        ShellHighlighter h = new ShellHighlighter();
        assertEquals(0, h.highlightStateful("# a comment", 0).carry);
        assertEquals(0, h.highlightStateful("echo hi", 0).carry);
    }

    @Test void editingBlockPropagatesCarry() {
        // line 1 is inside a block opened on line 0; closing the block on line 0 must
        // re-color line 1 back to normal code on the next read.
        EditorModel m = EditorModel.of("/*\nint x;\n*/", new JavaHighlighter());
        assertTrue(allComment(m.lineSpans(1)), "line 1 inside block");
        // delete the opening "/*" on line 0 -> line 1 becomes code again
        m.setCursor(0, 0, false);
        m.deleteBackward();                              // no-op at col 0 line 0 (guard)
        m.setCursor(0, 2, false);
        m.deleteBackward(); m.deleteBackward();          // remove "/*"
        boolean code = false;
        for (Span s : m.lineSpans(1)) if (s.argb == DarkPlus.KEYWORD) code = true;
        assertTrue(code, "after removing /*, line 1 'int' must be a keyword");
    }

    @Test void statelessHighlightStillWorks() {
        // backward compat: highlight(line) == highlightStateful(line, 0).spans
        JavaHighlighter h = new JavaHighlighter();
        List<Span> a = h.highlight("int x; // c");
        List<Span> b = h.highlightStateful("int x; // c", 0).spans;
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) { assertEquals(a.get(i).argb, b.get(i).argb); }
    }
}