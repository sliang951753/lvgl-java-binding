package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * W2 navigation descriptors: tileview tiles + calendar dates.
 *
 * Container kinds: create TAB_PAGE/TILE nodes with the tabview/tileview
 * as parent — C materializes the internal lv object (add_tab/add_tile)
 * and registers it under the Java node id, so children parent normally.
 *
 * Blob formats (LE), mirrored in lvjb_nav.c:
 * TILE_DESC (4B):   col u8 | row u8 | dir u8 (LvDir bits) | pad u8
 * ACTIVE_TILE (2B): col u8 | row u8
 * CAL date (4B):    year u16 | month u8 (1..12) | day u8 (1..31; pad for SHOWN)
 * CAL_HIGHLIGHT:    ver u8=1 | pad u8 | count u16 | count * (year u16, month u8, day u8)
 */
public final class Nav {
    private Nav() {}

    /** Calendar header kinds (CAL_HEADER prop; adds once per node). */
    public static final int HEADER_NONE = 0, HEADER_ARROW = 1, HEADER_DROPDOWN = 2;

    public static byte[] tileDesc(int col, int row, int dir) {
        checkByte(col, "col"); checkByte(row, "row");
        if ((dir & ~0x0F) != 0) throw new IllegalArgumentException("dir " + dir);
        return new byte[]{(byte) col, (byte) row, (byte) dir, 0};
    }

    public static byte[] activeTile(int col, int row) {
        checkByte(col, "col"); checkByte(row, "row");
        return new byte[]{(byte) col, (byte) row};
    }

    /** CAL_TODAY / CAL_SHOWN payload. */
    public static byte[] date(int year, int month, int day) {
        if (year < 0 || year > 0xFFFF) throw new IllegalArgumentException("year " + year);
        if (month < 1 || month > 12) throw new IllegalArgumentException("month " + month);
        if (day < 1 || day > 31) throw new IllegalArgumentException("day " + day);
        ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) year).put((byte) month).put((byte) day);
        return b.array();
    }

    /** CAL_HIGHLIGHT payload: parallel year/month/day arrays. */
    public static byte[] highlight(int[] years, int[] months, int[] days) {
        if (years == null || months == null || days == null
                || years.length == 0 || years.length != months.length
                || years.length != days.length || years.length > 0xFFFF)
            throw new IllegalArgumentException("date arrays");
        ByteBuffer b = ByteBuffer.allocate(4 + 4 * years.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) years.length);
        for (int i = 0; i < years.length; i++) {
            byte[] d = date(years[i], months[i], days[i]);
            b.put(d);
        }
        return b.array();
    }

    /** MSG_BUTTONS payload: "\n"-joined footer labels. */
    public static String msgButtons(String... labels) {
        if (labels == null || labels.length == 0)
            throw new IllegalArgumentException("labels");
        for (String s : labels)
            if (s == null || s.isEmpty() || s.indexOf('\n') >= 0)
                throw new IllegalArgumentException("label: " + s);
        return String.join("\n", labels);
    }

    private static void checkByte(int v, String what) {
        if (v < 0 || v > 255) throw new IllegalArgumentException(what + " " + v);
    }
}