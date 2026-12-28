package io.lvjb.demo.explorer;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Pure {@code java.nio.file} cross-platform filesystem engine (Windows, Linux, macOS).
 * Zero LVGL or platform-specific dependencies.
 */
public final class FileOps {

    public enum SortBy { NAME, MODIFIED, SIZE }

    public static final int MAX_LIST_ENTRIES = 160;

    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    public static final class FileEntry {
        public final Path path;
        public final String name;
        public final boolean isDirectory;
        public final long size;
        public final long lastModifiedMs;
        public final boolean hidden;
        public final boolean readable;
        public final boolean writable;
        public final String extension;
        public final String typeLabel;
        /** False for instant name-only placeholders before viewport metadata hydration. */
        public final boolean metadataLoaded;

        public FileEntry(Path path, String name, boolean isDirectory, long size,
                         long lastModifiedMs, boolean hidden, boolean readable, boolean writable) {
            this(path, name, isDirectory, size, lastModifiedMs, hidden, readable, writable, true);
        }

        public FileEntry(Path path, String name, boolean isDirectory, long size,
                         long lastModifiedMs, boolean hidden, boolean readable, boolean writable,
                         boolean metadataLoaded) {
            this.path = path;
            this.name = name;
            this.isDirectory = isDirectory;
            this.size = size;
            this.lastModifiedMs = lastModifiedMs;
            this.hidden = hidden;
            this.readable = readable;
            this.writable = writable;
            this.metadataLoaded = metadataLoaded;
            this.extension = isDirectory ? "" : extractExtension(name);
            this.typeLabel = !metadataLoaded ? ""
                    : (isDirectory ? "File folder"
                    : (this.extension.isEmpty() ? "File" : this.extension.toUpperCase(Locale.ROOT) + " File"));
        }

        /** Lightweight name-only placeholder (zero OS stat syscalls). */
        public static FileEntry placeholder(Path p) {
            Path abs = p.toAbsolutePath().normalize();
            String name = abs.getFileName() != null ? abs.getFileName().toString() : abs.toString();
            return new FileEntry(abs, name, false, 0L, 0L, false, true, true, false);
        }
    }

    public static final class FolderStats {
        public final int files;
        public final int folders;
        public final long totalBytes;
        public final boolean truncated;

        public FolderStats(int files, int folders, long totalBytes, boolean truncated) {
            this.files = files;
            this.folders = folders;
            this.totalBytes = totalBytes;
            this.truncated = truncated;
        }
    }

    public static final class ListResult {
        public final List<FileEntry> entries;
        public final int totalCount;
        public final String error;

        public ListResult(List<FileEntry> entries, int totalCount, String error) {
            this.entries = entries;
            this.totalCount = totalCount;
            this.error = error;
        }
    }

    private FileOps() {}

    /**
     * Fast single-syscall metadata inspection for directory rows (avoids extra
     * isHidden/isReadable/isWritable syscalls until Properties is opened).
     */
    public static FileEntry inspectFast(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        String name = abs.getFileName() != null ? abs.getFileName().toString() : abs.toString();
        boolean isDir = false;
        long size = 0;
        long mtime = 0;
        try {
            BasicFileAttributes attrs = Files.readAttributes(abs, BasicFileAttributes.class);
            isDir = attrs.isDirectory();
            size = isDir ? 0 : attrs.size();
            mtime = attrs.lastModifiedTime().toMillis();
        } catch (IOException ignored) {}
        return new FileEntry(abs, name, isDir, size, mtime, false, true, true, true);
    }

