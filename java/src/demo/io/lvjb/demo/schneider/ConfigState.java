package io.lvjb.demo.schneider;

import io.lvjb.ui.State;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Complete unidirectional state store with 100% feature parity to all 42 original
 * Vijeo Designer / Schneider HMI screens (Offline 1.0-1.8, System 2.0-2.5,
 * Diagnostics 3.0-3.2, Modals, and Dual-Mode On-Screen Keyboards).
 */
public final class ConfigState {

    public enum Section {
        OFFLINE("Offline", "\uF015"),
        SYSTEM("System", "\uF013"),
        DIAGNOSTICS("Diagnostics", "\uF080");

        public final String label;
        public final String icon;
        Section(String label, String icon) { this.label = label; this.icon = icon; }
    }

    public enum SubPage {
        NONE("Overview", "\uF009", null),
        // Offline (1.1 - 1.8)
        NETWORK("Network", "\uF1EB", Section.OFFLINE),
        SETTING("Setting", "\uF013", Section.OFFLINE),
        SELF_TEST("Self Test", "\uF0AD", Section.OFFLINE),
        IO("IO Manager", "\uF1E6", Section.OFFLINE),
        WEB_GATE("Web Gate", "\uF0AC", Section.OFFLINE),
        SECURE_CONNECT("Secure Connect", "\uF023", Section.OFFLINE),
        WIRELESS("Wireless", "\uF1EB", Section.OFFLINE),
        VPN("VPN", "\uF132", Section.OFFLINE),
        // System (2.1 - 2.5)
        DATE_TIME("Datetime", "\uF017", Section.SYSTEM),
        LANGUAGE("Language", "\uF0AC", Section.SYSTEM),
        VER_INFO("Ver. Info", "\uF05A", Section.SYSTEM),
        MEMORY("Memory", "\uF1C0", Section.SYSTEM),
        BRIGHTNESS("Brightness", "\uF185", Section.SYSTEM),
        // Diagnostics (3.1 - 3.2)
        VARIABLES("Variables", "\uF0CE", Section.DIAGNOSTICS),
        STATISTICS("Statistics", "\uF080", Section.DIAGNOSTICS);

        public final String label;
        public final String icon;
        public final Section owner;
        SubPage(String label, String icon, Section owner) {
            this.label = label;
            this.icon = icon;
            this.owner = owner;
        }
    }

    public enum ModalKind {
        NONE,
        PROCESSING,
        SUCCESS,
        FAILED,
        HIDDEN_WIFI,
        RUN_MODE
    }

    public enum KeyboardMode {
        QWERTY,
        NUMERIC
    }

    public static final class WifiNetwork {
        public final String ssid;
        public final String security;
        public final int signal;
        public WifiNetwork(String ssid, String security, int signal) {
            this.ssid = ssid;
            this.security = security;
            this.signal = signal;
        }
    }

    public static final class NetConfig {
        public final String name;
        public boolean enabled;
        public String ip;
        public String subnet;
        public String gateway;
        public boolean dhcp;
        public String hostName;
        public boolean dnsEnabled;
        public String dnsServer;
        public final String mac;

        public NetConfig(String name, boolean enabled, String ip, String subnet, String gateway,
                         boolean dhcp, String hostName, boolean dnsEnabled, String dnsServer, String mac) {
            this.name = name;
            this.enabled = enabled;
            this.ip = ip;
            this.subnet = subnet;
            this.gateway = gateway;
            this.dhcp = dhcp;
            this.hostName = hostName;
            this.dnsEnabled = dnsEnabled;
            this.dnsServer = dnsServer;
            this.mac = mac;
        }
    }

    public static final class DiagLogRow {
        public final String date;
        public final String time;
        public final String message;
        public DiagLogRow(String date, String time, String message) {
            this.date = date;
            this.time = time;
            this.message = message;
        }
    }

