package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review round 4 correctness batch (docs/review-audit-gemini.md follow-up):
 *  - nested El.scope directly returning another scope (topNode / updateScope)
 *  - scope double-render when root render and scope dirt coincide in a frame
 *  - El copy-on-share named-reuse trap (silent data corruption -> fail fast)
 */
class ReviewFixTest {

    private Host host(java.util.function.Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    // --- P1: directly-nested scopes (outer scope returns an inner scope) ---

    @Test
    void directlyNestedScopeRootNodeResolves() {
        Host h = host(() -> El.scope(() ->
                El.scope(() -> El.label().text("deep"))));
        h.frame();
        Node r = h.rootNode();          // topNode must recurse through shells
        assertNotNull(r, "rootNode through nested scope shells");
        assertEquals(WidgetType.LABEL, r.type());
        assertEquals("deep", r.get(io.lvjb.runtime.PropId.TEXT));
    }

    @Test
    void keyedNestedScopeShuffleDoesNotNpe() {
        State<Boolean> swap = State.of(false);
        Host h = host(() -> {
            El a = El.scope("a", () ->
                    El.scope(() -> El.label().text("A")));
            El b = El.scope("b", () ->
                    El.scope(() -> El.label().text("B")));
            return El.box().children(swap.get() ? new El[]{b, a} : new El[]{a, b});
        });
        h.frame();
        Node first = h.rootNode().children().get(0);
        swap.set(true);
        assertNotNull(h.frame());       // keyed reorder calls topNode().reorder
        assertSame(first, h.rootNode().children().get(1));
    }

    @Test
    void nestedScopeSwitchingToPlainRemounts() {
        State<Boolean> nested = State.of(true);
        Host h = host(() -> El.scope(() -> nested.get()
                ? El.scope(() -> El.label().text("inner"))
                : El.label().text("plain")));
        h.frame();
        assertEquals(WidgetType.LABEL, h.rootNode().type());
        nested.set(false);
        assertNotNull(h.frame());       // updateScope: shell child -> plain
        assertEquals("plain", h.rootNode().get(io.lvjb.runtime.PropId.TEXT));
        nested.set(true);
        assertNotNull(h.frame());       // and back: plain -> shell child
        assertEquals("inner", h.rootNode().get(io.lvjb.runtime.PropId.TEXT));
    }

    // --- P1: scope must run ONCE when root render also touches it ----------

    @Test
    void scopeRunsOnceWhenRootAlsoDirty() {
        State<Integer> rootCell = State.of(0);
        State<Integer> scopeCell = State.of(0);
        int[] rootRuns = {0};
        Host h = host(() -> {
            rootRuns[0]++;
            return El.box().children(
                    El.label().text("r=" + rootCell.get()),
                    El.scope(() -> El.label().text("s=" + scopeCell.get())));
        });
        h.frame();
        int s0 = h.scopeRenderCount();
        rootCell.set(1);                // root dirty
        scopeCell.set(1);               // scope dirty — SAME frame
        assertNotNull(h.frame());
        assertEquals(2, rootRuns[0]);
        assertEquals(s0 + 1, h.scopeRenderCount(),
                "scope re-rendered by root reconcile must not run again in the scope pass");
    }

    // --- copy-on-share named-reuse trap: fail fast, never silent -----------

    @Test
    void reusedElAmongSiblingsThrows() {
        El base = El.label().text("base");
        // Java evaluates args before children() freezes them: both builder
        // calls mutate the SAME owned base in place -> identical reference.
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> El.box().children(base.text("A"), base.text("B")));
        assertTrue(ex.getMessage().contains("copy"), "must point at El.copy(): " + ex.getMessage());
    }
}