    /**
     * Instant directory enumeration (zero per-file stat syscalls) + viewport-first
     * hydration of the first {@code initialHydrateCount} entries. Remaining entries
     * start as lightweight name-only placeholders and hydrate on demand as the user
     * scrolls.
     */
    public static ListResult listLazyByName(Path dir, boolean ascending, int initialHydrateCount) {
        List<FileEntry> entries = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> entries.add(FileEntry.placeholder(p)));
        } catch (IOException ex) {
            return new ListResult(entries, 0, "Cannot open folder: " + ex.getMessage());
        }
        Comparator<FileEntry> cmp = Comparator.comparing(e -> e.name.toLowerCase(Locale.ROOT));
        if (!ascending) cmp = cmp.reversed();
        entries.sort(cmp);

        int hydrate = Math.min(entries.size(), Math.max(0, initialHydrateCount));
        for (int i = 0; i < hydrate; i++) {
            entries.set(i, inspectFast(entries.get(i).path));
        }
        // Keep folders before files within the initial viewport slice for familiar UX
        if (hydrate > 1) {
            entries.subList(0, hydrate).sort(
                    Comparator.comparing((FileEntry e) -> !e.isDirectory).thenComparing(cmp));
        }
        return new ListResult(entries, entries.size(), null);
    }

    public static FileEntry inspect(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        String name = abs.getFileName() != null ? abs.getFileName().toString() : abs.toString();
        boolean isDir = Files.isDirectory(abs);
        long size = 0;
        long mtime = 0;
        boolean hidden = false;
        try {
            BasicFileAttributes attrs = Files.readAttributes(abs, BasicFileAttributes.class);
            isDir = attrs.isDirectory();
            size = isDir ? 0 : attrs.size();
            mtime = attrs.lastModifiedTime().toMillis();
        } catch (IOException ignored) {}
        try { hidden = Files.isHidden(abs); } catch (IOException ignored) {}
        return new FileEntry(abs, name, isDir, size, mtime, hidden,
                Files.isReadable(abs), Files.isWritable(abs));
    }

    public static ListResult listDirectory(Path dir, SortBy sortBy, boolean ascending) {
        List<FileEntry> all = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> all.add(inspect(p)));
        } catch (IOException ex) {
            return new ListResult(all, 0, "Cannot open folder: " + ex.getMessage());
        }
        Comparator<FileEntry> cmp;
        switch (sortBy) {
            case SIZE:
                cmp = Comparator.comparingLong((FileEntry e) -> e.size)
                        .thenComparing(e -> e.name.toLowerCase(Locale.ROOT));
                break;
            case MODIFIED:
                cmp = Comparator.comparingLong((FileEntry e) -> e.lastModifiedMs)
                        .thenComparing(e -> e.name.toLowerCase(Locale.ROOT));
                break;
            case NAME:
            default:
                cmp = Comparator.comparing(e -> e.name.toLowerCase(Locale.ROOT));
                break;
        }
        if (!ascending) cmp = cmp.reversed();
        // Folders always listed before files (Windows Explorer convention)
        all.sort(Comparator.comparing((FileEntry e) -> !e.isDirectory).thenComparing(cmp));

        int total = all.size();
        if (all.size() > MAX_LIST_ENTRIES) {
            return new ListResult(new ArrayList<>(all.subList(0, MAX_LIST_ENTRIES)), total, null);
        }
        return new ListResult(all, total, null);
    }

    public static Path createFolder(Path parent, String rawName) throws IOException {
        String name = sanitizeName(rawName);
        if (name.isEmpty()) throw new IOException("Folder name cannot be empty");
        Path target = resolveUnique(parent, name, true);
        return Files.createDirectory(target);
    }

    public static Path rename(Path source, String newName) throws IOException {
        String clean = sanitizeName(newName);
        if (clean.isEmpty()) throw new IOException("Name cannot be empty");
        Path dest = source.resolveSibling(clean);
        if (dest.equals(source)) return source;
        if (Files.exists(dest)) throw new IOException("'" + clean + "' already exists");
        return Files.move(source, dest);
    }

    public static Path copyTo(Path source, Path destDir) throws IOException {
        Path src = source.toAbsolutePath().normalize();
        Path dstDir = destDir.toAbsolutePath().normalize();
        if (Files.isDirectory(src) && dstDir.startsWith(src)) {
            throw new IOException("Cannot copy a folder into itself");
        }
        String baseName = src.getFileName().toString();
        Path target = dstDir.resolve(baseName);
        if (Files.exists(target)) {
            target = resolveCopyName(dstDir, baseName, Files.isDirectory(src));
        }
        if (!Files.isDirectory(src)) {
            Files.copy(src, target, StandardCopyOption.COPY_ATTRIBUTES);
            return target;
        }
        Path finalTarget = target;
        Files.walkFileTree(src, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                Files.createDirectories(finalTarget.resolve(src.relativize(d)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.copy(f, finalTarget.resolve(src.relativize(f)), StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }
        });
        return finalTarget;
    }

    public static Path moveTo(Path source, Path destDir) throws IOException {
        Path src = source.toAbsolutePath().normalize();
        Path dstDir = destDir.toAbsolutePath().normalize();
        if (dstDir.equals(src.getParent())) return src;
        if (Files.isDirectory(src) && dstDir.startsWith(src)) {
            throw new IOException("Cannot move a folder into itself");
        }
        Path target = dstDir.resolve(src.getFileName());
        if (Files.exists(target)) {
            target = resolveCopyName(dstDir, src.getFileName().toString(), Files.isDirectory(src));
        }
        try {
            return Files.move(src, target);
        } catch (IOException crossDevice) {
            Path copied = copyTo(src, dstDir);
            deleteRecursive(src);
            return copied;
        }
    }

    public static void deleteRecursive(Path target) throws IOException {
        if (!Files.exists(target)) return;
        if (!Files.isDirectory(target)) {
            Files.delete(target);
            return;
        }
        Files.walkFileTree(target, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.delete(f);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** Bounded recursive folder statistics for Properties dialog (capped at 500 entries). */
    public static FolderStats computeFolderStats(Path dir) {
        final int[] files = {0};
        final int[] folders = {0};
        final long[] bytes = {0};
        final boolean[] truncated = {false};
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
                    if (!d.equals(dir)) folders[0]++;
                    if (files[0] + folders[0] >= 500) { truncated[0] = true; return FileVisitResult.TERMINATE; }
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                    files[0]++;
                    bytes[0] += a.size();
                    if (files[0] + folders[0] >= 500) { truncated[0] = true; return FileVisitResult.TERMINATE; }
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path f, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {}
        return new FolderStats(files[0], folders[0], bytes[0], truncated[0]);
    }

    public static Map<String, Path> detectQuickAccess(Path initialDir) {
        Map<String, Path> out = new LinkedHashMap<>();
        out.put("Workspace", initialDir.toAbsolutePath().normalize());
        String homeStr = System.getProperty("user.home");
        if (homeStr != null && !homeStr.isEmpty()) {
            Path home = Paths.get(homeStr);
            if (Files.isDirectory(home)) out.put("Home", home);
            String[] std = { "Desktop", "Documents", "Downloads", "Pictures" };
            for (String s : std) {
                Path sub = home.resolve(s);
                if (Files.isDirectory(sub)) out.put(s, sub);
            }
        }
        return out;
    }

    public static List<Path> listDrives() {
        List<Path> out = new ArrayList<>();
        File[] roots = File.listRoots();
        if (roots != null) {
            for (File f : roots) {
                if (f.exists()) out.add(f.toPath());
            }
        }
        return out;
    }

    /** Break a path into clickable breadcrumb segments (root + each path component). */
    public static List<Path> breadcrumbs(Path dir) {
        Path abs = dir.toAbsolutePath().normalize();
        List<Path> parts = new ArrayList<>();
        Path cur = abs;
        while (cur != null) {
            parts.add(0, cur);
            cur = cur.getParent();
        }
        return parts;
    }

    public static String segmentLabel(Path p) {
        return p.getFileName() != null ? p.getFileName().toString() : p.toString();
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static String formatDate(long epochMs) {
        return epochMs <= 0 ? "-" : DATE_FMT.format(Instant.ofEpochMilli(epochMs));
    }

    private static String extractExtension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String sanitizeName(String raw) {
        if (raw == null) return "";
        return raw.trim().replace('/', '_').replace('\\', '_');
    }

    private static Path resolveUnique(Path parent, String base, boolean isDir) {
        Path p = parent.resolve(base);
        if (!Files.exists(p)) return p;
        for (int i = 2; i < 1000; i++) {
            Path cand = parent.resolve(base + " (" + i + ")");
            if (!Files.exists(cand)) return cand;
        }
        return parent.resolve(base + "_" + System.currentTimeMillis());
    }

    private static Path resolveCopyName(Path dir, String name, boolean isDir) {
        String stem = name;
        String ext = "";
        if (!isDir) {
            int dot = name.lastIndexOf('.');
            if (dot > 0) {
                stem = name.substring(0, dot);
                ext = name.substring(dot);
            }
        }
        Path first = dir.resolve(stem + " - Copy" + ext);
        if (!Files.exists(first)) return first;
        for (int i = 2; i < 1000; i++) {
            Path cand = dir.resolve(stem + " - Copy (" + i + ")" + ext);
            if (!Files.exists(cand)) return cand;
        }
        return dir.resolve(stem + "_copy_" + System.currentTimeMillis() + ext);
    }
}
