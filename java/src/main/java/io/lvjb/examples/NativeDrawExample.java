package io.lvjb.examples;

import io.lvjb.runtime.AssetRegistry;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: D1 unified draw primitives — LVGL-native family (ops 16..20)
 * mixed with vector paths in ONE display list. This is the foundation for
 * custom Java-side widgets: one VECTOR node + a mixed display list, zero
 * C changes per widget.
 *
 * - RECT: rounded + horizontal gradient + border (lv_draw_rect)
 * - ARC: 270-degree gauge arc with rounded caps (lv_draw_arc)
 * - LINE: straight separator (lv_draw_line)
 * - TEXT: montserrat 16 label, heap-owned C-side (lv_draw_label)
 * - IMAGE: jar asset "J:logo" with zoom (lv_draw_image via 'J:' fs)
 * - vector path: bezier curve + fill/stroke (ThorVG, unchanged M4b)
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.NativeDrawExample
 */
public final class NativeDrawExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "lvjb-native-draw");

        AssetRegistry assets = new AssetRegistry();
        assets.registerResource("logo", "/assets/logo.png");
        java.nio.ByteBuffer cfg = assets.collectDiff();
        if (cfg == null) throw new AssertionError("asset batch");
        RuntimePump.submit(cfg);

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        Node canvas = store.create(WidgetType.VECTOR, null);
        canvas.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480);

        DisplayList dl = DisplayList.builder()
                // rounded gradient card with border
                .rect(10, 10, 300, 60, 12,
                        Color.rgb(0x1A, 0x23, 0x7E), 2, Color.rgb(0x00, 0x96, 0x88),
                        Color.rgb(0x10, 0x10, 0x30), 2, true)
                // text on the card
                .text(24, 30, 18, 0, Color.rgb(0xFF, 0xFF, 0xFF), "Native draw ops")
                // gauge arc: 270 degrees, rounded caps
                .arcDraw(80, 160, 50, 135, 405, 8, Color.rgb(0xE0, 0x50, 0x38), true)
                // straight separator
                .lineDraw(10, 230, 310, 230, 2, Color.rgb(0x80, 0x80, 0x80), true)
                // jar image at 75% zoom (x chosen so the scaled width fits)
                .imageDraw(150, 100, 192, 0, AssetRegistry.path("logo"))
                // vector family still works in the same blob: bezier + fill
                .beginPath(0)
                .moveTo(20, 300).cubicTo(80, 250, 160, 380, 240, 300).close()
                .fill(Color.rgb(0x30, 0xB0, 0x60))
                .stroke(3f, Color.rgb(0x10, 0x40, 0x20), 1, 1)
                // second rect: plain, no gradient/border
                .rect(10, 400, 140, 50, 6, Color.rgb(0xE8, 0xEA, 0xF6), 0, null, null, 0, false)
                .text(20, 415, 14, 0, Color.rgb(0x22, 0x22, 0x22), "mixed families")
                .build();
        canvas.set(PropId.DISPLAY_LIST, dl.bytes());

        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(250);

        // declarative update: swap the whole list (compile-once per hash)
        DisplayList dl2 = DisplayList.builder()
                .rect(10, 10, 300, 60, 12,
                        Color.rgb(0x00, 0x69, 0x5C), 1, Color.rgb(0x80, 0xCB, 0xC4),
                        null, 0, false)
                .text(24, 30, 18, 0, Color.rgb(0xFF, 0xFF, 0xFF), "updated in place")
                .arcDraw(80, 160, 50, 135, 315, 8, Color.rgb(0x30, 0x80, 0xD0), true)
                .build();
        canvas.set(PropId.DISPLAY_LIST, dl2.bytes());
        if (!pump.tick()) throw new AssertionError("expected update batch");
        Thread.sleep(150);

        // delete: heap text/paths freed via registry hook
        store.delete(canvas);
        if (!pump.tick()) throw new AssertionError("expected delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: NativeDrawExample (rect/arc/line/text/image + vector paths in one display list)");
    }
}
