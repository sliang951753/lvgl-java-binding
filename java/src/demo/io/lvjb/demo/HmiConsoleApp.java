package io.lvjb.demo;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.FocusGroupScope;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Navigator;
import io.lvjb.ui.State;

/**
 * Industrial HMI console — the Plan v2 "实测样板" combining all three new
 * declarative features in one realistic keypad-driven app:
 *
 * <ul>
 *   <li>{@link Navigator} — a device-list → device-detail route stack
 *       (keepAlive list preserves its scroll window across the round trip).</li>
 *   <li>{@link El#lazyColumn} — 500 fixed-height device rows; only the visible
 *       window + overscan mount (asserted via Host.dumpTree()).</li>
 *   <li>{@link FocusGroupScope} — group 1 for the console, a Configure modal in
 *       its own group 2 that isolates keypad input while open and restores the
 *       console on dismiss; FOCUSED feedback drives a status readout.</li>
 * </ul>
 *
 * <p>Run interactively (SDL keypad/encoder): {@code io.lvjb.demo.HmiConsoleApp}.
 * Opt-in CI contract: {@code DEMO_SELFTEST=1}.
 */
public final class HmiConsoleApp {

    private static final int DEV_COUNT = 500, ROW_H = 44, OVER = 2;
    private static final int VW = 480, VH = 320;

