package io.lvjb.demo.schneider;

import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
import io.lvjb.demo.schneider.ConfigState.ModalKind;
import io.lvjb.demo.schneider.ConfigState.WifiNetwork;
import io.lvjb.demo.schneider.ConfigTheme.LayoutMetrics;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Schneider Electric HMI Configuration Menu modal dialogs and dual-mode
 * On-Screen Touch Keyboard (Numeric/IP Keypad + Full QWERTY Keyboard),
 * scaled cleanly across all 6 resolutions (1920x1080 down to 480x272).
 */
public final class ConfigOverlays {

    private static final String[] ROW1_ALPHA = { "q", "w", "e", "r", "t", "y", "u", "i", "o", "p" };
    private static final String[] ROW2_ALPHA = { "a", "s", "d", "f", "g", "h", "j", "k", "l" };
    private static final String[] ROW3_ALPHA = { "z", "x", "c", "v", "b", "n", "m" };

    private static final String[] ROW1_SYM   = { "1", "2", "3", "4", "5", "6", "7", "8", "9", "0" };
    private static final String[] ROW2_SYM   = { "-", "_", ".", ":", "/", "(", ")", "+", "=" };
    private static final String[] ROW3_SYM   = { "!", "@", "#", "$", "%", "&", "*" };

    private ConfigOverlays() {}

    // --- Modal Dialogs ---

    public static El modalOverlay(ConfigState state, ModalKind kind, LayoutMetrics m, Theme t) {
        switch (kind) {
            case SUCCESS:     return statusDialog("Success", "\uF00C", t.accent,
                    state.modalMessage.get().isEmpty()
                            ? "The operation has been completed successfully."
                            : state.modalMessage.get(),
                    "OK", () -> state.modal.set(ModalKind.NONE), null, null, m, t);
            case FAILED:      return statusDialog("Failed", "\uF00D", dangerCol(t),
                    state.modalMessage.get().isEmpty()
                            ? "The operation failed. Please verify hardware connections."
                            : state.modalMessage.get(),
                    "Close", () -> state.modal.set(ModalKind.NONE), null, null, m, t);
            case PROCESSING:  return statusDialog("Processing", "\uF110", infoBlue(t),
                    "Please wait while we are processing your request...",
                    "Cancel", () -> state.modal.set(ModalKind.NONE), null, null, m, t);
            case RUN_MODE:    return statusDialog("Switch to Run Mode", "\uF04B", t.accent,
                    "Save all pending configuration changes and switch HMI to Runtime mode?",
                    "Restart", () -> {
                        state.modalMessage.set("Runtime mode activated. IP: " + state.networks[0].ip);
                        state.modal.set(ModalKind.SUCCESS);
                    },
                    "Cancel", () -> state.modal.set(ModalKind.NONE), m, t);
            case HIDDEN_WIFI: return hiddenWifiDialog(state, m, t);
            default:          return null;
        }
    }

