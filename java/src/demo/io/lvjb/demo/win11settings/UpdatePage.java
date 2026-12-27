package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.Effects;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Windows Update page:
 * Conditional {@link El#spinner}, animated progress {@link El#bar},
 * {@link Effects#disposableEffect} lifecycle hook, and LVGL {@link El#table}
 * update history.
 */
public final class UpdatePage {

    private UpdatePage() {}

    public static El render(SettingsState state, int accent) {
        return render(state, accent, 740);
    }

    /** {@code contentW} is the content-pane width; the history table's first
     *  column absorbs the remaining width so columns fill the card (LVGL 9.6
     *  tables use fixed column widths with no auto-fill). */
    public static El render(SettingsState state, int accent, int contentW) {
        return El.scope("pg-update", () -> {
            Theme t = ThemeScope.current();
            boolean checking = state.checkingUpdates.get();

            Effects.disposableEffect(() -> {
                state.lifecycleLog.add("update-enter");
                return () -> state.lifecycleLog.add("update-leave");
            });

            int updColW = Math.max(200, contentW - 88 - 130 - 130);
            El history = El.table().key("upd-history-tbl")
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .prop(PropId.ROW_COUNT, 4).prop(PropId.COL_COUNT, 3)
                    .command(PropId.COL_WIDTH, Display.colWidth(0, updColW))
                    .command(PropId.COL_WIDTH, Display.colWidth(1, 130))
                    .command(PropId.COL_WIDTH, Display.colWidth(2, 130))
                    .command(PropId.CELL, Display.cell(0, 0, 0, "Update"))
                    .command(PropId.CELL, Display.cell(0, 1, 0, "Status"))
                    .command(PropId.CELL, Display.cell(0, 2, 0, "Date"))
                    .command(PropId.CELL, Display.cell(1, 0, 0, "2026-12 Cumulative Update (KB5048685)"))
                    .command(PropId.CELL, Display.cell(1, 1, 0, "Installed"))
                    .command(PropId.CELL, Display.cell(1, 2, 0, "2026-12-18"))
                    .command(PropId.CELL, Display.cell(2, 0, 0, "Defender Security Intelligence 1.421"))
                    .command(PropId.CELL, Display.cell(2, 1, 0, "Installed"))
                    .command(PropId.CELL, Display.cell(2, 2, 0, "2026-12-25"))
                    .command(PropId.CELL, Display.cell(3, 0, 0, ".NET 8.0 / JDK Runtime Servicing"))
                    .command(PropId.CELL, Display.cell(3, 1, 0, "Installed"))
                    .command(PropId.CELL, Display.cell(3, 2, 0, "2026-12-10"));

            return vstack(14).width(Layout.pct(100)).children(
                    card(12).key("upd-hero").children(
                            hstack(14).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.when(checking, () -> El.spinner().width(32).height(32)),
                                    El.when(!checking, () -> El.led().width(24).height(24)
                                            .prop(PropId.LED_COLOR, Color.of(0xFF107C10))
                                            .prop(PropId.BRIGHTNESS, 240)),
                                    vstack(2).flexGrow(1).children(
                                            groupHeader(checking ? "Checking for updates..." : "You're up to date", t),
                                            El.label().text(state.lastChecked.get())
                                                    .textColor(secondaryText(t))
                                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                    El.button().height(36).padAll(10)
                                            .bgColor(subtleFill(t)).borderWidth(1)
                                            .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t))).radius(6)
                                            .onClicked(state::openRestartDialog)
                                            .children(El.label().text("Restart now").textColor(t.text)),
                                    El.button().height(36).padAll(10)
                                            .bgColor(accent).radius(6)
                                            .onClicked(state::triggerUpdateCheck)
                                            .children(El.label().text(checking ? "Finish check" : "Check for updates")
                                                    .textColor(0xFFFFFFFF))),
                            El.bar().width(Layout.pct(100)).height(6)
                                    .minValue(0).maxValue(100)
                                    .transition(ANIM_VALUE)
                                    .value(state.updateProgress.get())),

                    settingCard("upd-hours", "Active hours",
                            "Automatically adjust active hours based on device activity",
                            El.switchBox(state.activeHoursAuto)),

                    card(8).key("upd-hist-card").children(
                            groupHeader("Update history", t).key("upd-hist-hdr"),
                            history));
        });
    }
}
