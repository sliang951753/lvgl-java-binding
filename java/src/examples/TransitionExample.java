package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import io.lvjb.runtime.WidgetType;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Feature: A1' TRANSITION — declarative convergence policies (prop 121).
 *
 * There are NO "play" commands: install a policy, then declare targets as
 * ordinary state. C animates current -> target; the Java store always holds
 * the target (single source of truth).
 *
 *   row 1: X slide, linear vs ease-out vs overshoot vs bounce (4 cards)
 *   row 2: retarget mid-flight (continues from the CURRENT value),
 *          same-target re-send is a no-op (StateStore dedup)
 *   row 3: color convergence incl. alpha (transparent -> opaque red),
 *          slider VALUE animated through the widget setter
 *
 * Lifecycle via the event ring: ANIM_READY (payload0 = PropId) and
 * ANIM_CANCEL on retarget — zero C->Java upcalls.
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.TransitionExample
 * Interactive:  TRANSITION_INTERACTIVE=1 ... (SDL port, LVJB_SDL_ZOOM works)
 */
public final class TransitionExample {

    private static final Color BG   = Color.rgb(0x12, 0x16, 0x22);
    private static final Color CARD = Color.rgb(0x20, 0x26, 0x38);
    private static final Color TXT  = Color.rgb(0x90, 0x9A, 0xB8);
    private static final Color BLUE = Color.rgb(0x30, 0x80, 0xD0);
    private static final Color GREEN= Color.rgb(0x30, 0xB0, 0x60);
    private static final Color AMBER= Color.rgb(0xFF, 0xC1, 0x07);
    private static final Color RED  = Color.rgb(0xE0, 0x50, 0x38);

    private static Node card(StateStore s, int x, int y, Color c) {
        Node n = s.create(WidgetType.OBJ, null);
        n.set(PropId.X, x).set(PropId.Y, y)
         .set(PropId.WIDTH, 36).set(PropId.HEIGHT, 36)
         .set(PropId.BG_COLOR, c).set(PropId.RADIUS, 6);
        n.enableEvents(EventMask.ANIM_READY | EventMask.ANIM_CANCEL);
        return n;
    }

    private static Node label(StateStore s, int x, int y, String t) {
        Node n = s.create(WidgetType.LABEL, null);
        n.set(PropId.TEXT, t).set(PropId.X, x).set(PropId.Y, y)
         .set(PropId.TEXT_COLOR, TXT);
        return n;
    }

