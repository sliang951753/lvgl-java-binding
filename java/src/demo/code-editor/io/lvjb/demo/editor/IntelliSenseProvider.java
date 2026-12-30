package io.lvjb.demo.editor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Pure-Java lightweight IntelliSense completion + documentation provider for the
 * Fluent UI 2 CodeEditorApp (Spec Module C).
 */
public final class IntelliSenseProvider {
    private IntelliSenseProvider() {}

    /** One completion item with signature, return type, and Markdown-style doc fields. */
    public static final class Item {
        public final String label;
        public final String insertText;
        public final String kind;         // "method", "field", "class", "keyword"
        public final String returnType;
        public final String summary;
        public final String params;
        public final String returns;

        public Item(String label, String insertText, String kind, String returnType,
                    String summary, String params, String returns) {
            this.label = label; this.insertText = insertText; this.kind = kind;
            this.returnType = returnType; this.summary = summary;
            this.params = params; this.returns = returns;
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Item)) return false;
            Item that = (Item) o;
            return Objects.equals(label, that.label) && Objects.equals(insertText, that.insertText)
                    && Objects.equals(kind, that.kind) && Objects.equals(returnType, that.returnType);
        }
        @Override public int hashCode() { return Objects.hash(label, insertText, kind, returnType); }
    }

    private static final List<Item> JAVA_ITEMS = listOf(
            new Item("add(String label)", "add(\"\")", "method", "int",
                    "Appends the label to items and increments the counter.",
                    "label: String - non-null display label", "int - updated count or -1 if > 10"),
            new Item("size()", "size()", "method", "int",
                    "Returns the number of elements in this list.",
                    "none", "int - current element count"),
            new Item("isEmpty()", "isEmpty()", "method", "boolean",
                    "Returns true if this list contains no elements.",
                    "none", "boolean - true when size == 0"),
            new Item("println(Object x)", "println()", "method", "void",
                    "Prints an object string and terminates the line.",
                    "x: Object - value to print", "void"),
            new Item("length()", "length()", "method", "int",
                    "Returns the length of this character sequence.",
                    "none", "int - character count"),
            new Item("substring(int, int)", "substring(0, 1)", "method", "String",
                    "Returns a string that is a substring of this string.",
                    "beginIndex: int, endIndex: int", "String - extracted slice"),
            new Item("toString()", "toString()", "method", "String",
                    "Returns a human-readable string representation.",
                    "none", "String - formatted representation")
    );

    private static final List<Item> CPP_ITEMS = listOf(
            new Item("push_back(const T&)", "push_back()", "method", "void",
                    "Appends the given element value to the end of the container.",
                    "value: const T& - element to append", "void"),
            new Item("emplace_back(Args&&...)", "emplace_back()", "method", "T&",
                    "Constructs an element in-place at the end of the vector.",
                    "args: Args&&... - constructor arguments", "T& - reference to inserted element"),
            new Item("size()", "size()", "method", "size_t",
                    "Returns the number of elements in the container.",
                    "none", "size_t - element count"),
            new Item("empty()", "empty()", "method", "bool",
                    "Checks if the container has no elements.",
                    "none", "bool - true if begin() == end()"),
            new Item("c_str()", "c_str()", "method", "const char*",
                    "Returns a pointer to a null-terminated character array.",
                    "none", "const char* - C string pointer")
    );

    private static final List<Item> PYTHON_ITEMS = listOf(
            new Item("append(x)", "append()", "method", "None",
                    "Add an item to the end of the list.",
                    "x: Any - item to append", "None"),
            new Item("add(label: str)", "add(\"\")", "method", "int",
                    "Increments the counter and returns the new value.",
                    "label: str - item description", "int - updated count or -1"),
            new Item("format(*args)", "format()", "method", "str",
                    "Perform a string formatting operation.",
                    "*args, **kwargs - format values", "str - formatted string"),
            new Item("strip()", "strip()", "method", "str",
                    "Return a copy of the string with leading/trailing whitespace removed.",
                    "chars: str | None", "str - trimmed string")
    );

    private static final List<Item> HTML_ITEMS = listOf(
            new Item("class=\"\"", "class=\"\"", "field", "attr",
                    "Space-separated list of CSS classes for the element.",
                    "value: string", "attribute"),
            new Item("id=\"\"", "id=\"\"", "field", "attr",
                    "Defines a unique identifier within the document.",
                    "value: string", "attribute"),
            new Item("href=\"\"", "href=\"https://\"", "field", "attr",
                    "URL destination for a hyperlink or stylesheet.",
                    "url: string", "attribute"),
            new Item("<div></div>", "<div></div>", "class", "tag",
                    "Generic flow container for grouping elements.",
                    "children: flow content", "HTMLDivElement")
    );

    private static final List<Item> SHELL_ITEMS = listOf(
            new Item("echo", "echo \"\"", "keyword", "builtin",
                    "Write arguments to standard output.",
                    "args... - text to print", "exit code 0"),
            new Item("mkdir -p", "mkdir -p \"\"", "keyword", "cmd",
                    "Create directories including missing parent paths.",
                    "path - target directory", "exit code 0"),
            new Item("export VAR=", "export VAR=", "keyword", "builtin",
                    "Mark shell variable for export to child processes.",
                    "name=value", "exit code 0")
    );

    private static final List<Item> MARKDOWN_ITEMS = listOf(
            new Item("# Heading 1", "# ", "keyword", "heading",
                    "Top-level Markdown document heading (H1).",
                    "text - heading title", "block heading"),
            new Item("## Heading 2", "## ", "keyword", "heading",
                    "Section-level Markdown heading (H2).",
                    "text - section title", "block heading"),
            new Item("### Heading 3", "### ", "keyword", "heading",
                    "Subsection Markdown heading (H3).",
                    "text - subsection title", "block heading"),
            new Item("```code block```", "```java\n\n```", "class", "snippet",
                    "Fenced code block with syntax highlighting.",
                    "lang - language identifier", "fenced block"),
            new Item("- [ ] Task item", "- [ ] ", "keyword", "list",
                    "GitHub Flavored Markdown task list checkbox.",
                    "description - task text", "checklist item"),
            new Item("[text](url)", "[link](https://)", "method", "link",
                    "Inline hyperlink with display text and URL.",
                    "text: label, url: target URI", "anchor link"),
            new Item("![alt](image)", "![alt](image.png)", "method", "image",
                    "Inline Markdown image reference.",
                    "alt: description, src: image path", "embedded image"),
            new Item("> Blockquote", "> ", "keyword", "quote",
                    "Indented blockquote callout paragraph.",
                    "text - quoted content", "blockquote"),
            new Item("| Table |", "| Col 1 | Col 2 |\n| --- | --- |\n| val 1 | val 2 |", "class", "table",
                    "Two-column GitHub Flavored Markdown table.",
                    "columns and rows", "markdown table"),
            new Item("**bold**", "**bold**", "field", "inline",
                    "Strong emphasis (bold) inline span.",
                    "text - emphasized phrase", "bold span")
    );

    /** Suggest completions combining real identifiers from {@code model} with language APIs. */
    public static List<Item> suggest(String lang, String prefix, EditorModel model) {
        List<Item> base = suggest(lang, prefix);
        if (model == null) return base;
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        List<Item> combined = new ArrayList<>();
        // Extract real symbols (or Markdown headings) from the active document (first 400 lines)
        int maxLines = Math.min(model.lineCount(), 400);
        String lowPref = prefix == null ? "" : prefix.toLowerCase();
        if ("Markdown".equals(lang)) {
            for (int l = 0; l < maxLines && combined.size() < 6; l++) {
                String trimmed = model.lineText(l).trim();
                if (trimmed.startsWith("#") && trimmed.length() > 2 && seen.add(trimmed)
                        && (lowPref.isEmpty() || trimmed.toLowerCase().contains(lowPref))) {
                    String slug = trimmed.replaceAll("^#+\\s*", "").toLowerCase().replaceAll("[^a-z0-9]+", "-");
                    combined.add(new Item(trimmed, "[" + trimmed.replaceAll("^#+\\s*", "") + "](#" + slug + ")",
                            "field", "section",
                            "Markdown heading in current document (line " + (l + 1) + ").",
                            "Inserts an anchor link to this section", "section link"));
                }
            }
        } else {
            for (int l = 0; l < maxLines && combined.size() < 8; l++) {
                String line = model.lineText(l);
                int i = 0, n = line.length();
                while (i < n && combined.size() < 8) {
                    char c = line.charAt(i);
                    if (Character.isLetter(c) || c == '_') {
                        int j = i + 1;
                        while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) j++;
                        String id = line.substring(i, j);
                        boolean isCall = j < n && line.charAt(j) == '(';
                        if (id.length() >= 3 && seen.add(id)
                                && (lowPref.isEmpty() || id.toLowerCase().contains(lowPref))) {
                            String lbl = isCall ? (id + "()") : id;
                            combined.add(new Item(lbl, lbl, isCall ? "method" : "field", "local",
                                    "Symbol declared in current document (line " + (l + 1) + ").",
                                    isCall ? "See definition at line " + (l + 1) : "identifier", "local symbol"));
                        }
                        i = j;
                    } else {
                        i++;
                    }
                }
            }
        }
        for (Item it : base) {
            if (seen.add(it.label)) combined.add(it);
        }
        return Collections.unmodifiableList(combined);
    }

    /** Suggest completions for the given language and optional prefix. */
    public static List<Item> suggest(String lang, String prefix) {
        List<Item> pool;
        if ("C++".equals(lang)) pool = CPP_ITEMS;
        else if ("Python".equals(lang)) pool = PYTHON_ITEMS;
        else if ("HTML".equals(lang)) pool = HTML_ITEMS;
        else if ("Shell".equals(lang)) pool = SHELL_ITEMS;
        else if ("Markdown".equals(lang)) pool = MARKDOWN_ITEMS;
        else pool = JAVA_ITEMS;

        if (prefix == null || prefix.isEmpty()) return pool;
        String low = prefix.toLowerCase();
        List<Item> out = new ArrayList<>();
        for (Item it : pool) {
            if (it.label.toLowerCase().contains(low)) out.add(it);
        }
        return out.isEmpty() ? pool : Collections.unmodifiableList(out);
    }

    private static List<Item> listOf(Item... items) {
        List<Item> l = new ArrayList<>(items.length);
        Collections.addAll(l, items);
        return Collections.unmodifiableList(l);
    }
}
