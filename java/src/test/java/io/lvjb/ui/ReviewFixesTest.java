package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import io.lvjb.runtime.WidgetType;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review (4).zip fixes — regression contracts:
 * - REORDER emission order: ascending TARGET index per parent (the old
 *   creation-id order broke permutations where a node moves DOWN).
 * - Node.command: dirtyProps only, never persistent props; repeat fires.
 * - beginExit: defers ONLY when the policy animates OPA/HEIGHT; exiting
 *   nodes are non-clickable; other-prop policies hard-delete immediately.
 * - installHandlers: internal SIZE_CHANGED bit survives reconcile updates.
 * - El.ref / El.command: first-class declarative escapes.
 */
class ReviewFixesTest {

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

    /** Replay REORDER ops with lv_obj_move_to_index semantics (remove+insert,
     *  index >= count clamps to end) — the C-side truth. */
    private static void replay(List<Integer> model, List<int[]> ops) {
        for (int[] o : ops) {
            assertEquals(5, o[0]);
            model.remove(Integer.valueOf(o[1]));
            int idx = Math.min(o[2], model.size());
            model.add(idx, o[1]);
        }
    }

    // --- 1. REORDER emission order -----------------------------------------

    @Test
    void rotateLeftReplaysCorrectly() {
        // [a,b,c] -> [b,c,a]: a moves DOWN. Creation-id order emitted a->2
        // first (clamped to 1 on the C side) — final order was wrong.
        State<List<String>> order = State.of(List.of("a", "b", "c"));
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> list(order.get()));
        host.frame();
        int a = host.node("a").id(), b = host.node("b").id(), c = host.node("c").id();
        order.set(List.of("b", "c", "a"));
        List<int[]> ops = ops(host.frame());
        List<Integer> model = new ArrayList<>(List.of(a, b, c));
        replay(model, ops);
        assertEquals(List.of(b, c, a), model, "rotate-left must replay to target");
    }

    @Test
    void allPermutationsOfFourReplayCorrectly() {
        permute(new int[]{1, 2, 3, 4}, 0, perm -> {
            List<String> keys = new ArrayList<>();
            for (int v : perm) keys.add("k" + v);
            State<List<String>> order = State.of(List.of("k1", "k2", "k3", "k4"));
            StateStore store = new StateStore();
            Host host = new Host(store, new EventDispatcher(), () -> list(order.get()));
            host.frame();
            List<Integer> ids = new ArrayList<>();
            for (int v = 1; v <= 4; v++) ids.add(host.node("k" + v).id());
            order.set(keys);
            ByteBuffer batch = host.frame();
            List<Integer> model = new ArrayList<>(ids);
            if (batch != null) replay(model, ops(batch));
            List<Integer> target = new ArrayList<>();
            for (int v : perm) target.add(ids.get(v - 1));
            assertEquals(target, model, "perm " + keys);
        });
    }

    private static void permute(int[] arr, int k, java.util.function.Consumer<int[]> fn) {
        if (k == arr.length) { fn.accept(arr.clone()); return; }
        for (int i = k; i < arr.length; i++) {
            int t = arr[k]; arr[k] = arr[i]; arr[i] = t;
            permute(arr, k + 1, fn);
            t = arr[k]; arr[k] = arr[i]; arr[i] = t;
        }
    }

    // --- 2. Node.command semantics ------------------------------------------

    @Test
    void commandNeverEntersPersistentProps() {
        StateStore store = new StateStore();
        Node n = store.create(WidgetType.CALENDAR, null);
        store.collectDiff();
        n.command(PropId.CAL_PICK, 1);
        assertNull(n.get(PropId.CAL_PICK), "command must not pollute props");
        List<int[]> ops = ops(store.collectDiff());
        assertEquals(1, ops.size());
        assertEquals(PropId.CAL_PICK, ops.get(0)[2]);
        // repeat identical trigger fires again (always-dirty)
        n.command(PropId.CAL_PICK, 1);
        assertEquals(1, ops(store.collectDiff()).size());
        assertNull(n.get(PropId.CAL_PICK));
    }

    @Test
    void blobCommandClonesAndStaysOutOfProps() {
        StateStore store = new StateStore();
        Node n = store.create(WidgetType.OBJ, null);
        store.collectDiff();
        byte[] blob = PropId.scrollIntoView(n.id(), true, false);
        n.command(PropId.SCROLL_TO, blob);
        blob[0] = 99;                       // caller mutation must not leak
        List<int[]> ops = ops(store.collectDiff());
        assertEquals(1, ops.size());
        assertEquals(PropId.SCROLL_TO, ops.get(0)[2]);
        assertNull(n.get(PropId.SCROLL_TO));
    }

    // --- 3. beginExit gating -------------------------------------------------

    private static EventRecord animRecord(int nodeId, int code, int prop) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_ANIM).putShort((short) code)
         .putInt(nodeId).putInt(1).putInt(prop).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static final class ExitApp {
        final State<Boolean> show = State.of(true);
        final StateStore store = new StateStore();
        final Host host;
        ExitApp(byte[] policy) {
            host = new Host(store, new EventDispatcher(), () -> {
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

    @Test
    void nonExitPropPolicyDeletesImmediately() {
        // policy on X only: READY for OPA/HEIGHT never comes — the old
        // hasDuration() gate pinned the node forever.
        ExitApp app = new ExitApp(Transition.of(PropId.X, 300, Transition.Curve.LINEAR));
        app.host.frame();
        int id = app.host.node("item").id();
        app.show.set(false);
        List<int[]> ops = ops(app.host.frame());
        boolean deleted = false;
        for (int[] o : ops) if (o[0] == 3 && o[1] == id) deleted = true;
        assertTrue(deleted, "X-only policy must not defer the DELETE");
        assertNull(app.store.get(id));
    }

    @Test
    void exitingNodeIsNonClickable() {
        ExitApp app = new ExitApp(Transition.of(PropId.OPA, 300, Transition.Curve.EASE_OUT));
        app.host.frame();
        int id = app.host.node("item").id();
        app.show.set(false);
        List<int[]> ops = ops(app.host.frame());
        boolean clickableOff = false;
        for (int[] o : ops)
            if (o[0] == 2 && o[1] == id && o[2] == PropId.CLICKABLE && o[4] == 0)
                clickableOff = true;
        assertTrue(clickableOff, "exiting node must not eat input");
        // and the lifecycle still releases it
        ByteBuffer b = app.host.frame(new EventRecord[]{
                animRecord(id, EventRecord.ANIM_READY, PropId.OPA)});
        boolean deleted = false;
        for (int[] o : ops(b)) if (o[0] == 3 && o[1] == id) deleted = true;
        assertTrue(deleted);
    }

    // --- 4. internal event bits survive reconcile ----------------------------

    @Test
    void canvasSizeBitSurvivesHandlerUpdate() {
        State<Integer> tick = State.of(0);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            tick.get();
            // flex-sized canvas: no explicit w/h -> internal SIZE_CHANGED
            return El.box().children(El.canvas().dynamicLayer((g, size) -> { }).element()
                    .key("cv").onClicked(() -> { }));
        });
        host.frame();
        Node cv = host.node("cv");
        assertTrue((cv.eventMask() & EventMask.SIZE_CHANGED) != 0, "mount enables size bit");
        tick.set(1);                        // reconcile update with same handlers
        host.frame();
        assertTrue((cv.eventMask() & EventMask.SIZE_CHANGED) != 0,
                "installHandlers must not drop the internal SIZE_CHANGED bit");
    }

    // --- 5. El.ref + El.command ----------------------------------------------

    @Test
    void refDeliversNodeOnMountAndNullOnUnmount() {
        AtomicReference<Node> ref = new AtomicReference<>();
        State<Boolean> show = State.of(true);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            El box = El.box();
            if (show.get())
                box = box.children(El.label().key("l").ref(ref::set).text("x"));
            return box;
        });
        host.frame();
        assertNotNull(ref.get());
        assertSame(host.node("l"), ref.get());
        show.set(false);
        host.frame();
        assertNull(ref.get(), "unmount must null the ref");
    }

    @Test
    void declaredCommandFiresAfterPropsEveryRender() {
        State<Integer> v = State.of(1);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().children(El.of(WidgetType.CALENDAR.wire).key("c")
                        .prop(PropId.CAL_SHOWN, v.get())
                        .command(PropId.CAL_PICK, 1)));
        // mount: CREATE carries all props AND first-frame commands (review
        // P1 fix: the create pass no longer swallows dirtyProps commands).
        List<int[]> ops1 = ops(host.frame());
        int mountPick = -1, mountShown = -1;
        for (int i = 0; i < ops1.size(); i++) {
            if (ops1.get(i)[0] == 2 && ops1.get(i)[2] == PropId.CAL_PICK) mountPick = i;
            if (ops1.get(i)[0] == 2 && ops1.get(i)[2] == PropId.CAL_SHOWN) mountShown = i;
        }
        assertTrue(mountPick >= 0, "first-frame command must NOT be swallowed");
        assertTrue(mountShown >= 0 && mountShown < mountPick,
                "mount: props before commands");
        v.set(2);
        List<int[]> ops2 = ops(host.frame());
        int pickIdx = -1, shownIdx = -1;
        for (int i = 0; i < ops2.size(); i++) {
            if (ops2.get(i)[0] == 2 && ops2.get(i)[2] == PropId.CAL_PICK) pickIdx = i;
            if (ops2.get(i)[0] == 2 && ops2.get(i)[2] == PropId.CAL_SHOWN) shownIdx = i;
        }
        assertTrue(pickIdx >= 0, "declared command must fire on update");
        assertTrue(shownIdx >= 0 && shownIdx < pickIdx, "props before commands");
        // command never became persistent state
        assertNull(host.node("c").get(PropId.CAL_PICK));
    }

    @Test
    void twoCanvasesSharingStateMustNotRedrawForever() {
        // Review round 3: pendingNotify was a single boolean cleared only
        // when NO other scope dependent remained — two canvases sharing a
        // draw-phase State each saw "someone else still pending" and the
        // flag never cleared: every frame redrew both canvases forever.
        // The canvases live INSIDE a draw scope (the real U1c shape: a
        // parent canvas's draw lambda reads tick and draws child geometry;
        // here the two child canvases' draw lambdas read the same cell).
        State<Integer> tick = State.of(0);
        int[] draws = {0, 0};
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> El.box().children(
                El.canvas().dynamicLayer((g, sz) -> { tick.get(); draws[0]++; })
                        .element().key("c1").width(40).height(40),
                El.canvas().dynamicLayer((g, sz) -> { tick.get(); draws[1]++; })
                        .element().key("c2").width(40).height(40)));
        host.frame();                     // mount: draws = [1, 1]
        tick.set(1);
        host.frame();                     // legit redraw: draws = [2, 2]
        assertEquals(2, draws[0]);
        assertEquals(2, draws[1]);
        // state unchanged: the next frame must not redraw either canvas
        host.frame();
        assertEquals(2, draws[0], "unchanged state must not keep redrawing c1");
        assertEquals(2, draws[1], "unchanged state must not keep redrawing c2");
    }
}