package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: U1c Canvas/DrawScope — the Compose/SwiftUI-shaped dial.
 *
 * - flex-sized canvas: first draw waits for SIZE_CHANGED (C5)
 * - staticLayer (face + ticks, sent once) / dynamicLayer (needle)
 * - needle angle is State; draw-phase reads skip tree reconcile (C4b)
 * - drag on the canvas sets the angle (PRESSED/PRESSING/RELEASED)
 * - withTransform scoped lambdas keep the scope stack balanced (C6)
 */
public final class CanvasDialExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 320, "U1c dial");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<Float> angle = State.of(0f);
        State<Boolean> dragging = State.of(false);

        Host host = new Host(store, dispatcher, () -> {
            boolean drag = dragging.get();       // render-phase read (C4b)
            return El.box().width(320).height(320).bgColor(0xFF14141C).padAll(20)
                    .children(El.canvas()
                            .width(280).height(280)
                            .staticLayer((s, size) -> {
                                float cx = size.w / 2f, cy = size.h / 2f, r = size.w / 2f - 8;
                                s.fillCircle(cx, cy, r, Brush.radial(cx, cy, cx, cy - r,
                                        Brush.stop(0xFF2A2A38, 0), Brush.stop(0xFF1A1A24, 255)));
                                s.drawCircle(cx, cy, r, new Stroke(3, 0xFF404058)
                                        .cap(Stroke.Cap.ROUND));
                                for (int i = 0; i < 12; i++) {
                                    final double a = Math.toRadians(i * 30 - 90);
                                    float x1 = cx + (float) Math.cos(a) * (r - 14);
                                    float y1 = cy + (float) Math.sin(a) * (r - 14);
                                    float x2 = cx + (float) Math.cos(a) * (r - 4);
                                    float y2 = cy + (float) Math.sin(a) * (r - 4);
                                    s.drawLine(x1, y1, x2, y2,
                                            new Stroke(i % 3 == 0 ? 3 : 1.5f, 0xFF808098));
                                }
                            })
                            .dynamicLayer((s, size) -> {
                                float cx = size.w / 2f, cy = size.h / 2f;
                                int needleColor = drag ? 0xFFFF6040 : 0xFFE04830;
                                s.withTransform(t -> t.rotate(angle.get(), cx, cy), () -> {
                                    s.fillRect(cx - 4, 24, 8, cy - 24, Brush.solid(needleColor));
                                    s.fillCircle(cx, cy, 10, Brush.solid(needleColor));
                                });
                            })
                            .onPressed(() -> dragging.set(true))
                            .onReleased(() -> dragging.set(false))
                            .on(EventMask.PRESSING, () -> {})
                            .element());
        });

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(32 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        pumpFor(host, eventBuf, 20);

        // drive the needle: draw-phase fast path (no tree reconcile)
        int rendersBefore = host.renderCount();
        for (int i = 1; i <= 8; i++) {
            angle.set(i * 45f);
            submit(host.frame(null));
            pumpFor(host, eventBuf, 6);
        }
        if (host.renderCount() != rendersBefore)
            throw new AssertionError("C4b: angle changes must skip tree reconcile");

        // drag highlight via render-phase path (captured local, C4b)
        Node cv = host.rootNode().children().get(0);
        host.frame(new EventRecord[]{ inputRecord(cv.id(), io.lvjb.generated.LvEventCode.PRESSED) });
        if (!dragging.get()) throw new AssertionError("PRESSED must set dragging");
        submit(host.frame(null));
        pumpFor(host, eventBuf, 10);
        host.frame(new EventRecord[]{ inputRecord(cv.id(), io.lvjb.generated.LvEventCode.RELEASED) });
        if (dragging.get()) throw new AssertionError("RELEASED must clear dragging");
        submit(host.frame(null));
        pumpFor(host, eventBuf, 15);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CanvasDialExample (static-once + draw-fast-path + drag highlight)");
    }

    private static EventRecord inputRecord(int nodeId, int code) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT).putShort((short) code)
         .putInt(nodeId).putInt(1).putInt(160).putInt(160).putLong(1L);
        return EventRecord.decode(b, 1)[0];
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