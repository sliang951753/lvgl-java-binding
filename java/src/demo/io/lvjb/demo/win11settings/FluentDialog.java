package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.DialogHost;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Reusable declarative Fluent 2 modal dialog ({@code ContentDialog}),
 * built on {@link DialogHost} with automatic Esc-to-dismiss and Enter-to-confirm.
 */
public final class FluentDialog {

    private FluentDialog() {}

    public static El overlay(String key, String title, El body,
                             String primaryLabel, int primaryColor, El.Handler onPrimary,
                             String secondaryLabel, El.Handler onDismiss,
                             int vw, int vh) {
        Theme t = ThemeScope.current();
        boolean dark = isDark(t);
        int surfaceBg = dark ? 0xFF2B2B2B : 0xFFFFFFFF;
        int footerBg  = dark ? 0xFF202020 : 0xFFF3F3F3;
        int primaryFg = (primaryColor == 0xFFC42B1C) ? 0xFFFFFFFF : onAccent(t);

        El contentSection = El.column(12).key(key + "-body")
                .style(PLAIN_SLOT)
                .fillMaxWidth().wrapContentHeight()
                .padAll(24)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.label().text(title).textColor(t.text).fontSize(20),
                        body);

        El footerDivider = El.box().key(key + "-div")
                .fillMaxWidth().height(1).padAll(0).radius(0).borderWidth(0)
                .clickable(false)
                .bgColor(dividerColor(t));

        El footer = El.row(10).key(key + "-footer")
                .fillMaxWidth().wrapContentHeight()
                .padAll(16).radius(0).borderWidth(0)
                .bgColor(footerBg)
                .mainAlign(LvFlexAlign.ALIGN_END)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(0).key(key + "-primary").wrapContentWidth().height(34)
                                .padAll(12).radius(5)
                                .bgColor(primaryColor).borderWidth(0)
                                .pressedOpa(200)
                                .clickable(true)
                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .focusable().autoFocus(1)
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(onPrimary)
                                .children(El.label().text(primaryLabel).textColor(primaryFg)),
                        El.row(0).key(key + "-cancel").wrapContentWidth().height(34)
                                .padAll(12).radius(5)
                                .bgColor(surfaceBg).borderWidth(1)
                                .borderColor(dividerColor(t))
                                .pressedOpa(200)
                                .clickable(true)
                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .focusable()
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(onDismiss)
                                .children(El.label().text(secondaryLabel).textColor(t.text)));

        El surface = El.column(0).key(key + "-surface")
                .width(440).wrapContentHeight().padAll(0)
                .align(LvAlign.CENTER)
                .bgColor(surfaceBg).radius(8)
                .borderWidth(1).borderColor(dividerColor(t))
                .shadow(28, 0, 10, 0, 0xFF000000, 110)
                .clickable(true)
                .animTimeline(ANIM_DIALOG_ENTER, Transition.PLAYING)
                .scrollable(false).scrollbarMode(0)
                .children(contentSection, footerDivider, footer);

        return DialogHost.show(true, DialogHost.DEFAULT_SCRIM_ARGB, 0,
                onDismiss, onPrimary, () -> surface).key(key);
    }
}
