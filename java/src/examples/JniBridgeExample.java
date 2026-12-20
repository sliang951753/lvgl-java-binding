package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;
import io.lvjb.runtime.Color;

/**
 * Feature: JNI bridge + render thread (M3), end-to-end on the headless
 * port (no windowing needed). Java state thread builds a counter UI,
 * pumps diffs through JNI to the native render thread, simulates ticks,
 * then shuts down cleanly.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.JniBridgeExample
 */
public final class JniBridgeExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-demo");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 64);

        Node root = store.create(WidgetType.OBJ, null);
        root.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 240);

        Node label = store.create(WidgetType.LABEL, root);
        label.set(PropId.TEXT, "count: 0").set(PropId.X, 20).set(PropId.Y, 20);
        label.set(PropId.TEXT_COLOR, Color.rgb(0x22, 0x22, 0x22));

        Node button = store.create(WidgetType.BUTTON, root);
        button.set(PropId.X, 20).set(PropId.Y, 60)
              .set(PropId.WIDTH, 120).set(PropId.HEIGHT, 50);
        button.enableEvents(EventMask.CLICKED);

        Node slider = store.create(WidgetType.SLIDER, root);
        slider.set(PropId.X, 20).set(PropId.Y, 140).set(PropId.WIDTH, 200);
        slider.set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 100).set(PropId.VALUE, 40);

        final int[] count = {0};
        dispatcher.on(button.id(), EventMask.CLICKED, e -> {
            count[0]++;
            label.set(PropId.TEXT, "count: " + count[0]);
        });

        // initial diff -> native
        if (!pump.tick()) throw new IllegalStateException("expected initial batch");

        // simulate 30 ticks (~150 ms of render loop); mutate state midway
        for (int i = 0; i < 30; i++) {
            if (i == 10) slider.set(PropId.VALUE, 75);
            if (i == 20) label.set(PropId.TEXT_COLOR, Color.rgb(0xCC, 0x33, 0x33));
            pump.tick();
            Thread.sleep(5);
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: JniBridgeExample (batches pumped, clean shutdown)");
    }
}