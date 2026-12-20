package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U1b: keyed reconcile + Node.reorder + host.node escape hatch
 * (docs/plan-declarative.md §5, §6.3; hard assert: keyed shuffle reuses
 * Node ids and emits correct REORDER byte order).
 */
class KeyedReconcileTest {

    /** op parser: [op, id, ...]; REORDER -> [5, id, index]. */
    private static List<int[]> ops(ByteBuffer b) {
        List<int[]> out = new ArrayList<>();
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get();
            int id = b.getInt();
            if (op == 1) out.add(new int[]{op, id, b.getInt(), b.getShort(), b.getInt()});
            else if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort(); int vt = b.get();
                    int val = 0;
                    if (vt == 1 || vt == 2 || vt == 3) val = b.getInt();
                    else if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else fail("bad vt");
                    out.add(new int[]{op, id, prop, vt, val});
                }
            }
            else if (op == 3) out.add(new int[]{op, id});
            else if (op == 4) out.add(new int[]{op, id, b.getInt(), b.getShort()});
            else if (op == 5) out.add(new int[]{op, id, b.getShort()});
            else fail("bad op " + op);
        }
        return out;
    }

    private static El list(List<String> keys) {
        El[] kids = new El[keys.size()];
        for (int i = 0; i < kids.length; i++)
            kids[i] = El.label().key(keys.get(i)).text(keys.get(i));
        return El.box().children(kids);
    }

    @Test
    void shuffleReusesNodeIdsAndEmitsReorder() {
        State<List<String>> order = State.of(List.of("a", "b", "c"));
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> list(order.get()));
        host.frame();
        Node a = host.node("a"), b = host.node("b"), c = host.node("c");
        assertNotNull(a); assertNotNull(b); assertNotNull(c);

        order.set(List.of("c", "a", "b"));
        ByteBuffer batch = host.frame();
        assertNotNull(batch);
        // same Node objects, same ids — NO create/delete
        assertSame(c, host.node("c"));
        assertSame(a, host.node("a"));
        assertSame(b, host.node("b"));
        List<int[]> ops = ops(batch);
        for (int[] o : ops)
            assertTrue(o[0] == 5, "shuffle must emit only REORDER, got op " + o[0]);
        // final Java tree order matches target
        List<Node> kids = host.rootNode().children();
        assertEquals(c.id(), kids.get(0).id());
        assertEquals(a.id(), kids.get(1).id());
        assertEquals(b.id(), kids.get(2).id());
        // wire: minimal sequence c->0, a->1, b->2 (snapshot-index policy;
        // replaying it on the old order must yield the target order)
        assertEquals(3, ops.size());
        List<Integer> model = new ArrayList<>(List.of(a.id(), b.id(), c.id()));
        for (int[] o : ops) {
            assertEquals(5, o[0]);
            model.remove(Integer.valueOf(o[1]));
            model.add(o[2], o[1]);
        }
        assertEquals(List.of(c.id(), a.id(), b.id()), model);
    }

    @Test
    void reverseEmitsCorrectIndexSequence() {
        State<List<String>> order = State.of(List.of("a", "b", "c"));
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> list(order.get()));
        host.frame();
        int a = host.node("a").id(), b = host.node("b").id(), c = host.node("c").id();

        order.set(List.of("c", "b", "a"));
        List<int[]> ops = ops(host.frame());
        // replay the REORDER ops on a model list; final order must match
        List<Integer> model = new ArrayList<>(List.of(a, b, c));
        for (int[] o : ops) {
            assertEquals(5, o[0]);
            model.remove(Integer.valueOf(o[1]));
            model.add(o[2], o[1]);
        }
        assertEquals(List.of(c, b, a), model);
    }

    @Test
    void insertAndRemoveByKey() {
        State<List<String>> keys = State.of(List.of("a", "c"));
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> list(keys.get()));
        host.frame();
        Node a = host.node("a"), c = host.node("c");

        keys.set(List.of("a", "b", "c"));       // insert middle
        List<int[]> ops = ops(host.frame());
        assertSame(a, host.node("a"));
        assertSame(c, host.node("c"));
        Node b = host.node("b");
        boolean createdB = false, movedC = false;
        for (int[] o : ops) {
            if (o[0] == 1 && o[1] == b.id()) createdB = true;
            if (o[0] == 5 && o[1] == c.id() && o[2] == 2) movedC = true;
        }
        assertTrue(createdB);
        assertTrue(movedC, "c must reorder to index 2");

        keys.set(List.of("c"));                  // remove a and b
        List<int[]> ops2 = ops(host.frame());
        boolean delA = false, delB = false;
        for (int[] o : ops2) {
            if (o[0] == 3 && o[1] == a.id()) delA = true;
            if (o[0] == 3 && o[1] == b.id()) delB = true;
        }
        assertTrue(delA); assertTrue(delB);
        assertSame(c, host.node("c"));
        assertEquals(2, store.nodeCount());
    }

    @Test
    void sameKeyDifferentTypeRemounts() {
        State<Boolean> asSlider = State.of(false);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().children(asSlider.get()
                        ? El.slider().key("w") : El.button().key("w")));
        host.frame();
        Node old = host.node("w");
        asSlider.set(true);
        host.frame();
        Node fresh = host.node("w");
        assertNotSame(old, fresh);
        assertEquals(2, store.nodeCount());
    }

    @Test
    void stableOrderEmitsNothing() {
        State<Integer> tick = State.of(0);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            tick.get();                          // force re-render each set
            return list(List.of("a", "b", "c"));
        });
        host.frame();
        tick.set(1);
        assertNull(host.frame(), "identical keyed order: zero wire traffic");
    }

    @Test
    void escapeHatchFindsNestedKey() {
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().children(
                        El.box().key("row").children(El.label().key("cell").text("x"))));
        host.frame();
        Node cell = host.node("cell");
        assertNotNull(cell);
        assertEquals("x", cell.get(PropId.TEXT));
        assertNull(host.node("nope"));
    }

    @Test
    void keyedToUnkeyedSwitchRemounts() {
        State<Boolean> keyed = State.of(true);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().children(keyed.get()
                        ? new El[]{ El.label().key("a"), El.label().key("b") }
                        : new El[]{ El.label(), El.label() }));
        host.frame();
        keyed.set(false);
        host.frame();                            // must not throw
        assertEquals(3, store.nodeCount());
        assertNull(host.node("a"));
    }

    @Test
    void nodeReorderByteExact() {
        // runtime-level: Node.reorder emits OP_REORDER with signed index
        StateStore store = new StateStore();
        Node root = store.create(io.lvjb.runtime.WidgetType.OBJ, null);
        Node x = store.create(io.lvjb.runtime.WidgetType.LABEL, root);
        Node y = store.create(io.lvjb.runtime.WidgetType.LABEL, root);
        store.collectDiff();
        y.reorder(0);
        List<int[]> ops = ops(store.collectDiff());
        assertEquals(1, ops.size());
        assertEquals(5, ops.get(0)[0]);
        assertEquals(y.id(), ops.get(0)[1]);
        assertEquals(0, ops.get(0)[2]);
        assertEquals(y.id(), root.children().get(0).id());
        assertEquals(x.id(), root.children().get(1).id());
    }
}