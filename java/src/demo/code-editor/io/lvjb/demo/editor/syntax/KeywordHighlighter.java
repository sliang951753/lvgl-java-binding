package io.lvjb.demo.editor.syntax;

import io.lvjb.demo.editor.EditorModel.Span;
import io.lvjb.demo.editor.SyntaxHighlighter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Lesson 156: a reusable, stateless per-line highlighter for keyword-based languages
 * (Java, C/C++, Python, shell). Subclasses supply keyword/type sets and comment style;
 * the shared scanner handles line/block comments, strings, numbers, identifiers,
 * preprocessor lines, {@code $variables} (shell) and {@code @decorators} (Python).
 *
 * <p>Per-line and stateless by design (matches {@link SyntaxHighlighter}); multi-line
 * block comments are colored only within the line that opens them — a deliberate
 * limitation of the line-oriented contract, adequate for a syntax-highlighting demo.
 */
public class KeywordHighlighter implements SyntaxHighlighter {
    protected Set<String> keywords = Collections.emptySet();
    protected Set<String> types = Collections.emptySet();
    protected Set<String> control = Collections.emptySet();   // purple control-flow keywords
    protected String lineComment = "//";        // null to disable
    protected String blockStart = "/*", blockEnd = "*/";  // null to disable
    protected String preprocPrefix = null;      // line-start prefix colored wholly (C/C++ "#")
    protected boolean dollarVars = false;       // shell $VAR / ${...}
    protected boolean decorators = false;       // python @name

    protected int cText = DarkPlus.TEXT, cKw = DarkPlus.KEYWORD, cControl = DarkPlus.CONTROL,
            cType = DarkPlus.TYPE, cStr = DarkPlus.STRING, cComment = DarkPlus.COMMENT,
            cNum = DarkPlus.NUMBER, cPreproc = DarkPlus.PREPROC, cVar = DarkPlus.VARIABLE,
            cDecorator = DarkPlus.DECORATOR;

    /** Apply a Dark+ or Light+ {@link SyntaxPalette} and return {@code this}. */
    public KeywordHighlighter withPalette(SyntaxPalette p) {
        if (p == null) return this;
        cText = p.text; cKw = p.keyword; cControl = p.control; cType = p.type;
        cStr = p.string; cComment = p.comment; cNum = p.number; cPreproc = p.preproc;
        cVar = p.variable; cDecorator = p.decorator;
        return this;
    }

    @Override
    public List<Span> highlight(String line) { return highlightStateful(line, 0).spans; }

    /**
     * Lesson 162: stateful scan carrying block-comment state across lines. {@code carryIn==1}
     * means the line opens inside an unterminated {@code blockStart..blockEnd} comment; the
     * leading text up to {@code blockEnd} is comment, then normal scanning resumes. A block
     * opened but not closed on this line yields {@code carry==1} for the next line.
     */
    @Override
    public Highlighted highlightStateful(String line, int carryIn) {
        List<Span> out = new ArrayList<>();
        int i = 0, n = line.length();
        StringBuilder plain = new StringBuilder();
        boolean inBlock = carryIn == 1 && blockStart != null;
        if (inBlock) {
            int end = blockEnd == null ? -1 : line.indexOf(blockEnd, 0);
            int j = end < 0 ? n : end + blockEnd.length();
            String seg = line.substring(0, j);
            out.add(new Span(seg.isEmpty() ? " " : seg, cComment, 2));
            i = j; inBlock = end < 0;
        }
        if (!inBlock && i == 0 && preprocPrefix != null && line.trim().startsWith(preprocPrefix)) {
            out.add(new Span(line.isEmpty() ? " " : line, cPreproc, 0));
            return new Highlighted(out, 0);
        }
        while (i < n) {
            char ch = line.charAt(i);
            // line comment
            if (lineComment != null && line.startsWith(lineComment, i)) {
                flush(out, plain); out.add(new Span(line.substring(i), cComment, 2)); i = n;
            }
            // block comment (may span lines)
            else if (blockStart != null && line.startsWith(blockStart, i)) {
                flush(out, plain);
                int end = line.indexOf(blockEnd, i + blockStart.length());
                int j = end < 0 ? n : end + blockEnd.length();
                out.add(new Span(line.substring(i, j), cComment, 2)); i = j;
                if (end < 0) inBlock = true;   // left open -> carry to next line
            }
            // string
            else if (ch == '"' || ch == '\'' || ch == '`') {
                flush(out, plain);
                int j = i + 1;
                while (j < n && line.charAt(j) != ch) { if (line.charAt(j) == '\\') j++; j++; }
                j = Math.min(j + 1, n);
                out.add(new Span(line.substring(i, j), cStr, 0)); i = j;
            }
            // shell variable
            else if (dollarVars && ch == '$' && i + 1 < n
                    && (Character.isLetterOrDigit(line.charAt(i + 1)) || line.charAt(i + 1) == '{' || line.charAt(i + 1) == '_')) {
                flush(out, plain);
                int j = i + 1;
                if (line.charAt(j) == '{') { while (j < n && line.charAt(j) != '}') j++; j = Math.min(j + 1, n); }
                else { while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) j++; }
                out.add(new Span(line.substring(i, j), cVar, 0)); i = j;
            }
            // python decorator
            else if (decorators && ch == '@' && i + 1 < n && Character.isLetter(line.charAt(i + 1))) {
                flush(out, plain);
                int j = i + 1; while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_' || line.charAt(j) == '.')) j++;
                out.add(new Span(line.substring(i, j), cDecorator, 0)); i = j;
            }
            // number
            else if (Character.isDigit(ch)) {
                flush(out, plain);
                int j = i; while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '.' || line.charAt(j) == '_')) j++;
                out.add(new Span(line.substring(i, j), cNum, 0)); i = j;
            }
            // identifier / keyword
            else if (Character.isLetter(ch) || ch == '_') {
                int j = i; while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) j++;
                String w = line.substring(i, j);
                if (control.contains(w)) { flush(out, plain); out.add(new Span(w, cControl, 1)); }
                else if (keywords.contains(w)) { flush(out, plain); out.add(new Span(w, cKw, 1)); }
                else if (types.contains(w)) { flush(out, plain); out.add(new Span(w, cType, 0)); }
                else plain.append(w);
                i = j;
            }
            else { plain.append(ch); i++; }
        }
        flush(out, plain);
        if (out.isEmpty()) out.add(new Span(" ", cText, 0));
        return new Highlighted(out, inBlock ? 1 : 0);
    }

    private void flush(List<Span> out, StringBuilder plain) {
        if (plain.length() > 0) { out.add(new Span(plain.toString(), cText, 0)); plain.setLength(0); }
    }

    protected static Set<String> set(String... words) {
        return new java.util.HashSet<>(java.util.Arrays.asList(words));
    }
}