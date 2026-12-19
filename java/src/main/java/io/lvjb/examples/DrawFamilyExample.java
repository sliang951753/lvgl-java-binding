package io.lvjb.examples;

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
 * Feature: the COMPLETE draw command family in op order (D1 + D1e).
 *
 * One VECTOR node per row, families grouped in ascending op order:
 *   row 1: ops 1-9   vector path (bezier) + FILL + STROKE + TRANSFORM
 *   row 2: ops 10-11 CLIP_BEGIN/CLIP_END wrapping a mix of both families
 *   row 3: ops 16-20 RECT / ARC / LINE / TEXT / IMAGE (D1 native family)
 *   row 4: ops 21-24 FILL_RECT (solid + LINEAR grad) / BORDER / BOX_SHADOW / TRIANGLE
 *   row 5: ops 25-29 BLUR / MASK_RECT / TEXT_EXT / LINE_EXT / FILL_GRAD
 *
 * Every op is also pixel-asserted in native/test/test_bridge.c
 * (test_native_draw, test_clip_ops, test_draw_family).
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.DrawFamilyExample
 * Interactive:  DRAW_FAMILY_INTERACTIVE=1 ... (SDL port)
 */
public final class DrawFamilyExample {

    private static final Color BG    = Color.rgb(0x12, 0x16, 0x22);
    private static final Color CARD  = Color.rgb(0x20, 0x26, 0x38);
    private static final Color LINE  = Color.rgb(0x40, 0x4A, 0x66);
    private static final Color TXT   = Color.rgb(0x90, 0x9A, 0xB8);
    private static final Color BLUE  = Color.rgb(0x30, 0x80, 0xD0);
    private static final Color GREEN = Color.rgb(0x30, 0xB0, 0x60);
    private static final Color RED   = Color.rgb(0xE0, 0x50, 0x38);
    private static final Color AMBER = Color.rgb(0xFF, 0xC1, 0x07);

    private static Node row(StateStore store, int y, int h, String caption) {
        Node n = store.create(WidgetType.VECTOR, null);
        n.set(PropId.X, 10).set(PropId.Y, y)
         .set(PropId.WIDTH, 300).set(PropId.HEIGHT, h);
        Node cap = store.create(WidgetType.LABEL, null);
        cap.set(PropId.TEXT, caption).set(PropId.X, 12).set(PropId.Y, y + 2)
           .set(PropId.TEXT_COLOR, TXT);
        return n;
    }

