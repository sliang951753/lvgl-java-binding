package io.lvjb.demo.win11settings;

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
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Network & internet page:
 * Connection status hero (Canvas Wi-Fi signal arcs), isolated live throughput
 * readout, multi-series LVGL {@link El#chart} with area gradient fill, and
 * quick network toggles.
 */
public final class NetworkPage {

    private static final int[] DL_HISTORY = { 92, 118, 134, 122, 156, 148, 162, 140, 152, 168, 144, 158 };
    private static final int[] UL_HISTORY = { 24,  28,  32,  26,  42,  38,  45,  36,  40,  46,  35,  39 };

    private NetworkPage() {}

    public static El render(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        boolean online = state.wifiOn.get() && !state.airplaneMode.get();

        return vstack(14).key("pg-network").width(Layout.pct(100)).children(
                // Connection hero card with self-drawn Wi-Fi signal Canvas + live telemetry scope
                El.row(16).key("net-hero").style(CARD_SLOT)
                        .width(Layout.pct(100)).height(Layout.contentSize())
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .scrollable(false).scrollbarMode(0)
                        .children(
                                El.canvas().key("net-icon").width(52).height(52).draw((g, sz) -> {
                                    float cx = sz.w / 2f, cy = sz.h * 0.78f;
                                    int col = online ? accent : 0xFF7A7A7A;
                                    g.drawArc(cx, cy, 24, 225, 90, new Stroke(4, col));
                                    g.drawArc(cx, cy, 16, 225, 90, new Stroke(4, col));
                                    g.drawArc(cx, cy, 8,  225, 90, new Stroke(4, col));
                                    g.fillCircle(cx, cy, 3.5f, Brush.solid(col));
                                }),
                                vstack(2).key("net-info").flexGrow(1).children(
                                        El.label().text(online ? "Office-5G" : "Not connected").textColor(t.text)
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(18, 0, 0, 0)),
                                        El.label().text(online ? "Connected, secured • Wi-Fi 6E" : "Wi-Fi disabled or Airplane mode")
                                                .textColor(secondaryText(t))
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                // Isolated live telemetry scope (0 root renders on tick)
                                El.scope("net-live", () -> {
                                    Theme cur = ThemeScope.current();
                                    return vstack(2).width(150).children(
                                            El.label().text("Down: " + state.liveDownMbps.get() + " Mbps").textColor(accent),
                                            El.label().text("Up:   " + state.liveUpMbps.get() + " Mbps")
                                                    .textColor(secondaryText(cur))
                                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
                                })),

                // Throughput LVGL Chart with native area fade
                card(8).key("net-chart-card").children(
                        hstack(12).key("nc-hdr").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                groupHeader("Live Throughput (Mbps)", t).flexGrow(1),
                                El.label().text("Download").textColor(accent),
                                El.label().text("Upload").textColor(0xFF10B981)),
                        El.chart().key("net-chart")
                                .width(Layout.pct(100)).height(155)
                                .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
                                .prop(PropId.POINT_COUNT, DL_HISTORY.length)
                                .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, 0, 200))
                                .prop(PropId.DIV_LINES, Display.divLines(4, 6))
                                .prop(PropId.SERIES, Display.seriesMulti(
                                        new int[]{ LvChartAxis.AXIS_PRIMARY_Y, LvChartAxis.AXIS_PRIMARY_Y },
                                        new int[]{ accent, 0xFF10B981 },
                                        new int[][]{ DL_HISTORY, UL_HISTORY }))
                                .prop(PropId.CHART_AREA_FILL, 3)),

                // Toggle cards
                settingCard("net-wifi", "Wi-Fi", "Connect, manage known networks", El.switchBox(state.wifiOn)),
                settingCard("net-air", "Airplane mode", "Stop all wireless communication", El.switchBox(state.airplaneMode)),
                settingCard("net-met", "Metered connection", "Set a data limit to control usage", El.switchBox(state.meteredConn)));
    }
}
