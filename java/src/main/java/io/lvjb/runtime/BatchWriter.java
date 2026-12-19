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

    public static final int VT_I32 = 1;
    public static final int VT_U32 = 2;
    public static final int VT_F32 = 3;
    public static final int VT_STR = 4;
    public static final int VT_BLOB = 5;

    private final ByteBuffer buf;
    private int opCount;

    public BatchWriter(int capacity) {
        buf = ByteBuffer.allocateDirect(capacity).order(ByteOrder.LITTLE_ENDIAN);
        buf.position(HEADER_SIZE); // header patched in finish()
    }

    public void create(int id, int parentId, WidgetType type, int eventMask) {
        buf.put((byte) OP_CREATE).putInt(id).putInt(parentId)
           .putShort((short) type.wire).putInt(eventMask);
        opCount++;
    }

    public void delete(int id) {
        buf.put((byte) OP_DELETE).putInt(id);
        opCount++;
    }

    public void reparent(int id, int newParentId, int index) {
        buf.put((byte) OP_REPARENT).putInt(id).putInt(newParentId).putShort((short) index);
        opCount++;
    }

    public void reorder(int id, int index) {
        buf.put((byte) OP_REORDER).putInt(id).putShort((short) index);
        opCount++;
    }

    /** props: propId -> Integer | Float | String | byte[] (blob). */
    public void update(int id, Map<Integer, Object> props) {
        if (props.isEmpty()) throw new IllegalArgumentException("empty UPDATE");
        if (props.size() > 0xFFFF) throw new IllegalArgumentException("too many props");
        buf.put((byte) OP_UPDATE).putInt(id).putShort((short) props.size());
        for (Map.Entry<Integer, Object> e : props.entrySet()) {
            int propId = e.getKey();
            Object v = e.getValue();
            buf.putShort((short) propId);
            if (v instanceof Integer) {
                int iv = (Integer) v;
                // color props travel as U32, everything else I32
                boolean unsigned = propId == PropId.BG_COLOR || propId == PropId.TEXT_COLOR
                        || propId == PropId.BORDER_COLOR;
                buf.put((byte) (unsigned ? VT_U32 : VT_I32)).putInt(iv);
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