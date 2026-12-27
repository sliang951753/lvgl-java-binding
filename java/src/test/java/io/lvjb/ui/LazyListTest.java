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
 * Plan v2 Phase 2 Batch 2.1: LazyColumn virtualization. Pure Java — drives the
 * viewport with synthetic TYPE_SIZE / TYPE_SCROLL records and asserts against
 * Host.dumpTree() / scopeSkipCount / renderCount. 10,000 items, only the
 * visible window + overscan mount; boundary scrolls memo-skip middle rows;
 * pixel micro-scrolls trigger no reconcile.
 */
class LazyListTest {

    private static final int COUNT = 10000, H = 40, OVER = 2, VH = 240;

    private static Host host(Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    private static Host listHost() {
        return host(() -> El.box().width(320).height(VH).children(
                El.lazyColumn(COUNT, H, OVER, i -> i,
                        i -> El.box().height(H).children(El.label().text("Item " + i)))));
    }

    private static EventRecord rec(int type, int code, int node, int p0, int p1) {
        ByteBuffer b = ByteBuffer.allocateDirect(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) type).putShort((short) code).putInt(node).putInt(1)
         .putInt(p0).putInt(p1).putLong(1L).putInt(0);
        return EventRecord.decode(b, 1)[0];
    }

    private static int viewport(Host h) {
        return h.node("lazy-viewport").id();
    }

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
        Host h = listHost();
        h.frame();
        size(h);
        String dump = h.dumpTree();
        int mounted = countItems(dump);
        int visible = VH / H;                       // 6
        assertTrue(mounted <= visible + 2 * OVER + 1,
                "mounted " + mounted + " must be ~visible+2*overscan");
        assertTrue(mounted < 100, "10000 items must virtualize, mounted=" + mounted);
        assertTrue(dump.contains("key=lazy-item-0 "), "first item mounted");
        assertFalse(dump.contains("key=lazy-item-5000 "), "far item not mounted");
    }

    @Test
    void scrollMountsOnlyTheWindow() {
        Host h = listHost();
        h.frame();
        size(h);
        scroll(h, 4000);                            // top row index 100
        String dump = h.dumpTree();
        assertTrue(dump.contains("key=lazy-item-100 "), "window top mounted");
        assertTrue(dump.contains("key=lazy-item-108 "), "window bottom mounted");
        assertFalse(dump.contains("key=lazy-item-0 "), "old top unmounted");
        assertFalse(dump.contains("key=lazy-item-5000 "), "far item still absent");
        assertTrue(countItems(dump) <= VH / H + 2 * OVER + 1);
    }

    @Test
    void boundaryScrollMemoSkipsMiddleRows() {
        Host h = listHost();
        h.frame();
        size(h);
        scroll(h, 4000);                            // window [98,108]
        int skipsBefore = h.scopeSkipCount();
        scroll(h, 4040);                            // one row down -> [99,109]
        assertTrue(h.scopeSkipCount() > skipsBefore,
                "surviving middle rows must memo-skip");
        String dump = h.dumpTree();
        assertTrue(dump.contains("key=lazy-item-109 "), "new bottom row mounts");
        assertTrue(dump.contains("key=lazy-item-100 "), "middle row survives");
        assertFalse(dump.contains("key=lazy-item-98 "), "old top row unmounts");
    }

    @Test
    void microScrollTriggersNoReconcile() {
        Host h = listHost();
        h.frame();
        size(h);
        scroll(h, 4000);                            // window [98,108]
        int rendersBefore = h.renderCount();
        scroll(h, 4010);                            // same row boundary -> same window
        assertEquals(rendersBefore, h.renderCount(),
                "pixel micro-scroll within a row must not reconcile");
    }
}
