package io.lvjb.demo.editor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * In-memory {@link FileOps} implementation used by the demo and pure JUnit tests.
 */
public final class InMemoryFileOps implements FileOps {
    private final Map<String, String> saved = new LinkedHashMap<>();
    private String lastSavedName;

    @Override
    public void save(String name, String content) {
        saved.put(name, content);
        lastSavedName = name;
    }

    @Override
    public void rename(String oldName, String newName) {
        if (saved.containsKey(oldName)) {
            String content = saved.remove(oldName);
            saved.put(newName, content);
        }
        if (oldName != null && oldName.equals(lastSavedName)) {
            lastSavedName = newName;
        }
    }

    @Override
    public void delete(String name) {
        saved.remove(name);
    }

    public String lastSavedName() { return lastSavedName; }
    public String content(String name) { return saved.get(name); }
    public int saveCount() { return saved.size(); }
}
