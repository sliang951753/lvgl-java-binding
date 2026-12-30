package io.lvjb.demo.editor.syntax;

import io.lvjb.demo.editor.EditorModel.Span;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Lesson 156: per-language highlighter contracts (VSCode Dark+ token colors). */
class SyntaxHighlighterTest {
    private static boolean has(List<Span> spans, String text, int argb) {
        for (Span s : spans) if (s.text.equals(text) && s.argb == argb) return true;
        return false;
    }
    private static boolean hasComment(List<Span> spans) {
        for (Span s : spans) if (s.argb == DarkPlus.COMMENT && s.flags == 2) return true;
        return false;
    }

    @Test void javaKeywordsTypesStringsComments() {
        List<Span> s = new JavaHighlighter().highlight("public String s = \"hi\"; // note");
        assertTrue(has(s, "public", DarkPlus.KEYWORD));
        assertTrue(has(s, "String", DarkPlus.TYPE));
        assertTrue(has(s, "\"hi\"", DarkPlus.STRING));
        assertTrue(hasComment(s));
    }

    @Test void cppPreprocessorAndKeywords() {
        List<Span> inc = new CppHighlighter().highlight("#include <iostream>");
        assertEquals(DarkPlus.PREPROC, inc.get(0).argb);          // whole line purple
        List<Span> s = new CppHighlighter().highlight("int count = 0; // total");
        assertTrue(has(s, "int", DarkPlus.KEYWORD));
        assertTrue(has(s, "0", DarkPlus.NUMBER));
        assertTrue(hasComment(s));
    }

    @Test void shellCommentAndVariable() {
        List<Span> s = new ShellHighlighter().highlight("echo $BUILD_DIR # build");
        assertTrue(hasComment(s));                                 // # comment
        boolean var = false;
        for (Span sp : s) if (sp.text.contains("$BUILD_DIR") && sp.argb == DarkPlus.VARIABLE) var = true;
        assertTrue(var);
        assertTrue(has(new ShellHighlighter().highlight("if [ -d x ]; then"), "if", DarkPlus.CONTROL));
    }

    @Test void pythonKeywordDecoratorComment() {
        List<Span> s = new PythonHighlighter().highlight("def add(self): # count");
        assertTrue(has(s, "def", DarkPlus.KEYWORD));
        assertTrue(hasComment(s));
        List<Span> d = new PythonHighlighter().highlight("@staticmethod");
        assertEquals(DarkPlus.DECORATOR, d.get(0).argb);
        assertTrue(has(new PythonHighlighter().highlight("return None"), "return", DarkPlus.CONTROL));
    }

    @Test void htmlTagsAttributesStringsComments() {
        List<Span> s = new HtmlHighlighter().highlight("<a href=\"https://x.com\">link</a>");
        assertTrue(has(s, "<a", DarkPlus.TAG));
        assertTrue(has(s, "href", DarkPlus.VARIABLE));
        assertTrue(has(s, "\"https://x.com\"", DarkPlus.STRING));
        List<Span> c = new HtmlHighlighter().highlight("<!-- note -->");
        assertEquals(DarkPlus.COMMENT, c.get(0).argb);
    }

    @Test void everyHighlighterCoversWholeLine() {
        String line = "public int x = 42; // hi";
        for (io.lvjb.demo.editor.SyntaxHighlighter h : new io.lvjb.demo.editor.SyntaxHighlighter[]{
                new JavaHighlighter(), new CppHighlighter(), new ShellHighlighter(),
                new PythonHighlighter(), new HtmlHighlighter(), io.lvjb.demo.editor.SyntaxHighlighter.PLAIN}) {
            List<Span> s = h.highlight(line);
            assertFalse(s.isEmpty());
            StringBuilder sb = new StringBuilder();
            for (Span sp : s) sb.append(sp.text);
            assertEquals(line, sb.toString());   // spans reconstruct the line exactly
        }
    }
}