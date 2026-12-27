package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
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
import io.lvjb.ui.draw.TextStyle;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Accounts page:
 * Profile hero card, expandable Sign-in options (Windows Hello Face/Fingerprint/PIN),
 * Windows backup toggles, and Email &amp; accounts list.
 */
public final class AccountsPage {

    private AccountsPage() {}

    public static El render(SettingsState state, int accent) {
        return El.scope("pg-accounts-scope", () -> {
            Theme t = ThemeScope.current();
            State<Boolean> signInOpen = Remember.remember(() -> State.of(true));

            return vstack(12).key("pg-accounts").width(Layout.pct(100)).children(
                    // Profile Hero Card (Windows 11 Accounts banner)
                    El.row(16).key("acc-hero").style(CARD_SLOT)
                            .width(Layout.pct(100)).height(Layout.contentSize())
                            .crossAlign(LvFlexAlign.ALIGN_CENTER)
                            .scrollable(false).scrollbarMode(0)
                            .children(
                                    El.canvas().key("acc-avatar").width(64).height(64).draw((g, sz) -> {
                                        float r = sz.w / 2f;
                                        g.fillCircle(r, r, r - 1, Brush.solid(accent));
                                        g.drawText("SL", r - 14, r - 10, TextStyle.builtin(20, onAccent(t)));
                                    }),
                                    vstack(3).key("acc-info").flexGrow(1).children(
                                            El.label().text("S. Liang").textColor(t.text)
                                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(20, 0, 0, 0)),
                                            El.label().text("sliang@outlook.com • Administrator")
                                                    .textColor(secondaryText(t)),
                                            El.label().text("Microsoft account • Synced with " + state.pcName.get())
                                                    .textColor(accent)
                                                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)))),

                    groupHeader("Account settings", t).key("acc-hdr-settings"),

                    // Expandable Sign-in options (Windows Hello)
                    card(12).key("acc-signin").children(
                            El.row(10).width(Layout.pct(100)).height(Layout.contentSize()).padAll(0)
                                    .style(PLAIN_SLOT).prop(PropId.CLICKABLE, 1)
                                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                    .scrollable(false).scrollbarMode(0)
                                    .onClicked(() -> signInOpen.set(!signInOpen.get()))
                                    .children(
                                            El.label().text(SYM_KEY).textColor(accent).width(22),
                                            vstack(2).flexGrow(1).children(
                                                    groupHeader("Sign-in options", t),
                                                    El.label().text("Windows Hello Face, Fingerprint, PIN, security key")
                                                            .textColor(secondaryText(t))
                                                            .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                            El.box().width(28).height(28).radius(5).padAll(0).borderWidth(0)
                                                    .bgColor(subtleFill(t)).prop(PropId.CLICKABLE, 0)
                                                    .scrollable(false).scrollbarMode(0)
                                                    .children(El.label().text(signInOpen.get() ? "v" : ">")
                                                            .textColor(secondaryText(t)).align(LvAlign.CENTER))),
                            El.when(signInOpen.get(), () -> divider(t)),
                            El.when(signInOpen.get(), () -> vstack(10).width(Layout.pct(100)).children(
                                    hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                            El.label().text("Facial recognition (Windows Hello)").textColor(t.text).flexGrow(1),
                                            El.switchBox(state.helloFace)),
                                    hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                            El.label().text("Fingerprint recognition (Windows Hello)").textColor(t.text).flexGrow(1),
                                            El.switchBox(state.helloFingerprint)),
                                    hstack(12).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                            El.label().text("If you've been away, require sign-in").textColor(t.text).flexGrow(1),
                                            El.dropdown(state.requireSignInIdx).width(220)
                                                    .prop(PropId.OPTIONS, Forms.options(
                                                            "When PC wakes up from sleep", "After 5 minutes", "After 15 minutes", "Never")))))),

                    groupHeader("Windows backup", t).key("acc-hdr-backup"),
                    settingCard("acc-od", "OneDrive folder syncing",
                            "Back up Desktop, Documents, and Pictures automatically",
                            El.switchBox(state.backupOneDrive)),
                    settingCard("acc-apps", "Remember my apps",
                            "Restore installed Store apps on a new device",
                            El.switchBox(state.backupApps)),
                    settingCard("acc-prefs", "Remember my preferences",
                            "Sync theme, accessibility, and language settings",
                            El.switchBox(state.backupPrefs)));
        });
    }
}
