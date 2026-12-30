package io.lvjb.demo.editor;

import java.util.Collections;
import java.util.List;

/**
 * Side-effect port for persisting and managing editor files, local workspace browsing,
 * real Git metadata, and terminal commands (guideline Rule 5).
 * Keeps the MVI reducer free of {@code java.nio.file} and {@code ProcessBuilder} so all
 * business logic tests run in pure JUnit without disk or process I/O.
 */
public interface FileOps {
    /** Save the full text of {@code nameOrPath}. */
    void save(String nameOrPath, String content);

    /** Rename a file (default no-op for minimal doubles). */
    default void rename(String oldPath, String newPath) {}

    /** Delete a file (default no-op for minimal doubles). */
    default void delete(String path) {}

    /** True when backed by a real local filesystem ({@link LocalFileOps}). */
    default boolean isRealFilesystem() { return false; }

    /** Initial workspace root directory, or null for in-memory mode. */
    default String initialWorkspaceRoot() { return null; }

    /** List subdirectories and text files inside {@code dirPath}. */
    default List<WorkspaceItem> listDirectory(String dirPath) { return Collections.emptyList(); }

    /** Read UTF-8 text content of a file on disk. */
    default String readFile(String path) { return ""; }

    /** Create an empty file in {@code dirPath} and return its full path (or null on failure). */
    default String createFile(String dirPath, String fileName) { return null; }

    /** Resolve parent directory of {@code path}, or null if at filesystem root. */
    default String parentDir(String path) { return null; }

    /** True if {@code path} exists and is a directory. */
    default boolean isDirectory(String path) { return false; }

    /** True if {@code path} exists and is a regular file. */
    default boolean isRegularFile(String path) { return false; }

    /** Current Git branch in {@code dirPath}, or empty string if not a git repo. */
    default String gitCurrentBranch(String dirPath) { return "main"; }

    /** Local Git branches in {@code dirPath}. */
    default List<String> gitBranches(String dirPath) { return Collections.singletonList("main"); }

    /** Short git status lines (e.g. {@code M src/Foo.java}) in {@code dirPath}. */
    default List<String> gitStatus(String dirPath) { return Collections.emptyList(); }

    /** Execute a shell command inside {@code dirPath} and return captured output. */
    default String runCommand(String dirPath, String command) { return ""; }
}
