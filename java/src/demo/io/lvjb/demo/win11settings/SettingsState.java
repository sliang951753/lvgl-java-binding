package io.lvjb.demo.win11settings;

import io.lvjb.ui.State;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure application state for {@code Win11SettingsApp}.
 * Zero UI/LVGL dependencies — every settings page reads and mutates this model.
 */
public final class SettingsState {

    public enum Section {
        HOME("Home"),
        SYSTEM("System"),
        BLUETOOTH("Bluetooth & devices"),
        NETWORK("Network & internet"),
        PERSONALIZATION("Personalization"),
        UPDATE("Windows Update");

        public final String title;
        Section(String title) { this.title = title; }
    }

    /**
     * Declarative modal dialog state — mirrors SwiftUI {@code .sheet(item:)}
     * and Jetpack Compose state-driven {@code AlertDialog}. Null means no modal
     * is presented.
     */
    public static final class DialogModel {
        public enum Kind { RENAME_PC, CONFIRM_REMOVE_BT, CONFIRM_RESTART }

        public final Kind kind;
        public final BtDevice targetDevice;

        private DialogModel(Kind kind, BtDevice targetDevice) {
            this.kind = kind;
            this.targetDevice = targetDevice;
        }

        public static DialogModel renamePc()                 { return new DialogModel(Kind.RENAME_PC, null); }
        public static DialogModel confirmRemove(BtDevice d)  { return new DialogModel(Kind.CONFIRM_REMOVE_BT, d); }
        public static DialogModel confirmRestart()           { return new DialogModel(Kind.CONFIRM_RESTART, null); }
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

    // --- Navigation, search & modal dialog ---
    public final State<Section> section = State.of(Section.HOME);
    public final State<String> searchQuery = State.of("");
    public final State<String> pcName = State.of("WORKSTATION-11");
    public final State<DialogModel> activeDialog = State.of(null);
    public final State<String> pendingRename = State.of("WORKSTATION-11");

    // --- Personalization ---
    public final State<Boolean> darkMode = State.of(false);
    public final State<Integer> accentIdx = State.of(0);
    public final State<Boolean> transparency = State.of(true);

    // --- System (Display / Sound / Storage) ---
    public final State<Integer> brightness = State.of(78);
    public final State<Boolean> nightLight = State.of(false);
    public final State<Integer> scaleIdx = State.of(1);       // 125%
    public final State<Integer> resolutionIdx = State.of(1);  // 2560 x 1440
    public final State<Integer> volume = State.of(64);
    public final State<Boolean> muted = State.of(false);
    public final State<Integer> audioOutIdx = State.of(0);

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

    // --- Network & internet ---
    public final State<Boolean> wifiOn = State.of(true);
    public final State<Boolean> airplaneMode = State.of(false);
    public final State<Boolean> meteredConn = State.of(false);
    public final State<Integer> liveDownMbps = State.of(142);
    public final State<Integer> liveUpMbps = State.of(38);

    // --- Windows Update ---
    public final State<Boolean> checkingUpdates = State.of(false);
    public final State<Integer> updateProgress = State.of(100);
    public final State<String> lastChecked = State.of("Last checked: Today, 02:15");
    public final State<Boolean> activeHoursAuto = State.of(true);

    // --- Diagnostics (selftest) ---
    public final List<String> lifecycleLog = new ArrayList<>();

    // --- Actions ---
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
        if (!wifiOn.peek() || airplaneMode.peek()) {
            liveDownMbps.set(0);
            liveUpMbps.set(0);
            return;
        }
        liveDownMbps.set(125 + (int) (45 * Math.sin(elapsedMs / 900.0)));
        liveUpMbps.set(32 + (int) (14 * Math.cos(elapsedMs / 1100.0)));
    }
}
