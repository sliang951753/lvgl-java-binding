package io.lvjb.demo.schneider;

import io.lvjb.demo.schneider.ConfigIntent.*;
import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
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
import java.util.function.Consumer;

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Pure MVI Views for modal dialogs and dual-mode On-Screen Touch Keyboard
 * (Numeric/IP Keypad + Full QWERTY Keyboard).
 */
public final class ConfigOverlays {

    private static final String[] ROW1_ALPHA = { "q", "w", "e", "r", "t", "y", "u", "i", "o", "p" };
    private static final String[] ROW2_ALPHA = { "a", "s", "d", "f", "g", "h", "j", "k", "l" };
    private static final String[] ROW3_ALPHA = { "z", "x", "c", "v", "b", "n", "m" };

    private static final String[] ROW1_SYM   = { "1", "2", "3", "4", "5", "6", "7", "8", "9", "0" };
    private static final String[] ROW2_SYM   = { "-", "_", ".", ":", "/", "(", ")", "+", "=" };
    private static final String[] ROW3_SYM   = { "!", "@", "#", "$", "%", "&", "*" };

    private ConfigOverlays() {}

    public static El modalOverlay(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        switch (s.modal) {
            case SUCCESS:     return statusDialog("Success", "\uF00C", t.accent,
                    s.modalMessage.isEmpty() ? "The operation has been completed successfully." : s.modalMessage,
                    "OK", () -> dispatch.accept(new DismissModal()), null, null, m, t);
            case FAILED:      return statusDialog("Failed", "\uF00D", dangerCol(t),
                    s.modalMessage.isEmpty() ? "The operation failed. Please verify hardware connections." : s.modalMessage,
                    "Close", () -> dispatch.accept(new DismissModal()), null, null, m, t);
            case PROCESSING:  return statusDialog("Processing", "\uF110", infoBlue(t),
                    "Please wait while we are processing your request...",
                    "Cancel", () -> dispatch.accept(new DismissModal()), null, null, m, t);
            case RUN_MODE:    return statusDialog("Switch to Run Mode", "\uF04B", t.accent,
                    "Save all pending configuration changes and switch HMI to Runtime mode?",
                    "Restart", () -> dispatch.accept(new ConfirmRunMode()),
                    "Cancel", () -> dispatch.accept(new DismissModal()), m, t);
            case HIDDEN_WIFI: return hiddenWifiDialog(s, dispatch, m, t);
            default:          return null;
        }
    }

