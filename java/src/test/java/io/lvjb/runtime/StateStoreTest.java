package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

/** State tree + diff collection semantics. */
class StateStoreTest {

    /** Minimal batch op parser for assertions (independent of BatchWriter). */
    private static java.util.List<int[]> ops(ByteBuffer b) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get();
            int id = b.getInt();
            if (op == 1) { out.add(new int[]{op, id, b.getInt(), b.getShort(), b.getInt()}); }
            else if (op == 2) {
                int n = b.getShort();
                out.add(new int[]{op, id, n});
                for (int i = 0; i < n; i++) {
                    b.getShort(); int vt = b.get();
                    if (vt == 1 || vt == 2 || vt == 3) b.getInt();
                    else if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else fail("bad vt " + vt);
                }
            }
            else if (op == 3) { out.add(new int[]{op, id}); }
            else if (op == 4) { out.add(new int[]{op, id, b.getInt(), b.getShort()}); }
            else if (op == 5) { out.add(new int[]{op, id, b.getShort()}); }
            else fail("bad op " + op);
        }
        return out;
    }

    @Test
    void createParentBeforeChildWithProps() {
        StateStore s = new StateStore();
        Node root = s.create(WidgetType.OBJ, null);
        Node label = s.create(WidgetType.LABEL, root);
        label.set(PropId.TEXT, "hi");
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        var ops = ops(b);
        // CREATE root, CREATE label, UPDATE label(text)
        assertEquals(3, ops.size());
        assertEquals(1, ops.get(0)[0]); assertEquals(root.id(), ops.get(0)[1]); assertEquals(0, ops.get(0)[2]);
        assertEquals(1, ops.get(1)[0]); assertEquals(label.id(), ops.get(1)[1]); assertEquals(root.id(), ops.get(1)[2]);
        assertEquals(2, ops.get(2)[0]); assertEquals(label.id(), ops.get(2)[1]);
    }

    @Test
    void noChangesNoBatch() {
        StateStore s = new StateStore();
        s.create(WidgetType.OBJ, null);
        assertNotNull(s.collectDiff());
        assertNull(s.collectDiff());
        assertFalse(s.hasPendingChanges());
    }

    @Test
    void equalValueDoesNotDirty() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.SLIDER, null);
        n.set(PropId.VALUE, 40);
        s.collectDiff();
        n.set(PropId.VALUE, 40); // same value: echo suppression aid
        assertNull(s.collectDiff());
        n.set(PropId.VALUE, 41);
        assertNotNull(s.collectDiff());
    }

    @Test
    void deleteSubtreeChildrenFirst() {
        StateStore s = new StateStore();
        Node root = s.create(WidgetType.OBJ, null);
        Node child = s.create(WidgetType.BUTTON, root);
        Node grand = s.create(WidgetType.LABEL, child);
        s.collectDiff();
        s.delete(root);
        var ops = ops(s.collectDiff());
        assertEquals(3, ops.size());
        assertEquals(3, ops.get(0)[0]); assertEquals(grand.id(), ops.get(0)[1]);
        assertEquals(3, ops.get(1)[0]); assertEquals(child.id(), ops.get(1)[1]);
        assertEquals(3, ops.get(2)[0]); assertEquals(root.id(), ops.get(2)[1]);
        assertEquals(0, s.nodeCount());
    }

    @Test
    void reparentEmitsStructuralOp() {
        StateStore s = new StateStore();
        Node a = s.create(WidgetType.OBJ, null);
        Node b = s.create(WidgetType.OBJ, null);
        Node x = s.create(WidgetType.LABEL, a);
        s.collectDiff();
        x.reparent(b, 0);
        assertEquals(b, x.parent());
        assertTrue(a.children().isEmpty());
        var ops = ops(s.collectDiff());
        assertEquals(1, ops.size());
        assertEquals(4, ops.get(0)[0]); assertEquals(x.id(), ops.get(0)[1]);
        assertEquals(b.id(), ops.get(0)[2]); assertEquals(0, ops.get(0)[3]);
    }

    @Test
    void cycleRejected() {
        StateStore s = new StateStore();
        Node a = s.create(WidgetType.OBJ, null);
        Node b = s.create(WidgetType.OBJ, a);
        assertThrows(IllegalArgumentException.class, () -> a.reparent(b, -1));
        assertThrows(IllegalArgumentException.class, () -> a.reparent(a, -1));
    }

    @Test
    void deletedNodeRejectsMutation() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        s.delete(n);
        assertThrows(IllegalStateException.class, () -> n.set(PropId.X, 1));
    }

    @Test
    void eventMaskIsDeclarative() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.BUTTON, null);
        n.enableEvents(EventMask.CLICKED);
        var ops = ops(s.collectDiff());
        assertEquals(EventMask.CLICKED, ops.get(0)[4]);
    }

    @Test
    void equalBlobContentDoesNotDirty() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.VECTOR, null);
        n.set(PropId.DISPLAY_LIST, new byte[]{1, 2, 3});
        s.collectDiff();
        n.set(PropId.DISPLAY_LIST, new byte[]{1, 2, 3}); // same content, new array
        assertNull(s.collectDiff());
        n.set(PropId.DISPLAY_LIST, new byte[]{1, 2, 4});
        assertNotNull(s.collectDiff());
    }

    @Test
    void seqMonotonic() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        ByteBuffer b1 = s.collectDiff();
        assertEquals(1, b1.getInt(8));   // read BEFORE reuse: buffer is shared
        n.set(PropId.X, 5);
        ByteBuffer b2 = s.collectDiff();
        assertEquals(2, b2.getInt(8));
    }

    @Test
    void writerReuseKeepsBatchesIndependent() {
        // collectDiff() now reuses one grow-only BatchWriter; consecutive
        // batches must not leak stale bytes or op counts into each other.
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.LABEL, null);
        n.set(PropId.TEXT, "first batch with some text");
        s.collectDiff();
        n.set(PropId.X, 7);
        ByteBuffer second = s.collectDiff();
        // second batch: exactly one UPDATE(X) op, correct header + length
        assertEquals(1, second.getShort(6));
        assertEquals(2, second.getInt(8));            // seq still monotonic
        assertArrayEquals(expectedUpdateX7(), RuntimePump.wireBytes(second));
        // grow path: big blob forces the shared buffer to grow, then a
        // small batch after it must still be byte-exact (reset clears pos)
        n.set(PropId.DISPLAY_LIST, new byte[70 * 1024]);
        ByteBuffer big = s.collectDiff();
        assertTrue(big.remaining() > 70 * 1024);
        assertEquals(1, big.getShort(6));
        n.set(PropId.X, 9);
        ByteBuffer after = s.collectDiff();
        assertEquals(1, after.getShort(6));
        assertEquals(4, after.getInt(8));
        byte[] tail = RuntimePump.wireBytes(after);
        // header(16) + UPDATE(1+4+2) + prop(2+1+4) = 30 bytes, X=9
        assertEquals(30, tail.length);
        assertEquals(9, tail[26] | tail[27] << 8 | tail[28] << 16 | tail[29] << 24);
    }

    /** Hand-built expected wire for UPDATE(X=7) on node id 1, seq 2. */
    private static byte[] expectedUpdateX7() {
        ByteBuffer e = ByteBuffer.allocate(30).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        e.putInt(BatchWriter.MAGIC).putShort((short) 1).putShort((short) 1)
         .putInt(2).putInt(0);
        e.put((byte) 2).putInt(1).putShort((short) 1);
        e.putShort((short) PropId.X).put((byte) 1).putInt(7);
        return e.array();
    }
}