package io.lvjb.demo.explorer;

import io.lvjb.demo.explorer.FileOps.FileEntry;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Injectable repository boundary for filesystem side effects in {@link ExplorerState},
 * enabling pure JUnit 5 testing without touching the host filesystem.
 */
public interface FileRepository {

    FileOps.ListResult listDirectory(Path dir, FileOps.SortBy sortBy, boolean asc);
    FileEntry inspect(Path p);
    Path copyTo(Path src, Path destDir) throws IOException;
    Path moveTo(Path src, Path destDir) throws IOException;
    Path createFolder(Path dir, String name) throws IOException;
    Path rename(Path src, String newName) throws IOException;
    void deleteRecursive(Path target) throws IOException;

    /** Default production implementation backed by {@link FileOps} ({@code java.nio.file}). */
    final class Nio implements FileRepository {
        @Override public FileOps.ListResult listDirectory(Path dir, FileOps.SortBy sortBy, boolean asc) {
            return FileOps.listDirectory(dir, sortBy, asc);
        }
        @Override public FileEntry inspect(Path p) { return FileOps.inspect(p); }
        @Override public Path copyTo(Path src, Path destDir) throws IOException { return FileOps.copyTo(src, destDir); }
        @Override public Path moveTo(Path src, Path destDir) throws IOException { return FileOps.moveTo(src, destDir); }
        @Override public Path createFolder(Path dir, String name) throws IOException { return FileOps.createFolder(dir, name); }
        @Override public Path rename(Path src, String newName) throws IOException { return FileOps.rename(src, newName); }
        @Override public void deleteRecursive(Path target) throws IOException { FileOps.deleteRecursive(target); }
    }
}