    /** Row 2 list: clip window of width `winW` over a full-width gradient
     * bar (top) + a nested rounded clip containing a vector star (bottom).
     * The two demos are vertically separated so neither obscures the other. */
    private static byte[] clipRowList(float winW, String label) {
        return DisplayList.builder()
                .rect(0, 16, 300, 82, 8, CARD, 0, null, LINE, 1, true)
                // full-width gradient bar, clipped to the value window
                .clipBegin(8, 24, winW, 18, 6)
                .fillRect(8, 24, 280, 18, 6, GREEN, 2, Color.rgb(0x80, 0xE0, 0xA0),
                        0, 0, 0, 0, 0, null)
                .clipEnd()
                .text(8, 46, 12, 0, TXT, label)
                // nested clip: vector star inside a rounded window
                .clipBegin(150, 48, 70, 44, 10)
                .fillRect(150, 48, 70, 44, 0, Color.rgb(0x2A, 0x32, 0x46))
                .clipBegin(160, 54, 50, 32, 0)
                .beginPath(0)
                .moveTo(185, 56).lineTo(190, 66).lineTo(201, 66)
                .lineTo(192, 73).lineTo(196, 84).lineTo(185, 77)
                .lineTo(174, 84).lineTo(178, 73).lineTo(169, 66)
                .lineTo(180, 66).close()
                .fill(AMBER)
                .clipEnd()
                .clipEnd()
                .text(228, 62, 12, 0, TXT, "nested")
                .build().bytes();
    }

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("DRAW_FAMILY_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 560, "Draw family: every op in order");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new io.lvjb.runtime.EventDispatcher(), 16);

        // jar asset for the IMAGE op (op 20), same discipline as NativeDrawExample
        io.lvjb.runtime.AssetRegistry assets = new io.lvjb.runtime.AssetRegistry();
        assets.registerResource("logo", "/assets/logo.png");
        java.nio.ByteBuffer cfg = assets.collectDiff();
        if (cfg == null) throw new AssertionError("asset batch");
        RuntimePump.submit(cfg);

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 560).set(PropId.BG_COLOR, BG);
        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.TEXT, "Draw family: ops 1..29 in order")
             .set(PropId.X, 10).set(PropId.Y, 6)
             .set(PropId.TEXT_COLOR, Color.rgb(0xD0, 0xD8, 0xF0));

        // ---- row 1: vector family ops 1-9 (path + fill + stroke + transform)
        Node r1 = row(store, 28, 84, "1-9 path/fill/stroke/transform");
        r1.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 16, 300, 66, 8, CARD, 0, null, LINE, 1, true)
                .transform(1, 0, 0, 1, 20, 34)          // op 9: shift the path
                .beginPath(0)                            // op 1
                .moveTo(0, 40)                           // op 2
                .cubicTo(20, 0, 60, 0, 80, 40)           // op 5
                .lineTo(60, 40)                          // op 3
                .quadTo(40, 20, 20, 40)                  // op 4
                .close()                                 // op 6
                .fill(BLUE)                              // op 7
                .stroke(2f, AMBER, 2, 2)                 // op 8 (round cap/join)
                .text(120, 36, 14, 0, TXT, "bezier + affine")
                .build().bytes());

        // ---- row 2: ops 10-11 clip wrapping BOTH families
        Node r2 = row(store, 118, 100, "10-11 clip region (both families)");
        r2.set(PropId.DISPLAY_LIST, clipRowList(112, "40% fill"));

        // ---- row 3: D1 native ops 16-20
        Node r3 = row(store, 224, 84, "16-20 rect/arc/line/text/image");
        r3.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 16, 300, 66, 8, CARD, 0, null, LINE, 1, true)
                .rect(8, 26, 70, 30, 6, BLUE, 1, Color.rgb(0x60, 0xC0, 0xF0), null, 0, false)
                .arcDraw(115, 56, 20, 135, 405, 5, RED, true)
                .lineDraw(145, 72, 195, 30, 3, GREEN, true)
                .text(145, 22, 12, 0, TXT, "native")
                // op 20: jar asset 105x40 at 75% zoom -> 78x30 visible.
                // (x,y) is the VISIBLE top-left after transform: plate
                // (204,26,92,48) center (250,50) -> x=250-39, y=50-15.
                .fillRect(204, 26, 92, 48, 6, Color.rgb(0xE8, 0xEA, 0xF0))
                .imageDraw(211, 35, 192, 0, io.lvjb.runtime.AssetRegistry.path("logo"))
                .build().bytes());

        // ---- row 4: D1e ops 21-24
        Node r4 = row(store, 314, 96, "21-24 fill/border/shadow/triangle");
        Stop[] grad3 = {
                new Stop(RED, 0), new Stop(GREEN, 128), new Stop(BLUE, 255),
        };
        r4.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 16, 300, 78, 8, CARD, 0, null, LINE, 1, true)
                // 21 FILL_RECT: solid rounded + LINEAR 3-stop gradient
                .fillRect(8, 26, 60, 26, 6, BLUE)
                .fillRect(8, 58, 90, 26, 0, RED, 3, BLUE, 0, 0, 90, 0, 0, grad3)
                // 22 BORDER: TOP|LEFT only, over a dark fill
                .fillRect(110, 26, 60, 58, 0, Color.rgb(0x2A, 0x32, 0x46))
                .border(110, 26, 60, 58, 0, 3, AMBER, 0x02 | 0x04)
                // 23 BOX_SHADOW then the rect it belongs to
                .boxShadow(190, 30, 70, 40, 6, 10, 0, 4, 6, Color.rgba(0, 0, 0, 0xB0), true)
                .fillRect(190, 30, 70, 40, 6, Color.rgb(0xE8, 0xEA, 0xF0))
                // 24 TRIANGLE with VER gradient
                .triangle(270, 26, 296, 84, 270, 84, RED, 1, BLUE)
                .build().bytes());

        // ---- row 5: D1e ops 25-29
        Node r5 = row(store, 416, 110, "25-29 blur/mask/textExt/lineExt/fillGrad");
        DisplayList.Builder b5 = DisplayList.builder()
                .rect(0, 16, 300, 92, 8, CARD, 0, null, LINE, 1, true);
        // stripes as blur backdrop
        for (int k = 0; k < 6; k++) {
            b5.fillRect(8 + k * 12, 26, 12, 40, 0,
                    (k % 2 == 0) ? Color.rgb(0xE0, 0xE4, 0xF0) : Color.rgb(0x30, 0x36, 0x48));
        }
        b5.blur(14, 30, 60, 32, 8, 4, 0)                       // 25 BLUR
          // 26 MASK_RECT inside a clip: rounded photo-style crop
          .clipBegin(90, 26, 60, 40, 0)
          .fillRect(90, 26, 60, 40, 0, BLUE)
          .maskRect(90, 26, 60, 40, 12, true)
          .clipEnd()
          // 27 TEXT_EXT: wrapped + underlined in a fixed box
          .textExt(160, 24, 130, 44, 12, 0, TXT, 0, 2, 1, 0,
                  "wrapped underlined text")
          // 28 LINE_EXT: dashed separator
          .lineExt(8, 76, 292, 76, 2, LINE, false, 8, 6)
          // 29 FILL_GRAD: radial gradient on a vector circle path
          .beginPath(0)
          .moveTo(20, 96)
          .cubicTo(20, 84, 44, 84, 44, 96)
          .cubicTo(44, 108, 20, 108, 20, 96)
          .close()
          .fillGrad(4, 0, 32, 96, 44, 96,
                  new Stop[]{ new Stop(AMBER, 0), new Stop(RED, 255) })
          .text(60, 88, 12, 0, TXT, "radial path fill");
        r5.set(PropId.DISPLAY_LIST, b5.build().bytes());

        if (!pump.tick()) throw new AssertionError("initial batch");
        Thread.sleep(250);

        // declarative update: move the clip window 40% -> 75% (new list, new hash)
        r2.set(PropId.DISPLAY_LIST, clipRowList(210, "75% fill"));
        if (!pump.tick()) throw new AssertionError("update batch");
        Thread.sleep(150);

        if (interactive) {
            System.out.println("DRAW FAMILY RUNNING (interactive)");
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 120_000) {
                pump.tick();
                Thread.sleep(16);
            }
        }

        store.delete(r1); store.delete(r2); store.delete(r3);
        store.delete(r4); store.delete(r5);
        if (!pump.tick()) throw new AssertionError("delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: DrawFamilyExample (ops 1..29 in order, both families + clip)");
    }
}
