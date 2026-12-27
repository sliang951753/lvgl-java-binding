package io.lvjb.demo.win11settings;

import io.lvjb.demo.win11settings.SettingsState.NetworkSubPage;
import io.lvjb.demo.win11settings.SettingsState.Section;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Fluent Design 2 On-Screen Touch Keyboard overlay:
 * <ul>
 *   <li>Pops up smoothly from the bottom when focusing/tapping the {@code Find a setting} search bar.</li>
 *   <li>Mica-tinted dock with upward drop shadow, rounded keycaps, Shift / 123 modes, and accent {@code Go} key.</li>
 *   <li>Live Settings search suggestion strip above the keys — tap any match to jump straight to that page.</li>
 * </ul>
 */
public final class FluentKeyboard {

    private static final String[] ROW1_ALPHA = { "q", "w", "e", "r", "t", "y", "u", "i", "o", "p" };
    private static final String[] ROW2_ALPHA = { "a", "s", "d", "f", "g", "h", "j", "k", "l" };
    private static final String[] ROW3_ALPHA = { "z", "x", "c", "v", "b", "n", "m" };

    private static final String[] ROW1_NUM   = { "1", "2", "3", "4", "5", "6", "7", "8", "9", "0" };
    private static final String[] ROW2_NUM   = { "-", "/", ":", ";", "(", ")", "$", "&", "@" };
    private static final String[] ROW3_NUM   = { ".", ",", "?", "!", "'", "_", "#" };

    private static final class SearchEntry {
        final String label;
        final String keywords;
        final Section section;
        final NetworkSubPage netSub;

        SearchEntry(String label, String keywords, Section section, NetworkSubPage netSub) {
            this.label = label;
            this.keywords = keywords;
            this.section = section;
            this.netSub = netSub;
        }
    }

    private static final SearchEntry[] INDEX = {
            new SearchEntry("Wi-Fi", "wifi wireless network ssid connect", Section.NETWORK, NetworkSubPage.WIFI),
            new SearchEntry("Hardware properties", "ip ipv4 dns mac hardware wifi properties", Section.NETWORK, NetworkSubPage.WIFI_PROPERTIES),
            new SearchEntry("Display & Brightness", "display brightness night light scale resolution", Section.SYSTEM, NetworkSubPage.ROOT),
            new SearchEntry("Sound & Volume", "sound volume mute audio speakers", Section.SYSTEM, NetworkSubPage.ROOT),
            new SearchEntry("Storage", "storage disk space cleanup", Section.SYSTEM, NetworkSubPage.ROOT),
            new SearchEntry("Bluetooth & devices", "bluetooth mouse headphones keyboard pair", Section.BLUETOOTH, NetworkSubPage.ROOT),
            new SearchEntry("Dark mode & Accent", "dark light theme accent color personalization transparency", Section.PERSONALIZATION, NetworkSubPage.ROOT),
            new SearchEntry("Accounts & Hello", "account profile sign in hello backup", Section.ACCOUNTS, NetworkSubPage.ROOT),
            new SearchEntry("Time & language", "time clock timezone language region date", Section.TIME_LANGUAGE, NetworkSubPage.ROOT),
            new SearchEntry("Accessibility", "accessibility text size contrast captions sticky keys", Section.ACCESSIBILITY, NetworkSubPage.ROOT),
            new SearchEntry("Privacy & security", "privacy security defender firewall location camera mic", Section.PRIVACY, NetworkSubPage.ROOT),
            new SearchEntry("Windows Update", "update restart check history", Section.UPDATE, NetworkSubPage.ROOT)
    };

    private FluentKeyboard() {}

