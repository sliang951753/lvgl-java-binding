package io.lvjb.demo.win11settings;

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

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — System page:
 * Expandable Display, Sound, and Storage cards (component-local {@link Remember}
 * state, two-way {@link State} bindings, animated {@link El#bar}, and LVGL
 * {@link El#table} storage breakdown).
 */
public final class SystemPage {

    private SystemPage() {}

    public static El render(SettingsState state, int accent) {
        return render(state, accent, 740);
    }

    /** {@code contentW} is the content-pane width (vw - nav rail); the storage
     *  table's Category column absorbs the remaining width so the columns fill
     *  the card (LVGL 9.6 tables have fixed column widths with no auto-fill,
     *  so a pct(100) table with short columns left an empty right strip). */
    public static El render(SettingsState state, int accent, int contentW) {
        return vstack(12).key("pg-system").width(Layout.pct(100)).children(
                displayCard(state),
                soundCard(state),
                storageCard(accent, contentW));
    }

    private static El displayCard(SettingsState state) {
        return El.scope("sys-display", () -> {
            Theme t = ThemeScope.current();
            State<Boolean> open = Remember.remember(() -> State.of(true));
            return card(12).children(
                    hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                            vstack(2).flexGrow(1).children(
                                    groupHeader("Display", t),
                                    El.label().text("Brightness " + state.brightness.get() + "% • Night light "
                                                    + (state.nightLight.get() ? "On" : "Off"))
                                            .textColor(secondaryText(t))
                                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                            El.button().height(28).padAll(6)
                                    .onClicked(() -> open.set(!open.get()))
                                    .children(El.label().text(open.get() ? "v" : ">"))),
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
            return card(12).children(
                    hstack(10).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                            vstack(2).flexGrow(1).children(
                                    groupHeader("Sound", t),
                                    El.label().text("Volume " + (state.muted.get() ? "Muted" : state.volume.get() + "%"))
                                            .textColor(secondaryText(t))
                                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                            El.button().height(28).padAll(6)
                                    .onClicked(() -> open.set(!open.get()))
                                    .children(El.label().text(open.get() ? "v" : ">"))),
                    El.when(open.get(), () -> vstack(10).width(Layout.pct(100)).children(
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Volume").textColor(t.text).width(140),
                                    El.slider(state.volume).flexGrow(1).minValue(0).maxValue(100),
                                    El.label().text(state.volume.get() + "%").textColor(secondaryText(t)).width(44)),
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Mute audio").textColor(t.text).flexGrow(1),
                                    El.switchBox(state.muted)),
                            hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.label().text("Output device").textColor(t.text).flexGrow(1),
                                    El.dropdown(state.audioOutIdx).width(200)
                                            .prop(PropId.OPTIONS, Forms.options("Speakers (Realtek)", "Headphones (USB-C)", "HDMI Monitor"))))));
        });
    }

    private static El storageCard(int accent, int contentW) {
        Theme t = ThemeScope.current();
        // Card content width = contentW - body pad(56) - card pad(32). Size the
        // Category column to absorb what the fixed Size(140)/Share(160) columns
        // leave, so the table fills the card edge-to-edge at any viewport.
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
                hstack(10).key("st-hdr").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                        groupHeader("Storage (Local Disk C:)", t).flexGrow(1),
                        El.label().text("350 GB used of 512 GB").textColor(accent)),
                El.bar().key("st-bar").width(Layout.pct(100)).height(10)
                        .minValue(0).maxValue(100).transition(ANIM_VALUE).value(68),
                table);
    }
}
