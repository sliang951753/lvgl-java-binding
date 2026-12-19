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
}