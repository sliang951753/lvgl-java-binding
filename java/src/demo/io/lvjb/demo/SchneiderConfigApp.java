package io.lvjb.demo;

import io.lvjb.demo.schneider.ConfigOverlays;
import io.lvjb.demo.schneider.ConfigState;
import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
import io.lvjb.demo.schneider.ConfigState.ModalKind;
import io.lvjb.demo.schneider.ConfigState.Section;
import io.lvjb.demo.schneider.ConfigState.SubPage;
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

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Modernized Fluent Design 2 + Vijeo Designer HMI Configuration Menu.
 *
 * <p>Landscape-optimized split-pane architecture: eliminates stacked double title bars
 * by embedding the EcoStruxure brand header inside the left navigation rail and merging
 * breadcrumbs, live status pills, clock, Save, and Run Mode into a single compact
 * command header (34px on 480x272 up to 52px on 1920x1080).
 *
 * <p>Uses JAR-embedded TTF fonts ({@code Lato-Regular.ttf}, {@code Ubuntu-Medium.ttf})
 * with automatic FreeType fallback to {@code fa-solid-900.ttf} (Font Awesome 6) for
 * all special icons and {@code NotoSansSC-subset.ttf} for CJK glyphs.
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
        int vh = Integer.getInteger("lvjb.demo.height", 800);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "EcoStruxure HMI Configuration");

        try {
            ConfigTheme.initFonts();

            ConfigState state = new ConfigState();
            StateStore store = new StateStore();
            EventDispatcher dispatcher = new EventDispatcher();
            final Host[] hostRef = new Host[1];

            try (HostPump pump = new HostPump(store, dispatcher, () -> {
                boolean dark = state.darkMode.get();
                Theme t = dark ? DARK : LIGHT;

                int liveW = hostRef[0] != null ? hostRef[0].viewportWidth().get() : 0;
                int liveH = hostRef[0] != null ? hostRef[0].viewportHeight().get() : 0;
                int curW = liveW > 0 ? liveW : vw;
                int curH = liveH > 0 ? liveH : vh;

                LayoutMetrics m = LayoutMetrics.of(curW, curH);
                ConfigTheme.apply(store, dark, m);

                Section sec = state.section.get();
                SubPage page = state.subPage.get();
                ModalKind modal = state.modal.get();
                boolean kbOpen = state.kbOpen.get();

                return ThemeScope.provide(t, () -> {
                    El sidebar = leftSidebar(state, sec, page, dark, m, t);
                    El commandBar = unifiedCommandBar(state, sec, page, m, t);
                    El content = renderContent(state, sec, page, m, t);

                    El scrollArea = El.column(0).key("se-scroll-" + state.navRevision.get())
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

                    // Split-pane root: no separate full-width top bar eating landscape height!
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
                                    El.when(modal != ModalKind.NONE,
                                            () -> ConfigOverlays.modalOverlay(state, modal, m, t)),
                                    El.when(kbOpen,
                                            () -> ConfigOverlays.keyboardOverlay(state, m, t)));
                });
            }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
                hostRef[0] = pump.host();
                pump.tick();

                if (selftest) {
                    runSelfTest(pump, state);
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
        System.out.println("EXAMPLE OK: SchneiderConfigApp (" + vw + "x" + vh + ", Unified Command Bar + Embedded TTF/FA Fallback)");
    }

    /**
     * Left navigation rail with integrated EcoStruxure brand header at the top,
     * 1-tap section/sub-page tree in the middle, and compact theme switcher at the bottom.
     */
    private static El leftSidebar(ConfigState state, Section activeSec, SubPage activePage,
                                  boolean dark, LayoutMetrics m, Theme t) {
        El runModeHeader = m.iconOnlyRail
                ? El.box().key("se-runmode-btn")
                        .width(Layout.pct(100)).height(m.headerH).padAll(0).radius(0).borderWidth(0)
                        .bgColor(brandBarBg(t)).prop(PropId.CLICKABLE, 1)
                        .scrollable(false).scrollbarMode(0)
                        .onClicked(() -> state.modal.set(ModalKind.RUN_MODE))
                        .children(icon("\uF060", 15, 0xFFFFFFFF).align(LvAlign.CENTER))
                : El.box().key("se-runmode-btn")
                        .width(Layout.pct(100)).height(m.headerH).padAll(0).radius(0).borderWidth(0)
                        .bgColor(brandBarBg(t)).prop(PropId.CLICKABLE, 1)
                        .scrollable(false).scrollbarMode(0)
                        .onClicked(() -> state.modal.set(ModalKind.RUN_MODE))
                        .children(
                                icon("\uF060", m.bodyPx, 0xFFFFFFFF).align(LvAlign.LEFT_MID).x(14),
                                boldText(m.sidebarW <= 160 ? "Run Mode" : "To Run Mode", m.brandPx, 0xFFFFFFFF)
                                        .align(LvAlign.LEFT_MID).x(36));

        List<El> navItems = new ArrayList<>();
        for (Section sec : Section.values()) {
            boolean secSelected = (sec == activeSec);
            navItems.add(primaryNavItem("se-nav-" + sec.name(), sec.icon, sec.label,
                    secSelected, () -> state.selectSection(sec), m, t));
            if (m.showSubNavTree && secSelected) {
                navItems.add(subNavItem("se-sub-ov-" + sec.name(), "Overview",
                        activePage == SubPage.NONE, () -> state.selectSection(sec), m, t));
                for (SubPage sp : subPagesFor(sec)) {
                    navItems.add(subNavItem("se-sub-" + sp.name(), sp.label,
                            activePage == sp, () -> state.openSubPage(sp), m, t));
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
                        .onClicked(() -> state.darkMode.set(!dark))
                        .children(icon(dark ? "\uF186" : "\uF185", 14, t.accent).align(LvAlign.CENTER))
                : El.row(m.sidebarW <= 160 ? 6 : 10).key("se-theme-bar")
                        .width(Layout.pct(100)).height(m.headerH - 2).padAll(0).radius(0).borderWidth(0)
                        .bgColor(sidebarBg(t))
                        .mainAlign(LvFlexAlign.ALIGN_CENTER)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .scrollable(false).scrollbarMode(0)
                        .children(
                                icon("\uF185", 13, dark ? mutedText(t) : t.accent),
                                toggleSwitch(dark, () -> state.darkMode.set(!dark), m, t),
                                icon("\uF186", 13, dark ? t.accent : mutedText(t)));

        return El.column(0).key("se-sidebar")
                .width(m.sidebarW).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                .bgColor(sidebarBg(t))
                .scrollable(false).scrollbarMode(0)
                .children(runModeHeader, hDivider(t).key("se-nd0"), navScroll, hDivider(t).key("se-nd4"), themeToggle);
    }

    /**
     * Single compact unified landscape command bar with Windows 11 Settings-style
     * clickable chevron breadcrumbs (e.g. "Offline > Wireless > Wifi") on the left
     * and live HMI telemetry + clock + Save on the right.
     */
    private static El unifiedCommandBar(ConfigState state, Section sec, SubPage page,
                                        LayoutMetrics m, Theme t) {
        state.netVersion.get();
        int dirty = state.dirtyCount.get();
        int crumbPx = m.iconOnlyRail ? 13 : (m.titlePx + 2);
        int chevPx = m.iconOnlyRail ? 10 : 12;

        List<El> crumbs = new ArrayList<>();
        if (page == SubPage.NONE) {
            crumbs.add(boldText(sec.label, crumbPx, t.text));
        } else {
            String level3 = m.iconOnlyRail ? null : level3Label(state, page);
            crumbs.add(crumbLink(sec.label, crumbPx, mutedText(t), () -> state.selectSection(sec), m));
            crumbs.add(icon("\uF054", chevPx, mutedText(t)));
            if (level3 == null) {
                crumbs.add(boldText(page.label, crumbPx, t.text));
            } else {
                crumbs.add(crumbLink(page.label, crumbPx, mutedText(t), () -> state.openSubPage(page), m));
                crumbs.add(icon("\uF054", chevPx, mutedText(t)));
                crumbs.add(boldText(level3, crumbPx, t.text));
            }
        }

        List<El> rightGroup = new ArrayList<>();
        if (m.showTopPills) {
            rightGroup.add(statusPill("\uF1EB " + state.networks[0].ip,
                    state.networks[0].enabled ? greenTint(t) : subtleBg(t),
                    state.networks[0].enabled ? t.accent : mutedText(t), m));
            rightGroup.add(statusPill(state.vpnEnabled.get() ? "\uF132 VPN" : "VPN Off",
                    state.vpnEnabled.get() ? infoTint(t) : subtleBg(t),
                    state.vpnEnabled.get() ? infoBlue(t) : mutedText(t), m));
        }
        if (dirty > 0) {
            rightGroup.add(statusPill(m.iconOnlyRail ? "*" : dirty + " Unsaved", warnTint(t), warnCol(t), m));
        }
        if (!m.iconOnlyRail) {
            rightGroup.add(text(state.formattedTime(), m.subPx, mutedText(t)));
        }
        if (page != SubPage.NONE || dirty > 0) {
            rightGroup.add(button(m.iconOnlyRail ? "\uF0C7" : "\uF0C7 Save",
                    m.iconOnlyRail ? 32 : 82, m.btnH, true, state::triggerSave, m, t));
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

    private static El crumbLink(String label, int px, int color, El.Handler onClick, LayoutMetrics m) {
        return El.row(0).style(PLAIN_SLOT)
                .width(Layout.contentSize()).height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, px, color));
    }

    private static String level3Label(ConfigState state, SubPage page) {
        switch (page) {
            case NETWORK:   return state.activeNetwork().name;
            case SELF_TEST: return state.selfTestTarget.get();
            case IO:        return state.ioTab.get() == 0 ? "Driver config" : "Equipment config";
            case WIRELESS:  return state.wirelessTab.get() == 0 ? "Wifi" : "4G";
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

    private static El renderContent(ConfigState state, Section sec, SubPage page,
                                    LayoutMetrics m, Theme t) {
        switch (sec) {
            case SYSTEM:      return SystemDiagPages.renderSystem(state, page, m, t);
            case DIAGNOSTICS: return SystemDiagPages.renderDiagnostics(state, page, m, t);
            default:          return OfflinePages.render(state, page, m, t);
        }
    }

    private static void runSelfTest(HostPump pump, ConfigState state) {
        if (pump.host().node("se-cmdbar") == null || pump.host().node("se-sidebar") == null)
            throw new AssertionError("Unified command bar and sidebar must mount");

        state.openSubPage(SubPage.NETWORK);
        state.netTab.set(1);
        pump.tick();
        state.openKeyboard("IP Address", state.activeNetwork().ip, KeyboardMode.NUMERIC, v -> {
            state.activeNetwork().ip = v;
            state.bumpNet();
        });
        state.clearKb();
        for (char c : "10.0.0.5".toCharArray()) state.appendKbChar(String.valueOf(c));
        pump.tick();
        if (pump.host().node("se-kb-dock") == null)
            throw new AssertionError("Numeric keypad must mount");
        state.commitKeyboard();
        pump.tick();
        if (!"10.0.0.5".equals(state.networks[1].ip) || state.dirtyCount.get() <= 0)
            throw new AssertionError("Committed IP must update Network 2 and mark dirty");

        state.openSubPage(SubPage.WIRELESS);
        state.darkMode.set(false);
        state.modal.set(ModalKind.HIDDEN_WIFI);
        pump.tick();
        if (pump.host().node("se-modal") == null)
            throw new AssertionError("Hidden WiFi modal must mount");
        state.modal.set(ModalKind.NONE);

        state.selectSection(Section.SYSTEM);
        pump.tick();
        state.openSubPage(SubPage.MEMORY);
        pump.tick();
        state.selectSection(Section.DIAGNOSTICS);
        pump.tick();
        state.openSubPage(SubPage.STATISTICS);
        pump.tick();

        state.triggerSave();
        pump.tick();
        if (state.dirtyCount.get() != 0 || pump.host().node("se-modal") == null)
            throw new AssertionError("Save must clear dirty counter and show Success modal");
        state.modal.set(ModalKind.NONE);
        pump.tick();
    }
}
