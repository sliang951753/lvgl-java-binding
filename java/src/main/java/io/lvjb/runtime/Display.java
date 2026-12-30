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

    /** W5 multi-series (v2): ver u8=2 | nser u8 | count u16 | pad u16 |
     *  nser*(axis u8|pad u8|pad u16|argb u32) | nser*count*i32 (series-major).
     *  All series share the point count; re-send replaces ALL. */
    public static byte[] seriesMulti(int[] axes, int[] argbs, int[][] values) {
        if (axes == null || axes.length == 0 || axes.length > 8
                || axes.length != argbs.length || axes.length != values.length)
            throw new IllegalArgumentException("axes/argbs/values must be equal, 1..8");
        int count = values[0] == null ? 0 : values[0].length;
        if (count == 0 || count > 512)
            throw new IllegalArgumentException("1..512 values required");
        for (int[] v : values)
            if (v == null || v.length != count)
                throw new IllegalArgumentException("all series must share the point count");
        int nser = axes.length;
        ByteBuffer b = ByteBuffer.allocate(6 + 8 * nser + 4 * nser * count)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 2).put((byte) nser).putShort((short) count).putShort((short) 0);
        for (int s = 0; s < nser; s++)
            b.put((byte) axes[s]).put((byte) 0).putShort((short) 0).putInt(argbs[s]);
        for (int s = 0; s < nser; s++)
            for (int v : values[s]) b.putInt(v);
        return b.array();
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

    /** Rich-text spans v2 (RichEdit): per-span ARGB color + pixel font size + flags
     *  (bit0=bold bit1=italic bit2=underline). Re-send replaces all. Fonts resolve
     *  via FontRegistry; "&lt;base&gt;-bold/-italic/-bolditalic" variants are preferred
     *  when registered, else base family + FreeType style synthesis (lesson 142). */
    public static byte[] spansV2(String[] texts, int[] argbs, int[] sizes, int[] flags) {
        if (texts == null || argbs == null || sizes == null || flags == null
                || texts.length == 0 || texts.length != argbs.length
                || texts.length != sizes.length || texts.length != flags.length)
            throw new IllegalArgumentException("texts/argbs/sizes/flags must be equal non-empty arrays");
        byte[][] utf8 = new byte[texts.length][];
        int total = 4;
        for (int i = 0; i < texts.length; i++) {
            utf8[i] = texts[i].getBytes(StandardCharsets.UTF_8);
            if (utf8[i].length > 0xFFFF) throw new IllegalArgumentException("span text too long");
            total += 10 + utf8[i].length;   /* argb u32 + size u16 + flags u16 + len u16 */
        }
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) texts.length);
        for (int i = 0; i < texts.length; i++)
            b.putInt(argbs[i]).putShort((short) sizes[i]).putShort((short) flags[i])
                    .putShort((short) utf8[i].length).put(utf8[i]);
        return b.array();
    }

    // --- W5: scale content (append-only) ---

    /** SCALE_SECTIONS blob v1: ver|pad|count u16|count*(min i32|max i32|argb u32).
     *  One-shot per scale node (LVGL has no remove-section API). */
    public static byte[] scaleSections(int[] mins, int[] maxs, int[] argbs) {
        if (mins == null || mins.length == 0 || mins.length > 16
                || mins.length != maxs.length || mins.length != argbs.length)
            throw new IllegalArgumentException("mins/maxs/argbs must be equal, 1..16");
        ByteBuffer b = ByteBuffer.allocate(4 + 12 * mins.length)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) mins.length);
        for (int i = 0; i < mins.length; i++) {
            b.putInt(mins[i]).putInt(maxs[i]).putInt(argbs[i]);
        }
        return b.array();
    }

    /** SCALE_TEXT_SRC: "\n"-joined major-tick labels. */
    public static String scaleText(String... labels) {
        if (labels == null || labels.length == 0)
            throw new IllegalArgumentException("labels");
        for (String s : labels)
            if (s == null || s.indexOf('\n') >= 0)
                throw new IllegalArgumentException("label must be non-null, no newline");
        return String.join("\n", labels);
    }
}