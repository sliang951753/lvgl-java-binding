package io.lvjb.demo.smarthome;

import io.lvjb.ui.State;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure application state layer for SmartHomeApp (single source of truth).
 * Zero UI or LVGL imports — every screen reads from and dispatches actions
 * into this model.
 */
public final class AppState {

    public enum Page { OVERVIEW, ENERGY, CLIMATE, AUTOMATIONS, SETTINGS }

    public enum TaskFilter { ALL, ACTIVE, DONE }

    public static final class Device {
        public final String id;
        public final String name;
        public final String room;
        public final int maxWatts;
        public final State<Boolean> on;
        public final State<Integer> level;

        public Device(String id, String name, String room, int maxWatts, boolean on, int level) {
            this.id = id;
            this.name = name;
            this.room = room;
            this.maxWatts = maxWatts;
            this.on = State.of(on);
            this.level = State.of(level);
        }

        public int currentWatts() {
            return on.get() ? (maxWatts * level.get()) / 100 : 0;
        }
    }

    public static final class Automation {
        public final int id;
        public final String title;
        public final boolean done;

        public Automation(int id, String title, boolean done) {
            this.id = id;
            this.title = title;
            this.done = done;
        }

        public Automation toggled() { return new Automation(id, title, !done); }
    }

    // --- Navigation & appearance ---
    public final State<Page> page = State.of(Page.OVERVIEW);
    public final State<Boolean> darkMode = State.of(false);
    public final State<Integer> accentIdx = State.of(0);

    // --- Climate ---
    public final State<Integer> climateZone = State.of(0); // 0=Living, 1=Bedroom, 2=Studio, 3=Kitchen
    public final State<Integer> targetTemp = State.of(22);
    public final State<Boolean> ecoMode = State.of(true);
    public final State<Integer> humidity = State.of(48);

    // --- Energy & live telemetry ---
    public final State<Integer> liveGridLoad = State.of(32); // high-frequency isolated scope
    public final State<Boolean> syncingMeter = State.of(false);
    public final State<Integer> chartRange = State.of(0); // 0=Today, 1=Week

    // --- Devices ---
    public final List<Device> devices = Arrays.asList(
            new Device("lamp", "Living Lamp", "Living Room", 60, true, 80),
            new Device("fan", "Desk Fan", "Studio", 45, true, 50),
            new Device("ac", "Studio AC", "Studio", 900, false, 65),
            new Device("porch", "Porch Light", "Entrance", 30, true, 100));

    // --- Derived KPIs (lazy, diamond-safe, equality-short-circuited) ---
    public final State<Integer> activeDevices = State.derived(() -> {
        int n = 0;
        for (Device d : devices) if (d.on.get()) n++;
        return n;
    });

    public final State<Integer> totalWatts = State.derived(() -> {
        int w = 0;
        for (Device d : devices) w += d.currentWatts();
        return w;
    });

    /** Normalized 0..100 power meter level for animated El.bar(). */
    public final State<Integer> powerPercent = State.derived(() ->
            Math.min(100, (totalWatts.get() * 100) / 1035));

    // --- Automations (keyed list + filter) ---
    private final AtomicInteger nextTaskId = new AtomicInteger(4);
    public final State<TaskFilter> taskFilter = State.of(TaskFilter.ALL);
    public final State<List<Automation>> tasks = State.of(Arrays.asList(
            new Automation(1, "Dim living lamp at 22:00", false),
            new Automation(2, "Turn off porch light at sunrise", true),
            new Automation(3, "Enable Eco mode when away", false)));

    // --- Diagnostics (for selftest) ---
    public final List<String> lifecycleLog = new ArrayList<>();
    public final AtomicInteger aboutMemoRenders = new AtomicInteger();

    // --- Actions ---
    public int addTask(String prefix) {
        int id = nextTaskId.getAndIncrement();
        List<Automation> next = new ArrayList<>(tasks.peek());
        next.add(new Automation(id, prefix + " #" + id, false));
        tasks.set(next);
        return id;
    }

    public void toggleTask(int id) {
        List<Automation> next = new ArrayList<>();
        for (Automation a : tasks.peek()) next.add(a.id == id ? a.toggled() : a);
        tasks.set(next);
    }

    public void removeTask(int id) {
        List<Automation> next = new ArrayList<>();
        for (Automation a : tasks.peek()) if (a.id != id) next.add(a);
        tasks.set(next);
    }

    public void selectZone(int zoneIdx) {
        climateZone.set(zoneIdx);
        // Simulate per-zone ambient humidity so the animated humidity bar moves smoothly
        int[] zoneHumidity = { 48, 54, 41, 62 };
        humidity.set(zoneHumidity[Math.max(0, Math.min(zoneHumidity.length - 1, zoneIdx))]);
    }

    public void tickTelemetry(long elapsedMs) {
        liveGridLoad.set(35 + (int) (25 * Math.sin(elapsedMs / 1200.0)));
    }

    public void setTaskFilter(TaskFilter filter) {
        taskFilter.set(filter);
    }

    public void setChartRange(int range) {
        chartRange.set(range);
    }

    public void toggleSyncingMeter() {
        syncingMeter.set(!syncingMeter.peek());
    }

    public void setAccentIdx(int idx) {
        accentIdx.set(idx);
    }
}
