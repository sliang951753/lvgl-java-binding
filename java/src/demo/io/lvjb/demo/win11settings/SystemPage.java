package io.lvjb.demo.win11settings;

import io.lvjb.demo.win11settings.SettingsState.Section;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.Forms;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Remember;
import io.lvjb.ui.State;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — System page (modeled on the Windows 11 24H2 reference):
 * Top device banner (monitor-framed Bloom wallpaper, PC name, Rename link, and
 * Windows Update quick status) followed by tightly-spaced icon-prefixed setting
 * cards (Display, Sound, Notifications, Power &amp; battery, Storage).
 */
public final class SystemPage {

    private SystemPage() {}

    public static El render(SettingsState state, int accent) {
        return render(state, accent, 740);
    }

    public static El render(SettingsState state, int accent, int contentW) {
        Theme t = ThemeScope.current();
        return vstack(8).key("pg-system").width(Layout.pct(100)).children(
                deviceBanner(state, accent, t),
                displayCard(state),
                soundCard(state),
                notificationsCard(state),
                powerCard(state),
                storageCard(accent, contentW));
    }

    /** Authentic Windows 11 System top banner: monitor wallpaper + PC name/Rename + Windows Update badge. */
    private static El deviceBanner(SettingsState state, int accent, Theme t) {
        boolean dark = isDark(t);
        return hstack(16).key("sys-banner").width(Layout.pct(100))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        // Monitor-framed Windows 11 Bloom wallpaper thumbnail
                        El.canvas().key("sys-wall").width(116).height(72).draw((g, sz) -> {
                            // Monitor bezel
                            g.fillRoundRect(0, 0, sz.w, sz.h, 6, Brush.solid(0xFF0B0E14));
                            // Screen wallpaper
                            int top = dark ? 0xFF60B5FF : 0xFF8EC5FC;
                            int bot = dark ? 0xFF1A4B9C : 0xFF3B82F6;
                            g.fillRoundRect(3, 3, sz.w - 6, sz.h - 6, 4,
                                    Brush.linear(3, 3, sz.w - 3, sz.h - 3, Brush.stop(top, 0), Brush.stop(bot, 255)));
                            // Win11 Bloom petals
                            g.fillCircle(sz.w * 0.56f, sz.h * 0.54f, 22, Brush.solid(0xCC0A4FD6));
                            g.fillCircle(sz.w * 0.48f, sz.h * 0.48f, 16, Brush.solid(0xBB38BDF8));
                            g.fillCircle(sz.w * 0.52f, sz.h * 0.58f, 11, Brush.solid(0xDD1D4ED8));
                            g.drawRoundRect(0, 0, sz.w, sz.h, 6, new Stroke(1.5f, 0xFF334155));
                        }),
                        vstack(3).key("sys-pc-info").flexGrow(1).children(
                                El.label().text(state.pcName.get()).textColor(t.text)
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                                El.label().text("Windows 11 Pro • 24H2").textColor(secondaryText(t)),
                                El.row(0).style(PLAIN_SLOT).width(Layout.contentSize()).height(Layout.contentSize())
                                        .prop(PropId.CLICKABLE, 1)
                                        .scrollable(false).scrollbarMode(0)
                                        .onClicked(state::openRenameDialog)
                                        .children(El.label().text("Rename").textColor(accent)
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(14, 0, 0, 0)))),
                        // Right-side Windows Update quick status (matches Win11 System header)
                        El.row(12).key("sys-upd-badge").style(PLAIN_SLOT)
                                .width(230).height(Layout.contentSize()).padAll(8).radius(6)
                                .prop(PropId.CLICKABLE, 1)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(() -> state.selectSection(Section.UPDATE))
                                .children(
                                        El.box().width(28).height(28).radius(14).padAll(0).borderWidth(0)
                                                .bgColor(0xFF0EA5E9).prop(PropId.CLICKABLE, 0)
                                                .scrollable(false).scrollbarMode(0)
                                                .children(El.label().text(SYM_UPDATE).textColor(0xFFFFFFFF)
                                                        .align(LvAlign.CENTER)),
                                        vstack(2).flexGrow(1).children(
                                                El.label().text("Windows Update").textColor(t.text),
                                                El.label().text(state.lastChecked.get()).textColor(secondaryText(t))
                                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)))));
    }

    private static El displayCard(SettingsState state) {
        return El.scope("sys-display", () -> {
            Theme t = ThemeScope.current();
            State<Boolean> open = Remember.remember(() -> State.of(false));
            return card(12).children(
                    El.row(14).width(Layout.pct(100)).height(Layout.contentSize()).padAll(0)
                            .style(PLAIN_SLOT).prop(PropId.CLICKABLE, 1)
                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                            .scrollable(false).scrollbarMode(0)
                            .onClicked(() -> open.set(!open.get()))
                            .children(
                                    El.label().text(SYM_IMAGE).textColor(secondaryText(t)).width(22),
                                    vstack(2).flexGrow(1).children(
                                            groupHeader("Display", t),
                                            El.label().text("Monitors, brightness (" + state.brightness.get()
                                                            + "%), night light " + (state.nightLight.get() ? "On" : "Off"))
                                                    .textColor(secondaryText(t))
                                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                    El.label().text(open.get() ? "v" : ">").textColor(secondaryText(t))),
                    El.when(open.get(), () -> divider(t)),
                    El.when(open.get(), () -> vstack(10).width(Layout.pct(100)).children(
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Brightness").textColor(t.text).width(140),
                                    El.slider(state.brightness).flexGrow(1).minValue(5).maxValue(100),
                                    El.label().text(state.brightness.get() + "%").textColor(secondaryText(t)).width(44)),
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Night light").textColor(t.text).flexGrow(1),
                                    El.switchBox(state.nightLight)),
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Scale").textColor(t.text).flexGrow(1),
                                    El.dropdown(state.scaleIdx).width(160)
                                            .prop(PropId.OPTIONS, Forms.options("100%", "125% (Rec.)", "150%", "175%"))),
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Display resolution").textColor(t.text).flexGrow(1),
                                    El.dropdown(state.resolutionIdx).width(160)
                                            .prop(PropId.OPTIONS, Forms.options("1920 x 1080", "2560 x 1440", "3840 x 2160"))))));
        });
    }

    private static El soundCard(SettingsState state) {
        return El.scope("sys-sound", () -> {
            Theme t = ThemeScope.current();
            State<Boolean> open = Remember.remember(() -> State.of(false));
            boolean effectivelyMuted = state.muted.get() || state.volume.get() == 0;
            return card(12).children(
                    El.row(14).width(Layout.pct(100)).height(Layout.contentSize()).padAll(0)
                            .style(PLAIN_SLOT).prop(PropId.CLICKABLE, 1)
                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                            .scrollable(false).scrollbarMode(0)
                            .onClicked(() -> open.set(!open.get()))
                            .children(
                                    El.label().text(SYM_AUDIO).textColor(secondaryText(t)).width(22),
                                    vstack(2).flexGrow(1).children(
                                            groupHeader("Sound", t),
                                            El.label().text("Volume levels (" + (effectivelyMuted ? "Muted" : state.volume.get() + "%")
                                                            + "), output, input, sound devices")
                                                    .textColor(secondaryText(t))
                                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                    El.label().text(open.get() ? "v" : ">").textColor(secondaryText(t))),
                    El.when(open.get(), () -> divider(t)),
                    El.when(open.get(), () -> vstack(10).width(Layout.pct(100)).children(
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Volume").textColor(t.text).width(140),
                                    El.slider().flexGrow(1).minValue(0).maxValue(100)
                                            .value(state.muted.get() ? 0 : state.volume.get())
                                            .onValueChanged(v -> {
                                                state.volume.set(v);
                                                if (v > 0 && state.muted.peek()) state.muted.set(false);
                                            }),
                                    El.label().text(effectivelyMuted ? "Muted" : state.volume.get() + "%")
                                            .textColor(secondaryText(t)).width(48)),
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Mute audio").textColor(t.text).flexGrow(1),
                                    El.switchBox(state.muted)),
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Output device").textColor(t.text).flexGrow(1),
                                    El.dropdown(state.audioOutIdx).width(200)
                                            .prop(PropId.OPTIONS, Forms.options("Speakers (Realtek)", "Headphones (USB-C)", "HDMI Monitor"))))));
        });
    }

    private static El notificationsCard(SettingsState state) {
        Theme t = ThemeScope.current();
        return El.row(14).key("sys-notif").style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.label().text(SYM_BELL).textColor(secondaryText(t)).width(22),
                        vstack(2).flexGrow(1).children(
                                groupHeader("Notifications", t),
                                El.label().text("Alerts from apps and system, do not disturb")
                                        .textColor(secondaryText(t))
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        El.switchBox(state.notificationsOn));
    }

    private static El powerCard(SettingsState state) {
        Theme t = ThemeScope.current();
        return El.row(14).key("sys-power").style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.label().text(SYM_POWER).textColor(secondaryText(t)).width(22),
                        vstack(2).flexGrow(1).children(
                                groupHeader("Power & battery", t),
                                El.label().text("Screen and sleep, battery usage, power mode, energy saver")
                                        .textColor(secondaryText(t))
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        El.dropdown(state.powerModeIdx).width(170)
                                .prop(PropId.OPTIONS, Forms.options("Best power efficiency", "Balanced", "Best performance")));
    }

    private static El storageCard(int accent, int contentW) {
        Theme t = ThemeScope.current();
        int catW = Math.max(180, contentW - 88 - 140 - 160);
        El table = El.table().key("sys-storage-tbl")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .prop(PropId.ROW_COUNT, 5).prop(PropId.COL_COUNT, 3)
                .command(PropId.COL_WIDTH, Display.colWidth(0, catW))
                .command(PropId.COL_WIDTH, Display.colWidth(1, 140))
                .command(PropId.COL_WIDTH, Display.colWidth(2, 160))
                .command(PropId.CELL, Display.cell(0, 0, 0, "Category"))
                .command(PropId.CELL, Display.cell(0, 1, 0, "Size"))
                .command(PropId.CELL, Display.cell(0, 2, 0, "Share"))
                .command(PropId.CELL, Display.cell(1, 0, 0, "Installed apps"))
                .command(PropId.CELL, Display.cell(1, 1, 0, "184 GB"))
                .command(PropId.CELL, Display.cell(1, 2, 0, "36%"))
                .command(PropId.CELL, Display.cell(2, 0, 0, "Documents & Projects"))
                .command(PropId.CELL, Display.cell(2, 1, 0, "112 GB"))
                .command(PropId.CELL, Display.cell(2, 2, 0, "22%"))
                .command(PropId.CELL, Display.cell(3, 0, 0, "System & reserved"))
                .command(PropId.CELL, Display.cell(3, 1, 0, "46 GB"))
                .command(PropId.CELL, Display.cell(3, 2, 0, "9%"))
                .command(PropId.CELL, Display.cell(4, 0, 0, "Temporary files"))
                .command(PropId.CELL, Display.cell(4, 1, 0, "8.4 GB"))
                .command(PropId.CELL, Display.cell(4, 2, 0, "2%"));

        return card(10).key("sys-storage").children(
                hstack(14).key("st-hdr").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                        El.label().text(SYM_DRIVE).textColor(secondaryText(t)).width(22),
                        vstack(2).flexGrow(1).children(
                                groupHeader("Storage", t),
                                El.label().text("Storage space, drives, configuration rules • 350 GB of 512 GB")
                                        .textColor(secondaryText(t))
                                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                        El.label().text("68%").textColor(accent)),
                El.bar().key("st-bar").width(Layout.pct(100)).height(8)
                        .minValue(0).maxValue(100).transition(ANIM_VALUE).value(68),
                table);
    }
}
