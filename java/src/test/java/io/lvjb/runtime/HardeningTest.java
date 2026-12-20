package io.lvjb.runtime;

import io.lvjb.generated.LvEventCode;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * H1 hardening regressions: typed Color encoding, event unsubscribe,
 * listener cleanup, same-frame create+delete elision, opCount guard.
 */
class HardeningTest {

    // --- Color is a typed value: VT_U32 from the type, not a prop-id list ---

    @Test
    void colorEncodesU32OnAnyProp() {
        BatchWriter w = new BatchWriter(256);
        java.util.Map<Integer, Object> p = new java.util.LinkedHashMap<>();
        p.put(PropId.BG_COLOR, Color.of(0xFF112233));
        p.put(999, Color.of(0x80445566));   // hypothetical future color prop
        p.put(PropId.X, 7);
        w.update(1, p);
        ByteBuffer b = w.finish(1);
        b.position(16 + 7);                 // skip UPDATE header
        assertEquals(PropId.BG_COLOR, b.getShort());
        assertEquals(BatchWriter.VT_U32, b.get());
        assertEquals(0xFF112233, b.getInt());
        assertEquals(999, b.getShort());
        assertEquals(BatchWriter.VT_U32, b.get());
        assertEquals(0x80445566, b.getInt());
        assertEquals(PropId.X, b.getShort());
        assertEquals(BatchWriter.VT_I32, b.get());
        assertEquals(7, b.getInt());
    }

    @Test
    void nodeColorDedupByValue() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        n.set(PropId.BG_COLOR, Color.rgb(1, 2, 3));
        s.collectDiff();
        n.set(PropId.BG_COLOR, Color.rgb(1, 2, 3));  // equal value, new object
        assertNull(s.collectDiff());
        n.set(PropId.BG_COLOR, Color.rgb(1, 2, 4));
        assertNotNull(s.collectDiff());
        // typed getter returns Color now
        assertEquals(Color.rgb(1, 2, 4), n.get(PropId.BG_COLOR));
    }

    // --- setEvents: replace semantics (unsubscribe possible) ---

    @Test
    void setEventsReplacesMask() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.BUTTON, null);
        n.enableEvents(EventMask.CLICKED | EventMask.PRESSED);
        s.collectDiff();
        n.setEvents(EventMask.CLICKED);              // drop PRESSED
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        b.order(ByteOrder.LITTLE_ENDIAN).position(16);
        assertEquals(BatchWriter.OP_UPDATE, b.get());
        assertEquals(n.id(), b.getInt());
        assertEquals(1, b.getShort());
        assertEquals(PropId.EVENT_MASK, b.getShort());
        assertEquals(BatchWriter.VT_I32, b.get());
        assertEquals(EventMask.CLICKED, b.getInt());
        // same mask again: no-op
        n.setEvents(EventMask.CLICKED);
        assertNull(s.collectDiff());
        // zero silences
        n.setEvents(0);
        assertNotNull(s.collectDiff());
    }

    // --- EventDispatcher.off / forgetNode ---

    @Test
    void offRemovesOnlyThatListener() {
        EventDispatcher d = new EventDispatcher();
        AtomicInteger a = new AtomicInteger(), b = new AtomicInteger();
        EventDispatcher.Listener la = e -> a.incrementAndGet();
        EventDispatcher.Listener lb = e -> b.incrementAndGet();
        d.on(1, EventMask.CLICKED, la);
        d.on(1, EventMask.CLICKED, lb);
        d.dispatch(new EventRecord[]{rec(1, EventRecord.TYPE_INPUT, LvEventCode.CLICKED)});
        assertEquals(1, a.get()); assertEquals(1, b.get());
        d.off(1, EventMask.CLICKED, la);
        d.dispatch(new EventRecord[]{rec(1, EventRecord.TYPE_INPUT, LvEventCode.CLICKED)});
        assertEquals(1, a.get()); assertEquals(2, b.get());
        d.off(1, EventMask.CLICKED, lb);
        d.off(1, EventMask.CLICKED, lb);   // absent: no-op
    }

    @Test
    void forgetNodeDropsBothTables() {
        EventDispatcher d = new EventDispatcher();
        AtomicInteger n = new AtomicInteger();
        EventDispatcher.Listener l = e -> n.incrementAndGet();
        d.on(5, EventMask.CLICKED, l);
        d.on(5, EventMask.ANIM_READY, l);
        d.forgetNode(5);
        d.dispatch(new EventRecord[]{
                rec(5, EventRecord.TYPE_INPUT, LvEventCode.CLICKED),
                rec(5, EventRecord.TYPE_ANIM, EventRecord.ANIM_READY)});
        assertEquals(0, n.get());
    }

    @Test
    void storeDeleteForgetsListenersWhenWired() {
        StateStore s = new StateStore();
        EventDispatcher d = new EventDispatcher();
        s.setDispatcher(d);
        AtomicInteger n = new AtomicInteger();
        Node node = s.create(WidgetType.BUTTON, null);
        node.enableEvents(EventMask.CLICKED);
        d.on(node.id(), EventMask.CLICKED, e -> n.incrementAndGet());
        s.collectDiff();
        int id = node.id();
        s.delete(node);
        d.dispatch(new EventRecord[]{rec(id, EventRecord.TYPE_INPUT, LvEventCode.CLICKED)});
        assertEquals(0, n.get());
    }

    // --- same-frame create+delete: elided, no phantom DELETE ---

    @Test
    void createThenDeleteSameFrameEmitsNothing() {
        StateStore s = new StateStore();
        Node parent = s.create(WidgetType.OBJ, null);
        s.collectDiff();                             // parent on the wire
        Node tmp = s.create(WidgetType.LABEL, parent);
        Node tmpChild = s.create(WidgetType.LABEL, tmp);
        s.delete(tmp);                               // never sent
        assertNull(s.collectDiff());                 // no CREATE, no DELETE
        assertEquals(1, s.nodeCount());
        assertFalse(s.hasPendingChanges());
    }

    // --- opCount guard ---

    @Test
    void opCountOverflowThrows() {
        BatchWriter w = new BatchWriter(64);
        for (int i = 0; i <= 0xFFFF; i++) w.delete(i + 1);
        assertThrows(IllegalStateException.class, () -> w.finish(1));
    }

    private static EventRecord rec(int nodeId, int type, int code) {
        ByteBuffer b = ByteBuffer.allocate(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) type).putShort((short) code).putInt(nodeId);
        return EventRecord.decode(b, 1)[0];
    }
}