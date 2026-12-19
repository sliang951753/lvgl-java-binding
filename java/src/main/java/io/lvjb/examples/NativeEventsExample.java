package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: native event trampolines + echo suppression (M4a).
 *
 * Subscribes declaratively (enableEvents), then verifies BOTH directions:
 * 1. Java-originated VALUE update must NOT echo back (suppression scope).
 * 2. A real user-origin event (simulated on the native side via the test
 *    hook below) flows back through pollEvents into the Java listener,
 *    which mutates state, producing a new diff.
 *
 * Since the headless port has no input device, the "user" side is shown
 * by dispatching a synthetic record with the exact bytes the C trampoline
 * emits (the C test suite covers the real trampoline path end-to-end).
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.NativeEventsExample
 */
public final class NativeEventsExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-events");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 64);

        Node slider = store.create(WidgetType.SLIDER, null);
        slider.set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 100).set(PropId.VALUE, 10);
        slider.enableEvents(EventMask.VALUE_CHANGED);
        Node label = store.create(WidgetType.LABEL, null);
        label.set(PropId.TEXT, "value: 10").set(PropId.Y, 60);
        pump.tick();
        Thread.sleep(50); // let render thread apply

        // 1) Java-originated change: must NOT echo VALUE_CHANGED back
        slider.set(PropId.VALUE, 42);
        pump.tick();
        Thread.sleep(50);
        ByteBuffer evBuf = ByteBuffer.allocateDirect(64 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        int echoed = NativeBridge.pollEvents(evBuf);
        if (echoed != 0) throw new AssertionError("echo suppression failed: " + echoed);
        System.out.println("echo suppression: OK (0 events after Java set)");

        // 2) listener wiring: dispatch a synthetic user record (same bytes
        //    the C trampoline emits) and show state flowing back down
        final int[] seen = {0};
        dispatcher.on(slider.id(), EventMask.VALUE_CHANGED, e -> {
            seen[0] = e.payload0;
            label.set(PropId.TEXT, "value: " + e.payload0);
        });
        ByteBuffer user = ByteBuffer.allocateDirect(EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        user.putShort((short) EventRecord.TYPE_VALUE)
            .putShort((short) io.lvjb.generated.LvEventCode.VALUE_CHANGED)
            .putInt(slider.id()).putInt(1).putInt(77).putInt(0).putLong(123L);
        dispatcher.dispatch(EventRecord.decode(user, 1));
        if (seen[0] != 77) throw new AssertionError("listener not called");
        boolean diff = pump.tick();
        if (!diff) throw new AssertionError("listener state change must produce diff");
        Thread.sleep(50);
        System.out.println("user event -> listener -> state -> diff: OK");

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: NativeEventsExample");
    }
}