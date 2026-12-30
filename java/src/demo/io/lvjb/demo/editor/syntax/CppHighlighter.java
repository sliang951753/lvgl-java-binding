package io.lvjb.demo.editor.syntax;

/** Lesson 156: C / C++ syntax highlighting (VSCode Dark+). Preprocessor lines (#include,
 *  #define) are colored wholly purple; // and /* *&#47; comments, strings, numbers. */
public final class CppHighlighter extends KeywordHighlighter {
    public CppHighlighter() {
        lineComment = "//"; blockStart = "/*"; blockEnd = "*/"; preprocPrefix = "#";
        control = set("if", "else", "for", "while", "do", "switch", "case", "break",
                "continue", "return", "goto", "try", "catch", "throw", "default");
        keywords = set("int", "char", "float", "double", "void", "long", "short", "unsigned",
                "signed", "const", "static", "struct", "class", "enum", "union", "public",
                "private", "protected", "template", "typename", "namespace", "using", "new",
                "delete", "sizeof", "typedef", "extern", "virtual", "inline", "constexpr",
                "auto", "bool", "true", "false", "nullptr", "this", "friend", "operator",
                "explicit", "mutable", "volatile", "register", "restrict", "noexcept");
        types = set("size_t", "string", "vector", "map", "set", "pair", "std", "ostream",
                "istream", "cout", "cin", "endl", "uint8_t", "uint32_t", "int64_t", "FILE");
    }
}