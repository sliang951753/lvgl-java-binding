package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * W3 data-display descriptors: chart series / table cells / spans.
 *
 * Blob formats (LE), mirrored in lvjb_display.c:
 * CHART_AXIS (12B): axis u8 | pad u8 | pad u16 | min i32 | max i32
 * DIV_LINES  (4B):  hdiv u16 | vdiv u16
 * SERIES (10B hdr): ver u8=1 | axis u8 | count u16 | pad u16 | argb u32
 *                   | count * i32 values. FULL REPLACE: re-sending swaps
 *                   the chart's series (old one removed engine-side).
 * COL_WIDTH  (8B):  col u16 | pad u16 | width i32
 * CELL:             row u16 | col u16 | ctrl u8 | pad u8 | len u16 | utf8
 * SPANS:            ver u8=1 | pad u8 | count u16
 *                   | count * (argb u32 | len u16 | utf8). FULL REPLACE.
 *
 * Scalar props (CHART_TYPE/POINT_COUNT/SCALE_MODE/TICK_COUNT/...) are
 * plain I32 sets; arclabel ARC_START/ARC_SIZE are F32 degrees.
 */
public final class Display {
    private Display() {}

    /** One chart series (v1: single series per set; re-send replaces). */
    public static byte[] series(int axis, int argb, int[] values) {
        if (values == null || values.length == 0 || values.length > 512)
            throw new IllegalArgumentException("1..512 values required");
        // header 10B: ver u8 | axis u8 | count u16 | pad u16 | argb u32
        ByteBuffer b = ByteBuffer.allocate(10 + 4 * values.length)
                                 .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) axis).putShort((short) values.length)
         .putShort((short) 0).putInt(argb);
        for (int v : values) b.putInt(v);
        byte[] out = new byte[b.position()];
        b.flip();
        b.get(out);
        return out;
    }

    public static byte[] chartAxis(int axis, int min, int max) {
        ByteBuffer b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) axis).put((byte) 0).putShort((short) 0).putInt(min).putInt(max);
        return b.array();
    }

    public static byte[] divLines(int hdiv, int vdiv) {
        ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) hdiv).putShort((short) vdiv);
        return b.array();
    }

    public static byte[] colWidth(int col, int width) {
        ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) col).putShort((short) 0).putInt(width);
        return b.array();
    }

    /** ctrl: LvTableCellCtrl bits (0 = plain). */
    public static byte[] cell(int row, int col, int ctrl, String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > 0xFFFF) throw new IllegalArgumentException("cell text too long");
        ByteBuffer b = ByteBuffer.allocate(8 + utf8.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) row).putShort((short) col)
         .put((byte) ctrl).put((byte) 0).putShort((short) utf8.length).put(utf8);
        return b.array();
    }

    /** Rich-text spans, one ARGB color per span; re-send replaces all. */
    public static byte[] spans(String[] texts, int[] argbs) {
        if (texts == null || argbs == null || texts.length == 0
                || texts.length != argbs.length)
            throw new IllegalArgumentException("texts/argbs must be equal non-empty arrays");
        byte[][] utf8 = new byte[texts.length][];
        int total = 4;
        for (int i = 0; i < texts.length; i++) {
            utf8[i] = texts[i].getBytes(StandardCharsets.UTF_8);
            if (utf8[i].length > 0xFFFF) throw new IllegalArgumentException("span text too long");
            total += 6 + utf8[i].length;
        }
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) texts.length);
        for (int i = 0; i < texts.length; i++)
            b.putInt(argbs[i]).putShort((short) utf8[i].length).put(utf8[i]);
        return b.array();
    }
}