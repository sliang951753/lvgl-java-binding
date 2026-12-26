package io.lvjb.examples;

import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.Effects;
import io.lvjb.ui.El;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Remember;
import io.lvjb.ui.State;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Declarative framework v2 (P0-P2): demonstrates and asserts:
 * - {@link HostPump} (try-with-resources loop + clean LIFO disposal on close)
 * - {@code LVJB_VT_UNSET} conditional styling revert via {@link El#applyIf}
 * - {@link El#memo} downward scope skipping
 * - {@link State#derived} equality short-circuiting
 * - {@link Remember#rememberValue} key-invalidated memoization
 * - {@link El#when} conditional children (no dummy placeholder boxes)
 * - Two-way {@link State} bindings ({@link El#slider(State)}, {@link El#switchBox(State)})
 * - Unified post-commit {@link Effects} + LIFO cleanup order
 */
public final class DeclarativeV2Example {

    public static void main(String[] args) {
        NativeBridge.loadLibrary();
        NativeBridge.start(360, 260, "lvjb declarative v2");

        State<Integer> parentTick = State.of(0);
        State<Integer> count = State.of(11);
        State<Boolean> isBig = State.derived(() -> count.get() > 10);
        State<String> memoKey = State.of("v1");
        State<Boolean> highlight = State.of(true);
        State<Boolean> showDetails = State.of(false);
        State<Integer> volume = State.of(40);
        State<Boolean> muted = State.of(false);
        State<String> status = State.of("booting");

        AtomicInteger memoRenders = new AtomicInteger();
        AtomicInteger memoComputes = new AtomicInteger();
        List<String> effectLog = new ArrayList<>();

        El badge = El.label().textColor(0xFF404040).freeze();

        try (HostPump pump = new HostPump(() -> {
            Effects.disposableEffect(() -> {
                effectLog.add("enter-1");
                return () -> effectLog.add("exit-1");
            });
            Effects.disposableEffect(() -> {
                effectLog.add("enter-2");
                return () -> effectLog.add("exit-2");
            });
            Effects.launchedEffect(() -> status.set("ready"));

            String mk = memoKey.get();
            return El.column(8).width(360).height(260).padAll(12).children(
                    badge.text("tick=" + parentTick.get() + " status=" + status.get()).key("hdr"),
                    El.box().key("card").width(320).height(44).padAll(8).radius(6)
                            .applyIf(highlight.get(), e -> e.bgColor(0xFFE53935))
                            .children(badge.text("big=" + isBig.get())),
                    El.scope("memo", mk, () -> {
                        memoRenders.incrementAndGet();
                        String computed = Remember.rememberValue(mk, () -> {
                            memoComputes.incrementAndGet();
                            return "memo:" + mk;
                        });
                        return El.label().text(computed);
                    }),
                    El.when(showDetails.get(), () -> El.label().key("details").text("extra details")),
                    El.row(12).key("controls").children(
                            El.slider(volume).key("vol").width(180).minValue(0).maxValue(100),
                            El.switchBox(muted).key("mute")));
        })) {
            // 1) Initial mount: launchedEffect updates status in the SAME frame
            pump.tick();
            if (!"ready".equals(status.get()))
                throw new AssertionError("launchedEffect must flush same frame");
            int baseNodes = pump.store().nodeCount();
            if (memoRenders.get() != 1 || memoComputes.get() != 1)
                throw new AssertionError("memo should run once on mount");

            // 2) Derived equality short-circuit: 11 -> 12 keeps isBig == true
            int rendersBefore = pump.host().renderCount();
            count.set(12);
            if (pump.tick())
                throw new AssertionError("equal derived output must not emit a batch");
            if (pump.host().renderCount() != rendersBefore)
                throw new AssertionError("equal derived output must not re-render");

            // 3) Downward El.memo skip: parentTick changes, memoKey unchanged
            parentTick.set(1);
            pump.tick();
            if (memoRenders.get() != 1)
                throw new AssertionError("El.memo must skip when depKey unchanged");

            // 4) Change memoKey -> El.memo + rememberValue recompute
            memoKey.set("v2");
            pump.tick();
            if (memoRenders.get() != 2 || memoComputes.get() != 2)
                throw new AssertionError("El.memo must re-run on depKey change");

            // 5) VT_UNSET: removing applyIf(highlight) unsets local BG_COLOR
            highlight.set(false);
            pump.tick();
            if (pump.host().node("card").get(PropId.BG_COLOR) != null)
                throw new AssertionError("applyIf(false) must unset BG_COLOR");

            // 6) El.when: conditional child mounts/unmounts without dummy box
            showDetails.set(true);
            pump.tick();
            if (pump.store().nodeCount() != baseNodes + 1)
                throw new AssertionError("El.when(true) should mount 1 node");
            showDetails.set(false);
            pump.tick();
            if (pump.store().nodeCount() != baseNodes)
                throw new AssertionError("El.when(false) should unmount cleanly");
        }

        // 7) HostPump.close() disposed effects in LIFO order
        if (!List.of("enter-1", "enter-2", "exit-2", "exit-1").equals(effectLog))
            throw new AssertionError("expected LIFO effect disposal, got: " + effectLog);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: DeclarativeV2Example (HostPump, VT_UNSET, El.memo, derived short-circuit, El.when, LIFO dispose)");
    }
}