    public static El overlay(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        boolean dark = isDark(t);
        boolean shift = state.kbShift.get();
        boolean nums = state.kbNumbers.get();
        String query = state.searchQuery.get();

        int dockBg    = dark ? 0xFF1E2530 : 0xFFE8ECF1;
        int keyBg     = dark ? 0xFF2B3442 : 0xFFFFFFFF;
        int fnKeyBg   = dark ? 0xFF232B37 : 0xFFD9E0E8;
        int keyBorder = dark ? 0xFF394456 : 0xFFCBD3DD;

        List<SearchEntry> matches = matchEntries(query);

        // Subtle click-away scrim above the keyboard (tapping outside dismisses)
        El backdrop = El.box().key("w11-kb-scrim")
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                .bgColor(0x28000000)
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(() -> state.keyboardOpen.set(false));

        // --- Suggestion Strip (Windows 11 Touch Keyboard top bar) ---
        List<El> suggKids = new ArrayList<>();
        suggKids.add(El.label().text(query.isEmpty() ? "Quick search:" : "\"" + query + "\" ->")
                .textColor(secondaryText(t))
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
        for (int i = 0; i < Math.min(4, matches.size()); i++) {
            SearchEntry m = matches.get(i);
            suggKids.add(El.box().width(Layout.contentSize()).height(28).padAll(6).radius(14)
                    .bgColor(keyBg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(keyBorder))
                    .prop(PropId.CLICKABLE, 1)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> navigateMatch(state, m))
                    .children(El.label().text(m.label).textColor(t.text).align(LvAlign.CENTER)
                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))));
        }
        if (matches.isEmpty()) {
            suggKids.add(El.label().text("No matching settings").textColor(secondaryText(t))
                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
        }
        suggKids.add(El.spacer().style(PLAIN_SLOT).height(1).flexGrow(1));
        if (!query.isEmpty()) {
            suggKids.add(El.box().width(56).height(28).padAll(0).radius(6)
                    .bgColor(fnKeyBg).borderWidth(0).prop(PropId.CLICKABLE, 1)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(state::clearSearch)
                    .children(El.label().text("Clear").textColor(secondaryText(t)).align(LvAlign.CENTER)
                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))));
        }
        suggKids.add(El.box().width(34).height(28).padAll(0).radius(6)
                .bgColor(fnKeyBg).borderWidth(0).prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(() -> state.keyboardOpen.set(false))
                .children(El.label().text("v").textColor(t.text).align(LvAlign.CENTER)));

        El suggestionBar = El.row(8).key("kb-sugg")
                .style(PLAIN_SLOT).width(Layout.pct(100)).height(32)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(suggKids.toArray(new El[0]));

        // --- Key Rows ---
        String[] r1 = nums ? ROW1_NUM : ROW1_ALPHA;
        String[] r2 = nums ? ROW2_NUM : ROW2_ALPHA;
        String[] r3 = nums ? ROW3_NUM : ROW3_ALPHA;

        El[] row1Btns = new El[r1.length];
        for (int i = 0; i < r1.length; i++) {
            String ch = (!nums && shift) ? r1[i].toUpperCase(Locale.ROOT) : r1[i];
            row1Btns[i] = charKey(ch, keyBg, keyBorder, t.text, () -> state.appendSearchChar(ch));
        }

        List<El> row2List = new ArrayList<>();
        row2List.add(El.spacer().style(PLAIN_SLOT).width(22).height(1));
        for (String s : r2) {
            String ch = (!nums && shift) ? s.toUpperCase(Locale.ROOT) : s;
            row2List.add(charKey(ch, keyBg, keyBorder, t.text, () -> state.appendSearchChar(ch)));
        }
        row2List.add(El.spacer().style(PLAIN_SLOT).width(22).height(1));

        List<El> row3List = new ArrayList<>();
        row3List.add(fnKey(shift ? "SHIFT" : "Shift", 86,
                shift ? accent : fnKeyBg, shift ? accent : keyBorder,
                shift ? onAccent(t) : t.text,
                () -> state.kbShift.set(!shift)));
        for (String s : r3) {
            String ch = (!nums && shift) ? s.toUpperCase(Locale.ROOT) : s;
            row3List.add(charKey(ch, keyBg, keyBorder, t.text, () -> state.appendSearchChar(ch)));
        }
        row3List.add(fnKey("\uF55A", 86, fnKeyBg, keyBorder, t.text, state::backspaceSearch));

        El row4 = El.row(6).key("kb-r4").style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(42)
                .scrollable(false).scrollbarMode(0)
                .children(
                        fnKey(nums ? "ABC" : "&123", 94, fnKeyBg, keyBorder, t.text,
                                () -> state.kbNumbers.set(!nums)),
                        El.box().flexGrow(1).height(42).padAll(0).radius(6)
                                .bgColor(keyBg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(keyBorder))
                                .prop(PropId.CLICKABLE, 1)
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(() -> state.appendSearchChar(" "))
                                .children(El.label().text("Space").textColor(secondaryText(t)).align(LvAlign.CENTER)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        fnKey("Go", 110, accent, accent, onAccent(t), () -> {
                            if (!matches.isEmpty()) navigateMatch(state, matches.get(0));
                            else state.keyboardOpen.set(false);
                        }));

        El dock = El.column(7).key("w11-kb-dock")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .padAll(12).radius(10)
                .align(LvAlign.BOTTOM_MID)
                .bgColor(dockBg)
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(keyBorder))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, -6, 0, Color.of(0xFF000000), 115))
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.ANIM_TIMELINE, ANIM_KB_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(false).scrollbarMode(0)
                .children(
                        suggestionBar,
                        divider(t).key("kb-div"),
                        El.row(6).key("kb-r1").style(PLAIN_SLOT).width(Layout.pct(100)).height(42)
                                .scrollable(false).scrollbarMode(0).children(row1Btns),
                        El.row(6).key("kb-r2").style(PLAIN_SLOT).width(Layout.pct(100)).height(42)
                                .scrollable(false).scrollbarMode(0).children(row2List.toArray(new El[0])),
                        El.row(6).key("kb-r3").style(PLAIN_SLOT).width(Layout.pct(100)).height(42)
                                .scrollable(false).scrollbarMode(0).children(row3List.toArray(new El[0])),
                        row4);

        return El.stack()
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                .style(PLAIN_SLOT)
                .scrollable(false).scrollbarMode(0)
                .children(backdrop, dock);
    }

    private static El charKey(String label, int bg, int border, int fg, El.Handler onClick) {
        return El.box().flexGrow(1).height(42).padAll(0).radius(6)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(border))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(label).textColor(fg).align(LvAlign.CENTER)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0)));
    }

    private static El fnKey(String label, int width, int bg, int border, int fg, El.Handler onClick) {
        return El.box().width(width).height(42).padAll(0).radius(6)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(border))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(label).textColor(fg).align(LvAlign.CENTER)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(14, 0, 0, 0)));
    }

    private static List<SearchEntry> matchEntries(String rawQuery) {
        String q = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        List<SearchEntry> out = new ArrayList<>();
        for (SearchEntry e : INDEX) {
            if (q.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(q) || e.keywords.contains(q)) {
                out.add(e);
            }
        }
        return out;
    }

    private static void navigateMatch(SettingsState state, SearchEntry e) {
        state.section.set(e.section);
        state.networkSubPage.set(e.netSub);
        state.keyboardOpen.set(false);
    }
}
