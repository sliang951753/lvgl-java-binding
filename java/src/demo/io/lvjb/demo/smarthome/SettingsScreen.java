package io.lvjb.demo.smarthome;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.smarthome.AppTheme.*;

/**
 * Screen 5 — Settings: Light/Dark theme switch, animated accent swatches
 * ({@code applyIf} + {@code LVJB_VT_UNSET}), and a skippable {@link El#scope}
 * memoized "About" card.
 */
public final class SettingsScreen {

    private SettingsScreen() {}

    public static El render(AppState state) {
        Theme t = ThemeScope.current();
        El[] swatches = new El[ACCENTS.length];
        for (int i = 0; i < ACCENTS.length; i++) {
            final int idx = i;
            boolean picked = state.accentIdx.get() == i;
            swatches[i] = El.button().key("acc-" + i)
                    .width(36).height(36).radius(18)
                    .bgColor(ACCENTS[i])
                    .applyIf(picked, e -> e.borderWidth(3).prop(PropId.BORDER_COLOR, Color.of(t.text)))
                    .onClicked(() -> state.accentIdx.set(idx));
        }

        return vstack(14).key("scr-settings").width(Layout.pct(100)).children(
                heading("Settings", t).key("set-title"),
                card(12).key("set-card").children(
                        hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.label().text("Dark Mode").textColor(t.text).flexGrow(1),
                                El.switchBox(state.darkMode)),
                        hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.label().text("Accent").textColor(t.text).flexGrow(1),
                                hstack(8).width(Layout.contentSize()).children(swatches))),
                // Skippable El.memo: only re-runs when ThemeScope changes
                El.scope("set-about", "v1", () -> {
                    state.aboutMemoRenders.incrementAndGet();
                    Theme cur = ThemeScope.current();
                    return card(4).children(
                            El.label().text("About SmartHome").textColor(cur.text)
                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0)),
                            El.label().text("Declarative Java + LVGL 9.6.1 (zero AWT, java.base only)")
                                    .textColor(mutedOf(cur)));
                }));
    }
}
