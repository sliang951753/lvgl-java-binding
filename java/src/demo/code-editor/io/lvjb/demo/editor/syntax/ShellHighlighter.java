package io.lvjb.demo.editor.syntax;

/** Lesson 156: shell (bash/sh) syntax highlighting (VSCode Dark+). # comments,
 *  $VAR / ${...} variables, strings, keywords and common builtins. */
public final class ShellHighlighter extends KeywordHighlighter {
    public ShellHighlighter() {
        lineComment = "#"; blockStart = null; blockEnd = null; preprocPrefix = null;
        dollarVars = true;
        control = set("if", "then", "else", "elif", "fi", "for", "do", "done", "while",
                "until", "case", "esac", "in", "select", "function", "return", "break", "continue");
        keywords = set("echo", "cd", "export", "local", "exit", "source", "alias", "read",
                "printf", "set", "unset", "shift", "eval", "exec", "trap", "readonly", "declare",
                "typeset", "test", "true", "false", "sudo", "apt", "git", "make", "cmake");
        types = set();
    }
}