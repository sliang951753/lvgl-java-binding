package io.lvjb.demo.editor.syntax;

/** Lesson 156: Python syntax highlighting (VSCode Dark+). # comments, @decorators,
 *  strings, numbers, keywords and common builtins. */
public final class PythonHighlighter extends KeywordHighlighter {
    public PythonHighlighter() {
        lineComment = "#"; blockStart = null; blockEnd = null; preprocPrefix = null;
        decorators = true;
        control = set("if", "elif", "else", "for", "while", "try", "except", "finally",
                "break", "continue", "return", "raise", "with", "as", "pass", "yield", "assert");
        keywords = set("def", "class", "import", "from", "lambda", "global", "nonlocal",
                "del", "async", "await", "and", "or", "not", "in", "is", "None", "True", "False");
        types = set("print", "len", "range", "str", "int", "float", "list", "dict", "set",
                "tuple", "bool", "bytes", "open", "isinstance", "super", "self", "enumerate",
                "zip", "map", "filter", "type", "object", "Exception", "ValueError");
    }
}