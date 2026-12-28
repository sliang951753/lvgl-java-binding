package io.lvjb.demo.schneider;

import io.lvjb.demo.schneider.ConfigState.DiagLogRow;
import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
import io.lvjb.demo.schneider.ConfigState.ModalKind;
import io.lvjb.demo.schneider.ConfigState.NetConfig;
import io.lvjb.demo.schneider.ConfigState.SubPage;
import io.lvjb.demo.schneider.ConfigState.WifiNetwork;
import io.lvjb.ui.ReadState;
import io.lvjb.ui.State;
import io.lvjb.ui.Store;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Unidirectional Data Flow (MVI) Store for {@code SchneiderConfigApp}.
 *
 * <p>Owns the private {@link State}{@code <ConfigState>} cell, exposes only
 * {@link ReadState}{@code <ConfigState>} to Views, and centralizes all invariants
 * (automatic {@code dirtyCount} tracking, keyboard auto-dismiss on navigation/save,
 * immutable list/model updates) inside {@link #dispatch(ConfigIntent)}.
 */
public final class ConfigStore implements Store<ConfigState, ConfigIntent> {

    private final State<ConfigState> state = State.of(ConfigState.initial());
    private Function<String, ConfigIntent> kbCommitFactory;

    @Override
    public ReadState<ConfigState> state() {
        return state;
    }

    @Override
    public void dispatch(ConfigIntent intent) {
        if (intent == null) return;
        ConfigState s = state.peek();
        ConfigState.Builder b = s.toBuilder();

        // --- Shell / Navigation / Global ---
        if (intent instanceof ConfigIntent.ToggleDarkMode) {
            b.darkMode = !s.darkMode;
        } else if (intent instanceof ConfigIntent.SelectSection) {
            b.section = ((ConfigIntent.SelectSection) intent).section;
            b.subPage = SubPage.NONE;
            b.navRevision = s.navRevision + 1;
            closeKb(b);
        } else if (intent instanceof ConfigIntent.OpenSubPage) {
            SubPage p = ((ConfigIntent.OpenSubPage) intent).page;
            if (p.owner != null) b.section = p.owner;
            b.subPage = p;
            b.navRevision = s.navRevision + 1;
            closeKb(b);
        } else if (intent instanceof ConfigIntent.GoBack) {
            b.subPage = SubPage.NONE;
            b.navRevision = s.navRevision + 1;
            closeKb(b);
        } else if (intent instanceof ConfigIntent.Save) {
            closeKb(b);
            b.dirtyCount = 0;
            b.modalMessage = "All configuration parameters have been saved and applied.";
            b.modal = ModalKind.SUCCESS;
        } else if (intent instanceof ConfigIntent.OpenModal) {
            ConfigIntent.OpenModal om = (ConfigIntent.OpenModal) intent;
            b.modal = om.kind;
            b.modalMessage = om.message;
        } else if (intent instanceof ConfigIntent.DismissModal) {
            closeKb(b);
            b.modal = ModalKind.NONE;
        } else if (intent instanceof ConfigIntent.ConfirmRunMode) {
            closeKb(b);
            b.dirtyCount = 0;
            b.modalMessage = "Runtime mode activated. IP: " + s.networks.get(0).ip;
            b.modal = ModalKind.SUCCESS;

        // --- 1.1 Network ---
        } else if (intent instanceof ConfigIntent.SelectNetTab) {
            b.netTab = ((ConfigIntent.SelectNetTab) intent).index;
        } else if (intent instanceof ConfigIntent.ToggleNetEnabled) {
            updateActiveNet(s, b, n -> n.withEnabled(!n.enabled));
        } else if (intent instanceof ConfigIntent.ToggleNetDhcp) {
            updateActiveNet(s, b, n -> n.withDhcp(!n.dhcp));
        } else if (intent instanceof ConfigIntent.ToggleNetDns) {
            updateActiveNet(s, b, n -> n.withDnsEnabled(!n.dnsEnabled));
        } else if (intent instanceof ConfigIntent.SetNetField) {
            ConfigIntent.SetNetField nf = (ConfigIntent.SetNetField) intent;
            switch (nf.field) {
                case IP:         updateActiveNet(s, b, n -> n.withIp(nf.value)); break;
                case SUBNET:     updateActiveNet(s, b, n -> n.withSubnet(nf.value)); break;
                case GATEWAY:    updateActiveNet(s, b, n -> n.withGateway(nf.value)); break;
                case HOST_NAME:  updateActiveNet(s, b, n -> n.withHostName(nf.value)); break;
                case DNS_SERVER: updateActiveNet(s, b, n -> n.withDnsServer(nf.value)); break;
            }

        // --- 1.2 Setting ---
        } else if (intent instanceof ConfigIntent.ToggleBuzzer) {
            b.buzzerTriggerMode = !s.buzzerTriggerMode;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetBacklightWait) {
            b.backlightWait = ((ConfigIntent.SetBacklightWait) intent).wait;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.ToggleCom1Power) {
            b.com1PowerSupply = !s.com1PowerSupply;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.ToggleOperationSwitch) {
            b.operationSwitch = !s.operationSwitch;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.ToggleEthDownload) {
            b.allowEthDownload = !s.allowEthDownload;
            b.dirtyCount = s.dirtyCount + 1;

        // --- 1.3 Self Test ---
        } else if (intent instanceof ConfigIntent.SelectSelfTestTarget) {
            b.selfTestTarget = ((ConfigIntent.SelectSelfTestTarget) intent).target;
        } else if (intent instanceof ConfigIntent.SelectCom2Mode) {
            b.com2Mode = ((ConfigIntent.SelectCom2Mode) intent).mode;
        } else if (intent instanceof ConfigIntent.RunSelfTest) {
            boolean fail = ((ConfigIntent.RunSelfTest) intent).simulateFail;
            String extra = "COM2".equals(s.selfTestTarget) ? " (" + s.com2Mode + ")" : "";
            if (fail) {
                b.selfTestResult = s.selfTestTarget + " test FAILED: timeout / hardware mismatch";
                b.modalMessage = s.selfTestTarget + " self-test failed. Verify loopback connector.";
                b.modal = ModalKind.FAILED;
            } else {
                b.selfTestResult = s.selfTestTarget + extra + ": PASS (0 errors)";
                b.modalMessage = s.selfTestTarget + extra + " self-test completed successfully.";
                b.modal = ModalKind.SUCCESS;
            }

        // --- 1.4 IO Manager ---
        } else if (intent instanceof ConfigIntent.SelectIoTab) {
            b.ioTab = ((ConfigIntent.SelectIoTab) intent).tab;
        } else if (intent instanceof ConfigIntent.SelectIoDriver) {
            b.ioDriver = ((ConfigIntent.SelectIoDriver) intent).driver;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SelectIoEquipment) {
            b.ioEquipment = ((ConfigIntent.SelectIoEquipment) intent).equipment;
        } else if (intent instanceof ConfigIntent.SetEqSecondaryEnabled) {
            b.eqSecondaryEnabled = ((ConfigIntent.SetEqSecondaryEnabled) intent).enabled;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetEqField) {
            ConfigIntent.SetEqField ef = (ConfigIntent.SetEqField) intent;
            switch (ef.field) {
                case IP:                b.eqIp = ef.value; break;
                case SECONDARY_IP:      b.eqSecondaryIp = ef.value; break;
                case UNIT_NUMBER:       b.eqUnitNumber = ef.value; break;
                case FRAME_LENGTH:      b.eqFrameLength = ef.value; break;
                case DOUBLE_WORD_ORDER: b.eqDoubleWordOrder = ef.value; break;
                case ASCII_BYTE_ORDER:  b.eqAsciiByteOrder = ef.value; break;
            }
            b.dirtyCount = s.dirtyCount + 1;

        // --- 1.5 Web Gate ---
        } else if (intent instanceof ConfigIntent.SelectWebGatePolicy) {
            b.webGatePolicy = ((ConfigIntent.SelectWebGatePolicy) intent).policy;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SelectWebGateIpIdx) {
            b.webGateSelectedIdx = ((ConfigIntent.SelectWebGateIpIdx) intent).index;
        } else if (intent instanceof ConfigIntent.AddWebGateIp) {
            String ip = ((ConfigIntent.AddWebGateIp) intent).ip.trim();
            if (!ip.isEmpty()) {
                List<String> next = new ArrayList<>(s.webGateIpList);
                next.add(ip);
                b.webGateIpList = next;
                b.webGateSelectedIdx = next.size() - 1;
                b.dirtyCount = s.dirtyCount + 1;
            }
        } else if (intent instanceof ConfigIntent.DeleteSelectedWebGateIp) {
            if (s.webGateSelectedIdx >= 0 && s.webGateSelectedIdx < s.webGateIpList.size()) {
                List<String> next = new ArrayList<>(s.webGateIpList);
                next.remove(s.webGateSelectedIdx);
                b.webGateIpList = next;
                b.webGateSelectedIdx = Math.max(0, Math.min(s.webGateSelectedIdx, next.size() - 1));
                b.dirtyCount = s.dirtyCount + 1;
            }

        // --- 1.6 Secure Connect ---
        } else if (intent instanceof ConfigIntent.ToggleSecureConnect) {
            b.secureConnectAccess = !s.secureConnectAccess;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetSmeField) {
            ConfigIntent.SetSmeField sf = (ConfigIntent.SetSmeField) intent;
            switch (sf.field) {
                case SERVER:     b.smeServerAddress = sf.value; break;
                case TOKEN:      b.smeDomainToken = sf.value; break;
                case PROXY_ADDR: b.smeProxyAddress = sf.value; break;
                case PROXY_USER: b.smeProxyUser = sf.value; break;
                case PROXY_PASS: b.smeProxyPassword = sf.value; break;
            }
            b.dirtyCount = s.dirtyCount + 1;

        // --- 1.7 Wireless ---
        } else if (intent instanceof ConfigIntent.SelectWirelessTab) {
            b.wirelessTab = ((ConfigIntent.SelectWirelessTab) intent).tab;
        } else if (intent instanceof ConfigIntent.ToggleWifi) {
            b.wifiEnabled = !s.wifiEnabled;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetWifiMode) {
            b.wifiMode = ((ConfigIntent.SetWifiMode) intent).mode;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.ConnectWifi) {
            if (s.wifiEnabled) {
                b.connectedSsid = ((ConfigIntent.ConnectWifi) intent).ssid;
                b.dirtyCount = s.dirtyCount + 1;
            }
        } else if (intent instanceof ConfigIntent.ScanWifi) {
            b.modalMessage = "Scanned " + s.wifiNetworks.size() + " wireless networks nearby.";
            b.modal = ModalKind.SUCCESS;
        } else if (intent instanceof ConfigIntent.SetHotspotField) {
            ConfigIntent.SetHotspotField hf = (ConfigIntent.SetHotspotField) intent;
            switch (hf.field) {
                case SSID:       b.hotspotSsid = hf.value; break;
                case ENCRYPTION: b.hotspotEncryption = hf.value; break;
                case PASSWORD:   b.hotspotPassword = hf.value; break;
                case BAND:       b.hotspotBand = hf.value; break;
            }
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.ToggleHotspotShowPass) {
            b.hotspotShowPass = !s.hotspotShowPass;
        } else if (intent instanceof ConfigIntent.ToggleWifiPassthrough) {
            b.wifiPassthrough = !s.wifiPassthrough;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetHiddenWifiField) {
            ConfigIntent.SetHiddenWifiField hw = (ConfigIntent.SetHiddenWifiField) intent;
            if (hw.isPassword) b.hiddenPassword = hw.value;
            else b.hiddenSsid = hw.value;
        } else if (intent instanceof ConfigIntent.JoinHiddenWifi) {
            String name = s.hiddenSsid.trim();
            if (!name.isEmpty()) {
                List<WifiNetwork> next = new ArrayList<>(s.wifiNetworks);
                next.add(0, new WifiNetwork(name, "WPA3-Personal (Hidden)", 3));
                b.wifiNetworks = next;
                b.connectedSsid = name;
                b.dirtyCount = s.dirtyCount + 1;
            }
            closeKb(b);
            b.modalMessage = "Connected to hidden network " + (name.isEmpty() ? "Hidden_AP" : name) + ".";
            b.modal = ModalKind.SUCCESS;
        } else if (intent instanceof ConfigIntent.ToggleCellular) {
            b.cellularEnabled = !s.cellularEnabled;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetCellularField) {
            ConfigIntent.SetCellularField cf = (ConfigIntent.SetCellularField) intent;
            if (cf.isSubnet) b.cellularSubnet = cf.value;
            else b.cellularIp = cf.value;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetCellularAutoTrigger) {
            b.cellularAutoTrigger = ((ConfigIntent.SetCellularAutoTrigger) intent).auto;
            b.dirtyCount = s.dirtyCount + 1;

        // --- 1.8 VPN ---
        } else if (intent instanceof ConfigIntent.ToggleVpn) {
            b.vpnEnabled = !s.vpnEnabled;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetVpnDomain) {
            b.vpnDomain = ((ConfigIntent.SetVpnDomain) intent).domain;
            b.dirtyCount = s.dirtyCount + 1;

        // --- 2.x System ---
        } else if (intent instanceof ConfigIntent.SetDatePart) {
            ConfigIntent.SetDatePart dp = (ConfigIntent.SetDatePart) intent;
            switch (dp.part) {
                case YEAR:  b.dtYear = dp.value; break;
                case MONTH: b.dtMonth = dp.value; break;
                case DAY:   b.dtDay = dp.value; break;
                case HOUR:  b.dtHour = dp.value; break;
                case MIN:   b.dtMin = dp.value; break;
                case SEC:   b.dtSec = dp.value; break;
            }
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetTimeZone) {
            b.timeZone = ((ConfigIntent.SetTimeZone) intent).timeZone;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.ToggleDstAuto) {
            b.dstAuto = !s.dstAuto;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetDstType) {
            String type = ((ConfigIntent.SetDstType) intent).type;
            b.dstType = type;
            if ("Date".equals(type)) {
                b.dstAddSpec = "Jan 01 @ 00:00";
                b.dstSubSpec = "Oct 01 @ 00:00";
            } else {
                b.dstAddSpec = "Second Sun Mar @ 02:00";
                b.dstSubSpec = "First Sun Nov @ 02:00";
            }
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetDstAmount) {
            b.dstAmount = ((ConfigIntent.SetDstAmount) intent).amount;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetDstSpec) {
            ConfigIntent.SetDstSpec ds = (ConfigIntent.SetDstSpec) intent;
            if (ds.isSubtract) b.dstSubSpec = ds.spec;
            else b.dstAddSpec = ds.spec;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SelectLanguage) {
            b.language = ((ConfigIntent.SelectLanguage) intent).language;
            b.dirtyCount = s.dirtyCount + 1;
        } else if (intent instanceof ConfigIntent.SetBrightness) {
            b.brightness = Math.max(0, Math.min(100, ((ConfigIntent.SetBrightness) intent).value));

        // --- 3.x Diagnostics ---
        } else if (intent instanceof ConfigIntent.SelectDiagVarEquip) {
            b.diagVarEquip = ((ConfigIntent.SelectDiagVarEquip) intent).equipment;
        } else if (intent instanceof ConfigIntent.ToggleDiagVarTest) {
            boolean next = !s.diagVarRunning;
            b.diagVarRunning = next;
            List<DiagLogRow> logs = new ArrayList<>(s.diagVarLogs);
            logs.add(0, new DiagLogRow(s.dtYear + "/" + s.dtMonth + "/" + s.dtDay, s.formattedTime(),
                    next ? "Test started on " + s.diagVarEquip + " — polling 250ms (OK)"
                         : "Test stopped on " + s.diagVarEquip));
            b.diagVarLogs = logs;
        } else if (intent instanceof ConfigIntent.DeleteDiagVarLogs) {
            b.diagVarLogs = new ArrayList<>();
        } else if (intent instanceof ConfigIntent.SelectDiagStatEquip) {
            b.diagStatEquip = ((ConfigIntent.SelectDiagStatEquip) intent).equipment;
        } else if (intent instanceof ConfigIntent.ToggleDiagScanning) {
            b.diagScanning = !s.diagScanning;
        } else if (intent instanceof ConfigIntent.RolloverStats) {
            b.diagPrevGood = s.diagGood;
            b.diagPrevBad = s.diagBad;
            b.diagGood = 0;
            b.diagBad = 0;
            b.diagNoReply = 0;
            b.diagChksum = 0;

        // --- On-Screen Keyboard ---
        } else if (intent instanceof ConfigIntent.OpenKeyboard) {
            ConfigIntent.OpenKeyboard ok = (ConfigIntent.OpenKeyboard) intent;
            b.kbOpen = true;
            b.kbFieldLabel = ok.label;
            b.kbDraft = ok.initialValue == null ? "" : ok.initialValue;
            b.kbMode = ok.mode;
            b.kbShift = false;
            b.kbSymbols = false;
            kbCommitFactory = ok.commitIntentFactory;
        } else if (intent instanceof ConfigIntent.KbAppend) {
            String ch = ((ConfigIntent.KbAppend) intent).ch;
            if (s.kbDraft.length() < 48) b.kbDraft = s.kbDraft + ch;
            if (s.kbShift) b.kbShift = false;
        } else if (intent instanceof ConfigIntent.KbBackspace) {
            if (!s.kbDraft.isEmpty()) b.kbDraft = s.kbDraft.substring(0, s.kbDraft.length() - 1);
        } else if (intent instanceof ConfigIntent.KbClear) {
            b.kbDraft = "";
        } else if (intent instanceof ConfigIntent.KbToggleShift) {
            b.kbShift = !s.kbShift;
        } else if (intent instanceof ConfigIntent.KbToggleSymbols) {
            b.kbSymbols = !s.kbSymbols;
        } else if (intent instanceof ConfigIntent.KbToggleMode) {
            b.kbMode = s.kbMode == KeyboardMode.NUMERIC ? KeyboardMode.QWERTY : KeyboardMode.NUMERIC;
        } else if (intent instanceof ConfigIntent.KbClose) {
            closeKb(b);
        } else if (intent instanceof ConfigIntent.KbCommit) {
            Function<String, ConfigIntent> factory = kbCommitFactory;
            String val = s.kbDraft;
            closeKb(b);
            state.set(b.build());
            if (factory != null) {
                ConfigIntent followUp = factory.apply(val);
                if (followUp != null) dispatch(followUp);
            }
            return;
        }

        state.set(b.build());
    }

    private void updateActiveNet(ConfigState s, ConfigState.Builder b, UnaryOperator<NetConfig> fn) {
        List<NetConfig> next = new ArrayList<>(s.networks);
        next.set(s.netTab, fn.apply(next.get(s.netTab)));
        b.networks = next;
        b.dirtyCount = s.dirtyCount + 1;
    }

    private void closeKb(ConfigState.Builder b) {
        b.kbOpen = false;
        kbCommitFactory = null;
    }
}
