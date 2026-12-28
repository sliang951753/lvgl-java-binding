package io.lvjb.demo.win11settings;

import io.lvjb.ui.State;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure application state for {@code Win11SettingsApp}.
 * Zero UI/LVGL dependencies — every settings page & sub-page reads and mutates this model.
 */
public final class SettingsState {

    public enum Section {
        HOME("Home"),
        SYSTEM("System"),
        BLUETOOTH("Bluetooth & devices"),
        NETWORK("Network & internet"),
        PERSONALIZATION("Personalization"),
        ACCOUNTS("Accounts"),
        TIME_LANGUAGE("Time & language"),
        ACCESSIBILITY("Accessibility"),
        PRIVACY("Privacy & security"),
        UPDATE("Windows Update");

        public final String title;
        Section(String title) { this.title = title; }
    }

    /** Second- and third-level drill-in pages under Network & internet. */
    public enum NetworkSubPage {
        ROOT,
        WIFI,
        WIFI_PROPERTIES
    }

    public static final class WifiNetwork {
        public final String ssid;
        public final String band;
        public final String security;
        public final int signalPct;
        public final String ipv4;
        public final String linkSpeed;

        public WifiNetwork(String ssid, String band, String security, int signalPct,
                           String ipv4, String linkSpeed) {
            this.ssid = ssid;
            this.band = band;
            this.security = security;
            this.signalPct = signalPct;
            this.ipv4 = ipv4;
            this.linkSpeed = linkSpeed;
        }
    }

    /**
     * Declarative modal dialog state — mirrors SwiftUI {@code .sheet(item:)}
     * and Jetpack Compose state-driven {@code AlertDialog}. Null means no modal
     * is presented.
     */
    public static final class DialogModel {
        public enum Kind { RENAME_PC, CONFIRM_REMOVE_BT, CONFIRM_RESTART, EDIT_DNS }

        public final Kind kind;
        public final BtDevice targetDevice;

        private DialogModel(Kind kind, BtDevice targetDevice) {
            this.kind = kind;
            this.targetDevice = targetDevice;
        }

        public static DialogModel renamePc()                 { return new DialogModel(Kind.RENAME_PC, null); }
        public static DialogModel confirmRemove(BtDevice d)  { return new DialogModel(Kind.CONFIRM_REMOVE_BT, d); }
        public static DialogModel confirmRestart()           { return new DialogModel(Kind.CONFIRM_RESTART, null); }
        public static DialogModel editDns()                  { return new DialogModel(Kind.EDIT_DNS, null); }
    }

    public static final class BtDevice {
        public final int id;
        public final String name;
        public final String kind;
        public final int battery;
        public final boolean connected;

        public BtDevice(int id, String name, String kind, int battery, boolean connected) {
            this.id = id;
            this.name = name;
            this.kind = kind;
            this.battery = battery;
            this.connected = connected;
        }

        public BtDevice toggled() {
            return new BtDevice(id, name, kind, battery, !connected);
        }
    }

    // --- Navigation, search, touch keyboard & modal dialog ---
    public final State<Section> section = State.of(Section.HOME);
    public final State<NetworkSubPage> networkSubPage = State.of(NetworkSubPage.ROOT);
    public final State<String> searchQuery = State.of("");
    public final State<Boolean> keyboardOpen = State.of(false);
    public final State<Boolean> kbShift = State.of(false);
    public final State<Boolean> kbNumbers = State.of(false);
    public final State<String> pcName = State.of("WORKSTATION-11");
    public final State<DialogModel> activeDialog = State.of(null);
    public final State<String> pendingRename = State.of("WORKSTATION-11");

    // --- Personalization ---
    public final State<Boolean> darkMode = State.of(true);
    public final State<Integer> accentIdx = State.of(0);
    public final State<Boolean> transparency = State.of(true);

    // --- System (Display / Sound / Notifications / Power / Storage) ---
    public final State<Integer> brightness = State.of(78);
    public final State<Boolean> nightLight = State.of(false);
    public final State<Integer> scaleIdx = State.of(1);       // 125%
    public final State<Integer> resolutionIdx = State.of(1);  // 2560 x 1440
    public final State<Integer> volume = State.of(64);
    public final State<Boolean> muted = State.of(false);
    public final State<Integer> audioOutIdx = State.of(0);
    public final State<Boolean> notificationsOn = State.of(true);
    public final State<Integer> powerModeIdx = State.of(1);   // Balanced

    // --- Bluetooth & devices ---
    public final State<Boolean> btEnabled = State.of(true);
    private final AtomicInteger nextBtId = new AtomicInteger(4);
    public final State<List<BtDevice>> btDevices = State.of(Arrays.asList(
            new BtDevice(1, "MX Master 3S", "Mouse", 86, true),
            new BtDevice(2, "WH-1000XM5", "Audio", 72, true),
            new BtDevice(3, "Keychron Q1 Pro", "Keyboard", 94, false)));

