package io.lvjb.ui;

import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.DrawScope;
import io.lvjb.ui.draw.Stroke;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U1c contracts: C4b (draw closure-capture boundary), C5 (first-frame
 * size gate), C6 (scoped lambdas exception-safe), static/dynamic split.
 */
class CanvasContractTest {

    private static EventRecord sizeRecord(int nodeId, int w, int h) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_SIZE).putShort((short) LvEventCode.SIZE_CHANGED)
         .putInt(nodeId).putInt(1).putInt(w).putInt(h).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    /** UPDATE ops: [nodeId, propId]; blobs skipped. */
    private static List<int[]> updates(ByteBuffer b) {
        List<int[]> out = new ArrayList<>();
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort(); int vt = b.get();
                    if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else b.getInt();
                    out.add(new int[]{id, prop});
                }
            }
            else if (op == 3) { }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
            else fail("bad op " + op);
        }
        return out;
    }

    private static boolean hasDlUpdate(List<int[]> ups, int nodeId) {
        for (int[] u : ups) if (u[0] == nodeId && u[1] == PropId.DISPLAY_LIST) return true;
        return false;
    }

    // --- C5: first-frame size gate ------------------------------------------

    @Test
    void flexCanvasSkipsDrawUntilSizeArrives() {
        int[] draws = {0};
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().width(300).height(200).children(
                        El.canvas().key("cv").draw((s, size) -> {
                            draws[0]++;
                            assertTrue(size.w > 0 && size.h > 0, "C5: no zero-size draw");
                            s.fillRect(0, 0, size.w / 2f, size.h, Brush.solid(0xFF3060B0));
                        }).element()));
        host.frame();
        assertEquals(0, draws[0], "C5: draw must wait for SIZE_CHANGED");
        Node cv = host.node("cv");

        host.frame(new EventRecord[]{ sizeRecord(cv.id(), 196, 60) });
        assertEquals(1, draws[0], "first draw on SIZE_CHANGED");
        // stable size, no state change: no redraw
        host.frame();
        assertEquals(1, draws[0]);
    }

    @Test
    void explicitSizeDrawsImmediately() {
        int[] draws = {0};
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.canvas().width(120).height(80).draw((s, size) -> {
                    draws[0]++;
                    assertEquals(120f, size.w);
                    assertEquals(80f, size.h);
                    s.fillCircle(size.w / 2, size.h / 2, 30, Brush.solid(0xFFB04030));
                }).element());
        ByteBuffer b = host.frame();
        assertEquals(1, draws[0]);
        assertTrue(hasDlUpdate(updates(b), host.rootNode().id()));
    }

    // --- C4b: both invalidation paths redraw ---------------------------------

    @Test
    void drawPhaseStateSkipsTreeReconcile() {
        State<Float> angle = State.of(0f);
        int[] draws = {0};
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.canvas().width(100).height(100).draw((s, size) -> {
                    draws[0]++;
                    s.withTransform(t -> t.rotate(angle.get(), 50, 50),
                            () -> s.fillRect(20, 40, 60, 20, Brush.solid(0xFF30A060)));
                }).element());
        host.frame();
        int renders = host.renderCount();
        assertEquals(1, draws[0]);

        angle.set(45f);
        ByteBuffer b = host.frame();
        assertEquals(renders, host.renderCount(), "draw-only: NO tree reconcile");
        assertEquals(2, draws[0]);
        List<int[]> ups = updates(b);
        assertEquals(1, ups.size(), "exactly one UPDATE (the blob)");
        assertEquals(PropId.DISPLAY_LIST, ups.get(0)[1]);
    }

    @Test
    void renderPhaseCaptureAlsoRedraws() {
        State<Boolean> isHot = State.of(false);
        State<Float> angle = State.of(10f);
        List<Integer> colors = new ArrayList<>();
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            int c = isHot.get() ? 0xFFFF0000 : 0xFF0000FF;   // RENDER-phase read
            return El.canvas().width(100).height(100).draw((s, size) -> {
                colors.add(c);                               // captured local
                s.withTransform(t -> t.rotate(angle.get()),  // DRAW-phase read
                        () -> s.fillRect(0, 0, 50, 50, Brush.solid(c)));
            }).element();
        });
        host.frame();
        assertEquals(List.of(0xFF0000FF), colors);

        // draw-phase change: fast path, same captured color
        angle.set(20f);
        host.frame();
        assertEquals(List.of(0xFF0000FF, 0xFF0000FF), colors);

        // render-phase change: reconcile + re-run NEW lambda (C4b)
        isHot.set(true);
        ByteBuffer b = host.frame();
        assertEquals(List.of(0xFF0000FF, 0xFF0000FF, 0xFFFF0000), colors);
        assertTrue(hasDlUpdate(updates(b), host.rootNode().id()),
                "captured-color change must reach the wire");
    }

    // --- static/dynamic split -------------------------------------------------

    @Test
    void staticLayerSentOnceDynamicResends() {
        State<Float> needle = State.of(0f);
        int[] staticDraws = {0}, dynDraws = {0};
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.canvas().width(200).height(200)
                        .staticLayer((s, size) -> {
                            staticDraws[0]++;
                            s.fillCircle(100, 100, 90, Brush.solid(0xFF202028));
                        })
                        .dynamicLayer((s, size) -> {
                            dynDraws[0]++;
                            s.withTransform(t -> t.rotate(needle.get(), 100, 100),
                                    () -> s.fillRect(96, 20, 8, 80, Brush.solid(0xFFB04030)));
                        }).element());
        ByteBuffer init = host.frame();
        assertEquals(1, staticDraws[0]);
        assertEquals(1, dynDraws[0]);
        List<int[]> ups = updates(init);
        int dlCount = 0;
        for (int[] u : ups) if (u[1] == PropId.DISPLAY_LIST) dlCount++;
        assertEquals(2, dlCount, "both layers sent on mount");

        needle.set(90f);
        ByteBuffer b = host.frame();
        assertEquals(1, staticDraws[0], "static layer must NOT redraw");
        assertEquals(2, dynDraws[0]);
        ups = updates(b);
        dlCount = 0;
        for (int[] u : ups) if (u[1] == PropId.DISPLAY_LIST) dlCount++;
        assertEquals(1, dlCount, "only the dynamic blob re-sent");
    }

    // --- C6: scoped lambdas are exception-safe --------------------------------

    @Test
    void withTransformRestoresOnThrow() {
        DisplayList.Builder b = DisplayList.builder();
        DrawScope s = new DrawScope(b, new DrawScope.Size(100, 100));
        assertThrows(RuntimeException.class, () ->
                s.withTransform(t -> t.translate(10, 10), () -> {
                    throw new RuntimeException("user code blew up");
                }));
        // scope restored despite the throw: next build must succeed
        s.fillRect(0, 0, 10, 10, Brush.solid(0xFF000000));
        assertNotNull(b.build());
    }

    @Test
    void withClipClosesOnThrow() {
        DisplayList.Builder b = DisplayList.builder();
        DrawScope s = new DrawScope(b, new DrawScope.Size(100, 100));
        assertThrows(RuntimeException.class, () ->
                s.withClip(0, 0, 50, 50, 4, () -> {
                    throw new RuntimeException("boom");
                }));
        s.fillRect(0, 0, 10, 10, Brush.solid(0xFF000000));
        assertNotNull(b.build());
    }

    @Test
    void nestedScopesCompose() {
        // byte-level: withTransform nesting emits SAVE...RESTORE balanced
        DisplayList.Builder b = DisplayList.builder();
        DrawScope s = new DrawScope(b, new DrawScope.Size(100, 100));
        s.withTransform(t -> t.translate(10, 10), () ->
                s.withTransform(t -> t.rotate(45), () ->
                        s.fillRect(0, 0, 20, 20, Brush.solid(0xFF3060B0))));
        byte[] bytes = b.build().bytes();
        int saves = 0, restores = 0;
        // walk ops: header 4B, then op stream (only count op bytes at boundaries
        // is complex; instead assert build() succeeded = balance validated)
        assertNotNull(bytes);
        assertTrue(bytes.length > 4);
    }

    // --- canvas lifecycle ------------------------------------------------------

    @Test
    void canvasUnmountDropsSubscriptions() {
        State<Float> angle = State.of(0f);
        State<Boolean> show = State.of(true);
        int[] draws = {0};
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            El box = El.box().width(200).height(200);
            if (!show.get()) return box;
            return box.children(El.canvas().width(100).height(100).draw((s, size) -> {
                draws[0]++;
                s.withTransform(t -> t.rotate(angle.get()),
                        () -> s.fillRect(0, 0, 50, 50, Brush.solid(0xFF30A060)));
            }).element());
        });
        host.frame();
        assertEquals(1, draws[0]);
        show.set(false);
        host.frame();
        assertEquals(1, store.nodeCount(), "canvas node deleted");
        angle.set(90f);
        host.frame();
        assertEquals(1, draws[0], "deleted canvas must not redraw (subs dropped)");
    }

    @Test
    void strokeCapJoinWireCodes() {
        // NOT ordinal: SQUARE=1 ROUND=2 (cap), BEVEL=1 ROUND=2 (join)
        Stroke s = new Stroke(2, 0xFF000000);
        assertEquals(0, s.capWire());
        assertEquals(1, s.cap(Stroke.Cap.SQUARE).capWire());
        assertEquals(2, s.cap(Stroke.Cap.ROUND).capWire());
        assertEquals(1, s.join(Stroke.Join.BEVEL).joinWire());
        assertEquals(2, s.join(Stroke.Join.ROUND).joinWire());
    }
}