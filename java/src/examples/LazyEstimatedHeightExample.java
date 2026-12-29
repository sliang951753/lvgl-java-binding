package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.EstimatedHeightIndex;
import io.lvjb.ui.HeightModel;
import io.lvjb.ui.Host;
import io.lvjb.ui.LazyList;
import io.lvjb.ui.LazyListController;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: Plan v2 Batch 4.2 — estimate-and-converge variable-height virtualization.
 *
 * 5,000 rows whose heights are UNKNOWN to the index (HeightModel.estimated(30)):
 * each row is content-sized (1–3 text lines) and reports its real height via
 * SIZE_CHANGED once LVGL lays it out. The running-mean estimate starts at 30 and
 * converges toward the true mean (~48) as rows are measured; the scrollbar
 * approximates then settles (Compose LazyColumn / SwiftUI List style). Memory is
 * O(viewport) — a bounded LRU measured cache, no O(n) height table.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class LazyEstimatedHeightExample {

    private static final int COUNT = 5000, OVER = 2, VH = 480;
    private static final HeightModel MODEL = HeightModel.estimated(30);  // unknown heights

    private static El row(int i) {
        int lines = 1 + (i % 3);                          // 1..3 lines -> variable height
        StringBuilder sb = new StringBuilder("Row " + i);
        for (int l = 1; l < lines; l++) sb.append("\n  line ").append(l);
        return El.column(0).key("row" + i).width(320).padAll(4)
                .bgColor((i % 2 == 0) ? 0xFFFFFFFF : 0xFFF0F0F5)
                .children(El.label().text(sb.toString()));
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, VH, "lazy-estimated-height");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        LazyListController ctl = new LazyListController();

        Host host = new Host(store, dispatcher, () ->
                El.box().width(320).height(VH).bgColor(0xFFE8E8ED)
                        .children(LazyList.column(ctl, COUNT, MODEL, OVER, i -> i,
                                LazyEstimatedHeightExample::row)));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 40; i++) { pump(host, eventBuf); Thread.sleep(3); }

        int mounted = countItems(host.dumpTree());
        if (mounted >= 80) throw new AssertionError("must virtualize, mounted=" + mounted);
        if (!(ctl.heightMap() instanceof EstimatedHeightIndex))
            throw new AssertionError("estimated model must select EstimatedHeightIndex");
        EstimatedHeightIndex hi = (EstimatedHeightIndex) ctl.heightMap();
        if (hi.measuredCount() == 0)
            throw new AssertionError("rows must report measured heights via SIZE_CHANGED");
        if (hi.estimate() <= 30)
            throw new AssertionError("estimate must converge above the initial 30, got " + hi.estimate());

        // scroll far down: estimation locates the target, measurement refines the landing
        ctl.scrollToIndex(2500);
        submit(host.frame(null));
        for (int i = 0; i < 40; i++) { pump(host, eventBuf); Thread.sleep(3); }
        String dump = host.dumpTree();
        if (!dump.contains("key=lazy-item-2500 "))
            throw new AssertionError("scrollToIndex(2500) must mount item 2500 window");
        if (dump.contains("key=lazy-item-0 "))
            throw new AssertionError("item 0 must unmount after scrolling far");
        int[] w = ctl.windowRange();
        if (w[0] > 2500 || w[1] < 2500)
            throw new AssertionError("window must include 2500, got " + w[0] + ".." + w[1]);
        int mounted2 = countItems(dump);
        if (mounted2 >= 80) throw new AssertionError("still virtualized, mounted=" + mounted2);

        // one-row boundary scroll: surviving middle rows memo-skip
        int skipsBefore = host.scopeSkipCount();
        ctl.scrollToIndex(2501);
        submit(host.frame(null));
        for (int i = 0; i < 30; i++) { pump(host, eventBuf); Thread.sleep(3); }
        if (host.scopeSkipCount() <= skipsBefore)
            throw new AssertionError("boundary scroll must memo-skip surviving rows");
        if (!host.dumpTree().contains("key=lazy-item-2501 "))
            throw new AssertionError("one-row scroll must advance the window");

        // scroll back to top
        ctl.scrollToIndex(0);
        submit(host.frame(null));
        for (int i = 0; i < 40; i++) { pump(host, eventBuf); Thread.sleep(3); }
        if (!host.dumpTree().contains("key=lazy-item-0 "))
            throw new AssertionError("scrollToIndex(0) must remount the top window");

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: LazyEstimatedHeightExample (5000 unknown-height rows, mounted="
                + mounted + "/" + mounted2 + ", estimate converged to " + hi.estimate()
                + ", measured=" + hi.measuredCount() + ")");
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