package io.lvjb.demo.schneider;

import io.lvjb.demo.schneider.ConfigIntent.*;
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
import java.util.function.Consumer;

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Pure MVI View functions for all Offline screens (1.0 - 1.8).
 * Reads immutable {@link ConfigState} and emits {@link ConfigIntent} — zero direct mutations.
 */
public final class OfflinePages {

    private OfflinePages() {}

    public static El render(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        switch (s.subPage) {
            case NETWORK:        return networkPage(s, dispatch, m, t);
            case SETTING:        return settingPage(s, dispatch, m, t);
            case SELF_TEST:      return selfTestPage(s, dispatch, m, t);
            case IO:             return ioPage(s, dispatch, m, t);
            case WEB_GATE:       return webGatePage(s, dispatch, m, t);
            case SECURE_CONNECT: return secureConnectPage(s, dispatch, m, t);
            case WIRELESS:       return wirelessPage(s, dispatch, m, t);
            case VPN:            return vpnPage(s, dispatch, m, t);
            default:             return overviewDashboard(s, dispatch, m, t);
        }
    }

    private static El overviewDashboard(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        NetConfig eth1 = s.networks.get(0);
        El kpiRow = pairRow(m,
                kpiCard("Ethernet 1", eth1.enabled ? eth1.ip : "Disabled",
                        eth1.dhcp ? "DHCP Active • " + eth1.mac : "Static IP • " + eth1.mac,
                        eth1.enabled ? t.accent : mutedText(t),
                        () -> dispatch.accept(new OpenSubPage(SubPage.NETWORK)), m, t),
                kpiCard("Wireless & VPN",
                        s.wifiEnabled ? ("Hotspot/Access Point".equals(s.wifiMode)
                                ? s.hotspotSsid : s.connectedSsid) : "Wi-Fi Off",
                        s.vpnEnabled ? "VPN Connected • 4G Ready" : "VPN Disconnected",
                        s.wifiEnabled ? t.accent : warnCol(t),
                        () -> dispatch.accept(new OpenSubPage(SubPage.WIRELESS)), m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        kpiRow,
                        pairRow(m,
                                menuTile("\uF1EB", "Network", "Network 1-3, Static IP, DHCP, DNS",
                                        eth1.enabled ? "Up" : "Off",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.NETWORK)), m, t),
                                menuTile("\uF013", "Setting", "Buzzer, Backlight Wait, COM1, Download",
                                        s.backlightWait,
                                        () -> dispatch.accept(new OpenSubPage(SubPage.SETTING)), m, t)),
                        pairRow(m,
                                menuTile("\uF0AD", "Self Test", "Touch Panel, COM1 & COM2 diagnostics",
                                        s.selfTestTarget,
                                        () -> dispatch.accept(new OpenSubPage(SubPage.SELF_TEST)), m, t),
                                menuTile("\uF1E6", "IO Manager", "Driver config & Equipment parameters",
                                        "PLC",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.IO)), m, t)),
                        pairRow(m,
                                menuTile("\uF0AC", "Web Gate", "IP allowlist / blocklist access control",
                                        s.webGatePolicy == 0 ? "Open" : "Filtered",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.WEB_GATE)), m, t),
                                menuTile("\uF023", "Secure Connect", "SiteManager Embedded & Proxy settings",
                                        s.secureConnectAccess ? "Active" : "Off",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.SECURE_CONNECT)), m, t)),
                        pairRow(m,
                                menuTile("\uF1EB", "Wireless", "Wi-Fi Station / Hotspot & Cellular 4G",
                                        s.wifiEnabled ? "Wi-Fi" : "4G",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.WIRELESS)), m, t),
                                menuTile("\uF132", "VPN", "Device status & encrypted tunnel domain",
                                        s.vpnEnabled ? "Online" : "Off",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.VPN)), m, t)));
    }

    // --- 1.1 Network ---

    private static El networkPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        NetConfig net = s.activeNetwork();
        El tabs = segmentedTabs(new String[] { "Network 1", "Network 2", "Network 3" },
                s.netTab, idx -> dispatch.accept(new SelectNetTab(idx)), m, t);

        El enableCard = card(m,
                cardHeader(net.name + " Interface",
                        net.enabled ? "Enabled" : "Disabled",
                        net.enabled ? greenTint(t) : subtleBg(t),
                        net.enabled ? t.accent : mutedText(t), m, t),
                toggleRow("Enable " + net.name,
                        "MAC " + net.mac + " • " + (net.dhcp ? "DHCP mode" : "Static IPv4"),
                        net.enabled, () -> dispatch.accept(new ToggleNetEnabled()), m, t));

        boolean staticDisabled = !net.enabled || net.dhcp;
        El staticCard = card(m,
                cardHeader("Static IP",
                        staticDisabled ? "Managed by DHCP" : "Manual",
                        staticDisabled ? infoTint(t) : greenTint(t),
                        staticDisabled ? infoBlue(t) : t.accent, m, t),
                pairRow(m,
                        inputField("IP Address", net.ip, staticDisabled,
                                () -> dispatch.accept(new OpenKeyboard("IP Address", net.ip, KeyboardMode.NUMERIC,
                                        v -> new SetNetField(SetNetField.Field.IP, v))), m, t),
                        inputField("Subnet Mask", net.subnet, staticDisabled,
                                () -> dispatch.accept(new OpenKeyboard("Subnet Mask", net.subnet, KeyboardMode.NUMERIC,
                                        v -> new SetNetField(SetNetField.Field.SUBNET, v))), m, t)),
                pairRow(m,
                        inputField("Default Gateway", net.gateway, staticDisabled,
                                () -> dispatch.accept(new OpenKeyboard("Default Gateway", net.gateway, KeyboardMode.NUMERIC,
                                        v -> new SetNetField(SetNetField.Field.GATEWAY, v))), m, t),
                        null));

        El dhcpCard = card(m,
                toggleRow("DHCP", "Obtain IP address automatically from plant DHCP server",
                        net.dhcp, () -> dispatch.accept(new ToggleNetDhcp()), m, t),
                pairRow(m,
                        inputField("Host Name", net.hostName, !net.enabled,
                                () -> dispatch.accept(new OpenKeyboard("Host Name", net.hostName, KeyboardMode.QWERTY,
                                        v -> new SetNetField(SetNetField.Field.HOST_NAME, v))), m, t),
                        null));

        El dnsCard = card(m,
                toggleRow("DNS", "Resolve plant hostnames & EcoStruxure endpoints",
                        net.dnsEnabled, () -> dispatch.accept(new ToggleNetDns()), m, t),
                alertBanner("info", "MAC : Ethernet" + (s.netTab + 1) + "   " + net.mac, m, t),
                pairRow(m,
                        inputField("DNS Server Address", net.dnsServer, !net.enabled || !net.dnsEnabled,
                                () -> dispatch.accept(new OpenKeyboard("DNS Server Address", net.dnsServer, KeyboardMode.NUMERIC,
                                        v -> new SetNetField(SetNetField.Field.DNS_SERVER, v))), m, t),
                        null));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(tabs, enableCard, staticCard, dhcpCard, dnsCard);
    }

    // --- 1.2 Setting ---

    private static El settingPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        El buzzerCard = card(m,
                cardHeader("Buzzer", s.buzzerTriggerMode ? "On" : "Off",
                        s.buzzerTriggerMode ? greenTint(t) : subtleBg(t),
                        s.buzzerTriggerMode ? t.accent : mutedText(t), m, t),
                toggleRow("Trigger Mode", "Audible feedback on touch & alarm triggers",
                        s.buzzerTriggerMode, () -> dispatch.accept(new ToggleBuzzer()), m, t));

        El backlightCard = card(m,
                cardHeader("Backlight", s.backlightWait, infoTint(t), infoBlue(t), m, t),
                choiceRow("Wait", m, t,
                        choicePill("5 Min", "5 Minutes".equals(s.backlightWait),
                                () -> dispatch.accept(new SetBacklightWait("5 Minutes")), m, t),
                        choicePill("10 Min", "10 Minutes".equals(s.backlightWait),
                                () -> dispatch.accept(new SetBacklightWait("10 Minutes")), m, t),
                        choicePill("30 Min", "30 Minutes".equals(s.backlightWait),
                                () -> dispatch.accept(new SetBacklightWait("30 Minutes")), m, t),
                        choicePill("Never", "Never".equals(s.backlightWait),
                                () -> dispatch.accept(new SetBacklightWait("Never")), m, t)));

        El optionCard = card(m,
                boldText("Option", m.titlePx, t.text),
                toggleRow("Power Supply for COM1 Port", "Provide +5V DC on COM1 pin 9",
                        s.com1PowerSupply, () -> dispatch.accept(new ToggleCom1Power()), m, t),
                hDivider(t),
                toggleRow("Enable Operation Switch", "Allow front-bezel hardware switch override",
                        s.operationSwitch, () -> dispatch.accept(new ToggleOperationSwitch()), m, t));

        El downloadCard = card(m,
                boldText("Download", m.titlePx, t.text),
                toggleRow("Allow Ethernet Download & Upload",
                        "Permit Vijeo Designer transfers over Ethernet",
                        s.allowEthDownload, () -> dispatch.accept(new ToggleEthDownload()), m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(buzzerCard, backlightCard, optionCard, downloadCard);
    }

    // --- 1.3 Self Test ---

    private static El selfTestPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        int btnW = m.iconOnlyRail ? 114 : 138;
        El targets = card(m,
                cardHeader("Hardware Self Test Target", s.selfTestTarget, greenTint(t), t.accent, m, t),
                choiceRow("Select Target", m, t,
                        choicePill("Touch Panel", "Touch Panel".equals(s.selfTestTarget),
                                () -> dispatch.accept(new SelectSelfTestTarget("Touch Panel")), m, t),
                        choicePill("COM1", "COM1".equals(s.selfTestTarget),
                                () -> dispatch.accept(new SelectSelfTestTarget("COM1")), m, t),
                        choicePill("COM2", "COM2".equals(s.selfTestTarget),
                                () -> dispatch.accept(new SelectSelfTestTarget("COM2")), m, t)));

        List<El> detailKids = new ArrayList<>();
        detailKids.add(boldText(s.selfTestTarget + " Diagnostics", m.titlePx, t.text));
        if ("COM2".equals(s.selfTestTarget)) {
            detailKids.add(choiceRow("Select Communication Mode", m, t,
                    choicePill("RS-232C", "RS-232C".equals(s.com2Mode),
                            () -> dispatch.accept(new SelectCom2Mode("RS-232C")), m, t),
                    choicePill("RS-485 2W", "RS-485 (2-Wire)".equals(s.com2Mode),
                            () -> dispatch.accept(new SelectCom2Mode("RS-485 (2-Wire)")), m, t),
                    choicePill("RS-485 4W", "RS-485 (4-Wire)".equals(s.com2Mode),
                            () -> dispatch.accept(new SelectCom2Mode("RS-485 (4-Wire)")), m, t)));
        }
        detailKids.add(alertBanner("info", s.selfTestResult, m, t));
        detailKids.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .mainAlign(LvFlexAlign.ALIGN_END)
                .children(
                        button("Simulate Fail", btnW, m.btnH, false,
                                () -> dispatch.accept(new RunSelfTest(true)), m, t),
                        button("Run Test", btnW, m.btnH, true,
                                () -> dispatch.accept(new RunSelfTest(false)), m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(targets, card(m, detailKids.toArray(new El[0])));
    }

    // --- 1.4 IO Manager ---

    private static El ioPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        El tabs = segmentedTabs(new String[] { "Driver config", "Equipment config" },
                s.ioTab, idx -> dispatch.accept(new SelectIoTab(idx)), m, t);

        if (s.ioTab == 0) {
            El driverCard = card(m,
                    cardHeader("Driver config", s.ioDriver, greenTint(t), t.accent, m, t),
                    choiceRow("Select Driver", m, t,
                            choicePill("ModbusTCPIP02", "ModbusTCPIP02".equals(s.ioDriver),
                                    () -> dispatch.accept(new SelectIoDriver("ModbusTCPIP02")), m, t),
                            choicePill("OPCUA_Client01", "OPCUA_Client01".equals(s.ioDriver),
                                    () -> dispatch.accept(new SelectIoDriver("OPCUA_Client01")), m, t),
                            choicePill("EtherNetIP01", "EtherNetIP01".equals(s.ioDriver),
                                    () -> dispatch.accept(new SelectIoDriver("EtherNetIP01")), m, t)),
                    alertBanner("error", "This driver has no configuration options", m, t));
            return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                    .children(tabs, driverCard);
        }

        El equipSelCard = card(m,
                cardHeader("Equipment config", s.ioEquipment, greenTint(t), t.accent, m, t),
                choiceRow("Select Equipment", m, t,
                        choicePill("ModbusEquipment 01", "ModbusEquipment 01".equals(s.ioEquipment),
                                () -> dispatch.accept(new SelectIoEquipment("ModbusEquipment 01")), m, t),
                        choicePill("ATV320_Drive02", "ATV320_Drive02".equals(s.ioEquipment),
                                () -> dispatch.accept(new SelectIoEquipment("ATV320_Drive02")), m, t)));

        El paramsCard = card(m,
                pairRow(m,
                        inputField("IP Address", s.eqIp, false,
                                () -> dispatch.accept(new OpenKeyboard("Equipment IP", s.eqIp, KeyboardMode.NUMERIC,
                                        v -> new SetEqField(SetEqField.Field.IP, v))), m, t),
                        El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                .children(
                                        text("Enable Secondary IP", m.subPx, mutedText(t)),
                                        El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                .children(
                                                        choicePill("Enable", s.eqSecondaryEnabled,
                                                                () -> dispatch.accept(new SetEqSecondaryEnabled(true)), m, t),
                                                        choicePill("Disable", !s.eqSecondaryEnabled,
                                                                () -> dispatch.accept(new SetEqSecondaryEnabled(false)), m, t)))),
                pairRow(m,
                        inputField("Secondary IP Address", s.eqSecondaryIp, !s.eqSecondaryEnabled,
                                () -> dispatch.accept(new OpenKeyboard("Secondary IP", s.eqSecondaryIp, KeyboardMode.NUMERIC,
                                        v -> new SetEqField(SetEqField.Field.SECONDARY_IP, v))), m, t),
                        inputField("Unit Number", s.eqUnitNumber, false,
                                () -> dispatch.accept(new OpenKeyboard("Unit Number", s.eqUnitNumber, KeyboardMode.NUMERIC,
                                        v -> new SetEqField(SetEqField.Field.UNIT_NUMBER, v))), m, t)),
                pairRow(m,
                        inputField("Preferred Frame Length", s.eqFrameLength, false,
                                () -> dispatch.accept(new OpenKeyboard("Preferred Frame Length", s.eqFrameLength, KeyboardMode.NUMERIC,
                                        v -> new SetEqField(SetEqField.Field.FRAME_LENGTH, v))), m, t),
                        El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                .children(
                                        text("Double Word Word Order", m.subPx, mutedText(t)),
                                        El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                .children(
                                                        choicePill("High Word First", "High Word First".equals(s.eqDoubleWordOrder),
                                                                () -> dispatch.accept(new SetEqField(SetEqField.Field.DOUBLE_WORD_ORDER, "High Word First")), m, t),
                                                        choicePill("Low Word First", "Low Word First".equals(s.eqDoubleWordOrder),
                                                                () -> dispatch.accept(new SetEqField(SetEqField.Field.DOUBLE_WORD_ORDER, "Low Word First")), m, t)))),
                choiceRow("ASCII Display Byte Order", m, t,
                        choicePill("Low Byte First", "Low Byte First".equals(s.eqAsciiByteOrder),
                                () -> dispatch.accept(new SetEqField(SetEqField.Field.ASCII_BYTE_ORDER, "Low Byte First")), m, t),
                        choicePill("High Byte First", "High Byte First".equals(s.eqAsciiByteOrder),
                                () -> dispatch.accept(new SetEqField(SetEqField.Field.ASCII_BYTE_ORDER, "High Byte First")), m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(tabs, equipSelCard, paramsCard);
    }

    // --- 1.5 Web Gate ---

    private static El webGatePage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        List<El> ipRows = new ArrayList<>();
        ipRows.add(cardHeader("List of entered IP address", s.webGateIpList.size() + " IPs",
                infoTint(t), infoBlue(t), m, t));
        if (s.webGateIpList.isEmpty()) {
            ipRows.add(alertBanner("info", "No IP addresses entered. Tap Add to append an address.", m, t));
        } else {
            for (int i = 0; i < s.webGateIpList.size(); i++) {
                final int idx = i;
                String ip = s.webGateIpList.get(i);
                boolean sel = (idx == s.webGateSelectedIdx);
                ipRows.add(El.box().width(Layout.pct(100)).height(m.iconOnlyRail ? 32 : 38).padAll(0).radius(6)
                        .bgColor(sel ? greenTint(t) : subtleBg(t))
                        .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(sel ? t.accent : borderCol(t)))
                        .prop(PropId.CLICKABLE, 1).scrollable(false).scrollbarMode(0)
                        .onClicked(() -> dispatch.accept(new SelectWebGateIpIdx(idx)))
                        .children(
                                text(ip, m.bodyPx, sel ? t.accent : t.text).align(LvAlign.LEFT_MID).x(12),
                                text(sel ? "Selected" : "", m.subPx, t.accent).align(LvAlign.RIGHT_MID).x(-12)));
            }
        }
        ipRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        button("+ Add", 96, m.btnH, true, () ->
                                dispatch.accept(new OpenKeyboard("Add Web Gate IP", "192.168.1.",
                                        KeyboardMode.NUMERIC, AddWebGateIp::new)), m, t),
                        button("Delete", 96, m.btnH, false,
                                () -> dispatch.accept(new DeleteSelectedWebGateIp()), m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        card(m,
                                cardHeader("Web Gate Access Control",
                                        s.webGatePolicy == 0 ? "Allow All" : (s.webGatePolicy == 1 ? "Allowlist" : "Blocklist"),
                                        s.webGatePolicy == 0 ? warnTint(t) : greenTint(t),
                                        s.webGatePolicy == 0 ? warnCol(t) : t.accent, m, t),
                                radioRow("Allow access from all IP address", s.webGatePolicy == 0,
                                        () -> dispatch.accept(new SelectWebGatePolicy(0)), m, t),
                                hDivider(t),
                                radioRow("Allow access only entered IP address", s.webGatePolicy == 1,
                                        () -> dispatch.accept(new SelectWebGatePolicy(1)), m, t),
                                hDivider(t),
                                radioRow("Reject access only entered IP address", s.webGatePolicy == 2,
                                        () -> dispatch.accept(new SelectWebGatePolicy(2)), m, t)),
                        card(m, ipRows.toArray(new El[0])));
    }

    // --- 1.6 Secure Connect ---

    private static El secureConnectPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        boolean en = s.secureConnectAccess;
        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        card(m,
                                boldText("Secure connect SiteManager Embedded", m.titlePx, t.text),
                                toggleRow("Access Control", "Enable encrypted SiteManager Embedded agent",
                                        en, () -> dispatch.accept(new ToggleSecureConnect()), m, t),
                                alertBanner(en ? "success" : "error",
                                        en ? "Connection Status: Connected (TLS 1.3)" : "Connection Status: Disconnected",
                                        m, t)),
                        card(m,
                                boldText("Parameters", m.titlePx, t.text),
                                pairRow(m,
                                        inputField("SME Version", s.smeVersion, true, null, m, t),
                                        inputField("Server Address", s.smeServerAddress, !en,
                                                () -> dispatch.accept(new OpenKeyboard("Server Address", s.smeServerAddress,
                                                        KeyboardMode.QWERTY, v -> new SetSmeField(SetSmeField.Field.SERVER, v))), m, t)),
                                pairRow(m,
                                        inputField("Domain Token", s.smeDomainToken, !en,
                                                () -> dispatch.accept(new OpenKeyboard("Domain Token", s.smeDomainToken,
                                                        KeyboardMode.QWERTY, v -> new SetSmeField(SetSmeField.Field.TOKEN, v))), m, t),
                                        inputField("Proxy Address", s.smeProxyAddress, !en,
                                                () -> dispatch.accept(new OpenKeyboard("Proxy Address", s.smeProxyAddress,
                                                        KeyboardMode.QWERTY, v -> new SetSmeField(SetSmeField.Field.PROXY_ADDR, v))), m, t)),
                                pairRow(m,
                                        inputField("Proxy User", s.smeProxyUser, !en,
                                                () -> dispatch.accept(new OpenKeyboard("Proxy User", s.smeProxyUser,
                                                        KeyboardMode.QWERTY, v -> new SetSmeField(SetSmeField.Field.PROXY_USER, v))), m, t),
                                        inputField("Proxy Password", s.smeProxyPassword, !en,
                                                () -> dispatch.accept(new OpenKeyboard("Proxy Password", s.smeProxyPassword,
                                                        KeyboardMode.QWERTY, v -> new SetSmeField(SetSmeField.Field.PROXY_PASS, v))), m, t))));
    }

    // --- 1.7 Wireless ---

    private static El wirelessPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        El tabs = segmentedTabs(new String[] { "Wifi", "4G" }, s.wirelessTab,
                idx -> dispatch.accept(new SelectWirelessTab(idx)), m, t);
        if (s.wirelessTab == 1) {
            return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                    .children(tabs, cellular4gSection(s, dispatch, m, t));
        }

        boolean wifiOn = s.wifiEnabled;
        boolean isHotspot = "Hotspot/Access Point".equals(s.wifiMode);
        NetConfig net = s.networks.get(0);

        El ctrlCard = card(m,
                cardHeader("WiFi Module Control", wifiOn ? "Enabled" : "Off",
                        wifiOn ? greenTint(t) : subtleBg(t), wifiOn ? t.accent : mutedText(t), m, t),
                toggleRow("Enable Wi-Fi Radio", null, wifiOn,
                        () -> dispatch.accept(new ToggleWifi()), m, t),
                hDivider(t),
                choiceRow("Operation Mode", m, t,
                        choicePill("Device/Station", !isHotspot,
                                () -> dispatch.accept(new SetWifiMode("Device/Station")), m, t),
                        choicePill("Hotspot/Access Point", isHotspot,
                                () -> dispatch.accept(new SetWifiMode("Hotspot/Access Point")), m, t)));

        if (isHotspot) {
            El apCard = card(m,
                    cardHeader("Hotspot Configuration", s.hotspotBand, infoTint(t), infoBlue(t), m, t),
                    pairRow(m,
                            inputField("SSID Name", s.hotspotSsid, !wifiOn,
                                    () -> dispatch.accept(new OpenKeyboard("Hotspot SSID", s.hotspotSsid, KeyboardMode.QWERTY,
                                            v -> new SetHotspotField(SetHotspotField.Field.SSID, v))), m, t),
                            El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                    .children(
                                            text("Encryption Mode", m.subPx, mutedText(t)),
                                            El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                    .children(
                                                            choicePill("WPA2-Personal", "WPA2-Personal".equals(s.hotspotEncryption),
                                                                    () -> dispatch.accept(new SetHotspotField(SetHotspotField.Field.ENCRYPTION, "WPA2-Personal")), m, t),
                                                            choicePill("WPA3-Personal", "WPA3-Personal".equals(s.hotspotEncryption),
                                                                    () -> dispatch.accept(new SetHotspotField(SetHotspotField.Field.ENCRYPTION, "WPA3-Personal")), m, t)))),
                    pairRow(m,
                            inputField("Password", s.hotspotShowPass ? s.hotspotPassword : "••••••••••", !wifiOn,
                                    () -> dispatch.accept(new OpenKeyboard("Hotspot Password", s.hotspotPassword, KeyboardMode.QWERTY,
                                            v -> new SetHotspotField(SetHotspotField.Field.PASSWORD, v))), m, t),
                            El.column(4).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                                    .children(
                                            text("Frequency Band", m.subPx, mutedText(t)),
                                            El.row(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                                    .children(
                                                            choicePill("2.4GHz", "2.4GHz".equals(s.hotspotBand),
                                                                    () -> dispatch.accept(new SetHotspotField(SetHotspotField.Field.BAND, "2.4GHz")), m, t),
                                                            choicePill("5GHz", "5GHz".equals(s.hotspotBand),
                                                                    () -> dispatch.accept(new SetHotspotField(SetHotspotField.Field.BAND, "5GHz")), m, t)))),
                    toggleRow("Show Hotspot Password", null, s.hotspotShowPass,
                            () -> dispatch.accept(new ToggleHotspotShowPass()), m, t));

            El localIpCard = card(m,
                    boldText("Local IP Configuration", m.titlePx, t.text),
                    pairRow(m,
                            inputField("IP Address", net.ip, !wifiOn,
                                    () -> dispatch.accept(new OpenKeyboard("Local IP Address", net.ip, KeyboardMode.NUMERIC,
                                            v -> new SetNetField(SetNetField.Field.IP, v))), m, t),
                            inputField("Subnet Mask", net.subnet, !wifiOn,
                                    () -> dispatch.accept(new OpenKeyboard("Local Subnet Mask", net.subnet, KeyboardMode.NUMERIC,
                                            v -> new SetNetField(SetNetField.Field.SUBNET, v))), m, t)),
                    hDivider(t),
                    toggleRow("HMI Local Ethernet Passthrough", "Advanced: bridge Hotspot clients to local Ethernet",
                            s.wifiPassthrough, () -> dispatch.accept(new ToggleWifiPassthrough()), m, t));

            return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                    .children(tabs, ctrlCard, apCard, localIpCard);
        }

        List<El> netRows = new ArrayList<>();
        netRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        boldText("Available Networks", m.titlePx, t.text).flexGrow(1),
                        button(m.iconOnlyRail ? "Scan" : "Scan for Networks",
                                m.iconOnlyRail ? 64 : 148, m.btnH - 2, false,
                                () -> dispatch.accept(new ScanWifi()), m, t)));

        int rowH = m.iconOnlyRail ? 44 : 52;
        for (WifiNetwork wn : s.wifiNetworks) {
            boolean isConn = wifiOn && wn.ssid.equals(s.connectedSsid);
            netRows.add(El.row(10).width(Layout.pct(100)).height(rowH).padAll(m.iconOnlyRail ? 8 : 10).radius(6)
                    .bgColor(isConn ? greenTint(t) : subtleBg(t))
                    .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(isConn ? t.accent : borderCol(t)))
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .prop(PropId.CLICKABLE, wifiOn ? 1 : 0)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> dispatch.accept(new ConnectWifi(wn.ssid)))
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
                        () -> dispatch.accept(new OpenModal(ModalKind.HIDDEN_WIFI)), m, t)));

        El ipCard = card(m,
                boldText("IP Configuration", m.titlePx, t.text),
                pairRow(m,
                        inputField("IP Address", net.ip, !wifiOn || net.dhcp,
                                () -> dispatch.accept(new OpenKeyboard("WiFi IP Address", net.ip, KeyboardMode.NUMERIC,
                                        v -> new SetNetField(SetNetField.Field.IP, v))), m, t),
                        inputField("Subnet Mask", net.subnet, !wifiOn || net.dhcp,
                                () -> dispatch.accept(new OpenKeyboard("WiFi Subnet Mask", net.subnet, KeyboardMode.NUMERIC,
                                        v -> new SetNetField(SetNetField.Field.SUBNET, v))), m, t)));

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

    private static El cellular4gSection(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        boolean on = s.cellularEnabled;
        boolean auto = s.cellularAutoTrigger;
        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        card(m,
                                cardHeader("Cellular 4G", on ? "Connected" : "Disabled",
                                        on ? greenTint(t) : subtleBg(t), on ? t.accent : mutedText(t), m, t),
                                toggleRow("4G Network Connection", "Industrial LTE uplink modem",
                                        on, () -> dispatch.accept(new ToggleCellular()), m, t)),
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
                                        inputField("IP Address", s.cellularIp, !on || auto,
                                                () -> dispatch.accept(new OpenKeyboard("4G IP Address", s.cellularIp,
                                                        KeyboardMode.NUMERIC, v -> new SetCellularField(false, v))), m, t),
                                        inputField("Subnet Mask", s.cellularSubnet, !on || auto,
                                                () -> dispatch.accept(new OpenKeyboard("4G Subnet Mask", s.cellularSubnet,
                                                        KeyboardMode.NUMERIC, v -> new SetCellularField(true, v))), m, t))),
                        card(m,
                                choiceRow("Trigger Mode", m, t,
                                        choicePill("Auto", auto,
                                                () -> dispatch.accept(new SetCellularAutoTrigger(true)), m, t),
                                        choicePill("Manual", !auto,
                                                () -> dispatch.accept(new SetCellularAutoTrigger(false)), m, t)),
                                alertBanner("info", "Carrier settings are automatically detected from the SIM card.", m, t)));
    }

    // --- 1.8 VPN ---

    private static El vpnPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        return card(m,
                alertBanner("info", "Device Status: Online", m, t),
                toggleRow("VPN Settings", "Encrypted plant remote access tunnel",
                        s.vpnEnabled, () -> dispatch.accept(new ToggleVpn()), m, t),
                hDivider(t),
                inputField("Server Domain", s.vpnDomain, !s.vpnEnabled,
                        () -> dispatch.accept(new OpenKeyboard("Server Domain", s.vpnDomain,
                                KeyboardMode.QWERTY, SetVpnDomain::new)), m, t),
                alertBanner(s.vpnEnabled ? "success" : "error",
                        s.vpnEnabled ? "Connection Status: Connected" : "Connection Status: Disconnected", m, t));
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
