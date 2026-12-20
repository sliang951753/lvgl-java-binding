package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U1d exit-animation deferral: removing an element whose TRANSITION policy
 * has a non-zero duration must NOT emit DELETE immediately. The Host
 * declares exit targets (OPA=0, HEIGHT=0 — plain state, C converges per
 * policy) and hard-deletes only when the ANIM_READY / ANIM_CANCEL lifecycle
 * record arrives. Pure Java: no native library needed.
 */
class ExitTransitionTest {

    // --- helpers ----------------------------------------------------------

    private static EventRecord animRecord(int nodeId, int code, int prop) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_ANIM).putShort((short) code)
         .putInt(nodeId).putInt(1).putInt(prop).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    /** Minimal wire op parser (mirrors UiContractTest): [op, id, ...]. */
    private static List<int[]> ops(ByteBuffer b) {
        List<int[]> out = new ArrayList<>();
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get();
            int id = b.getInt();
            if (op == 1) { out.add(new int[]{op, id, b.getInt(), b.getShort(), b.getInt()}); }
            else if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort(); int vt = b.get();
                    int val = 0;
                    if (vt == 1 || vt == 2 || vt == 3) val = b.getInt();
                    else if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else fail("bad vt " + vt);
                    out.add(new int[]{op, id, prop, vt, val});
                }
            }
            else if (op == 3) { out.add(new int[]{op, id}); }
            else if (op == 4) { out.add(new int[]{op, id, b.getInt(), b.getShort()}); }
            else if (op == 5) { out.add(new int[]{op, id, b.getShort()}); }
            else fail("bad op " + op);
        }
        return out;
    }

    private static boolean hasOp(List<int[]> ops, int op, int id) {
        for (int[] o : ops) if (o[0] == op && o[1] == id) return true;
        return false;
    }

    private static boolean hasUpdate(List<int[]> ops, int id, int prop, int val) {
        for (int[] o : ops)
            if (o[0] == 2 && o[1] == id && o[2] == prop && o[4] == val) return true;
        return false;
    }

    private static byte[] opaPolicy(int durMs) {
        return Transition.of(PropId.OPA, durMs, Transition.Curve.EASE_OUT);
    }

    /** Host showing one keyed child while show=true. */
    private static final class App {
        final State<Boolean> show = State.of(true);
        final StateStore store = new StateStore();
        final EventDispatcher disp = new EventDispatcher();
        final Host host;
        App(byte[] policy) {
            host = new Host(store, disp, () -> {
                El box = El.box();
                if (show.get()) {
                    El child = El.box().key("item").width(100).height(40);
                    if (policy != null) child = child.transition(policy);
                    box = box.children(child);
                }
                return box;
            });
        }
    }

    // --- 1. removal defers DELETE, declares exit targets -------------------

    @Test
    void removalWithPolicyDefersDeleteAndDeclaresTargets() {
        App app = new App(opaPolicy(300));
        assertNotNull(app.host.frame());                    // mount
        Node child = app.host.node("item");
        assertNotNull(child);
        int id = child.id();

        app.show.set(false);
        ByteBuffer b = app.host.frame();
        assertNotNull(b, "exit must emit the target UPDATEs");
        List<int[]> ops = ops(b);
        assertFalse(hasOp(ops, 3, id), "DELETE must be deferred while exiting");
        assertTrue(hasUpdate(ops, id, PropId.OPA, 0), "exit fade target");
        assertTrue(hasUpdate(ops, id, PropId.HEIGHT, 0), "exit shrink target");
        // node still alive in the store; key escape hatch no longer finds it
        assertNotNull(app.store.get(id));
        assertNull(app.host.node("item"), "exiting entry is out of the El tree");
        assertEquals(1, app.store.nodeCount() - 1, "root + exiting child only");
    }

    // --- 2. ANIM_READY triggers the deferred DELETE ------------------------

    @Test
    void animReadyHardDeletesAtFrameBoundary() {
        App app = new App(opaPolicy(300));
        app.host.frame();
        int id = app.host.node("item").id();
        app.show.set(false);
        app.host.frame();                                   // targets sent

        // mid-flight: no records -> still no DELETE
        assertNull(app.host.frame(), "idle frame emits nothing");
        assertNotNull(app.store.get(id));

        // C reports convergence (payload0 = PropId.OPA)
        ByteBuffer b = app.host.frame(new EventRecord[]{
                animRecord(id, EventRecord.ANIM_READY, PropId.OPA)});
        assertNotNull(b);
        assertTrue(hasOp(ops(b), 3, id), "READY must release the deferred DELETE");
        assertNull(app.store.get(id));
        // subsequent frames stay quiet (no double delete, no leak)
        assertNull(app.host.frame());
        assertEquals(1, app.store.nodeCount());
    }

    // --- 3. ANIM_CANCEL also releases (policy removed / retarget) ----------

    @Test
    void animCancelAlsoReleasesTheExit() {
        App app = new App(opaPolicy(300));
        app.host.frame();
        int id = app.host.node("item").id();
        app.show.set(false);
        app.host.frame();

        ByteBuffer b = app.host.frame(new EventRecord[]{
                animRecord(id, EventRecord.ANIM_CANCEL, PropId.OPA)});
        assertNotNull(b);
        assertTrue(hasOp(ops(b), 3, id), "CANCEL must not pin the node forever");
        assertNull(app.store.get(id));
    }

    // --- 4. no policy (or zero duration) => immediate DELETE, unchanged ----

    @Test
    void withoutPolicyDeleteIsImmediate() {
        App app = new App(null);                            // no TRANSITION
        app.host.frame();
        int id = app.host.node("item").id();
        app.show.set(false);
        ByteBuffer b = app.host.frame();
        assertNotNull(b);
        assertTrue(hasOp(ops(b), 3, id), "plain removal keeps U1a semantics");
        assertNull(app.store.get(id));

        App zero = new App(opaPolicy(0));                   // duration 0 = snap
        zero.host.frame();
        int zid = zero.host.node("item").id();
        zero.show.set(false);
        ByteBuffer zb = zero.host.frame();
        assertNotNull(zb);
        assertTrue(hasOp(ops(zb), 3, zid), "zero-duration policy must not defer");
        assertNull(zero.store.get(zid));
    }

    // --- 5. re-add while exiting mounts a FRESH node (no resurrection) -----

    @Test
    void reAddWhileExitingMountsFreshNode() {
        App app = new App(opaPolicy(300));
        app.host.frame();
        int oldId = app.host.node("item").id();
        app.show.set(false);
        app.host.frame();                                   // old exits

        app.show.set(true);
        ByteBuffer b = app.host.frame();
        assertNotNull(b);
        Node fresh = app.host.node("item");
        assertNotNull(fresh);
        assertNotEquals(oldId, fresh.id(), "re-add must mount a NEW node");
        assertTrue(hasOp(ops(b), 1, fresh.id()));
        // old node still exiting; its READY later deletes ONLY the old id
        assertNotNull(app.store.get(oldId));
        ByteBuffer b2 = app.host.frame(new EventRecord[]{
                animRecord(oldId, EventRecord.ANIM_READY, PropId.OPA)});
        assertNotNull(b2);
        List<int[]> ops2 = ops(b2);
        assertTrue(hasOp(ops2, 3, oldId));
        assertFalse(hasOp(ops2, 3, fresh.id()), "fresh sibling must survive");
        assertNotNull(app.store.get(fresh.id()));
    }
}
