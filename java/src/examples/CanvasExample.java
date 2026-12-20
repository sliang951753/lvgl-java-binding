package io.lvjb.examples;

import io.lvjb.runtime.Canvas;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.DisplayList.Stop;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: D2 CANVAS — a buffered draw target reusing the SAME display-list
 * engine as VECTOR nodes, plus buffer-as-image export ("C:name").
 *
 *   card A: canvas 140x90 drawn with native + vector + CLIP ops, exported
 *           as "C:thumb" and shown in an IMAGE widget at 150% zoom —
 *           proof the buffer is reusable as an image source.
 *   card B: the same canvas re-rendered with a different list (value bar
 *           35% -> 80%), re-exported; the IMAGE follows after re-set src.
 *   card C: CANVAS_CLEAR fills the buffer and drops the retained list.
 *
 * Every step is pixel-asserted natively (test_canvas in test_bridge.c).
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.CanvasExample
 * Interactive:  CANVAS_INTERACTIVE=1 ... (SDL port)
 */
public final class CanvasExample {

    private static final Color BG    = Color.rgb(0x12, 0x16, 0x22);
    private static final Color CARD  = Color.rgb(0x20, 0x26, 0x38);
    private static final Color LINE  = Color.rgb(0x40, 0x4A, 0x66);
    private static final Color TXT   = Color.rgb(0x90, 0x9A, 0xB8);
    private static final Color BLUE  = Color.rgb(0x30, 0x80, 0xD0);
    private static final Color GREEN = Color.rgb(0x30, 0xB0, 0x60);
    private static final Color AMBER = Color.rgb(0xFF, 0xC1, 0x07);

    /** The canvas content: bg + gradient bar clipped to a value window +
     *  a vector star + label. Same list works on VECTOR or CANVAS nodes. */
    private static byte[] thumbList(float winW, String label) {
        return DisplayList.builder()
                .fillRect(0, 0, 140, 90, 8, CARD)
                .border(0, 0, 140, 90, 8, 1, LINE, 15)
                // full-width gradient, clipped to the value window (D1d)
                .clipBegin(8, 12, winW, 16, 5)
                .fillRect(8, 12, 124, 16, 5, GREEN, 2, Color.rgb(0x80, 0xE0, 0xA0),
                        0, 0, 0, 0, 0, null)
                .clipEnd()
                .text(8, 32, 12, 0, TXT, label)
                // vector star (family mix inside one canvas buffer)
                .beginPath(0)
                .moveTo(105, 44).lineTo(110, 56).lineTo(123, 56)
                .lineTo(113, 64).lineTo(117, 77).lineTo(105, 69)
                .lineTo(93, 77).lineTo(97, 64).lineTo(87, 56)
                .lineTo(100, 56).close()
                .fill(AMBER)
                .text(8, 66, 12, 0, TXT, "canvas")
                .build().bytes();
    }

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("CANVAS_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "Canvas: buffer + export as image");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new io.lvjb.runtime.EventDispatcher(), 16);

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480).set(PropId.BG_COLOR, BG);
        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.TEXT, "D2 canvas: draw once, reuse as image")
             .set(PropId.X, 10).set(PropId.Y, 6)
             .set(PropId.TEXT_COLOR, Color.rgb(0xD0, 0xD8, 0xF0));

        // ---- card A: canvas + exported image side by side
        Node capA = store.create(WidgetType.LABEL, null);
        capA.set(PropId.TEXT, "A: canvas -> C:thumb -> IMAGE 120%")
            .set(PropId.X, 12).set(PropId.Y, 30).set(PropId.TEXT_COLOR, TXT);

        Node cv = store.create(WidgetType.CANVAS, null);
        cv.set(PropId.X, 10).set(PropId.Y, 50);
        Canvas.buffer(cv, 140, 90);                    // MUST precede the list
        cv.set(PropId.DISPLAY_LIST, thumbList(43, "35%"));
        Canvas.export(cv, "thumb");

        // LVGL zooms around the src CENTER: visible top-left =
        // obj + (src - scaled)/2. 120% (307/256) of 140x90 -> 167x107,
        // offset (-13,-8): obj (163,58) -> visible (150,50)-(317,157).
        Node img = store.create(WidgetType.IMAGE, null);
        img.set(PropId.X, 163).set(PropId.Y, 58);
        img.set(PropId.IMG_SRC, Canvas.src("thumb"));
        img.set(PropId.IMG_ZOOM, 307);                 // ~120%: 167x107

        if (!pump.tick()) throw new AssertionError("initial batch");
        Thread.sleep(250);

        // ---- card B: re-render the canvas (new list), re-export, image follows
        Node capB = store.create(WidgetType.LABEL, null);
        capB.set(PropId.TEXT, "B: re-render 80% + re-export (snapshot)")
            .set(PropId.X, 12).set(PropId.Y, 200).set(PropId.TEXT_COLOR, TXT);
        if (!pump.tick()) throw new AssertionError("caption B batch");

        cv.set(PropId.DISPLAY_LIST, thumbList(99, "80%"));
        Canvas.export(cv, "thumb");                    // publish new pixels
        img.set(PropId.IMG_SRC, Canvas.src("thumb"));  // re-set: new snapshot
        if (!pump.tick()) throw new AssertionError("re-render batch");
        Thread.sleep(200);

        // ---- card C: clear fills the buffer + drops the retained list
        Node capC = store.create(WidgetType.LABEL, null);
        capC.set(PropId.TEXT, "C: CANVAS_CLEAR (fill + drop list)")
            .set(PropId.X, 12).set(PropId.Y, 230).set(PropId.TEXT_COLOR, TXT);
        if (!pump.tick()) throw new AssertionError("caption C batch");

        Node cv2 = store.create(WidgetType.CANVAS, null);
        cv2.set(PropId.X, 10).set(PropId.Y, 250);
        Canvas.buffer(cv2, 140, 60);
        cv2.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .fillRect(0, 0, 140, 60, 6, BLUE)
                .text(10, 22, 14, 0, Color.rgb(0xFF, 0xFF, 0xFF), "before clear")
                .build().bytes());
        if (!pump.tick()) throw new AssertionError("cv2 batch");
        Thread.sleep(150);

        Canvas.clear(cv2, Color.rgb(0x2A, 0x32, 0x46));
        if (!pump.tick()) throw new AssertionError("clear batch");
        Thread.sleep(150);

        // equal value => no diff (echo discipline holds for canvas props too)
        Canvas.clear(cv2, Color.rgb(0x2A, 0x32, 0x46));
        if (pump.tick()) throw new AssertionError("equal clear must not dirty");

        if (interactive) {
            System.out.println("CANVAS RUNNING (interactive)");
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 120_000) {
                pump.tick();
                Thread.sleep(16);
            }
        }

        store.delete(cv); store.delete(img); store.delete(cv2);
        if (!pump.tick()) throw new AssertionError("delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CanvasExample (buffer + clip + export C: + clear)");
    }
}