package io.lvjb.examples;

import io.lvjb.generated.LvAlign;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: review r4 DSL thickening — first-class layout containers.
 *
 * Builds a toolbar (row: title + spacer + button) above a stacked content
 * area using El.column / El.row / El.spacer / El.stack and the strong-typed
 * flex modifiers, instead of raw El.of + PropId.FLEX blobs. El.of / El.prop
 * remain available as the escape hatch.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class DslExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "dsl");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        Host host = new Host(store, dispatcher, () ->
                El.column(8).width(320).height(240).bgColor(0xFFF2F2F7).padAll(8)
                        .children(
                                El.row(6).width(Layout.pct(100)).height(48)
                                        .bgColor(0xFFFFFFFF).padAll(6)
                                        .crossAlign(io.lvjb.generated.LvFlexAlign.ALIGN_CENTER)
                                        .children(
                                                El.label().text("Title"),
                                                El.spacer(),
                                                El.button().width(60).height(32)
                                                        .children(El.label().text("OK"))),
                                El.stack().width(Layout.pct(100)).flexGrow(1)
                                        .bgColor(0xFFFFFFFF)
                                        .children(
                                                El.label().text("base").align(LvAlign.CENTER),
                                                El.label().text("overlay").align(LvAlign.CENTER))));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        submit(host.frame(null));

        Node column = host.rootNode();
        if (column.children().size() != 2) throw new AssertionError("column children");
        Node toolbar = column.children().get(0);
        Node content = column.children().get(1);
        if (toolbar.children().size() != 3) throw new AssertionError("toolbar children");
        Node spacer = toolbar.children().get(1);
        if (spacer.get(PropId.FLEX_ITEM) == null)
            throw new AssertionError("spacer must carry FLEX_ITEM grow");
        if (content.children().size() != 2) throw new AssertionError("stack children");
        if (toolbar.get(PropId.FLEX) == null) throw new AssertionError("toolbar FLEX");

        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: DslExample (row/column/spacer/stack + flex modifiers)");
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