    public final State<Integer> connectedBtCount = State.derived(() -> {
        if (!btEnabled.get()) return 0;
        int n = 0;
        for (BtDevice d : btDevices.get()) if (d.connected) n++;
        return n;
    });

    // --- Network & internet (incl. Wi-Fi sub-pages & hardware properties) ---
    public final State<Boolean> wifiOn = State.of(true);
    public final State<Boolean> airplaneMode = State.of(false);
    public final State<Boolean> meteredConn = State.of(false);
    public final State<Boolean> randomHwAddr = State.of(true);
    public final State<Integer> liveDownMbps = State.of(142);
    public final State<Integer> liveUpMbps = State.of(38);
    public final List<WifiNetwork> availableNetworks = Arrays.asList(
            new WifiNetwork("Office-5G", "6 GHz", "WPA3-Personal", 96, "192.168.10.42", "1201/1201 (Mbps)"),
            new WifiNetwork("Corp-Guest", "5 GHz", "WPA2-Personal", 78, "10.24.8.115", "866/866 (Mbps)"),
            new WifiNetwork("Lab-Bench-2.4G", "2.4 GHz", "WPA2-Personal", 62, "192.168.50.19", "286/286 (Mbps)"),
            new WifiNetwork("Pixel-Hotspot", "5 GHz", "WPA3-Personal", 48, "172.20.10.4", "433/433 (Mbps)"));
    public final State<String> connectedSsid = State.of("Office-5G");
    public final State<String> dnsServers = State.of("1.1.1.1, 8.8.8.8 (Automatic DHCP)");
    public final State<String> pendingDns = State.of("1.1.1.1, 8.8.8.8 (Automatic DHCP)");
    public final State<String> hwPropsCopiedNote = State.of("");

    // --- Accounts ---
    public final State<Boolean> helloFace = State.of(true);
    public final State<Boolean> helloFingerprint = State.of(true);
    public final State<Integer> requireSignInIdx = State.of(0);
    public final State<Boolean> backupOneDrive = State.of(true);
    public final State<Boolean> backupApps = State.of(true);
    public final State<Boolean> backupPrefs = State.of(true);

    // --- Time & language ---
    public final State<Boolean> autoTime = State.of(true);
    public final State<Boolean> autoTimeZone = State.of(false);
    public final State<Integer> timeZoneIdx = State.of(0);
    public final State<Integer> languageIdx = State.of(0);
    public final State<Integer> regionIdx = State.of(0);
    public final State<String> lastTimeSync = State.of("Last synchronized: Today, 00:12");

    // --- Accessibility ---
    public final State<Integer> textScalePct = State.of(100);
    public final State<Boolean> alwaysShowScrollbars = State.of(false);
    public final State<Boolean> animationEffects = State.of(true);
    public final State<Integer> contrastThemeIdx = State.of(0);
    public final State<Boolean> monoAudio = State.of(false);
    public final State<Boolean> liveCaptions = State.of(false);
    public final State<Boolean> stickyKeys = State.of(false);
    public final State<Boolean> filterKeys = State.of(false);

    // --- Privacy & security ---
    public final State<Boolean> findMyDevice = State.of(true);
    public final State<Boolean> adIdEnabled = State.of(false);
    public final State<Boolean> optionalDiag = State.of(false);
    public final State<Boolean> permLocation = State.of(true);
    public final State<Boolean> permCamera = State.of(true);
    public final State<Boolean> permMicrophone = State.of(true);

    // --- Windows Update ---
    public final State<Boolean> checkingUpdates = State.of(false);
    public final State<Integer> updateProgress = State.of(100);
    public final State<String> lastChecked = State.of("Last checked: Today, 02:15");
    public final State<Boolean> activeHoursAuto = State.of(true);

    // --- Diagnostics (selftest) ---
    public final List<String> lifecycleLog = new ArrayList<>();

    // --- Navigation helpers ---
    public void selectSection(Section s) {
        section.set(s);
        if (s != Section.NETWORK) {
            networkSubPage.set(NetworkSubPage.ROOT);
        }
    }

    public boolean canGoBack() {
        return (section.get() == Section.NETWORK && networkSubPage.get() != NetworkSubPage.ROOT)
                || section.get() != Section.HOME;
    }

    public void goBack() {
        if (section.peek() == Section.NETWORK) {
            NetworkSubPage sub = networkSubPage.peek();
            if (sub == NetworkSubPage.WIFI_PROPERTIES) {
                networkSubPage.set(NetworkSubPage.WIFI);
                return;
            }
            if (sub == NetworkSubPage.WIFI) {
                networkSubPage.set(NetworkSubPage.ROOT);
                return;
            }
        }
        section.set(Section.HOME);
    }

