package io.lvjb.demo.editor;

import java.util.Objects;

/**
 * Immutable entry in a workspace or file-browser directory listing.
 */
public final class WorkspaceItem {
    public final String name;
    public final String fullPath;
    public final boolean directory;
    public final String lang; // "Java", "C++", "Python", "HTML", "Shell", "Plain Text", or "" for dirs

    public WorkspaceItem(String name, String fullPath, boolean directory, String lang) {
        this.name = name;
        this.fullPath = fullPath;
        this.directory = directory;
        this.lang = lang == null ? "Plain Text" : lang;
    }

    /** Infer syntax language from file extension. */
    public static String detectLanguage(String fileName) {
        if (fileName == null) return "Plain Text";
        String low = fileName.toLowerCase();
        if (low.endsWith(".java")) return "Java";
        if (low.endsWith(".c") || low.endsWith(".cpp") || low.endsWith(".cc")
                || low.endsWith(".cxx") || low.endsWith(".h") || low.endsWith(".hpp")) return "C++";
        if (low.endsWith(".py")) return "Python";
        if (low.endsWith(".html") || low.endsWith(".htm") || low.endsWith(".xml") || low.endsWith(".svg")) return "HTML";
        if (low.endsWith(".sh") || low.endsWith(".bash") || low.endsWith(".zsh") || low.endsWith(".ps1")) return "Shell";
        if (low.endsWith(".md") || low.endsWith(".markdown") || low.endsWith(".mdx")) return "Markdown";
        return "Plain Text";
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof WorkspaceItem)) return false;
        WorkspaceItem w = (WorkspaceItem) o;
        return directory == w.directory && Objects.equals(name, w.name)
                && Objects.equals(fullPath, w.fullPath) && Objects.equals(lang, w.lang);
    }

    @Override public int hashCode() { return Objects.hash(name, fullPath, directory, lang); }
}
