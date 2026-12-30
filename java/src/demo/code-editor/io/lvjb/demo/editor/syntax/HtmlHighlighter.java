package io.lvjb.demo.editor.syntax;

import io.lvjb.demo.editor.EditorModel.Span;
import io.lvjb.demo.editor.SyntaxHighlighter;

import java.util.ArrayList;
import java.util.List;

/**
 * Lesson 156: HTML syntax highlighting (VSCode Dark+). Tag names blue, attribute
 * names light blue, quoted attribute values orange, {@code <!-- comments -->} green
 * italic, plain text the default foreground. Per-line/stateless like the others.
 */
public final class HtmlHighlighter implements SyntaxHighlighter {
    private final SyntaxPalette p;

    public HtmlHighlighter() { this(SyntaxPalette.DARK); }
    public HtmlHighlighter(SyntaxPalette palette) { this.p = palette != null ? palette : SyntaxPalette.DARK; }

    @Override
    public List<Span> highlight(String line) { return highlightStateful(line, 0).spans; }

    /** Lesson 162: carry {@code <!-- ... -->} comment state across lines. */
    @Override
    public Highlighted highlightStateful(String line, int carryIn) {
        List<Span> out = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        int i = 0, n = line.length();
        boolean inBlock = carryIn == 1;
        if (inBlock) {
            int end = line.indexOf("-->", 0);
            int j = end < 0 ? n : end + 3;
            String seg = line.substring(0, j);
            out.add(new Span(seg.isEmpty() ? " " : seg, p.comment, 2));
            i = j; inBlock = end < 0;
        }
        while (i < n) {
            if (line.startsWith("<!--", i)) {
                flush(out, plain);
                int end = line.indexOf("-->", i + 4);
                int j = end < 0 ? n : end + 3;
                out.add(new Span(line.substring(i, j), p.comment, 2)); i = j;
                if (end < 0) inBlock = true;
            } else if (line.charAt(i) == '<') {
                flush(out, plain);
                int j = i + 1;
                boolean closing = j < n && line.charAt(j) == '/';
                if (closing) j++;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '-' || line.charAt(j) == '_')) j++;
                out.add(new Span(line.substring(i, j), p.tag, closing ? 0 : 1)); // <tag or </tag
                while (j < n && line.charAt(j) != '>') {
                    char c = line.charAt(j);
                    if (c == '"' || c == '\'') {
                        int k = j + 1; while (k < n && line.charAt(k) != c) k++; k = Math.min(k + 1, n);
                        out.add(new Span(line.substring(j, k), p.string, 0)); j = k;
                    } else if (Character.isLetter(c) || c == '_' || c == '-') {
                        int k = j; while (k < n && (Character.isLetterOrDigit(line.charAt(k)) || line.charAt(k) == '_' || line.charAt(k) == '-' || line.charAt(k) == ':')) k++;
                        out.add(new Span(line.substring(j, k), p.variable, 0)); j = k;
                    } else {
                        out.add(new Span(String.valueOf(c), p.text, 0)); j++;
                    }
                }
                if (j < n) { out.add(new Span(">", p.tag, 0)); j++; }
                i = j;
            } else {
                plain.append(line.charAt(i)); i++;
            }
        }
        flush(out, plain);
        if (out.isEmpty()) out.add(new Span(" ", p.text, 0));
        return new Highlighted(out, inBlock ? 1 : 0);
    }

    private void flush(List<Span> out, StringBuilder plain) {
        if (plain.length() > 0) { out.add(new Span(plain.toString(), p.text, 0)); plain.setLength(0); }
    }
}