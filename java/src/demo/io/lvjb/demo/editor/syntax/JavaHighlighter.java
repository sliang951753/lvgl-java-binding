package io.lvjb.demo.editor.syntax;

/** Lesson 156: Java syntax highlighting (VSCode Dark+). */
public final class JavaHighlighter extends KeywordHighlighter {
    public JavaHighlighter() {
        lineComment = "//"; blockStart = "/*"; blockEnd = "*/"; preprocPrefix = null;
        control = set("if", "else", "for", "while", "do", "switch", "case", "break",
                "continue", "return", "throw", "throws", "try", "catch", "finally", "instanceof");
        keywords = set("public", "private", "protected", "class", "interface", "enum", "static",
                "final", "abstract", "void", "int", "long", "double", "float", "boolean", "char",
                "byte", "short", "new", "import", "package", "extends", "implements", "this",
                "super", "null", "true", "false", "var", "const", "synchronized", "transient",
                "volatile", "native", "assert", "default", "record", "sealed", "yield");
        types = set("String", "Integer", "Long", "Double", "Boolean", "Object", "System", "List",
                "Map", "ArrayList", "HashMap", "StringBuilder", "Override", "Optional", "Thread");
    }
}