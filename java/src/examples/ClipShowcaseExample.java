package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.DisplayList.Stop;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: internal clip regions (ops 10/11) — the four canonical uses.
 *
 *  A) PARTIAL FILL   — full-size gradient bar inside a value-width clip.
 *     The gradient spans the FULL bar, so 37% fill shows the first 37%
 *     of the gradient (not a squashed gradient). Tap to advance 0..100.
 *  B) ROUNDED CROP   — clipBegin(radius) crops an oversized image-like
 *     composition to rounded corners without node-level CLIP_CORNER.
 *  C) NESTED CLIPS   — outer window + inner window; each level clips both
 *     families independently.
 *  D) MASK vs CLIP   — maskRect(keepOutside=false) clears the layer outside
 *     a rect; clipBegin confines drawing WITHOUT clearing what's beneath.
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.ClipShowcaseExample
 * Interactive:  CLIP_SHOWCASE_INTERACTIVE=1 ... (SDL port, tap card A)
 */
public final class ClipShowcaseExample {

    private static final Color BG   = Color.rgb(0x12, 0x16, 0x22);
    private static final Color CARD = Color.rgb(0x20, 0x26, 0x38);
    private static final Color LINE = Color.rgb(0x40, 0x4A, 0x66);
    private static final Color TXT  = Color.rgb(0x90, 0x9A, 0xB8);

    // ------------------------------------------------------------------
    // A) ProgressFill — partial fill via a value-width clip window
    // ------------------------------------------------------------------
    static final class ProgressFill {
        final Node node;
        private int pct = -1;

        ProgressFill(StateStore store, int x, int y, EventDispatcher d) {
            node = store.create(WidgetType.VECTOR, null);
            node.set(PropId.X, x).set(PropId.Y, y)
                .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 74);
            node.enableEvents(EventMask.CLICKED);
            d.on(node.id(), EventMask.CLICKED, e -> setPct((pct + 25) % 125));
        }

        void setPct(int v) {
            if (v < 0 || v > 100) throw new IllegalArgumentException("pct 0..100");
            if (v == pct) return;
            pct = v;
            float barW = 280, barX = 10, barY = 30, barH = 22;
            float winW = Math.max(1, barW * v / 100f);
            DisplayList.Builder b = DisplayList.builder()
                    .rect(0, 0, 300, 74, 10, CARD, 0, null, LINE, 1, true)
                    .text(10, 8, 12, 0, TXT, "PROGRESS  " + v + "%  (tap)")
                    // track: full-width dark rounded bar
                    .fillRect(barX, barY, barW, barH, 11, Color.rgb(0x2A, 0x32, 0x46))
                    // fill: FULL-width gradient inside a value-width clip.
                    // radius 11 on the clip keeps the fill ends rounded even
                    // mid-bar (the window itself is rounded).
                    .clipBegin(barX, barY, winW, barH, 11)
                    .fillRect(barX, barY, barW, barH, 11,
                            Color.rgb(0x30, 0xB0, 0x60), 2, Color.rgb(0xFF, 0xC1, 0x07),
                            0, 0, 0, 0, 0, null)
                    .clipEnd()
                    // tick marks every 25% drawn OVER the fill (outside clip)
                    ;
            for (int k = 1; k < 4; k++) {
                b.lineDraw(barX + barW * k / 4f, barY + 2, barX + barW * k / 4f, barY + barH - 2,
                        1, Color.rgb(0x50, 0x5A, 0x76), false);
            }
            node.set(PropId.DISPLAY_LIST, b.build().bytes());
        }

