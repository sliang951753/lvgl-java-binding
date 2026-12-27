package io.lvjb.demo.win11settings;

import io.lvjb.demo.win11settings.SettingsState.NetworkSubPage;
import io.lvjb.demo.win11settings.SettingsState.WifiNetwork;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Remember;
import io.lvjb.ui.State;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import java.util.ArrayList;
import java.util.List;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Network &amp; internet (3-level navigation):
 * <ol>
 *   <li><b>Network &amp; internet</b>: status hero + live throughput Chart + drill-in Wi-Fi card + Airplane mode / Metered toggles.</li>
 *   <li><b>Network &amp; internet &gt; Wi-Fi</b>: master Wi-Fi toggle, expandable <i>Show available networks</i> (connect/disconnect),
 *       <i>Hardware properties</i> drill-in, and <i>Random hardware addresses</i>.</li>
 *   <li><b>Network &amp; internet &gt; Wi-Fi &gt; Hardware properties</b>: SSID, Protocol, Security type, Band, Link speed,
 *       IPv4 address, IPv4 DNS servers (with Edit modal), Manufacturer, MAC address, and Copy button.</li>
 * </ol>
 */
public final class NetworkPage {

    private static final int[] DL_HISTORY = { 92, 118, 134, 122, 156, 148, 162, 140, 152, 168, 144, 158 };
    private static final int[] UL_HISTORY = { 24,  28,  32,  26,  42,  38,  45,  36,  40,  46,  35,  39 };

    private NetworkPage() {}

    public static El render(SettingsState state, int accent) {
        switch (state.networkSubPage.get()) {
            case WIFI:            return renderWifiSubPage(state, accent);
            case WIFI_PROPERTIES: return renderHardwareProperties(state, accent);
            case ROOT:
            default:              return renderRoot(state, accent);
        }
    }

    // --- Level 1: Network & internet ---

    private static El renderRoot(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        String ssid = state.connectedSsid.get();
        boolean online = state.wifiOn.get() && !state.airplaneMode.get() && !ssid.isEmpty();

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
                                        El.label().text(online ? ssid : "Not connected").textColor(t.text)
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(18, 0, 0, 0)),
                                        El.label().text(online
                                                        ? "Connected, secured • " + state.activeWifi().band + " • Wi-Fi 6E"
                                                        : (state.airplaneMode.get() ? "Airplane mode is on" : "Wi-Fi is disconnected"))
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

