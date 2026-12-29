package io.lvjb.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Thin JNI surface. Deliberately tiny: state lives in Java, rendering in C.
 *
 * <p>{@link #loadLibrary()} supports zero-config native loading in priority order:
 * <ol>
 *   <li>Explicit system property {@code -Dlvjb.native.path=/path/to/liblvjb_native.so}</li>
 *   <li>Standard {@link System#loadLibrary(String)} ({@code -Djava.library.path} or system lib path)</li>
 *   <li>Classpath auto-extraction from {@code /META-INF/native/<os>-<arch>/<lib>}</li>
 * </ol>
 */
public final class NativeBridge {
    private static final String LIB_BASE = "lvjb_native";
    private static volatile boolean loaded;

    private NativeBridge() {}

    /** Apply one declarative state batch: first {@code length} bytes of the
     *  direct LE buffer (H1: explicit length lets Java reuse one buffer). */
    public static native int applyBatch(ByteBuffer batch, int length);

    /**
     * Poll pending native events into {@code out} (direct ByteBuffer).
     * Returns number of event records written. Polled-first design avoids
     * cross-thread JNIEnv upcalls.
     */
    public static native int pollEvents(ByteBuffer out);

    /** Start the native render loop (port-owned thread). */
    public static native void start(int width, int height, String title);

    /** Stop and tear down. */
    public static native void stop();

    /** Thread-safe UTF-8 text readback for textarea/label nodes (returns "" if absent). */
    public static native String getText(int nodeId);

    /** Load {@code lvjb_native} once (explicit path -> java.library.path -> JAR resource extraction). */
    public static synchronized void loadLibrary() {
        if (loaded) return;

        // 1. Explicit path override
        String explicit = System.getProperty("lvjb.native.path", "").trim();
        if (!explicit.isEmpty()) {
            System.load(Paths.get(explicit).toAbsolutePath().toString());
            loaded = true;
            return;
        }

        // 2. Standard java.library.path / system library path
        UnsatisfiedLinkError sysErr;
        try {
            System.loadLibrary(LIB_BASE);
            loaded = true;
            return;
        } catch (UnsatisfiedLinkError err) {
            sysErr = err;
        }

        // 3. Classpath auto-extraction from /META-INF/native/<os>-<arch>/<libName>
        String platform = detectPlatform();
        String libFile = mappedLibraryName(platform);
        String resource = "/META-INF/native/" + platform + "/" + libFile;
        try (InputStream in = NativeBridge.class.getResourceAsStream(resource)) {
            if (in == null) {
                UnsatisfiedLinkError e = new UnsatisfiedLinkError(
                        "Failed to load native library '" + LIB_BASE + "' for " + platform
                                + ": not found on java.library.path and missing classpath resource " + resource
                                + " (original: " + sysErr.getMessage() + ")");
                e.initCause(sysErr);
                throw e;
            }
            byte[] bytes = readAllBytes(in);
            String tag = shortHash(bytes);
            Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"),
                    "lvjb-native-" + platform + "-" + tag);
            Files.createDirectories(cacheDir);
            Path target = cacheDir.resolve(libFile);
            if (!Files.isRegularFile(target) || Files.size(target) != bytes.length) {
                Path tmp = Files.createTempFile(cacheDir, LIB_BASE, ".tmp");
                Files.write(tmp, bytes);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            System.load(target.toAbsolutePath().toString());
            loaded = true;
        } catch (IOException ex) {
            UnsatisfiedLinkError e = new UnsatisfiedLinkError(
                    "Failed to extract native library " + resource + ": " + ex.getMessage());
            e.initCause(ex);
            throw e;
        }
    }

    /** Normalized platform classifier: e.g. {@code windows-x86_64}, {@code linux-aarch64}, {@code linux-x86_64}. */
    public static String detectPlatform() {
        String osRaw = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String os;
        if (osRaw.contains("win")) os = "windows";
        else if (osRaw.contains("mac") || osRaw.contains("darwin")) os = "macos";
        else os = "linux";

        String archRaw = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String arch;
        if (archRaw.equals("amd64") || archRaw.equals("x86_64")) arch = "x86_64";
        else if (archRaw.equals("aarch64") || archRaw.equals("arm64")) arch = "aarch64";
        else if (archRaw.startsWith("arm")) arch = "armhf";
        else arch = archRaw;

        return os + "-" + arch;
    }

    private static String mappedLibraryName(String platform) {
        if (platform.startsWith("windows-")) return LIB_BASE + ".dll";
        if (platform.startsWith("macos-"))   return "lib" + LIB_BASE + ".dylib";
        return "lib" + LIB_BASE + ".so";
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String shortHash(byte[] data) {
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(12);
            for (int i = 0; i < 6; i++) sb.append(String.format("%02x", dig[i] & 0xFF));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(data.length);
        }
    }
}
