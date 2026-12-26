package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * W0 media descriptors: IMAGE pivot + LINE point arrays.
 *
 * IMG_SRC travels as a plain STR prop; the path uses LVGL's fs drive
 * letter convention ("A:/abs/path.png" — the POSIX driver letter is a
 * platform config, 'A' on all current ports). Angle/zoom are plain I32
 * props (0.1-degree units; 256 = 100%).
 *
 * Blob formats (LE), mirrored in lvjb_media.c:
 * IMG_PIVOT (8B):    x i32 | y i32 (fixed pair, no version header)
 * LINE_POINTS:       ver u8=1 | pad u8 | count u16 | count * (f32 x, f32 y)
 *                    (float = lv_point_precise_t with LV_USE_FLOAT)
 */
public final class Media {
    private Media() {}

    /** File path for IMG_SRC: prefixes the platform fs drive letter.
     *  Accepts POSIX (/...) and Windows (X:\..., X:/..., \\...) absolute paths. */
    public static String imagePath(String absolutePath) {
        if (!isAbsolutePath(absolutePath))
            throw new IllegalArgumentException("absolute path required: " + absolutePath);
        return "A:" + absolutePath;
    }

    private static boolean isAbsolutePath(String p) {
        if (p == null || p.isEmpty()) return false;
        if (p.charAt(0) == '/') return true;
        if (p.length() >= 2 && p.charAt(0) == '\\' && p.charAt(1) == '\\') return true;
        return p.length() >= 3
                && ((p.charAt(0) >= 'A' && p.charAt(0) <= 'Z')
                 || (p.charAt(0) >= 'a' && p.charAt(0) <= 'z'))
                && p.charAt(1) == ':'
                && (p.charAt(2) == '\\' || p.charAt(2) == '/');
    }

    public static byte[] pivot(int x, int y) {
        ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(x).putInt(y);
        return b.array();
    }

    /** Ordered polyline points; xs/ys must have equal, non-zero length. */
    public static byte[] linePoints(float[] xs, float[] ys) {
        if (xs == null || ys == null || xs.length == 0 || xs.length != ys.length)
            throw new IllegalArgumentException("xs/ys must be equal non-empty arrays");
        if (xs.length > 0xFFFF) throw new IllegalArgumentException("too many points");
        ByteBuffer b = ByteBuffer.allocate(4 + 8 * xs.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) xs.length);
        for (int i = 0; i < xs.length; i++) b.putFloat(xs[i]).putFloat(ys[i]);
        return b.array();
    }
}