    public WifiNetwork activeWifi() {
        String ssid = connectedSsid.get();
        for (WifiNetwork n : availableNetworks) {
            if (n.ssid.equals(ssid)) return n;
        }
        return availableNetworks.get(0);
    }

    public void connectWifi(String ssid) {
        if (airplaneMode.peek()) airplaneMode.set(false);
        if (!wifiOn.peek()) wifiOn.set(true);
        connectedSsid.set(ssid);
        hwPropsCopiedNote.set("");
    }

    public void disconnectWifi() {
        connectedSsid.set("");
    }

    public void openEditDnsDialog() {
        pendingDns.set(dnsServers.peek());
        activeDialog.set(DialogModel.editDns());
    }

    public void confirmDns() {
        dnsServers.set(pendingDns.peek());
        activeDialog.set(null);
    }

    // --- Actions ---
    public void appendSearchChar(String ch) {
        String cur = searchQuery.peek();
        if (cur.length() < 32) searchQuery.set(cur + ch);
        if (kbShift.peek()) kbShift.set(false);
    }

    public void backspaceSearch() {
        String cur = searchQuery.peek();
        if (!cur.isEmpty()) searchQuery.set(cur.substring(0, cur.length() - 1));
    }

    public void clearSearch() {
        searchQuery.set("");
    }

    public void closeKeyboard() {
        keyboardOpen.set(false);
    }

    public void toggleKbShift() {
        kbShift.set(!kbShift.peek());
    }

    public void toggleKbNumbers() {
        kbNumbers.set(!kbNumbers.peek());
    }

    public void navigateFromSearch(Section sec, NetworkSubPage sub) {
        section.set(sec);
        networkSubPage.set(sub);
        keyboardOpen.set(false);
    }

    public void applyThemePreset(boolean dark, int accentIndex) {
        darkMode.set(dark);
        accentIdx.set(accentIndex);
    }

    public void setAccentIdx(int idx) {
        accentIdx.set(idx);
    }

    public void openNetworkSubPage(NetworkSubPage sub) {
        networkSubPage.set(sub);
    }

    public void setWifiEnabled(boolean on) {
        wifiOn.set(on);
        if (on && airplaneMode.peek()) airplaneMode.set(false);
    }

    public void setAirplaneMode(boolean on) {
        airplaneMode.set(on);
        if (on) wifiOn.set(false);
    }

    public void copyHardwareProps() {
        hwPropsCopiedNote.set("Copied to clipboard");
    }

    public void setVolume(int v) {
        volume.set(v);
        if (v > 0 && muted.peek()) muted.set(false);
    }

    public void syncTimeNow() {
        lastTimeSync.set("Last synchronized: Just now");
    }

    public void openRenameDialog() {
        pendingRename.set(pcName.peek());
        activeDialog.set(DialogModel.renamePc());
    }

    public void confirmRenamePc() {
        String name = pendingRename.peek();
        if (name != null && !name.isEmpty()) pcName.set(name);
        activeDialog.set(null);
    }

    public void requestRemoveBtDevice(BtDevice d) {
        activeDialog.set(DialogModel.confirmRemove(d));
    }

    public void openRestartDialog() {
        activeDialog.set(DialogModel.confirmRestart());
    }

    public void dismissDialog() {
        activeDialog.set(null);
    }

    public void addBtDevice() {
        int id = nextBtId.getAndIncrement();
        List<BtDevice> next = new ArrayList<>(btDevices.peek());
        next.add(new BtDevice(id, "Surface Earbuds #" + id, "Audio", 100, true));
        btDevices.set(next);
    }

    public void toggleBtDevice(int id) {
        List<BtDevice> next = new ArrayList<>();
        for (BtDevice d : btDevices.peek()) next.add(d.id == id ? d.toggled() : d);
        btDevices.set(next);
    }

    public void removeBtDevice(int id) {
        List<BtDevice> next = new ArrayList<>();
        for (BtDevice d : btDevices.peek()) if (d.id != id) next.add(d);
        btDevices.set(next);
    }

    public void triggerUpdateCheck() {
        boolean next = !checkingUpdates.peek();
        checkingUpdates.set(next);
        if (next) {
            updateProgress.set(35);
            lastChecked.set("Checking for updates...");
        } else {
            updateProgress.set(100);
            lastChecked.set("You're up to date • Just now");
        }
    }

    public void tickNetwork(long elapsedMs) {
        if (!wifiOn.peek() || airplaneMode.peek() || connectedSsid.peek().isEmpty()) {
            liveDownMbps.set(0);
            liveUpMbps.set(0);
            return;
        }
        liveDownMbps.set(125 + (int) (45 * Math.sin(elapsedMs / 900.0)));
        liveUpMbps.set(32 + (int) (14 * Math.cos(elapsedMs / 1100.0)));
    }
}