    // --- Navigation, Theme & Dirty Tracking ---
    public final State<Boolean> darkMode = State.of(true);
    public final State<Section> section = State.of(Section.OFFLINE);
    public final State<SubPage> subPage = State.of(SubPage.NONE);
    public final State<Integer> navRevision = State.of(0);
    public final State<Integer> dirtyCount = State.of(0);

    // --- 1.1 Network ---
    public final State<Integer> netTab = State.of(0);
    public final State<Integer> netVersion = State.of(0);
    public final NetConfig[] networks = new NetConfig[] {
            new NetConfig("Network 1", true,  "192.168.1.100", "255.255.255.0", "192.168.1.1",
                    false, "HMI-PANEL-01", true,  "192.168.1.1", "00:01:23:44:34:00"),
            new NetConfig("Network 2", true,  "10.10.20.55",   "255.255.0.0",   "10.10.0.1",
                    true,  "HMI-OT-LAN2",  true,  "10.10.0.2",   "00:01:23:44:34:01"),
            new NetConfig("Network 3", false, "172.16.0.10",   "255.255.255.0", "172.16.0.1",
                    false, "HMI-FIELD-03", false, "8.8.8.8",     "00:01:23:44:34:02")
    };

    // --- 1.2 Setting ---
    public final State<Boolean> buzzerTriggerMode = State.of(true);
    public final State<String> backlightWait = State.of("10 Minutes");
    public final State<Boolean> com1PowerSupply = State.of(true);
    public final State<Boolean> operationSwitch = State.of(false);
    public final State<Boolean> allowEthDownload = State.of(true);

    // --- 1.3 Self Test (Touch Panel / COM1 / COM2) ---
    public final State<String> selfTestTarget = State.of("COM2");
    public final State<String> com2Mode = State.of("RS-485 (2-Wire)");
    public final State<String> selfTestResult = State.of("Ready — select Touch Panel, COM1, or COM2 and tap Run Test");

    // --- 1.4 IO Manager (Driver Config + Equipment Config) ---
    public final State<Integer> ioTab = State.of(1); // 0=Driver config, 1=Equipment config
    public final State<String> ioDriver = State.of("ModbusTCPIP02");
    public final State<String> ioEquipment = State.of("ModbusEquipment 01");
    public final State<String> eqIp = State.of("192.168.1.100");
    public final State<Boolean> eqSecondaryEnabled = State.of(true);
    public final State<String> eqSecondaryIp = State.of("192.168.1.101");
    public final State<String> eqUnitNumber = State.of("255");
    public final State<String> eqFrameLength = State.of("120");
    public final State<String> eqDoubleWordOrder = State.of("High Word First");
    public final State<String> eqAsciiByteOrder = State.of("Low Byte First");

    // --- 1.5 Web Gate (3 policies + interactive IP list Add/Delete) ---
    public final State<Integer> webGatePolicy = State.of(0); // 0=All, 1=Allow entered, 2=Reject entered
    public final List<String> webGateIpList = new ArrayList<>(Arrays.asList("192.168.1.20", "192.168.1.25"));
    public final State<Integer> webGateSelectedIdx = State.of(0);
    public final State<Integer> webGateListVer = State.of(0);

    // --- 1.6 Secure Connect (SiteManager Embedded + 6 parameters) ---
    public final State<Boolean> secureConnectAccess = State.of(true);
    public final State<String> smeVersion = State.of("23074");
    public final State<String> smeServerAddress = State.of("gate.se-cloud.example.com");
    public final State<String> smeDomainToken = State.of("Plant-East-01");
    public final State<String> smeProxyAddress = State.of("10.10.0.254:8080");
    public final State<String> smeProxyUser = State.of("hmi-agent");
    public final State<String> smeProxyPassword = State.of("********");

