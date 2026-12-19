package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * W4 media descriptors for payloads LVGL retains by pointer.
 *
 * Blob formats (LE), mirrored in lvjb_media2.c / lvjb_widgets.c:
 * ANIM_FRAMES:  ver u8=1 | pad u8 | count u16 | count * (len u16 | path utf8)
 *               Paths are LVGL fs paths ("A:..." files or "J:..." assets).
 *               FULL REPLACE: re-sending swaps the frame array.
 * IMGBTN_SRC:   state u8 | pad u8 | pad u16 | 3 * (len u16 | path utf8)
 *               Parts: left, middle, right; len 0 = unset (NULL).
 * LOTTIE_SIZE:  w i32 | h i32 (allocates the aligned draw buffer C-side).
 *
 * Scalar props (ANIM_DURATION/REPEAT/START, QR_*, BC_*, GIF_RESTART/PAUSE)
 * are plain I32/U32/STR sets.
 */
public final class Media2 {
    private Media2() {}

    /** animimage frame sources (fs paths). */
    public static byte[] animFrames(String... paths) {
        if (paths == null || paths.length == 0 || paths.length > 256)
            throw new IllegalArgumentException("1..256 frames required");
        byte[][] utf8 = new byte[paths.length][];
        int total = 4;
        for (int i = 0; i < paths.length; i++) {
            utf8[i] = paths[i].getBytes(StandardCharsets.UTF_8);
            if (utf8[i].length == 0 || utf8[i].length > 0xFFFF)
                throw new IllegalArgumentException("frame path length");
            total += 2 + utf8[i].length;
        }
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) paths.length);
        for (byte[] p : utf8) b.putShort((short) p.length).put(p);
        return b.array();
    }

    /** imagebutton per-state sources; null part = unset. state: 0..5. */
    public static byte[] imageButtonSrc(int state, String left, String mid, String right) {
        if (state < 0 || state > 5) throw new IllegalArgumentException("state 0..5");
        String[] parts = {left, mid, right};
        byte[][] utf8 = new byte[3][];
        int total = 4;
        for (int i = 0; i < 3; i++) {
            utf8[i] = parts[i] == null ? new byte[0] : parts[i].getBytes(StandardCharsets.UTF_8);
            total += 2 + utf8[i].length;
        }
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) state).put((byte) 0).putShort((short) 0);
        for (byte[] p : utf8) b.putShort((short) p.length).put(p);
        return b.array();
    }

    /** lottie draw-buffer size (buffer allocated + owned C-side). */
    public static byte[] lottieSize(int w, int h) {
        if (w <= 0 || h <= 0 || w > 2048 || h > 2048)
            throw new IllegalArgumentException("size 1..2048");
        ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(w).putInt(h);
        return b.array();
    }
}