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
    @Override
    public List<Span> highlight(String line) {
        List<Span> out = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        int i = 0, n = line.length();
        while (i < n) {
            if (line.startsWith("<!--", i)) {
                flush(out, plain);
                int end = line.indexOf("-->", i + 4);
                int j = end < 0 ? n : end + 3;
                out.add(new Span(line.substring(i, j), DarkPlus.COMMENT, 2)); i = j;
            } else if (line.charAt(i) == '<') {
                flush(out, plain);
                int j = i + 1;
                boolean closing = j < n && line.charAt(j) == '/';
                if (closing) j++;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '-' || line.charAt(j) == '_')) j++;
                out.add(new Span(line.substring(i, j), DarkPlus.TAG, closing ? 0 : 1)); // <tag or </tag
                while (j < n && line.charAt(j) != '>') {
                    char c = line.charAt(j);
                    if (c == '"' || c == '\'') {
                        int k = j + 1; while (k < n && line.charAt(k) != c) k++; k = Math.min(k + 1, n);
                        out.add(new Span(line.substring(j, k), DarkPlus.STRING, 0)); j = k;
                    } else if (Character.isLetter(c) || c == '_' || c == '-') {
                        int k = j; while (k < n && (Character.isLetterOrDigit(line.charAt(k)) || line.charAt(k) == '_' || line.charAt(k) == '-' || line.charAt(k) == ':')) k++;
                        out.add(new Span(line.substring(j, k), DarkPlus.VARIABLE, 0)); j = k;
                    } else {
                        out.add(new Span(String.valueOf(c), DarkPlus.TEXT, 0)); j++;
                    }
                }
                if (j < n) { out.add(new Span(">", DarkPlus.TAG, 0)); j++; }
                i = j;
            } else {
                plain.append(line.charAt(i)); i++;
            }
        }
        flush(out, plain);
        if (out.isEmpty()) out.add(new Span(" ", DarkPlus.TEXT, 0));
        return out;
    }

    private static void flush(List<Span> out, StringBuilder plain) {
        if (plain.length() > 0) { out.add(new Span(plain.toString(), DarkPlus.TEXT, 0)); plain.setLength(0); }
    }
}