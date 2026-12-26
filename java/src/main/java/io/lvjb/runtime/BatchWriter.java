package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Encodes state diffs into the v1 wire batch (docs/design.md §7.2,
 * native/include/lvjb/lvjb_batch.h). Little-endian, direct buffer.
 *
 * Pure encoder: no native calls, java.base only. Unit-tested byte-for-byte.
 */
public final class BatchWriter {
    public static final int MAGIC = 0x31424A4C;      // 'LJB1' LE
    public static final int VERSION = 1;
    public static final int HEADER_SIZE = 16;

    public static final int OP_CREATE = 1;
    public static final int OP_UPDATE = 2;
    public static final int OP_DELETE = 3;
    public static final int OP_REPARENT = 4;
    public static final int OP_REORDER = 5;
    public static final int OP_THEME_SET = 6;
    public static final int OP_STYLE_DEF = 7;
    public static final int OP_STYLE_DEL = 8;

    public static final int VT_I32 = 1;
    public static final int VT_U32 = 2;
    public static final int VT_F32 = 3;
    public static final int VT_STR = 4;
    public static final int VT_BLOB = 5;
    public static final int VT_UNSET = 6;

    /** Sentinel value in Node.dirtyProps for VT_UNSET (0 payload bytes). */
    public static final Object UNSET = new Object() {
        @Override public String toString() { return "UNSET"; }
    };

    private ByteBuffer buf;
    private int opCount;

    public BatchWriter(int capacity) {
        buf = ByteBuffer.allocateDirect(capacity).order(ByteOrder.LITTLE_ENDIAN);
        buf.position(HEADER_SIZE); // header patched in finish()
    }

