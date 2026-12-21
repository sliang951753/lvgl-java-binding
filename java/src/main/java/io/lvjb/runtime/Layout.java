package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * M4c layout descriptors + size helpers. Flex and grid are declarative
 * container/child properties carried as BLOB props; C maps them onto
 * lv_obj_set_flex_* / lv_obj_set_grid_* (LVGL owns layout computation).
 *
 * Size helpers encode into the existing WIDTH/HEIGHT/X/Y I32 props:
 *   px(v)          plain pixels
 *   pct(v)         LVGL percent coordinate  (LV_PCT)
 *   contentSize()  LV_SIZE_CONTENT
 * Encodings mirror lvgl core/lv_area.h; C re-derives them from the same
 * constants so Java never needs LVGL headers.
 *
 * Blob formats v1 (LE), all start u8 version=1:
 *
 * FLEX (14B):      ver u8 | flow u8 (LvFlexFlow value) |
 *                  main u8 | cross u8 | track u8 (LvFlexAlign values) |
 *                  pad3 u8 | pad_row i32 | pad_column i32
 *                  (flow 0xFF = clear layout back to NONE)
 * FLEX_ITEM (4B):  ver u8 | grow u8 | pad u16
 * GRID:            ver u8 | colCount u8 | rowCount u8 | pad u8 |
 *                  cols (colCount x i32) | rows (rowCount x i32)
 *                  track values: px, GRID_FR(n), GRID_CONTENT
 * GRID_CELL (8B):  ver u8 | colPos u8 | colSpan u8 | rowPos u8 | rowSpan u8 |
 *                  colAlign u8 | rowAlign u8 | pad u8 (LvGridAlign values)
 */
public final class Layout {
    private Layout() {}

    // ---- size encodings (mirror lvgl core/lv_area.h LV_PCT exactly) -------
    private static final int SPEC = 0x20000000;          // LV_COORD_TYPE_SPEC (1<<29)
    private static final int COORD_MAX = 0x1FFFFFFF;     // (1<<29)-1
    private static final int PCT_POS_MAX = (COORD_MAX - 1) / 2;
    /** LV_PCT(v): percent of parent, clamped like the C macro. */
    public static int pct(int v) {
        int stored = v < 0 ? PCT_POS_MAX - Math.max(v, -PCT_POS_MAX)
                           : Math.min(v, PCT_POS_MAX);
        return SPEC | stored;
    }
    /** LV_SIZE_CONTENT: size to fit children. */
    public static int contentSize() { return SPEC | COORD_MAX; }
    public static int px(int v) { return v; }

    // ---- grid track helpers (mirror LV_GRID_FR / LV_GRID_CONTENT) ---------
    public static int gridFr(int n) { return COORD_MAX - 100 + n; }
    public static final int GRID_CONTENT = COORD_MAX - 101;

    // ---- flex ---------------------------------------------------------------
    /** flow: LvFlexFlow value; main/cross/track: LvFlexAlign values. */
    public static byte[] flexContainer(int flow, int main, int cross, int track,
                                       int padRow, int padColumn) {
        ByteBuffer b = buf(14);
        b.put((byte) 1).put((byte) flow).put((byte) main).put((byte) cross)
         .put((byte) track).put((byte) 0).putInt(padRow).putInt(padColumn);
        return b.array();
    }
    /** Sentinel blob: clears layout (LV_LAYOUT_NONE). */
    public static byte[] flexClear() {
        return flexContainer(0xFF, 0, 0, 0, 0, 0);
    }
    public static byte[] flexItem(int grow) {
        ByteBuffer b = buf(4);
        b.put((byte) 1).put((byte) grow).putShort((short) 0);
        return b.array();
    }
    /** v2: grow + new-track flag (forces a fresh track in ROW_WRAP/COLUMN_WRAP
     *  parents — the original demo stacks full-width chart cards this way). */
    public static byte[] flexItem(int grow, boolean newTrack) {
        ByteBuffer b = buf(4);
        b.put((byte) 2).put((byte) grow).put((byte) (newTrack ? 1 : 0)).put((byte) 0);
        return b.array();
    }

    // ---- grid ---------------------------------------------------------------
    public static byte[] gridContainer(int[] cols, int[] rows) {
        if (cols.length == 0 || rows.length == 0
                || cols.length > 255 || rows.length > 255)
            throw new IllegalArgumentException("track counts 1..255");
        ByteBuffer b = buf(4 + 4 * (cols.length + rows.length));
        b.put((byte) 1).put((byte) cols.length).put((byte) rows.length).put((byte) 0);
        for (int c : cols) b.putInt(c);
        for (int r : rows) b.putInt(r);
        return b.array();
    }

    /** W5d: SUBGRID — NULL track arrays: inherit the parent card's grid
     *  sliced at this node's GRID_CELL (LVGL grid_dsc_array(NULL,NULL)).
     *  The node MUST have a GRID_CELL on a grid parent. v2 wire. */
    public static byte[] subgrid() {
        ByteBuffer b = buf(4);
        b.put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        return b.array();
    }
    /** aligns: LvGridAlign values. spans >= 1. */
    public static byte[] gridCell(int colPos, int colSpan, int rowPos, int rowSpan,
                                  int colAlign, int rowAlign) {
        if (colSpan < 1 || rowSpan < 1) throw new IllegalArgumentException("span >= 1");
        ByteBuffer b = buf(8);
        b.put((byte) 1).put((byte) colPos).put((byte) colSpan)
         .put((byte) rowPos).put((byte) rowSpan)
         .put((byte) colAlign).put((byte) rowAlign).put((byte) 0);
        return b.array();
    }

    private static ByteBuffer buf(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }
}
