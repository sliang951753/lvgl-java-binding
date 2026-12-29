package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.StateStore;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Batch 4.2: estimate-and-converge virtualization end-to-end. Row heights
 * are UNKNOWN to the index (HeightModel.estimated); each row reports its real height
 * via a synthetic SIZE_CHANGED event (the per-row measurement writeback). Asserts the
 * estimated index is selected, virtualization stays bounded, the running-mean estimate
 * converges toward the true mean, scrollToIndex mounts its target, and surviving rows
 * memo-skip on scroll.
 */
class LazyEstimatedHeightTest {

    private static final int COUNT = 2000, OVER = 2, VH = 240;
    private static int h(int i) { return 30 + (i % 3) * 20; }   // 30,50,70 (true mean 50)

    private static Host host(Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    private static Host listHost(LazyListController ctl) {
        return host(() -> El.box().width(320).height(VH).children(
                LazyList.column(ctl, COUNT, HeightModel.estimated(48), OVER, i -> i,
                        i -> El.box().key("rowbox-" + i).height(h(i))
                                .children(El.label().text("Row " + i)))));
    }

    private static EventRecord rec(int type, int code, int node, int p0, int p1) {
        ByteBuffer b = ByteBuffer.allocateDirect(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) type).putShort((short) code).putInt(node).putInt(1)
         .putInt(p0).putInt(p1).putLong(1L).putInt(0);
        return EventRecord.decode(b, 1)[0];
    }

    private static int viewport(Host h) { return h.node("lazy-viewport").id(); }
    private static void size(Host h) {
        h.frame(new EventRecord[]{ rec(EventRecord.TYPE_SIZE, 56, viewport(h), 320, VH) });
    }
    private static void scroll(Host h, int y) {
        h.frame(new EventRecord[]{ rec(EventRecord.TYPE_SCROLL, 15, viewport(h), 0, y) });
    }
    /** Simulate row i laying out at its real height (per-row SIZE_CHANGED writeback). */
    private static void measureRow(Host h, int i) {
        Node rb = h.node("rowbox-" + i);
        if (rb != null) h.frame(new EventRecord[]{ rec(EventRecord.TYPE_SIZE, 56, rb.id(), 320, h(i)) });
    }
    private static int countItems(String dump) {
        int n = 0, i = 0;
        while ((i = dump.indexOf("key=lazy-item-", i)) >= 0) { n++; i += 14; }
        return n;
    }

    @Test
    void estimatedIndexIsSelectedAndVirtualizes() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        assertTrue(ctl.heights instanceof EstimatedHeightIndex, "estimated model selects estimated index");
        String dump = h.dumpTree();
        int mounted = countItems(dump);
        assertTrue(mounted < 40, "2000 unknown-height rows must virtualize, mounted=" + mounted);
        assertTrue(dump.contains("key=lazy-item-0 "), "first item mounted");
        assertFalse(dump.contains("key=lazy-item-1000 "), "far item not mounted");
    }

    @Test
    void measurementConvergesEstimateTowardTrueMean() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        EstimatedHeightIndex hi = (EstimatedHeightIndex) ctl.heights;
        assertEquals(48, hi.estimate());                 // initial estimate, nothing measured
        long totalBefore = hi.totalHeight();
        for (int i = 0; i < 6; i++) measureRow(h, i);    // 30,50,70 x2 -> mean 50 (top rows mounted)
        assertEquals(50, hi.estimate(), "running mean converges to true mean 50");
        assertTrue(hi.measuredCount() > 0, "measurements cached");
        assertNotEquals(totalBefore, hi.totalHeight(), "total height re-estimated after measuring");
    }

    @Test
    void scrollToIndexMountsTarget() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        ctl.scrollToIndex(500);
        h.frame();
        int[] w = ctl.window.get();
        assertTrue(w[0] <= 500 && w[1] >= 500, "target row in window " + w[0] + ".." + w[1]);
        assertTrue(h.dumpTree().contains("key=lazy-item-500 "), "target mounted");
    }

    @Test
    void survivingRowsMemoSkipOnScroll() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        int skipsBefore = h.scopeSkipCount();
        scroll(h, 96);                                   // ~2 rows: window shifts, rows overlap
        assertTrue(h.scopeSkipCount() > skipsBefore, "surviving rows must memo-skip");
    }
}