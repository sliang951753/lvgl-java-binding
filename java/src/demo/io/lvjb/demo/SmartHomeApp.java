package io.lvjb.demo;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Style;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.StyleSlot;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.Effects;
import io.lvjb.ui.El;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Remember;
import io.lvjb.ui.State;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;
import io.lvjb.ui.draw.Stroke;
import io.lvjb.ui.draw.TextStyle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Complete declarative UI application built on the {@code io.lvjb.ui}
 * framework (Compose / SwiftUI architecture):
 *
 * <ul>
 *   <li>Multi-screen navigation (Overview, Climate, Automations, Settings)</li>
 *   <li>Local {@link ThemeScope} ({@code CompositionLocal}): always-dark sidebar
 *       next to a switchable Light/Dark workspace</li>
 *   <li>Shared {@link StyleSlot}s + {@code StateStore.setTheme} for O(1) re-skinning</li>
 *   <li>Reactive {@link State} + {@link State#derived} KPIs (active devices & watts)</li>
 *   <li>Component-local {@link Remember#remember} (per-card expand/collapse) and
 *       {@link Remember#rememberValue} memoization</li>
 *   <li>Isolated {@link El#scope} for high-frequency live telemetry + self-drawn
 *       {@link El#canvas} power gauge (zero root re-renders on tick)</li>
 *   <li>Skippable {@link El#memo} static sections</li>
 *   <li>Keyed list reconciliation with exit fade transitions & {@link El#when}</li>
 *   <li>Two-way {@link State} bindings ({@code El.slider(State)}, {@code El.switchBox(State)},
 *       {@code El.arc(State)}) and {@code applyIf} conditional styling via {@code VT_UNSET}</li>
 *   <li>Lifecycle {@link Effects} (screen enter/leave + LIFO disposal on {@link HostPump#close})</li>
 * </ul>
 *
 * <p>Run interactively on Win32:
 * <pre>{@code
 * java -Djava.library.path=bin -cp "bin/lvjb.jar;build/demo-classes" io.lvjb.demo.SmartHomeApp
 * }</pre>
 */
public final class SmartHomeApp {

    enum Page { OVERVIEW, CLIMATE, TASKS, SETTINGS }

    static final class Device {
        final String id;
        final String name;
        final int maxWatts;
        final State<Boolean> on;
        final State<Integer> level;

        Device(String id, String name, int maxWatts, boolean on, int level) {
            this.id = id;
            this.name = name;
            this.maxWatts = maxWatts;
            this.on = State.of(on);
            this.level = State.of(level);
        }

        int currentWatts() {
            return on.get() ? (maxWatts * level.get()) / 100 : 0;
        }
    }

    static final class Automation {
        final int id;
        final String title;
        final boolean done;

        Automation(int id, String title, boolean done) {
            this.id = id;
            this.title = title;
            this.done = done;
        }

        Automation toggled() { return new Automation(id, title, !done); }
    }

    private static final int[] ACCENTS = {
            0xFF2196F3, // Blue
            0xFF009688, // Teal
            0xFF7C4DFF, // Deep Purple
            0xFFFF7043  // Coral
    };

    private static final StyleSlot CARD_SLOT = StyleSlot.of("sh-card");
    private static final StyleSlot NAV_BTN_SLOT = StyleSlot.of("sh-nav-btn");
    /** Transparent, chrome-free style for layout wrappers (row/column/spacer)
     *  so LVGL's default theme card chrome (border/bg/padding) never leaks
     *  onto structural containers. */
    private static final StyleSlot PLAIN_SLOT = StyleSlot.of("sh-plain");
    private static final byte[] FADE_EXIT = Transition.of(PropId.OPA, 180, Transition.Curve.EASE_OUT);

    private static final AtomicInteger aboutMemoRenders = new AtomicInteger();
    private static final List<String> lifecycleLog = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 800);
        int vh = Integer.getInteger("lvjb.demo.height", 480);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "SmartHome — lvjb declarative UI");

        // --- Application State (single source of truth) ---
        State<Page> page = State.of(Page.OVERVIEW);
        State<Boolean> darkMode = State.of(false);
        State<Integer> accentIdx = State.of(0);
        State<Integer> targetTemp = State.of(22);
        State<Boolean> ecoMode = State.of(true);
        State<Integer> liveGridLoad = State.of(32); // high-frequency telemetry (isolated scope)

        List<Device> devices = Arrays.asList(
                new Device("lamp", "Living Lamp", 60, true, 80),
                new Device("fan", "Desk Fan", 45, true, 50),
                new Device("ac", "Studio AC", 900, false, 65),
                new Device("porch", "Porch Light", 30, true, 100));

        // Derived states: lazy, diamond-safe, equality-short-circuited
        State<Integer> activeDevices = State.derived(() -> {
            int n = 0;
            for (Device d : devices) if (d.on.get()) n++;
            return n;
        });
        State<Integer> totalWatts = State.derived(() -> {
            int w = 0;
            for (Device d : devices) w += d.currentWatts();
            return w;
        });

        AtomicInteger nextTaskId = new AtomicInteger(4);
        State<List<Automation>> tasks = State.of(Arrays.asList(
                new Automation(1, "Dim living lamp at 22:00", false),
                new Automation(2, "Turn off porch light at sunrise", true),
                new Automation(3, "Enable Eco mode when away", false)));

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        try (HostPump pump = new HostPump(store, dispatcher, () -> {
            boolean dark = darkMode.get();
            int accent = ACCENTS[accentIdx.get()];
            Theme mainTheme = dark ? Theme.DARK : Theme.LIGHT;

            // O(1) theme + shared style updates (idempotent by value)
            pumpTheme(store, accent, dark);

            Effects.disposableEffect(() -> {
                lifecycleLog.add("app-enter");
                return () -> lifecycleLog.add("app-exit");
            });

            return El.row(0).width(vw).height(vh)
                    .style(PLAIN_SLOT).scrollable(false).scrollbarMode(0).children(
                    // Always-dark sidebar via CompositionLocal (ThemeScope)
                    ThemeScope.provide(Theme.DARK, () ->
                            sidebar(page, activeDevices, accent, vh)),
                    // Main content area follows user Light/Dark toggle
                    ThemeScope.provide(mainTheme, () ->
                            mainPane(page, devices, activeDevices, totalWatts, liveGridLoad,
                                    targetTemp, ecoMode, tasks, nextTaskId,
                                    darkMode, accentIdx, accent, vw - 200, vh)));
        }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
            // Mount frame
            pump.tick();

            if (selftest) {
                runSelfTest(pump, page, darkMode, devices, activeDevices, totalWatts,
                        liveGridLoad, tasks, nextTaskId);
            }

            System.out.println("SMARTHOME RUNNING");
            int frame = 0;
            long t0 = System.currentTimeMillis();
            while (maxFrames <= 0 || frame < maxFrames) {
                frame++;
                long ms = System.currentTimeMillis() - t0;
                // Update high-frequency telemetry (isolated in El.scope -> 0 root renders)
                liveGridLoad.set(35 + (int) (25 * Math.sin(ms / 1200.0)));
                pump.tick();
                Thread.sleep(16);
            }
        }

        if (selftest && !lifecycleLog.contains("app-exit")) {
            throw new AssertionError("HostPump.close() must run app-exit cleanup");
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: SmartHomeApp (4 screens, ThemeScope, Remember, Effects, El.memo, Canvas gauge, HostPump)");
    }

    private static int mutedOf(Theme t) {
        return t == Theme.DARK ? 0xFF9AA3B2 : 0xFF6B7280;
    }

    private static void pumpTheme(StateStore store, int accent, boolean dark) {
        store.setTheme(accent, 0xFFE53935, dark, 14);
        store.setStyle(CARD_SLOT, Style.builder()
                .bgColor(dark ? 0xFF262A36 : 0xFFFFFFFF)
                .radius(10)
                .padAll(14)
                .borderWidth(1)
                .borderColor(dark ? 0xFF333742 : 0xFFE0E4EC)
                .build());
        store.setStyle(NAV_BTN_SLOT, Style.builder()
                .radius(8)
                .padAll(10)
                .build());
        store.setStyle(PLAIN_SLOT, Style.builder()
                .bgOpa(0)
                .borderWidth(0)
                .padAll(0)
                .radius(0)
                .build());
    }

    /** Transparent, content-sized flex row/column helpers (strip LVGL card chrome). */
    private static El vstack(int gap) {
        return El.column(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize()).scrollable(false).scrollbarMode(0);
    }

    private static El hstack(int gap) {
        return El.row(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize()).scrollable(false).scrollbarMode(0);
    }

    // --- Sidebar (always dark via ThemeScope) --------------------------------

    private static El sidebar(State<Page> page, State<Integer> activeDevices, int accent, int vh) {
        Theme t = ThemeScope.current();
        Page cur = page.get();
        return El.column(8).key("sidebar")
                .width(200).height(vh).padAll(16)
                .bgColor(t.bg).borderWidth(0).radius(0)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.label().key("brand").text("SmartHome")
                                .textColor(t.text)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                        El.label().key("active-pill")
                                .text(activeDevices.get() + " devices active")
                                .textColor(mutedOf(t)),
                        El.box().key("sep").width(168).height(1).bgColor(0xFF2E3440),
                        navItem("nav-overview", "Overview", cur == Page.OVERVIEW, accent, () -> page.set(Page.OVERVIEW)),
                        navItem("nav-climate", "Climate", cur == Page.CLIMATE, accent, () -> page.set(Page.CLIMATE)),
                        navItem("nav-tasks", "Automations", cur == Page.TASKS, accent, () -> page.set(Page.TASKS)),
                        navItem("nav-settings", "Settings", cur == Page.SETTINGS, accent, () -> page.set(Page.SETTINGS)),
                        El.spacer().key("nav-sp").style(PLAIN_SLOT).width(1).height(1),
                        El.label().key("ver").text("lvjb v2 • java.base").textColor(mutedOf(t)));
    }

    private static El navItem(String key, String title, boolean selected, int accent, El.Handler onClick) {
        Theme t = ThemeScope.current();
        // applyIf + LVJB_VT_UNSET cleanly removes the accent fill when deselected
        return El.button().key(key)
                .width(Layout.pct(100)).height(38)
                .style(NAV_BTN_SLOT)
                .bgColor(selected ? accent : 0xFF252A34)
                .onClicked(onClick)
                .children(El.label().text(title).textColor(t.text).align(LvAlign.LEFT_MID));
    }

    // --- Main Workspace Pane -------------------------------------------------

    private static El mainPane(State<Page> page, List<Device> devices,
                               State<Integer> activeDevices, State<Integer> totalWatts,
                               State<Integer> liveGridLoad, State<Integer> targetTemp,
                               State<Boolean> ecoMode, State<List<Automation>> tasks,
                               AtomicInteger nextTaskId, State<Boolean> darkMode,
                               State<Integer> accentIdx, int accent, int w, int h) {
        Theme t = ThemeScope.current();
        El content;
        switch (page.get()) {
            case CLIMATE:
                content = climateScreen(targetTemp, ecoMode, accent);
                break;
            case TASKS:
                content = tasksScreen(tasks, nextTaskId, accent);
                break;
            case SETTINGS:
                content = settingsScreen(darkMode, accentIdx, accent);
                break;
            case OVERVIEW:
            default:
                content = overviewScreen(devices, activeDevices, totalWatts, liveGridLoad, accent);
                break;
        }
        return El.column(12).key("workspace")
                .width(w).height(h).padAll(20)
                .bgColor(t.bg).borderWidth(0).radius(0)
                .children(content);
    }

    // --- Screen 1: Overview (KPIs + Live Canvas Gauge + Expandable Cards) ----

    private static El overviewScreen(List<Device> devices, State<Integer> activeDevices,
                                     State<Integer> totalWatts, State<Integer> liveGridLoad,
                                     int accent) {
        Theme t = ThemeScope.current();
        El kpiLabel = El.label().textColor(mutedOf(t)).freeze();
        El kpiVal = El.label().textColor(t.text)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0)).freeze();

        List<El> deviceCards = new ArrayList<>();
        for (Device d : devices) {
            deviceCards.add(deviceCard(d, accent));
        }

        return vstack(14).key("scr-overview").width(Layout.pct(100)).children(
                El.label().key("ov-title").text("Home Overview").textColor(t.text)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0)),
                // Top KPI row + isolated live Canvas gauge (flexGrow fills 100% evenly)
                hstack(12).key("ov-kpis").width(Layout.pct(100)).children(
                        El.column(4).key("kpi-active").style(CARD_SLOT).flexGrow(1).height(96)
                                .scrollable(false).scrollbarMode(0).children(
                                kpiLabel.text("Active Devices"),
                                kpiVal.text(activeDevices.get() + " / " + devices.size())),
                        El.column(4).key("kpi-watts").style(CARD_SLOT).flexGrow(1).height(96)
                                .scrollable(false).scrollbarMode(0).children(
                                kpiLabel.text("Power Draw"),
                                kpiVal.text(totalWatts.get() + " W")),
                        // Isolated scope: liveGridLoad ticks do NOT re-render the root!
                        El.scope("kpi-gauge", () -> liveGaugeCard(liveGridLoad, accent))),
                // Device list (each card owns its own Remember expand state)
                vstack(10).key("ov-devices").width(Layout.pct(100))
                        .children(deviceCards.toArray(new El[0])));
    }

    private static El liveGaugeCard(State<Integer> liveGridLoad, int accent) {
        Theme t = ThemeScope.current();
        int pct = liveGridLoad.get();
        return El.row(10).style(CARD_SLOT).width(210).height(96)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.canvas().width(64).height(64).draw((g, sz) -> {
                            float cx = sz.w / 2f, cy = sz.h / 2f, r = 24f;
                            g.drawArc(cx, cy, r, 135, 405, new Stroke(6, 0xFF404854));
                            float sweep = 270f * Math.max(0, Math.min(100, pct)) / 100f;
                            g.drawArc(cx, cy, r, 135, 135 + sweep, new Stroke(6, accent));
                            g.drawText(pct + "%", cx - 14, cy - 8, TextStyle.builtin(12, t.text));
                        }),
                        vstack(2).flexGrow(1).children(
                                El.label().text("Grid Load").textColor(mutedOf(t)),
                                El.label().text(pct + "% live").textColor(t.text)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0))));
    }

    private static El deviceCard(Device d, int accent) {
        // Each card is an isolated El.scope owning local expand state via Remember
        return El.scope("dev-" + d.id, () -> {
            Theme t = ThemeScope.current();
            State<Boolean> expanded = Remember.remember(() -> State.of(false));
            boolean isOn = d.on.get();
            return El.column(8).style(CARD_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .scrollable(false).scrollbarMode(0)
                    .applyIf(isOn, e -> e.prop(PropId.BORDER_COLOR, Color.of(accent)))
                    .children(
                            hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().key("nm-" + d.id).text(d.name).textColor(t.text).flexGrow(1),
                                    El.label().key("wt-" + d.id).text(d.currentWatts() + " W").textColor(mutedOf(t)),
                                    El.button().key("exp-" + d.id).height(28).padAll(6)
                                            .onClicked(() -> expanded.set(!expanded.get()))
                                            .children(El.label().text(expanded.get() ? "Hide" : "Tune")),
                                    El.switchBox(d.on).key("sw-" + d.id)),
                            El.when(expanded.get(), () ->
                                    hstack(12).width(Layout.pct(100))
                                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                            .children(
                                                    El.label().text("Level " + d.level.get() + "%").textColor(mutedOf(t)).width(84),
                                                    El.slider(d.level).flexGrow(1).minValue(0).maxValue(100))));
        });
    }

    // --- Screen 2: Climate (Arc binding + Effects + rememberValue) -----------

    private static El climateScreen(State<Integer> targetTemp, State<Boolean> ecoMode, int accent) {
        return El.scope("scr-climate", () -> {
            Theme t = ThemeScope.current();
            int temp = targetTemp.get();
            Effects.disposableEffect(() -> {
                lifecycleLog.add("climate-enter");
                return () -> lifecycleLog.add("climate-leave");
            });
            String comfort = Remember.rememberValue(temp, () ->
                    temp < 20 ? "Cool" : temp <= 24 ? "Comfort Zone" : "Warm");

            return vstack(14).width(Layout.pct(100)).children(
                    El.label().text("Climate Control").textColor(t.text)
                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0)),
                    El.row(24).style(CARD_SLOT)
                            .width(Layout.pct(100)).height(Layout.contentSize())
                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                            .scrollable(false).scrollbarMode(0).children(
                            El.arc(targetTemp).width(150).height(150)
                                    .minValue(16).maxValue(30),
                            vstack(10).flexGrow(1).children(
                                    El.label().text(temp + " C").textColor(accent)
                                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(28, 0, 0, 0)),
                                    El.label().text(comfort).textColor(mutedOf(t)),
                                    hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                            El.label().text("Eco Mode").textColor(t.text),
                                            El.switchBox(ecoMode)))));
        });
    }

    // --- Screen 3: Automations (Keyed List + Exit Transition + El.when) ------

    private static El tasksScreen(State<List<Automation>> tasks, AtomicInteger nextId, int accent) {
        Theme t = ThemeScope.current();
        List<Automation> list = tasks.get();
        List<El> rows = new ArrayList<>();
        for (Automation a : list) {
            rows.add(El.row(10).key("task-" + a.id).style(CARD_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .transition(FADE_EXIT)
                    .children(
                            El.checkbox().checked(a.done)
                                    .onChecked(() -> toggleTask(tasks, a.id))
                                    .onUnchecked(() -> toggleTask(tasks, a.id)),
                            El.label().text(a.title).textColor(a.done ? mutedOf(t) : t.text).flexGrow(1),
                            El.button().height(28).bgColor(0xFFE53935)
                                    .onClicked(() -> removeTask(tasks, a.id))
                                    .children(El.label().text("Remove").textColor(0xFFFFFFFF))));
        }

        return vstack(12).key("scr-tasks").width(Layout.pct(100)).children(
                hstack(10).key("tasks-hdr").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                        El.label().text("Automations").textColor(t.text).flexGrow(1)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0)),
                        El.button().bgColor(accent)
                                .onClicked(() -> addTask(tasks, nextId.getAndIncrement()))
                                .children(El.label().text("+ Add Rule").textColor(0xFFFFFFFF))),
                El.when(rows.isEmpty(), () ->
                        El.label().key("tasks-empty").text("No automations configured.").textColor(mutedOf(t))),
                El.when(!rows.isEmpty(), () ->
                        vstack(8).key("tasks-list").width(Layout.pct(100))
                                .children(rows.toArray(new El[0]))));
    }

    private static void addTask(State<List<Automation>> tasks, int id) {
        List<Automation> next = new ArrayList<>(tasks.peek());
        next.add(new Automation(id, "Custom rule #" + id, false));
        tasks.set(next);
    }

    private static void toggleTask(State<List<Automation>> tasks, int id) {
        List<Automation> next = new ArrayList<>();
        for (Automation a : tasks.peek()) next.add(a.id == id ? a.toggled() : a);
        tasks.set(next);
    }

    private static void removeTask(State<List<Automation>> tasks, int id) {
        List<Automation> next = new ArrayList<>();
        for (Automation a : tasks.peek()) if (a.id != id) next.add(a);
        tasks.set(next);
    }

    // --- Screen 4: Settings (Theme Toggle + Accent Swatches + El.memo) -------

    private static El settingsScreen(State<Boolean> darkMode, State<Integer> accentIdx, int accent) {
        Theme t = ThemeScope.current();
        El[] swatches = new El[ACCENTS.length];
        for (int i = 0; i < ACCENTS.length; i++) {
            final int idx = i;
            boolean picked = accentIdx.get() == i;
            swatches[i] = El.button().key("acc-" + i)
                    .width(36).height(36).radius(18)
                    .bgColor(ACCENTS[i])
                    .applyIf(picked, e -> e.borderWidth(3).prop(PropId.BORDER_COLOR, Color.of(t.text)))
                    .onClicked(() -> accentIdx.set(idx));
        }

        return vstack(14).key("scr-settings").width(Layout.pct(100)).children(
                El.label().key("set-title").text("Settings").textColor(t.text)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0)),
                El.column(12).key("set-card").style(CARD_SLOT)
                        .width(Layout.pct(100)).height(Layout.contentSize())
                        .scrollable(false).scrollbarMode(0).children(
                        hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.label().text("Dark Mode").textColor(t.text).flexGrow(1),
                                El.switchBox(darkMode)),
                        hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.label().text("Accent").textColor(t.text).flexGrow(1),
                                hstack(8).width(Layout.contentSize()).children(swatches))),
                // Skippable El.memo: only re-runs when ThemeScope changes
                El.scope("set-about", "v1", () -> {
                    aboutMemoRenders.incrementAndGet();
                    Theme cur = ThemeScope.current();
                    return El.column(4).style(CARD_SLOT)
                            .width(Layout.pct(100)).height(Layout.contentSize())
                            .scrollable(false).scrollbarMode(0).children(
                            El.label().text("About SmartHome").textColor(cur.text)
                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0)),
                            El.label().text("Declarative Java + LVGL 9.6.1 (zero AWT, java.base only)")
                                    .textColor(mutedOf(cur)));
                }));
    }

    // --- Opt-in CI selftest (DEMO_SELFTEST=1) --------------------------------

    private static void runSelfTest(HostPump pump, State<Page> page, State<Boolean> darkMode,
                                    List<Device> devices, State<Integer> activeDevices,
                                    State<Integer> totalWatts, State<Integer> liveGridLoad,
                                    State<List<Automation>> tasks, AtomicInteger nextTaskId) {
        // 1) Derived state initial values
        if (activeDevices.get() != 3 || totalWatts.get() != 100)
            throw new AssertionError("derived initial mismatch: " + activeDevices.get() + " / " + totalWatts.get());

        // 2) Telemetry tick stays isolated in kpi-gauge scope (0 root renders)
        int rootsBefore = pump.host().renderCount();
        int scopesBefore = pump.host().scopeRenderCount();
        liveGridLoad.set(77);
        pump.tick();
        if (pump.host().renderCount() != rootsBefore)
            throw new AssertionError("liveGridLoad must not dirty root render");
        if (pump.host().scopeRenderCount() <= scopesBefore)
            throw new AssertionError("kpi-gauge scope must re-render");

        // 3) Toggle device -> derived updates
        devices.get(2).on.set(true); // Studio AC (900W * 65% = 585W)
        pump.tick();
        if (activeDevices.get() != 4 || totalWatts.get() != 685)
            throw new AssertionError("derived after AC on: " + activeDevices.get() + " / " + totalWatts.get());

        // 4) Navigate to Climate -> DisposableEffect enter; navigate away -> leave
        page.set(Page.CLIMATE);
        pump.tick();
        if (!lifecycleLog.contains("climate-enter"))
            throw new AssertionError("climate-enter effect missing");

        page.set(Page.TASKS);
        pump.tick();
        if (!lifecycleLog.contains("climate-leave"))
            throw new AssertionError("climate-leave cleanup missing");

        // 5) Add task in keyed list
        addTask(tasks, nextTaskId.getAndIncrement());
        pump.tick();
        if (pump.host().node("task-4") == null)
            throw new AssertionError("new keyed task must mount");

        // 6) Navigate to Settings -> El.memo renders once; darkMode toggle re-runs it (ThemeScope changed)
        page.set(Page.SETTINGS);
        pump.tick();
        int aboutBefore = aboutMemoRenders.get();
        darkMode.set(true);
        pump.tick();
        if (aboutMemoRenders.get() != aboutBefore + 1)
            throw new AssertionError("El.memo must re-run when ThemeScope changes");
    }
}
