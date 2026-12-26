package io.lvjb.demo.smarthome;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Remember;
import io.lvjb.ui.State;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;
import io.lvjb.ui.draw.Stroke;
import io.lvjb.ui.draw.TextStyle;

import java.util.ArrayList;
import java.util.List;

import static io.lvjb.demo.smarthome.AppTheme.*;

/**
 * Screen 1 — Overview: KPI summary cards, animated {@link El#bar} power meter,
 * isolated {@link El#scope} live {@link El#canvas} gauge + {@link El#led}, and
 * expandable device cards with component-local {@link Remember} state.
 */
public final class OverviewScreen {

    private OverviewScreen() {}

    public static El render(AppState state, int accent) {
        Theme t = ThemeScope.current();
        El kpiLabel = El.label().textColor(mutedOf(t)).freeze();
        El kpiVal = El.label().textColor(t.text)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(24, 0, 0, 0)).freeze();

        List<El> deviceCards = new ArrayList<>();
        for (AppState.Device d : state.devices) {
            deviceCards.add(deviceCard(d, accent));
        }

        return vstack(14).key("scr-overview").width(Layout.pct(100)).children(
                heading("Home Overview", t).key("ov-title"),
                // Top KPI row + isolated live Canvas gauge
                hstack(12).key("ov-kpis").width(Layout.pct(100)).children(
                        El.column(6).key("kpi-active").style(CARD_SLOT).flexGrow(1).height(104)
                                .scrollable(false).scrollbarMode(0).children(
                                        kpiLabel.text("Active Devices"),
                                        kpiVal.text(state.activeDevices.get() + " / " + state.devices.size())),
                        El.column(6).key("kpi-watts").style(CARD_SLOT).flexGrow(1).height(104)
                                .scrollable(false).scrollbarMode(0).children(
                                        kpiLabel.text("Power Draw"),
                                        kpiVal.text(state.totalWatts.get() + " W"),
                                        // Smoothly animated bar converging on derived powerPercent
                                        El.bar().width(Layout.pct(100)).height(8)
                                                .minValue(0).maxValue(100)
                                                .transition(ANIM_VALUE)
                                                .value(state.powerPercent.get())),
                        // Isolated scope: liveGridLoad ticks never re-render the root!
                        El.scope("kpi-gauge", () -> liveGaugeCard(state.liveGridLoad, accent))),
                // Expandable device cards
                vstack(10).key("ov-devices").width(Layout.pct(100))
                        .children(deviceCards.toArray(new El[0])));
    }

    private static El liveGaugeCard(State<Integer> liveGridLoad, int accent) {
        Theme t = ThemeScope.current();
        int pct = liveGridLoad.get();
        int ledColor = pct > 55 ? 0xFFFF9800 : 0xFF4CAF50;
        return El.row(10).style(CARD_SLOT).width(214).height(104)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.canvas().width(64).height(64).draw((g, sz) -> {
                            float cx = sz.w / 2f, cy = sz.h / 2f, r = 24f;
                            g.drawArc(cx, cy, r, 135, 405, new Stroke(6, 0xFF404854));
                            float sweep = 270f * Math.max(0, Math.min(100, pct)) / 100f;
                            g.drawArc(cx, cy, r, 135, 135 + sweep, new Stroke(6, accent));
                            g.drawText(pct + "%", cx - 14, cy - 8, TextStyle.builtin(12, t.text));
                        }),
                        vstack(4).flexGrow(1).children(
                                hstack(6).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                        El.led().width(10).height(10)
                                                .prop(PropId.LED_COLOR, Color.of(ledColor))
                                                .prop(PropId.BRIGHTNESS, 230),
                                        El.label().text("Grid Load").textColor(mutedOf(t))),
                                El.label().text(pct + "% live").textColor(t.text)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(16, 0, 0, 0))));
    }

    private static El deviceCard(AppState.Device d, int accent) {
        return El.scope("dev-" + d.id, () -> {
            Theme t = ThemeScope.current();
            State<Boolean> expanded = Remember.remember(() -> State.of(false));
            boolean isOn = d.on.get();
            return card(8)
                    .transition(ANIM_BORDER)
                    .applyIf(isOn, e -> e.prop(PropId.BORDER_COLOR, Color.of(accent)))
                    .children(
                            hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().key("nm-" + d.id).text(d.name).textColor(t.text).flexGrow(1),
                                    El.label().key("wt-" + d.id).text(d.currentWatts() + " W").textColor(mutedOf(t)),
                                    El.button().key("exp-" + d.id).height(28).padAll(6)
                                            .onClicked(() -> expanded.set(!expanded.get()))
                                            .children(El.label().text(expanded.get() ? "Hide" : "Tune")),
                                    El.switchBox(d.on).key("sw-" + d.id)),
                            El.when(expanded.get(), () ->
                                    hstack(12).width(Layout.pct(100))
                                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                            .children(
                                                    El.label().text("Level " + d.level.get() + "%")
                                                            .textColor(mutedOf(t)).width(84),
                                                    El.slider(d.level).flexGrow(1).minValue(0).maxValue(100))));
        });
    }
}
