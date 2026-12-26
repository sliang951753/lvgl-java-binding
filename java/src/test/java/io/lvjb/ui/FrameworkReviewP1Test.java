package io.lvjb.ui;

import io.lvjb.runtime.BatchWriter;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** P1 tests: wire VT_UNSET, skippable El.memo, Remember.rememberValue + pruning,
 *  unified post-reconcile Effects commit + LIFO disposal + same-frame state flush. */
class FrameworkReviewP1Test {

    @Test void unsetEncodesZeroPayloadBytes() {
        State<Boolean> tinted = State.of(true);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.box().applyIf(tinted.get(), e -> e.bgColor(0xFFFF0000)));
        host.frame();

        tinted.set(false);
        ByteBuffer batch = host.frame();
        assertNotNull(batch);
        byte[] wire = RuntimePump.wireBytes(batch);
        // Header 16 + OP_UPDATE(1) + id(4) + count(2) + prop(2) + VT_UNSET(1) = 26 bytes
        assertEquals(26, wire.length);
        assertEquals(BatchWriter.OP_UPDATE, wire[16]);
        assertEquals(PropId.BG_COLOR, (wire[23] & 0xFF) | ((wire[24] & 0xFF) << 8));
        assertEquals(BatchWriter.VT_UNSET, wire[25]);
    }

    @Test void memoSkipsWhenDepKeyAndContextUnchanged() {
        State<Integer> parentTick = State.of(0);
        State<String> childInput = State.of("a");
        AtomicInteger childRenders = new AtomicInteger();

        Host host = new Host(new StateStore(), new EventDispatcher(), () -> {
            int p = parentTick.get();
            String dep = childInput.get();
            return El.column().children(
                    El.label().text("p=" + p),
                    El.memo(dep, () -> {
                        childRenders.incrementAndGet();
                        return El.label().text("c=" + dep);
                    }));
        });

        host.frame();
        assertEquals(1, childRenders.get());

        // Parent re-renders, child dep unchanged -> memo skipped
        parentTick.set(1);
        host.frame();
        assertEquals(1, childRenders.get());

        // Child dep changes -> memo re-runs
        childInput.set("b");
        host.frame();
        assertEquals(2, childRenders.get());
    }

    @Test void memoRerunsWhenCompositionLocalChanges() {
        State<Theme> theme = State.of(Theme.LIGHT);
        AtomicInteger childRenders = new AtomicInteger();

        Host host = new Host(new StateStore(), new EventDispatcher(), () ->
                ThemeScope.provide(theme.get(), () ->
                        El.memo("const-dep", () -> {
                            childRenders.incrementAndGet();
                            return El.label().textColor(ThemeScope.current().text);
                        })));

        host.frame();
        assertEquals(1, childRenders.get());

        theme.set(Theme.DARK);
        host.frame();
        assertEquals(2, childRenders.get());
    }

    @Test void rememberValueRecomputesOnDepChangeAndPrunesStaleSlots() {
        State<Integer> key = State.of(1);
        State<Boolean> branch = State.of(true);
        AtomicInteger computeCount = new AtomicInteger();
        AtomicInteger branchInitCount = new AtomicInteger();
        String[] last = new String[1];

        Host host = new Host(new StateStore(), new EventDispatcher(), () -> El.scope(() -> {
            int k = key.get();
            last[0] = Remember.rememberValue(k, () -> {
                computeCount.incrementAndGet();
                return "val-" + k;
            });
            if (branch.get()) {
                Remember.remember("cond-slot", () -> {
                    branchInitCount.incrementAndGet();
                    return "x";
                });
            }
            return El.label().text(last[0]);
        }));

        host.frame();
        assertEquals("val-1", last[0]);
        assertEquals(1, computeCount.get());
        assertEquals(1, branchInitCount.get());

        // Toggle branch off -> cond-slot pruned; rememberValue dep unchanged -> not recomputed
        branch.set(false);
        host.frame();
        assertEquals(1, computeCount.get());

        // Toggle branch back on -> cond-slot re-initialized (proves pruning happened)
        branch.set(true);
        host.frame();
        assertEquals(2, branchInitCount.get());

        // Change depKey -> rememberValue recomputes
        key.set(2);
        host.frame();
        assertEquals("val-2", last[0]);
        assertEquals(2, computeCount.get());
    }

    @Test void effectsDisposeInLifoOrderAndStateMutationRendersSameFrame() {
        List<String> log = new ArrayList<>();
        State<String> label = State.of("init");

        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> {
            Effects.disposableEffect(() -> {
                log.add("enter-1");
                return () -> log.add("exit-1");
            });
            Effects.disposableEffect(() -> {
                log.add("enter-2");
                return () -> log.add("exit-2");
            });
            Effects.launchedEffect(() -> label.set("loaded"));
            return El.label().text(label.get());
        });

        // Single frame() should both run launchedEffect AND reflect "loaded" immediately
        host.frame();
        assertEquals("loaded", host.rootNode().get(PropId.TEXT));
        assertEquals(List.of("enter-1", "enter-2"), log);

        // dispose() tears down in LIFO order
        host.dispose();
        assertEquals(List.of("enter-1", "enter-2", "exit-2", "exit-1"), log);
    }
}
