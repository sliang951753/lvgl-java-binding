package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Style;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.StyleSlot;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

/**
 * Windows 11 Fluent Design 2 tokens, shared {@link StyleSlot}s, transition
 * policies, and reusable Fluent setting-card building blocks.
 */
public final class FluentTheme {

    public static final Theme WIN11_LIGHT = new Theme("win11-light", 0xFFF3F3F3, 0xFF1A1A1A, 0xFF0067C0);
    public static final Theme WIN11_DARK  = new Theme("win11-dark",  0xFF202020, 0xFFFFFFFF, 0xFF60CDFF);

    public static final int[] ACCENTS = {
            0xFF0067C0, // Windows Blue
            0xFF0078D4, // Fluent Azure
            0xFF008272, // Teal
            0xFF8764B8, // Iris Purple
            0xFFE3008C, // Rose
            0xFFCA5010  // Amber
    };

    public static final String[] ACCENT_NAMES = {
            "Windows Blue", "Azure", "Teal", "Iris", "Rose", "Amber"
    };

    public static final StyleSlot CARD_SLOT        = StyleSlot.of("w11-card");
    public static final StyleSlot PLAIN_SLOT       = StyleSlot.of("w11-plain");
    public static final StyleSlot PAGE_HEADER_SLOT = StyleSlot.of("w11-page-hdr");
    public static final StyleSlot PAGE_BODY_SLOT   = StyleSlot.of("w11-page-body");

    // --- Declarative Fluent Motion policies ---
    public static final byte[] ANIM_BG    = Transition.of(PropId.BG_COLOR, 140, Transition.Curve.EASE_OUT);
    public static final byte[] ANIM_VALUE = Transition.of(PropId.VALUE, 320, Transition.Curve.EASE_OUT);
    public static final byte[] ANIM_EXIT  = Transition.of(PropId.OPA, 160, Transition.Curve.EASE_OUT);

    /** Win11 Settings drill-in page entrance: fade 0->255 + subtle 14px slide up. */
    public static final byte[] ANIM_PAGE_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 220)
            .add(0, PropId.Y, Transition.Curve.EASE_OUT, 14, 0, 220)
            .build();
    public static final byte[] ANIM_PAGE_EXIT = Transition.of(PropId.OPA, 140, Transition.Curve.EASE_OUT);

    /** Modal dialog entrance & exit fade (Compose / SwiftUI ContentDialog motion). */
    public static final byte[] ANIM_DIALOG_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 160)
            .build();
    public static final byte[] ANIM_DIALOG_EXIT = Transition.of(PropId.OPA, 120, Transition.Curve.EASE_OUT);

    private FluentTheme() {}

    public static boolean isDark(Theme t) {
        return t == WIN11_DARK;
    }

    public static int accent(SettingsState state) {
        return ACCENTS[state.accentIdx.get()];
    }

    public static int secondaryText(Theme t) {
        return isDark(t) ? 0xFFA6A6A6 : 0xFF5F5F5F;
    }

    public static int navHoverBg(Theme t) {
        return isDark(t) ? 0xFF2D2D2D : 0xFFE9E9E9;
    }

    public static int subtleFill(Theme t) {
        return isDark(t) ? 0xFF323232 : 0xFFF9F9F9;
    }

    public static int dividerColor(Theme t) {
        return isDark(t) ? 0xFF383838 : 0xFFE5E5E5;
    }

    /** O(1) theme + shared Fluent card style update. */
    public static void apply(StateStore store, int accent, boolean dark) {
        store.setTheme(accent, 0xFFC42B1C, dark, 14);
        store.setStyle(CARD_SLOT, Style.builder()
                .bgColor(dark ? 0xFF2B2B2B : 0xFFFFFFFF)
                .radius(6)
                .padAll(16)
                .borderWidth(1)
                .borderColor(dark ? 0xFF383838 : 0xFFE5E5E5)
                .build());
        store.setStyle(PLAIN_SLOT, Style.builder()
                .bgOpa(0)
                .borderWidth(0)
                .padAll(0)
                .radius(0)
                .build());
        store.setStyle(PAGE_HEADER_SLOT, Style.builder()
                .bgOpa(0)
                .borderWidth(0)
                .radius(0)
                .padLeft(28).padRight(28).padTop(22).padBottom(12)
                .build());
        store.setStyle(PAGE_BODY_SLOT, Style.builder()
                .bgOpa(0)
                .borderWidth(0)
                .radius(0)
                .padLeft(28).padRight(28).padTop(6).padBottom(28)
                .build());
    }

    // --- Chrome-free Fluent layout primitives ---

    public static El vstack(int gap) {
        return El.column(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize()).scrollable(false).scrollbarMode(0);
    }

    public static El hstack(int gap) {
        return El.row(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize()).scrollable(false).scrollbarMode(0);
    }

    public static El card(int gap) {
        return El.column(gap).style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0);
    }

    /** Large Windows 11 Settings page title (28px). */
    public static El pageTitle(String text, Theme t) {
        return El.label().text(text).textColor(t.text)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(28, 0, 0, 0));
    }

    /** Section sub-header (e.g., "Related settings", "Audio"). */
    public static El groupHeader(String text, Theme t) {
        return El.label().text(text).textColor(t.text)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0));
    }

    /** Standard Win11 Settings single-row card: title + subtitle on left, control on right. */
    public static El settingCard(String key, String title, String subtitle, El control) {
        Theme t = ThemeScope.current();
        return El.row(12).key(key).style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        vstack(2).flexGrow(1).children(
                                El.label().text(title).textColor(t.text),
                                El.label().text(subtitle).textColor(secondaryText(t))
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        control);
    }
}
