package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Personalization page:
 * Live Canvas Win11 desktop preview, Dark/Light mode toggle, Fluent accent
 * color swatch grid (with {@code applyIf} + {@code VT_UNSET} selection ring),
 * and Transparency effects toggle.
 */
public final class PersonalizationPage {

    private PersonalizationPage() {}

    public static El render(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        boolean dark = isDark(t);

        boolean trans = state.transparency.get();
        int[] palette = dark ? ACCENTS_DARK : ACCENTS;
        El[] swatches = new El[palette.length];
        for (int i = 0; i < palette.length; i++) {
            final int idx = i;
            boolean picked = state.accentIdx.get() == i;
            swatches[i] = El.button().key("w11-acc-" + i)
                    .width(42).height(42).radius(6)
                    .bgColor(palette[i])
                    .borderWidth(3).prop(PropId.BORDER_COLOR, Color.of(picked ? t.text : palette[i]))
                    .onClicked(() -> state.accentIdx.set(idx));
        }

        return vstack(14).key("pg-personalization").width(Layout.pct(100)).children(
                // Live Windows 11 Desktop Preview Card
                card(10).key("pers-preview-card").children(
                        hstack(16).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.canvas().width(220).height(132).draw((g, sz) -> {
                                    int top = dark ? 0xFF0B1E36 : 0xFF91C8FF;
                                    int bot = dark ? 0xFF1A1038 : 0xFFE3C6FF;
                                    g.fillRoundRect(0, 0, sz.w, sz.h, 8,
                                            Brush.linear(0, 0, sz.w, sz.h, Brush.stop(top, 0), Brush.stop(bot, 255)));
                                    // Bloom backdrop
                                    g.fillCircle(sz.w * 0.35f, sz.h * 0.42f, 34,
                                            Brush.solid((accent & 0x00FFFFFF) | 0xAA000000));
                                    // Miniature app window (reflects Transparency effects toggle)
                                    int winAlpha = trans ? 0xCC000000 : 0xFF000000;
                                    int winBg = (dark ? 0x002B2B2B : 0x00FFFFFF) | winAlpha;
                                    g.fillRoundRect(64, 18, 134, 82, 6, Brush.solid(winBg));
                                    g.drawRoundRect(64, 18, 134, 82, 6, new Stroke(1, dividerColor(t)));
                                    // Mini accent button inside preview window
                                    g.fillRoundRect(76, 72, 48, 16, 4, Brush.solid(accent));
                                    g.fillRoundRect(76, 32, 74, 8, 3, Brush.solid(dark ? 0xFF606060 : 0xFFD0D5DD));
                                    g.fillRoundRect(76, 46, 102, 6, 3, Brush.solid(dark ? 0xFF454545 : 0xFFE5E7EB));
                                    // Centered Win11 taskbar
                                    int tbAlpha = trans ? 0xCC000000 : 0xFF000000;
                                    g.fillRoundRect(46, sz.h - 16, sz.w - 92, 12, 4,
                                            Brush.solid((dark ? 0x001F1F1F : 0x00F3F3F3) | tbAlpha));
                                    g.fillRoundRect(sz.w / 2f - 18, sz.h - 13, 8, 6, 2, Brush.solid(accent));
                                    g.fillRoundRect(sz.w / 2f - 5,  sz.h - 13, 8, 6, 2, Brush.solid(0xFF4CAF50));
                                    g.fillRoundRect(sz.w / 2f + 8,  sz.h - 13, 8, 6, 2, Brush.solid(0xFFFFB900));
                                }),
                                vstack(4).flexGrow(1).children(
                                        groupHeader("Current Theme", t),
                                        El.label().text((dark ? "Windows Dark" : "Windows Light")
                                                        + " • " + ACCENT_NAMES[state.accentIdx.get()])
                                                .textColor(accent),
                                        El.label().text("Changes apply instantly across all pages via StateStore.setTheme and ThemeScope.")
                                                .textColor(secondaryText(t))
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))))),

                settingCard("pers-mode", "Dark mode",
                        dark ? "Dark surfaces with Mica-inspired contrast" : "Light surfaces with subtle neutral backdrop",
                        El.switchBox(state.darkMode)),

                card(10).key("pers-accents").children(
                        groupHeader("Accent color", t),
                        hstack(10).width(Layout.pct(100)).children(swatches)),

                settingCard("pers-trans", "Transparency effects",
                        trans ? "Windows and taskbar appear translucent (Mica / Acrylic)" : "Solid opaque surfaces enabled",
                        El.switchBox(state.transparency)));
    }
}
