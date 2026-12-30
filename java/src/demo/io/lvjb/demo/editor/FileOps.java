package io.lvjb.demo.editor;

/**
 * Lesson 159: side-effect port for file persistence (guideline Rule 5). The Store calls
 * {@link #save} from the reducer; the concrete implementation is injected so the reducer
 * stays testable with an in-memory double and a real app can supply disk/remote I/O.
 */
public interface FileOps {
    /** Persist {@code content} under {@code name}. Implementations own all I/O. */
    void save(String name, String content);
}