package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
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
 * Windows 11 Fluent Design 2 tokens, Light &amp; Dark adaptive accent palettes,
 * shared {@link StyleSlot}s, motion policies, and reusable setting-card blocks.
 */
public final class FluentTheme {

    public static final Theme WIN11_LIGHT = new Theme("win11-light", 0xFFF3F3F3, 0xFF1A1A1A, 0xFF0067C0);
    public static final Theme WIN11_DARK  = new Theme("win11-dark",  0xFF1A2029, 0xFFFFFFFF, 0xFF60CDFF);

    /** Fluent 2 Light-mode accent colors (WCAG AA contrast on white/light Mica). */
    public static final int[] ACCENTS = {
            0xFF0067C0, // Windows Blue
            0xFF0078D4, // Fluent Azure
            0xFF008272, // Teal
            0xFF8764B8, // Iris Purple
            0xFFE3008C, // Rose
            0xFFCA5010  // Amber
    };

    /** Fluent 2 Dark-mode pastel-shifted accents (WCAG AA contrast on #202020/#2B2B2B). */
    public static final int[] ACCENTS_DARK = {
            0xFF60CDFF, // Windows Blue (Dark)
            0xFF4CC2FF, // Fluent Azure (Dark)
            0xFF4ED9C8, // Teal (Dark)
            0xFFB4A0FF, // Iris Purple (Dark)
            0xFFFF7EB6, // Rose (Dark)
            0xFFFFB36B  // Amber (Dark)
    };

    public static final String[] ACCENT_NAMES = {
            "Windows Blue", "Azure", "Teal", "Iris", "Rose", "Amber"
    };

    // Verified LVGL 9.6.1 built-in symbol glyphs for left navigation rail & cards
    public static final String SYM_HOME     = "\uF015";
    public static final String SYM_SYSTEM   = "\uF013";
    public static final String SYM_BT       = "\uF293";
    public static final String SYM_WIFI     = "\uF1EB";
    public static final String SYM_PERS     = "\uF043";
    public static final String SYM_ACCOUNTS = "\uF0E0";
    public static final String SYM_TIME     = "\uF079";
    public static final String SYM_ACCESS   = "\uF06E";
    public static final String SYM_PRIVACY  = "\uF00C";
    public static final String SYM_UPDATE   = "\uF021";
    public static final String SYM_KEY      = "\uF11C";
    public static final String SYM_GPS      = "\uF124";
    public static final String SYM_AUDIO    = "\uF028";
    public static final String SYM_WARN     = "\uF071";
    public static final String SYM_BACK     = "\uF053";
    public static final String SYM_BELL     = "\uF0F3";
    public static final String SYM_POWER    = "\uF011";
    public static final String SYM_DRIVE    = "\uF01C";
    public static final String SYM_IMAGE    = "\uF03E";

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

    /** Modal dialog entrance fade (applied to centered surface card). */
    public static final byte[] ANIM_DIALOG_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 160)
            .build();

    /** Fluent Touch Keyboard slide-up + fade-in entrance. */
    public static final byte[] ANIM_KB_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 160)
            .add(0, PropId.Y, Transition.Curve.EASE_OUT, 42, 0, 180)
            .build();

    private FluentTheme() {}

    public static boolean isDark(Theme t) {
        return t == WIN11_DARK;
    }

    /** Mode-adaptive Fluent 2 accent color (lighter pastel in Dark mode). */
    public static int accent(SettingsState state) {
        int idx = state.accentIdx.get();
        return state.darkMode.get() ? ACCENTS_DARK[idx] : ACCENTS[idx];
    }

    /** High-contrast foreground text on an accent-filled button (black on dark-mode pastel accents). */
    public static int onAccent(Theme t) {
        return isDark(t) ? 0xFF141414 : 0xFFFFFFFF;
    }

    public static int secondaryText(Theme t) {
        return isDark(t) ? 0xFFA5B0BE : 0xFF5F5F5F;
    }

    public static int navHoverBg(Theme t) {
        return isDark(t) ? 0xFF28303B : 0xFFE9E9E9;
    }

    public static int subtleFill(Theme t) {
        return isDark(t) ? 0xFF2B3340 : 0xFFFBFBFB;
    }

    public static int inputBg(Theme t) {
        return isDark(t) ? 0xFF252C36 : 0xFFFFFFFF;
    }

    public static int dividerColor(Theme t) {
        return isDark(t) ? 0xFF2E3642 : 0xFFE5E5E5;
    }

    /** O(1) theme + shared Fluent card style update. */
    public static void apply(StateStore store, int accent, boolean dark) {
        store.setTheme(accent, 0xFFC42B1C, dark, 14);
        store.setStyle(CARD_SLOT, Style.builder()
                .bgColor(dark ? 0xFF232A34 : 0xFFFFFFFF)
                .radius(6)
                .padAll(16)
                .borderWidth(1)
                .borderColor(dark ? 0xFF2E3642 : 0xFFE5E5E5)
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

    // --- Chrome-free Fluent layout primitives (non-clickable so they never swallow parent clicks) ---

    public static El vstack(int gap) {
        return El.column(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0);
    }

    public static El hstack(int gap) {
        return El.row(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0);
    }

    public static El card(int gap) {
        return El.column(gap).style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0);
    }

    /** Centered Fluent primary accent button (content-wrapped, proper Light/Dark text contrast). */
    public static El primaryBtn(String text, int accent, El.Handler onClick, Theme t) {
        return El.row(0).width(Layout.contentSize()).height(34).padAll(10).radius(5)
                .bgColor(accent).borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(text).textColor(onAccent(t)));
    }

    /** Centered Fluent secondary neutral button (subtle surface + 1px border). */
    public static El secondaryBtn(String text, int textColor, El.Handler onClick, Theme t) {
        return El.row(0).width(Layout.contentSize()).height(34).padAll(10).radius(5)
                .bgColor(subtleFill(t)).borderWidth(1)
                .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .prop(PropId.CLICKABLE, 1)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(text).textColor(textColor));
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

    /** Standard Win11 Settings drill-in navigation card (icon + title + subtitle + right '>' chevron). */
    public static El navCard(String key, String icon, int iconColor, String title, String subtitle,
                             El.Handler onClick) {
        Theme t = ThemeScope.current();
        return El.row(14).key(key).style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 1)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.label().text(icon).textColor(iconColor).width(22),
                        vstack(2).flexGrow(1).children(
                                El.label().text(title).textColor(t.text),
                                El.label().text(subtitle).textColor(secondaryText(t))
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        El.label().text(">").textColor(secondaryText(t)));
    }

    /** Subtle 1px horizontal divider inside cards. */
    public static El divider(Theme t) {
        return El.box().width(Layout.pct(100)).height(1).padAll(0).radius(0).borderWidth(0)
                .prop(PropId.CLICKABLE, 0).bgColor(dividerColor(t));
    }
}
