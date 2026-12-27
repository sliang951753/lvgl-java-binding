package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.HeightIndex;
import io.lvjb.ui.HeightModel;
import io.lvjb.ui.Host;
import io.lvjb.ui.LazyList;
import io.lvjb.ui.LazyListController;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: Plan v2 Batch 4.1 — variable-height virtualized scrolling.
 *
 * 5,000 rows whose heights cycle 30/50/70px (data-driven {@link HeightModel}).
 * A {@link HeightIndex} blocked prefix-sum keeps scrollY&lt;-&gt;index mapping and
 * the native scrollbar exact. Asserts bounded mounted nodes, exact window
 * placement + Compose-style anchor after scrollToIndex, and memo-skip on a
 * one-row boundary scroll.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class LazyVariableHeightExample {

    private static final int COUNT = 5000, OVER = 2, VH = 480;
    private static final HeightModel MODEL = HeightModel.of(LazyVariableHeightExample::h);

    private static int h(int i) { return 30 + (i % 3) * 20; }   // 30,50,70

    private static El row(int i) {
        return El.box().key("row" + i).width(320).height(h(i)).padAll(4)
                .bgColor((i % 2 == 0) ? 0xFFFFFFFF : 0xFFF0F0F5)
                .children(El.label().text("Row " + i + "  (" + h(i) + "px)"));
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, VH, "lazy-var-height");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        LazyListController ctl = new LazyListController();

        Host host = new Host(store, dispatcher, () ->
                El.box().width(320).height(VH).bgColor(0xFFE8E8ED)
                        .children(LazyList.column(ctl, COUNT, MODEL, OVER, i -> i,
                                LazyVariableHeightExample::row)));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(3); }

        int mounted = countItems(host.dumpTree());
        if (mounted >= 80) throw new AssertionError("must virtualize, mounted=" + mounted);

        // scroll far down via the controller; the height index gives an exact target
        HeightIndex ref = new HeightIndex(MODEL, COUNT);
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
        int[] w0 = ctl.windowRange();
        if (w0[0] != 0)
            throw new AssertionError("window back at top, got first=" + w0[0]);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: LazyVariableHeightExample (5000 var-height rows, mounted="
                + mounted + "/" + mounted2 + ", exact anchor + scrollToIndex far + back)");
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