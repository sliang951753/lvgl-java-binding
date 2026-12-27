package io.lvjb.demo;

import io.lvjb.demo.win11settings.AccessibilityPage;
import io.lvjb.demo.win11settings.AccountsPage;
import io.lvjb.demo.win11settings.BluetoothPage;
import io.lvjb.demo.win11settings.FluentDialog;
import io.lvjb.demo.win11settings.FluentKeyboard;
import io.lvjb.demo.win11settings.FluentTheme;
import io.lvjb.demo.win11settings.HomePage;
import io.lvjb.demo.win11settings.NetworkPage;
import io.lvjb.demo.win11settings.PersonalizationPage;
import io.lvjb.demo.win11settings.PrivacyPage;
import io.lvjb.demo.win11settings.SettingsState;
import io.lvjb.demo.win11settings.SettingsState.BtDevice;
import io.lvjb.demo.win11settings.SettingsState.DialogModel;
import io.lvjb.demo.win11settings.SettingsState.NetworkSubPage;
import io.lvjb.demo.win11settings.SettingsState.Section;
import io.lvjb.demo.win11settings.SystemPage;
import io.lvjb.demo.win11settings.TimeLanguagePage;
import io.lvjb.demo.win11settings.UpdatePage;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.Effects;
import io.lvjb.ui.El;
import io.lvjb.ui.FocusGroupScope;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.TextStyle;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings clone built with the {@code io.lvjb.ui} declarative
 * framework (Fluent Design 2 light/dark Mica aesthetic).
 *
 * <p>Package layout ({@code io.lvjb.demo.win11settings}):
 * <ul>
 *   <li>{@link SettingsState} — pure state, derived counts, actions</li>
 *   <li>{@link FluentTheme} — Fluent 2 Light/Dark tokens, {@code StyleSlot}s, motion policies</li>
 *   <li>{@link HomePage} — PC banner (Canvas wallpaper), Bento grid, theme presets</li>
 *   <li>{@link SystemPage} — expandable Display/Sound cards + Storage Table & Bar</li>
 *   <li>{@link BluetoothPage} — master toggle, Add device, keyed list with fade-out exit</li>
 *   <li>{@link NetworkPage} — Canvas Wi-Fi icon, isolated live throughput scope, area-filled Chart</li>
 *   <li>{@link PersonalizationPage} — live Canvas Win11 desktop preview, Dark mode, Accent swatches</li>
 *   <li>{@link UpdatePage} — conditional Spinner, progress Bar, Effects lifecycle, history Table</li>
 * </ul>
 *
 * <p>Run interactively on Windows:
 * <pre>{@code
 * java -Djava.library.path=bin -cp "bin/lvjb.jar;build/demo-classes" io.lvjb.demo.Win11SettingsApp
 * }</pre>
 */
public final class Win11SettingsApp {

