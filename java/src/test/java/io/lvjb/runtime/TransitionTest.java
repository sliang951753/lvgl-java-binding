package io.lvjb.runtime;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A1': declarative animation — prop id space, blob byte layout, state-driven
 * dedup semantics, and TYPE_ANIM event routing (docs/plan-animation.md).
 */
class TransitionTest {

    @Test
    void propIdsAppendOnly() {
        assertEquals(121, PropId.TRANSITION);
        assertEquals(122, PropId.ANIM_TIMELINE);
        assertEquals(123, PropId.ANIM_PLAY);
        assertEquals(124, PropId.ANIM_SEEK);
        // D4 tail must be untouched
        assertEquals(120, PropId.CANVAS_EXPORT);
        assertEquals(1 << 12, EventMask.ANIM_READY);
        assertEquals(1 << 13, EventMask.ANIM_CANCEL);
        assertEquals(6, EventRecord.TYPE_ANIM);
    }

    // ---- TRANSITION blob layout (mirrors pol1/send_trans in test_bridge.c)

    @Test
    void singlePolicyBytes() {
        byte[] blob = Transition.of(PropId.X, 300, Transition.Curve.EASE_OUT);
        assertEquals(16, blob.length);
        ByteBuffer b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.get());              // ver
        assertEquals(1, b.get());              // count
        assertEquals(0, b.getShort());         // pad
        assertEquals(PropId.X, b.getShort() & 0xFFFF);
        assertEquals(Transition.Curve.EASE_OUT, b.get());
        assertEquals(0, b.get());              // pad
        assertEquals(300, b.getInt());         // dur
        assertEquals(0, b.getInt());           // delay
    }

    @Test
    void multiPolicyAndClear() {
        byte[] multi = Transition.of(
                new Transition.Entry(PropId.X, Transition.Curve.LINEAR, 200, 50),
                new Transition.Entry(PropId.OPA, Transition.Curve.EASE_IN, 400, 0));
        assertEquals(4 + 24, multi.length);
        ByteBuffer b = ByteBuffer.wrap(multi).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(2, b.get(1));
        // entry0: prop@4 curve@6 pad@7 dur@8 delay@12; entry1 starts @16
        b.position(4);
        assertEquals(PropId.X, b.getShort() & 0xFFFF);
        b.get(); b.get();
        assertEquals(200, b.getInt());
        assertEquals(50, b.getInt());
        assertEquals(PropId.OPA, b.getShort() & 0xFFFF);

        byte[] none = Transition.none();
        assertEquals(4, none.length);
        assertEquals(0, none[1]);              // count 0 = clear
    }

    @Test
    void policyValidation() {
        assertThrows(IllegalArgumentException.class,
                () -> Transition.of(PropId.TEXT, 100, 0));      // not animatable
        assertThrows(IllegalArgumentException.class,
                () -> Transition.of(PropId.X, 100, 99));        // bad curve
        assertThrows(IllegalArgumentException.class,
                () -> Transition.of(new Transition.Entry(PropId.X, 0, 100, 0),
                                    new Transition.Entry(PropId.X, 1, 200, 0)));
        Transition.Entry[] nine = new Transition.Entry[9];
        int[] props = {PropId.X, PropId.Y, PropId.WIDTH, PropId.HEIGHT, PropId.OPA,
                       PropId.VALUE, PropId.RADIUS, PropId.PAD_ALL, PropId.BORDER_WIDTH};
        for (int i = 0; i < 9; i++) nine[i] = new Transition.Entry(props[i], 0, 100, 0);
        assertThrows(IllegalArgumentException.class, () -> Transition.of(nine));
    }

    // ---- TIMELINE blob layout (mirrors test_anim_timeline in test_bridge.c)

    @Test
    void timelineBytes() {
        byte[] tl = Transition.timeline()
                .add(0, PropId.X, Transition.Curve.LINEAR, 0, 100, 200)
                .add(100, PropId.Y, Transition.Curve.LINEAR, 0, 50, 100)
                .build();
        assertEquals(52, tl.length);
        ByteBuffer b = ByteBuffer.wrap(tl).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.get());              // ver
        assertEquals(0, b.get());              // flags: no loop
        assertEquals(0, b.getShort());         // repeat
        assertEquals(0, b.getInt());           // delay
        assertEquals(2, b.getShort());         // count
        assertEquals(0, b.getShort());         // pad
        // entry 0 @12
        assertEquals(0, b.getInt());           // start
        assertEquals(PropId.X, b.getShort() & 0xFFFF);
        assertEquals(0, b.get());              // curve
        assertEquals(0, b.get());
        assertEquals(0, b.getInt());           // from
        assertEquals(100, b.getInt());         // to
        assertEquals(200, b.getInt());         // dur
        // entry 1 @32
        assertEquals(100, b.getInt());         // start
        assertEquals(PropId.Y, b.getShort() & 0xFFFF);
    }

    @Test
    void timelineLoopDelayAndValidation() {
        byte[] tl = Transition.timeline()
                .add(0, PropId.OPA, 0, 0, 255, 500)
                .loop(0xFFFF).delay(250).build();
        ByteBuffer b = ByteBuffer.wrap(tl).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.get(1));                       // loop flag
        assertEquals(0xFFFF, b.getShort(2) & 0xFFFF);    // infinite repeat
        assertEquals(250, b.getInt(4));                  // delay

        assertThrows(IllegalStateException.class,
                () -> Transition.timeline().build());    // empty
        assertThrows(IllegalArgumentException.class,
                () -> Transition.timeline().add(0, PropId.X, 0, 0, 1, 0)); // dur 0
        assertThrows(IllegalArgumentException.class,
                () -> Transition.timeline().add(-1, PropId.X, 0, 0, 1, 10));
        assertThrows(IllegalArgumentException.class,
                () -> Transition.timeline().loop(0x10000));
    }

    // ---- state-driven semantics through StateStore

    @Test
    void policyAndTargetInOneDiff() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        Transition.animate(n, PropId.X, 100, 300, Transition.Curve.EASE_OUT);
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        // both props present in the SAME update batch
        boolean policy = false, target = false;
        b.order(ByteOrder.LITTLE_ENDIAN); b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int cnt = b.getShort();
                for (int i = 0; i < cnt; i++) {
                    int prop = b.getShort() & 0xFFFF;
                    int vt = b.get();
                    if (vt == 1 || vt == 2 || vt == 3) {
                        int val = b.getInt();
                        if (id == n.id() && prop == PropId.X && val == 100) target = true;
                    } else if (vt == 4) {
                        int len = b.getShort(); b.position(b.position() + len);
                    } else if (vt == 5) {
                        int len = b.getInt();
                        if (id == n.id() && prop == PropId.TRANSITION && len == 16) policy = true;
                        b.position(b.position() + len);
                    } else fail("vt " + vt);
                }
            }
            else if (op == 3) { }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
            else fail("op " + op);
        }
        assertTrue(policy && target);
    }

    @Test
    void sameTargetNoDiffRetargetDiffs() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        Transition.animate(n, PropId.X, 100, 300, 0);
        assertNotNull(s.collectDiff());
        n.set(PropId.X, 100);                  // same target: semantic no-op
        assertNull(s.collectDiff());
        n.set(PropId.X, 40);                   // retarget: new diff
        assertNotNull(s.collectDiff());
    }

    @Test
    void playAndSeekEncodeAsI32() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        Transition.timeline(n, Transition.timeline()
                .add(0, PropId.X, 0, 0, 100, 200).build());
        Transition.play(n, Transition.PLAYING);
        Transition.seek(n, 0x8000);
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        int play = -1, seek = -1;
        b.order(ByteOrder.LITTLE_ENDIAN); b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int cnt = b.getShort();
                for (int i = 0; i < cnt; i++) {
                    int prop = b.getShort() & 0xFFFF;
                    int vt = b.get();
                    if (vt == 1 || vt == 2 || vt == 3) {
                        int val = b.getInt();
                        if (id == n.id() && prop == PropId.ANIM_PLAY) play = val;
                        if (id == n.id() && prop == PropId.ANIM_SEEK) seek = val;
                    } else if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else fail("vt");
                }
            }
            else if (op == 3) { }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
            else fail("op");
        }
        assertEquals(1, play);
        assertEquals(0x8000, seek);
        assertThrows(IllegalArgumentException.class, () -> Transition.play(n, 3));
        assertThrows(IllegalArgumentException.class, () -> Transition.seek(n, -1));
    }

    // ---- TYPE_ANIM routing: synthetic codes must not hit LvEventCode table

    private static ByteBuffer animRecord(int code, int node, int payload0) {
        ByteBuffer b = ByteBuffer.allocate(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_ANIM);
        b.putShort((short) code);
        b.putInt(node);
        b.putInt(7);                            // seq
        b.putInt(payload0);
        b.putInt(0);
        b.putLong(1234L);
        return b;
    }

    @Test
    void animReadyRoutesToAnimTableOnly() {
        EventDispatcher d = new EventDispatcher();
        AtomicInteger animReady = new AtomicInteger(), pressed = new AtomicInteger();
        // ANIM_READY synthetic code 1 == LvEventCode.PRESSED numerically:
        // both listeners on node 5 must stay in separate spaces.
        d.on(5, EventMask.ANIM_READY, e -> animReady.incrementAndGet());
        d.on(5, EventMask.PRESSED, e -> pressed.incrementAndGet());
        d.dispatch(EventRecord.decode(animRecord(EventRecord.ANIM_READY, 5, PropId.X), 1));
        assertEquals(1, animReady.get());
        assertEquals(0, pressed.get());
        assertTrue(d.drainFailures().isEmpty());
    }

    @Test
    void animCancelAndPayload() {
        EventDispatcher d = new EventDispatcher();
        AtomicInteger cancels = new AtomicInteger();
        AtomicInteger lastProp = new AtomicInteger(-1);
        d.on(9, EventMask.ANIM_CANCEL, e -> {
            cancels.incrementAndGet();
            lastProp.set(e.payload0);
        });
        d.dispatch(EventRecord.decode(animRecord(EventRecord.ANIM_CANCEL, 9, PropId.OPA), 1));
        assertEquals(1, cancels.get());
        assertEquals(PropId.OPA, lastProp.get());
        // unmasked node: no delivery
        d.dispatch(EventRecord.decode(animRecord(EventRecord.ANIM_READY, 10, 0), 1));
        assertEquals(1, cancels.get());
    }

    @Test
    void animMaskSubscribeViaNode() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        n.enableEvents(EventMask.ANIM_READY | EventMask.ANIM_CANCEL);
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        // CREATE layout: op@16 | id u32 | parent u32 | type u16 | mask u32
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        assertEquals(1, b.get());               // CREATE
        assertEquals(n.id(), b.getInt());
        b.getInt();                             // parent
        b.getShort();                           // widget type (u16)
        int mask = b.getInt();                  // mask@27
        assertTrue((mask & EventMask.ANIM_READY) != 0);
        assertTrue((mask & EventMask.ANIM_CANCEL) != 0);
    }
}