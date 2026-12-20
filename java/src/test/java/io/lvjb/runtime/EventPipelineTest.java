package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import io.lvjb.generated.LvEventCode;

import static org.junit.jupiter.api.Assertions.*;

/** Event record decoding + dispatcher isolation semantics. */
class EventPipelineTest {

    private static ByteBuffer oneRecord(int type, int code, int nodeId) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) type).putShort((short) code).putInt(nodeId)
         .putInt(9).putInt(100).putInt(Float.floatToIntBits(1.5f)).putLong(123456L);
        return b;
    }

    @Test
    void recordDecode() {
        ByteBuffer b = oneRecord(EventRecord.TYPE_INPUT, LvEventCode.CLICKED, 7);
        EventRecord[] rs = EventRecord.decode(b, 1);
        assertEquals(1, rs.length);
        assertEquals(EventRecord.TYPE_INPUT, rs[0].recordType);
        assertEquals(LvEventCode.CLICKED, rs[0].eventCode);
        assertEquals(7, rs[0].nodeId);
        assertEquals(9, rs[0].seq);
        assertEquals(100, rs[0].payload0);
        assertEquals(1.5f, rs[0].payload1AsFloat());
        assertEquals(123456L, rs[0].timestampMs);
    }

    @Test
    void wrongEndianRejected() {
        ByteBuffer b = ByteBuffer.allocateDirect(32); // BE default
        assertThrows(IllegalArgumentException.class, () -> EventRecord.decode(b, 1));
    }

    @Test
    void overlongCountRejected() {
        ByteBuffer b = oneRecord(1, 1, 1);
        assertThrows(IllegalArgumentException.class, () -> EventRecord.decode(b, 2));
    }

    @Test
    void dispatchToListener() {
        EventDispatcher d = new EventDispatcher();
        int[] hits = new int[1];
        d.on(7, EventMask.CLICKED, e -> hits[0]++);
        d.dispatch(EventRecord.decode(oneRecord(EventRecord.TYPE_INPUT, LvEventCode.CLICKED, 7), 1));
        assertEquals(1, hits[0]);
        // different node: no hit
        d.dispatch(EventRecord.decode(oneRecord(EventRecord.TYPE_INPUT, LvEventCode.CLICKED, 8), 1));
        assertEquals(1, hits[0]);
        // different code: no hit
        d.dispatch(EventRecord.decode(oneRecord(EventRecord.TYPE_INPUT, LvEventCode.PRESSED, 7), 1));
        assertEquals(1, hits[0]);
    }

    @Test
    void throwingListenerIsolated() {
        EventDispatcher d = new EventDispatcher();
        int[] hits = new int[1];
        d.on(7, EventMask.CLICKED, e -> { throw new RuntimeException("boom"); });
        d.on(7, EventMask.CLICKED, e -> hits[0]++);
        d.dispatch(EventRecord.decode(oneRecord(EventRecord.TYPE_INPUT, LvEventCode.CLICKED, 7), 1));
        assertEquals(1, hits[0]); // second listener still ran
        var failures = d.drainFailures();
        assertEquals(1, failures.size());
        assertEquals("boom", failures.get(0).error.getMessage());
        assertTrue(d.drainFailures().isEmpty());
    }

    @Test
    void multiBitMaskRejected() {
        EventDispatcher d = new EventDispatcher();
        assertThrows(IllegalArgumentException.class,
                () -> d.on(1, EventMask.CLICKED | EventMask.PRESSED, e -> {}));
    }

    @Test
    void maskToLvCodeRoundTrip() {
        assertEquals(LvEventCode.CLICKED, EventMask.toLvEventCode(EventMask.CLICKED));
        assertEquals(LvEventCode.VALUE_CHANGED, EventMask.toLvEventCode(EventMask.VALUE_CHANGED));
        assertEquals(-1, EventMask.toLvEventCode(0));
    }

    // ---- D0: SIZE_CHANGED / PRESSING ---------------------------------------

    @Test
    void d0MaskBits() {
        assertEquals(1 << 14, EventMask.SIZE_CHANGED);
        assertEquals(1 << 15, EventMask.PRESSING);
        assertEquals(LvEventCode.SIZE_CHANGED, EventMask.toLvEventCode(EventMask.SIZE_CHANGED));
        assertEquals(LvEventCode.PRESSING, EventMask.toLvEventCode(EventMask.PRESSING));
        assertEquals(7, EventRecord.TYPE_SIZE);
    }

    @Test
    void sizeRecordDispatch() {
        EventDispatcher d = new EventDispatcher();
        int[] wh = new int[2];
        d.on(42, EventMask.SIZE_CHANGED, e -> { wh[0] = e.payload0; wh[1] = e.payload1; });
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_SIZE).putShort((short) LvEventCode.SIZE_CHANGED)
         .putInt(42).putInt(1).putInt(270).putInt(64).putLong(5L);
        d.dispatch(EventRecord.decode(b, 1));
        assertEquals(270, wh[0]);
        assertEquals(64, wh[1]);
    }

    @Test
    void pressingDispatchAndUnsubscribe() {
        EventDispatcher d = new EventDispatcher();
        int[] hits = new int[1];
        EventDispatcher.Listener l = e -> hits[0]++;
        d.on(9, EventMask.PRESSING, l);
        d.dispatch(EventRecord.decode(oneRecord(EventRecord.TYPE_INPUT, LvEventCode.PRESSING, 9), 1));
        assertEquals(1, hits[0]);
        d.off(9, EventMask.PRESSING, l);
        d.dispatch(EventRecord.decode(oneRecord(EventRecord.TYPE_INPUT, LvEventCode.PRESSING, 9), 1));
        assertEquals(1, hits[0]);   // unsubscribed
    }
}