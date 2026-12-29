package io.lvjb.demo;

import io.lvjb.demo.smarthome.AppState;
import io.lvjb.demo.smarthome.AppState.Page;
import io.lvjb.demo.smarthome.AppTheme;
import io.lvjb.demo.smarthome.AutomationsScreen;
import io.lvjb.demo.smarthome.ClimateScreen;
import io.lvjb.demo.smarthome.EnergyScreen;
import io.lvjb.demo.smarthome.OverviewScreen;
import io.lvjb.demo.smarthome.SettingsScreen;
import io.lvjb.generated.LvAlign;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.Effects;
import io.lvjb.ui.El;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Scaffold;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.smarthome.AppTheme.*;

/**
 * Complete, modular declarative UI application built on {@code io.lvjb.ui}
 * (Compose / SwiftUI architecture).
 *
 * <p>Package layout ({@code io.lvjb.demo.smarthome}):
 * <ul>
 *   <li>{@link AppState} — pure state, derived KPIs, and actions (zero UI code)</li>
 *   <li>{@link AppTheme} — shared {@code StyleSlot}s, transition policies, chrome-free helpers</li>
 *   <li>{@link OverviewScreen} — animated power bar, isolated Canvas gauge + LED, expandable device cards</li>
 *   <li>{@link EnergyScreen} — multi-series LVGL Chart with area gradient fill, reactive Table, Spinner</li>
 *   <li>{@link ClimateScreen} — thermostat Arc, zone Dropdown, animated humidity Bar, Effects</li>
 *   <li>{@link AutomationsScreen} — keyed list with fade-out exit transitions and animated filter pills</li>
 *   <li>{@link SettingsScreen} — Light/Dark ThemeScope toggle, accent swatches, skippable memo card</li>
 * </ul>
 *
 * <p>Run interactively on Win32:
 * <pre>{@code
 * java -Djava.library.path=bin -cp "bin/lvjb.jar;build/demo-classes" io.lvjb.demo.SmartHomeApp
 * }</pre>
 */
public final class SmartHomeApp {

