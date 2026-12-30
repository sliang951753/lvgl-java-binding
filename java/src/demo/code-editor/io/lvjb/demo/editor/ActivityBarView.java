package io.lvjb.demo.editor;

import io.lvjb.generated.LvAlign;
import io.lvjb.ui.El;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent UI 2 Navigation Rail (Activity Bar, 48px wide): 40x40 icon targets,
 * 3px x 16px rounded accent pill indicator (#60CDFF / #0067C0), Source Control
 * dirty-count badge, and bottom Account + Settings actions.
 */
public final class ActivityBarView {
    private ActivityBarView() {}

    private static final String[] GLYPHS = {
        FluentTokens.IC_FILES,
        FluentTokens.IC_SEARCH,
        FluentTokens.IC_GIT,
        FluentTokens.IC_RUN,
        FluentTokens.IC_EXT
    };

    public static El render(EditorState s, Consumer<EditorIntent> dispatch, int H, FluentTokens t) {
        int railH = H - FluentTokens.TITLE_H - FluentTokens.STATUS_H;
        List<El> kids = new ArrayList<>();
        int dirtyCount = s.dirtyDocCount();

        for (int i = 0; i < GLYPHS.length; i++) {
            final int idx = i;
            boolean sel = s.sidebarVisible && s.activity == i;
            int y = 4 + i * 46;

            List<El> btnKids = new ArrayList<>();
            btnKids.add(FluentTokens.icon(GLYPHS[i], 18, sel ? t.textPrimary : t.textSecondary)
                    .align(LvAlign.CENTER));
            if (i == 2 && dirtyCount > 0) {
                btnKids.add(El.box().x(22).y(4).width(16).height(16)
                        .bgColor(t.accentBrand).borderWidth(0).radius(8).padAll(0).scrollable(false)
                        .clickable(false)
                        .children(FluentTokens.uiBoldLabel(String.valueOf(Math.min(dirtyCount, 9)),
                                10, t.accentOnBrand).align(LvAlign.CENTER)));
            }

            kids.add(El.button().x(4).y(y).width(40).height(40)
                    .bgColor(sel ? t.fillHover : t.surfaceBase)
                    .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                    .onClicked(() -> dispatch.accept(new EditorIntent.SetActivity(idx)))
                    .children(btnKids.toArray(new El[0])));

            // Fluent 3px x 16px rounded accent pill on left edge
            if (sel) {
                kids.add(El.box().x(2).y(y + 12).width(3).height(16)
                        .bgColor(t.accentPrimary).borderWidth(0).radius(2).padAll(0)
                        .clickable(false).scrollable(false));
            }
        }

        // Bottom fixed Account + Settings icons
        int botY = Math.max(260, railH - 92);
        kids.add(El.button().x(4).y(botY).width(40).height(40)
                .bgColor(t.surfaceBase).borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.MenuAction("about")))
                .children(FluentTokens.icon(FluentTokens.IC_USER, 16, t.textSecondary).align(LvAlign.CENTER)));

        boolean settingsOpen = "settings".equals(s.statusFlyout);
        kids.add(El.button().x(4).y(botY + 44).width(40).height(40)
                .bgColor(settingsOpen ? t.fillHover : t.surfaceBase)
                .borderWidth(0).radius(FluentTokens.RADIUS_CONTROL).padAll(0)
                .onClicked(() -> dispatch.accept(new EditorIntent.ToggleStatusFlyout("settings")))
                .children(FluentTokens.icon(FluentTokens.IC_GEAR, 16,
                        settingsOpen ? t.accentPrimary : t.textSecondary).align(LvAlign.CENTER)));

        return El.box().x(0).y(FluentTokens.TITLE_H).width(FluentTokens.ACT_W).height(railH)
                .bgColor(t.surfaceBase).borderWidth(0).radius(0).padAll(0).scrollable(false)
                .children(kids.toArray(new El[0]));
    }
}
