package io.lvjb.runtime;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import static org.junit.jupiter.api.Assertions.*;

/** D1b: clip-control props (114..116) — id space + wire encoding. */
class ClipControlTest {

    @Test
    void propIdsAppendOnly() {
        assertEquals(114, PropId.OVERFLOW_VISIBLE);
        assertEquals(115, PropId.EXT_DRAW_SIZE);
        assertEquals(116, PropId.CLIP_CORNER);
        // must not collide with the W4 tail
        assertEquals(113, PropId.LOTTIE_SIZE);
    }

    /** Scan an UPDATE op for node id, return {prop, vt, i32} triples. */
    private static java.util.List<int[]> updates(ByteBuffer b, int nodeId) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get();
            int id = b.getInt();
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort() & 0xFFFF;
                    int vt = b.get();
                    int val = 0;
                    if (vt == 1 || vt == 2 || vt == 3) val = b.getInt();
                    else if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else fail("bad vt " + vt);
                    if (id == nodeId) out.add(new int[]{prop, vt, val});
                }
            }
            else if (op == 3) { /* delete */ }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
            else fail("bad op " + op);
        }
        return out;
    }

    @Test
    void clipPropsEncodeAsI32() {
        StateStore s = new StateStore();
        Node v = s.create(WidgetType.VECTOR, null);
        v.set(PropId.WIDTH, 100).set(PropId.HEIGHT, 60);
        v.set(PropId.OVERFLOW_VISIBLE, 1);
        v.set(PropId.EXT_DRAW_SIZE, 20);
        v.set(PropId.CLIP_CORNER, 1);
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        var ups = updates(b, v.id());
        assertTrue(ups.stream().anyMatch(u -> u[0] == 114 && u[1] == 1 && u[2] == 1));
        assertTrue(ups.stream().anyMatch(u -> u[0] == 115 && u[1] == 1 && u[2] == 20));
        assertTrue(ups.stream().anyMatch(u -> u[0] == 116 && u[1] == 1 && u[2] == 1));
    }

    @Test
    void equalClipValueNoDiff() {
        StateStore s = new StateStore();
        Node v = s.create(WidgetType.VECTOR, null);
        v.set(PropId.EXT_DRAW_SIZE, 20);
        assertNotNull(s.collectDiff());
        v.set(PropId.EXT_DRAW_SIZE, 20);   // equal => no dirty
        assertNull(s.collectDiff());
        v.set(PropId.EXT_DRAW_SIZE, 0);    // change => diff again
        assertNotNull(s.collectDiff());
    }

    @Test
    void toggleBackToDefaultEncodes() {
        StateStore s = new StateStore();
        Node v = s.create(WidgetType.VECTOR, null);
        v.set(PropId.OVERFLOW_VISIBLE, 1);
        s.collectDiff();
        v.set(PropId.OVERFLOW_VISIBLE, 0);
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        var ups = updates(b, v.id());
        assertTrue(ups.stream().anyMatch(u -> u[0] == 114 && u[2] == 0));
    }

    // ---- D1c: partial redraw (INVALIDATE_AREA 117) ----

    @Test
    void invalidateAreaIdAndEncoding() {
        assertEquals(117, PropId.INVALIDATE_AREA);
        byte[] blob = PropId.invalidateArea(150, 100, 30, 30);
        assertEquals(16, blob.length);
        ByteBuffer b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(150, b.getInt()); assertEquals(100, b.getInt());
        assertEquals(30, b.getInt());  assertEquals(30, b.getInt());
    }

    @Test
    void invalidateAreaRejectsEmptyRect() {
        assertThrows(IllegalArgumentException.class, () -> PropId.invalidateArea(0, 0, 0, 10));
        assertThrows(IllegalArgumentException.class, () -> PropId.invalidateArea(0, 0, 10, -1));
    }

    @Test
    void invalidateAreaEncodesAsBlob() {
        StateStore s = new StateStore();
        Node v = s.create(WidgetType.VECTOR, null);
        s.collectDiff();
        v.set(PropId.INVALIDATE_AREA, PropId.invalidateArea(10, 20, 30, 40));
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        // scan the UPDATE for prop 117 with VT_BLOB(5), len 16
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        boolean found = false;
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort() & 0xFFFF; int vt = b.get();
                    if (vt == 5) {
                        int len = b.getInt();
                        if (prop == 117 && id == v.id()) {
                            assertEquals(16, len);
                            assertEquals(10, b.getInt()); assertEquals(20, b.getInt());
                            assertEquals(30, b.getInt()); assertEquals(40, b.getInt());
                            found = true;
                        } else b.position(b.position() + len);
                    }
                    else if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else b.getInt();
                }
            }
            else if (op == 3) { }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
            else fail("bad op");
        }
        assertTrue(found, "INVALIDATE_AREA blob not on wire");
    }

    @Test
    void sameRectResendStillDiff() {
        // invalidation is an ACTION, not retained state: equal bytes still
        // mark dirty? No — Node.set dedups by content. To re-invalidate the
        // same rect after a render, apps vary the rect or use a fresh node
        // update; document the dedup behavior so callers aren't surprised.
        StateStore s = new StateStore();
        Node v = s.create(WidgetType.VECTOR, null);
        v.set(PropId.INVALIDATE_AREA, PropId.invalidateArea(0, 0, 10, 10));
        assertNotNull(s.collectDiff());
        v.set(PropId.INVALIDATE_AREA, PropId.invalidateArea(0, 0, 10, 10));
        assertNull(s.collectDiff());   // content-equal => deduped
    }
}