    private static final int NAV_W = 260;

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1000);
        int vh = Integer.getInteger("lvjb.demo.height", 640);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "Settings");

        SettingsState state = new SettingsState();
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        final io.lvjb.ui.Host[] hostRef = new io.lvjb.ui.Host[1];

        try (HostPump pump = new HostPump(store, dispatcher, () -> {
            boolean dark = state.darkMode.get();
            int accent = FluentTheme.accent(state);
            Theme theme = dark ? WIN11_DARK : WIN11_LIGHT;

            FluentTheme.apply(store, accent, dark);

            int liveW = hostRef[0] != null ? hostRef[0].viewportWidth().get() : 0;
            int liveH = hostRef[0] != null ? hostRef[0].viewportHeight().get() : 0;
            int curW = liveW > 0 ? liveW : vw;
            int curH = liveH > 0 ? liveH : vh;

            Effects.disposableEffect(() -> {
                state.lifecycleLog.add("w11-enter");
                return () -> state.lifecycleLog.add("w11-exit");
            });

            DialogModel dialog = state.activeDialog.get();
            boolean kbOpen = state.keyboardOpen.get() && dialog == null;

            return ThemeScope.provide(theme, () ->
                    El.stack().width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                            .bgColor(theme.bg).borderWidth(0).radius(0)
                            .scrollable(false).scrollbarMode(0)
                            .children(
                                    FocusGroupScope.provide(1, () ->
                                            El.column(0).key("w11-shell").width(Layout.pct(100)).height(Layout.pct(100))
                                                    .bgColor(theme.bg).borderWidth(0).radius(0).padAll(0)
                                                    .scrollable(false).scrollbarMode(0)
                                                    .children(
                                                            topBar(state, accent),
                                                            El.row(0).key("w11-body-split").style(PLAIN_SLOT)
                                                                    .width(Layout.pct(100)).flexGrow(1)
                                                                    .scrollable(false).scrollbarMode(0)
                                                                    .children(
                                                                            navRail(state, accent),
                                                                            contentPane(state, accent, curW - NAV_W)))),
                                    El.when(kbOpen, () -> FluentKeyboard.overlay(state, accent)),
                                    El.when(dialog != null, () ->
                                            FocusGroupScope.provide(2, () ->
                                                    modalOverlay(state, dialog, accent, curW, curH)))));
        }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
            hostRef[0] = pump.host();
            pump.tick(); // mount

            if (selftest) {
                runSelfTest(pump, state);
            }

            System.out.println("WIN11 SETTINGS RUNNING");
            int frame = 0;
            long t0 = System.currentTimeMillis();
            while (maxFrames <= 0 || frame < maxFrames) {
                frame++;
                state.tickNetwork(System.currentTimeMillis() - t0);
                pump.tick();
                Thread.sleep(16);
            }
        }

        if (selftest && !state.lifecycleLog.contains("w11-exit")) {
            throw new AssertionError("HostPump.close() must run w11-exit cleanup");
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: Win11SettingsApp (6 Fluent pages, page transitions, Chart+Tables+Canvas+ThemeScope)");
    }

    // --- Top Windows 11 Title + Centered Pill Search Bar ---------------------

    private static El topBar(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        boolean backEnabled = state.canGoBack();
        return El.row(12).key("w11-topbar")
                .width(Layout.pct(100)).height(48).padAll(8)
                .bgColor(t.bg).borderWidth(0).radius(0)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        // Back arrow button (active on sub-pages and non-Home sections)
                        El.button().key("w11-back").width(34).height(32).padAll(0).radius(6)
                                .bgColor(t.bg).borderWidth(0)
                                .onClicked(backEnabled ? state::goBack : () -> {})
                                .children(El.label().text(SYM_BACK)
                                        .textColor(backEnabled ? t.text : secondaryText(t))
                                        .align(LvAlign.CENTER)),
                        El.label().key("w11-app-title").text("Settings").textColor(t.text)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(14, 0, 0, 0)),
                        El.spacer().key("tb-sp1").style(PLAIN_SLOT).height(1).flexGrow(1),
                        // Centered Win11 24H2 pill-shaped "Find a setting" search bar
                        // Focusing or tapping pops up the Fluent Design 2 on-screen touch keyboard.
                        El.textArea().key("nav-search")
                                .width(380).height(34)
                                .bgColor(inputBg(t))
                                .textColor(t.text)
                                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(
                                        state.keyboardOpen.get() ? accent : dividerColor(t)))
                                .prop(PropId.ONE_LINE, 1)
                                .prop(PropId.PLACEHOLDER, "Find a setting")
                                .prop(PropId.TEXT, state.searchQuery.get())
                                .radius(17)
                                .onFocused(() -> state.keyboardOpen.set(true))
                                .onClicked(() -> state.keyboardOpen.set(true)),
                        El.spacer().key("tb-sp2").style(PLAIN_SLOT).height(1).flexGrow(1));
    }

    // --- Left Navigation Rail (Fluent 2 with colorful Win11 icons) -----------

    private static El navRail(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        Section cur = state.section.get();

        return El.column(6).key("w11-nav")
                .width(NAV_W).height(Layout.pct(100)).padAll(14)
                .bgColor(t.bg).borderWidth(0).radius(0)
                .scrollable(false).scrollbarMode(0)
                .children(
                        // User profile header
                        hstack(12).key("nav-profile").width(Layout.pct(100))
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        El.canvas().width(48).height(48).draw((g, sz) -> {
                                            float r = sz.w / 2f;
                                            g.fillCircle(r, r, r - 1, Brush.solid(accent));
                                            g.drawText("SL", r - 10, r - 8, TextStyle.builtin(14, onAccent(t)));
                                        }),
                                        vstack(2).flexGrow(1).children(
                                                El.label().text("S. Liang").textColor(t.text)
                                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(14, 0, 0, 0)),
                                                El.label().text("sliang@outlook.com").textColor(secondaryText(t))
                                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)))),

                        El.box().key("nav-gap").style(PLAIN_SLOT).width(1).height(8).prop(PropId.CLICKABLE, 0),

                        // Scrollable 10-section Windows 11 Settings navigation list
                        El.column(3).key("nav-list").style(PLAIN_SLOT)
                                .width(Layout.pct(100)).flexGrow(1)
                                .scrollable(true)
                                .children(
                                        navItem("nav-home", SYM_HOME, 0xFFE67E22, "Home", cur == Section.HOME, accent,
                                                () -> state.selectSection(Section.HOME)),
                                        navItem("nav-system", SYM_SYSTEM, 0xFF38BDF8, "System", cur == Section.SYSTEM, accent,
                                                () -> state.selectSection(Section.SYSTEM)),
                                        navItem("nav-bt", SYM_BT, 0xFF3B82F6, "Bluetooth & devices", cur == Section.BLUETOOTH, accent,
                                                () -> state.selectSection(Section.BLUETOOTH)),
                                        navItem("nav-net", SYM_WIFI, 0xFF0EA5E9, "Network & internet", cur == Section.NETWORK, accent,
                                                () -> {
                                                    state.section.set(Section.NETWORK);
                                                    state.networkSubPage.set(NetworkSubPage.ROOT);
                                                }),
                                        navItem("nav-pers", SYM_PERS, 0xFFF97316, "Personalization", cur == Section.PERSONALIZATION, accent,
                                                () -> state.selectSection(Section.PERSONALIZATION)),
                                        navItem("nav-acc", SYM_ACCOUNTS, 0xFF2DD4BF, "Accounts", cur == Section.ACCOUNTS, accent,
                                                () -> state.selectSection(Section.ACCOUNTS)),
                                        navItem("nav-time", SYM_TIME, 0xFF38BDF8, "Time & language", cur == Section.TIME_LANGUAGE, accent,
                                                () -> state.selectSection(Section.TIME_LANGUAGE)),
                                        navItem("nav-access", SYM_ACCESS, 0xFF0EA5E9, "Accessibility", cur == Section.ACCESSIBILITY, accent,
                                                () -> state.selectSection(Section.ACCESSIBILITY)),
                                        navItem("nav-priv", SYM_PRIVACY, 0xFF94A3B8, "Privacy & security", cur == Section.PRIVACY, accent,
                                                () -> state.selectSection(Section.PRIVACY)),
                                        navItem("nav-upd", SYM_UPDATE, 0xFF38BDF8, "Windows Update", cur == Section.UPDATE, accent,
                                                () -> state.selectSection(Section.UPDATE))),

                        El.label().key("nav-ver").text("Fluent UI • lvjb v2")
                                .textColor(secondaryText(t))
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
    }

    private static El navItem(String key, String icon, int iconColor, String title,
                              boolean selected, int accent, El.Handler onClick) {
        Theme t = ThemeScope.current();
        return El.row(10).key(key)
                .width(Layout.pct(100)).height(38).padAll(8).radius(6)
                .borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .focusable()
                .transition(ANIM_BG)
                .bgColor(selected ? navHoverBg(t) : t.bg)
                .onClicked(onClick)
                .children(
                        // 3px left vertical accent indicator pill (Win11 signature)
                        El.box().width(3).height(18).radius(2).borderWidth(0)
                                .prop(PropId.CLICKABLE, 0)
                                .bgColor(selected ? accent : (t.bg & 0x00FFFFFF)),
                        El.label().text(icon).textColor(iconColor).width(20),
                        El.label().text(title).textColor(t.text).flexGrow(1));
    }

    // --- Right Content Pane (Win11 drill-in page transitions) ----------------

    private static El contentPane(SettingsState state, int accent, int w) {
        Theme t = ThemeScope.current();
        Section cur = state.section.get();
        NetworkSubPage netSub = state.networkSubPage.get();
        El page;
        switch (cur) {
            case SYSTEM:          page = SystemPage.render(state, accent, w); break;
            case BLUETOOTH:       page = BluetoothPage.render(state, accent); break;
            case NETWORK:         page = NetworkPage.render(state, accent); break;
            case PERSONALIZATION: page = PersonalizationPage.render(state, accent); break;
            case ACCOUNTS:        page = AccountsPage.render(state, accent); break;
            case TIME_LANGUAGE:   page = TimeLanguagePage.render(state, accent); break;
            case ACCESSIBILITY:   page = AccessibilityPage.render(state, accent); break;
            case PRIVACY:         page = PrivacyPage.render(state, accent); break;
            case UPDATE:          page = UpdatePage.render(state, accent, w); break;
            case HOME:
            default:              page = HomePage.render(state, accent); break;
        }

        String routeKey = cur == Section.NETWORK && netSub != NetworkSubPage.ROOT
                ? cur.name() + "-" + netSub.name()
                : cur.name();

        // Sticky header (non-scrolling) with authentic Win11 clickable breadcrumb
        // for 2nd/3rd-level sub-pages (e.g. Network & internet > Wi-Fi > Hardware properties).
        El headerContent;
        if (cur == Section.NETWORK && netSub == NetworkSubPage.WIFI) {
            headerContent = El.row(10).style(PLAIN_SLOT).width(Layout.pct(100))
                    .height(Layout.contentSize()).crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .children(
                            breadcrumbLink("Network & internet",
                                    () -> state.networkSubPage.set(NetworkSubPage.ROOT), t),
                            El.label().text(">").textColor(secondaryText(t))
                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                            pageTitle("Wi-Fi", t));
        } else if (cur == Section.NETWORK && netSub == NetworkSubPage.WIFI_PROPERTIES) {
            headerContent = El.row(10).style(PLAIN_SLOT).width(Layout.pct(100))
                    .height(Layout.contentSize()).crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .children(
                            breadcrumbLink("Network & internet",
                                    () -> state.networkSubPage.set(NetworkSubPage.ROOT), t),
                            El.label().text(">").textColor(secondaryText(t))
                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                            breadcrumbLink("Wi-Fi",
                                    () -> state.networkSubPage.set(NetworkSubPage.WIFI), t),
                            El.label().text(">").textColor(secondaryText(t))
                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                            pageTitle("Hardware properties", t));
        } else {
            headerContent = pageTitle(cur.title, t);
        }

        El stickyHeader = El.column(0).key("w11-hdr-" + routeKey)
                .style(PAGE_HEADER_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0)
                .children(headerContent);

        El scrollBody = El.column(14).key("w11-body-" + routeKey)
                .style(PAGE_BODY_SLOT)
                .width(Layout.pct(100)).flexGrow(1)
                .scrollable(true)
                .children(page);

        El pageSlot = El.column(0).key("w11-page-" + routeKey)
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                .style(PLAIN_SLOT)
                .scrollable(false).scrollbarMode(0)
                .prop(PropId.ANIM_TIMELINE, ANIM_PAGE_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .transition(ANIM_PAGE_EXIT)
                .children(stickyHeader, scrollBody);

        return El.stack().key("w11-content")
                .flexGrow(1).height(Layout.pct(100)).padAll(0)
                .bgColor(t.bg).borderWidth(0).radius(0)
                .scrollable(false).scrollbarMode(0)
                .children(pageSlot);
    }

    private static El breadcrumbLink(String text, El.Handler onClick, Theme t) {
        return El.row(0).style(PLAIN_SLOT).width(Layout.contentSize()).height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(text).textColor(secondaryText(t))
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0)));
    }

    // --- Declarative Modal Popup Overlay (Compose AlertDialog / SwiftUI sheet) ---

    private static El modalOverlay(SettingsState state, DialogModel dialog,
                                   int accent, int vw, int vh) {
        Theme t = ThemeScope.current();
        switch (dialog.kind) {
            case RENAME_PC: {
                String current = state.pendingRename.get();
                String[] presets = { "WORKSTATION-11", "DEV-STUDIO", "SURFACE-PRO", "OFFICE-PC" };
                El[] chips = new El[presets.length];
                for (int i = 0; i < presets.length; i++) {
                    String candidate = presets[i];
                    boolean picked = candidate.equals(current);
                    chips[i] = El.row(0).key("ren-opt-" + i).flexGrow(1).height(32).padAll(8).radius(5)
                            .bgColor(picked ? accent : subtleFill(t))
                            .borderWidth(picked ? 0 : 1)
                            .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                            .prop(PropId.CLICKABLE, 1)
                            .mainAlign(LvFlexAlign.ALIGN_CENTER)
                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                            .scrollable(false).scrollbarMode(0)
                            .onClicked(() -> state.pendingRename.set(candidate))
                            .children(El.label().text(candidate)
                                    .textColor(picked ? onAccent(t) : t.text)
                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
                }
                El body = vstack(10).width(Layout.pct(100)).children(
                        El.label().text("Current name: " + state.pcName.get()
                                + "  ->  New name: " + current).textColor(accent),
                        El.label().text("Choose a device name (applies across Home & Bluetooth):")
                                .textColor(secondaryText(t))
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                        hstack(8).width(Layout.pct(100)).children(chips[0], chips[1]),
                        hstack(8).width(Layout.pct(100)).children(chips[2], chips[3]));
                return FluentDialog.overlay("w11-modal", "Rename your PC", body,
                        "Rename", accent, state::confirmRenamePc,
                        "Cancel", state::dismissDialog, vw, vh);
            }
            case CONFIRM_REMOVE_BT: {
                BtDevice dev = dialog.targetDevice;
                El body = vstack(8).width(Layout.pct(100)).children(
                        El.label().text("Are you sure you want to remove \"" + dev.name + "\"?")
                                .textColor(t.text),
                        El.label().text(dev.kind + " • Battery " + dev.battery
                                + "% — You can pair it again anytime from Add device.")
                                .textColor(secondaryText(t))
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
                return FluentDialog.overlay("w11-modal", "Remove device", body,
                        "Remove", 0xFFC42B1C, () -> {
                            state.removeBtDevice(dev.id);
                            state.dismissDialog();
                        },
                        "Cancel", state::dismissDialog, vw, vh);
            }
            case EDIT_DNS: {
                String current = state.pendingDns.get();
                String[] presets = {
                        "1.1.1.1, 8.8.8.8 (Automatic DHCP)",
                        "1.1.1.1, 1.0.0.1 (Cloudflare DNS)",
                        "8.8.8.8, 8.8.4.4 (Google DNS)",
                        "9.9.9.9, 149.112.112.112 (Quad9)"
                };
                El[] opts = new El[presets.length];
                for (int i = 0; i < presets.length; i++) {
                    String cand = presets[i];
                    boolean picked = cand.equals(current);
                    opts[i] = El.row(0).width(Layout.pct(100)).height(34)
                            .padAll(8).radius(5)
                            .bgColor(picked ? accent : subtleFill(t))
                            .borderWidth(picked ? 0 : 1)
                            .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                            .prop(PropId.CLICKABLE, 1)
                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                            .scrollable(false).scrollbarMode(0)
                            .onClicked(() -> state.pendingDns.set(cand))
                            .children(El.label().text(cand)
                                    .textColor(picked ? onAccent(t) : t.text)
                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
                }
                El body = vstack(8).width(Layout.pct(100)).children(
                        El.label().text("Choose IPv4 DNS server assignment:").textColor(secondaryText(t))
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                        opts[0], opts[1], opts[2], opts[3]);
                return FluentDialog.overlay("w11-modal", "Edit DNS settings", body,
                        "Save", accent, state::confirmDns,
                        "Cancel", state::dismissDialog, vw, vh);
            }
            case CONFIRM_RESTART:
            default: {
                El body = vstack(8).width(Layout.pct(100)).children(
                        El.label().text("Save your work before restarting.")
                                .textColor(t.text),
                        El.label().text("Windows will finish installing 2026-12 Cumulative Update (KB5048685).")
                                .textColor(secondaryText(t))
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
                return FluentDialog.overlay("w11-modal", "Restart your device?", body,
                        "Restart now", accent, () -> {
                            state.lastChecked.set("Restart scheduled • Pending reboot");
                            state.dismissDialog();
                        },
                        "Not now", state::dismissDialog, vw, vh);
            }
        }
    }

    // --- Opt-in CI selftest (DEMO_SELFTEST=1) --------------------------------

    private static void runSelfTest(HostPump pump, SettingsState state) {
        // 1) Home mounted (sticky header + scrollable body) + derived Bluetooth count
        if (pump.host().node("pg-home") == null)
            throw new AssertionError("Home page must mount");
        if (pump.host().node("w11-hdr-HOME") == null || pump.host().node("w11-body-HOME") == null)
            throw new AssertionError("Sticky page header and scroll body must mount");
        if (state.connectedBtCount.get() != 2)
            throw new AssertionError("expected 2 connected BT devices");

        // 1b) Modal dialog lifecycle: open Rename PC dialog -> pick name -> confirm -> dismisses
        state.openRenameDialog();
        pump.tick();
        if (pump.host().node("w11-modal") == null)
            throw new AssertionError("Rename PC modal dialog must mount");
        state.pendingRename.set("DEV-STUDIO");
        state.confirmRenamePc();
        pump.tick();
        if (!"DEV-STUDIO".equals(state.pcName.get()))
            throw new AssertionError("PC name must update on modal confirm");
        if (pump.host().node("w11-modal") != null)
            throw new AssertionError("Modal dialog must leave El tree on dismiss");

        // 1c) On-screen Fluent Touch Keyboard popup + typing + dismiss
        state.keyboardOpen.set(true);
        pump.tick();
        if (pump.host().node("w11-kb-dock") == null)
            throw new AssertionError("Fluent on-screen keyboard must mount when search is focused");
        state.appendSearchChar("w");
        state.appendSearchChar("i");
        pump.tick();
        if (!"wi".equals(state.searchQuery.get()))
            throw new AssertionError("On-screen keyboard must update searchQuery");
        state.clearSearch();
        state.keyboardOpen.set(false);
        pump.tick();

        // 2) Navigate to System -> Storage table mounts
        state.section.set(Section.SYSTEM);
        pump.tick();
        if (pump.host().node("sys-storage-tbl") == null)
            throw new AssertionError("System storage table must mount");

        // 3) Navigate to Bluetooth -> add device mounts keyed row
        state.section.set(Section.BLUETOOTH);
        pump.tick();
        state.addBtDevice();
        pump.tick();
        if (pump.host().node("bt-4") == null)
            throw new AssertionError("added BT device must mount");

        // 4) Navigate to Network -> Chart mounts + live throughput stays isolated in scope
        state.section.set(Section.NETWORK);
        pump.tick();
        if (pump.host().node("net-chart") == null)
            throw new AssertionError("Network chart must mount");
        int rootsBefore = pump.host().renderCount();
        state.liveDownMbps.set(188);
        pump.tick();
        if (pump.host().renderCount() != rootsBefore)
            throw new AssertionError("liveDownMbps must not dirty root render");

        // 4b) Drill into Network > Wi-Fi > Hardware properties + switch Wi-Fi + Edit DNS
        state.networkSubPage.set(NetworkSubPage.WIFI);
        pump.tick();
        if (pump.host().node("wifi-avail-card") == null)
            throw new AssertionError("Wi-Fi available networks card must mount");
        state.connectWifi("Corp-Guest");
        state.networkSubPage.set(NetworkSubPage.WIFI_PROPERTIES);
        pump.tick();
        if (pump.host().node("hw-props-card") == null)
            throw new AssertionError("Wi-Fi Hardware properties card must mount");
        state.openEditDnsDialog();
        pump.tick();
        state.pendingDns.set("1.1.1.1, 1.0.0.1 (Cloudflare DNS)");
        state.confirmDns();
        pump.tick();
        if (!state.dnsServers.get().contains("Cloudflare"))
            throw new AssertionError("DNS modal must update dnsServers");
        state.networkSubPage.set(NetworkSubPage.ROOT);

        // 5) Navigate to Personalization + Accounts + Time & language + Accessibility + Privacy
        state.selectSection(Section.PERSONALIZATION);
        pump.tick();
        state.darkMode.set(true);
        state.accentIdx.set(3);
        pump.tick();

        state.selectSection(Section.ACCOUNTS);
        pump.tick();
        if (pump.host().node("acc-hero") == null)
            throw new AssertionError("Accounts page must mount");

        state.selectSection(Section.TIME_LANGUAGE);
        pump.tick();
        if (pump.host().node("tl-clock-card") == null)
            throw new AssertionError("Time & language page must mount");

        state.selectSection(Section.ACCESSIBILITY);
        pump.tick();
        if (pump.host().node("acc-text-size") == null)
            throw new AssertionError("Accessibility page must mount");

        state.selectSection(Section.PRIVACY);
        pump.tick();
        if (pump.host().node("priv-defender") == null)
            throw new AssertionError("Privacy & security page must mount");

        // 6) Navigate to Windows Update -> Effects enter + history table + check toggle
        state.section.set(Section.UPDATE);
        pump.tick();
        if (!state.lifecycleLog.contains("update-enter"))
            throw new AssertionError("update-enter effect missing");
        if (pump.host().node("upd-history-tbl") == null)
            throw new AssertionError("Update history table must mount");
        state.triggerUpdateCheck();
        pump.tick();
        try { Thread.sleep(40); } catch (InterruptedException ignored) {}
        pump.tick();

        // 7) Navigate back Home -> Update page exit fade completes -> update-leave runs
        state.section.set(Section.HOME);
        pump.tick();
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (!state.lifecycleLog.contains("update-leave") && System.nanoTime() < deadline) {
            pump.tick();
        }
        if (!state.lifecycleLog.contains("update-leave"))
            throw new AssertionError("update-leave cleanup missing after exit fade");
    }
}
