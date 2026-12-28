package io.lvjb.demo.schneider;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure immutable UI state snapshot for {@code SchneiderConfigApp} (MVI model).
 *
 * <p>Views receive a read-only {@code ConfigState} snapshot and cannot mutate any
 * field directly; all updates flow through {@link ConfigStore#dispatch(ConfigIntent)}.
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
        NETWORK("Network", "\uF1EB", Section.OFFLINE),
        SETTING("Setting", "\uF013", Section.OFFLINE),
        SELF_TEST("Self Test", "\uF0AD", Section.OFFLINE),
        IO("IO Manager", "\uF1E6", Section.OFFLINE),
        WEB_GATE("Web Gate", "\uF0AC", Section.OFFLINE),
        SECURE_CONNECT("Secure Connect", "\uF023", Section.OFFLINE),
        WIRELESS("Wireless", "\uF1EB", Section.OFFLINE),
        VPN("VPN", "\uF132", Section.OFFLINE),
        DATE_TIME("Datetime", "\uF017", Section.SYSTEM),
        LANGUAGE("Language", "\uF0AC", Section.SYSTEM),
        VER_INFO("Ver. Info", "\uF05A", Section.SYSTEM),
        MEMORY("Memory", "\uF1C0", Section.SYSTEM),
        BRIGHTNESS("Brightness", "\uF185", Section.SYSTEM),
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

    public enum ModalKind { NONE, PROCESSING, SUCCESS, FAILED, HIDDEN_WIFI, RUN_MODE }
    public enum KeyboardMode { QWERTY, NUMERIC }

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

    /** Immutable network interface configuration. */
    public static final class NetConfig {
        public final String name;
        public final boolean enabled;
        public final String ip;
        public final String subnet;
        public final String gateway;
        public final boolean dhcp;
        public final String hostName;
        public final boolean dnsEnabled;
        public final String dnsServer;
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

        public NetConfig withEnabled(boolean v)    { return new NetConfig(name, v, ip, subnet, gateway, dhcp, hostName, dnsEnabled, dnsServer, mac); }
        public NetConfig withIp(String v)          { return new NetConfig(name, enabled, v, subnet, gateway, dhcp, hostName, dnsEnabled, dnsServer, mac); }
        public NetConfig withSubnet(String v)      { return new NetConfig(name, enabled, ip, v, gateway, dhcp, hostName, dnsEnabled, dnsServer, mac); }
        public NetConfig withGateway(String v)     { return new NetConfig(name, enabled, ip, subnet, v, dhcp, hostName, dnsEnabled, dnsServer, mac); }
        public NetConfig withDhcp(boolean v)       { return new NetConfig(name, enabled, ip, subnet, gateway, v, hostName, dnsEnabled, dnsServer, mac); }
        public NetConfig withHostName(String v)    { return new NetConfig(name, enabled, ip, subnet, gateway, dhcp, v, dnsEnabled, dnsServer, mac); }
        public NetConfig withDnsEnabled(boolean v) { return new NetConfig(name, enabled, ip, subnet, gateway, dhcp, hostName, v, dnsServer, mac); }
        public NetConfig withDnsServer(String v)   { return new NetConfig(name, enabled, ip, subnet, gateway, dhcp, hostName, dnsEnabled, v, mac); }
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

    // Navigation & Theme
    public final boolean darkMode;
    public final Section section;
    public final SubPage subPage;
    public final int navRevision;
    public final int dirtyCount;

    // 1.1 Network
    public final int netTab;
    public final List<NetConfig> networks;

    // 1.2 Setting
    public final boolean buzzerTriggerMode;
    public final String backlightWait;
    public final boolean com1PowerSupply;
    public final boolean operationSwitch;
    public final boolean allowEthDownload;

    // 1.3 Self Test
    public final String selfTestTarget;
    public final String com2Mode;
    public final String selfTestResult;

    // 1.4 IO Manager
    public final int ioTab;
    public final String ioDriver;
    public final String ioEquipment;
    public final String eqIp;
    public final boolean eqSecondaryEnabled;
    public final String eqSecondaryIp;
    public final String eqUnitNumber;
    public final String eqFrameLength;
    public final String eqDoubleWordOrder;
    public final String eqAsciiByteOrder;

    // 1.5 Web Gate
    public final int webGatePolicy;
    public final List<String> webGateIpList;
    public final int webGateSelectedIdx;

    // 1.6 Secure Connect
    public final boolean secureConnectAccess;
    public final String smeVersion;
    public final String smeServerAddress;
    public final String smeDomainToken;
    public final String smeProxyAddress;
    public final String smeProxyUser;
    public final String smeProxyPassword;

    // 1.7 Wireless
    public final int wirelessTab;
    public final boolean wifiEnabled;
    public final String wifiMode;
    public final String connectedSsid;
    public final String hotspotSsid;
    public final String hotspotEncryption;
    public final String hotspotPassword;
    public final boolean hotspotShowPass;
    public final String hotspotBand;
    public final boolean wifiPassthrough;
    public final String hiddenSsid;
    public final String hiddenPassword;
    public final boolean cellularEnabled;
    public final String cellularIp;
    public final String cellularSubnet;
    public final boolean cellularAutoTrigger;
    public final List<WifiNetwork> wifiNetworks;

    // 1.8 VPN
    public final boolean vpnEnabled;
    public final String vpnDomain;

    // 2.1 System Datetime
    public final String dtYear, dtMonth, dtDay, dtHour, dtMin, dtSec;
    public final String timeZone;
    public final boolean dstAuto;
    public final String dstType;
    public final String dstAmount;
    public final String dstAddSpec;
    public final String dstSubSpec;

    // 2.2 Language & 2.5 Brightness
    public final String language;
    public final int brightness;

    // 3.1 Diagnostics - Variables
    public final String diagVarEquip;
    public final boolean diagVarRunning;
    public final List<DiagLogRow> diagVarLogs;

    // 3.2 Diagnostics - Statistics
    public final String diagStatEquip;
    public final boolean diagScanning;
    public final int diagGood;
    public final int diagPrevGood;
    public final int diagBad;
    public final int diagPrevBad;
    public final int diagNoReply;
    public final int diagChksum;

    // Modals & Keyboard
    public final ModalKind modal;
    public final String modalMessage;
    public final boolean kbOpen;
    public final KeyboardMode kbMode;
    public final boolean kbShift;
    public final boolean kbSymbols;
    public final String kbFieldLabel;
    public final String kbDraft;

    private ConfigState(Builder b) {
        this.darkMode = b.darkMode;
        this.section = b.section;
        this.subPage = b.subPage;
        this.navRevision = b.navRevision;
        this.dirtyCount = b.dirtyCount;
        this.netTab = b.netTab;
        this.networks = Collections.unmodifiableList(b.networks);
        this.buzzerTriggerMode = b.buzzerTriggerMode;
        this.backlightWait = b.backlightWait;
        this.com1PowerSupply = b.com1PowerSupply;
        this.operationSwitch = b.operationSwitch;
        this.allowEthDownload = b.allowEthDownload;
        this.selfTestTarget = b.selfTestTarget;
        this.com2Mode = b.com2Mode;
        this.selfTestResult = b.selfTestResult;
        this.ioTab = b.ioTab;
        this.ioDriver = b.ioDriver;
        this.ioEquipment = b.ioEquipment;
        this.eqIp = b.eqIp;
        this.eqSecondaryEnabled = b.eqSecondaryEnabled;
        this.eqSecondaryIp = b.eqSecondaryIp;
        this.eqUnitNumber = b.eqUnitNumber;
        this.eqFrameLength = b.eqFrameLength;
        this.eqDoubleWordOrder = b.eqDoubleWordOrder;
        this.eqAsciiByteOrder = b.eqAsciiByteOrder;
        this.webGatePolicy = b.webGatePolicy;
        this.webGateIpList = Collections.unmodifiableList(b.webGateIpList);
        this.webGateSelectedIdx = b.webGateSelectedIdx;
        this.secureConnectAccess = b.secureConnectAccess;
        this.smeVersion = b.smeVersion;
        this.smeServerAddress = b.smeServerAddress;
        this.smeDomainToken = b.smeDomainToken;
        this.smeProxyAddress = b.smeProxyAddress;
        this.smeProxyUser = b.smeProxyUser;
        this.smeProxyPassword = b.smeProxyPassword;
        this.wirelessTab = b.wirelessTab;
        this.wifiEnabled = b.wifiEnabled;
        this.wifiMode = b.wifiMode;
        this.connectedSsid = b.connectedSsid;
        this.hotspotSsid = b.hotspotSsid;
        this.hotspotEncryption = b.hotspotEncryption;
        this.hotspotPassword = b.hotspotPassword;
        this.hotspotShowPass = b.hotspotShowPass;
        this.hotspotBand = b.hotspotBand;
        this.wifiPassthrough = b.wifiPassthrough;
        this.hiddenSsid = b.hiddenSsid;
        this.hiddenPassword = b.hiddenPassword;
        this.cellularEnabled = b.cellularEnabled;
        this.cellularIp = b.cellularIp;
        this.cellularSubnet = b.cellularSubnet;
        this.cellularAutoTrigger = b.cellularAutoTrigger;
        this.wifiNetworks = Collections.unmodifiableList(b.wifiNetworks);
        this.vpnEnabled = b.vpnEnabled;
        this.vpnDomain = b.vpnDomain;
        this.dtYear = b.dtYear;
        this.dtMonth = b.dtMonth;
        this.dtDay = b.dtDay;
        this.dtHour = b.dtHour;
        this.dtMin = b.dtMin;
        this.dtSec = b.dtSec;
        this.timeZone = b.timeZone;
        this.dstAuto = b.dstAuto;
        this.dstType = b.dstType;
        this.dstAmount = b.dstAmount;
        this.dstAddSpec = b.dstAddSpec;
        this.dstSubSpec = b.dstSubSpec;
        this.language = b.language;
        this.brightness = b.brightness;
        this.diagVarEquip = b.diagVarEquip;
        this.diagVarRunning = b.diagVarRunning;
        this.diagVarLogs = Collections.unmodifiableList(b.diagVarLogs);
        this.diagStatEquip = b.diagStatEquip;
        this.diagScanning = b.diagScanning;
        this.diagGood = b.diagGood;
        this.diagPrevGood = b.diagPrevGood;
        this.diagBad = b.diagBad;
        this.diagPrevBad = b.diagPrevBad;
        this.diagNoReply = b.diagNoReply;
        this.diagChksum = b.diagChksum;
        this.modal = b.modal;
        this.modalMessage = b.modalMessage;
        this.kbOpen = b.kbOpen;
        this.kbMode = b.kbMode;
        this.kbShift = b.kbShift;
        this.kbSymbols = b.kbSymbols;
        this.kbFieldLabel = b.kbFieldLabel;
        this.kbDraft = b.kbDraft;
    }

    public NetConfig activeNetwork() { return networks.get(netTab); }
    public String formattedDate()    { return dtYear + " / " + dtMonth + " / " + dtDay; }
    public String formattedTime()    { return dtHour + ":" + dtMin + ":" + dtSec; }

    public static ConfigState initial() {
        return new Builder().build();
    }

    Builder toBuilder() {
        return new Builder(this);
    }

    /** Package-private builder used exclusively by {@link ConfigStore} reducers. */
    static final class Builder {
        boolean darkMode = true;
        Section section = Section.OFFLINE;
        SubPage subPage = SubPage.NONE;
        int navRevision = 0;
        int dirtyCount = 0;
        int netTab = 0;
        List<NetConfig> networks = Arrays.asList(
                new NetConfig("Network 1", true,  "192.168.1.100", "255.255.255.0", "192.168.1.1",
                        false, "HMI-PANEL-01", true,  "192.168.1.1", "00:01:23:44:34:00"),
                new NetConfig("Network 2", true,  "10.10.20.55",   "255.255.0.0",   "10.10.0.1",
                        true,  "HMI-OT-LAN2",  true,  "10.10.0.2",   "00:01:23:44:34:01"),
                new NetConfig("Network 3", false, "172.16.0.10",   "255.255.255.0", "172.16.0.1",
                        false, "HMI-FIELD-03", false, "8.8.8.8",     "00:01:23:44:34:02"));
        boolean buzzerTriggerMode = true;
        String backlightWait = "10 Minutes";
        boolean com1PowerSupply = true;
        boolean operationSwitch = false;
        boolean allowEthDownload = true;
        String selfTestTarget = "COM2";
        String com2Mode = "RS-485 (2-Wire)";
        String selfTestResult = "Ready — select Touch Panel, COM1, or COM2 and tap Run Test";
        int ioTab = 1;
        String ioDriver = "ModbusTCPIP02";
        String ioEquipment = "ModbusEquipment 01";
        String eqIp = "192.168.1.100";
        boolean eqSecondaryEnabled = true;
        String eqSecondaryIp = "192.168.1.101";
        String eqUnitNumber = "255";
        String eqFrameLength = "120";
        String eqDoubleWordOrder = "High Word First";
        String eqAsciiByteOrder = "Low Byte First";
        int webGatePolicy = 0;
        List<String> webGateIpList = Arrays.asList("192.168.1.20", "192.168.1.25");
        int webGateSelectedIdx = 0;
        boolean secureConnectAccess = true;
        String smeVersion = "23074";
        String smeServerAddress = "gate.se-cloud.example.com";
        String smeDomainToken = "Plant-East-01";
        String smeProxyAddress = "10.10.0.254:8080";
        String smeProxyUser = "hmi-agent";
        String smeProxyPassword = "********";
        int wirelessTab = 0;
        boolean wifiEnabled = true;
        String wifiMode = "Device/Station";
        String connectedSsid = "HMI_Debug_Net";
        String hotspotSsid = "HMI_Hotspot_01";
        String hotspotEncryption = "WPA2-Personal";
        String hotspotPassword = "admin123456";
        boolean hotspotShowPass = false;
        String hotspotBand = "2.4GHz";
        boolean wifiPassthrough = false;
        String hiddenSsid = "";
        String hiddenPassword = "";
        boolean cellularEnabled = true;
        String cellularIp = "192.168.1.100";
        String cellularSubnet = "255.255.255.0";
        boolean cellularAutoTrigger = true;
        List<WifiNetwork> wifiNetworks = Arrays.asList(
                new WifiNetwork("HMI_Debug_Net", "WPA3-Personal", 3),
                new WifiNetwork("Plant_OT_5GHz", "WPA2-Enterprise", 3),
                new WifiNetwork("Maintenance_AP", "WPA2-Personal", 2),
                new WifiNetwork("Free_Public_Wifi", "None", 1));
        boolean vpnEnabled = true;
        String vpnDomain = "vpn.schneider-electric.com";
        String dtYear = "2026", dtMonth = "02", dtDay = "25", dtHour = "14", dtMin = "22", dtSec = "16";
        String timeZone = "(GMT+08:00)";
        boolean dstAuto = true;
        String dstType = "Rule";
        String dstAmount = "+60 Minutes";
        String dstAddSpec = "Second Sun Mar @ 02:00";
        String dstSubSpec = "First Sun Nov @ 02:00";
        String language = "English (US)";
        int brightness = 82;
        String diagVarEquip = "ModbusEquipment01";
        boolean diagVarRunning = false;
        List<DiagLogRow> diagVarLogs = Arrays.asList(
                new DiagLogRow("2026/02/25", "14:21:04", "Connected to ModbusEquipment01 (192.168.1.100:502)"),
                new DiagLogRow("2026/02/25", "14:21:05", "Read %MW100 Motor_Speed_RPM = 1450 (GOOD)"),
                new DiagLogRow("2026/02/25", "14:21:06", "Read %MF104 Line_Temp_C = 42.6 C (GOOD)"));
        String diagStatEquip = "ModbusEquipment01";
        boolean diagScanning = true;
        int diagGood = 12450, diagPrevGood = 12400, diagBad = 2, diagPrevBad = 0, diagNoReply = 1, diagChksum = 1;
        ModalKind modal = ModalKind.NONE;
        String modalMessage = "";
        boolean kbOpen = false;
        KeyboardMode kbMode = KeyboardMode.QWERTY;
        boolean kbShift = false;
        boolean kbSymbols = false;
        String kbFieldLabel = "";
        String kbDraft = "";

        Builder() {}

        Builder(ConfigState s) {
            this.darkMode = s.darkMode;
            this.section = s.section;
            this.subPage = s.subPage;
            this.navRevision = s.navRevision;
            this.dirtyCount = s.dirtyCount;
            this.netTab = s.netTab;
            this.networks = s.networks;
            this.buzzerTriggerMode = s.buzzerTriggerMode;
            this.backlightWait = s.backlightWait;
            this.com1PowerSupply = s.com1PowerSupply;
            this.operationSwitch = s.operationSwitch;
            this.allowEthDownload = s.allowEthDownload;
            this.selfTestTarget = s.selfTestTarget;
            this.com2Mode = s.com2Mode;
            this.selfTestResult = s.selfTestResult;
            this.ioTab = s.ioTab;
            this.ioDriver = s.ioDriver;
            this.ioEquipment = s.ioEquipment;
            this.eqIp = s.eqIp;
            this.eqSecondaryEnabled = s.eqSecondaryEnabled;
            this.eqSecondaryIp = s.eqSecondaryIp;
            this.eqUnitNumber = s.eqUnitNumber;
            this.eqFrameLength = s.eqFrameLength;
            this.eqDoubleWordOrder = s.eqDoubleWordOrder;
            this.eqAsciiByteOrder = s.eqAsciiByteOrder;
            this.webGatePolicy = s.webGatePolicy;
            this.webGateIpList = s.webGateIpList;
            this.webGateSelectedIdx = s.webGateSelectedIdx;
            this.secureConnectAccess = s.secureConnectAccess;
            this.smeVersion = s.smeVersion;
            this.smeServerAddress = s.smeServerAddress;
            this.smeDomainToken = s.smeDomainToken;
            this.smeProxyAddress = s.smeProxyAddress;
            this.smeProxyUser = s.smeProxyUser;
            this.smeProxyPassword = s.smeProxyPassword;
            this.wirelessTab = s.wirelessTab;
            this.wifiEnabled = s.wifiEnabled;
            this.wifiMode = s.wifiMode;
            this.connectedSsid = s.connectedSsid;
            this.hotspotSsid = s.hotspotSsid;
            this.hotspotEncryption = s.hotspotEncryption;
            this.hotspotPassword = s.hotspotPassword;
            this.hotspotShowPass = s.hotspotShowPass;
            this.hotspotBand = s.hotspotBand;
            this.wifiPassthrough = s.wifiPassthrough;
            this.hiddenSsid = s.hiddenSsid;
            this.hiddenPassword = s.hiddenPassword;
            this.cellularEnabled = s.cellularEnabled;
            this.cellularIp = s.cellularIp;
            this.cellularSubnet = s.cellularSubnet;
            this.cellularAutoTrigger = s.cellularAutoTrigger;
            this.wifiNetworks = s.wifiNetworks;
            this.vpnEnabled = s.vpnEnabled;
            this.vpnDomain = s.vpnDomain;
            this.dtYear = s.dtYear;
            this.dtMonth = s.dtMonth;
            this.dtDay = s.dtDay;
            this.dtHour = s.dtHour;
            this.dtMin = s.dtMin;
            this.dtSec = s.dtSec;
            this.timeZone = s.timeZone;
            this.dstAuto = s.dstAuto;
            this.dstType = s.dstType;
            this.dstAmount = s.dstAmount;
            this.dstAddSpec = s.dstAddSpec;
            this.dstSubSpec = s.dstSubSpec;
            this.language = s.language;
            this.brightness = s.brightness;
            this.diagVarEquip = s.diagVarEquip;
            this.diagVarRunning = s.diagVarRunning;
            this.diagVarLogs = s.diagVarLogs;
            this.diagStatEquip = s.diagStatEquip;
            this.diagScanning = s.diagScanning;
            this.diagGood = s.diagGood;
            this.diagPrevGood = s.diagPrevGood;
            this.diagBad = s.diagBad;
            this.diagPrevBad = s.diagPrevBad;
            this.diagNoReply = s.diagNoReply;
            this.diagChksum = s.diagChksum;
            this.modal = s.modal;
            this.modalMessage = s.modalMessage;
            this.kbOpen = s.kbOpen;
            this.kbMode = s.kbMode;
            this.kbShift = s.kbShift;
            this.kbSymbols = s.kbSymbols;
            this.kbFieldLabel = s.kbFieldLabel;
            this.kbDraft = s.kbDraft;
        }

        ConfigState build() { return new ConfigState(this); }
    }
}
