package io.lvjb.demo.explorer;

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

import static io.lvjb.demo.explorer.ExplorerIcons.*;
import static io.lvjb.demo.explorer.ExplorerTheme.*;

/**
 * Windows 11 Fluent Design 2 On-Screen Touch Keyboard for {@code Win11ExplorerApp}.
 * Pops up smoothly from the bottom whenever an input field (New Folder name or
 * Rename item) is focused/tapped, with dead-center keycap glyphs, Shift, &amp;123,
 * Backspace, Space, Clear, and Done keys.
 */
public final class ExplorerKeyboard {

    private static final String[] ROW1_ALPHA = { "q", "w", "e", "r", "t", "y", "u", "i", "o", "p" };
    private static final String[] ROW2_ALPHA = { "a", "s", "d", "f", "g", "h", "j", "k", "l" };
    private static final String[] ROW3_ALPHA = { "z", "x", "c", "v", "b", "n", "m" };

    private static final String[] ROW1_NUM   = { "1", "2", "3", "4", "5", "6", "7", "8", "9", "0" };
    private static final String[] ROW2_NUM   = { "-", "_", ".", "(", ")", "[", "]", "+", "=" };
    private static final String[] ROW3_NUM   = { "!", "@", "#", "$", "%", "&", "~" };

    /** Max keycap & dock dimensions so the keyboard never stretches on wide monitors. */
    public static final int MAX_KEY_W  = 64;
    public static final int MAX_KEY_H  = 42;
    public static final int MAX_DOCK_W = MAX_KEY_W * 10 + 9 * 6 + 24; // 718px (10-key row + gaps + padding)

    private ExplorerKeyboard() {}

    public static El overlay(ExplorerState state, int accent) {
        return overlay(state, accent, MAX_DOCK_W + 24);
    }

    public static El overlay(ExplorerState state, int accent, int viewportW) {
        int dockW = Math.max(320, Math.min(MAX_DOCK_W, viewportW - 24));
        Theme t = ThemeScope.current();
        boolean dark = isDark(t);
        boolean shift = state.kbShift.get();
        boolean nums = state.kbNumbers.get();
        String draft = state.dialogDraftName.get();

        int dockBg    = dark ? 0xFF1E2530 : 0xFFE8ECF1;
        int keyBg     = dark ? 0xFF2B3442 : 0xFFFFFFFF;
        int fnKeyBg   = dark ? 0xFF232B37 : 0xFFD9E0E8;
        int keyBorder = dark ? 0xFF394456 : 0xFFCBD3DD;
        int onAccent  = dark ? 0xFF141414 : 0xFFFFFFFF;

        // Top strip: live input preview + Clear + Hide
        El headerBar = El.row(8).key("ekb-hdr")
                .style(PLAIN_SLOT).width(Layout.pct(100)).height(30)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        styledText("Input: " + (draft.isEmpty() ? "(empty)" : draft), 13, true, t.text).flexGrow(1),
                        El.box().width(56).height(28).padAll(0).radius(6)
                                .bgColor(fnKeyBg).borderWidth(0).prop(PropId.CLICKABLE, 1)
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(state::clearDraft)
                                .children(El.label().text("Clear").textColor(secondaryText(t)).align(LvAlign.CENTER)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        El.box().width(34).height(28).padAll(0).radius(6)
                                .bgColor(fnKeyBg).borderWidth(0).prop(PropId.CLICKABLE, 1)
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(state::closeKeyboard)
                                .children(El.label().text("v").textColor(t.text).align(LvAlign.CENTER)));

        String[] r1 = nums ? ROW1_NUM : ROW1_ALPHA;
        String[] r2 = nums ? ROW2_NUM : ROW2_ALPHA;
        String[] r3 = nums ? ROW3_NUM : ROW3_ALPHA;

        El[] row1Btns = new El[r1.length];
        for (int i = 0; i < r1.length; i++) {
            String ch = (!nums && shift) ? r1[i].toUpperCase(Locale.ROOT) : r1[i];
            row1Btns[i] = charKey(ch, keyBg, keyBorder, t.text, () -> state.appendDraftChar(ch));
        }

        List<El> row2List = new ArrayList<>();
        row2List.add(El.spacer().style(PLAIN_SLOT).width(22).height(1));
        for (String s : r2) {
            String ch = (!nums && shift) ? s.toUpperCase(Locale.ROOT) : s;
            row2List.add(charKey(ch, keyBg, keyBorder, t.text, () -> state.appendDraftChar(ch)));
        }
        row2List.add(El.spacer().style(PLAIN_SLOT).width(22).height(1));

        List<El> row3List = new ArrayList<>();
        row3List.add(fnKey(shift ? "SHIFT" : "Shift", 86,
                shift ? accent : fnKeyBg, shift ? accent : keyBorder,
                shift ? onAccent : t.text,
                state::toggleKbShift));
        for (String s : r3) {
            String ch = (!nums && shift) ? s.toUpperCase(Locale.ROOT) : s;
            row3List.add(charKey(ch, keyBg, keyBorder, t.text, () -> state.appendDraftChar(ch)));
        }
        row3List.add(fnKey("\uF55A", 86, fnKeyBg, keyBorder, t.text, state::backspaceDraft));

        El row4 = El.row(6).key("ekb-r4").style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(42)
                .scrollable(false).scrollbarMode(0)
                .children(
                        fnKey(nums ? "ABC" : "&123", 94, fnKeyBg, keyBorder, t.text,
                                state::toggleKbNumbers),
                        El.box().flexGrow(1).height(42).padAll(0).radius(6)
                                .bgColor(keyBg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(keyBorder))
                                .prop(PropId.CLICKABLE, 1)
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(() -> state.appendDraftChar(" "))
                                .children(El.label().text("Space").textColor(secondaryText(t)).align(LvAlign.CENTER)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        fnKey("Done", 110, accent, accent, onAccent,
                                state::closeKeyboard));

        return El.column(7).key("exp-kb-dock")
                .width(dockW).height(Layout.contentSize())
                .padAll(12).radius(10)
                .align(LvAlign.BOTTOM_MID).y(-8)
                .bgColor(dockBg)
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(keyBorder))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, -6, 0, Color.of(0xFF000000), 115))
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.ANIM_TIMELINE, ANIM_KB_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(false).scrollbarMode(0)
                .children(
                        headerBar,
                        hDivider(keyBorder).key("ekb-div"),
                        El.row(6).key("ekb-r1").style(PLAIN_SLOT).width(Layout.pct(100)).height(42)
                                .scrollable(false).scrollbarMode(0).children(row1Btns),
                        El.row(6).key("ekb-r2").style(PLAIN_SLOT).width(Layout.pct(100)).height(42)
                                .scrollable(false).scrollbarMode(0).children(row2List.toArray(new El[0])),
                        El.row(6).key("ekb-r3").style(PLAIN_SLOT).width(Layout.pct(100)).height(42)
                                .scrollable(false).scrollbarMode(0).children(row3List.toArray(new El[0])),
                        row4);
    }

    private static El charKey(String label, int bg, int border, int fg, El.Handler onClick) {
        return El.box().flexGrow(1).height(MAX_KEY_H).padAll(0).radius(6)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(border))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(label).textColor(fg).align(LvAlign.CENTER)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0)));
    }

    private static El fnKey(String label, int width, int bg, int border, int fg, El.Handler onClick) {
        return El.box().width(width).height(MAX_KEY_H).padAll(0).radius(6)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(border))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(label).textColor(fg).align(LvAlign.CENTER)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(14, 0, 0, 0)));
    }
}
