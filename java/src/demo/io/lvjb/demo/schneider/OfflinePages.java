package io.lvjb.demo.schneider;

import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
import io.lvjb.demo.schneider.ConfigState.ModalKind;
import io.lvjb.demo.schneider.ConfigState.NetConfig;
import io.lvjb.demo.schneider.ConfigState.SubPage;
import io.lvjb.demo.schneider.ConfigState.WifiNetwork;
import io.lvjb.demo.schneider.ConfigTheme.LayoutMetrics;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;

import java.util.ArrayList;
import java.util.List;

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Complete modernized Offline pages with 100% feature parity to Offline.zip:
 * 1.0 Overview, 1.1 Network (1-3), 1.2 Setting, 1.3 Self Test (Touch Panel / COM1 / COM2),
 * 1.4 IO Manager (Driver Config + Equipment Config), 1.5 Web Gate (Add/Delete IP list),
 * 1.6 Secure Connect (SME Version, Server, Token, Proxy), 1.7 Wireless (Station + Hotspot/AP + 4G SIM/APN),
 * and 1.8 VPN (Device Status + Server Domain + Connection Status).
 */
public final class OfflinePages {

    private OfflinePages() {}

    public static El render(ConfigState state, SubPage page, LayoutMetrics m, Theme t) {
        switch (page) {
            case NETWORK:        return networkPage(state, m, t);
            case SETTING:        return settingPage(state, m, t);
            case SELF_TEST:      return selfTestPage(state, m, t);
            case IO:             return ioPage(state, m, t);
            case WEB_GATE:       return webGatePage(state, m, t);
            case SECURE_CONNECT: return secureConnectPage(state, m, t);
            case WIRELESS:       return wirelessPage(state, m, t);
            case VPN:            return vpnPage(state, m, t);
            default:             return overviewDashboard(state, m, t);
        }
    }

