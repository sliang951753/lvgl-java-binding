package io.lvjb.demo.editor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lesson 159: in-memory {@link FileOps} double for the demo / tests — records the latest
 * content per name with no disk I/O (guideline Rule 5: the reducer never touches the
 * filesystem directly). {@link #lastSavedName()} feeds the status-bar toast.
 */
public final class InMemoryFileOps implements FileOps {
    private final Map<String, String> saved = new LinkedHashMap<>();
    private String lastSavedName;

    @Override public void save(String name, String content) {
        saved.put(name, content);
        lastSavedName = name;
    }

    public String lastSavedName() { return lastSavedName; }
    public String content(String name) { return saved.get(name); }
    public int saveCount() { return saved.size(); }
}