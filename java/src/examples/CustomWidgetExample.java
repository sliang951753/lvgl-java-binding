package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: custom Java-side widgets — ZERO C changes per widget.
 *
 * Recipe: VECTOR node (plain lv_obj + DRAW_MAIN replay) + a mixed
 * display list (native ops 16..20 + vector paths 1..9). Each "widget"
 * below is a plain Java class: state fields in, DisplayList out.
 * Clicks arrive as normal node events; a new display list is sent as a
 * normal DISPLAY_LIST diff. Compile-once per content hash means
 * unchanged widgets cost nothing on re-render.
 *
 * Three custom widgets:
 *  - GaugeDial:  value 0..100 -> track arc + value arc (rounded caps)
 *                + needle (vector path triangle) + center hub + text
 *  - StarRating: value 0..5  -> five star polygons (vector cubic paths)
 *                + label; CLICKED advances the rating
 *  - SegBar:     value 0..8  -> rounded gradient cells (native rect),
 *                CLICKED cycles; shows per-cell color state
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.CustomWidgetExample
 * Interactive:  CUSTOM_INTERACTIVE=1 ... (SDL port, real clicks)
 */
public final class CustomWidgetExample {

    // ------------------------------------------------------------------
    // Custom widget 1: GaugeDial — arc + vector needle + text in ONE list
    // ------------------------------------------------------------------
    static final class GaugeDial {
        final Node node;
        final int size;
        private int value = -1;

        GaugeDial(StateStore store, Node parent, int x, int y, int size) {
            this.size = size;
            node = store.create(WidgetType.VECTOR, parent);
            node.set(PropId.X, x).set(PropId.Y, y)
                .set(PropId.WIDTH, size).set(PropId.HEIGHT, size);
        }

        void setValue(int v) {
            if (v < 0 || v > 100) throw new IllegalArgumentException("value 0..100");
            if (v == value) return;                    // declarative: equal => no diff
            value = v;
            float cx = size / 2f, cy = size / 2f;
            int r = size / 2 - 14;
            float sweep = 270f * v / 100f;
            // needle angle: gauge runs 135..405 degrees (0 = bottom-left)
            double a = Math.toRadians(135 + sweep);
            float nx = cx + (float) Math.cos(a) * (r - 16);
            float ny = cy + (float) Math.sin(a) * (r - 16);
            // needle = thin triangle from hub to tip (vector family)
            float px = (float) -Math.sin(a) * 4, py = (float) Math.cos(a) * 4;

            Color accent = v >= 80 ? Color.rgb(0xE0, 0x50, 0x38)
                                   : Color.rgb(0x30, 0xB0, 0x60);
            DisplayList dl = DisplayList.builder()
                    // dial face: rounded card, vertical gradient
                    .rect(0, 0, size, size, 16,
                            Color.rgb(0x1A, 0x20, 0x30), 1, Color.rgb(0x2A, 0x33, 0x4A),
                            Color.rgb(0x40, 0x4A, 0x66), 2, true)
                    // track: full 270-degree arc, dim
                    .arcDraw(cx, cy, r, 135, 405, 10, Color.rgb(0x3A, 0x44, 0x5E), true)
                    // value arc: accent color, rounded caps
                    .arcDraw(cx, cy, r, 135, 135 + Math.max(sweep, 0.01f), 10, accent, true)
                    // needle (vector triangle) + hub (vector circle via cubics)
                    .beginPath(0)
                    .moveTo(cx + px, cy + py).lineTo(nx, ny).lineTo(cx - px, cy - py).close()
                    .fill(Color.rgb(0xF0, 0xF0, 0xF5))
                    .beginPath(0)
                    .moveTo(cx - 7, cy)
                    .cubicTo(cx - 7, cy - 9, cx + 7, cy - 9, cx + 7, cy)
                    .cubicTo(cx + 7, cy + 9, cx - 7, cy + 9, cx - 7, cy).close()
                    .fill(Color.rgb(0xC0, 0xC8, 0xE0))
                    // readout
                    .text(cx - 16, cy + r / 2f, 20, 0, Color.rgb(0xFF, 0xFF, 0xFF), v + "%")
                    .text(cx - 20, size - 26f, 12, 0, Color.rgb(0x90, 0x9A, 0xB8), "CPU LOAD")
                    .build();
            node.set(PropId.DISPLAY_LIST, dl.bytes());
        }
    }

    // ------------------------------------------------------------------
    // Custom widget 2: StarRating — five cubic-bezier stars, CLICKED +1
    // ------------------------------------------------------------------
    static final class StarRating {
        final Node node;
        private int stars = -1;

        StarRating(StateStore store, Node parent, int x, int y, EventDispatcher d) {
            node = store.create(WidgetType.VECTOR, parent);
            node.set(PropId.X, x).set(PropId.Y, y)
                .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 64);
            node.enableEvents(EventMask.CLICKED);
            d.on(node.id(), EventMask.CLICKED, e -> setStars((stars + 1) % 6));
        }

