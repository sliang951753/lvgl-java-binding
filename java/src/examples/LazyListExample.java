package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.LazyList;
import io.lvjb.ui.LazyListController;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: Plan v2 Phase 2 Batch 2.1 — LazyColumn virtualized scrolling.
 *
 * 10,000 fixed-height rows; only the visible window + overscan mount. Drives
 * real LVGL inertial scrolling and LazyListController.scrollToIndex (the
 * existing SCROLL_TO command). Asserts the mounted node count stays bounded
 * (via Host.dumpTree) and that scrolling to a far index mounts that window.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class LazyListExample {

    private static final int COUNT = 10000, H = 40, OVER = 2;

    private static El row(int i) {
        return El.box().key("row" + i).width(320).height(H).padAll(6)
                .bgColor((i % 2 == 0) ? 0xFFFFFFFF : 0xFFF0F0F5)
                .children(El.label().text("Item " + i));
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "lazy-list");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        LazyListController ctl = new LazyListController();

        Host host = new Host(store, dispatcher, () ->
                El.box().width(320).height(480).bgColor(0xFFE8E8ED)
                        .children(LazyList.column(ctl, COUNT, H, OVER, i -> i, LazyListExample::row)));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));                       // mount
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(3); }

        int mounted = countItems(host.dumpTree());
        if (mounted >= 100) throw new AssertionError("must virtualize, mounted=" + mounted);
        if (mounted > 480 / H + 2 * OVER + 2)
            throw new AssertionError("mounted " + mounted + " exceeds visible+overscan budget");

        // scroll far down via the controller (SCROLL_TO command)
        ctl.scrollToIndex(5000);
        submit(host.frame(null));
        for (int i = 0; i < 40; i++) { pump(host, eventBuf); Thread.sleep(3); }
        String dump = host.dumpTree();
        if (!dump.contains("key=lazy-item-5000 "))
            throw new AssertionError("scrollToIndex(5000) must mount item 5000 window");
        if (dump.contains("key=lazy-item-0 "))
            throw new AssertionError("item 0 must unmount after scrolling far");
        int mounted2 = countItems(dump);
        if (mounted2 >= 100) throw new AssertionError("still virtualized, mounted=" + mounted2);

        // one-row boundary scroll: surviving middle rows must memo-skip
        int skipsBefore = host.scopeSkipCount();
        ctl.scrollToIndex(5001);
        submit(host.frame(null));
        for (int i = 0; i < 30; i++) { pump(host, eventBuf); Thread.sleep(3); }
        if (host.scopeSkipCount() <= skipsBefore)
            throw new AssertionError("boundary scroll must memo-skip surviving rows");
        if (!host.dumpTree().contains("key=lazy-item-5001 "))
            throw new AssertionError("one-row scroll must advance the window");

        // scroll back to top
        ctl.scrollToIndex(0);
        submit(host.frame(null));
        for (int i = 0; i < 40; i++) { pump(host, eventBuf); Thread.sleep(3); }
        if (!host.dumpTree().contains("key=lazy-item-0 "))
            throw new AssertionError("scrollToIndex(0) must remount the top window");

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: LazyListExample (10000 rows, mounted=" + mounted
                + "/" + mounted2 + ", scrollToIndex far + back, bounded nodes)");
    }

    private static int countItems(String dump) {
        int n = 0, i = 0;
        while ((i = dump.indexOf("key=lazy-item-", i)) >= 0) { n++; i += 14; }
        return n;
    }

    private static void pump(Host host, ByteBuffer eventBuf) {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        submit(host.frame(rs));
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }
}
