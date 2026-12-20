package io.lvjb.examples;

import io.lvjb.runtime.AssetRegistry;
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
 * Feature: D3 vector-family completion — ops 30..41 in order.
 *
 *   row 1: ops 30-33 ARC_TO (SVG arc) / APPEND_RECT+CIRCLE+EVENODD ring /
 *          APPEND_ARC pie slice
 *   row 2: ops 34-36 FILL_RULE (evenodd hole) / FILL_IMAGE (picture-filled
 *          circle, J: asset) / FILL_TRANS (shifted pattern copy)
 *   row 3: ops 37-39 STROKE_EXT dash+miter / STROKE_GRAD linear gradient
 *          stroke / STROKE_TRANS shifted stroke copy
 *   row 4: ops 40-41 BLEND_MODE additive over gray / CLEAR_AREA solid rect
 *
 * Pixel-asserted on the C side in test_vector_ext (11 groups).
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.VectorExtExample
 * Interactive:  VECTOR_EXT_INTERACTIVE=1 ... (SDL port, LVJB_SDL_ZOOM works)
 */
public final class VectorExtExample {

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

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("VECTOR_EXT_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "Vector ext: ops 30..41");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new io.lvjb.runtime.EventDispatcher(), 16);

        AssetRegistry assets = new AssetRegistry();
        assets.registerResource("logo", "/assets/logo.png");
        java.nio.ByteBuffer cfg = assets.collectDiff();
        if (cfg == null) throw new AssertionError("asset batch");
        RuntimePump.submit(cfg);

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480).set(PropId.BG_COLOR, BG);
        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.TEXT, "Vector completion: ops 30..41")
             .set(PropId.X, 10).set(PropId.Y, 6)
             .set(PropId.TEXT_COLOR, Color.rgb(0xD0, 0xD8, 0xF0));

        // ---- row 1: ops 30-33 path constructors
        Node r1 = row(store, 28, 100, "30-33 arcTo / append* / pie");
        r1.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 16, 300, 82, 8, CARD, 0, null, LINE, 1, true)
                // 30 ARC_TO: half-circle bulging up, closed chord filled
                .beginPath(0)
                .moveTo(14, 74)
                .arcTo(32, 32, 0, false, true, 78, 74)
                .close()
                .fill(BLUE)
                .text(14, 80, 12, 0, TXT, "arcTo")
                // 31+32+34 APPEND_RECT + APPEND_CIRCLE with EVENODD -> ring
                .beginPath(0)
                .appendRect(104, 26, 72, 56, 8, 8)
                .appendCircle(140, 54, 18, 18)
                .fillRule(1, 1)                       // EVENODD, user units
                .close()
                .fill(RED)
                .fillRule(0, 1)                       // back to NONZERO
                .text(104, 84, 12, 0, TXT, "evenodd hole")
                // 33 APPEND_ARC: pie slice 0..120 deg
                .beginPath(0)
                .appendArc(240, 50, 26, 200, 140, true)
                .close()
                .fill(GREEN)
                .text(214, 80, 12, 0, TXT, "pie arc")
                .build().bytes());

        // ---- row 2: ops 34-36 picture fill + pattern transform
        Node r2 = row(store, 134, 104, "34-36 fillRule / fillImage / fillTrans");
        r2.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 16, 300, 86, 8, CARD, 0, null, LINE, 1, true)
                // 35 FILL_IMAGE bbox units: picture origin lands on the
                // circle's bbox top-left automatically. Light plate behind
                // makes the dark logo text visible; scale 2.5 + shift
                // (+8,+6) centers the colored blocks in the 64px circle.
                .fillRect(14, 22, 76, 70, 10, Color.rgb(0xE8, 0xEA, 0xF0))
                .fillTrans(2.5f, 0, 0, 2.5f, 8, 6)
                .beginPath(0)
                .appendCircle(52, 58, 32, 32)
                .fillImage(255, 0, AssetRegistry.path("logo"))
                .close()
                .text(14, 90, 12, 0, TXT, "picture fill")
                // 36 FILL_TRANS: same picture at rect origin (110,26) plus
                // the +24,+10 pattern shift -> (134,36), user units.
                // Light plate so the dark logo text reads on the dark card.
                // (The word-mark running past the plate edge IS the clip:
                // only the part inside the path rect is painted.)
                .fillRect(110, 26, 100, 62, 0, Color.rgb(0xE8, 0xEA, 0xF0))
                .fillTrans(1, 0, 0, 1, 134, 36)
                .beginPath(0)
                .appendRect(110, 26, 100, 62, 0, 0)
                .fillImage(255, 1, AssetRegistry.path("logo"))  // user units
                .close()
                .fillTrans(1, 0, 0, 1, 0, 0)          // reset for later rows
                .text(216, 40, 12, 0, TXT, "shifted")
                .text(216, 56, 12, 0, TXT, "pattern")
                .build().bytes());
        // ---- row 3: ops 37-39 stroke extensions
        Node r3 = row(store, 244, 104, "37-39 strokeExt / strokeGrad / strokeTrans");
        Stop[] grad2 = { new Stop(RED, 0), new Stop(BLUE, 255) };
        r3.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 16, 300, 86, 8, CARD, 0, null, LINE, 1, true)
                // 37 STROKE_EXT: dash pattern (even counts render solid in
                // 9.6 SW — shown as-is) + miter limit
                .beginPath(0)
                .moveTo(14, 36).lineTo(200, 36)
                .strokeExt(4, 10f, 6f)
                .stroke(5f, AMBER, 0, 0)
                .close()
                .strokeExt(0)                          // clear dash
                .text(210, 30, 12, 0, TXT, "dash+miter")
                // 38 STROKE_GRAD: linear red->blue along a zigzag
                .beginPath(0)
                .moveTo(14, 66).lineTo(80, 52).lineTo(140, 70).lineTo(200, 56)
                .stroke(6f, Color.rgb(255, 255, 255), 2, 2)
                .strokeGrad(3, 0, 14, 60, 200, 60, grad2)
                .close()
                .text(210, 58, 12, 0, TXT, "grad stroke")
                // 39 STROKE_TRANS: transforms the stroke PAINT (gradient),
                // not the path geometry. Same zigzag, gradient shifted +40y
                // -> the visible stroke samples a different part of the ramp.
                .strokeTrans(1, 0, 0, 1, 0, 40)
                .beginPath(0)
                .moveTo(14, 88).lineTo(80, 76).lineTo(140, 92).lineTo(200, 80)
                .stroke(3f, Color.rgb(255, 255, 255), 2, 2)
                .strokeGrad(3, 0, 14, 60, 200, 60, grad2)
                .close()
                .strokeTrans(1, 0, 0, 1, 0, 0)
                .text(210, 84, 12, 0, TXT, "strokeTrans")
                .build().bytes());

        // ---- row 4: ops 40-41 blend + clear
        Node r4 = row(store, 354, 104, "40-41 blendMode / clearArea");
        r4.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 16, 300, 86, 8, CARD, 0, null, LINE, 1, true)
                // gray backdrop, then ADDITIVE amber path over it
                .fillRect(14, 26, 120, 60, 0, Color.rgb(0x80, 0x80, 0x80))
                .blendMode(7)                          // ADDITIVE
                .beginPath(0)
                .appendRect(34, 36, 80, 40, 0, 0)
                .close()
                .fill(Color.rgb(0x40, 0x40, 0x40))
                .blendMode(0)                          // back to SRC_OVER
                .text(140, 30, 12, 0, TXT, "additive blend")
                // 41 CLEAR_AREA: solid rect in the current fill color
                .fill(AMBER)
                .clearArea(140, 56, 100, 30)
                .text(246, 62, 12, 0, TXT, "clear")
                .build().bytes());

        if (!pump.tick()) throw new AssertionError("initial batch");
        Thread.sleep(250);

        if (interactive) {
            System.out.println("VECTOR EXT RUNNING (interactive)");
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 120_000) {
                pump.tick();
                Thread.sleep(16);
            }
        }

        store.delete(r1); store.delete(r2); store.delete(r3); store.delete(r4);
        if (!pump.tick()) throw new AssertionError("delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: VectorExtExample (ops 30..41, vector family complete)");
    }
}
