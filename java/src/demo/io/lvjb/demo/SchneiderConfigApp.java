package io.lvjb.demo;

import io.lvjb.demo.schneider.ConfigIntent;
import io.lvjb.demo.schneider.ConfigIntent.*;
import io.lvjb.demo.schneider.ConfigOverlays;
import io.lvjb.demo.schneider.ConfigState;
import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
import io.lvjb.demo.schneider.ConfigState.ModalKind;
import io.lvjb.demo.schneider.ConfigState.Section;
import io.lvjb.demo.schneider.ConfigState.SubPage;
import io.lvjb.demo.schneider.ConfigStore;
import io.lvjb.demo.schneider.ConfigTheme;
import io.lvjb.demo.schneider.ConfigTheme.LayoutMetrics;
import io.lvjb.demo.schneider.OfflinePages;
import io.lvjb.demo.schneider.SystemDiagPages;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Modernized Fluent Design 2 + Vijeo Designer HMI Configuration Menu — flagship
 * reference implementation of strict MVI ({@link ConfigStore} + {@link ConfigState}
 * + {@link ConfigIntent}) per {@code docs/ui-architecture-guideline.md}.
 */
public final class SchneiderConfigApp {

    private static final SubPage[] OFFLINE_SUBS = {
            SubPage.NETWORK, SubPage.SETTING, SubPage.SELF_TEST, SubPage.IO,
            SubPage.WEB_GATE, SubPage.SECURE_CONNECT, SubPage.WIRELESS, SubPage.VPN
    };
    private static final SubPage[] SYSTEM_SUBS = {
            SubPage.DATE_TIME, SubPage.LANGUAGE, SubPage.VER_INFO, SubPage.MEMORY, SubPage.BRIGHTNESS
    };
    private static final SubPage[] DIAG_SUBS = {
            SubPage.VARIABLES, SubPage.STATISTICS
    };

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1280);
        int vh = Integer.getInteger("lvjb.demo.height", 720);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "EcoStruxure HMI Configuration");

        try {
            ConfigTheme.initFonts();

            ConfigStore configStore = new ConfigStore();
            StateStore renderStore = new StateStore();
            EventDispatcher dispatcher = new EventDispatcher();
            final Host[] hostRef = new Host[1];

            try (HostPump pump = new HostPump(renderStore, dispatcher, () -> {
                ConfigState s = configStore.state().get();
                Theme t = s.darkMode ? DARK : LIGHT;

                int liveW = hostRef[0] != null ? hostRef[0].viewportWidth().get() : 0;
                int liveH = hostRef[0] != null ? hostRef[0].viewportHeight().get() : 0;
                int curW = liveW > 0 ? liveW : vw;
                int curH = liveH > 0 ? liveH : vh;

                LayoutMetrics m = LayoutMetrics.of(curW, curH);
                ConfigTheme.apply(renderStore, s.darkMode, m);

                return ThemeScope.provide(t, () -> {
                    El sidebar = leftSidebar(s, configStore, m, t);
                    El commandBar = unifiedCommandBar(s, configStore, m, t);
                    El content = renderContent(s, configStore, m, t);

                    El scrollArea = El.column(0).key("se-scroll-" + s.navRevision)
                            .style(PLAIN_SLOT)
                            .width(Layout.pct(100)).flexGrow(1)
                            .padAll(m.contentPad)
                            .scrollable(true)
                            .prop(PropId.ANIM_TIMELINE, ANIM_PAGE_ENTER)
                            .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                            .children(content);

                    El rightPane = El.column(0).key("se-right")
                            .style(PLAIN_SLOT)
                            .flexGrow(1).height(Layout.pct(100))
                            .bgColor(canvasBg(t))
                            .scrollable(false).scrollbarMode(0)
                            .children(commandBar, hDivider(t).key("se-rdiv"), scrollArea);

                    El shell = El.row(0).key("se-shell")
                            .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                            .bgColor(canvasBg(t))
                            .scrollable(false).scrollbarMode(0)
                            .children(sidebar, vDivider(t).key("se-vdiv"), rightPane);

                    return El.stack()
                            .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                            .bgColor(canvasBg(t)).borderWidth(0).radius(0)
                            .scrollable(false).scrollbarMode(0)
                            .children(
                                    shell,
                                    El.when(s.modal != ModalKind.NONE,
                                            () -> ConfigOverlays.modalOverlay(s, configStore, m, t)),
                                    El.when(s.kbOpen,
                                            () -> ConfigOverlays.keyboardOverlay(s, configStore, m, t)));
                });
            }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
                hostRef[0] = pump.host();
                pump.tick();

                if (selftest) {
                    runSelfTest(pump, configStore);
                }

                System.out.println("SCHNEIDER CONFIG RUNNING (" + vw + "x" + vh + ", font=" + ConfigTheme.loadedFontSummary() + ")");
                int frame = 0;
                while (maxFrames <= 0 || frame < maxFrames) {
                    frame++;
                    pump.tick();
                    Thread.sleep(16);
                }
            }
        } finally {
            NativeBridge.stop();
        }
        System.out.println("EXAMPLE OK: SchneiderConfigApp (" + vw + "x" + vh + ", Strict MVI + Unified Command Bar + Embedded TTF/FA)");
    }

    private static El leftSidebar(ConfigState s, Consumer<ConfigIntent> dispatch,
                                  LayoutMetrics m, Theme t) {
        El runModeHeader = m.iconOnlyRail
                ? El.box().key("se-runmode-btn")
                        .width(Layout.pct(100)).height(m.headerH).padAll(0).radius(0).borderWidth(0)
                        .bgColor(brandBarBg(t)).prop(PropId.CLICKABLE, 1)
                        .scrollable(false).scrollbarMode(0)
                        .onClicked(() -> dispatch.accept(new OpenModal(ModalKind.RUN_MODE)))
                        .children(icon("\uF060", 15, 0xFFFFFFFF).align(LvAlign.CENTER))
                : El.box().key("se-runmode-btn")
                        .width(Layout.pct(100)).height(m.headerH).padAll(0).radius(0).borderWidth(0)
                        .bgColor(brandBarBg(t)).prop(PropId.CLICKABLE, 1)
                        .scrollable(false).scrollbarMode(0)
                        .onClicked(() -> dispatch.accept(new OpenModal(ModalKind.RUN_MODE)))
                        .children(
                                icon("\uF060", m.bodyPx, 0xFFFFFFFF).align(LvAlign.LEFT_MID).x(14),
                                boldText(m.sidebarW <= 160 ? "Run Mode" : "To Run Mode", m.brandPx, 0xFFFFFFFF)
                                        .align(LvAlign.LEFT_MID).x(36));

        List<El> navItems = new ArrayList<>();
        for (Section sec : Section.values()) {
            boolean secSelected = (sec == s.section);
            navItems.add(primaryNavItem("se-nav-" + sec.name(), sec.icon, sec.label,
                    secSelected, () -> dispatch.accept(new SelectSection(sec)), m, t));
            if (m.showSubNavTree && secSelected) {
                navItems.add(subNavItem("se-sub-ov-" + sec.name(), "Overview",
                        s.subPage == SubPage.NONE, () -> dispatch.accept(new SelectSection(sec)), m, t));
                for (SubPage sp : subPagesFor(sec)) {
                    navItems.add(subNavItem("se-sub-" + sp.name(), sp.label,
                            s.subPage == sp, () -> dispatch.accept(new OpenSubPage(sp)), m, t));
                }
            }
        }

        El navScroll = El.column(3).key("se-nav-scroll")
                .style(PLAIN_SLOT)
                .width(Layout.pct(100)).flexGrow(1)
                .padAll(m.iconOnlyRail ? 0 : 8)
                .scrollable(true)
                .children(navItems.toArray(new El[0]));

        El themeToggle = m.iconOnlyRail
                ? El.box().key("se-theme-bar")
                        .width(Layout.pct(100)).height(38).padAll(0).radius(0).borderWidth(0)
                        .bgColor(sidebarBg(t)).prop(PropId.CLICKABLE, 1)
                        .scrollable(false).scrollbarMode(0)
                        .onClicked(() -> dispatch.accept(new ToggleDarkMode()))
                        .children(icon(s.darkMode ? "\uF186" : "\uF185", 14, t.accent).align(LvAlign.CENTER))
                : El.row(m.sidebarW <= 160 ? 6 : 10).key("se-theme-bar")
                        .width(Layout.pct(100)).height(m.headerH - 2).padAll(0).radius(0).borderWidth(0)
                        .bgColor(sidebarBg(t))
                        .mainAlign(LvFlexAlign.ALIGN_CENTER)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .scrollable(false).scrollbarMode(0)
                        .children(
                                icon("\uF185", 13, s.darkMode ? mutedText(t) : t.accent),
                                toggleSwitch(s.darkMode, () -> dispatch.accept(new ToggleDarkMode()), m, t),
                                icon("\uF186", 13, s.darkMode ? t.accent : mutedText(t)));

        return El.column(0).key("se-sidebar")
                .width(m.sidebarW).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                .bgColor(sidebarBg(t))
                .scrollable(false).scrollbarMode(0)
                .children(runModeHeader, hDivider(t).key("se-nd0"), navScroll, hDivider(t).key("se-nd4"), themeToggle);
    }

    private static El unifiedCommandBar(ConfigState s, Consumer<ConfigIntent> dispatch,
                                        LayoutMetrics m, Theme t) {
        int crumbPx = m.iconOnlyRail ? 13 : (m.titlePx + 2);
        int chevPx = m.iconOnlyRail ? 10 : 12;

        List<El> crumbs = new ArrayList<>();
        if (s.subPage == SubPage.NONE) {
            crumbs.add(boldText(s.section.label, crumbPx, t.text));
        } else {
            String level3 = m.iconOnlyRail ? null : level3Label(s);
            crumbs.add(crumbLink(s.section.label, crumbPx, mutedText(t),
                    () -> dispatch.accept(new SelectSection(s.section))));
            crumbs.add(icon("\uF054", chevPx, mutedText(t)));
            if (level3 == null) {
                crumbs.add(boldText(s.subPage.label, crumbPx, t.text));
            } else {
                crumbs.add(crumbLink(s.subPage.label, crumbPx, mutedText(t),
                        () -> dispatch.accept(new OpenSubPage(s.subPage))));
                crumbs.add(icon("\uF054", chevPx, mutedText(t)));
                crumbs.add(boldText(level3, crumbPx, t.text));
            }
        }

        List<El> rightGroup = new ArrayList<>();
        if (m.showTopPills) {
            rightGroup.add(statusPill("\uF1EB " + s.networks.get(0).ip,
                    s.networks.get(0).enabled ? greenTint(t) : subtleBg(t),
                    s.networks.get(0).enabled ? t.accent : mutedText(t), m));
            rightGroup.add(statusPill(s.vpnEnabled ? "\uF132 VPN" : "VPN Off",
                    s.vpnEnabled ? infoTint(t) : subtleBg(t),
                    s.vpnEnabled ? infoBlue(t) : mutedText(t), m));
        }
        if (s.dirtyCount > 0) {
            rightGroup.add(statusPill(m.iconOnlyRail ? "*" : s.dirtyCount + " Unsaved", warnTint(t), warnCol(t), m));
        }
        if (!m.iconOnlyRail) {
            rightGroup.add(text(s.formattedTime(), m.subPx, mutedText(t)));
        }
        if (s.subPage != SubPage.NONE || s.dirtyCount > 0) {
            rightGroup.add(button(m.iconOnlyRail ? "\uF0C7" : "\uF0C7 Save",
                    m.iconOnlyRail ? 32 : 82, m.btnH, true, () -> dispatch.accept(new Save()), m, t));
        }

        El leftCrumbs = El.row(m.iconOnlyRail ? 6 : 10).style(PLAIN_SLOT)
                .width(Layout.contentSize()).height(Layout.contentSize())
                .align(LvAlign.LEFT_MID).x(m.contentPad)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(crumbs.toArray(new El[0]));

        El rightActions = El.row(8).style(PLAIN_SLOT)
                .width(Layout.contentSize()).height(Layout.contentSize())
                .align(LvAlign.RIGHT_MID).x(-m.contentPad)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(rightGroup.toArray(new El[0]));

        return El.box().key("se-cmdbar")
                .width(Layout.pct(100)).height(m.headerH)
                .padAll(0).radius(0).borderWidth(0)
                .bgColor(topBarBg(t))
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0)
                .children(leftCrumbs, rightActions);
    }

    private static El crumbLink(String label, int px, int color, El.Handler onClick) {
        return El.row(0).style(PLAIN_SLOT)
                .width(Layout.contentSize()).height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, px, color));
    }

    private static String level3Label(ConfigState s) {
        switch (s.subPage) {
            case NETWORK:   return s.activeNetwork().name;
            case SELF_TEST: return s.selfTestTarget;
            case IO:        return s.ioTab == 0 ? "Driver config" : "Equipment config";
            case WIRELESS:  return s.wirelessTab == 0 ? "Wifi" : "4G";
            default:        return null;
        }
    }

    private static SubPage[] subPagesFor(Section s) {
        switch (s) {
            case SYSTEM:      return SYSTEM_SUBS;
            case DIAGNOSTICS: return DIAG_SUBS;
            default:          return OFFLINE_SUBS;
        }
    }

    private static El primaryNavItem(String key, String glyph, String label, boolean selected,
                                     El.Handler onClick, LayoutMetrics m, Theme t) {
        int bg = selected ? (isDark(t) ? 0xFF202A24 : 0xFFE6F4EA) : sidebarBg(t);
        int fg = selected ? t.text : mutedText(t);

        if (m.iconOnlyRail) {
            return El.box().key(key)
                    .width(Layout.pct(100)).height(m.navItemH).padAll(0).radius(0).borderWidth(0)
                    .bgColor(bg).prop(PropId.CLICKABLE, 1)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(onClick)
                    .children(
                            icon(glyph, 15, selected ? t.accent : mutedText(t)).align(LvAlign.CENTER),
                            El.box().width(selected ? 3 : 0).height(22).padAll(0).radius(2).borderWidth(0)
                                    .bgColor(t.accent).align(LvAlign.LEFT_MID).prop(PropId.CLICKABLE, 0));
        }

        return El.box().key(key)
                .width(Layout.pct(100)).height(m.navItemH).padAll(0).radius(6).borderWidth(0)
                .bgColor(bg).prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().width(selected ? 3 : 0).height(18).padAll(0).radius(2).borderWidth(0)
                                .bgColor(t.accent).align(LvAlign.LEFT_MID).x(4).prop(PropId.CLICKABLE, 0),
                        icon(glyph, m.bodyPx, selected ? t.accent : mutedText(t)).align(LvAlign.LEFT_MID).x(14),
                        (selected ? boldText(label, m.bodyPx, fg) : text(label, m.bodyPx, fg))
                                .align(LvAlign.LEFT_MID).x(38));
    }

    private static El subNavItem(String key, String label, boolean selected,
                                 El.Handler onClick, LayoutMetrics m, Theme t) {
        int bg = selected ? subtleBg(t) : sidebarBg(t);
        int fg = selected ? t.accent : mutedText(t);
        return El.box().key(key)
                .width(Layout.pct(100)).height(m.subNavH).padAll(0).radius(6).borderWidth(0)
                .bgColor(bg).prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().width(selected ? 3 : 0).height(14).padAll(0).radius(2).borderWidth(0)
                                .bgColor(t.accent).align(LvAlign.LEFT_MID).x(18).prop(PropId.CLICKABLE, 0),
                        (selected ? boldText(label, m.subPx, fg) : text(label, m.subPx, fg))
                                .align(LvAlign.LEFT_MID).x(32));
    }

    private static El renderContent(ConfigState s, Consumer<ConfigIntent> dispatch,
                                    LayoutMetrics m, Theme t) {
        switch (s.section) {
            case SYSTEM:      return SystemDiagPages.renderSystem(s, dispatch, m, t);
            case DIAGNOSTICS: return SystemDiagPages.renderDiagnostics(s, dispatch, m, t);
            default:          return OfflinePages.render(s, dispatch, m, t);
        }
    }

    private static void runSelfTest(HostPump pump, ConfigStore store) {
        if (pump.host().node("se-cmdbar") == null || pump.host().node("se-sidebar") == null)
            throw new AssertionError("Unified command bar and sidebar must mount");

        store.dispatch(new OpenSubPage(SubPage.NETWORK));
        store.dispatch(new SelectNetTab(1));
        pump.tick();
        store.dispatch(new OpenKeyboard("IP Address", store.state().peek().activeNetwork().ip,
                KeyboardMode.NUMERIC, v -> new SetNetField(SetNetField.Field.IP, v)));
        store.dispatch(new KbClear());
        for (char c : "10.0.0.5".toCharArray()) store.dispatch(new KbAppend(String.valueOf(c)));
        pump.tick();
        if (pump.host().node("se-kb-dock") == null)
            throw new AssertionError("Numeric keypad must mount");
        store.dispatch(new KbCommit());
        pump.tick();
        if (!"10.0.0.5".equals(store.state().peek().networks.get(1).ip) || store.state().peek().dirtyCount <= 0)
            throw new AssertionError("Committed IP must update Network 2 and mark dirty");

        store.dispatch(new OpenSubPage(SubPage.WIRELESS));
        store.dispatch(new ToggleDarkMode());
        store.dispatch(new OpenModal(ModalKind.HIDDEN_WIFI));
        pump.tick();
        if (pump.host().node("se-modal") == null)
            throw new AssertionError("Hidden WiFi modal must mount");
        store.dispatch(new DismissModal());

        store.dispatch(new SelectSection(Section.SYSTEM));
        pump.tick();
        store.dispatch(new OpenSubPage(SubPage.MEMORY));
        pump.tick();
        store.dispatch(new SelectSection(Section.DIAGNOSTICS));
        pump.tick();
        store.dispatch(new OpenSubPage(SubPage.STATISTICS));
        pump.tick();

        store.dispatch(new Save());
        pump.tick();
        if (store.state().peek().dirtyCount != 0 || pump.host().node("se-modal") == null)
            throw new AssertionError("Save must clear dirty counter and show Success modal");
        store.dispatch(new DismissModal());
        pump.tick();
    }
}