    private static El statusDialog(String title, String icon, int badgeColor, String bodyMsg,
                                   String primaryText, El.Handler onPrimary,
                                   String secondaryText, El.Handler onSecondary,
                                   LayoutMetrics m, Theme t) {
        int pad = m.compactModal ? 14 : 20;
        int badgeSz = m.compactModal ? 30 : 38;
        int btnW = m.compactModal ? 96 : 124;

        List<El> actions = new ArrayList<>();
        if (secondaryText != null && onSecondary != null) {
            actions.add(button(secondaryText, m.compactModal ? 84 : 104, m.btnH, false, onSecondary, m, t));
        }
        actions.add(button(primaryText, btnW, m.btnH, true, onPrimary, m, t));

        El card = El.column(m.compactModal ? 10 : 14).key("se-modal-card")
                .width(m.modalW).height(Layout.contentSize()).padAll(pad).radius(8)
                .align(LvAlign.CENTER)
                .bgColor(cardBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(borderCol(t)))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, 10, 0, Color.of(0xFF000000), 115))
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.ANIM_TIMELINE, ANIM_MODAL_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(10).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        El.box().width(badgeSz).height(badgeSz).padAll(0).radius(badgeSz / 2)
                                                .bgColor(badgeColor).borderWidth(0).prop(PropId.CLICKABLE, 0)
                                                .children(icon(icon, m.titlePx, 0xFFFFFFFF).align(LvAlign.CENTER)),
                                        boldText(title, m.titlePx, t.text).flexGrow(1)),
                        text(bodyMsg, m.bodyPx, mutedText(t)).width(Layout.pct(100)),
                        hDivider(t),
                        El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                .mainAlign(LvFlexAlign.ALIGN_END)
                                .children(actions.toArray(new El[0])));

        return modalBackdrop("se-modal", () -> {}, card);
    }

    private static El hiddenWifiDialog(ConfigState state, LayoutMetrics m, Theme t) {
        String ssid = state.hiddenSsid.get();
        String pass = state.hiddenPassword.get();
        boolean kbOpen = state.kbOpen.get();
        int pad = m.compactModal ? 12 : 20;

        El card = El.column(m.compactModal ? 8 : 12).key("se-modal-card")
                .width(m.modalW)
                .height(m.compactModal ? Math.min(230, m.vh - 16) : Layout.contentSize())
                .padAll(pad).radius(8)
                .align(kbOpen ? LvAlign.TOP_MID : LvAlign.CENTER)
                .y(kbOpen ? (m.compactModal ? 6 : 16) : 0)
                .bgColor(cardBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(borderCol(t)))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, 10, 0, Color.of(0xFF000000), 115))
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.ANIM_TIMELINE, ANIM_MODAL_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(m.compactModal)
                .children(
                        text("Hidden Network", m.titlePx, t.text),
                        inputField("Network Name (SSID)", ssid, false,
                                () -> state.openKeyboard("Hidden SSID", ssid, KeyboardMode.QWERTY, state.hiddenSsid::set), m, t),
                        inputField("Security Key (WPA2/WPA3)", pass.isEmpty() ? "" : "********", false,
                                () -> state.openKeyboard("Wi-Fi Password", pass, KeyboardMode.QWERTY, state.hiddenPassword::set), m, t),
                        hDivider(t),
                        El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                .mainAlign(LvFlexAlign.ALIGN_END)
                                .children(
                                        button("Cancel", m.compactModal ? 84 : 100, m.btnH, false, () -> {
                                            state.closeKeyboard();
                                            state.modal.set(ModalKind.NONE);
                                        }, m, t),
                                        button("Connect", m.compactModal ? 96 : 116, m.btnH, true, () -> {
                                            String name = state.hiddenSsid.peek().trim();
                                            if (!name.isEmpty()) {
                                                state.wifiNetworks.add(0, new WifiNetwork(name, "WPA3-Personal (Hidden)", 3));
                                                state.connectedSsid.set(name);
                                            }
                                            state.closeKeyboard();
                                            state.modalMessage.set("Connected to hidden network " + (name.isEmpty() ? "Hidden_AP" : name) + ".");
                                            state.modal.set(ModalKind.SUCCESS);
                                        }, m, t)));

        return modalBackdrop("se-modal", () -> {
            state.closeKeyboard();
            state.modal.set(ModalKind.NONE);
        }, card);
    }

    private static El modalBackdrop(String key, El.Handler onScrim, El card) {
        El scrim = El.box().key(key + "-scrim")
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                .bgColor(0x88000000).prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onScrim);
        return El.stack().key(key)
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                .style(PLAIN_SLOT)
                .scrollable(false).scrollbarMode(0)
                .children(scrim, card);
    }

    // --- On-Screen Touch Keyboard (5.1 Numeric/IP Keypad & 5.2 Full QWERTY Keyboard) ---

    public static El keyboardOverlay(ConfigState state, LayoutMetrics m, Theme t) {
        boolean dark = isDark(t);
        KeyboardMode mode = state.kbMode.get();
        boolean shift = state.kbShift.get();
        boolean sym = state.kbSymbols.get();
        String label = state.kbFieldLabel.get();
        String draft = state.kbDraft.get();

        int dockBg    = dark ? 0xFF1A1E21 : 0xFFE6E9EC;
        int keyBg     = dark ? 0xFF262D33 : 0xFFFFFFFF;
        int fnKeyBg   = dark ? 0xFF20262B : 0xFFD6DCE2;
        int keyBorder = dark ? 0xFF363F47 : 0xFFC5CCD3;

        int hdrH = m.compactModal ? 26 : 34;
        int hdrBtnW = m.compactModal ? 44 : 58;

        El header = El.row(m.kbGap).key("se-kb-hdr").style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(hdrH)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        El.box().flexGrow(1).height(hdrH).padAll(0).radius(5)
                                .bgColor(inputBg(t)).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(t.accent))
                                .prop(PropId.CLICKABLE, 0)
                                .scrollable(false).scrollbarMode(0)
                                .children(text((m.compactModal ? "" : label + ": ") + draft + "|", m.subPx, t.text)
                                        .align(LvAlign.LEFT_MID).x(8)),
                        kbKey(mode == KeyboardMode.NUMERIC ? "ABC" : "123", hdrBtnW, hdrH, fnKeyBg, keyBorder, t.text,
                                m.subPx, () -> state.kbMode.set(mode == KeyboardMode.NUMERIC ? KeyboardMode.QWERTY : KeyboardMode.NUMERIC)),
                        kbKey("Clr", hdrBtnW, hdrH, fnKeyBg, keyBorder, mutedText(t), m.subPx, state::clearKb),
                        kbKey("X", m.compactModal ? 32 : 40, hdrH, fnKeyBg, keyBorder, mutedText(t), m.subPx, state::closeKeyboard));

        if (mode == KeyboardMode.NUMERIC) {
            El numPad = El.column(m.kbGap).key("se-kb-num").style(PLAIN_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .children(
                            kbRow("nk-1", m,
                                    kbFlexKey("7", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("7")),
                                    kbFlexKey("8", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("8")),
                                    kbFlexKey("9", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("9")),
                                    kbFlexKey("\uF55A", fnKeyBg, keyBorder, t.text, m, state::backspaceKb)),
                            kbRow("nk-2", m,
                                    kbFlexKey("4", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("4")),
                                    kbFlexKey("5", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("5")),
                                    kbFlexKey("6", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("6")),
                                    kbFlexKey(".", fnKeyBg, keyBorder, t.text, m, () -> state.appendKbChar("."))),
                            kbRow("nk-3", m,
                                    kbFlexKey("1", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("1")),
                                    kbFlexKey("2", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("2")),
                                    kbFlexKey("3", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("3")),
                                    kbFlexKey(":", fnKeyBg, keyBorder, t.text, m, () -> state.appendKbChar(":"))),
                            kbRow("nk-4", m,
                                    kbFlexKey("0", keyBg, keyBorder, t.text, m, () -> state.appendKbChar("0")),
                                    kbFlexKey("/", fnKeyBg, keyBorder, t.text, m, () -> state.appendKbChar("/")),
                                    kbFlexKey(",", fnKeyBg, keyBorder, t.text, m, () -> state.appendKbChar(",")),
                                    kbFlexKey("Enter", primaryBtnBg(t), primaryBtnBg(t), primaryBtnFg(t), m, state::commitKeyboard)));

            return El.column(m.kbGap).key("se-kb-dock")
                    .width(m.numKbW).height(Layout.contentSize())
                    .padAll(m.kbPad).radius(8)
                    .align(LvAlign.BOTTOM_MID)
                    .bgColor(dockBg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(keyBorder))
                    .prop(PropId.SHADOW, StyleDescriptor.shadow(24, 0, -6, 0, Color.of(0xFF000000), 115))
                    .prop(PropId.CLICKABLE, 1)
                    .prop(PropId.ANIM_TIMELINE, ANIM_KB_ENTER)
                    .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                    .scrollable(false).scrollbarMode(0)
                    .children(header, hDivider(t).key("se-kb-div"), numPad);
        }

        // Full QWERTY keyboard
        String[] r1 = sym ? ROW1_SYM : ROW1_ALPHA;
        String[] r2 = sym ? ROW2_SYM : ROW2_ALPHA;
        String[] r3 = sym ? ROW3_SYM : ROW3_ALPHA;

        El[] r1Keys = new El[r1.length];
        for (int i = 0; i < r1.length; i++) {
            String ch = (!sym && shift) ? r1[i].toUpperCase(Locale.ROOT) : r1[i];
            r1Keys[i] = kbFlexKey(ch, keyBg, keyBorder, t.text, m, () -> state.appendKbChar(ch));
        }

        int sideInset = m.compactModal ? 8 : 18;
        List<El> r2List = new ArrayList<>();
        r2List.add(El.spacer().style(PLAIN_SLOT).width(sideInset).height(1));
        for (String s : r2) {
            String ch = (!sym && shift) ? s.toUpperCase(Locale.ROOT) : s;
            r2List.add(kbFlexKey(ch, keyBg, keyBorder, t.text, m, () -> state.appendKbChar(ch)));
        }
        r2List.add(El.spacer().style(PLAIN_SLOT).width(sideInset).height(1));

        int fnW = m.compactModal ? 54 : 84;
        List<El> r3List = new ArrayList<>();
        r3List.add(kbKey(shift ? "SHF" : "Shift", fnW, m.kbKeyH,
                shift ? primaryBtnBg(t) : fnKeyBg, shift ? primaryBtnBg(t) : keyBorder,
                shift ? primaryBtnFg(t) : t.text, m.subPx,
                () -> state.kbShift.set(!shift)));
        for (String s : r3) {
            String ch = (!sym && shift) ? s.toUpperCase(Locale.ROOT) : s;
            r3List.add(kbFlexKey(ch, keyBg, keyBorder, t.text, m, () -> state.appendKbChar(ch)));
        }
        r3List.add(kbKey("\uF55A", fnW, m.kbKeyH, fnKeyBg, keyBorder, t.text, m.subPx, state::backspaceKb));

        El r4 = kbRow("qk-4", m,
                kbKey(sym ? "ABC" : "&123", m.compactModal ? 58 : 92, m.kbKeyH, fnKeyBg, keyBorder, t.text,
                        m.subPx, () -> state.kbSymbols.set(!sym)),
                kbFlexKey("Space", keyBg, keyBorder, mutedText(t), m, () -> state.appendKbChar(" ")),
                kbKey("Enter", m.compactModal ? 68 : 110, m.kbKeyH, primaryBtnBg(t), primaryBtnBg(t), primaryBtnFg(t),
                        m.subPx, state::commitKeyboard));

        return El.column(m.kbGap).key("se-kb-dock")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .padAll(m.kbPad).radius(8)
                .align(LvAlign.BOTTOM_MID)
                .bgColor(dockBg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(keyBorder))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(24, 0, -6, 0, Color.of(0xFF000000), 115))
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.ANIM_TIMELINE, ANIM_KB_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(false).scrollbarMode(0)
                .children(
                        header,
                        hDivider(t).key("se-kb-div"),
                        kbRow("qk-1", m, r1Keys),
                        kbRow("qk-2", m, r2List.toArray(new El[0])),
                        kbRow("qk-3", m, r3List.toArray(new El[0])),
                        r4);
    }

    private static El kbRow(String key, LayoutMetrics m, El... children) {
        return El.row(m.kbGap).key(key).style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(m.kbKeyH)
                .scrollable(false).scrollbarMode(0)
                .children(children);
    }

    private static El kbFlexKey(String label, int bg, int border, int fg,
                                LayoutMetrics m, El.Handler onClick) {
        return El.box().flexGrow(1).height(m.kbKeyH).padAll(0).radius(5)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(border))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, m.kbFontPx, fg).align(LvAlign.CENTER));
    }

    private static El kbKey(String label, int width, int height, int bg, int border, int fg,
                            int fontPx, El.Handler onClick) {
        return El.box().width(width).height(height).padAll(0).radius(5)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(border))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, fontPx, fg).align(LvAlign.CENTER));
    }
}