    private static El statusDialog(String title, String glyph, int badgeColor, String bodyMsg,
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
                                                .children(icon(glyph, m.titlePx, 0xFFFFFFFF).align(LvAlign.CENTER)),
                                        boldText(title, m.titlePx, t.text).flexGrow(1)),
                        text(bodyMsg, m.bodyPx, mutedText(t)).width(Layout.pct(100)),
                        hDivider(t),
                        El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                .mainAlign(LvFlexAlign.ALIGN_END)
                                .children(actions.toArray(new El[0])));

        return modalBackdrop("se-modal", () -> {}, card);
    }

    private static El hiddenWifiDialog(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        int pad = m.compactModal ? 12 : 20;
        El card = El.column(m.compactModal ? 8 : 12).key("se-modal-card")
                .width(m.modalW)
                .height(m.compactModal ? Math.min(230, m.vh - 16) : Layout.contentSize())
                .padAll(pad).radius(8)
                .align(s.kbOpen ? LvAlign.TOP_MID : LvAlign.CENTER)
                .y(s.kbOpen ? (m.compactModal ? 6 : 16) : 0)
                .bgColor(cardBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(borderCol(t)))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, 10, 0, Color.of(0xFF000000), 115))
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.ANIM_TIMELINE, ANIM_MODAL_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(m.compactModal)
                .children(
                        boldText("Hidden Network", m.titlePx, t.text),
                        inputField("Network Name (SSID)", s.hiddenSsid, false,
                                () -> dispatch.accept(new OpenKeyboard("Hidden SSID", s.hiddenSsid,
                                        KeyboardMode.QWERTY, v -> new SetHiddenWifiField(false, v))), m, t),
                        inputField("Security Key (WPA2/WPA3)", s.hiddenPassword.isEmpty() ? "" : "********", false,
                                () -> dispatch.accept(new OpenKeyboard("Wi-Fi Password", s.hiddenPassword,
                                        KeyboardMode.QWERTY, v -> new SetHiddenWifiField(true, v))), m, t),
                        hDivider(t),
                        El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                .mainAlign(LvFlexAlign.ALIGN_END)
                                .children(
                                        button("Cancel", m.compactModal ? 84 : 100, m.btnH, false,
                                                () -> dispatch.accept(new DismissModal()), m, t),
                                        button("Connect", m.compactModal ? 96 : 116, m.btnH, true,
                                                () -> dispatch.accept(new JoinHiddenWifi()), m, t)));

        return modalBackdrop("se-modal", () -> dispatch.accept(new DismissModal()), card);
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

    public static El keyboardOverlay(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        boolean dark = isDark(t);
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
                                .prop(PropId.CLICKABLE, 0).scrollable(false).scrollbarMode(0)
                                .children(text((m.compactModal ? "" : s.kbFieldLabel + ": ") + s.kbDraft + "|", m.subPx, t.text)
                                        .align(LvAlign.LEFT_MID).x(8)),
                        kbKey(s.kbMode == KeyboardMode.NUMERIC ? "ABC" : "123", hdrBtnW, hdrH, fnKeyBg, keyBorder, t.text,
                                m.subPx, () -> dispatch.accept(new KbToggleMode())),
                        kbKey("Clr", hdrBtnW, hdrH, fnKeyBg, keyBorder, mutedText(t),
                                m.subPx, () -> dispatch.accept(new KbClear())),
                        kbKey("X", m.compactModal ? 32 : 40, hdrH, fnKeyBg, keyBorder, mutedText(t),
                                m.subPx, () -> dispatch.accept(new KbClose())));

        if (s.kbMode == KeyboardMode.NUMERIC) {
            El numPad = El.column(m.kbGap).key("se-kb-num").style(PLAIN_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .children(
                            kbRow("nk-1", m,
                                    kbFlexKey("7", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("7"))),
                                    kbFlexKey("8", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("8"))),
                                    kbFlexKey("9", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("9"))),
                                    kbFlexKey("\uF55A", fnKeyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbBackspace()))),
                            kbRow("nk-2", m,
                                    kbFlexKey("4", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("4"))),
                                    kbFlexKey("5", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("5"))),
                                    kbFlexKey("6", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("6"))),
                                    kbFlexKey(".", fnKeyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend(".")))),
                            kbRow("nk-3", m,
                                    kbFlexKey("1", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("1"))),
                                    kbFlexKey("2", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("2"))),
                                    kbFlexKey("3", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("3"))),
                                    kbFlexKey(":", fnKeyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend(":")))),
                            kbRow("nk-4", m,
                                    kbFlexKey("0", keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("0"))),
                                    kbFlexKey("/", fnKeyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend("/"))),
                                    kbFlexKey(",", fnKeyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend(","))),
                                    kbFlexKey("Enter", primaryBtnBg(t), primaryBtnBg(t), primaryBtnFg(t), m,
                                            () -> dispatch.accept(new KbCommit()))));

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

        String[] r1 = s.kbSymbols ? ROW1_SYM : ROW1_ALPHA;
        String[] r2 = s.kbSymbols ? ROW2_SYM : ROW2_ALPHA;
        String[] r3 = s.kbSymbols ? ROW3_SYM : ROW3_ALPHA;

        El[] r1Keys = new El[r1.length];
        for (int i = 0; i < r1.length; i++) {
            String ch = (!s.kbSymbols && s.kbShift) ? r1[i].toUpperCase(Locale.ROOT) : r1[i];
            r1Keys[i] = kbFlexKey(ch, keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend(ch)));
        }

        int sideInset = m.compactModal ? 8 : 18;
        List<El> r2List = new ArrayList<>();
        r2List.add(El.spacer().style(PLAIN_SLOT).width(sideInset).height(1));
        for (String key : r2) {
            String ch = (!s.kbSymbols && s.kbShift) ? key.toUpperCase(Locale.ROOT) : key;
            r2List.add(kbFlexKey(ch, keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend(ch))));
        }
        r2List.add(El.spacer().style(PLAIN_SLOT).width(sideInset).height(1));

        int fnW = m.compactModal ? 54 : 84;
        List<El> r3List = new ArrayList<>();
        r3List.add(kbKey(s.kbShift ? "SHF" : "Shift", fnW, m.kbKeyH,
                s.kbShift ? primaryBtnBg(t) : fnKeyBg, s.kbShift ? primaryBtnBg(t) : keyBorder,
                s.kbShift ? primaryBtnFg(t) : t.text, m.subPx,
                () -> dispatch.accept(new KbToggleShift())));
        for (String key : r3) {
            String ch = (!s.kbSymbols && s.kbShift) ? key.toUpperCase(Locale.ROOT) : key;
            r3List.add(kbFlexKey(ch, keyBg, keyBorder, t.text, m, () -> dispatch.accept(new KbAppend(ch))));
        }
        r3List.add(kbKey("\uF55A", fnW, m.kbKeyH, fnKeyBg, keyBorder, t.text,
                m.subPx, () -> dispatch.accept(new KbBackspace())));

        El r4 = kbRow("qk-4", m,
                kbKey(s.kbSymbols ? "ABC" : "&123", m.compactModal ? 58 : 92, m.kbKeyH, fnKeyBg, keyBorder, t.text,
                        m.subPx, () -> dispatch.accept(new KbToggleSymbols())),
                kbFlexKey("Space", keyBg, keyBorder, mutedText(t), m, () -> dispatch.accept(new KbAppend(" "))),
                kbKey("Enter", m.compactModal ? 68 : 110, m.kbKeyH, primaryBtnBg(t), primaryBtnBg(t), primaryBtnFg(t),
                        m.subPx, () -> dispatch.accept(new KbCommit())));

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
                .prop(PropId.CLICKABLE, 1).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, m.kbFontPx, fg).align(LvAlign.CENTER));
    }

    private static El kbKey(String label, int width, int height, int bg, int border, int fg,
                            int fontPx, El.Handler onClick) {
        return El.box().width(width).height(height).padAll(0).radius(5)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(border))
                .prop(PropId.CLICKABLE, 1).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, fontPx, fg).align(LvAlign.CENTER));
    }
}
