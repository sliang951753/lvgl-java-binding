package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Perf review batch (docs/review-perf.md), items 1–3:
 *  1. El copy-on-SHARE builders (API/semantics unchanged, allocations cut)
 *  2. El.scope local sub-rendering boundaries
 *  3. StateStore incremental dirty registry (byte-exact wire preserved)
 */
class PerfReviewTest {

    // --- item 1: copy-on-share semantics ---------------------------------

    @Test
    void builderChainMutatesInPlaceWhileOwned() {
        El a = El.label();
        El b = a.text("hi");
        El c = b.width(10);
        // exclusive chain: same instance all the way (zero copies)
        assertSame(a, b);
        assertSame(b, c);
        assertEquals("hi", c.props.get(PropId.TEXT));
        assertEquals(10, c.props.get(PropId.WIDTH));
    }

    @Test
    void sharedElIsFrozenAndBuilderCopies() {
        El base = El.label().text("base");
        El parent = El.box().children(base);      // base escapes -> frozen
        El derived = base.text("derived");        // must COPY, not mutate
        assertNotSame(base, derived);
        assertEquals("base", base.props.get(PropId.TEXT));
        assertEquals("derived", derived.props.get(PropId.TEXT));
        // the parent's view is untouched
        assertEquals("base", parent.children.get(0).props.get(PropId.TEXT));
    }

    @Test
    void freezeIsRecursiveThroughSubtrees() {
        El grand = El.label().text("g");
        El child = El.box().children(grand);
        El.box().children(child);                 // freezes child AND grand
        El derived = grand.text("changed");
        assertNotSame(grand, derived);
        assertEquals("g", grand.props.get(PropId.TEXT));
    }

    @Test
    void applyIfFreezesReceiverBeforeFn() {
        El base = El.label().text("x");
        El out = base.applyIf(true, e -> e.text("y"));
        assertEquals("y", out.props.get(PropId.TEXT));
        // applying again from the SAME base must not see "y"
        El out2 = base.applyIf(true, e -> e.width(5));
        assertEquals("x", out2.props.get(PropId.TEXT));
        assertEquals("x", base.props.get(PropId.TEXT));
    }

    @Test
    void commandsAppendWithoutLeakingAcrossBranches() {
        El base = El.label().command(PropId.CAL_PICK, 1);
        El parent = El.box().children(base);
        El derived = base.command(PropId.CAL_PICK, 2);
        assertEquals(1, base.commands.size());
        assertEquals(2, derived.commands.size());
        assertEquals(1, parent.children.get(0).commands.size());
    }

    @Test
    void handlerMapsCopyOnShare() {
        El.Handler h1 = () -> {};
        El.Handler h2 = () -> {};
        El base = El.button().onClicked(h1);
        El.box().children(base);
        El derived = base.onClicked(h2);
        assertSame(h1, base.handlers.get(1));
        assertSame(h2, derived.handlers.get(1));
    }

    // --- item 2: scoped sub-rendering -------------------------------------

