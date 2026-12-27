package io.lvjb.demo.win11settings;

import io.lvjb.demo.win11settings.SettingsState.Section;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;
import io.lvjb.ui.draw.Brush;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Home page:
 * Device hero banner (self-drawn Canvas desktop preview + status pills) and
 * 2-column Bento grid (Recommended settings, Cloud storage bar, Theme presets).
 */
public final class HomePage {

    private HomePage() {}

    public static El render(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        boolean dark = isDark(t);

        return vstack(16).key("pg-home").width(Layout.pct(100)).children(
                // Device hero header (Win11 Settings top banner)
                hstack(16).key("home-hero").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                        // Miniature Windows 11 desktop wallpaper preview
                        El.canvas().key("home-wall").width(120).height(76).draw((g, sz) -> {
                            int top = dark ? 0xFF0F2744 : 0xFF8EC5FC;
                            int bot = dark ? 0xFF1A1035 : 0xFFE0C3FC;
                            g.fillRoundRect(0, 0, sz.w, sz.h, 6,
                                    Brush.linear(0, 0, sz.w, sz.h, Brush.stop(top, 0), Brush.stop(bot, 255)));
                            // Bloom swirl accent
                            g.fillCircle(sz.w * 0.52f, sz.h * 0.45f, 22, Brush.solid((accent & 0x00FFFFFF) | 0xBB000000));
                            g.fillCircle(sz.w * 0.44f, sz.h * 0.50f, 14, Brush.solid(0x88FFFFFF));
                            // Centered Win11 taskbar strip
                            g.fillRoundRect(26, sz.h - 10, sz.w - 52, 6, 3, Brush.solid(dark ? 0xCC1E1E1E : 0xCCFFFFFF));
                        }),
                        vstack(4).key("home-pc").flexGrow(1).children(
                                El.label().text(state.pcName.get()).textColor(t.text)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                                El.label().text("Windows 11 Pro • 24H2").textColor(secondaryText(t)),
                                hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                        El.label().text(state.connectedBtCount.get() + " Bluetooth connected")
                                                .textColor(accent)
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                                        El.row(0).width(Layout.contentSize()).height(24).padAll(6).radius(4)
                                                .bgColor(subtleFill(t)).borderWidth(1)
                                                .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                                                .prop(PropId.CLICKABLE, 1)
                                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                .scrollable(false).scrollbarMode(0)
                                                .onClicked(state::openRenameDialog)
                                                .children(El.label().text("Rename").textColor(accent)
                                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))))),
                        // Quick status badges (Network + Windows Update).
                        // Width matches the Cloud storage card column (260) so
                        // the right-column left edges align across rows.
                        vstack(6).key("home-badges").width(260).children(
                                statusLink(state.airplaneMode.get()
                                                ? "Airplane mode: On"
                                                : ("Wi-Fi: " + (state.wifiOn.get() && !state.connectedSsid.get().isEmpty()
                                                        ? state.connectedSsid.get() : "Off")),
                                        () -> state.selectSection(Section.NETWORK), t),
                                statusLink(state.checkingUpdates.get()
                                                ? "Windows Update: Checking..."
                                                : (state.lastChecked.get().contains("Restart")
                                                        ? "Windows Update: Restart pending"
                                                        : "Windows Update: Up to date"),
                                        () -> state.selectSection(Section.UPDATE), t))),

                // Row 1 Bento: Recommended settings + Cloud storage.
                // The row needs a DEFINITE height for the cards' pct(100) to
                // resolve against (a content-sized row collapses pct children
                // to 0). 210 fits the taller Recommended card; both cards then
                // stretch to equal height.
                hstack(14).key("home-bento1").width(Layout.pct(100)).height(210).children(
                        card(8).key("home-rec").flexGrow(1).height(Layout.pct(100)).children(
                                groupHeader("Recommended settings", t),
                                El.label().text("Recent and commonly used settings")
                                        .textColor(secondaryText(t))
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                                quickNavRow("Display & Brightness (" + state.brightness.get() + "%)",
                                        () -> state.section.set(Section.SYSTEM), t),
                                quickNavRow("Sound & Volume (" + state.volume.get() + "%)",
                                        () -> state.section.set(Section.SYSTEM), t),
                                quickNavRow("Personalization & Colors",
                                        () -> state.section.set(Section.PERSONALIZATION), t)),
                        card(10).key("home-cloud").width(260).height(Layout.pct(100)).children(
                                groupHeader("Cloud storage", t),
                                El.label().text("OneDrive • 142 GB of 1 TB used")
                                        .textColor(secondaryText(t))
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                                El.bar().width(Layout.pct(100)).height(8)
                                        .minValue(0).maxValue(100)
                                        .transition(ANIM_VALUE)
                                        .value(14),
                                El.spacer().style(PLAIN_SLOT).width(1).flexGrow(1),
                                primaryBtn("Manage storage", accent, () -> state.section.set(Section.SYSTEM), t))),

                // Row 2 Bento: Personalize your device (Theme quick presets)
                card(10).key("home-themes").children(
                        groupHeader("Personalize your device", t),
                        hstack(12).width(Layout.pct(100)).children(
                                themePreset("Bloom Light", false, 0, 0xFF8EC5FC, 0xFFE0C3FC, state, t),
                                themePreset("Bloom Dark",  true,  1, 0xFF0F2744, 0xFF1E3A5F, state, t),
                                themePreset("Teal Glow",   true,  2, 0xFF0B3B36, 0xFF008272, state, t),
                                themePreset("Sunrise",     false, 5, 0xFFFAD0C4, 0xFFFF9A9E, state, t))));
    }

    private static El statusLink(String text, El.Handler onClick, Theme t) {
        return El.row(8).width(Layout.pct(100)).height(32).padAll(8)
                .bgColor(subtleFill(t)).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .radius(6).prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.label().text(text).textColor(t.text).flexGrow(1)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                        El.label().text(">").textColor(secondaryText(t))
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
    }

    private static El quickNavRow(String label, El.Handler onClick, Theme t) {
        // Flex row: label grows, chevron pinned to a common right edge so every
        // row ends at the same x (the old "label + '  >'" string floated the
        // chevron at ragged positions after each label).
        return El.row(8).width(Layout.pct(100)).height(34).padAll(8)
                .bgColor(subtleFill(t)).borderWidth(0).radius(4)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.label().text(label).textColor(t.text).flexGrow(1).align(LvAlign.LEFT_MID),
                        El.label().text(">").textColor(secondaryText(t)));
    }

    private static El themePreset(String name, boolean dark, int accentIdx,
                                  int c1, int c2, SettingsState state, Theme t) {
        boolean active = state.darkMode.get() == dark && state.accentIdx.get() == accentIdx;
        int ring = dark ? ACCENTS_DARK[accentIdx] : ACCENTS[accentIdx];
        // Constant 3px border on EVERY swatch (inactive blends into the bg) so
        // the inner content box is identical — the BOTTOM_LEFT label sits on a
        // common baseline whether or not the swatch is selected.
        return El.button().flexGrow(1).height(76).padAll(6).radius(6)
                .bgColor(c1)
                .borderWidth(3).prop(PropId.BORDER_COLOR, Color.of(active ? ring : c1))
                .onClicked(() -> {
                    state.darkMode.set(dark);
                    state.accentIdx.set(accentIdx);
                })
                .children(El.label().text(name).textColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A)
                        .align(LvAlign.BOTTOM_LEFT)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
    }
}
