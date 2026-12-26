package io.lvjb.demo.smarthome;

import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Style;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.StyleSlot;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;

/**
 * Shared visual tokens, LVGL {@link StyleSlot}s, reusable animation policies,
 * and chrome-free layout helpers for SmartHomeApp.
 */
public final class AppTheme {

    public static final int[] ACCENTS = {
            0xFF2196F3, // Blue
            0xFF009688, // Teal
            0xFF7C4DFF, // Deep Purple
            0xFFFF7043  // Coral
    };

    public static final StyleSlot CARD_SLOT = StyleSlot.of("sh-card");
    public static final StyleSlot NAV_BTN_SLOT = StyleSlot.of("sh-nav-btn");
    public static final StyleSlot PLAIN_SLOT = StyleSlot.of("sh-plain");

    // --- Declarative animation policies (reused across screens) ---
    public static final byte[] ANIM_VALUE = Transition.of(PropId.VALUE, 350, Transition.Curve.EASE_OUT);
    public static final byte[] ANIM_BG = Transition.of(PropId.BG_COLOR, 180, Transition.Curve.EASE_OUT);
    public static final byte[] ANIM_BORDER = Transition.of(PropId.BORDER_COLOR, 220, Transition.Curve.EASE_OUT);
    public static final byte[] ANIM_EXIT_FADE = Transition.of(PropId.OPA, 180, Transition.Curve.EASE_OUT);

    /** Page enter timeline: fade in (0 -> 255) + gentle slide up (18 -> 0). */
    public static final byte[] ANIM_PAGE_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 240)
            .add(0, PropId.Y, Transition.Curve.EASE_OUT, 18, 0, 240)
            .build();
    /** Page exit policy: fade out over 180ms while the incoming page enters. */
    public static final byte[] ANIM_PAGE_EXIT = Transition.of(PropId.OPA, 180, Transition.Curve.EASE_OUT);

    private AppTheme() {}

    public static int accent(AppState state) {
        return ACCENTS[state.accentIdx.get()];
    }

    public static int mutedOf(Theme t) {
        return t == Theme.DARK ? 0xFF9AA3B2 : 0xFF6B7280;
    }

    /** O(1) theme + shared style update (idempotent by value). */
    public static void apply(StateStore store, int accent, boolean dark) {
        store.setTheme(accent, 0xFFE53935, dark, 14);
        store.setStyle(CARD_SLOT, Style.builder()
                .bgColor(dark ? 0xFF262A36 : 0xFFFFFFFF)
                .radius(10)
                .padAll(14)
                .borderWidth(1)
                .borderColor(dark ? 0xFF333742 : 0xFFE0E4EC)
                .build());
        store.setStyle(NAV_BTN_SLOT, Style.builder()
                .radius(8)
                .padAll(10)
                .build());
        store.setStyle(PLAIN_SLOT, Style.builder()
                .bgOpa(0)
                .borderWidth(0)
                .padAll(0)
                .radius(0)
                .build());
    }

    /** Chrome-free vertical flex container sized to its content. */
    public static El vstack(int gap) {
        return El.column(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize()).scrollable(false).scrollbarMode(0);
    }

    /** Chrome-free horizontal flex container sized to its content. */
    public static El hstack(int gap) {
        return El.row(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize()).scrollable(false).scrollbarMode(0);
    }

    /** Card container with shared style and content-hugging height. */
    public static El card(int gap) {
        return El.column(gap).style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0);
    }

    /** Screen heading label. */
    public static El heading(String text, Theme t) {
        return El.label().text(text).textColor(t.text)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0));
    }
}
