package io.lvjb.demo.smarthome;

import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.ui.El;
import io.lvjb.ui.Modifier;
import io.lvjb.ui.TableBuilder;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.smarthome.AppTheme.*;

/**
 * Screen 2 — Energy Analytics: demonstrates {@link El#chartBuilder()} (multi-series
 * line chart with native area gradient fill), {@link El#tableBuilder} (reactive
 * per-device power breakdown), and {@link El#spinner} (conditional sync indicator).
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

        // Typed TableBuilder populated from live AppState.devices (zero PropId / Display boilerplate)
        TableBuilder tb = El.tableBuilder(state.devices.size() + 1, 4)
                .key("energy-table")
                .modifier(Modifier.of().fillMaxWidth().wrapContentHeight())
                .colWidth(0, 150)
                .colWidth(1, 130)
                .colWidth(2, 110)
                .colWidth(3, 110)
                .row(0, "Device", "Room", "Power", "Status");

        for (int i = 0; i < state.devices.size(); i++) {
            AppState.Device d = state.devices.get(i);
            tb.row(i + 1,
                    d.name,
                    d.room,
                    d.currentWatts() + " W",
                    d.on.get() ? "ON (" + d.level.get() + "%)" : "OFF");
        }

        El chart = El.chartBuilder()
                .key("en-chart")
                .modifier(Modifier.of().fillMaxWidth().height(165))
                .type(LvChartType.TYPE_LINE)
                .primaryYRange(0, 100)
                .divLines(4, 6)
                .series(accent, loadPts)
                .series(0xFF4CAF50, solarPts)
                .areaFillMask(3)
                .build();

        return vstack(14).key("scr-energy").fillMaxWidth().children(
                // Header row with range toggle + conditional spinner
                hstack(10).key("en-hdr").fillMaxWidth().crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                        heading("Energy Analytics", t).flexGrow(1),
                        El.when(syncing, () -> El.spinner().size(24)),
                        El.button().height(30).padAll(6)
                                .transition(ANIM_BG)
                                .bgColor(range == 0 ? accent : 0xFF4B5563)
                                .pressedOpa(200)
                                .onClicked(() -> state.setChartRange(0))
                                .children(El.label().text("Today").textColor(0xFFFFFFFF)),
                        El.button().height(30).padAll(6)
                                .transition(ANIM_BG)
                                .bgColor(range == 1 ? accent : 0xFF4B5563)
                                .pressedOpa(200)
                                .onClicked(() -> state.setChartRange(1))
                                .children(El.label().text("Week").textColor(0xFFFFFFFF)),
                        El.button().height(30).padAll(6)
                                .pressedOpa(200)
                                .onClicked(state::toggleSyncingMeter)
                                .children(El.label().text(syncing ? "Stop Sync" : "Sync"))),

                // Multi-series LVGL Chart with native gradient area fill
                card(8).key("en-chart-card").children(
                        hstack(12).key("en-chart-hdr").fillMaxWidth().crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.label().text(range == 0 ? "24h Load vs Solar (kW)" : "Weekly Load vs Solar (kWh)")
                                        .textColor(t.text).flexGrow(1).fontSize(16),
                                El.label().text("Load").textColor(accent),
                                El.label().text("Solar").textColor(0xFF4CAF50)),
                        chart),

                // Per-device LVGL Table
                card(8).key("en-table-card").children(
                        El.label().key("en-table-hdr").text("Room Breakdown (Total: " + state.totalWatts.get() + " W)")
                                .textColor(t.text).fontSize(16),
                        tb.build()));
    }
}
