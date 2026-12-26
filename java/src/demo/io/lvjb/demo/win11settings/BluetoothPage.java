package io.lvjb.demo.win11settings;

import io.lvjb.demo.win11settings.SettingsState.BtDevice;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.util.ArrayList;
import java.util.List;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Bluetooth & devices page:
 * Master toggle, "+ Add device" action, and keyed paired-device list with
 * battery indicator bars and deferred fade-out exit transitions.
 */
public final class BluetoothPage {

    private BluetoothPage() {}

    public static El render(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        boolean btOn = state.btEnabled.get();

        List<El> rows = new ArrayList<>();
        for (BtDevice d : state.btDevices.get()) {
            boolean active = btOn && d.connected;
            rows.add(El.row(12).key("bt-" + d.id).style(CARD_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .transition(ANIM_EXIT)
                    .children(
                            El.led().width(10).height(10)
                                    .prop(PropId.LED_COLOR, Color.of(active ? 0xFF4CAF50 : 0xFF6B7280))
                                    .prop(PropId.BRIGHTNESS, active ? 230 : 120),
                            vstack(2).flexGrow(1).children(
                                    El.label().text(d.name).textColor(t.text),
                                    El.label().text(d.kind + " • " + (active ? "Connected" : "Paired"))
                                            .textColor(secondaryText(t))
                                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                            vstack(2).width(74).children(
                                    El.label().text(d.battery + "%").textColor(secondaryText(t))
                                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                                    El.bar().width(70).height(6).minValue(0).maxValue(100).value(d.battery)),
                            El.button().height(30).padAll(6)
                                    .bgColor(active ? 0xFF4B5563 : accent)
                                    .onClicked(() -> state.toggleBtDevice(d.id))
                                    .children(El.label().text(active ? "Disconnect" : "Connect").textColor(0xFFFFFFFF)),
                            El.button().height(30).padAll(6).bgColor(0xFFC42B1C)
                                    .onClicked(() -> state.requestRemoveBtDevice(d))
                                    .children(El.label().text("Remove").textColor(0xFFFFFFFF))));
        }

        return vstack(14).key("pg-bluetooth").width(Layout.pct(100)).children(
                hstack(12).key("bt-top").width(Layout.pct(100)).children(
                        settingCard("bt-master", "Bluetooth",
                                btOn ? "Discoverable as " + state.pcName.get() : "Bluetooth is turned off",
                                El.switchBox(state.btEnabled)).flexGrow(1),
                        El.button().key("bt-add").width(150).height(62).bgColor(accent).radius(6)
                                .onClicked(state::addBtDevice)
                                .children(El.label().text("+ Add device").textColor(0xFFFFFFFF))),
                groupHeader("Paired devices (" + state.btDevices.get().size() + ")", t).key("bt-hdr"),
                El.when(rows.isEmpty(), () ->
                        El.label().key("bt-empty").text("No Bluetooth devices paired.").textColor(secondaryText(t))),
                El.when(!rows.isEmpty(), () ->
                        vstack(8).key("bt-list").width(Layout.pct(100))
                                .children(rows.toArray(new El[0]))));
    }
}
