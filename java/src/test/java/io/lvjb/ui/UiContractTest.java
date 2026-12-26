package io.lvjb.ui;

import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U1a semantic contracts (docs/plan-declarative.md §5.1) — each review
 * trap gets a hard assert. Pure Java: no native library needed.
 */
class UiContractTest {

    // --- helpers ----------------------------------------------------------

    private static EventRecord valueRecord(int nodeId, int value) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_VALUE).putShort((short) LvEventCode.VALUE_CHANGED)
         .putInt(nodeId).putInt(1).putInt(value).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static EventRecord clickRecord(int nodeId) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT).putShort((short) LvEventCode.CLICKED)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    /** Minimal wire op parser: returns [op, nodeId] pairs + UPDATE prop map. */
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

    private static boolean hasUpdate(List<int[]> ops, int nodeId, int prop, int val) {
        for (int[] o : ops)
            if (o[0] == 2 && o[1] == nodeId && o[2] == prop && o[4] == val) return true;
        return false;
    }

    // --- C1: controlled input, sync-before-dispatch ------------------------

    @Test
    void controlledSliderAcceptEmitsNothing() {
        State<Integer> volume = State.of(20);
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        Host host = new Host(store, disp, () ->
                El.slider().minValue(0).maxValue(100)
                        .value(volume.get())
                        .onValueChanged(volume::set));
        ByteBuffer init = host.frame();
        assertNotNull(init);
        int sliderId = host.rootNode().id();

        // user drags 20 -> 75 in C; callback accepts
        ByteBuffer after = host.frame(new EventRecord[]{ valueRecord(sliderId, 75) });
        assertNull(after, "accepting the reported value must emit ZERO wire traffic");
        assertEquals(75, (int) volume.get());
        // render may run once (the callback's set marks scope dirt before
        // the value converges) — the CONTRACT is zero wire traffic and a
        // reused node; equal-value props diff away inside reconcile.
        assertTrue(host.renderCount() <= 2);
        assertEquals(sliderId, host.rootNode().id());
    }

    @Test
    void controlledSliderClampEmitsCorrectingUpdate() {
        State<Integer> volume = State.of(20);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.slider().minValue(0).maxValue(100)
                        .value(volume.get())
                        .onValueChanged(v -> volume.set(Math.min(v, 50))));
        host.frame();
        int sliderId = host.rootNode().id();

        ByteBuffer after = host.frame(new EventRecord[]{ valueRecord(sliderId, 75) });
        assertNotNull(after, "clamped value must correct C");
        List<int[]> ops = ops(after);
        assertEquals(1, ops.size(), "exactly one UPDATE prop");
        assertTrue(hasUpdate(ops, sliderId, PropId.VALUE, 50));
        assertEquals(50, (int) volume.get());
    }

    // --- C2: prop removal defaults ------------------------------------------

    @Test
    void vanishedZeroValuedPropsResetToDefaults() {
        State<Boolean> err = State.of(true);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().width(100).height(50)
                        .applyIf(err.get(), e -> e.disabled(true).borderWidth(2).radius(8)));
        host.frame();
        int boxId = host.rootNode().id();

        err.set(false);
        ByteBuffer b = host.frame();
        assertNotNull(b);
        List<int[]> ops = ops(b);
        assertTrue(hasUpdate(ops, boxId, PropId.DISABLED, 0));
        assertTrue(hasUpdate(ops, boxId, PropId.BORDER_WIDTH, 0));
        assertTrue(hasUpdate(ops, boxId, PropId.RADIUS, 0));
        assertEquals(3, ops.size(), "no extra ops");
    }

    @Test
    void vanishedThemeStyleEmitsUnset() {
        State<Boolean> hot = State.of(true);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().applyIf(hot.get(), e -> e.bgColor(0xFFFF0000)));
        host.frame();
        hot.set(false);
        ByteBuffer b = host.frame();
        // P1.1: BG_COLOR removal emits LVJB_VT_UNSET so C removes the local
        // style prop and restores theme/shared-style inheritance.
        assertNotNull(b, "theme-inherited style removal emits VT_UNSET");
        assertNull(host.rootNode().get(PropId.BG_COLOR), "local BG_COLOR removed from Node");
    }

    // --- C3: stable proxies, no stale closures -------------------------------

    @Test
    void rebuiltLambdaFiresThroughStableProxy() {
        State<Integer> count = State.of(0);
        List<Integer> seen = new ArrayList<>();
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            int captured = count.get();          // render-phase read
            return El.button().onClicked(() -> seen.add(captured));
        });
        host.frame();
        int btnId = host.rootNode().id();

        host.frame(new EventRecord[]{ clickRecord(btnId) });
        assertEquals(List.of(0), seen);

        count.set(42);                            // re-render, NEW lambda
        host.frame();
        host.frame(new EventRecord[]{ clickRecord(btnId) });
        assertEquals(List.of(0, 42), seen, "proxy must fire the CURRENT lambda");
        assertEquals(btnId, host.rootNode().id(), "node reused, not remounted");
    }

    @Test
    void handlerSetChangeUpdatesMaskOnly() {
        State<Boolean> listen = State.of(true);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            El b = El.button();
            return listen.get() ? b.onClicked(() -> {}) : b;
        });
        ByteBuffer init = host.frame();
        int btnId = host.rootNode().id();
        // CREATE carries the mask
        assertEquals(EventMask.CLICKED, ops(init).get(0)[4]);

        listen.set(false);
        ByteBuffer b = host.frame();
        assertNotNull(b);
        assertTrue(hasUpdate(ops(b), btnId, PropId.EVENT_MASK, 0));

        listen.set(true);
        ByteBuffer b2 = host.frame();
        assertTrue(hasUpdate(ops(b2), btnId, PropId.EVENT_MASK, EventMask.CLICKED));
    }

    // --- C4: derived diamond, push-dirty pull-on-read ------------------------

    @Test
    void diamondEvaluatesOnceAndNeverGlitches() {
        State<Integer> a = State.of(1);
        int[] bEvals = {0}, cEvals = {0}, dEvals = {0};
        State<Integer> b = State.derived(() -> { bEvals[0]++; return a.get() * 2; });
        State<Integer> c = State.derived(() -> { cEvals[0]++; return a.get() + 10; });
        State<Integer> d = State.derived(() -> {
            dEvals[0]++;
            int bv = b.get(), cv = c.get();
            // glitch would be bv/2 - 10 != cv - 10... consistency check:
            assertEquals(bv / 2 + 10, cv, "mixed-generation diamond read");
            return bv + cv;
        });
        assertEquals(13, (int) d.get());        // 2 + 11
        int dBefore = dEvals[0];

        a.set(5);
        a.set(6);
        a.set(7);                                // 3 sets, no reads yet
        assertEquals(dBefore, dEvals[0], "set must NOT eagerly recompute");
        assertEquals(31, (int) d.get());         // 14 + 17
        assertEquals(dBefore + 1, dEvals[0], "exactly one recompute per read burst");
        assertEquals(31, (int) d.get());
        assertEquals(dBefore + 1, dEvals[0], "clean read must not recompute");
    }

    @Test
    void derivedConditionalDependencies() {
        State<Boolean> flag = State.of(true);
        State<Integer> x = State.of(1), y = State.of(100);
        State<Integer> pick = State.derived(() -> flag.get() ? x.get() : y.get());
        assertEquals(1, (int) pick.get());
        flag.set(false);
        assertEquals(100, (int) pick.get());
        x.set(2);                                // no longer a dependency
        assertEquals(100, (int) pick.get());
        y.set(200);
        assertEquals(200, (int) pick.get());
    }

    @Test
    void derivedCycleRejected() {
        @SuppressWarnings("unchecked")
        State<Integer>[] holder = new State[1];
        holder[0] = State.derived(() -> holder[0].get() + 1);
        assertThrows(IllegalStateException.class, () -> holder[0].get());
    }

    // --- frame batching: 3 sets -> 1 apply -----------------------------------

    @Test
    void threeSetsOneFrameOneBatch() {
        State<Integer> n = State.of(0);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.label().text("n=" + n.get()));
        host.frame();
        int labelId = host.rootNode().id();

        n.set(1); n.set(2); n.set(3);
        assertEquals(1, host.renderCount());
        ByteBuffer b = host.frame();
        assertNotNull(b);
        assertEquals(2, host.renderCount(), "one render for the whole burst");
        List<int[]> ops = ops(b);
        assertEquals(1, ops.size(), "one UPDATE for the whole burst");
        assertEquals(2, ops.get(0)[0]);
        assertEquals(labelId, ops.get(0)[1]);
        assertEquals(PropId.TEXT, ops.get(0)[2]);
        // and nothing pending afterwards
        assertNull(host.frame());
    }

    // --- positional reconcile -------------------------------------------------

    @Test
    void positionalTypeMatchReusesNode() {
        State<Boolean> swap = State.of(false);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().children(
                        swap.get() ? El.label().text("B") : El.label().text("A"),
                        El.button()));
        host.frame();
        Node label = host.rootNode().children().get(0);
        Node button = host.rootNode().children().get(1);

        swap.set(true);
        host.frame();
        assertSame(label, host.rootNode().children().get(0), "same type+position: reuse");
        assertSame(button, host.rootNode().children().get(1));
    }

    @Test
    void typeChangeReplacesSubtree() {
        State<Boolean> asSlider = State.of(false);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().children(asSlider.get() ? El.slider() : El.button()));
        host.frame();
        Node old = host.rootNode().children().get(0);

        asSlider.set(true);
        ByteBuffer b = host.frame();
        Node fresh = host.rootNode().children().get(0);
        assertNotSame(old, fresh);
        List<int[]> ops = ops(b);
        // mount order: CREATE new first, then children-first DELETE of old
        boolean created = false, deleted = false;
        for (int[] o : ops) {
            if (o[0] == 1 && o[1] == fresh.id()) created = true;
            if (o[0] == 3 && o[1] == old.id()) deleted = true;
        }
        assertTrue(created, "replacement CREATE present");
        assertTrue(deleted, "old subtree DELETE present");
        assertEquals(2, store.nodeCount());
    }

    @Test
    void childListGrowsAndShrinks() {
        State<Integer> n = State.of(1);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            El[] kids = new El[n.get()];
            for (int i = 0; i < kids.length; i++) kids[i] = El.label().text("i" + i);
            return El.box().children(kids);
        });
        host.frame();
        assertEquals(2, store.nodeCount());
        n.set(3);
        host.frame();
        assertEquals(4, store.nodeCount());
        n.set(0);
        host.frame();
        assertEquals(1, store.nodeCount());
        assertNull(host.frame());
    }

    // --- key validation (U1b precondition enforced now) ------------------------

    @Test
    void duplicateKeysThrow() {
        assertThrows(IllegalArgumentException.class, () ->
                El.box().children(El.label().key("a"), El.label().key("a")));
    }

    @Test
    void mixedKeysThrow() {
        assertThrows(IllegalArgumentException.class, () ->
                El.box().children(El.label().key("a"), El.label()));
    }

    // --- onValue: two-payload subscription (PRESSING pointer, SIZE w/h) --------

    @Test
    void onValueForwardsBothPayloadsThroughStableProxy() {
        StateStore store = new StateStore();
        int[] got = new int[2];
        int[] hits = new int[1];
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().onValue(EventMask.PRESSING, (x, y) -> {
                    got[0] = x; got[1] = y; hits[0]++;
                }));
        host.frame();
        int id = host.rootNode().id();
        // handler lambda is re-created every render; the proxy must stay stable
        host.frame(new EventRecord[]{ pointRecord(id, 11, 22) });
        host.frame(new EventRecord[]{ pointRecord(id, 33, 44) });
        assertEquals(2, hits[0]);
        assertEquals(33, got[0]);
        assertEquals(44, got[1]);
        // multi-bit masks rejected
        assertThrows(IllegalArgumentException.class, () ->
                El.box().onValue(EventMask.PRESSING | EventMask.CLICKED, (x, y) -> {}));
    }

    private static EventRecord pointRecord(int nodeId, int x, int y) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT).putShort((short) LvEventCode.PRESSING)
         .putInt(nodeId).putInt(1).putInt(x).putInt(y).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    // --- wire compatibility: Host output parses as a valid v1 batch ------------

    @Test
    void hostBatchIsValidWire() {
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().width(200).children(El.label().text("你好")));
        ByteBuffer b = host.frame();
        assertEquals(io.lvjb.runtime.BatchWriter.MAGIC, b.getInt(0));
        assertEquals(1, b.getShort(4));
        byte[] bytes = RuntimePump.wireBytes(b);
        assertTrue(bytes.length > 16);
    }
}