    private Host host(java.util.function.Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    @Test
    void scopeIsolatesHighFrequencyStateFromRootRender() {
        State<Integer> gauge = State.of(0);
        State<Integer> other = State.of(0);
        int[] rootRuns = {0};
        Host h = host(() -> {
            rootRuns[0]++;
            other.get();                          // root reads `other` only
            return El.box().children(
                    El.label().text("static"),
                    El.box().scope(() -> El.label().text("g=" + gauge.get())));
        });
        h.frame();                                // mount
        assertEquals(1, rootRuns[0]);
        int scope0 = h.scopeRenderCount();
        assertEquals(1, scope0);

        gauge.set(42);                            // high-frequency cell
        ByteBuffer b = h.frame();
        assertNotNull(b, "gauge change must produce an UPDATE");
        assertEquals(1, rootRuns[0], "root render must NOT re-run");
        assertEquals(scope0 + 1, h.scopeRenderCount());

        // unchanged state: no work at all
        assertNull(h.frame());
        assertEquals(1, rootRuns[0]);
        assertEquals(scope0 + 1, h.scopeRenderCount());

        other.set(1);                             // root-level cell
        h.frame();
        assertEquals(2, rootRuns[0]);
    }

    @Test
    void scopeShrinkingReadsMustNotRedrawForever() {
        // regression family of review round 3: a scope whose read set
        // SHRINKS must unsubscribe cleanly (no stale pendingScopes entry)
        State<Boolean> show = State.of(true);
        State<Integer> tick = State.of(0);
        Host h = host(() -> El.box().scope(() ->
                show.get() ? El.label().text("t=" + tick.get())
                           : El.label().text("off")));
        h.frame();
        show.set(false);
        h.frame();                                // scope now reads only `show`
        int renders = h.scopeRenderCount();
        tick.set(1);                              // no longer subscribed
        assertNull(h.frame(), "unsubscribed cell must not dirty the scope");
        assertEquals(renders, h.scopeRenderCount());
        tick.set(2);
        assertNull(h.frame());
    }

    @Test
    void scopeChildTypeChangeRemountsInPlace() {
        State<Boolean> flip = State.of(false);
        Host h = host(() -> El.box().children(
                El.label().text("before"),
                El.box().scope(() -> flip.get()
                        ? El.button().text("B") : El.label().text("L")),
                El.label().text("after")));
        h.frame();
        assertEquals(3, h.store().nodeCount() - 1); // root + 3 (scope shell has no node)
        flip.set(true);
        assertNotNull(h.frame());
        // sibling order preserved: 'after' label still last child of root
        Node root = h.rootNode();
        assertEquals(3, root.children().size());
        assertEquals(WidgetType.LABEL, root.children().get(2).type());
        assertEquals(WidgetType.BUTTON, root.children().get(1).type());
    }

    @Test
    void keyedScopeShuffleReorders() {
        State<Boolean> swap = State.of(false);
        Host h = host(() -> {
            El a = El.box().key("a").scope(() -> El.label().text("A"));
            El b = El.box().key("b").scope(() -> El.label().text("B"));
            return El.box().children(swap.get() ? new El[]{b, a} : new El[]{a, b});
        });
        h.frame();
        Node root = h.rootNode();
        Node first = root.children().get(0);
        swap.set(true);
        assertNotNull(h.frame());
        assertSame(first, root.children().get(1), "keyed scope shells keep node identity");
    }

    @Test
    void nestedScopesIsolateFromEachOther() {
        State<Integer> inner = State.of(0);
        State<Integer> outer = State.of(0);
        int[] outerRuns = {0}, innerRuns = {0};
        Host h = host(() -> El.box().scope(() -> {
            outerRuns[0]++;
            return El.box().children(
                    El.label().text("o=" + outer.get()),
                    El.box().scope(() -> {
                        innerRuns[0]++;
                        return El.label().text("i=" + inner.get());
                    }));
        }));
        h.frame();
        assertEquals(1, outerRuns[0]);
        assertEquals(1, innerRuns[0]);
        inner.set(1);
        assertNotNull(h.frame());
        assertEquals(1, outerRuns[0], "inner scope must not dirty the outer one");
        assertEquals(2, innerRuns[0]);
        outer.set(1);
        h.frame();
        assertEquals(2, outerRuns[0]);
        // outer re-run rebuilds the inner supplier lambda (captured locals
        // may differ), so the inner scope re-runs too — same rule as C4b
        // canvas lambdas. Isolation is one-way: inner dirt stays inner.
        assertEquals(3, innerRuns[0]);
    }

    // --- item 3: incremental dirty registry -------------------------------

    @Test
    void largeIdleTreeCollectsNothingAndStaysCheap() {
        StateStore s = new StateStore();
        Node root = s.create(WidgetType.OBJ, null);
        for (int i = 0; i < 500; i++) {
            Node n = s.create(WidgetType.LABEL, root);
            n.set(PropId.TEXT, "n" + i);
        }
        assertNotNull(s.collectDiff());
        assertFalse(s.hasPendingChanges());
        assertNull(s.collectDiff());
        // one dirty node among 501: still exactly one UPDATE
        s.get(300).set(PropId.TEXT, "changed");
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        assertEquals(1, b.getShort(6), "op count");
        assertNull(s.collectDiff());
    }

    @Test
    void updateOrderIsIdOrderRegardlessOfDirtyOrder() {
        // byte-exactness with the old full-scan schedule: nodes dirtied in
        // REVERSE id order must still emit UPDATEs in ascending id order
        StateStore s = new StateStore();
        Node a = s.create(WidgetType.LABEL, null);
        Node b = s.create(WidgetType.LABEL, null);
        Node c = s.create(WidgetType.LABEL, null);
        s.collectDiff();
        c.set(PropId.X, 3);
        a.set(PropId.X, 1);
        b.set(PropId.X, 2);
        ByteBuffer buf = s.collectDiff();
        assertNotNull(buf);
        byte[] bytes = new byte[buf.remaining()];
        buf.get(bytes);
        java.nio.ByteBuffer w = java.nio.ByteBuffer.wrap(bytes)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        w.position(16);                            // skip header
        int[] ids = new int[3];
        for (int i = 0; i < 3; i++) {
            assertEquals(2, w.get() & 0xFF, "OP_UPDATE");
            ids[i] = w.getInt();
            int count = w.getShort() & 0xFFFF;
            assertEquals(1, count);
            w.getShort(); w.get(); w.getInt();     // propId, vt, value
        }
        assertArrayEquals(new int[]{a.id(), b.id(), c.id()}, ids);
    }

    @Test
    void syncFromNativeWithdrawsPendingWithoutGhostBatch() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.SLIDER, null);
        s.collectDiff();
        n.set(PropId.VALUE, 50);                   // pending UPDATE
        io.lvjb.runtime.NodeSync.sync(n, PropId.VALUE, 50);  // native truth
        assertFalse(s.hasPendingChanges(), "withdrawn write must not emit");
        assertNull(s.collectDiff());
    }

    @Test
    void commandOnlyDirtyStillEmits() {
        StateStore s = new StateStore();
        Node n = s.create(WidgetType.OBJ, null);
        s.collectDiff();
        n.command(PropId.CAL_PICK, 1);
        assertNotNull(s.collectDiff(), "commands ride dirtyProps only");
        assertNull(s.collectDiff());
    }

    // --- regression: prop DECLARATION ORDER must survive copy-on-share ----
    // The perf batch swapped LinkedHashMap -> HashMap for the props map.
    // Wire UPDATEs iterate that map, and some props are ORDER-SENSITIVE:
    // STYLE_CLEAR wipes everything declared BEFORE it (lesson 87), so a
    // hash-shuffled emission silently drops local props and collapses the
    // layout. Both the in-place map and the frozen-copy upgrade must keep
    // insertion order.

    @Test
    void propDeclarationOrderSurvivesInPlaceChain() {
        El e = El.box()
                .prop(PropId.STYLE_CLEAR, PropId.SELECTOR_ALL)
                .prop(PropId.WIDTH, 100)
                .prop(PropId.HEIGHT, 50)
                .prop(PropId.BG_COLOR, io.lvjb.runtime.Color.of(0xFF112233));
        assertArrayEquals(
                new int[]{PropId.STYLE_CLEAR, PropId.WIDTH, PropId.HEIGHT, PropId.BG_COLOR},
                e.props.keySet().stream().mapToInt(Integer::intValue).toArray());
    }

    @Test
    void propDeclarationOrderSurvivesFrozenCopy() {
        El base = El.box()
                .prop(PropId.STYLE_CLEAR, PropId.SELECTOR_ALL)
                .prop(PropId.WIDTH, 100);
        El parent = El.box().children(base);      // freeze base
        El derived = base.prop(PropId.HEIGHT, 50) // frozen -> copy upgrade
                .prop(PropId.BG_COLOR, io.lvjb.runtime.Color.of(0xFF112233));
        assertNotSame(base, derived);
        assertArrayEquals(
                new int[]{PropId.STYLE_CLEAR, PropId.WIDTH, PropId.HEIGHT, PropId.BG_COLOR},
                derived.props.keySet().stream().mapToInt(Integer::intValue).toArray());
        // the parent's frozen view keeps its own order too
        assertArrayEquals(
                new int[]{PropId.STYLE_CLEAR, PropId.WIDTH},
                parent.children.get(0).props.keySet().stream().mapToInt(Integer::intValue).toArray());
    }
}