package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: SDL port smoke (M4). Same Java code as every other example —
 * zero SDL awareness. The native lib built with -DLVJB_PORT=sdl opens a
 * real window (X11 via Termux:X11/Xvfb, or SDL offscreen driver in CI),
 * LVGL renders into it and the SDL mouse indev delivers REAL input events
 * back through the SPSC ring into Java listeners.
 *
 * This example builds a counter button + slider, then pumps for a fixed
 * duration. tools/sdl-smoke.sh drives real clicks with xdotool and
 * requires the click counter to increase (full input round-trip proof).
 *
 * Run: SDL_VIDEODRIVER=offscreen java -Djava.library.path=build/cm-sdl \
 *        -cp build/classes io.lvjb.examples.SdlSmokeExample [seconds]
 */
public final class SdlSmokeExample {
    public static void main(String[] args) throws Exception {
        int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-sdl-smoke");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 64);

        Node root = store.create(WidgetType.OBJ, null);
        root.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 240);

        Node label = store.create(WidgetType.LABEL, root);
        label.set(PropId.TEXT, "clicks: 0").set(PropId.X, 20).set(PropId.Y, 16)
             .set(PropId.TEXT_COLOR, Color.rgb(0x22, 0x22, 0x22));

        Node button = store.create(WidgetType.BUTTON, root);
        button.set(PropId.X, 20).set(PropId.Y, 50)
              .set(PropId.WIDTH, 140).set(PropId.HEIGHT, 60);
        button.enableEvents(EventMask.CLICKED);

        Node slider = store.create(WidgetType.SLIDER, root);
        slider.set(PropId.X, 20).set(PropId.Y, 160).set(PropId.WIDTH, 260);
        slider.set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 100).set(PropId.VALUE, 20);
        slider.enableEvents(EventMask.VALUE_CHANGED);

        final int[] clicks = {0};
        final int[] sliderValue = {-1};
        dispatcher.on(button.id(), EventMask.CLICKED, e -> {
            clicks[0]++;
            label.set(PropId.TEXT, "clicks: " + clicks[0]);
        });
        dispatcher.on(slider.id(), EventMask.VALUE_CHANGED, e -> sliderValue[0] = e.payload0);

        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            pump.tick();
            Thread.sleep(10);
        }
        // drain final events after the loop
        pump.tick();
        Thread.sleep(50);
        pump.tick();

        System.out.println("clicks=" + clicks[0] + " sliderValue=" + sliderValue[0]);
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: SdlSmokeExample (window rendered, clean shutdown)");
    }
}
