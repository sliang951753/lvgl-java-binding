package io.lvjb.demo.smarthome;

import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.smarthome.AppTheme.*;

/**
 * Screen 2 — Energy Analytics: demonstrates LVGL's {@link El#chart} (multi-series
 * line chart with native {@code CHART_AREA_FILL} gradient), {@link El#table}
 * (reactive per-device power breakdown via multi-command {@code PropId.CELL}),
 * and {@link El#spinner} (conditional sync indicator).
 */
public final class EnergyScreen {

    private static final int[] TODAY_LOAD  = { 18, 22, 20, 35, 48, 62, 54, 70, 82, 74, 58, 44 };
    private static final int[] TODAY_SOLAR = {  0,  2, 12, 34, 58, 76, 80, 72, 52, 28,  8,  0 };
    private static final int[] WEEK_LOAD   = { 42, 50, 46, 58, 64, 72, 60, 55, 62, 68, 52, 48 };
    private static final int[] WEEK_SOLAR  = { 30, 44, 38, 52, 60, 48, 56, 62, 40, 54, 58, 46 };

    private EnergyScreen() {}

    public static El render(AppState state, int accent) {
        Theme t = ThemeScope.current();
        int range = state.chartRange.get();
        boolean syncing = state.syncingMeter.get();
        int[] loadPts = range == 0 ? TODAY_LOAD : WEEK_LOAD;
        int[] solarPts = range == 0 ? TODAY_SOLAR : WEEK_SOLAR;

        // Build declarative LVGL Table populated from live AppState.devices
        int rows = state.devices.size() + 1;
        El table = El.table().key("energy-table")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .prop(PropId.ROW_COUNT, rows)
                .prop(PropId.COL_COUNT, 4)
                .command(PropId.COL_WIDTH, Display.colWidth(0, 150))
                .command(PropId.COL_WIDTH, Display.colWidth(1, 130))
                .command(PropId.COL_WIDTH, Display.colWidth(2, 110))
                .command(PropId.COL_WIDTH, Display.colWidth(3, 110))
                .command(PropId.CELL, Display.cell(0, 0, 0, "Device"))
                .command(PropId.CELL, Display.cell(0, 1, 0, "Room"))
                .command(PropId.CELL, Display.cell(0, 2, 0, "Power"))
                .command(PropId.CELL, Display.cell(0, 3, 0, "Status"));

        for (int i = 0; i < state.devices.size(); i++) {
            AppState.Device d = state.devices.get(i);
            int r = i + 1;
            table = table
                    .command(PropId.CELL, Display.cell(r, 0, 0, d.name))
                    .command(PropId.CELL, Display.cell(r, 1, 0, d.room))
                    .command(PropId.CELL, Display.cell(r, 2, 0, d.currentWatts() + " W"))
                    .command(PropId.CELL, Display.cell(r, 3, 0, d.on.get() ? "ON (" + d.level.get() + "%)" : "OFF"));
        }

        return vstack(14).key("scr-energy").width(Layout.pct(100)).children(
                // Header row with range toggle + conditional spinner
                hstack(10).key("en-hdr").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                        heading("Energy Analytics", t).flexGrow(1),
                        El.when(syncing, () -> El.spinner().width(24).height(24)),
                        El.button().height(30).padAll(6)
                                .transition(ANIM_BG)
                                .bgColor(range == 0 ? accent : 0xFF4B5563)
                                .onClicked(() -> state.chartRange.set(0))
                                .children(El.label().text("Today").textColor(0xFFFFFFFF)),
                        El.button().height(30).padAll(6)
                                .transition(ANIM_BG)
                                .bgColor(range == 1 ? accent : 0xFF4B5563)
                                .onClicked(() -> state.chartRange.set(1))
                                .children(El.label().text("Week").textColor(0xFFFFFFFF)),
                        El.button().height(30).padAll(6)
                                .onClicked(() -> state.syncingMeter.set(!syncing))
                                .children(El.label().text(syncing ? "Stop Sync" : "Sync"))),

                // Multi-series LVGL Chart with native gradient area fill
                card(8).key("en-chart-card").children(
                        hstack(12).key("en-chart-hdr").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.label().text(range == 0 ? "24h Load vs Solar (kW)" : "Weekly Load vs Solar (kWh)")
                                        .textColor(t.text).flexGrow(1)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0)),
                                El.label().text("Load").textColor(accent),
                                El.label().text("Solar").textColor(0xFF4CAF50)),
                        El.chart().key("en-chart")
                                .width(Layout.pct(100)).height(165)
                                .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
                                .prop(PropId.POINT_COUNT, loadPts.length)
                                .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, 0, 100))
                                .prop(PropId.DIV_LINES, Display.divLines(4, 6))
                                .prop(PropId.SERIES, Display.seriesMulti(
                                        new int[]{ LvChartAxis.AXIS_PRIMARY_Y, LvChartAxis.AXIS_PRIMARY_Y },
                                        new int[]{ accent, 0xFF4CAF50 },
                                        new int[][]{ loadPts, solarPts }))
                                .prop(PropId.CHART_AREA_FILL, 3)),

                // Per-device LVGL Table
                card(8).key("en-table-card").children(
                        El.label().key("en-table-hdr").text("Room Breakdown (Total: " + state.totalWatts.get() + " W)")
                                .textColor(t.text)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0)),
                        table));
    }
}
