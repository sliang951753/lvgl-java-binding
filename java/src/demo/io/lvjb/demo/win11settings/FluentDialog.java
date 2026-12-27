package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Reusable declarative Fluent 2 modal dialog ({@code ContentDialog}),
 * following the Jetpack Compose {@code AlertDialog} / SwiftUI {@code .sheet}
 * pattern:
 * <ul>
 *   <li>Mounted conditionally inside the root {@link El#stack()} when modal state is non-null.</li>
 *   <li>Full-viewport dimmed scrim absorbs background input and invokes {@code onDismiss} on tap.</li>
 *   <li>Centered elevated surface with shadow, title, composable body {@link El}, and tinted footer bar.</li>
 *   <li>Animated entrance ({@code ANIM_DIALOG_ENTER}) on the dialog surface card.</li>
 * </ul>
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
        // Destructive red always uses white text; accent buttons use mode-adaptive onAccent
        int primaryFg = (primaryColor == 0xFFC42B1C) ? 0xFFFFFFFF : onAccent(t);

        El scrim = El.box().key(key + "-scrim")
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                .bgColor(0x88000000)
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onDismiss);

        El contentSection = El.column(12).key(key + "-body")
                .style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .padAll(24)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.label().text(title).textColor(t.text)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                        body);

        El footerDivider = El.box().key(key + "-div")
                .width(Layout.pct(100)).height(1).padAll(0).radius(0).borderWidth(0)
                .prop(PropId.CLICKABLE, 0)
                .bgColor(dividerColor(t));

        El footer = El.row(10).key(key + "-footer")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .padAll(16).radius(0).borderWidth(0)
                .bgColor(footerBg)
                .mainAlign(LvFlexAlign.ALIGN_END)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(0).key(key + "-primary").width(Layout.contentSize()).height(34)
                                .padAll(12).radius(5)
                                .bgColor(primaryColor).borderWidth(0)
                                .prop(PropId.CLICKABLE, 1)
                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .focusable().autoFocus(1)
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(onPrimary)
                                .children(El.label().text(primaryLabel).textColor(primaryFg)),
                        El.row(0).key(key + "-cancel").width(Layout.contentSize()).height(34)
                                .padAll(12).radius(5)
                                .bgColor(surfaceBg).borderWidth(1)
                                .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                                .prop(PropId.CLICKABLE, 1)
                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .focusable()
                                .scrollable(false).scrollbarMode(0)
                                .onClicked(onDismiss)
                                .children(El.label().text(secondaryLabel).textColor(t.text)));

        El surface = El.column(0).key(key + "-surface")
                .width(440).height(Layout.contentSize()).padAll(0)
                .align(LvAlign.CENTER)
                .bgColor(surfaceBg).radius(8)
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, 10, 0, Color.of(0xFF000000), 110))
                .prop(PropId.CLICKABLE, 1) // absorb clicks inside dialog surface
                .prop(PropId.ANIM_TIMELINE, ANIM_DIALOG_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .scrollable(false).scrollbarMode(0)
                .children(contentSection, footerDivider, footer);

        return El.stack().key(key)
                .width(Layout.pct(100)).height(Layout.pct(100)).padAll(0)
                .style(PLAIN_SLOT)
                .scrollable(false).scrollbarMode(0)
                .children(scrim, surface);
    }
}