    /**
     * Reuse the (possibly grown) direct buffer for the next batch —
     * state-thread only, single writer. Keeps steady-state frames
     * allocation-free. Capacity shrinks back toward 64K after an
     * oversized batch (asset/font blobs) so small diffs still report a
     * small remaining(); ensure() re-grows on demand.
     */
    public void reset() {
        buf.clear();
        if (buf.capacity() > 64 * 1024) {
            buf = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.LITTLE_ENDIAN);
        }
        buf.position(HEADER_SIZE);
        opCount = 0;
    }

    /** Grow the direct buffer when a large blob (e.g. jar asset bytes)
     * would overflow. Position/opCount survive; capacity doubles. */
    private void ensure(int extra) {
        if (buf.remaining() >= extra) return;
        int cap = buf.capacity();
        int pos = buf.position();
        while (cap - pos < extra) cap *= 2;
        ByteBuffer nb = ByteBuffer.allocateDirect(cap).order(ByteOrder.LITTLE_ENDIAN);
        buf.flip();
        nb.put(buf);
        nb.position(pos);
        buf = nb;
    }

    /** S2: re-init the LVGL default theme (not node-scoped).
     *  Emitted FIRST in a batch so every CREATE in the same batch is
     *  themed with the new palette/font. 12 bytes incl. opcode. */
    public void themeSet(int primaryArgb, int secondaryArgb, boolean dark, int fontSize) {
        ensure(12);
        buf.put((byte) OP_THEME_SET).putInt(primaryArgb).putInt(secondaryArgb)
           .put((byte) (dark ? 1 : 0)).put((byte) fontSize).putShort((short) 0);
        opCount++;
    }

    /**
     * S1: define/replace a shared style. {@code payload} is Style.encode():
     * ver u8 | pad u8 | prop_count u16 | entries(prop u8|vt u8|pad u16|val u32).
     * Not node-scoped; C refreshes every attached node in one call.
     */
    public void styleDef(int styleId, byte[] payload) {
        ensure(5 + payload.length);
        buf.put((byte) OP_STYLE_DEF).putInt(styleId).put(payload);
        opCount++;
    }

    /** S1: free a shared style (C unbinds it from all users first). */
    public void styleDel(int styleId) {
        ensure(5);
        buf.put((byte) OP_STYLE_DEL).putInt(styleId);
        opCount++;
    }

    public void create(int id, int parentId, WidgetType type, int eventMask) {
        ensure(15);
        buf.put((byte) OP_CREATE).putInt(id).putInt(parentId)
           .putShort((short) type.wire).putInt(eventMask);
        opCount++;
    }

    public void delete(int id) {
        ensure(5);
        buf.put((byte) OP_DELETE).putInt(id);
        opCount++;
    }

    public void reparent(int id, int newParentId, int index) {
        ensure(11);
        buf.put((byte) OP_REPARENT).putInt(id).putInt(newParentId).putShort((short) index);
        opCount++;
    }

    public void reorder(int id, int index) {
        ensure(7);
        buf.put((byte) OP_REORDER).putInt(id).putShort((short) index);
        opCount++;
    }

    /** props: propId -> Integer | Color | Float | String | byte[] (blob).
     *  H1: Color stays a typed value — VT_U32 is derived from the value's
     *  type, not a hardcoded prop-id list (new color props can't misencode). */
    public void update(int id, Map<Integer, Object> props) {
        if (props.isEmpty()) throw new IllegalArgumentException("empty UPDATE");
        if (props.size() > 0xFFFF) throw new IllegalArgumentException("too many props");
        int need = 7;
        for (Object v : props.values()) {
            need += 3;
            if (v == UNSET) { /* 0 payload bytes */ }
            else if (v instanceof String) need += 2 + ((String) v).getBytes(StandardCharsets.UTF_8).length;
            else if (v instanceof byte[]) need += 4 + ((byte[]) v).length;
            else need += 4;
        }
        ensure(need);
        buf.put((byte) OP_UPDATE).putInt(id).putShort((short) props.size());
        for (Map.Entry<Integer, Object> e : props.entrySet()) {
            int propId = e.getKey();
            Object v = e.getValue();
            buf.putShort((short) propId);
            if (v == UNSET) {
                buf.put((byte) VT_UNSET);
            } else if (v instanceof Color) {
                buf.put((byte) VT_U32).putInt(((Color) v).argb);
            } else if (v instanceof Integer) {
                buf.put((byte) VT_I32).putInt((Integer) v);
            } else if (v instanceof Float) {
                buf.put((byte) VT_F32).putFloat((Float) v);
            } else if (v instanceof String) {
                byte[] utf8 = ((String) v).getBytes(StandardCharsets.UTF_8);
                if (utf8.length > 0xFFFF) throw new IllegalArgumentException("string too long");
                buf.put((byte) VT_STR).putShort((short) utf8.length).put(utf8);
            } else if (v instanceof byte[]) {
                byte[] blob = (byte[]) v;
                buf.put((byte) VT_BLOB).putInt(blob.length).put(blob);
            } else {
                throw new IllegalArgumentException("unsupported value type: "
                        + (v == null ? "null" : v.getClass().getName()));
            }
        }
        opCount++;
    }

    /** Emit an ordered list of [propId, value] commands in ONE OP_UPDATE
     *  (allows repeated propIds such as multiple TABLE CELL / COL_WIDTH ops). */
    public void updateList(int id, java.util.List<Object[]> entries) {
        if (entries.isEmpty()) return;
        if (entries.size() > 0xFFFF) throw new IllegalArgumentException("too many props");
        int need = 7;
        for (Object[] pair : entries) {
            Object v = pair[1];
            need += 3;
            if (v == UNSET) { /* 0 payload bytes */ }
            else if (v instanceof String) need += 2 + ((String) v).getBytes(StandardCharsets.UTF_8).length;
            else if (v instanceof byte[]) need += 4 + ((byte[]) v).length;
            else need += 4;
        }
        ensure(need);
        buf.put((byte) OP_UPDATE).putInt(id).putShort((short) entries.size());
        for (Object[] pair : entries) {
            int propId = (Integer) pair[0];
            Object v = pair[1];
            buf.putShort((short) propId);
            if (v == UNSET) {
                buf.put((byte) VT_UNSET);
            } else if (v instanceof Color) {
                buf.put((byte) VT_U32).putInt(((Color) v).argb);
            } else if (v instanceof Integer) {
                buf.put((byte) VT_I32).putInt((Integer) v);
            } else if (v instanceof Float) {
                buf.put((byte) VT_F32).putFloat((Float) v);
            } else if (v instanceof String) {
                byte[] utf8 = ((String) v).getBytes(StandardCharsets.UTF_8);
                if (utf8.length > 0xFFFF) throw new IllegalArgumentException("string too long");
                buf.put((byte) VT_STR).putShort((short) utf8.length).put(utf8);
            } else if (v instanceof byte[]) {
                byte[] blob = (byte[]) v;
                buf.put((byte) VT_BLOB).putInt(blob.length).put(blob);
            } else {
                throw new IllegalArgumentException("unsupported value type: "
                        + (v == null ? "null" : v.getClass().getName()));
            }
        }
        opCount++;
    }

    public int opCount() { return opCount; }

    /** Patch header, flip, return the ready-to-send slice (position 0). */
    public ByteBuffer finish(int seq) {
        if (opCount > 0xFFFF)
            throw new IllegalStateException("op count overflow: " + opCount);
        int end = buf.position();
        buf.putInt(0, MAGIC);
        buf.putShort(4, (short) VERSION);
        buf.putShort(6, (short) opCount);
        buf.putInt(8, seq);
        buf.putInt(12, 0);
        buf.position(0).limit(end);
        return buf;
    }
}