package io.lvjb.demo.smarthome;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Layout;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.util.ArrayList;
import java.util.List;

import static io.lvjb.demo.smarthome.AppTheme.*;

/**
 * Screen 4 — Automations: keyed list reconciliation with deferred exit fade
 * transitions ({@link AppTheme#ANIM_EXIT_FADE}), animated filter pills, and
 * {@link El#when} conditional empty state.
 */
public final class AutomationsScreen {

    private AutomationsScreen() {}

    public static El render(AppState state, int accent) {
        Theme t = ThemeScope.current();
        AppState.TaskFilter filter = state.taskFilter.get();
        List<El> rows = new ArrayList<>();
        for (AppState.Automation a : state.tasks.get()) {
            if (filter == AppState.TaskFilter.ACTIVE && a.done) continue;
            if (filter == AppState.TaskFilter.DONE && !a.done) continue;
            rows.add(El.row(10).key("task-" + a.id).style(CARD_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .scrollable(false).scrollbarMode(0)
                    .transition(ANIM_EXIT_FADE)
                    .children(
                            El.checkbox().checked(a.done)
                                    .onChecked(() -> state.toggleTask(a.id))
                                    .onUnchecked(() -> state.toggleTask(a.id)),
                            El.label().text(a.title)
                                    .textColor(a.done ? mutedOf(t) : t.text).flexGrow(1),
                            El.button().height(28).bgColor(0xFFE53935)
                                    .onClicked(() -> state.removeTask(a.id))
                                    .children(El.label().text("Remove").textColor(0xFFFFFFFF))));
        }

        return vstack(12).key("scr-tasks").width(Layout.pct(100)).children(
                hstack(10).key("tasks-hdr").width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                        heading("Automations", t).flexGrow(1),
                        El.button().bgColor(accent)
                                .onClicked(() -> state.addTask("Custom rule"))
                                .children(El.label().text("+ Add Rule").textColor(0xFFFFFFFF))),
                hstack(8).key("tasks-filters").width(Layout.pct(100)).children(
                        filterChip("All", filter == AppState.TaskFilter.ALL, accent,
                                () -> state.taskFilter.set(AppState.TaskFilter.ALL)),
                        filterChip("Active", filter == AppState.TaskFilter.ACTIVE, accent,
                                () -> state.taskFilter.set(AppState.TaskFilter.ACTIVE)),
                        filterChip("Done", filter == AppState.TaskFilter.DONE, accent,
                                () -> state.taskFilter.set(AppState.TaskFilter.DONE))),
                El.when(rows.isEmpty(), () ->
                        El.label().key("tasks-empty").text("No matching automations.").textColor(mutedOf(t))),
                El.when(!rows.isEmpty(), () ->
                        vstack(8).key("tasks-list").width(Layout.pct(100))
                                .children(rows.toArray(new El[0]))));
    }

    private static El filterChip(String label, boolean active, int accent, El.Handler onClick) {
        return El.button().height(30).padAll(6)
                .transition(ANIM_BG)
                .bgColor(active ? accent : 0xFF4B5563)
                .onClicked(onClick)
                .children(El.label().text(label).textColor(0xFFFFFFFF));
    }
}