        void setStars(int n) {
            if (n < 0 || n > 5) throw new IllegalArgumentException("stars 0..5");
            if (n == stars) return;
            stars = n;
            DisplayList.Builder b = DisplayList.builder()
                    .rect(0, 0, 300, 64, 12,
                            Color.rgb(0x20, 0x26, 0x38), 0, null,
                            Color.rgb(0x40, 0x4A, 0x66), 1, true);
            for (int i = 0; i < 5; i++) {
                float cx = 34 + i * 52, cy = 30, R = 18, r2 = 7.5f;
                // 10-point star polygon via straight path segments
                b.beginPath(0);
                for (int k = 0; k < 10; k++) {
                    double ang = Math.toRadians(-90 + k * 36);
                    float rad = (k % 2 == 0) ? R : r2;
                    float sx = cx + (float) Math.cos(ang) * rad;
                    float sy = cy + (float) Math.sin(ang) * rad;
                    if (k == 0) b.moveTo(sx, sy); else b.lineTo(sx, sy);
                }
                b.close();
                if (i < n) b.fill(Color.rgb(0xFF, 0xC1, 0x07));
                else b.stroke(2f, Color.rgb(0x60, 0x6A, 0x88), 1, 1);
            }
            b.text(108, 48, 12, 0, Color.rgb(0x90, 0x9A, 0xB8),
                    n + "/5  (tap to rate)");
            node.set(PropId.DISPLAY_LIST, b.build().bytes());
        }

