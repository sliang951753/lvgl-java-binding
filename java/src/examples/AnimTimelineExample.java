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
 * Feature: A1' ANIM_TIMELINE — keyframe content + playback STATE.
 *
 * The timeline blob (prop 122) is CONTENT like a display list: installing
 * it does not play anything. Playback is ordinary state:
 *   ANIM_PLAY (123): 0 STOPPED (reset pose) | 1 PLAYING | 2 PAUSED
 *   ANIM_SEEK (124): scrub 0..65535 without changing play state
 *
 *   scene 1: staggered entrance — X 0->240 (600ms) while Y starts at 300ms
 *   scene 2: PAUSE freezes mid-flight, PLAY resumes; SEEK scrubs a pose
 *   scene 3: looping pulse (OPA 60<->255 via two entries, infinite repeat)
 *
 * Per-entry ANIM_READY (payload0 = PropId) + whole-timeline READY
 * (payload0 = 0) arrive through the event ring.
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.AnimTimelineExample
 * Interactive:  ANIM_TIMELINE_INTERACTIVE=1 ... (SDL, LVJB_SDL_ZOOM works)
 */
public final class AnimTimelineExample {

    private static final Color BG    = Color.rgb(0x12, 0x16, 0x22);
    private static final Color TXT   = Color.rgb(0x90, 0x9A, 0xB8);
    private static final Color BLUE  = Color.rgb(0x30, 0x80, 0xD0);
    private static final Color GREEN = Color.rgb(0x30, 0xB0, 0x60);
    private static final Color AMBER = Color.rgb(0xFF, 0xC1, 0x07);

    private static Node label(StateStore s, int x, int y, String t) {
        Node n = s.create(WidgetType.LABEL, null);
        n.set(PropId.TEXT, t).set(PropId.X, x).set(PropId.Y, y)
         .set(PropId.TEXT_COLOR, TXT);
        return n;
    }

    private static Node box(StateStore s, int y, Color c) {
        Node n = s.create(WidgetType.OBJ, null);
        n.set(PropId.X, 10).set(PropId.Y, y)
         .set(PropId.WIDTH, 44).set(PropId.HEIGHT, 44)
         .set(PropId.BG_COLOR, c).set(PropId.RADIUS, 8);
        n.enableEvents(EventMask.ANIM_READY | EventMask.ANIM_CANCEL);
        return n;
    }

    private static void run(RuntimePump pump, int ms) throws InterruptedException {
        for (int t = 0; t < ms; t += 16) {
            pump.tick();
            Thread.sleep(16);
        }
    }

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("ANIM_TIMELINE_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "A1': anim timeline");

        StateStore store = new StateStore();
        EventDispatcher events = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, events, 16);

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480).set(PropId.BG_COLOR, BG);
        label(store, 10, 6, "A1': keyframe timelines");

        // ---- scene 1: staggered entrance (content first, then PLAY)
        label(store, 10, 30, "staggered entrance: X now, Y at +300ms");
        Node a = box(store, 50, BLUE);
        AtomicInteger readyX = new AtomicInteger(), readyY = new AtomicInteger(),
                      readyTl = new AtomicInteger();
        events.on(a.id(), EventMask.ANIM_READY, e -> {
            if (e.payload0 == PropId.X) readyX.incrementAndGet();
            else if (e.payload0 == PropId.Y) readyY.incrementAndGet();
            else if (e.payload0 == 0) readyTl.incrementAndGet();
        });
        Transition.timeline(a, Transition.timeline()
                .add(0,   PropId.X, Transition.Curve.EASE_OUT, 10, 240, 600)
                .add(300, PropId.Y, Transition.Curve.EASE_OUT, 50, 120, 500)
                .build());
        if (!pump.tick()) throw new AssertionError("content batch");
        run(pump, 150);                        // content alone must NOT play
        if (a.getInt(PropId.X, -1) != 10) throw new AssertionError("content played?!");
        Transition.play(a, Transition.PLAYING);
        if (!pump.tick()) throw new AssertionError("play batch");
        run(pump, 1000);
        if (readyX.get() < 1 || readyY.get() < 1 || readyTl.get() < 1)
            throw new AssertionError("READY events missing: x=" + readyX
                    + " y=" + readyY + " tl=" + readyTl);

        // ---- scene 2: pause / resume / scrub
        label(store, 10, 180, "pause freezes; seek scrubs a pose");
        Node b = box(store, 200, GREEN);
        Transition.timeline(b, Transition.timeline()
                .add(0, PropId.X, Transition.Curve.LINEAR, 10, 240, 2000)
                .build());
        Transition.play(b, Transition.PLAYING);
        if (!pump.tick()) throw new AssertionError("scene2 batch");
        run(pump, 500);
        Transition.play(b, Transition.PAUSED);
        if (!pump.tick()) throw new AssertionError("pause batch");
        run(pump, 300);                        // frozen: nothing moves
        Transition.seek(b, 0x8000);            // scrub to 50% without playing
        if (!pump.tick()) throw new AssertionError("seek batch");
        run(pump, 100);
        Transition.play(b, Transition.PLAYING); // resume from scrub position
        if (!pump.tick()) throw new AssertionError("resume batch");
        run(pump, 1300);
        Transition.play(b, Transition.STOPPED); // reset pose to from-value
        if (!pump.tick()) throw new AssertionError("stop batch");

        // ---- scene 3: infinite looping pulse
        label(store, 10, 268, "looping pulse (infinite repeat)");
        Node c = box(store, 288, AMBER);
        Transition.timeline(c, Transition.timeline()
                .add(0,   PropId.OPA, Transition.Curve.EASE_IN_OUT, 255, 60, 500)
                .add(500, PropId.OPA, Transition.Curve.EASE_IN_OUT, 60, 255, 500)
                .loop(0xFFFF)
                .build());
        Transition.play(c, Transition.PLAYING);
        if (!pump.tick()) throw new AssertionError("loop batch");
        run(pump, 2200);                       // > 2 full cycles

        if (interactive) {
            System.out.println("ANIM TIMELINE RUNNING (interactive)");
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 120_000) {
                // replay scene 1 every few seconds; pulse keeps looping
                Transition.play(a, Transition.STOPPED);
                if (!pump.tick()) throw new AssertionError("replay stop");
                Transition.play(a, Transition.PLAYING);
                if (!pump.tick()) throw new AssertionError("replay play");
                run(pump, 3000);
            }
        }

        // deleting a node mid-play must be safe (C forgets anims first)
        store.delete(c);
        if (!pump.tick()) throw new AssertionError("delete batch");
        run(pump, 200);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: AnimTimelineExample (stagger, pause/seek, loop)");
    }
}