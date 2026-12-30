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
    /** A1': animation lifecycle. eventCode uses the ANIM_* codes below
     *  (binding-synthetic, NOT LvEventCode); payload0 = PropId (0=timeline). */
    public static final int TYPE_ANIM = 6;
    /** D0: layout size feedback (EventMask.SIZE_CHANGED).
     *  payload0 = current width, payload1 = current height. */
    public static final int TYPE_SIZE = 7;
    /** Chart primitives (append-only): CHART_GET_POINTS pull result.
     *  eventCode 0 = header (p0 pointCount, p1 content width),
     *  1 = geometry (p0 content height, p1 chart type),
     *  2 = content origin in the OBJECT box (p0 pad_left+border,
     *      p1 pad_top+border),
     *  3+idx = series (p0 packed y-range bias 32768, p1 ARGB color). */
    public static final int TYPE_CHART_POINTS = 8;
    /** Chart primitives: pressed-point feedback (CHART_PRESSED prop).
     *  payload0 = data-domain point index (-1 = released/none),
     *  payload1 = first-series value at that index. */
    public static final int TYPE_CHART_PRESSED = 9;
    /** Scroll feedback (EventMask.SCROLL): payload0/1 = current
     *  scroll_x/y of the scrolled object. Coalescible (drop-newest). */
    public static final int TYPE_SCROLL = 10;

    /** B5 (lesson 146): FONT_METRICS pull result. eventCode=fontSize,
     *  payload0=advance width, payload1=line height (monospace grid). */
    public static final int TYPE_FONT_METRICS = 11;

    /** TYPE_ANIM codes: reached declared target / timeline end. */
    public static final int ANIM_READY = 1;
    /** TYPE_ANIM codes: retargeted / policy removed / node deleted. */
    public static final int ANIM_CANCEL = 2;

    public final int recordType;
    public final int eventCode;   // LvEventCode value
    public final int nodeId;
    public final long seq;        // u32 on wire
    public final int payload0;
    public final int payload1;
    public final long timestampMs;

    private EventRecord(ByteBuffer b, int base) {
        // absolute reads: decode must not depend on (or mutate) the
        // caller's buffer position — a prior absolute get() loop or a
        // flipped buffer would otherwise shift the record window.
        recordType = b.getShort(base) & 0xFFFF;
        eventCode = b.getShort(base + 2) & 0xFFFF;
        nodeId = b.getInt(base + 4);
        seq = b.getInt(base + 8) & 0xFFFFFFFFL;
        payload0 = b.getInt(base + 12);
        payload1 = b.getInt(base + 16);
        timestampMs = b.getLong(base + 20);
    }

    /** Synthetic record constructor (unit tests / replay). */
    public EventRecord(int recordType, int eventCode, int nodeId,
                       int payload0, int payload1, long timestampMs) {
        this.recordType = recordType;
        this.eventCode = eventCode;
        this.nodeId = nodeId;
        this.seq = 0;
        this.payload0 = payload0;
        this.payload1 = payload1;
        this.timestampMs = timestampMs;
    }

    public float payload1AsFloat() { return Float.intBitsToFloat(payload1); }

    /** Decode {@code count} records from offset 0 (absolute reads; never
     *  touches the buffer's position). Buffer must be LE. */
    public static EventRecord[] decode(ByteBuffer buf, int count) {
        if (buf.order() != ByteOrder.LITTLE_ENDIAN) {
            throw new IllegalArgumentException("event buffer must be LITTLE_ENDIAN");
        }
        if (count * SIZE > buf.capacity()) {
            throw new IllegalArgumentException("count exceeds buffer capacity");
        }
        EventRecord[] out = new EventRecord[count];
        for (int i = 0; i < count; i++) out[i] = new EventRecord(buf, i * SIZE);
        return out;
    }

    @Override public String toString() {
        return "Event(type=" + recordType + ", code=" + eventCode
                + ", node=" + nodeId + ", seq=" + seq + ")";
    }
}