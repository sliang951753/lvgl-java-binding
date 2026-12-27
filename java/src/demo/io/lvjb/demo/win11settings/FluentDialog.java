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
 *   <li>Animated entrance ({@code ANIM_DIALOG_ENTER}) and deferred fade-out ({@code ANIM_DIALOG_EXIT}).</li>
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

        El scrim = El.box().key(key + "-scrim")
                .width(vw).height(vh).padAll(0).radius(0).borderWidth(0)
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
                .bgColor(dividerColor(t));

        El footer = El.row(10).key(key + "-footer")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .padAll(16).radius(0).borderWidth(0)
                .bgColor(footerBg)
                .mainAlign(LvFlexAlign.ALIGN_END)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.button().key(key + "-primary").height(34).padAll(10).radius(4)
                                .bgColor(primaryColor).borderWidth(0)
                                .focusable().autoFocus(1)
                                .onClicked(onPrimary)
                                .children(El.label().text(primaryLabel).textColor(0xFFFFFFFF)),
                        El.button().key(key + "-cancel").height(34).padAll(10).radius(4)
                                .bgColor(surfaceBg).borderWidth(1)
                                .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                                .focusable()
                                .onClicked(onDismiss)
                                .children(El.label().text(secondaryLabel).textColor(t.text)));

        El surface = El.column(0).key(key + "-surface")
                .width(440).height(Layout.contentSize()).padAll(0)
                .align(LvAlign.CENTER)
                .bgColor(surfaceBg).radius(8)
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .prop(PropId.SHADOW, StyleDescriptor.shadow(28, 0, 10, 0, Color.of(0xFF000000), 110))
                .prop(PropId.CLICKABLE, 1) // absorb clicks inside dialog surface
                .scrollable(false).scrollbarMode(0)
                .children(contentSection, footerDivider, footer);

        return El.stack().key(key)
                .width(vw).height(vh).padAll(0)
                .style(PLAIN_SLOT)
                .scrollable(false).scrollbarMode(0)
                .prop(PropId.ANIM_TIMELINE, ANIM_DIALOG_ENTER)
                .prop(PropId.ANIM_PLAY, Transition.PLAYING)
                .transition(ANIM_DIALOG_EXIT)
                .children(scrim, surface);
    }
}
