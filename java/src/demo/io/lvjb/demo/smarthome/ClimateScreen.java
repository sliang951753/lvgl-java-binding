package io.lvjb.demo.smarthome;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Forms;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.Effects;
import io.lvjb.ui.El;
import io.lvjb.ui.Remember;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.smarthome.AppTheme.*;

/**
 * Screen 3 — Climate Control: interactive {@link El#arc} thermostat,
 * {@link El#dropdown} zone selector, animated {@link El#bar} humidity meter,
 * {@link Remember#rememberValue} comfort badge, and {@link Effects#disposableEffect}
 * screen lifecycle tracking.
 */
public final class ClimateScreen {

    private ClimateScreen() {}

    public static El render(AppState state, int accent) {
        return El.scope("scr-climate", () -> {
            Theme t = ThemeScope.current();
            int temp = state.targetTemp.get();
            int hum = state.humidity.get();

            Effects.disposableEffect(() -> {
                state.lifecycleLog.add("climate-enter");
                return () -> state.lifecycleLog.add("climate-leave");
            });

            String comfort = Remember.rememberValue(temp, () ->
                    temp < 20 ? "Cool" : temp <= 24 ? "Comfort Zone" : "Warm");

            return vstack(14).width(Layout.pct(100)).children(
                    heading("Climate Control", t),
                    card(16).children(
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Zone").textColor(mutedOf(t)),
                                    El.dropdown().width(180)
                                            .prop(PropId.OPTIONS, Forms.options("Living Room", "Bedroom", "Studio", "Kitchen"))
                                            .prop(PropId.SELECTED, state.climateZone.get())
                                            .onValueChanged(state::selectZone)),
                            hstack(24).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.arc(state.targetTemp).width(150).height(150)
                                            .minValue(16).maxValue(30),
                                    vstack(10).flexGrow(1).children(
                                            El.label().text(temp + " C").textColor(accent)
                                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(28, 0, 0, 0)),
                                            El.label().text(comfort).textColor(mutedOf(t)),
                                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                                    El.label().text("Eco Mode").textColor(t.text),
                                                    El.switchBox(state.ecoMode))))),
                    // Animated humidity bar (smoothly transitions when zone changes)
                    card(8).children(
                            hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Ambient Humidity").textColor(t.text).flexGrow(1),
                                    El.label().text(hum + "%").textColor(accent)),
                            El.bar().width(Layout.pct(100)).height(12)
                                    .minValue(0).maxValue(100)
                                    .transition(ANIM_VALUE)
                                    .value(hum)));
        });
    }
}
