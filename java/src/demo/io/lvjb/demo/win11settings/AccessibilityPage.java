package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Forms;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Accessibility page:
 * Grouped identically to Windows 11 Settings: Vision (Text size slider with
 * live preview, Visual effects, Contrast themes), Hearing (Mono audio, Live
 * captions), and Interaction (Sticky Keys, Filter Keys).
 */
public final class AccessibilityPage {

    private AccessibilityPage() {}

    public static El render(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        int pct = state.textScalePct.get();
        int previewPx = pct >= 140 ? 20 : (pct >= 120 ? 18 : (pct >= 110 ? 16 : 14));

        return vstack(12).key("pg-accessibility").width(Layout.pct(100)).children(
                // --- Vision ---
                groupHeader("Vision", t).key("acc-vis-hdr"),
                card(10).key("acc-text-size").children(
                        groupHeader("Text size", t),
                        El.box().width(Layout.pct(100)).height(52).padAll(12).radius(6)
                                .bgColor(subtleFill(t)).borderWidth(1)
                                .prop(PropId.BORDER_COLOR, io.lvjb.runtime.Color.of(dividerColor(t)))
                                .prop(PropId.CLICKABLE, 0)
                                .scrollable(false).scrollbarMode(0)
                                .children(El.label().text("Text size preview (" + pct + "%) — The quick brown fox")
                                        .textColor(t.text)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(previewPx, 0, 0, 0))),
                        hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.label().text("100%").textColor(secondaryText(t)).width(40),
                                El.slider(state.textScalePct).flexGrow(1).minValue(100).maxValue(150),
                                El.label().text(pct + "%").textColor(accent).width(44))),
                settingCard("acc-scrollbars", "Always show scrollbars",
                        "Keep scrollbars visible instead of auto-hiding",
                        El.switchBox(state.alwaysShowScrollbars)),
                settingCard("acc-trans", "Transparency effects",
                        "Synced with Personalization • Mica & Acrylic surfaces",
                        El.switchBox(state.transparency)),
                settingCard("acc-anim", "Animation effects",
                        "Enable smooth page transitions and micro-animations",
                        El.switchBox(state.animationEffects)),
                settingCard("acc-contrast", "Contrast themes",
                        "Color themes for low vision and light sensitivity",
                        El.dropdown(state.contrastThemeIdx).width(180)
                                .prop(PropId.OPTIONS, Forms.options("None", "Aquatic", "Desert", "Dusk", "Night sky"))),

                // --- Hearing ---
                groupHeader("Hearing", t).key("acc-hear-hdr"),
                settingCard("acc-mono", "Mono audio",
                        "Combine left and right audio channels into one",
                        El.switchBox(state.monoAudio)),
                settingCard("acc-captions", "Live captions",
                        "Automatically transcribe spoken audio on screen",
                        El.switchBox(state.liveCaptions)),

                // --- Interaction ---
                groupHeader("Interaction", t).key("acc-int-hdr"),
                settingCard("acc-sticky", "Sticky keys",
                        "Press one key at a time for keyboard shortcuts (Ctrl, Alt, Shift)",
                        El.switchBox(state.stickyKeys)),
                settingCard("acc-filter", "Filter keys",
                        "Ignore brief or repeated keystrokes",
                        El.switchBox(state.filterKeys)));
    }
}