    private static El overviewDashboard(ConfigState state, LayoutMetrics m, Theme t) {
        state.netVersion.get();
        NetConfig eth1 = state.networks[0];
        boolean wifiOn = state.wifiEnabled.get();
        boolean vpnOn = state.vpnEnabled.get();

        El kpiRow = pairRow(m,
                kpiCard("Ethernet 1", eth1.enabled ? eth1.ip : "Disabled",
                        eth1.dhcp ? "DHCP Active • " + eth1.mac : "Static IP • " + eth1.mac,
                        eth1.enabled ? t.accent : mutedText(t),
                        () -> state.openSubPage(SubPage.NETWORK), m, t),
                kpiCard("Wireless & VPN",
                        wifiOn ? ("Hotspot/Access Point".equals(state.wifiMode.get())
                                ? state.hotspotSsid.get() : state.connectedSsid.get()) : "Wi-Fi Off",
                        vpnOn ? "VPN Connected • 4G Ready" : "VPN Disconnected",
                        wifiOn ? t.accent : warnCol(t),
                        () -> state.openSubPage(SubPage.WIRELESS), m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        kpiRow,
                        pairRow(m,
                                menuTile("\uF1EB", "Network", "Network 1-3, Static IP, DHCP, DNS",
                                        eth1.enabled ? "Up" : "Off",
                                        () -> state.openSubPage(SubPage.NETWORK), m, t),
                                menuTile("\uF013", "Setting", "Buzzer, Backlight Wait, COM1, Download",
                                        state.backlightWait.get(),
                                        () -> state.openSubPage(SubPage.SETTING), m, t)),
                        pairRow(m,
                                menuTile("\uF0AD", "Self Test", "Touch Panel, COM1 & COM2 diagnostics",
                                        state.selfTestTarget.get(),
                                        () -> state.openSubPage(SubPage.SELF_TEST), m, t),
                                menuTile("\uF1E6", "IO Manager", "Driver config & Equipment parameters",
                                        "PLC",
                                        () -> state.openSubPage(SubPage.IO), m, t)),
                        pairRow(m,
                                menuTile("\uF0AC", "Web Gate", "IP allowlist / blocklist access control",
                                        state.webGatePolicy.get() == 0 ? "Open" : "Filtered",
                                        () -> state.openSubPage(SubPage.WEB_GATE), m, t),
                                menuTile("\uF023", "Secure Connect", "SiteManager Embedded & Proxy settings",
                                        state.secureConnectAccess.get() ? "Active" : "Off",
                                        () -> state.openSubPage(SubPage.SECURE_CONNECT), m, t)),
                        pairRow(m,
                                menuTile("\uF1EB", "Wireless", "Wi-Fi Station / Hotspot & Cellular 4G",
                                        wifiOn ? "Wi-Fi" : "4G",
                                        () -> state.openSubPage(SubPage.WIRELESS), m, t),
                                menuTile("\uF132", "VPN", "Device status & encrypted tunnel domain",
                                        vpnOn ? "Online" : "Off",
                                        () -> state.openSubPage(SubPage.VPN), m, t)));
    }

    // --- 1.1 Network ---

    private static El networkPage(ConfigState state, LayoutMetrics m, Theme t) {
        int activeTab = state.netTab.get();
        NetConfig net = state.activeNetwork();

        El tabs = segmentedTabs(new String[] { "Network 1", "Network 2", "Network 3" },
                activeTab, state.netTab::set, m, t);

        El enableCard = card(m,
                cardHeader(net.name + " Interface",
                        net.enabled ? "Enabled" : "Disabled",
                        net.enabled ? greenTint(t) : subtleBg(t),
                        net.enabled ? t.accent : mutedText(t), m, t),
                toggleRow("Enable " + net.name,
                        "MAC " + net.mac + " • " + (net.dhcp ? "DHCP mode" : "Static IPv4"),
                        net.enabled, () -> { net.enabled = !net.enabled; state.bumpNet(); }, m, t));

        boolean staticDisabled = !net.enabled || net.dhcp;
        El staticCard = card(m,
                cardHeader("Static IP",
                        staticDisabled ? "Managed by DHCP" : "Manual",
                        staticDisabled ? infoTint(t) : greenTint(t),
                        staticDisabled ? infoBlue(t) : t.accent, m, t),
                pairRow(m,
                        inputField("IP Address", net.ip, staticDisabled,
                                () -> state.openKeyboard("IP Address", net.ip, KeyboardMode.NUMERIC, v -> {
                                    net.ip = v; state.bumpNet();
                                }), m, t),
                        inputField("Subnet Mask", net.subnet, staticDisabled,
                                () -> state.openKeyboard("Subnet Mask", net.subnet, KeyboardMode.NUMERIC, v -> {
                                    net.subnet = v; state.bumpNet();
                                }), m, t)),
                pairRow(m,
                        inputField("Default Gateway", net.gateway, staticDisabled,
                                () -> state.openKeyboard("Default Gateway", net.gateway, KeyboardMode.NUMERIC, v -> {
                                    net.gateway = v; state.bumpNet();
                                }), m, t),
                        null));

        El dhcpCard = card(m,
                toggleRow("DHCP", "Obtain IP address automatically from plant DHCP server", net.dhcp, () -> {
                    net.dhcp = !net.dhcp; state.bumpNet();
                }, m, t),
                pairRow(m,
                        inputField("Host Name", net.hostName, !net.enabled,
                                () -> state.openKeyboard("Host Name", net.hostName, KeyboardMode.QWERTY, v -> {
                                    net.hostName = v; state.bumpNet();
                                }), m, t),
                        null));

        El dnsCard = card(m,
                toggleRow("DNS", "Resolve plant hostnames & EcoStruxure endpoints", net.dnsEnabled, () -> {
                    net.dnsEnabled = !net.dnsEnabled; state.bumpNet();
                }, m, t),
                alertBanner("info", "MAC : Ethernet" + (activeTab + 1) + "   " + net.mac, m, t),
                pairRow(m,
                        inputField("DNS Server Address", net.dnsServer, !net.enabled || !net.dnsEnabled,
                                () -> state.openKeyboard("DNS Server Address", net.dnsServer, KeyboardMode.NUMERIC, v -> {
                                    net.dnsServer = v; state.bumpNet();
                                }), m, t),
                        null));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(tabs, enableCard, staticCard, dhcpCard, dnsCard);
    }

    // --- 1.2 Setting ---

    private static El settingPage(ConfigState state, LayoutMetrics m, Theme t) {
        boolean buz = state.buzzerTriggerMode.get();
        String wait = state.backlightWait.get();

        El buzzerCard = card(m,
                cardHeader("Buzzer", buz ? "On" : "Off",
                        buz ? greenTint(t) : subtleBg(t), buz ? t.accent : mutedText(t), m, t),
                toggleRow("Trigger Mode", "Audible feedback on touch & alarm triggers",
                        buz, () -> { state.buzzerTriggerMode.set(!buz); state.markDirty(); }, m, t));

        El backlightCard = card(m,
                cardHeader("Backlight", wait, infoTint(t), infoBlue(t), m, t),
                choiceRow("Wait", m, t,
                        choicePill("5 Min", "5 Minutes".equals(wait),
                                () -> { state.backlightWait.set("5 Minutes"); state.markDirty(); }, m, t),
                        choicePill("10 Min", "10 Minutes".equals(wait),
                                () -> { state.backlightWait.set("10 Minutes"); state.markDirty(); }, m, t),
                        choicePill("30 Min", "30 Minutes".equals(wait),
                                () -> { state.backlightWait.set("30 Minutes"); state.markDirty(); }, m, t),
                        choicePill("Never", "Never".equals(wait),
                                () -> { state.backlightWait.set("Never"); state.markDirty(); }, m, t)));

        El optionCard = card(m,
                boldText("Option", m.titlePx, t.text),
                toggleRow("Power Supply for COM1 Port", "Provide +5V DC on COM1 pin 9",
                        state.com1PowerSupply.get(),
                        () -> { state.com1PowerSupply.set(!state.com1PowerSupply.peek()); state.markDirty(); }, m, t),
                hDivider(t),
                toggleRow("Enable Operation Switch", "Allow front-bezel hardware switch override",
                        state.operationSwitch.get(),
                        () -> { state.operationSwitch.set(!state.operationSwitch.peek()); state.markDirty(); }, m, t));

        El downloadCard = card(m,
                boldText("Download", m.titlePx, t.text),
                toggleRow("Allow Ethernet Download & Upload",
                        "Permit Vijeo Designer transfers over Ethernet",
                        state.allowEthDownload.get(),
                        () -> { state.allowEthDownload.set(!state.allowEthDownload.peek()); state.markDirty(); }, m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(buzzerCard, backlightCard, optionCard, downloadCard);
    }

    // --- 1.3 Self Test (Touch Panel / COM1 / COM2) ---

    private static El selfTestPage(ConfigState state, LayoutMetrics m, Theme t) {
        String target = state.selfTestTarget.get();
        String mode = state.com2Mode.get();
        int btnW = m.iconOnlyRail ? 114 : 138;

        El targets = card(m,
                cardHeader("Hardware Self Test Target", target, greenTint(t), t.accent, m, t),
                choiceRow("Select Target", m, t,
                        choicePill("Touch Panel", "Touch Panel".equals(target),
                                () -> state.selfTestTarget.set("Touch Panel"), m, t),
                        choicePill("COM1", "COM1".equals(target),
                                () -> state.selfTestTarget.set("COM1"), m, t),
                        choicePill("COM2", "COM2".equals(target),
                                () -> state.selfTestTarget.set("COM2"), m, t)));

        List<El> detailKids = new ArrayList<>();
        detailKids.add(boldText(target + " Diagnostics", m.titlePx, t.text));
        if ("COM2".equals(target)) {
            detailKids.add(choiceRow("Select Communication Mode", m, t,
                    choicePill("RS-232C", "RS-232C".equals(mode),
                            () -> state.com2Mode.set("RS-232C"), m, t),
                    choicePill("RS-485 2W", "RS-485 (2-Wire)".equals(mode),
                            () -> state.com2Mode.set("RS-485 (2-Wire)"), m, t),
                    choicePill("RS-485 4W", "RS-485 (4-Wire)".equals(mode),
                            () -> state.com2Mode.set("RS-485 (4-Wire)"), m, t)));
        }
        detailKids.add(alertBanner("info", state.selfTestResult.get(), m, t));
        detailKids.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .mainAlign(LvFlexAlign.ALIGN_END)
                .children(
                        button("Simulate Fail", btnW, m.btnH, false, () -> {
                            state.selfTestResult.set(target + " test FAILED: timeout / hardware mismatch");
                            state.modalMessage.set(target + " self-test failed. Verify loopback connector.");
                            state.modal.set(ModalKind.FAILED);
                        }, m, t),
                        button("Run Test", btnW, m.btnH, true, () -> {
                            String extra = "COM2".equals(target) ? " (" + mode + ")" : "";
                            state.selfTestResult.set(target + extra + ": PASS (0 errors)");
                            state.modalMessage.set(target + extra + " self-test completed successfully.");
                            state.modal.set(ModalKind.SUCCESS);
                        }, m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(targets, card(m, detailKids.toArray(new El[0])));
    }

    // --- 1.4 IO Manager (Driver config + Equipment config with all 8 fields) ---

    private static El ioPage(ConfigState state, LayoutMetrics m, Theme t) {
        int tab = state.ioTab.get();
        El tabs = segmentedTabs(new String[] { "Driver config", "Equipment config" }, tab, state.ioTab::set, m, t);

        if (tab == 0) {
            String drv = state.ioDriver.get();
            El driverCard = card(m,
                    cardHeader("Driver config", drv, greenTint(t), t.accent, m, t),
                    choiceRow("Select Driver", m, t,
                            choicePill("ModbusTCPIP02", "ModbusTCPIP02".equals(drv),
                                    () -> { state.ioDriver.set("ModbusTCPIP02"); state.markDirty(); }, m, t),
                            choicePill("OPCUA_Client01", "OPCUA_Client01".equals(drv),
                                    () -> { state.ioDriver.set("OPCUA_Client01"); state.markDirty(); }, m, t),
                            choicePill("EtherNetIP01", "EtherNetIP01".equals(drv),
                                    () -> { state.ioDriver.set("EtherNetIP01"); state.markDirty(); }, m, t)),
                    alertBanner("error", "This driver has no configuration options", m, t));
            return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                    .children(tabs, driverCard);
        }

        String eq = state.ioEquipment.get();
        boolean secEn = state.eqSecondaryEnabled.get();
        String dw = state.eqDoubleWordOrder.get();
        String asc = state.eqAsciiByteOrder.get();

        El equipSelCard = card(m,
                cardHeader("Equipment config", eq, greenTint(t), t.accent, m, t),
                choiceRow("Select Equipment", m, t,
                        choicePill("ModbusEquipment 01", "ModbusEquipment 01".equals(eq),
                                () -> state.ioEquipment.set("ModbusEquipment 01"), m, t),
                        choicePill("ATV320_Drive02", "ATV320_Drive02".equals(eq),
                                () -> state.ioEquipment.set("ATV320_Drive02"), m, t)));

        El paramsCard = card(m,
                pairRow(m,
                        inputField("IP Address", state.eqIp.get(), false,
                                () -> state.openKeyboard("Equipment IP", state.eqIp.peek(),
                                        KeyboardMode.NUMERIC, state.eqIp::set), m, t),
                        El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                .children(
                                        text("Enable Secondary IP", m.subPx, mutedText(t)),
                                        El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                .children(
                                                        choicePill("Enable", secEn,
                                                                () -> { state.eqSecondaryEnabled.set(true); state.markDirty(); }, m, t),
                                                        choicePill("Disable", !secEn,
                                                                () -> { state.eqSecondaryEnabled.set(false); state.markDirty(); }, m, t)))),
                pairRow(m,
                        inputField("Secondary IP Address", state.eqSecondaryIp.get(), !secEn,
                                () -> state.openKeyboard("Secondary IP", state.eqSecondaryIp.peek(),
                                        KeyboardMode.NUMERIC, state.eqSecondaryIp::set), m, t),
                        inputField("Unit Number", state.eqUnitNumber.get(), false,
                                () -> state.openKeyboard("Unit Number", state.eqUnitNumber.peek(),
                                        KeyboardMode.NUMERIC, state.eqUnitNumber::set), m, t)),
                pairRow(m,
                        inputField("Preferred Frame Length", state.eqFrameLength.get(), false,
                                () -> state.openKeyboard("Preferred Frame Length", state.eqFrameLength.peek(),
                                        KeyboardMode.NUMERIC, state.eqFrameLength::set), m, t),
                        El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                .children(
                                        text("Double Word Word Order", m.subPx, mutedText(t)),
                                        El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                .children(
                                                        choicePill("High Word First", "High Word First".equals(dw),
                                                                () -> { state.eqDoubleWordOrder.set("High Word First"); state.markDirty(); }, m, t),
                                                        choicePill("Low Word First", "Low Word First".equals(dw),
                                                                () -> { state.eqDoubleWordOrder.set("Low Word First"); state.markDirty(); }, m, t)))),
                choiceRow("ASCII Display Byte Order", m, t,
                        choicePill("Low Byte First", "Low Byte First".equals(asc),
                                () -> { state.eqAsciiByteOrder.set("Low Byte First"); state.markDirty(); }, m, t),
                        choicePill("High Byte First", "High Byte First".equals(asc),
                                () -> { state.eqAsciiByteOrder.set("High Byte First"); state.markDirty(); }, m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(tabs, equipSelCard, paramsCard);
    }

    // --- 1.5 Web Gate (3 policies + interactive IP list with Add & Delete) ---

    private static El webGatePage(ConfigState state, LayoutMetrics m, Theme t) {
        int pol = state.webGatePolicy.get();
        state.webGateListVer.get();
        int selIdx = state.webGateSelectedIdx.get();

        List<El> ipRows = new ArrayList<>();
        ipRows.add(cardHeader("List of entered IP address", state.webGateIpList.size() + " IPs",
                infoTint(t), infoBlue(t), m, t));
        if (state.webGateIpList.isEmpty()) {
            ipRows.add(alertBanner("info", "No IP addresses entered. Tap Add to append an address.", m, t));
        } else {
            for (int i = 0; i < state.webGateIpList.size(); i++) {
                final int idx = i;
                String ip = state.webGateIpList.get(i);
                boolean sel = (idx == selIdx);
                ipRows.add(El.box().width(Layout.pct(100)).height(m.iconOnlyRail ? 32 : 38).padAll(0).radius(6)
                        .bgColor(sel ? greenTint(t) : subtleBg(t))
                        .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(sel ? t.accent : borderCol(t)))
                        .prop(PropId.CLICKABLE, 1).scrollable(false).scrollbarMode(0)
                        .onClicked(() -> state.webGateSelectedIdx.set(idx))
                        .children(
                                text(ip, m.bodyPx, sel ? t.accent : t.text).align(LvAlign.LEFT_MID).x(12),
                                text(sel ? "Selected" : "", m.subPx, t.accent).align(LvAlign.RIGHT_MID).x(-12)));
            }
        }
        ipRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        button("+ Add", 96, m.btnH, true, () ->
                                state.openKeyboard("Add Web Gate IP", "192.168.1.", KeyboardMode.NUMERIC, ip -> {
                                    if (!ip.trim().isEmpty()) {
                                        state.webGateIpList.add(ip.trim());
                                        state.webGateSelectedIdx.set(state.webGateIpList.size() - 1);
                                        state.webGateListVer.set(state.webGateListVer.peek() + 1);
                                    }
                                }), m, t),
                        button("Delete", 96, m.btnH, false, () -> {
                            int idx = state.webGateSelectedIdx.peek();
                            if (idx >= 0 && idx < state.webGateIpList.size()) {
                                state.webGateIpList.remove(idx);
                                state.webGateSelectedIdx.set(Math.max(0, Math.min(idx, state.webGateIpList.size() - 1)));
                                state.webGateListVer.set(state.webGateListVer.peek() + 1);
                                state.markDirty();
                            }
                        }, m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        card(m,
                                cardHeader("Web Gate Access Control",
                                        pol == 0 ? "Allow All" : (pol == 1 ? "Allowlist" : "Blocklist"),
                                        pol == 0 ? warnTint(t) : greenTint(t),
                                        pol == 0 ? warnCol(t) : t.accent, m, t),
                                radioRow("Allow access from all IP address", pol == 0,
                                        () -> { state.webGatePolicy.set(0); state.markDirty(); }, m, t),
                                hDivider(t),
                                radioRow("Allow access only entered IP address", pol == 1,
                                        () -> { state.webGatePolicy.set(1); state.markDirty(); }, m, t),
                                hDivider(t),
                                radioRow("Reject access only entered IP address", pol == 2,
                                        () -> { state.webGatePolicy.set(2); state.markDirty(); }, m, t)),
                        card(m, ipRows.toArray(new El[0])));
    }

    // --- 1.6 Secure Connect (Access Control + Connection Status + 6 Parameters) ---

    private static El secureConnectPage(ConfigState state, LayoutMetrics m, Theme t) {
        boolean en = state.secureConnectAccess.get();
        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        card(m,
                                boldText("Secure connect SiteManager Embedded", m.titlePx, t.text),
                                toggleRow("Access Control", "Enable encrypted SiteManager Embedded agent",
                                        en, () -> { state.secureConnectAccess.set(!en); state.markDirty(); }, m, t),
                                alertBanner(en ? "success" : "error",
                                        en ? "Connection Status: Connected (TLS 1.3)" : "Connection Status: Disconnected",
                                        m, t)),
                        card(m,
                                boldText("Parameters", m.titlePx, t.text),
                                pairRow(m,
                                        inputField("SME Version", state.smeVersion.get(), true, null, m, t),
                                        inputField("Server Address", state.smeServerAddress.get(), !en,
                                                () -> state.openKeyboard("Server Address", state.smeServerAddress.peek(),
                                                        KeyboardMode.QWERTY, state.smeServerAddress::set), m, t)),
                                pairRow(m,
                                        inputField("Domain Token", state.smeDomainToken.get(), !en,
                                                () -> state.openKeyboard("Domain Token", state.smeDomainToken.peek(),
                                                        KeyboardMode.QWERTY, state.smeDomainToken::set), m, t),
                                        inputField("Proxy Address", state.smeProxyAddress.get(), !en,
                                                () -> state.openKeyboard("Proxy Address", state.smeProxyAddress.peek(),
                                                        KeyboardMode.QWERTY, state.smeProxyAddress::set), m, t)),
                                pairRow(m,
                                        inputField("Proxy User", state.smeProxyUser.get(), !en,
                                                () -> state.openKeyboard("Proxy User", state.smeProxyUser.peek(),
                                                        KeyboardMode.QWERTY, state.smeProxyUser::set), m, t),
                                        inputField("Proxy Password", state.smeProxyPassword.get(), !en,
                                                () -> state.openKeyboard("Proxy Password", state.smeProxyPassword.peek(),
                                                        KeyboardMode.QWERTY, state.smeProxyPassword::set), m, t))));
    }

    // --- 1.7 Wireless (Station + Hotspot/AP + Cellular 4G SIM/APN) ---

    private static El wirelessPage(ConfigState state, LayoutMetrics m, Theme t) {
        int tab = state.wirelessTab.get();
        El tabs = segmentedTabs(new String[] { "Wifi", "4G" }, tab, state.wirelessTab::set, m, t);
        if (tab == 1) {
            return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                    .children(tabs, cellular4gSection(state, m, t));
        }

        boolean wifiOn = state.wifiEnabled.get();
        String mode = state.wifiMode.get();
        boolean isHotspot = "Hotspot/Access Point".equals(mode);
        NetConfig net = state.networks[0];
        state.netVersion.get();

        El ctrlCard = card(m,
                cardHeader("WiFi Module Control", wifiOn ? "Enabled" : "Off",
                        wifiOn ? greenTint(t) : subtleBg(t), wifiOn ? t.accent : mutedText(t), m, t),
                toggleRow("Enable Wi-Fi Radio", null, wifiOn,
                        () -> { state.wifiEnabled.set(!wifiOn); state.markDirty(); }, m, t),
                hDivider(t),
                choiceRow("Operation Mode", m, t,
                        choicePill("Device/Station", !isHotspot,
                                () -> { state.wifiMode.set("Device/Station"); state.markDirty(); }, m, t),
                        choicePill("Hotspot/Access Point", isHotspot,
                                () -> { state.wifiMode.set("Hotspot/Access Point"); state.markDirty(); }, m, t)));

        if (isHotspot) {
            boolean showPw = state.hotspotShowPass.get();
            String enc = state.hotspotEncryption.get();
            String band = state.hotspotBand.get();
            El apCard = card(m,
                    cardHeader("Hotspot Configuration", band, infoTint(t), infoBlue(t), m, t),
                    pairRow(m,
                            inputField("SSID Name", state.hotspotSsid.get(), !wifiOn,
                                    () -> state.openKeyboard("Hotspot SSID", state.hotspotSsid.peek(),
                                            KeyboardMode.QWERTY, state.hotspotSsid::set), m, t),
                            El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                    .children(
                                            text("Encryption Mode", m.subPx, mutedText(t)),
                                            El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                    .children(
                                                            choicePill("WPA2-Personal", "WPA2-Personal".equals(enc),
                                                                    () -> { state.hotspotEncryption.set("WPA2-Personal"); state.markDirty(); }, m, t),
                                                            choicePill("WPA3-Personal", "WPA3-Personal".equals(enc),
                                                                    () -> { state.hotspotEncryption.set("WPA3-Personal"); state.markDirty(); }, m, t)))),
                    pairRow(m,
                            inputField("Password", showPw ? state.hotspotPassword.get() : "••••••••••", !wifiOn,
                                    () -> state.openKeyboard("Hotspot Password", state.hotspotPassword.peek(),
                                            KeyboardMode.QWERTY, state.hotspotPassword::set), m, t),
                            El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                    .children(
                                            text("Frequency Band", m.subPx, mutedText(t)),
                                            El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                    .children(
                                                            choicePill("2.4GHz", "2.4GHz".equals(band),
                                                                    () -> { state.hotspotBand.set("2.4GHz"); state.markDirty(); }, m, t),
                                                            choicePill("5GHz", "5GHz".equals(band),
                                                                    () -> { state.hotspotBand.set("5GHz"); state.markDirty(); }, m, t)))),
                    toggleRow("Show Hotspot Password", null, showPw,
                            () -> state.hotspotShowPass.set(!showPw), m, t));

            El localIpCard = card(m,
                    boldText("Local IP Configuration", m.titlePx, t.text),
                    pairRow(m,
                            inputField("IP Address", net.ip, !wifiOn,
                                    () -> state.openKeyboard("Local IP Address", net.ip, KeyboardMode.NUMERIC, v -> {
                                        net.ip = v; state.bumpNet();
                                    }), m, t),
                            inputField("Subnet Mask", net.subnet, !wifiOn,
                                    () -> state.openKeyboard("Local Subnet Mask", net.subnet, KeyboardMode.NUMERIC, v -> {
                                        net.subnet = v; state.bumpNet();
                                    }), m, t)),
                    hDivider(t),
                    toggleRow("HMI Local Ethernet Passthrough", "Advanced: bridge Hotspot clients to local Ethernet",
                            state.wifiPassthrough.get(),
                            () -> { state.wifiPassthrough.set(!state.wifiPassthrough.peek()); state.markDirty(); }, m, t));

            return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                    .children(tabs, ctrlCard, apCard, localIpCard);
        }

        // Device/Station mode
        String curSsid = state.connectedSsid.get();
        List<El> netRows = new ArrayList<>();
        netRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        boldText("Available Networks", m.titlePx, t.text).flexGrow(1),
                        button(m.iconOnlyRail ? "Scan" : "Scan for Networks",
                                m.iconOnlyRail ? 64 : 148, m.btnH - 2, false, () -> {
                                    state.modalMessage.set("Scanned " + state.wifiNetworks.size() + " wireless networks nearby.");
                                    state.modal.set(ModalKind.SUCCESS);
                                }, m, t)));

        int rowH = m.iconOnlyRail ? 44 : 52;
        for (WifiNetwork wn : state.wifiNetworks) {
            boolean isConn = wifiOn && wn.ssid.equals(curSsid);
            netRows.add(El.row(10).width(Layout.pct(100)).height(rowH).padAll(m.iconOnlyRail ? 8 : 10).radius(6)
                    .bgColor(isConn ? greenTint(t) : subtleBg(t))
                    .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(isConn ? t.accent : borderCol(t)))
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .prop(PropId.CLICKABLE, wifiOn ? 1 : 0)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> {
                        if (wifiOn) { state.connectedSsid.set(wn.ssid); state.markDirty(); }
                    })
                    .children(
                            icon("\uF1EB", m.bodyPx, isConn ? t.accent : mutedText(t)),
                            El.column(1).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                    .prop(PropId.CLICKABLE, 0)
                                    .children(
                                            boldText(wn.ssid, m.bodyPx, t.text),
                                            text(wn.security, m.subPx, mutedText(t))),
                            isConn && !m.iconOnlyRail
                                    ? statusPill("Connected", cardBg(t), t.accent, m)
                                    : signalBars(wn.signal, isConn ? t.accent : mutedText(t))));
        }

        netRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .mainAlign(LvFlexAlign.ALIGN_END)
                .children(button(m.iconOnlyRail ? "+ Hidden WiFi" : "+ Join Hidden Network...",
                        m.iconOnlyRail ? 126 : 190, m.btnH, false,
                        () -> state.modal.set(ModalKind.HIDDEN_WIFI), m, t)));

        El ipCard = card(m,
                boldText("IP Configuration", m.titlePx, t.text),
                pairRow(m,
                        inputField("IP Address", net.ip, !wifiOn || net.dhcp,
                                () -> state.openKeyboard("WiFi IP Address", net.ip, KeyboardMode.NUMERIC, v -> {
                                    net.ip = v; state.bumpNet();
                                }), m, t),
                        inputField("Subnet Mask", net.subnet, !wifiOn || net.dhcp,
                                () -> state.openKeyboard("WiFi Subnet Mask", net.subnet, KeyboardMode.NUMERIC, v -> {
                                    net.subnet = v; state.bumpNet();
                                }), m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(tabs, ctrlCard, card(m, netRows.toArray(new El[0])), ipCard);
    }

    private static El signalBars(int level, int activeCol) {
        int dim = 0xFF475569;
        return El.row(2).style(PLAIN_SLOT).width(22).height(16)
                .crossAlign(LvFlexAlign.ALIGN_END).prop(PropId.CLICKABLE, 0)
                .children(
                        El.box().width(4).height(6).padAll(0).radius(1).borderWidth(0)
                                .bgColor(level >= 1 ? activeCol : dim).prop(PropId.CLICKABLE, 0),
                        El.box().width(4).height(11).padAll(0).radius(1).borderWidth(0)
                                .bgColor(level >= 2 ? activeCol : dim).prop(PropId.CLICKABLE, 0),
                        El.box().width(4).height(16).padAll(0).radius(1).borderWidth(0)
                                .bgColor(level >= 3 ? activeCol : dim).prop(PropId.CLICKABLE, 0));
    }

    private static El cellular4gSection(ConfigState state, LayoutMetrics m, Theme t) {
        boolean on = state.cellularEnabled.get();
        boolean auto = state.cellularAutoTrigger.get();
        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        card(m,
                                cardHeader("Cellular 4G", on ? "Connected" : "Disabled",
                                        on ? greenTint(t) : subtleBg(t), on ? t.accent : mutedText(t), m, t),
                                toggleRow("4G Network Connection", "Industrial LTE uplink modem",
                                        on, () -> { state.cellularEnabled.set(!on); state.markDirty(); }, m, t)),
                        card(m,
                                boldText("SIM Card Information", m.titlePx, t.text),
                                pairRow(m,
                                        inputField("Carrier", on ? "China Mobile / Unicom" : "N/A", true, null, m, t),
                                        inputField("Status", on ? "Ready (4G LTE)" : "Disabled", true, null, m, t)),
                                pairRow(m,
                                        inputField("IMEI", "864230058921447", true, null, m, t),
                                        inputField("ICCID", "89860012345678901234", true, null, m, t))),
                        card(m,
                                boldText("APN Settings", m.titlePx, t.text),
                                pairRow(m,
                                        inputField("IP Address", state.cellularIp.get(), !on || auto,
                                                () -> state.openKeyboard("4G IP Address", state.cellularIp.peek(),
                                                        KeyboardMode.NUMERIC, state.cellularIp::set), m, t),
                                        inputField("Subnet Mask", state.cellularSubnet.get(), !on || auto,
                                                () -> state.openKeyboard("4G Subnet Mask", state.cellularSubnet.peek(),
                                                        KeyboardMode.NUMERIC, state.cellularSubnet::set), m, t))),
                        card(m,
                                choiceRow("Trigger Mode", m, t,
                                        choicePill("Auto", auto,
                                                () -> { state.cellularAutoTrigger.set(true); state.markDirty(); }, m, t),
                                        choicePill("Manual", !auto,
                                                () -> { state.cellularAutoTrigger.set(false); state.markDirty(); }, m, t)),
                                alertBanner("info", "Carrier settings are automatically detected from the SIM card.", m, t)));
    }

    // --- 1.8 VPN (Device Status + Server Domain + Connection Status) ---

    private static El vpnPage(ConfigState state, LayoutMetrics m, Theme t) {
        boolean on = state.vpnEnabled.get();
        return card(m,
                alertBanner("info", "Device Status: Online", m, t),
                toggleRow("VPN Settings", "Encrypted plant remote access tunnel",
                        on, () -> { state.vpnEnabled.set(!on); state.markDirty(); }, m, t),
                hDivider(t),
                inputField("Server Domain", state.vpnDomain.get(), !on,
                        () -> state.openKeyboard("Server Domain", state.vpnDomain.peek(),
                                KeyboardMode.QWERTY, state.vpnDomain::set), m, t),
                alertBanner(on ? "success" : "error",
                        on ? "Connection Status: Connected" : "Connection Status: Disconnected", m, t));
    }

    private static El radioRow(String label, boolean selected, El.Handler onClick,
                               LayoutMetrics m, Theme t) {
        return El.row(10).style(PLAIN_SLOT).width(Layout.pct(100)).height(m.iconOnlyRail ? 28 : 34)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .prop(PropId.CLICKABLE, 1)
                .onClicked(onClick)
                .children(
                        El.box().width(18).height(18).padAll(0).radius(9)
                                .bgColor(selected ? t.accent : inputBg(t))
                                .borderWidth(2).prop(PropId.BORDER_COLOR, Color.of(selected ? t.accent : inputBorder(t)))
                                .prop(PropId.CLICKABLE, 0).scrollable(false).scrollbarMode(0)
                                .children(El.box().width(selected ? 7 : 0).height(selected ? 7 : 0)
                                        .padAll(0).radius(4).bgColor(0xFFFFFFFF).borderWidth(0)
                                        .align(LvAlign.CENTER).prop(PropId.CLICKABLE, 0)),
                        text(label, m.bodyPx, t.text).flexGrow(1));
    }
}
