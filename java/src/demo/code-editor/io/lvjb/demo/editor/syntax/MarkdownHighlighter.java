package io.lvjb.demo.editor.syntax;

import io.lvjb.demo.editor.EditorModel;
import io.lvjb.demo.editor.SyntaxHighlighter;
import io.lvjb.ui.FontSpec;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Stateful Markdown syntax highlighter supporting both Dark+ and Light+ palettes:
 * <ul>
 *   <li>Cross-line fenced code blocks ({@code ```...```}, carry = 1).</li>
 *   <li>ATX headings ({@code # .. ######}) in bold accent/keyword color.</li>
 *   <li>Blockquotes ({@code > ...}) in italic comment color.</li>
 *   <li>List bullets ({@code -}, {@code *}, {@code +}, {@code 1.}) and task checkboxes.</li>
 *   <li>Inline code ({@code `...`}), bold ({@code **...**}), italic ({@code *...*}),
 *       and Markdown links/images ({@code [text](url)}).</li>
 * </ul>
 */
public final class MarkdownHighlighter implements SyntaxHighlighter {
    private final SyntaxPalette p;

    public MarkdownHighlighter() { this(SyntaxPalette.DARK); }
    public MarkdownHighlighter(SyntaxPalette palette) { this.p = palette == null ? SyntaxPalette.DARK : palette; }

    @Override
    public List<EditorModel.Span> highlight(String line) {
        return highlightStateful(line, 0).spans;
    }

    @Override
    public Highlighted highlightStateful(String line, int carryIn) {
        if (line == null || line.isEmpty()) {
            return new Highlighted(Collections.singletonList(new EditorModel.Span(" ", p.text, 0)), carryIn);
        }
        String trimmed = line.trim();

        // Fenced code block delimiter (``` or ~~~)
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            int nextCarry = (carryIn == 1) ? 0 : 1;
            return new Highlighted(
                    Collections.singletonList(new EditorModel.Span(line, p.preproc, FontSpec.BOLD)),
                    nextCarry);
        }
        // Inside fenced code block
        if (carryIn == 1) {
            return new Highlighted(
                    Collections.singletonList(new EditorModel.Span(line, p.string, 0)),
                    1);
        }

        // Horizontal rule (---, ***, ___)
        if (isHorizontalRule(trimmed)) {
            return new Highlighted(
                    Collections.singletonList(new EditorModel.Span(line, p.comment, 0)),
                    0);
        }

        // ATX Heading (# .. ######)
        int lead = leadingSpaces(line);
        if (lead < line.length() && line.charAt(lead) == '#') {
            int h = lead;
            while (h < line.length() && line.charAt(h) == '#' && h - lead < 6) h++;
            if (h == line.length() || line.charAt(h) == ' ') {
                List<EditorModel.Span> out = new ArrayList<>();
                if (lead > 0) out.add(new EditorModel.Span(line.substring(0, lead), p.text, 0));
                out.add(new EditorModel.Span(line.substring(lead, h), p.control, FontSpec.BOLD));
                if (h < line.length()) {
                    out.add(new EditorModel.Span(line.substring(h), p.keyword, FontSpec.BOLD));
                }
                return new Highlighted(out, 0);
            }
        }

        // Blockquote (> ...)
        if (lead < line.length() && line.charAt(lead) == '>') {
            return new Highlighted(
                    Collections.singletonList(new EditorModel.Span(line, p.comment, FontSpec.ITALIC)),
                    0);
        }

        // Table divider/row (| ... |)
        if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
            List<EditorModel.Span> out = new ArrayList<>();
            int i = 0, n = line.length();
            while (i < n) {
                int bar = line.indexOf('|', i);
                if (bar < 0) {
                    highlightInline(line.substring(i), out);
                    break;
                }
                if (bar > i) highlightInline(line.substring(i, bar), out);
                out.add(new EditorModel.Span("|", p.control, 0));
                i = bar + 1;
            }
            return new Highlighted(out, 0);
        }

        // List bullets / task lists + inline formatting
        List<EditorModel.Span> out = new ArrayList<>();
        int pos = 0;
        int bulletEnd = matchListPrefix(line, lead);
        if (bulletEnd > lead) {
            if (lead > 0) out.add(new EditorModel.Span(line.substring(0, lead), p.text, 0));
            out.add(new EditorModel.Span(line.substring(lead, bulletEnd), p.control, FontSpec.BOLD));
            pos = bulletEnd;
        }
        highlightInline(line.substring(pos), out);
        if (out.isEmpty()) out.add(new EditorModel.Span(line, p.text, 0));
        return new Highlighted(out, 0);
    }

    private void highlightInline(String s, List<EditorModel.Span> out) {
        int n = s.length(), i = 0;
        StringBuilder plain = new StringBuilder();
        while (i < n) {
            char c = s.charAt(i);
            // Inline code `...`
            if (c == '`') {
                int close = s.indexOf('`', i + 1);
                if (close > i) {
                    flushPlain(plain, out);
                    out.add(new EditorModel.Span(s.substring(i, close + 1), p.string, 0));
                    i = close + 1;
                    continue;
                }
            }
            // Bold **...**
            if (c == '*' && i + 1 < n && s.charAt(i + 1) == '*') {
                int close = s.indexOf("**", i + 2);
                if (close > i + 1) {
                    flushPlain(plain, out);
                    out.add(new EditorModel.Span(s.substring(i, close + 2), p.type, FontSpec.BOLD));
                    i = close + 2;
                    continue;
                }
            }
            // Italic *...*
            if (c == '*' && (i + 1 < n && s.charAt(i + 1) != ' ' && s.charAt(i + 1) != '*')) {
                int close = s.indexOf('*', i + 1);
                if (close > i + 1) {
                    flushPlain(plain, out);
                    out.add(new EditorModel.Span(s.substring(i, close + 1), p.variable, FontSpec.ITALIC));
                    i = close + 1;
                    continue;
                }
            }
            // Link / image [text](url) or ![alt](url)
            if ((c == '[' || (c == '!' && i + 1 < n && s.charAt(i + 1) == '['))) {
                int openB = (c == '!') ? i + 1 : i;
                int closeB = s.indexOf(']', openB + 1);
                if (closeB > openB && closeB + 1 < n && s.charAt(closeB + 1) == '(') {
                    int closeP = s.indexOf(')', closeB + 2);
                    if (closeP > closeB + 1) {
                        flushPlain(plain, out);
                        out.add(new EditorModel.Span(s.substring(i, closeB + 1), p.tag, FontSpec.BOLD));
                        out.add(new EditorModel.Span(s.substring(closeB + 1, closeP + 1), p.number, 4 /* underline */));
                        i = closeP + 1;
                        continue;
                    }
                }
            }
            plain.append(c);
            i++;
        }
        flushPlain(plain, out);
    }

    private void flushPlain(StringBuilder plain, List<EditorModel.Span> out) {
        if (plain.length() > 0) {
            out.add(new EditorModel.Span(plain.toString(), p.text, 0));
            plain.setLength(0);
        }
    }

    private static int leadingSpaces(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
        return i;
    }

    private static boolean isHorizontalRule(String trimmed) {
        if (trimmed.length() < 3) return false;
        char c = trimmed.charAt(0);
        if (c != '-' && c != '*' && c != '_') return false;
        for (int i = 1; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch != c && ch != ' ') return false;
        }
        return true;
    }

    private static int matchListPrefix(String line, int lead) {
        int n = line.length();
        if (lead >= n) return lead;
        char c = line.charAt(lead);
        if ((c == '-' || c == '*' || c == '+') && lead + 1 < n && line.charAt(lead + 1) == ' ') {
            int end = lead + 2;
            if (end + 4 <= n && line.charAt(end) == '[' && line.charAt(end + 2) == ']' && line.charAt(end + 3) == ' ') {
                char chk = line.charAt(end + 1);
                if (chk == ' ' || chk == 'x' || chk == 'X') return end + 4;
            }
            return end;
        }
        if (Character.isDigit(c)) {
            int j = lead;
            while (j < n && Character.isDigit(line.charAt(j))) j++;
            if (j + 1 < n && line.charAt(j) == '.' && line.charAt(j + 1) == ' ') return j + 2;
        }
        return lead;
    }
}