        int pct() { return pct; }
    }

    // ------------------------------------------------------------------
    // B) RoundedCrop — oversized composition cropped by clipBegin(radius)
    // ------------------------------------------------------------------
    private static byte[] roundedCropList() {
        return DisplayList.builder()
                .rect(0, 0, 140, 100, 10, CARD, 0, null, LINE, 1, true)
                .text(8, 6, 12, 0, TXT, "rounded crop")
                // window (10,26,120,64) r=14; content deliberately oversized
                .clipBegin(10, 26, 120, 64, 14)
                .fillRect(0, 16, 160, 90, 0, Color.rgb(0x2A, 0x32, 0x46))
                // "sun" partially outside the window top-right
                .beginPath(0)
                .moveTo(100, 30)
                .cubicTo(100, 14, 130, 14, 130, 30)
                .cubicTo(130, 46, 100, 46, 100, 30).close()
                .fill(Color.rgb(0xFF, 0xC1, 0x07))
                // "hills" bezier spanning past both edges
                .beginPath(0)
                .moveTo(-10, 90)
                .quadTo(40, 40, 80, 80)
                .quadTo(120, 110, 160, 70)
                .lineTo(160, 110).lineTo(-10, 110).close()
                .fill(Color.rgb(0x30, 0xB0, 0x60))
                .clipEnd()
                .build().bytes();
    }

    // ------------------------------------------------------------------
    // C) NestedClips — outer + inner windows, both families
    // ------------------------------------------------------------------
    private static byte[] nestedList() {
        return DisplayList.builder()
                .rect(0, 0, 140, 100, 10, CARD, 0, null, LINE, 1, true)
                .text(8, 6, 12, 0, TXT, "nested clips")
                .clipBegin(8, 24, 124, 68, 8)                 // outer
                .fillRect(0, 16, 160, 90, 0, Color.rgb(0x24, 0x30, 0x48))
                .rect(4, 20, 200, 80, 0, Color.rgb(0x30, 0x80, 0xD0), 0, null, null, 0, false)
                .clipBegin(34, 40, 72, 36, 6)                // inner
                .fillRect(34, 40, 72, 36, 0, Color.rgb(0xE0, 0x50, 0x38))
                .text(40, 50, 12, 0, Color.rgb(0xFF, 0xFF, 0xFF), "inner")
                .clipEnd()
                .text(12, 28, 12, 0, Color.rgb(0xD0, 0xD8, 0xF0), "outer")
                .clipEnd()
                .build().bytes();
    }

    // ------------------------------------------------------------------
    // D) MaskVsClip — maskRect clears; clipBegin only confines
    // ------------------------------------------------------------------
    private static byte[] maskVsClipList() {
        return DisplayList.builder()
                .rect(0, 0, 300, 100, 10, CARD, 0, null, LINE, 1, true)
                .text(8, 6, 12, 0, TXT, "mask (clears) vs clip (confines)")
                // left: clip — blue bar confined, card bg survives outside
                .clipBegin(10, 30, 60, 50, 0)
                .fillRect(0, 20, 150, 70, 0, Color.rgb(0x30, 0x80, 0xD0))
                .clipEnd()
                .text(10, 84, 12, 0, TXT, "clip: bg kept")
                // right: mask inside its own clip region — clears to transparent
                // within the sub-layer, showing the card beneath
                .clipBegin(160, 30, 130, 50, 0)
                .fillRect(160, 30, 130, 50, 0, Color.rgb(0xE0, 0x50, 0x38))
                .maskRect(180, 38, 90, 34, 8, false)   // clears red outside rect
                .clipEnd()
                .text(160, 84, 12, 0, TXT, "mask: cleared")
                .build().bytes();
    }

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("CLIP_SHOWCASE_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "Clip showcase");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 16);

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480).set(PropId.BG_COLOR, BG);
        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.TEXT, "Internal clip regions (ops 10/11)")
             .set(PropId.X, 10).set(PropId.Y, 6)
             .set(PropId.TEXT_COLOR, Color.rgb(0xD0, 0xD8, 0xF0));

        ProgressFill progress = new ProgressFill(store, 10, 30, dispatcher);
        progress.setPct(37);

        Node crop = store.create(WidgetType.VECTOR, null);
        crop.set(PropId.X, 10).set(PropId.Y, 116)
            .set(PropId.WIDTH, 140).set(PropId.HEIGHT, 100);
        crop.set(PropId.DISPLAY_LIST, roundedCropList());

        Node nested = store.create(WidgetType.VECTOR, null);
        nested.set(PropId.X, 170).set(PropId.Y, 116)
              .set(PropId.WIDTH, 140).set(PropId.HEIGHT, 100);
        nested.set(PropId.DISPLAY_LIST, nestedList());

        Node mask = store.create(WidgetType.VECTOR, null);
        mask.set(PropId.X, 10).set(PropId.Y, 228)
            .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 100);
        mask.set(PropId.DISPLAY_LIST, maskVsClipList());

        if (!pump.tick()) throw new AssertionError("initial batch");
        Thread.sleep(200);

        // declarative updates: 37 -> 62 -> 100 -> 0 (wrap handled by tap)
        progress.setPct(62);
        if (!pump.tick()) throw new AssertionError("62% batch");
        Thread.sleep(120);
        progress.setPct(100);
        if (!pump.tick()) throw new AssertionError("100% batch");
        Thread.sleep(120);
        progress.setPct(100);
        if (pump.tick()) throw new AssertionError("equal value must not dirty");

        // synthetic tap: 100 -> (100+25)%125 = 0
        java.nio.ByteBuffer ev = java.nio.ByteBuffer
                .allocateDirect(io.lvjb.runtime.EventRecord.SIZE)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        ev.putShort((short) io.lvjb.runtime.EventRecord.TYPE_INPUT)
          .putShort((short) io.lvjb.generated.LvEventCode.CLICKED)
          .putInt(progress.node.id()).putInt(1).putInt(0).putInt(0).putLong(0L);
        dispatcher.dispatch(io.lvjb.runtime.EventRecord.decode(ev, 1));
        if (progress.pct() != 0) throw new AssertionError("tap wrap 100->0: " + progress.pct());
        if (!pump.tick()) throw new AssertionError("tap batch");
        Thread.sleep(120);

        if (interactive) {
            System.out.println("CLIP SHOWCASE RUNNING (interactive) — tap the progress card");
            java.nio.ByteBuffer buf = java.nio.ByteBuffer
                    .allocateDirect(64 * io.lvjb.runtime.EventRecord.SIZE)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 120_000) {
                int n = NativeBridge.pollEvents(buf);
                if (n > 0) {
                    dispatcher.dispatch(io.lvjb.runtime.EventRecord.decode(buf, n));
                    buf.clear();
                }
                pump.tick();
                Thread.sleep(16);
            }
        }

        store.delete(progress.node);
        store.delete(crop); store.delete(nested); store.delete(mask);
        if (!pump.tick()) throw new AssertionError("delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: ClipShowcaseExample (partial fill + rounded crop + nested + mask-vs-clip)");
    }
}
