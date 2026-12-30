package io.lvjb.demo.editor.syntax;

import io.lvjb.demo.editor.EditorModel;
import io.lvjb.demo.editor.SyntaxHighlighter;

import java.util.Collections;

/**
 * Immutable syntax-highlighting color palette supporting both VSCode Dark+ and
 * VSCode Light+ themes for the Fluent UI 2 CodeEditorApp.
 */
public final class SyntaxPalette {
    public final int text, keyword, control, type, string, comment, number, preproc, variable, tag, decorator;

    public SyntaxPalette(int text, int keyword, int control, int type, int string, int comment,
                         int number, int preproc, int variable, int tag, int decorator) {
        this.text = text; this.keyword = keyword; this.control = control; this.type = type;
        this.string = string; this.comment = comment; this.number = number; this.preproc = preproc;
        this.variable = variable; this.tag = tag; this.decorator = decorator;
    }

    /** VSCode Dark+ palette. */
    public static final SyntaxPalette DARK = new SyntaxPalette(
            DarkPlus.TEXT, DarkPlus.KEYWORD, DarkPlus.CONTROL, DarkPlus.TYPE,
            DarkPlus.STRING, DarkPlus.COMMENT, DarkPlus.NUMBER, DarkPlus.PREPROC,
            DarkPlus.VARIABLE, DarkPlus.TAG, DarkPlus.DECORATOR);

    /** VSCode Light+ palette (high contrast on #FFFFFF card surface). */
    public static final SyntaxPalette LIGHT = new SyntaxPalette(
            0xFF1F1F1F, // text
            0xFF0000FF, // keyword
            0xFFAF00DB, // control
            0xFF267F99, // type
            0xFFA31515, // string
            0xFF008000, // comment
            0xFF098658, // number
            0xFFAF00DB, // preproc
            0xFF001080, // variable
            0xFF800000, // tag
            0xFF795E26  // decorator
    );

    /** Plain-text highlighter using this palette's foreground color. */
    public SyntaxHighlighter plainHighlighter() {
        final int fg = this.text;
        return line -> Collections.singletonList(
                new EditorModel.Span(line.isEmpty() ? " " : line, fg, 0));
    }

    /** Construct the appropriate language highlighter themed for Dark or Light mode. */
    public static SyntaxHighlighter forLanguage(String lang, boolean dark) {
        SyntaxPalette p = dark ? DARK : LIGHT;
        if (lang == null) return p.plainHighlighter();
        switch (lang) {
            case "Java":   return new JavaHighlighter().withPalette(p);
            case "C++":    return new CppHighlighter().withPalette(p);
            case "Shell":  return new ShellHighlighter().withPalette(p);
            case "Python":   return new PythonHighlighter().withPalette(p);
            case "HTML":     return new HtmlHighlighter(p);
            case "Markdown": return new MarkdownHighlighter(p);
            default:         return p.plainHighlighter();
        }
    }
}
