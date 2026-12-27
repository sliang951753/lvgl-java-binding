package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.StateStore;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Batch 4.1: variable-height virtualization end-to-end. Rows cycle
 * 30/50/70px; a {@link HeightIndex} keeps scroll mapping exact. Drives the
 * viewport with synthetic TYPE_SIZE / TYPE_SCROLL and asserts bounded mounted
 * nodes, exact window placement, Compose-style anchors, and scrollToIndex.
 */
class LazyVariableHeightTest {

    private static final int COUNT = 2000, OVER = 2, VH = 240;
    private static int h(int i) { return 30 + (i % 3) * 20; }   // 30,50,70

    private static final HeightModel MODEL = HeightModel.of(LazyVariableHeightTest::h);

    private static Host host(Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    private static Host listHost(LazyListController ctl) {
        return host(() -> El.box().width(320).height(VH).children(
                LazyList.column(ctl, COUNT, MODEL, OVER, i -> i,
                        i -> El.box().height(h(i)).children(El.label().text("Row " + i)))));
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
    private static int countItems(String dump) {
        int n = 0, i = 0;
        while ((i = dump.indexOf("key=lazy-item-", i)) >= 0) { n++; i += 14; }
        return n;
    }

    @Test
    void virtualizationBoundsMountedNodes() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        String dump = h.dumpTree();
        int mounted = countItems(dump);
        assertTrue(mounted < 40, "2000 variable rows must virtualize, mounted=" + mounted);
        assertTrue(dump.contains("key=lazy-item-0 "), "first item mounted");
        assertFalse(dump.contains("key=lazy-item-1000 "), "far item not mounted");
    }

    @Test
    void scrollPlacesExactVariableWindow() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        HeightIndex ref = new HeightIndex(MODEL, COUNT);
        long y = ref.prefixHeight(500);                 // top of row 500
        scroll(h, (int) y);
        String dump = h.dumpTree();
        assertTrue(dump.contains("key=lazy-item-500 "), "window top mounted");
        assertFalse(dump.contains("key=lazy-item-0 "), "old top unmounted");
        assertEquals(500, ctl.firstVisibleIndex(), "anchor index exact");
        assertEquals(0, ctl.firstVisibleItemScrollOffset(), "anchored at row top");
        // A pixel offset inside row 500 reports the intra-row scroll offset.
        scroll(h, (int) y + 10);
        assertEquals(500, ctl.firstVisibleIndex());
        assertEquals(10, ctl.firstVisibleItemScrollOffset());
    }

    @Test
    void scrollToIndexMountsTargetExactly() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        ctl.scrollToIndex(750);
        h.frame();                                      // reconcile the window State change
        int[] w = ctl.window.get();
        assertTrue(w[0] <= 750 && w[1] >= 750, "target row in window " + w[0] + ".." + w[1]);
        String dump = h.dumpTree();
        assertTrue(dump.contains("key=lazy-item-750 "), "target mounted");
        // Simulate the native scroll landing at the target offset.
        HeightIndex ref = new HeightIndex(MODEL, COUNT);
        scroll(h, (int) ref.prefixHeight(750));
        assertEquals(750, ctl.firstVisibleIndex());
    }

    @Test
    void microScrollWithinTallRowDoesNotReconcile() {
        LazyListController ctl = new LazyListController();
        Host h = listHost(ctl);
        h.frame();
        size(h);
        HeightIndex ref = new HeightIndex(MODEL, COUNT);
        long y = ref.prefixHeight(300);
        scroll(h, (int) y);                             // row 300 height = 30+(300%3)*20 = 30
        int rendersBefore = h.renderCount();
        scroll(h, (int) y + 5);                         // still inside row 300
        assertEquals(rendersBefore, h.renderCount(),
                "micro-scroll within a row must not reconcile");
    }
}