        int stars() { return stars; }
    }

    // ------------------------------------------------------------------
    // Custom widget 3: SegBar — gradient cells, CLICKED cycles 0..8
    // ------------------------------------------------------------------
    static final class SegBar {
        final Node node;
        private int level = -1;

        SegBar(StateStore store, Node parent, int x, int y, EventDispatcher d) {
            node = store.create(WidgetType.VECTOR, parent);
            node.set(PropId.X, x).set(PropId.Y, y)
                .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 56);
            node.enableEvents(EventMask.CLICKED);
            d.on(node.id(), EventMask.CLICKED, e -> setLevel((level + 1) % 9));
        }

        void setLevel(int n) {
            if (n < 0 || n > 8) throw new IllegalArgumentException("level 0..8");
            if (n == level) return;
            level = n;
            DisplayList.Builder b = DisplayList.builder()
                    .text(10, 4, 12, 0, Color.rgb(0x90, 0x9A, 0xB8),
                            "BATTERY  " + (n * 100 / 8) + "%  (tap)");
            for (int i = 0; i < 8; i++) {
                boolean on = i < n;
                // green -> yellow -> red as cells fill
                Color c = i < 3 ? Color.rgb(0x30, 0xB0, 0x60)
                        : i < 6 ? Color.rgb(0xFF, 0xC1, 0x07)
                                : Color.rgb(0xE0, 0x50, 0x38);
                b.rect(10 + i * 36, 24, 30, 24, 5,
                        on ? c : Color.rgb(0x2A, 0x32, 0x46),
                        on ? 1 : 0, on ? Color.rgb(0xFF, 0xFF, 0xFF) : null,
                        Color.rgb(0x40, 0x4A, 0x66), 1, true);
            }
            node.set(PropId.DISPLAY_LIST, b.build().bytes());
        }

        int level() { return level; }
    }

    // ------------------------------------------------------------------
    // Clip demo: same oversized display list on three VECTOR nodes,
    // different clip knobs. The list draws a 260px-wide bar + a circle
    // whose center sits OUTSIDE the 120x70 node box — what survives is
    // decided purely by the node's clip props, not by the draw commands.
    // ------------------------------------------------------------------
    private static byte[] oversizeList() {
        return DisplayList.builder()
                // card background exactly the node box
                .rect(0, 0, 120, 70, 10,
                        Color.rgb(0x20, 0x26, 0x38), 0, null,
                        Color.rgb(0x40, 0x4A, 0x66), 1, true)
                // bar far wider than the box: clipped at x=120 by default
                .rect(10, 12, 260, 14, 4,
                        Color.rgb(0x30, 0x80, 0xD0), 2, Color.rgb(0x60, 0xC0, 0xF0),
                        null, 0, false)
                // circle centered beyond the right edge (cx=130 > w=120):
                // only visible when EXT_DRAW_SIZE opens the margin
                .beginPath(0)
                .moveTo(112, 48)
                .cubicTo(112, 24, 148, 24, 148, 48)
                .cubicTo(148, 72, 112, 72, 112, 48).close()
                .fill(Color.rgb(0xE0, 0x50, 0x38))
                .build().bytes();
    }

    private static Node clipNode(StateStore store, int x, int y, String caption) {
        Node n = store.create(WidgetType.VECTOR, null);
        n.set(PropId.X, x).set(PropId.Y, y)
         .set(PropId.WIDTH, 120).set(PropId.HEIGHT, 70);
        n.set(PropId.DISPLAY_LIST, oversizeList());
        Node cap = store.create(WidgetType.LABEL, null);
        cap.set(PropId.TEXT, caption).set(PropId.X, x).set(PropId.Y, y + 74)
           .set(PropId.TEXT_COLOR, Color.rgb(0x90, 0x9A, 0xB8));
        return n;
    }

    // ------------------------------------------------------------------

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("CUSTOM_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "Custom widgets (pure Java)");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 16);

        // dark screen backdrop so the title label is readable
        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480)
          .set(PropId.BG_COLOR, Color.rgb(0x12, 0x16, 0x22));

        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.TEXT, "Custom widgets: 0 C changes")
             .set(PropId.X, 10).set(PropId.Y, 8)
             .set(PropId.TEXT_COLOR, Color.rgb(0xD0, 0xD8, 0xF0));

        GaugeDial gauge = new GaugeDial(store, null, 70, 36, 180);
        StarRating rating = new StarRating(store, null, 10, 236, dispatcher);
        SegBar battery = new SegBar(store, null, 10, 316, dispatcher);

        gauge.setValue(35);
        rating.setStars(3);
        battery.setLevel(5);
        if (!pump.tick()) throw new AssertionError("initial batch");
        Thread.sleep(200);

        // declarative updates: state in, new display list out
        gauge.setValue(85);                          // accent flips to red
        rating.setStars(5);
        battery.setLevel(2);
        if (!pump.tick()) throw new AssertionError("update batch");
        Thread.sleep(150);

        // equal value => no diff at all (echo suppression discipline)
        gauge.setValue(85);
        if (pump.tick()) throw new AssertionError("equal value must not dirty");

        // CLICKED wiring: same 32-byte records the C trampoline emits.
        // Real user clicks (SDL port) take the identical path via pollEvents.
        dispatchClick(dispatcher, rating.node.id());
        if (rating.stars() != 0) throw new AssertionError("rating wrap 5->0: " + rating.stars());
        dispatchClick(dispatcher, battery.node.id());
        if (battery.level() != 3) throw new AssertionError("battery 2->3: " + battery.level());
        if (!pump.tick()) throw new AssertionError("click-driven diff");
        Thread.sleep(150);

        // ---- D1b clip demo: same oversized list, three clip policies ----
        Node clipDefault = clipNode(store, 10, 388, "default clip");
        Node clipExt = clipNode(store, 170, 388, "ext=24 + overflow");
        clipExt.set(PropId.EXT_DRAW_SIZE, 24);
        clipExt.set(PropId.OVERFLOW_VISIBLE, 1);
        if (!pump.tick()) throw new AssertionError("clip demo batch");
        Thread.sleep(150);

        // ---- D1c: partial redraw on a NON-self-invalidating change.
        // EXT_DRAW_SIZE / OVERFLOW_VISIBLE / clip knobs don't invalidate on
        // their own — pair them with INVALIDATE_AREA to repaint exactly the
        // affected pixels (node box + old margin), not the whole screen.
        // (DISPLAY_LIST changes DO self-invalidate the full node; for those,
        // split the list into a small VECTOR node to keep redraws local.)
        clipExt.set(PropId.EXT_DRAW_SIZE, 12);
        clipExt.set(PropId.INVALIDATE_AREA, PropId.invalidateArea(-24, -24, 168, 118));
        if (!pump.tick()) throw new AssertionError("partial redraw batch");
        Thread.sleep(100);

        if (interactive) {
            System.out.println("CUSTOM RUNNING (interactive) — tap stars / battery");
            java.nio.ByteBuffer ev = java.nio.ByteBuffer
                    .allocateDirect(64 * io.lvjb.runtime.EventRecord.SIZE)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 120_000) {
                int n = NativeBridge.pollEvents(ev);
                if (n > 0) {
                    dispatcher.dispatch(io.lvjb.runtime.EventRecord.decode(ev, n));
                    ev.clear();
                }
                pump.tick();
                Thread.sleep(16);
            }
        }

        // delete frees compiled lists + heap text via registry hook
        store.delete(gauge.node);
        store.delete(rating.node);
        store.delete(battery.node);
        store.delete(clipDefault);
        store.delete(clipExt);
        if (!pump.tick()) throw new AssertionError("delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: CustomWidgetExample (GaugeDial + StarRating + SegBar + clip control, pure Java, zero C changes)");
    }

    /** Synthetic CLICKED with the exact wire bytes of a user tap. */
    private static void dispatchClick(EventDispatcher d, int nodeId) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer
                .allocateDirect(io.lvjb.runtime.EventRecord.SIZE)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) io.lvjb.runtime.EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.CLICKED)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(0L);
        d.dispatch(io.lvjb.runtime.EventRecord.decode(b, 1));
    }
}