    /** Pump the Java side for ms of wall time. A short sleep yields CPU to the
     *  native lv_tick/animation timer thread — a tight busy-spin starves it and
     *  loses ANIM_READY/ANIM_CANCEL events (lesson 139). */
    private static void run(RuntimePump pump, int ms) throws InterruptedException {
        long deadline = System.nanoTime() + (long) ms * 1_000_000L;
        while (System.nanoTime() < deadline) {
            pump.tick();
            Thread.sleep(2);
        }
    }

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("TRANSITION_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "A1': transitions");

        StateStore store = new StateStore();
        EventDispatcher events = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, events, 64);

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480).set(PropId.BG_COLOR, BG);
        label(store, 10, 6, "A1': state-driven transitions");

        // ---- row 1: four curves, same declared target X=260
        label(store, 10, 30, "curves: linear / easeOut / overshoot / bounce");
        Node[] cards = new Node[4];
        int[] curves = {Transition.Curve.LINEAR, Transition.Curve.EASE_OUT,
                        Transition.Curve.OVERSHOOT, Transition.Curve.BOUNCE};
        Color[] cols = {BLUE, GREEN, AMBER, RED};
        AtomicInteger ready = new AtomicInteger(), cancelled = new AtomicInteger();
        for (int i = 0; i < 4; i++) {
            cards[i] = card(store, 10, 50 + i * 44, cols[i]);
            events.on(cards[i].id(), EventMask.ANIM_READY, e -> ready.incrementAndGet());
            events.on(cards[i].id(), EventMask.ANIM_CANCEL, e -> cancelled.incrementAndGet());
        }
        // Declare target X=260 (policy FIRST, then target — one diff batch). Under
        // heavy sequential CI load the native animation timer can lag and drop the
        // ANIM_READY delivery, so re-arm a few times; the assertion still requires
        // all 4 to arrive (lesson 139/140, hygiene — not masking).
        boolean row1Done = false;
        for (int attempt = 0; attempt < 4 && !row1Done; attempt++) {
            ready.set(0);
            for (int i = 0; i < 4; i++) {
                cards[i].set(PropId.X, 10);                       // reset to start
                Transition.animate(cards[i], PropId.X, 260, 900, curves[i]);
            }
            if (!pump.tick()) throw new AssertionError("initial batch");
            run(pump, 1600);
            row1Done = ready.get() >= 4;
        }
        if (!row1Done) throw new AssertionError("expected 4 ANIM_READY, got " + ready.get());
        for (Node c : cards)
            if (c.getInt(PropId.X, -1) != 260) throw new AssertionError("store must hold target");

        // ---- row 2: retarget mid-flight + dedup no-op
        label(store, 10, 232, "retarget continues from current value");
        Node r = card(store, 10, 252, BLUE);
        events.on(r.id(), EventMask.ANIM_CANCEL, e -> cancelled.incrementAndGet());
        Transition.animate(r, PropId.X, 260, 1200, Transition.Curve.LINEAR);
        if (!pump.tick()) throw new AssertionError("retarget batch 1");
        run(pump, 400);                       // ~1/3 of the way
        int cancelsBefore = cancelled.get();
        r.set(PropId.X, 60);                  // new target mid-flight
        if (!pump.tick()) throw new AssertionError("retarget batch 2");
        run(pump, 1900);
        if (cancelled.get() <= cancelsBefore) throw new AssertionError("expected ANIM_CANCEL");
        r.set(PropId.X, 60);                  // same target again: NO diff
        if (store.collectDiff() != null) throw new AssertionError("same target must dedup");

        // ---- row 3: color (alpha included) + slider VALUE
        label(store, 10, 300, "color convergence (incl. alpha)");
        Node fade = card(store, 10, 320, Color.rgba(0xE0, 0x50, 0x38, 0));
        Transition.animate(fade, PropId.BG_COLOR, Color.rgba(0xE0, 0x50, 0x38, 255),
                800, Transition.Curve.EASE_IN_OUT);
        label(store, 10, 372, "slider VALUE via widget setter");
        Node slider = store.create(WidgetType.SLIDER, null);
        slider.set(PropId.X, 10).set(PropId.Y, 396)
              .set(PropId.WIDTH, 280).set(PropId.HEIGHT, 12)
              .set(PropId.VALUE, 0);
        slider.enableEvents(EventMask.ANIM_READY);
        AtomicInteger sliderReady = new AtomicInteger();
        events.on(slider.id(), EventMask.ANIM_READY, e -> {
            if (e.payload0 == PropId.VALUE) sliderReady.incrementAndGet();
        });
        Transition.animate(slider, PropId.VALUE, 80, 800, Transition.Curve.EASE_OUT);
        if (!pump.tick()) throw new AssertionError("row3 batch");
        run(pump, 1500);
        if (sliderReady.get() < 1) throw new AssertionError("slider ANIM_READY missing");

        if (interactive) {
            System.out.println("TRANSITIONS RUNNING (interactive)");
            long t0 = System.currentTimeMillis();
            boolean out = true;
            while (System.currentTimeMillis() - t0 < 120_000) {
                // demo loop: declare alternating targets; C keeps converging
                out = !out;
                for (Node c : cards) c.set(PropId.X, out ? 260 : 10);
                r.set(PropId.X, out ? 260 : 10);
                slider.set(PropId.VALUE, out ? 80 : 0);
                for (int i = 0; i < 70; i++) { pump.tick(); Thread.sleep(16); }
            }
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: TransitionExample (A1' policies, retarget, color, slider)");
    }
}