    private static final State<Boolean> configureModal = State.of(false);
    private static final State<String> focusStatus = State.of("none");

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);

        NativeBridge.loadLibrary();
        NativeBridge.start(VW, VH, "HMI Console");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        Navigator nav = new Navigator(
                Navigator.route("devices", HmiConsoleApp::devicesPage, true));

        try (HostPump pump = new HostPump(store, dispatcher, nav::render,
                HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
            pump.tick(); // mount

            if (selftest) runSelfTest(pump, nav);

            System.out.println("HMI CONSOLE RUNNING");
            int frame = 0;
            while (maxFrames <= 0 || frame < maxFrames) {
                frame++;
                pump.tick();
                Thread.sleep(16);
            }
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: HmiConsoleApp (Navigator stack + LazyColumn "
                + "500 rows + FocusGroupScope modal isolation)");
    }

    // --- Devices page: group 1 + virtualized list ---------------------------

    private static El devicesPage() {
        Navigator nav = Navigator.current();   // captured during render
        return FocusGroupScope.provide(1, () ->
                El.column(0).key("hmi-devices").width(VW).height(VH)
                        .bgColor(0xFF101418).padAll(0).scrollable(false)
                        .children(
                                El.column(0).key("hmi-title-bar").width(VW).height(40).padAll(10)
                                        .bgColor(0xFF1C2230).scrollable(false)
                                        .children(El.label().key("hmi-title")
                                                .text("DEVICE CONSOLE  •  " + DEV_COUNT + " nodes")
                                                .textColor(0xFF7FD4FF)),
                                El.box().key("hmi-list-box").width(VW).height(VH - 40)
                                        .bgColor(0xFF101418).scrollable(false)
                                        .children(El.lazyColumn(DEV_COUNT, ROW_H, OVER,
                                                i -> i, i -> deviceRow(nav, i)))));
    }

    private static El deviceRow(Navigator nav, int i) {
        return El.button().key("dev-" + i).width(Layout.pct(100)).height(ROW_H)
                .padAll(8).borderWidth(0).radius(0).scrollOnFocus(false)
                .bgColor((i % 2 == 0) ? 0xFF181E28 : 0xFF141922)
                .focusable()
                .onClicked(() -> nav.push(Navigator.route("detail",
                        () -> detailPage(i))))
                .children(El.label().text("Node " + i + "  •  online")
                        .textColor(0xFFD8E0EA));
    }

    // --- Detail page: Configure modal in its own focus group ----------------

    private static El detailPage(int i) {
        Navigator nav = Navigator.current();
        return El.stack().key("hmi-detail").width(VW).height(VH)
                .bgColor(0xFF101418).scrollable(false).padAll(0).borderWidth(0)
                .children(
                        El.column(0).key("hmi-detail-body").width(VW).height(VH)
                                .padAll(16).scrollable(false).bgColor(0x00000000)
                                .borderWidth(0).children(
                                El.label().key("hmi-detail-title").text("Node " + i + " - detail")
                                        .textColor(0xFF7FD4FF),
                                El.label().key("hmi-detail-info")
                                        .text("Firmware 2.4.1  •  RSSI -52 dBm  •  uptime 14d")
                                        .textColor(0xFF9AA4B2),
                                El.label().key("hmi-focus-status")
                                        .text("focus: " + focusStatus.get()).textColor(0xFF6FE08A),
                                El.row(10).key("hmi-detail-actions").width(Layout.pct(100))
                                        .scrollable(false).bgColor(0x00000000).padAll(0)
                                        .borderWidth(0).radius(0).children(
                                        El.button().key("hmi-configure").height(36).padAll(10)
                                                .bgColor(0xFF2D6CDF).radius(0).borderWidth(0).scrollOnFocus(false).focusable()
                                                .onClicked(() -> configureModal.set(true))
                                                .children(El.label().text("Configure").textColor(0xFFFFFFFF)),
                                        El.button().key("hmi-back").height(36).padAll(10)
                                                .bgColor(0xFF2A3140).radius(0).borderWidth(0).scrollOnFocus(false).focusable()
                                                .onClicked(nav::pop)
                                                .children(El.label().text("Back").textColor(0xFFD8E0EA)))),
                        El.when(configureModal.get(), () ->
                                El.scope("hmi-modal-slot", () ->
                                        FocusGroupScope.provide(2, () -> configureModal(i)))));
    }

    private static El configureModal(int i) {
        return El.stack().key("hmi-modal").width(VW).height(VH).scrollable(false).borderWidth(0).padAll(0)
                .children(
                        El.box().key("hmi-modal-scrim").width(VW).height(VH)
                                .bgColor(0x99000000).scrollable(false).padAll(0).borderWidth(0)
                                .onClicked(() -> configureModal.set(false)),
                        El.column(12).key("hmi-modal-card").width(300).height(180)
                                .align(io.lvjb.generated.LvAlign.CENTER)
                                .bgColor(0xFF1C2230).radius(8).padAll(16).scrollable(false).borderWidth(0)
                                .children(
                                        El.label().key("hmi-modal-title")
                                                .text("Configure Node " + i).textColor(0xFF7FD4FF),
                                        El.button().key("hmi-modal-apply").width(200).height(36)
                                                .bgColor(0xFF2D6CDF).radius(0).borderWidth(0).padAll(0)
                                                .scrollOnFocus(false).focusable().autoFocus(1)
                                                .on(EventMask.FOCUSED, () -> focusStatus.set("modal-apply"))
                                                .onClicked(() -> configureModal.set(false))
                                                .children(El.label().text("Apply").textColor(0xFFFFFFFF)),
                                        El.button().key("hmi-modal-cancel").width(200).height(36)
                                                .bgColor(0xFF2A3140).radius(0).borderWidth(0).padAll(0)
                                                .scrollOnFocus(false).focusable()
                                                .onClicked(() -> configureModal.set(false))
                                                .children(El.label().text("Cancel").textColor(0xFFD8E0EA))));
    }

    // --- Opt-in CI selftest (DEMO_SELFTEST=1) -------------------------------

    private static void runSelfTest(HostPump pump, Navigator nav) {
        // let layout resolve + SIZE_CHANGED fire so the lazy window mounts
        for (int i = 0; i < 20; i++) {
            pump.tick();
            try { Thread.sleep(3); } catch (InterruptedException ignored) {}
        }
        // 1) devices list virtualized: bounded mounted rows, not 500
        if (pump.host().node("hmi-devices") == null)
            throw new AssertionError("devices page must mount");
        int rows = countRows(pump.host().dumpTree());
        if (rows <= 0 || rows >= 100)
            throw new AssertionError("LazyColumn must virtualize 500 rows, mounted=" + rows);
        if (FocusGroupScope.activeGroup() != 1)
            throw new AssertionError("console group 1 must be active");

        // 2) Navigator push -> detail mounts (keepAlive devices stays)
        nav.push(Navigator.route("detail", () -> detailPage(0)));
        pump.tick();
        if (pump.host().node("hmi-detail") == null)
            throw new AssertionError("detail route must mount");
        if (pump.host().node("hmi-devices") == null)
            throw new AssertionError("keepAlive devices must stay mounted");
        if (nav.size() != 2 || !nav.canPop())
            throw new AssertionError("push must deepen the stack");

        // 3) Configure modal: group 2 takes over input, apply auto-focused
        configureModal.set(true);
        pump.tick();
        for (int i = 0; i < 5; i++) pump.tick();   // dispatch FOCUSED feedback
        if (pump.host().node("hmi-modal") == null)
            throw new AssertionError("configure modal must mount");
        if (FocusGroupScope.activeGroup() != 2)
            throw new AssertionError("modal group 2 must own input");
        if (pump.host().node("hmi-modal-apply").getInt(PropId.FOCUS_GROUP, -1) != 2)
            throw new AssertionError("modal apply must join group 2");
        if (!"modal-apply".equals(focusStatus.get()))
            throw new AssertionError("autoFocus must emit FOCUSED feedback");

        // 4) dismiss modal: console group 1 reclaims input
        configureModal.set(false);
        pump.tick();
        if (pump.host().node("hmi-modal") != null)
            throw new AssertionError("modal must unmount on dismiss");
        if (FocusGroupScope.activeGroup() != 1)
            throw new AssertionError("console must reclaim input after modal");

        // 5) Navigator pop -> back to the keepAlive devices list
        nav.pop();
        pump.tick();
        if (pump.host().node("hmi-detail") != null)
            throw new AssertionError("pop must unmount detail");
        if (pump.host().node("hmi-devices") == null)
            throw new AssertionError("devices must remain after pop");
        if (nav.size() != 1 || nav.canPop())
            throw new AssertionError("pop must restore the root");
        // regression: the keepAlive list must RE-RENDER its rows after pop, not
        // just keep the page node mounted (a fresh controller per render left
        // the window empty -> blank list).
        for (int i = 0; i < 10; i++) pump.tick();
        int rowsAfterPop = countRows(pump.host().dumpTree());
        if (rowsAfterPop <= 0 || rowsAfterPop >= 100)
            throw new AssertionError("keepAlive devices must re-render rows after pop, mounted=" + rowsAfterPop);
    }

    private static int countRows(String dump) {
        int n = 0, i = 0;
        while ((i = dump.indexOf("key=lazy-item-", i)) >= 0) { n++; i += 14; }
        return n;
    }
}
