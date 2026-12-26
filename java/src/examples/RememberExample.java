package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.Remember;
import io.lvjb.ui.State;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: review r4 architecture — component-local state via Remember
 * (the Compose remember / SwiftUI @State analog).
 *
 * counterChip is a REUSABLE component that owns its count internally with
 * Remember.remember(() -> State.of(0)) inside an El.scope. Two instances
 * keep independent state; the count survives re-renders; unmounting the
 * component discards its state so a remount starts fresh. Nothing is
 * lifted to the app root except the show/hide toggle.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class RememberExample {

    /** A self-contained component: its count lives in its scope's slot table. */
    private static El counterChip(String name) {
        return El.scope(name, () -> {
            State<Integer> count = Remember.remember(() -> State.of(0));
            return El.box().width(140).height(80).bgColor(0xFFFFFFFF).padAll(8)
                    .children(
                            El.label().text(name + "=" + count.get()),
                            El.button().width(60).height(30)
                                    .onClicked(() -> count.set(count.get() + 1))
                                    .children(El.label().text("+1")));
        });
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "remember");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<Boolean> showB = State.of(true);
        State<Integer> tick = State.of(0);
        Host host = new Host(store, dispatcher, () ->
                El.box().width(320).height(240).bgColor(0xFFF2F2F7).padAll(8)
                        .children(
                                counterChip("A"),
                                showB.get() ? counterChip("B")
                                            : El.box().key("B").width(140).height(80),
                                El.button().key("tick").width(80).height(30)
                                        .onClicked(() -> tick.set(tick.get() + 1))
                                        .children(El.label().text("tick"))));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));                       // mount
        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        submit(host.frame(null));

        // two independent components: click A twice, B once
        click(host, chipButton(host, 0));
        click(host, chipButton(host, 0));
        click(host, chipButton(host, 1));
        submit(host.frame(null));
        expect(host, 0, "A=2");
        expect(host, 1, "B=1", "sibling component state must be independent");

        // a root re-render (tick) must NOT reset component-local state
        click(host, host.rootNode().children().get(2));
        submit(host.frame(null));
        expect(host, 0, "A=2", "remembered state must survive a root re-render");
        expect(host, 1, "B=1");

        // lifecycle: hide B (unmount) then show again (remount) -> fresh
        showB.set(false);
        submit(host.frame(null));
        showB.set(true);
        submit(host.frame(null));
        expect(host, 1, "B=0", "remounted component must start with fresh state");
        expect(host, 0, "A=2", "unmounting B must not disturb A");

        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: RememberExample (independent components, "
                + "survives re-render, unmount resets state)");
    }

    private static Node chipButton(Host host, int chipIndex) {
        return host.rootNode().children().get(chipIndex).children().get(1);
    }

    private static void expect(Host host, int chipIndex, String text) {
        expect(host, chipIndex, text, "component label");
    }

    private static void expect(Host host, int chipIndex, String text, String msg) {
        Node label = host.rootNode().children().get(chipIndex).children().get(0);
        Object got = label.get(PropId.TEXT);
        if (!text.equals(got))
            throw new AssertionError(msg + ": expected " + text + ", got " + got);
    }

    private static void click(Host host, Node button) {
        submit(host.frame(new EventRecord[]{ clickRecord(button.id()) }));
    }

    private static void pump(Host host, ByteBuffer eventBuf) {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        submit(host.frame(rs));
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }

    private static EventRecord clickRecord(int nodeId) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.CLICKED)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }
}
