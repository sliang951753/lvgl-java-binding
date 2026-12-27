package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Privacy &amp; security page:
 * Grouped identically to Windows 11 Settings: Security (Windows Security status
 * hero + Find my device), Windows permissions (General / Diagnostics &amp; feedback),
 * and App permissions (Location, Camera, Microphone).
 */
public final class PrivacyPage {

    private PrivacyPage() {}

    public static El render(SettingsState state, int accent) {
        Theme t = ThemeScope.current();

        return vstack(12).key("pg-privacy").width(Layout.pct(100)).children(
                // --- Security ---
                groupHeader("Security", t).key("priv-sec-hdr"),
                card(10).key("priv-defender").children(
                        hstack(14).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                El.led().width(24).height(24)
                                        .prop(PropId.LED_COLOR, Color.of(0xFF107C10))
                                        .prop(PropId.BRIGHTNESS, 240),
                                vstack(2).flexGrow(1).children(
                                        groupHeader("Windows Security", t),
                                        El.label().text("No actions needed • Real-time protection and Firewall are active")
                                                .textColor(secondaryText(t))
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)))),
                        divider(t),
                        hstack(12).width(Layout.pct(100)).children(
                                statusBadge("Virus & threat protection: On", 0xFF107C10, t),
                                statusBadge("Firewall & network: Active", 0xFF107C10, t),
                                statusBadge("Device security: Standard", accent, t))),
                settingCard("priv-find", "Find my device",
                        "Track your device if you think you've lost it",
                        El.switchBox(state.findMyDevice)),

                // --- Windows permissions ---
                groupHeader("Windows permissions", t).key("priv-win-hdr"),
                settingCard("priv-ads", "General — Advertising ID",
                        "Let apps show personalized ads by using my advertising ID",
                        El.switchBox(state.adIdEnabled)),
                settingCard("priv-diag", "Diagnostics & feedback",
                        "Send optional diagnostic data to help improve Windows",
                        El.switchBox(state.optionalDiag)),

                // --- App permissions ---
                groupHeader("App permissions", t).key("priv-app-hdr"),
                settingCard("priv-loc", "Location",
                        state.permLocation.get() ? "Location services enabled for desktop apps" : "Location access turned off",
                        El.switchBox(state.permLocation)),
                settingCard("priv-cam", "Camera",
                        state.permCamera.get() ? "Apps can access your camera" : "Camera access turned off",
                        El.switchBox(state.permCamera)),
                settingCard("priv-mic", "Microphone",
                        state.permMicrophone.get() ? "Apps can access your microphone" : "Microphone access turned off",
                        El.switchBox(state.permMicrophone)));
    }

    private static El statusBadge(String text, int color, Theme t) {
        return El.row(6).flexGrow(1).height(30).padAll(6).radius(5)
                .bgColor(subtleFill(t)).borderWidth(1)
                .prop(PropId.BORDER_COLOR, Color.of(dividerColor(t)))
                .prop(PropId.CLICKABLE, 0)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.label().text(SYM_PRIVACY).textColor(color)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)),
                        El.label().text(text).textColor(t.text)
                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
    }
}
