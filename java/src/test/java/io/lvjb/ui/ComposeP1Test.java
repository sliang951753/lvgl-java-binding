package io.lvjb.ui;

import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies P1 Jetpack Compose parity additions:
 * - LazyList.row (LazyRow) and LazyList.grid (LazyVerticalGrid) virtualization
 * - Interactive state styles (pressed/focused/hovered/checked merged into STYLE_EXT)
 * - SoftKeyboardLocal + touch textField
 * - Typed El.grid / TableBuilder / ChartBuilder
 */
class ComposeP1Test {

    private static EventRecord[] wireEvent(int recordType, int eventCode, int nodeId, int p0, int p1) {
        ByteBuffer buf = ByteBuffer.allocate(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort(0, (short) recordType);
        buf.putShort(2, (short) eventCode);
        buf.putInt(4, nodeId);
        buf.putInt(12, p0);
        buf.putInt(16, p1);
        return EventRecord.decode(buf, 1);
    }

    @Test
    void lazyRowVirtualizesHorizontally() {
        LazyListController ctl = new LazyListController();
        Host host = new Host(new StateStore(), new EventDispatcher(), () ->
                LazyList.row(ctl, 100, 100, 1, i -> i, i -> El.label().key("c" + i).text("Col " + i)));

        host.frame();
        Node vp = host.node("lazy-viewport");
        assertNotNull(vp);

        // Report 300px viewport width -> items 0..3 (3 visible + 1 overscan) mounted
        host.frame(wireEvent(EventRecord.TYPE_SIZE, LvEventCode.SIZE_CHANGED, vp.id(), 300, 80));
        assertNotNull(host.node("c0"));
        assertNotNull(host.node("c3"));
        assertNull(host.node("c20"), "offscreen horizontal items must not mount");

        // Scroll horizontally to x=2000 -> items around 20 mount, 0 unmounts
        host.frame(wireEvent(EventRecord.TYPE_SCROLL, LvEventCode.SCROLL, vp.id(), 2000, 0));
        assertNull(host.node("c0"));
        assertNotNull(host.node("c20"));
    }

    @Test
    void lazyGridVirtualizesMultiColumnRows() {
        LazyListController ctl = new LazyListController();
        Host host = new Host(new StateStore(), new EventDispatcher(), () ->
                LazyList.grid(ctl, 60, 3, 100, 10, 1, i -> i, i -> El.label().key("tile-" + i).text("#" + i)));

        host.frame();
        Node vp = host.node("lazy-viewport");
        assertNotNull(vp);

        // Viewport 220px tall -> 2 rows visible + 1 overscan = rows 0..2 -> tiles 0..8
        host.frame(wireEvent(EventRecord.TYPE_SIZE, LvEventCode.SIZE_CHANGED, vp.id(), 600, 220));
        assertNotNull(host.node("tile-0"));
        assertNotNull(host.node("tile-8"));
        assertNull(host.node("tile-45"), "offscreen grid tiles must not mount");
    }

    @Test
    void interactiveStateStylesAndSoftKeyboardLocalWorkEndToEnd() {
        AtomicReference<SoftKeyboardLocal.Request> captured = new AtomicReference<>();
        EventDispatcher disp = new EventDispatcher();
        Host host = new Host(new StateStore(), disp, () ->
                SoftKeyboardLocal.provide(captured::set, () -> El.scope(() ->
                        El.column(8).children(
                                El.button().key("btn")
                                        .pressedBgColor(0xFF005A9E)
                                        .focusedBorderColor(0xFF0078D4)
                                        .hoveredBgColor(0xFF106EBE)
                                        .checkedBgColor(0xFF004578),
                                SoftKeyboardLocal.textField("Host IP", "192.168.1.10",
                                        SoftKeyboardLocal.InputType.IP_ADDRESS, v -> {}).key("ip")
                        ))));

        host.frame();
        Node btn = host.node("btn");
        byte[] ext = btn.getBytes(PropId.STYLE_EXT);
        assertNotNull(ext);
        int count = ByteBuffer.wrap(ext).order(ByteOrder.LITTLE_ENDIAN).getShort(1) & 0xFFFF;
        assertEquals(4, count, "all 4 state styles merged into STYLE_EXT");

        Node ip = host.node("ip");
        disp.dispatch(wireEvent(EventRecord.TYPE_INPUT, LvEventCode.CLICKED, ip.id(), 0, 0));
        assertNotNull(captured.get());
        assertEquals("Host IP", captured.get().label);
        assertEquals("192.168.1.10", captured.get().currentValue);
        assertEquals(SoftKeyboardLocal.InputType.IP_ADDRESS, captured.get().inputType);
    }

    @Test
    void typedGridTableAndChartBuildersProduceValidNodes() {
        Host host = new Host(new StateStore(), new EventDispatcher(), () ->
                El.column(8).children(
                        El.grid(new int[]{El.gridFr(1), El.gridFr(2)}, new int[]{El.GRID_CONTENT})
                                .key("g")
                                .children(El.label().key("gc").gridCell(1, 0).text("Cell")),
                        El.tableBuilder(2, 2)
                                .key("tbl")
                                .colWidth(0, 120)
                                .row(0, "Key", "Val")
                                .row(1, "CPU", "12%")
                                .build(),
                        El.chartBuilder()
                                .key("ch")
                                .type(LvChartType.TYPE_LINE)
                                .primaryYRange(0, 100)
                                .divLines(4, 4)
                                .series(0xFF0078D4, 10, 20, 30, 40)
                                .series(0xFF107C10, 15, 25, 35, 45)
                                .build()
                ));

        host.frame();
        assertNotNull(host.node("g").getBytes(PropId.GRID));
        assertNotNull(host.node("gc").getBytes(PropId.GRID_CELL));

        Node tbl = host.node("tbl");
        assertEquals(2, tbl.getInt(PropId.ROW_COUNT, -1));
        assertEquals(2, tbl.getInt(PropId.COL_COUNT, -1));

        Node ch = host.node("ch");
        assertEquals(LvChartType.TYPE_LINE, ch.getInt(PropId.CHART_TYPE, -1));
        assertEquals(4, ch.getInt(PropId.POINT_COUNT, -1));
        byte[] ser = ch.getBytes(PropId.SERIES);
        assertNotNull(ser);
        assertEquals(2, ser[0], "multi-series blob version 2");
        assertEquals(2, ser[1], "2 series encoded");
    }
}
