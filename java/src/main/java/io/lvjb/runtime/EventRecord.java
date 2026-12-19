package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Decoder for the fixed 32-byte native event records
 * (docs/design-events-and-vector.md §1.3). Reads from the direct buffer
 * filled by {@link NativeBridge#pollEvents(ByteBuffer)}.
 */
public final class EventRecord {
    public static final int SIZE = 32;

    public static final int TYPE_INPUT = 1;
    public static final int TYPE_VALUE = 2;
    public static final int TYPE_GESTURE = 3;
    public static final int TYPE_LIFECYCLE = 4;
    public static final int TYPE_OVERFLOW = 5;

    public final int recordType;
    public final int eventCode;   // LvEventCode value
    public final int nodeId;
    public final long seq;        // u32 on wire
    public final int payload0;
    public final int payload1;
    public final long timestampMs;

    private EventRecord(ByteBuffer b) {
        recordType = b.getShort() & 0xFFFF;
        eventCode = b.getShort() & 0xFFFF;
        nodeId = b.getInt();
        seq = b.getInt() & 0xFFFFFFFFL;
        payload0 = b.getInt();
        payload1 = b.getInt();
        timestampMs = b.getLong();
    }

    public float payload1AsFloat() { return Float.intBitsToFloat(payload1); }

    /** Decode {@code count} records from position 0; buffer must be LE. */
    public static EventRecord[] decode(ByteBuffer buf, int count) {
        if (buf.order() != ByteOrder.LITTLE_ENDIAN) {
            throw new IllegalArgumentException("event buffer must be LITTLE_ENDIAN");
        }
        if (count * SIZE > buf.capacity()) {
            throw new IllegalArgumentException("count exceeds buffer capacity");
        }
        EventRecord[] out = new EventRecord[count];
        buf.position(0);
        for (int i = 0; i < count; i++) out[i] = new EventRecord(buf);
        return out;
    }

    @Override public String toString() {
        return "Event(type=" + recordType + ", code=" + eventCode
                + ", node=" + nodeId + ", seq=" + seq + ")";
    }
}