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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: U1a declarative core — El + State/derived + positional Host.
 *
 * A counter + a CONTROLLED slider (contract C1): the slider's value is
 * owned by State; dragging feeds VALUE_CHANGED back through the Host,
 * which syncs native truth before the callback — accepting emits zero
 * wire traffic (no drag jitter), clamping emits a correcting UPDATE.
 * The label text is a derived state (diamond-safe pull-on-read).
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class DeclarativeCounterExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "U1a counter");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<Integer> count = State.of(0);
        State<Integer> volume = State.of(20);
        State<String> title = State.derived(() -> "count=" + count.get() + " vol=" + volume.get());

        Host host = new Host(store, dispatcher, () ->
                El.box().width(300).height(220).bgColor(0xFFF2F2F7).padAll(12)
                        .children(
                                El.label().x(8).y(8).text(title.get()).textColor(0xFF202020),
                                El.button().x(8).y(40).width(120).height(44)
                                        .onClicked(() -> count.set(count.get() + 1))
                                        .children(El.label().text("+1")),
                                El.slider().x(8).y(110).width(260)
                                        .minValue(0).maxValue(100)
                                        .value(volume.get())
                                        .onValueChanged(volume::set)));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);

        // frame 0: mount
        submit(host.frame(null));
        Node slider = host.rootNode().children().get(2);

        // let the window breathe
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(10); }
        // drain any layout/echo records so the C1 assert sees a clean store
        submit(host.frame(null));

        // simulate the C-side drag: VALUE_CHANGED(75) arrives; the
        // controlled callback ACCEPTS -> zero VALUE echo (C1). The derived
        // title label legitimately updates ("vol=75") — assert on VALUE.
        ByteBuffer echo = host.frame(new EventRecord[]{ valueRecord(slider.id(), 75) });
        if (echo != null) {
            // scan UPDATE ops for prop VALUE(7) on the slider — must be absent
            java.nio.ByteBuffer b = echo.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            b.position(16);
            while (b.hasRemaining()) {
                int op = b.get(); int id = b.getInt();
                if (op == 2) {
                    int n = b.getShort();
                    for (int i = 0; i < n; i++) {
                        int prop = b.getShort(); int vt = b.get();
                        if (id == slider.id() && prop == 7)
                            throw new AssertionError("C1 violated: VALUE echo to slider");
                        if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                        else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                        else b.getInt();
                    }
                } else if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
                else if (op == 3) { }
                else throw new AssertionError("unexpected op " + op);
            }
            RuntimePump.submit(echo);   // title update flows to C
        }
        if (volume.get() != 75) throw new AssertionError("state must adopt 75");

        // (the clamp policy — callback rejects with Math.min — is asserted
        // byte-exactly in UiContractTest.controlledSliderClampEmitsCorrectingUpdate)
        for (int i = 0; i < 30; i++) { pump(host, eventBuf); Thread.sleep(10); }

        // count via synthetic CLICKED through the Host (stable proxy, C3)
        Node btn = host.rootNode().children().get(1);
        host.frame(new EventRecord[]{ clickRecord(btn.id()) });
        host.frame(new EventRecord[]{ clickRecord(btn.id()) });
        if (count.get() != 2) throw new AssertionError("count must be 2, got " + count.get());
        submit(host.frame(null));
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(10); }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: DeclarativeCounterExample (C1 accept=0 echo, derived title, count=2)");
    }

    private static void pump(Host host, ByteBuffer eventBuf) {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        submit(host.frame(rs));
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }

    private static EventRecord valueRecord(int nodeId, int value) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_VALUE)
         .putShort((short) io.lvjb.generated.LvEventCode.VALUE_CHANGED)
         .putInt(nodeId).putInt(1).putInt(value).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static EventRecord clickRecord(int nodeId) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.CLICKED)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }
}