    // --- 1.7 Wireless (Wifi Station + Hotspot/AP + Cellular 4G) ---
    public final State<Integer> wirelessTab = State.of(0); // 0=Wifi, 1=4G
    public final State<Boolean> wifiEnabled = State.of(true);
    public final State<String> wifiMode = State.of("Device/Station"); // or "Hotspot/Access Point"
    public final State<String> connectedSsid = State.of("HMI_Debug_Net");
    public final State<String> hotspotSsid = State.of("HMI_Hotspot_01");
    public final State<String> hotspotEncryption = State.of("WPA2-Personal");
    public final State<String> hotspotPassword = State.of("admin123456");
    public final State<Boolean> hotspotShowPass = State.of(false);
    public final State<String> hotspotBand = State.of("2.4GHz");
    public final State<Boolean> wifiPassthrough = State.of(false);
    public final State<String> hiddenSsid = State.of("");
    public final State<String> hiddenPassword = State.of("");
    public final State<Boolean> cellularEnabled = State.of(true);
    public final State<String> cellularIp = State.of("192.168.1.100");
    public final State<String> cellularSubnet = State.of("255.255.255.0");
    public final State<Boolean> cellularAutoTrigger = State.of(true);
    public final List<WifiNetwork> wifiNetworks = new ArrayList<>(Arrays.asList(
            new WifiNetwork("HMI_Debug_Net", "WPA3-Personal", 3),
            new WifiNetwork("Plant_OT_5GHz", "WPA2-Enterprise", 3),
            new WifiNetwork("Maintenance_AP", "WPA2-Personal", 2),
            new WifiNetwork("Free_Public_Wifi", "None", 1)
    ));

    // --- 1.8 VPN ---
    public final State<Boolean> vpnEnabled = State.of(true);
    public final State<String> vpnDomain = State.of("vpn.schneider-electric.com");

    // --- 2.1 System Datetime (Year/Month/Day/Hour/Min/Sec + TimeZone + DST Date/Rule) ---
    public final State<String> dtYear = State.of("2026");
    public final State<String> dtMonth = State.of("02");
    public final State<String> dtDay = State.of("25");
    public final State<String> dtHour = State.of("14");
    public final State<String> dtMin = State.of("22");
    public final State<String> dtSec = State.of("16");
    public final State<String> timeZone = State.of("(GMT+08:00)");
    public final State<Boolean> dstAuto = State.of(true);
    public final State<String> dstType = State.of("Rule"); // "Date" or "Rule"
    public final State<String> dstAmount = State.of("+60 Minutes");
    public final State<String> dstAddSpec = State.of("Second Sun Mar @ 02:00");
    public final State<String> dstSubSpec = State.of("First Sun Nov @ 02:00");

    // --- 2.2 Language & 2.5 Brightness ---
    public final State<String> language = State.of("English (US)");
    public final State<Integer> brightness = State.of(82);

    // --- 3.1 Diagnostics - Variables (Start/Stop Test + Date/Time/Message log + Delete) ---
    public final State<String> diagVarEquip = State.of("ModbusEquipment01");
    public final State<Boolean> diagVarRunning = State.of(false);
    public final List<DiagLogRow> diagVarLogs = new ArrayList<>(Arrays.asList(
            new DiagLogRow("2026/02/25", "14:21:04", "Connected to ModbusEquipment01 (192.168.1.100:502)"),
            new DiagLogRow("2026/02/25", "14:21:05", "Read %MW100 Motor_Speed_RPM = 1450 (GOOD)"),
            new DiagLogRow("2026/02/25", "14:21:06", "Read %MF104 Line_Temp_C = 42.6 C (GOOD)")
    ));
    public final State<Integer> diagVarVer = State.of(0);

    // --- 3.2 Diagnostics - Statistics (@stat vs @prevstat + Go Offscan + Rollover) ---
    public final State<String> diagStatEquip = State.of("ModbusEquipment01");
    public final State<Boolean> diagScanning = State.of(true);
    public final State<Integer> diagGood = State.of(12450);
    public final State<Integer> diagPrevGood = State.of(12400);
    public final State<Integer> diagBad = State.of(2);
    public final State<Integer> diagPrevBad = State.of(0);
    public final State<Integer> diagNoReply = State.of(1);
    public final State<Integer> diagChksum = State.of(1);

    // --- Modals & On-Screen Keyboard ---
    public final State<ModalKind> modal = State.of(ModalKind.NONE);
    public final State<String> modalMessage = State.of("");

