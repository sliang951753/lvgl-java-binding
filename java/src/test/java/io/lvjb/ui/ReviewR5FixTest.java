package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review r5 lifecycle fixes (Plan v2 Phase 0 Batch 0.1). Pure Java, no native
 * library needed:
 *  1. A root-type switch must NOT clear the top-level renderFn's Composition
 *     (its Remember slots belong to the renderFn, not the old root subtree;
 *     stale slots are pruned by commitEffects/touchedSlots).
 *  2. Positional reconcile that replaces a child's wire type mid-list must
 *     reorder the fresh LVGL node into its Java slot (mount appends at end).
 *  3. Host.dispose() must drain the exit-animation queue, including orphaned
 *     exiting roots (a root that itself exited on a type switch is not a
 *     descendant of the new root, so cancelSubtree alone leaks it).
 */
class ReviewR5FixTest {

    private static Host host(StateStore store, java.util.function.Supplier<El> fn) {
        return new Host(store, new EventDispatcher(), fn);
    }

    private static byte[] opaPolicy(int durMs) {
        return Transition.of(PropId.OPA, durMs, Transition.Curve.EASE_OUT);
    }

    // --- 1. root-type switch preserves renderFn-level Remember -------------

    @Test
    @SuppressWarnings("unchecked")
    void rootTypeSwitchPreservesRenderFnRemember() {
        StateStore store = new StateStore();
        State<Integer> mode = State.of(0);
        State<Integer> tick = State.of(0);
        State<Integer>[] cap = new State[1];
        Host h = host(store, () -> {
            // Top-level remember lives in rootComposition (the renderFn's own
            // composition), independent of whichever root type is produced.
            State<Integer> ctr = Remember.remember(() -> State.of(0));
            cap[0] = ctr;
            tick.get();                             // re-render trigger (same root)
            if (mode.get() == 0) {
                return El.box().children(El.label().text("A"));
            }
            return El.label().text("B");
        });
        h.frame();                                  // mount box root
        assertEquals(0, cap[0].get());
        cap[0].set(42);                             // persist renderFn-level state
        mode.set(1);                                // box -> label root switch
        h.frame();                                  // (bug clears rootComposition here)
        tick.set(1);                                // re-render the SAME (label) root
        h.frame();
        assertEquals(42, cap[0].get(),
                "renderFn-level Remember must survive a root-type switch");
    }

    // --- 2. positional type replacement keeps LVGL child order -------------

    @Test
    void positionalTypeReplacementKeepsChildOrder() {
        StateStore store = new StateStore();
        State<Integer> mid = State.of(0);
        Host h = host(store, () -> {
            El middle = mid.get() == 0
                    ? El.label().text("b")
                    : El.box().width(10).height(10);
            return El.box().children(El.label().text("a"), middle, El.label().text("c"));
        });
        h.frame();
        Node root = h.rootNode();
        assertEquals(3, root.children().size());

        mid.set(1);                                 // replace index 1 label -> box
        h.frame();
        List<Node> kids = root.children();
        assertEquals(3, kids.size(), "still three children");
        // The fresh box must sit at index 1 (not appended at the end), and the
        // trailing "c" label must remain at index 2.
        assertEquals(Integer.valueOf(10), kids.get(1).get(PropId.WIDTH),
                "fresh box must occupy slot 1 after reorder");
        assertEquals("c", kids.get(2).get(PropId.TEXT),
                "trailing label must stay at slot 2");
        assertEquals("a", kids.get(0).get(PropId.TEXT));
    }

    // --- 3. dispose drains orphaned exiting roots --------------------------

    @Test
    void disposeDrainsOrphanedExitingRoot() {
        StateStore store = new StateStore();
        State<Integer> mode = State.of(0);
        Host h = host(store, () -> {
            if (mode.get() == 0) {
                return El.box().transition(opaPolicy(300))
                        .children(El.label().text("A"));
            }
            return El.label().text("B");
        });
        h.frame();                                  // mount box root (with exit policy)
        int oldRootId = h.rootNode().id();
        mode.set(1);                                // root switch: old root exits
        h.frame();
        assertNotNull(store.get(oldRootId), "old root kept alive while exiting");
        assertNotEquals(oldRootId, h.rootNode().id(), "new root is current");

        h.dispose();
        // dispose marks nodes deleted + forgets listeners; the wire DELETEs
        // drain on the next collectDiff (dispose itself submits no frame).
        store.collectDiff();
        assertEquals(0, store.nodeCount(),
                "dispose must drain the exit queue incl. the orphaned exiting root");
    }
}
