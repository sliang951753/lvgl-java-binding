package io.lvjb.demo.editor;

import io.lvjb.demo.editor.EditorState.Doc;
import io.lvjb.demo.editor.EditorState.ProblemItem;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Pure-Java real-time lightweight static analyzer for open documents (replaces mock
 * diagnostic entries in the Bottom Drawer PROBLEMS tab). Checks:
 * <ul>
 *   <li>Unmatched braces / parentheses / brackets (error)</li>
 *   <li>TODO / FIXME markers (warning)</li>
 *   <li>Very long lines &gt; 140 chars (warning)</li>
 * </ul>
 */
public final class DocumentAnalyzer {
    private DocumentAnalyzer() {}

    public static List<ProblemItem> analyze(List<Doc> docs) {
        List<ProblemItem> out = new ArrayList<>();
        if (docs == null) return out;
        for (Doc d : docs) {
            analyzeDoc(d, out);
            if (out.size() >= 40) break;
        }
        return out;
    }

    private static void analyzeDoc(Doc d, List<ProblemItem> out) {
        EditorModel m = d.model;
        int lines = Math.min(m.lineCount(), 2000);
        Deque<int[]> stack = new ArrayDeque<>(); // {char, line, col}
        boolean checkBrackets = "Java".equals(d.lang) || "C++".equals(d.lang) || "Python".equals(d.lang);

        for (int l = 0; l < lines && out.size() < 40; l++) {
            String text = m.lineText(l);
            int todoIdx = text.indexOf("TODO");
            if (todoIdx < 0) todoIdx = text.indexOf("FIXME");
            if (todoIdx >= 0) {
                out.add(new ProblemItem("warning", d.name, l, todoIdx, "Task marker found: " + text.substring(todoIdx).trim()));
            }
            if (text.length() > 140) {
                out.add(new ProblemItem("warning", d.name, l, 140, "Line exceeds 140 characters (" + text.length() + ")"));
            }
            if (!checkBrackets) continue;

            boolean inStr = false;
            char strCh = 0;
            for (int c = 0; c < text.length(); c++) {
                char ch = text.charAt(c);
                if (inStr) {
                    if (ch == '\\') { c++; continue; }
                    if (ch == strCh) inStr = false;
                    continue;
                }
                if (ch == '/' && c + 1 < text.length() && text.charAt(c + 1) == '/') break;
                if (ch == '#' && "Python".equals(d.lang)) break;
                if (ch == '"' || ch == '\'') { inStr = true; strCh = ch; continue; }
                if (ch == '{' || ch == '(' || ch == '[') {
                    stack.push(new int[]{ch, l, c});
                } else if (ch == '}' || ch == ')' || ch == ']') {
                    if (stack.isEmpty() || !matches((char) stack.peek()[0], ch)) {
                        out.add(new ProblemItem("error", d.name, l, c, "Unexpected closing '" + ch + "'"));
                    } else {
                        stack.pop();
                    }
                }
            }
        }
        while (!stack.isEmpty() && out.size() < 40) {
            int[] open = stack.pop();
            out.add(new ProblemItem("error", d.name, open[1], open[2], "Unclosed '" + (char) open[0] + "'"));
        }
    }

    private static boolean matches(char open, char close) {
        return (open == '{' && close == '}')
                || (open == '(' && close == ')')
                || (open == '[' && close == ']');
    }
}