                // Level-2 drill-in: Wi-Fi card (with inline toggle + click to open Wi-Fi sub-page!)
                El.row(14).key("net-wifi").style(CARD_SLOT)
                        .width(Layout.pct(100)).height(Layout.contentSize())
                        .prop(PropId.CLICKABLE, 1)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .scrollable(false).scrollbarMode(0)
                        .onClicked(() -> state.networkSubPage.set(NetworkSubPage.WIFI))
                        .children(
                                El.label().text(SYM_WIFI).textColor(online ? accent : secondaryText(t)).width(22),
                                vstack(2).flexGrow(1).children(
                                        El.label().text("Wi-Fi").textColor(t.text),
                                        El.label().text(online
                                                        ? "Connected to " + ssid + " • Manage networks & hardware properties"
                                                        : (state.airplaneMode.get() ? "Turned off by Airplane mode" : "Connect, manage known networks"))
                                                .textColor(secondaryText(t))
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                El.switchBox().checked(state.wifiOn.get() && !state.airplaneMode.get())
                                        .onChecked(() -> {
                                            state.wifiOn.set(true);
                                            if (state.airplaneMode.peek()) state.airplaneMode.set(false);
                                        })
                                        .onUnchecked(() -> state.wifiOn.set(false)),
                                El.label().text(">").textColor(secondaryText(t))),

                // Airplane mode + Metered connection toggles
                settingCard("net-air", "Airplane mode", "Stop all wireless communication",
                        El.switchBox().checked(state.airplaneMode.get())
                                .onChecked(() -> {
                                    state.airplaneMode.set(true);
                                    state.wifiOn.set(false);
                                })
                                .onUnchecked(() -> state.airplaneMode.set(false))),
                settingCard("net-met", "Metered connection", "Set a data limit to control usage",
                        El.switchBox(state.meteredConn)));
    }

    // --- Level 2: Network & internet > Wi-Fi ---

    private static El renderWifiSubPage(SettingsState state, int accent) {
        return El.scope("pg-net-wifi", () -> {
            Theme t = ThemeScope.current();
            boolean wifiActive = state.wifiOn.get() && !state.airplaneMode.get();
            String connected = state.connectedSsid.get();
            State<Boolean> showAvail = Remember.remember(() -> State.of(true));

            List<El> netRows = new ArrayList<>();
            for (WifiNetwork net : state.availableNetworks) {
                boolean isConn = wifiActive && net.ssid.equals(connected);
                netRows.add(El.row(12).key("wifi-net-" + net.ssid)
                        .width(Layout.pct(100)).height(Layout.contentSize()).padAll(10).radius(6)
                        .bgColor(subtleFill(t)).borderWidth(1)
                        .prop(PropId.BORDER_COLOR, Color.of(isConn ? accent : dividerColor(t)))
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .scrollable(false).scrollbarMode(0)
                        .children(
                                El.label().text(SYM_WIFI).textColor(isConn ? accent : secondaryText(t)).width(20),
                                vstack(2).flexGrow(1).children(
                                        El.label().text(net.ssid).textColor(t.text),
                                        El.label().text((isConn ? "Connected, secured" : net.security)
                                                        + " • " + net.band + " • Signal " + net.signalPct + "%")
                                                .textColor(isConn ? accent : secondaryText(t))
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                isConn
                                        ? secondaryBtn("Disconnect", t.text, state::disconnectWifi, t)
                                        : primaryBtn("Connect", accent, () -> state.connectWifi(net.ssid), t)));
            }

            return vstack(12).key("pg-wifi-root").width(Layout.pct(100)).children(
                    // Master Wi-Fi toggle
                    settingCard("wifi-master", "Wi-Fi",
                            wifiActive
                                    ? (connected.isEmpty() ? "On • Not connected" : "Connected to " + connected)
                                    : "Off",
                            El.switchBox().checked(wifiActive)
                                    .onChecked(() -> {
                                        state.wifiOn.set(true);
                                        if (state.airplaneMode.peek()) state.airplaneMode.set(false);
                                    })
                                    .onUnchecked(() -> state.wifiOn.set(false))),

                    // Expandable "Show available networks" card
                    card(10).key("wifi-avail-card").children(
                            El.row(10).width(Layout.pct(100)).height(Layout.contentSize()).padAll(0)
                                    .style(PLAIN_SLOT).prop(PropId.CLICKABLE, 1)
                                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                    .scrollable(false).scrollbarMode(0)
                                    .onClicked(() -> showAvail.set(!showAvail.get()))
                                    .children(
                                            El.label().text(SYM_WIFI).textColor(accent).width(22),
                                            vstack(2).flexGrow(1).children(
                                                    groupHeader("Show available networks", t),
                                                    El.label().text(state.availableNetworks.size() + " networks found nearby")
                                                            .textColor(secondaryText(t))
                                                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                            El.box().width(28).height(28).radius(5).padAll(0).borderWidth(0)
                                                    .bgColor(subtleFill(t)).prop(PropId.CLICKABLE, 0)
                                                    .scrollable(false).scrollbarMode(0)
                                                    .children(El.label().text(showAvail.get() ? "v" : ">")
                                                            .textColor(secondaryText(t)).align(LvAlign.CENTER))),
                            El.when(showAvail.get(), () -> divider(t)),
                            El.when(showAvail.get(), () -> vstack(8).width(Layout.pct(100))
                                    .children(netRows.toArray(new El[0])))),

                    // Level-3 drill-in: Hardware properties
                    navCard("wifi-hw-nav", SYM_SYSTEM, accent,
                            "Hardware properties",
                            "IPv4 " + state.activeWifi().ipv4 + " • SSID, DNS servers, MAC address",
                            () -> state.networkSubPage.set(NetworkSubPage.WIFI_PROPERTIES)),

                    // Random hardware addresses
                    settingCard("wifi-rand-mac", "Random hardware addresses",
                            "Use random hardware addresses to make it harder for people to track your location",
                            El.switchBox(state.randomHwAddr)));
        });
    }

    // --- Level 3: Network & internet > Wi-Fi > Hardware properties ---

    private static El renderHardwareProperties(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        WifiNetwork net = state.activeWifi();
        boolean online = state.wifiOn.get() && !state.airplaneMode.get() && !state.connectedSsid.get().isEmpty();
        String copied = state.hwPropsCopiedNote.get();

        return vstack(12).key("pg-wifi-props").width(Layout.pct(100)).children(
                // DNS Server Assignment card with Edit modal trigger
                settingCard("hw-dns-card", "DNS server assignment",
                        state.dnsServers.get(),
                        secondaryBtn("Edit", t.text, state::openEditDnsDialog, t)),

                // Authentic Windows 11 Hardware Properties card
                card(10).key("hw-props-card").children(
                        hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                groupHeader("Properties", t).flexGrow(1),
                                El.when(!copied.isEmpty(), () -> El.label().text(copied).textColor(accent)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                secondaryBtn("Copy", t.text,
                                        () -> state.hwPropsCopiedNote.set("Copied to clipboard"), t)),
                        divider(t),
                        hwRow("SSID:", online ? net.ssid : "(Disconnected)", t),
                        hwRow("Protocol:", "Wi-Fi 6E (802.11ax)", t),
                        hwRow("Security type:", net.security, t),
                        hwRow("Network band:", net.band, t),
                        hwRow("Network channel:", "6 GHz • Channel 37", t),
                        hwRow("Link speed (Receive/Transmit):", online ? net.linkSpeed : "0/0 (Mbps)", t),
                        hwRow("IPv4 address:", online ? net.ipv4 : "Not assigned", t),
                        hwRow("IPv4 DNS servers:", state.dnsServers.get(), t),
                        hwRow("Manufacturer:", "Intel Corporation", t),
                        hwRow("Description:", "Intel(R) Wi-Fi 6E AX211 160MHz", t),
                        hwRow("Driver version:", "23.80.1.3", t),
                        hwRow("Physical address (MAC):",
                                state.randomHwAddr.get() ? "A6:3D:92:4C:18:F0 (Randomized)" : "A4:6B:C1:8E:3F:20", t)));
    }

    private static El hwRow(String label, String value, Theme t) {
        return hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                El.label().text(label).textColor(secondaryText(t)).width(230),
                El.label().text(value).textColor(t.text).flexGrow(1));
    }
}
