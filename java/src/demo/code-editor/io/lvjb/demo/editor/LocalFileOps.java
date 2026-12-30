package io.lvjb.demo.editor;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Real local-filesystem {@link FileOps} implementation using pure {@code java.base}
 * ({@code java.nio.file} + {@code ProcessBuilder}). Powers Explorer browsing, real file
 * read/write/rename/delete, real Git branch/status detection, and real command execution.
 */
public final class LocalFileOps implements FileOps {
    private static final Set<String> IGNORED_DIRS = new HashSet<>(Arrays.asList(
            ".git", ".gradle", ".idea", ".vscode", "node_modules", "__pycache__"));
    private static final Set<String> BINARY_EXTS = new HashSet<>(Arrays.asList(
            ".class", ".jar", ".dll", ".so", ".dylib", ".exe", ".obj", ".o", ".a", ".lib",
            ".png", ".jpg", ".jpeg", ".gif", ".bmp", ".ico", ".webp", ".ttf", ".otf", ".woff",
            ".zip", ".tar", ".gz", ".7z", ".pdf", ".bin", ".dat"));
    private static final long MAX_READ_BYTES = 512 * 1024; // 512 KB cap for responsive editor loading

    private final Path initialRoot;

    public LocalFileOps(Path initialRoot) {
        Path norm = initialRoot != null ? initialRoot.toAbsolutePath().normalize()
                : Paths.get("").toAbsolutePath().normalize();
        this.initialRoot = Files.isRegularFile(norm) && norm.getParent() != null ? norm.getParent() : norm;
    }

    @Override public boolean isRealFilesystem() { return true; }
    @Override public String initialWorkspaceRoot() { return initialRoot.toString(); }

    @Override
    public boolean isDirectory(String path) {
        if (path == null || path.isEmpty()) return false;
        try { return Files.isDirectory(Paths.get(path)); } catch (Exception e) { return false; }
    }

    @Override
    public boolean isRegularFile(String path) {
        if (path == null || path.isEmpty()) return false;
        try { return Files.isRegularFile(Paths.get(path)); } catch (Exception e) { return false; }
    }

    @Override
    public String parentDir(String path) {
        if (path == null || path.isEmpty()) return null;
        try {
            Path p = Paths.get(path).toAbsolutePath().normalize().getParent();
            return p != null ? p.toString() : null;
        } catch (Exception e) { return null; }
    }

    @Override
    public List<WorkspaceItem> listDirectory(String dirPath) {
        if (dirPath == null || dirPath.isEmpty()) return Collections.emptyList();
        Path dir = Paths.get(dirPath);
        if (!Files.isDirectory(dir)) return Collections.emptyList();
        List<WorkspaceItem> dirs = new ArrayList<>();
        List<WorkspaceItem> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.forEach(p -> {
                String name = p.getFileName() != null ? p.getFileName().toString() : p.toString();
                if (Files.isDirectory(p)) {
                    if (!IGNORED_DIRS.contains(name)) {
                        dirs.add(new WorkspaceItem(name, p.toAbsolutePath().normalize().toString(), true, ""));
                    }
                } else if (Files.isRegularFile(p) && !isBinaryFile(name)) {
                    files.add(new WorkspaceItem(name, p.toAbsolutePath().normalize().toString(), false,
                            WorkspaceItem.detectLanguage(name)));
                }
            });
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
        Comparator<WorkspaceItem> byName = (a, b) -> a.name.compareToIgnoreCase(b.name);
        dirs.sort(byName);
        files.sort(byName);
        List<WorkspaceItem> out = new ArrayList<>(dirs.size() + files.size());
        out.addAll(dirs);
        out.addAll(files);
        return out;
    }

    @Override
    public String readFile(String path) {
        if (path == null || path.isEmpty()) return "";
        try {
            Path p = Paths.get(path);
            if (!Files.isRegularFile(p)) return "";
            long size = Files.size(p);
            byte[] bytes = Files.readAllBytes(p);
            if (bytes.length > MAX_READ_BYTES) {
                bytes = Arrays.copyOf(bytes, (int) MAX_READ_BYTES);
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            // Normalize CRLF -> LF for EditorModel line buffer
            text = text.replace("\r\n", "\n").replace('\r', '\n');
            if (size > MAX_READ_BYTES) {
                text += "\n// [Truncated at 512 KB for editor preview]\n";
            }
            return text;
        } catch (IOException e) {
            return "// Error reading file: " + e.getMessage() + "\n";
        }
    }

    @Override
    public void save(String path, String content) {
        if (path == null || path.isEmpty()) return;
        try {
            Path p = Paths.get(path);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.write(p, (content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {}
    }

    @Override
    public String createFile(String dirPath, String fileName) {
        if (dirPath == null || fileName == null || fileName.trim().isEmpty()) return null;
        try {
            Path target = Paths.get(dirPath).resolve(fileName.trim()).toAbsolutePath().normalize();
            if (!Files.exists(target)) Files.createFile(target);
            return target.toString();
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public void rename(String oldPath, String newPath) {
        if (oldPath == null || newPath == null || oldPath.equals(newPath)) return;
        try {
            Path src = Paths.get(oldPath);
            Path dst = Paths.get(newPath);
            if (Files.exists(src)) Files.move(src, dst);
        } catch (IOException ignored) {}
    }

    @Override
    public void delete(String path) {
        if (path == null || path.isEmpty()) return;
        try { Files.deleteIfExists(Paths.get(path)); } catch (IOException ignored) {}
    }

    @Override
    public String gitCurrentBranch(String dirPath) {
        String out = exec(dirPath, Arrays.asList("git", "rev-parse", "--abbrev-ref", "HEAD"), 1500);
        String trimmed = out.trim();
        return trimmed.isEmpty() || trimmed.startsWith("fatal:") ? "no git" : trimmed;
    }

    @Override
    public List<String> gitBranches(String dirPath) {
        String out = exec(dirPath, Arrays.asList("git", "branch", "--format=%(refname:short)"), 1500);
        List<String> list = new ArrayList<>();
        for (String line : out.split("\n")) {
            String t = line.trim();
            if (!t.isEmpty() && !t.startsWith("fatal:")) list.add(t);
        }
        return list;
    }

    @Override
    public List<String> gitStatus(String dirPath) {
        String out = exec(dirPath, Arrays.asList("git", "status", "--porcelain"), 1500);
        List<String> list = new ArrayList<>();
        for (String line : out.split("\n")) {
            if (line.length() >= 3 && !line.startsWith("fatal:")) list.add(line);
            if (list.size() >= 30) break;
        }
        return list;
    }

    @Override
    public String runCommand(String dirPath, String command) {
        if (command == null || command.trim().isEmpty()) return "";
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        List<String> cmd = win
                ? Arrays.asList("cmd.exe", "/c", command)
                : Arrays.asList("sh", "-c", command);
        return exec(dirPath, cmd, 4000);
    }

    private static String exec(String dirPath, List<String> cmd, long timeoutMs) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            if (dirPath != null && Files.isDirectory(Paths.get(dirPath))) {
                pb.directory(Paths.get(dirPath).toFile());
            }
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int count = 0;
                while ((line = br.readLine()) != null && count < 40) {
                    if (count > 0) sb.append('\n');
                    sb.append(line);
                    count++;
                }
            }
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                sb.append("\n[Command timed out]");
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isBinaryFile(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        return BINARY_EXTS.contains(name.substring(dot).toLowerCase());
    }
}