    public final State<Boolean> kbOpen = State.of(false);
    public final State<KeyboardMode> kbMode = State.of(KeyboardMode.QWERTY);
    public final State<Boolean> kbShift = State.of(false);
    public final State<Boolean> kbSymbols = State.of(false);
    public final State<String> kbFieldLabel = State.of("");
    public final State<String> kbDraft = State.of("");
    private Consumer<String> kbCommitCallback;

    public String formattedDate() {
        return dtYear.get() + " / " + dtMonth.get() + " / " + dtDay.get();
    }

    public String formattedTime() {
        return dtHour.get() + ":" + dtMin.get() + ":" + dtSec.get();
    }

    public NetConfig activeNetwork() {
        netVersion.get();
        return networks[netTab.get()];
    }

    public void markDirty() {
        dirtyCount.set(dirtyCount.peek() + 1);
    }

    public void selectSection(Section s) {
        section.set(s);
        subPage.set(SubPage.NONE);
        closeKeyboard();
        navRevision.set(navRevision.peek() + 1);
    }

    public void openSubPage(SubPage p) {
        if (p.owner != null) section.set(p.owner);
        subPage.set(p);
        closeKeyboard();
        navRevision.set(navRevision.peek() + 1);
    }

    public void goBack() {
        subPage.set(SubPage.NONE);
        closeKeyboard();
        navRevision.set(navRevision.peek() + 1);
    }

    public void triggerSave() {
        closeKeyboard();
        dirtyCount.set(0);
        modalMessage.set("All configuration parameters have been saved and applied.");
        modal.set(ModalKind.SUCCESS);
    }

    public void rolloverStats() {
        diagPrevGood.set(diagGood.peek());
        diagPrevBad.set(diagBad.peek());
        diagGood.set(0);
        diagBad.set(0);
        diagNoReply.set(0);
        diagChksum.set(0);
    }

    public void toggleVarTest() {
        boolean next = !diagVarRunning.peek();
        diagVarRunning.set(next);
        String t = dtHour.peek() + ":" + dtMin.peek() + ":" + dtSec.peek();
        String d = dtYear.peek() + "/" + dtMonth.peek() + "/" + dtDay.peek();
        diagVarLogs.add(0, new DiagLogRow(d, t, next
                ? "Test started on " + diagVarEquip.peek() + " — polling 250ms (OK)"
                : "Test stopped on " + diagVarEquip.peek()));
        diagVarVer.set(diagVarVer.peek() + 1);
    }

    public void deleteVarLogs() {
        diagVarLogs.clear();
        diagVarVer.set(diagVarVer.peek() + 1);
    }

    public void openKeyboard(String fieldLabel, String initialValue, KeyboardMode mode,
                             Consumer<String> onCommit) {
        kbFieldLabel.set(fieldLabel);
        kbDraft.set(initialValue == null ? "" : initialValue);
        kbMode.set(mode);
        kbShift.set(false);
        kbSymbols.set(false);
        kbCommitCallback = onCommit;
        kbOpen.set(true);
    }

    public void appendKbChar(String ch) {
        String cur = kbDraft.peek();
        if (cur.length() < 48) kbDraft.set(cur + ch);
        if (kbShift.peek()) kbShift.set(false);
    }

    public void backspaceKb() {
        String cur = kbDraft.peek();
        if (!cur.isEmpty()) kbDraft.set(cur.substring(0, cur.length() - 1));
    }

    public void clearKb() { kbDraft.set(""); }

    public void commitKeyboard() {
        String val = kbDraft.peek();
        Consumer<String> cb = kbCommitCallback;
        kbOpen.set(false);
        kbCommitCallback = null;
        if (cb != null) {
            cb.accept(val);
            markDirty();
        }
    }

    public void closeKeyboard() {
        kbOpen.set(false);
        kbCommitCallback = null;
    }

    public void bumpNet() {
        netVersion.set(netVersion.peek() + 1);
        markDirty();
    }
}
