package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.StateStore;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Phase 1 Batch 1.1: Host.dumpTree() inspector + scopeSkipCount.
 * Pure Java; quantifies mounted nodes and El.memo skip rate (the metrics
 * Phase 2 virtualization will assert against).
 */
class DumpTreeTest {

    private static Host host(java.util.function.Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    @Test
    void dumpTreeShowsNodesKeysIdsAndCounters() {
        Host h = host(() -> El.box().key("root").children(
                El.label().key("a").text("A"),
                El.label().key("b").text("B")));
        h.frame();
        String dump = h.dumpTree();
        assertTrue(dump.contains("renders=1"), dump);
        assertTrue(dump.contains("key=root"), dump);
        assertTrue(dump.contains("key=a"), dump);
        assertTrue(dump.contains("key=b"), dump);
        assertTrue(dump.contains("id="), dump);
    }

    @Test
    void memoHitIncrementsScopeSkipCount() {
        State<Integer> tick = State.of(0);
        int[] childRenders = {0};
        Host h = host(() -> El.box().children(
                El.memo("stable", () -> {
                    childRenders[0]++;
                    return El.label().text("child");
                }),
                El.label().text("t=" + tick.get())));
        h.frame();
        assertEquals(1, childRenders[0]);
        assertEquals(0, h.scopeSkipCount());

        tick.set(1);                       // parent re-renders; memo dep unchanged
        h.frame();
        assertEquals(1, childRenders[0], "memo child must NOT re-run on a skip");
        assertEquals(1, h.scopeSkipCount());
        String dump = h.dumpTree();
        assertTrue(dump.contains("scopeSkips=1"), dump);
        assertTrue(dump.contains("[scope/memo]"), dump);
    }

    @Test
    void scopeDumpShowsSlotAndEffectCounts() {
        Host h = host(() -> El.scope("comp", () -> {
            Remember.remember(() -> State.of(0));
            Effects.disposableEffect(() -> { return () -> { }; });
            return El.label().text("x");
        }));
        h.frame();
        String dump = h.dumpTree();
        assertTrue(dump.contains("[scope] key=comp"), dump);
        assertTrue(dump.contains("slots=1"), dump);
        assertTrue(dump.contains("effects=1"), dump);
    }

    @Test
    void emptyHostDumpIsEmpty() {
        Host h = host(() -> El.box());
        assertTrue(h.dumpTree().contains("(empty)"));
    }
}
