package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: U1d exit-animation deferral over REAL JNI.
 *
 * Removing a keyed child whose TRANSITION policy has duration > 0 must:
 * 1. NOT delete the C object immediately — exit targets (OPA=0, HEIGHT=0)
 *    are plain state; C converges per policy (A1' machinery).
 * 2. Mid-flight the object is still alive and partially opaque.
 * 3. The ANIM_READY lifecycle record (existing ring, mask-gated) releases
 *    the deferred DELETE at the next frame boundary.
 * 4. Re-adding the key while the old node exits mounts a FRESH node.
 */
public final class ExitTransitionExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "U1d exit");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<Boolean> show = State.of(true);
        byte[] policy = Transition.of(
                new Transition.Entry(PropId.OPA, Transition.Curve.EASE_OUT, 250, 0),
                new Transition.Entry(PropId.HEIGHT, Transition.Curve.EASE_IN, 250, 0));

        Host host = new Host(store, dispatcher, () -> {
            El root = El.box().width(320).height(240);
            if (show.get()) {
                root = root.children(El.box().key("card")
                        .width(200).height(80).bgColor(0xFF3060C0)
                        .transition(policy));
            }
            return root;
        });

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(32 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        pumpFor(host, eventBuf, 5);

        Node card = host.node("card");
        if (card == null) throw new AssertionError("card must mount");
        int id = card.id();

        // 1) remove: DELETE deferred, exit targets on the wire
        show.set(false);
        ByteBuffer exitBatch = host.frame(null);
        if (exitBatch == null) throw new AssertionError("exit targets must be sent");
        byte[] wire = RuntimePump.wireBytes(exitBatch);
        if (containsDelete(wire, id))
            throw new AssertionError("DELETE must be deferred while exiting");
        submit(exitBatch);
        if (store.get(id) == null) throw new AssertionError("store must keep the exiting node");

        // 2) mid-flight: the exiting Node is still in the store (DELETE
        //    deferred) and no READY has arrived yet. Java owns TARGETS only
        //    — the rendered value converges in C (state-driven red line:
        //    no prop read-back upcall exists, by design).
        //    pollEvents blocks up to 16ms + 10ms sleep => ~26-32ms/tick;
        //    2 ticks stays safely mid-flight (~60ms into 250ms) on Windows/Linux.
        pumpFor(host, eventBuf, 2);
        if (store.get(id) == null)
            throw new AssertionError("mid-flight: node must stay alive until READY");
        if (host.node("card") != null)
            throw new AssertionError("exiting entry must be out of the El tree");

        // 3) re-add while exiting: fresh node, old one still converging
        show.set(true);
        submit(host.frame(null));
        Node fresh = host.node("card");
        if (fresh == null || fresh.id() == id)
            throw new AssertionError("re-add must mount a NEW node");
        int freshId = fresh.id();

        // 4) run to completion: READY releases the old DELETE only
        pumpFor(host, eventBuf, 45);                    // > 250ms + margin
        if (store.get(id) != null)
            throw new AssertionError("ANIM_READY must release the deferred DELETE");
        if (store.get(freshId) == null)
            throw new AssertionError("fresh sibling must survive the old exit");

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: ExitTransitionExample (deferred DELETE + mid-flight convergence + READY release + fresh re-add)");
    }

    /** DELETE ops are [op=3][id u32]; scan the batch body (16-byte header). */
    private static boolean containsDelete(byte[] wire, int id) {
        ByteBuffer b = ByteBuffer.wrap(wire).order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get();
            int nid = b.getInt();
            if (op == 3) { if (nid == id) return true; }
            else if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    b.getShort(); int vt = b.get();
                    if (vt == 1 || vt == 2 || vt == 3) b.getInt();
                    else if (vt == 4) b.position(b.position() + b.getShort());
                    else if (vt == 5) b.position(b.position() + b.getInt());
                    else if (vt == 6) { /* VT_UNSET: 0 payload bytes */ }
                    else throw new AssertionError("bad vt " + vt);
                }
            }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
            else throw new AssertionError("bad op " + op);
        }
        return false;
    }

    private static void pumpFor(Host host, ByteBuffer eventBuf, int ticks) throws InterruptedException {
        for (int i = 0; i < ticks; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            submit(host.frame(rs));
            Thread.sleep(10);
        }
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }
}