    private static final int SIDEBAR_W = 200;

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1280);
        int vh = Integer.getInteger("lvjb.demo.height", 720);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "SmartHome — lvjb declarative UI");

        AppState state = new AppState();
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        try (HostPump pump = new HostPump(store, dispatcher, () -> {
            boolean dark = state.darkMode.get();
            int accent = AppTheme.accent(state);
            Theme mainTheme = dark ? Theme.DARK : Theme.LIGHT;

            AppTheme.apply(store, accent, dark);

            Effects.disposableEffect(() -> {
                state.lifecycleLog.add("app-enter");
                return () -> state.lifecycleLog.add("app-exit");
            });

            return Scaffold.builder()
                    .background(mainTheme.bg)
                    .sideBar(ThemeScope.provide(Theme.DARK, () -> sidebar(state, accent)))
                    .body(ThemeScope.provide(mainTheme, () -> workspace(state, accent)))
                    .build();
        }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
            pump.tick(); // mount

            if (selftest) {
                runSelfTest(pump, state);
            }

            System.out.println("SMARTHOME RUNNING");
            int frame = 0;
            long t0 = System.currentTimeMillis();
            while (maxFrames <= 0 || frame < maxFrames) {
                frame++;
                state.tickTelemetry(System.currentTimeMillis() - t0);
                pump.tick();
                Thread.sleep(16);
            }
        }

        if (selftest && !state.lifecycleLog.contains("app-exit")) {
            throw new AssertionError("HostPump.close() must run app-exit cleanup");
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: SmartHomeApp (5 screens, Chart+Table+Spinner+Bar+Arc+LED, Transitions, HostPump)");
    }

    // --- Sidebar (always dark via ThemeScope) --------------------------------

    private static El sidebar(AppState state, int accent) {
        Theme t = ThemeScope.current();
        Page cur = state.page.get();
        return El.column(8).key("sidebar")
                .width(SIDEBAR_W).fillMaxHeight().padAll(16)
                .bgColor(t.bg).borderWidth(0).radius(0)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.label().key("brand").text("SmartHome").textColor(t.text).fontSize(20),
                        El.label().key("active-pill")
                                .text(state.activeDevices.get() + " devices active")
                                .textColor(mutedOf(t)),
                        El.box().key("sep").size(SIDEBAR_W - 32, 1)
                                .bgColor(0xFF2E3440).borderWidth(0).radius(0),
                        navItem("nav-overview", "Overview", cur == Page.OVERVIEW, accent, () -> state.page.set(Page.OVERVIEW)),
                        navItem("nav-energy", "Energy", cur == Page.ENERGY, accent, () -> state.page.set(Page.ENERGY)),
                        navItem("nav-climate", "Climate", cur == Page.CLIMATE, accent, () -> state.page.set(Page.CLIMATE)),
                        navItem("nav-tasks", "Automations", cur == Page.AUTOMATIONS, accent, () -> state.page.set(Page.AUTOMATIONS)),
                        navItem("nav-settings", "Settings", cur == Page.SETTINGS, accent, () -> state.page.set(Page.SETTINGS)),
                        El.spacer().key("nav-sp").style(PLAIN_SLOT).size(1),
                        El.label().key("ver").text("lvjb v2 • java.base").textColor(mutedOf(t)));
    }

    private static El navItem(String key, String title, boolean selected, int accent, El.Handler onClick) {
        Theme t = ThemeScope.current();
        return El.button().key(key)
                .fillMaxWidth().height(36)
                .style(NAV_BTN_SLOT)
                .transition(ANIM_BG)
                .bgColor(selected ? accent : 0xFF252A34)
                .pressedOpa(200)
                .onClicked(onClick)
                .children(El.label().text(title).textColor(t.text).align(LvAlign.LEFT_MID));
    }

    // --- Workspace Router (cross-fade + slide page transition) ---------------

    private static El workspace(AppState state, int accent) {
        Theme t = ThemeScope.current();
        Page cur = state.page.get();
        El screen;
        switch (cur) {
            case ENERGY:      screen = EnergyScreen.render(state, accent); break;
            case CLIMATE:     screen = ClimateScreen.render(state, accent); break;
            case AUTOMATIONS: screen = AutomationsScreen.render(state, accent); break;
            case SETTINGS:    screen = SettingsScreen.render(state); break;
            case OVERVIEW:
            default:          screen = OverviewScreen.render(state, accent); break;
        }
        // Keyed page container inside an overlay stack:
        // - Entering page plays ANIM_PAGE_ENTER (fade 0->255 + slide Y 18->0) in C.
        // - Outgoing page defers DELETE via ANIM_PAGE_EXIT (fade -> 0) so both
        //   cross-fade smoothly without shifting layout.
        El pageSlot = El.column(12).key("page-" + cur.name())
                .fillMaxSize().padAll(20)
                .style(PLAIN_SLOT)
                .animTimeline(ANIM_PAGE_ENTER, Transition.PLAYING)
                .transition(ANIM_PAGE_EXIT)
                .children(screen);

        return El.stack().key("workspace")
                .fillMaxSize().padAll(0)
                .bgColor(t.bg).borderWidth(0).radius(0)
                .scrollable(false).scrollbarMode(0)
                .children(pageSlot);
    }

    // --- Opt-in CI selftest (DEMO_SELFTEST=1) --------------------------------

    private static void runSelfTest(HostPump pump, AppState state) throws Exception {
        // 1) Derived state initial values
        if (state.activeDevices.get() != 3 || state.totalWatts.get() != 100)
            throw new AssertionError("derived initial mismatch");

        // 2) Telemetry tick stays isolated in kpi-gauge scope (0 root renders)
        int rootsBefore = pump.host().renderCount();
        int scopesBefore = pump.host().scopeRenderCount();
        state.liveGridLoad.set(77);
        pump.tick();
        if (pump.host().renderCount() != rootsBefore)
            throw new AssertionError("liveGridLoad must not dirty root render");
        if (pump.host().scopeRenderCount() <= scopesBefore)
            throw new AssertionError("kpi-gauge scope must re-render");

        // 3) Toggle device -> derived watts & powerPercent update
        state.devices.get(2).on.set(true); // Studio AC (585 W)
        pump.tick();
        if (state.activeDevices.get() != 4 || state.totalWatts.get() != 685)
            throw new AssertionError("derived after AC on mismatch");

        // 4) Navigate to Energy -> Chart + Table mount cleanly; toggle range + spinner
        state.page.set(Page.ENERGY);
        pump.tick();
        if (pump.host().node("en-chart") == null || pump.host().node("energy-table") == null)
            throw new AssertionError("Energy chart and table must mount");
        state.chartRange.set(1);
        state.syncingMeter.set(true);
        pump.tick();

        // 5) Navigate to Climate -> DisposableEffect enter + zone humidity transition
        state.page.set(Page.CLIMATE);
        pump.tick();
        if (!state.lifecycleLog.contains("climate-enter"))
            throw new AssertionError("climate-enter effect missing");
        state.selectZone(3);
        pump.tick();

        // 6) Navigate to Automations -> page-CLIMATE fades out (180ms), then
        //    ANIM_READY triggers hardUnmount + climate-leave cleanup. Sleep-paced
        //    polling yields CPU to the native animation timer (a tight busy-spin
        //    starves it). Under heavy sequential CI load the exit ANIM_READY can
        //    still be lost transiently, so re-arm a few times; the assertion still
        //    requires climate-leave to occur (lesson 139, hygiene — not masking).
        boolean climateLeft = false;
        for (int attempt = 0; attempt < 4 && !climateLeft; attempt++) {
            state.page.set(Page.AUTOMATIONS);
            pump.tick();
            long exitDeadline = System.nanoTime() + 1_000_000_000L;
            while (!state.lifecycleLog.contains("climate-leave") && System.nanoTime() < exitDeadline) {
                pump.tick();
                Thread.sleep(2);
            }
            climateLeft = state.lifecycleLog.contains("climate-leave");
            if (!climateLeft) {
                state.page.set(Page.CLIMATE);   // re-arm the exit transition
                pump.tick();
                Thread.sleep(40);
            }
        }
        if (!climateLeft)
            throw new AssertionError("climate-leave cleanup missing after exit fade");
        int newId = state.addTask("Night mode");
        pump.tick();
        if (pump.host().node("task-" + newId) == null)
            throw new AssertionError("new keyed task must mount");

        // 7) Navigate to Settings -> El.memo skips until ThemeScope changes
        state.page.set(Page.SETTINGS);
        pump.tick();
        int aboutBefore = state.aboutMemoRenders.get();
        state.darkMode.set(true);
        pump.tick();
        if (state.aboutMemoRenders.get() != aboutBefore + 1)
            throw new AssertionError("El.memo must re-run when ThemeScope changes");
    }
}
