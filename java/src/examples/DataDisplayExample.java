package io.lvjb.examples;

import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvScaleMode;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: data-display widgets (W3), end-to-end through JNI.
 *
 * - chart: line type + axis range + div lines + one series (full-replace
 *   semantics: the second SERIES set swaps the data, not appends)
 * - table: 3x3 grid, per-column width, per-cell text
 * - scale: round-inner gauge, 0..120 over 270 degrees
 * - span: rich text, two colored spans, then replaced with one
 * - arclabel: curved text along a 120-degree arc
 * - led + spinner: color/brightness and animation params
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.DataDisplayExample
 */
public final class DataDisplayExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "lvjb-display");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        // --- chart ---
        Node chart = store.create(WidgetType.CHART, null);
        chart.set(PropId.WIDTH, 300).set(PropId.HEIGHT, 140)
             .set(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
             .set(PropId.POINT_COUNT, 6)
             .set(PropId.CHART_AXIS,
                  Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, 0, 100))
             .set(PropId.DIV_LINES, Display.divLines(4, 6))
             .set(PropId.SERIES, Display.series(LvChartAxis.AXIS_PRIMARY_Y,
                  0xFFE05038, new int[]{10, 45, 30, 80, 55, 65}));

        // --- table below the chart ---
        Node table = store.create(WidgetType.TABLE, null);
        table.set(PropId.Y, 150).set(PropId.WIDTH, 300)
             .set(PropId.ROW_COUNT, 3).set(PropId.COL_COUNT, 3)
             .set(PropId.COL_WIDTH, Display.colWidth(0, 100));
        String[] hdr = {"Sensor", "Value", "Unit"};
        for (int c = 0; c < 3; c++)
            table.set(PropId.CELL, Display.cell(0, c, 0, hdr[c]));
        table.set(PropId.CELL, Display.cell(1, 0, 0, "temp"))
             .set(PropId.CELL, Display.cell(1, 1, 0, "23.5"))
             .set(PropId.CELL, Display.cell(1, 2, 0, "°C"))
             .set(PropId.CELL, Display.cell(2, 0, 0, "humidity"))
             .set(PropId.CELL, Display.cell(2, 1, 0, "48"))
             .set(PropId.CELL, Display.cell(2, 2, 0, "%"));

        // --- round scale ---
        Node scale = store.create(WidgetType.SCALE, null);
        scale.set(PropId.X, 10).set(PropId.Y, 290)
             .set(PropId.WIDTH, 130).set(PropId.HEIGHT, 130)
             .set(PropId.SCALE_MODE, LvScaleMode.MODE_ROUND_INNER)
             .set(PropId.TICK_COUNT, 25).set(PropId.MAJOR_EVERY, 4)
             .set(PropId.LABEL_SHOW, 1)
             .set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 120)
             .set(PropId.ANGLE_RANGE, 270).set(PropId.ROTATION, 135);

        // --- rich-text spans ---
        Node span = store.create(WidgetType.SPAN, null);
        span.set(PropId.X, 160).set(PropId.Y, 300).set(PropId.WIDTH, 150)
            .set(PropId.SPANS, Display.spans(
                 new String[]{"status: ", "ONLINE"},
                 new int[]{0xFF808080, 0xFF30B060},
                 new int[]{16, 16}, new int[]{0, 1}));

        // --- arclabel + led + spinner ---
        Node arcl = store.create(WidgetType.ARCLABEL, null);
        arcl.set(PropId.X, 160).set(PropId.Y, 340)
            .set(PropId.WIDTH, 140).set(PropId.HEIGHT, 100)
            .set(PropId.TEXT, "curved caption")
            .set(PropId.ARC_START, 200.0f).set(PropId.ARC_SIZE, 140.0f)
            .set(PropId.ARC_RADIUS, 45);
        Node led = store.create(WidgetType.LED, null);
        led.set(PropId.X, 170).set(PropId.Y, 440)
           .set(PropId.WIDTH, 24).set(PropId.HEIGHT, 24)
           .set(PropId.LED_COLOR, Color.of(0xFF30B060)).set(PropId.BRIGHTNESS, 220);
        Node spinner = store.create(WidgetType.SPINNER, null);
        spinner.set(PropId.X, 240).set(PropId.Y, 420)
               .set(PropId.WIDTH, 48).set(PropId.HEIGHT, 48)
               .set(PropId.SPIN_TIME, 1000).set(PropId.SPIN_ARC, 200);

        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(200);

        // declarative update: series full-replace + spans full-replace
        chart.set(PropId.SERIES, Display.series(LvChartAxis.AXIS_PRIMARY_Y,
                0xFF3080D0, new int[]{60, 20, 75, 40, 90, 35}));
        span.set(PropId.SPANS, Display.spans(
                new String[]{"status: ", "BUSY"},
                new int[]{0xFF808080, 0xFFD08030},
                new int[]{16, 16}, new int[]{0, 1}));
        led.set(PropId.LED_COLOR, Color.of(0xFFD08030));
        if (!pump.tick()) throw new AssertionError("expected update batch");
        Thread.sleep(150);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: DataDisplayExample (chart/table/scale/span/arclabel/led/spinner)");
    }
}