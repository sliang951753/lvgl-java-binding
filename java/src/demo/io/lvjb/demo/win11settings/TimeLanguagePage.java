package io.lvjb.demo.win11settings;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Forms;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import static io.lvjb.demo.win11settings.FluentTheme.*;

/**
 * Windows 11 Settings — Time &amp; language page:
 * Live clock banner, Date &amp; time automatic toggles, Time zone selector,
 * Sync now button, and Windows display language / Country &amp; region cards.
 */
public final class TimeLanguagePage {

    private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_FMT  = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy");

    private static final String[] TIMEZONES = {
            "(UTC+08:00) Beijing, Chongqing, Shanghai",
            "(UTC+00:00) Dublin, Edinburgh, London",
            "(UTC-08:00) Pacific Time (US & Canada)",
            "(UTC+09:00) Osaka, Sapporo, Tokyo"
    };

    private TimeLanguagePage() {}

    public static El render(SettingsState state, int accent) {
        Theme t = ThemeScope.current();
        LocalDateTime now = LocalDateTime.now();
        String tzLabel = TIMEZONES[Math.min(state.timeZoneIdx.get(), TIMEZONES.length - 1)];

        return vstack(12).key("pg-time-lang").width(Layout.pct(100)).children(
                // Large Windows 11 Date & Time hero card
                card(6).key("tl-clock-card").children(
                        hstack(14).width(Layout.pct(100)).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                vstack(2).flexGrow(1).children(
                                        El.label().text(now.format(CLOCK_FMT)).textColor(t.text)
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(28, 0, 0, 0)),
                                        El.label().text(now.format(DATE_FMT)).textColor(accent),
                                        El.label().text(tzLabel + " • " + state.lastTimeSync.get())
                                                .textColor(secondaryText(t))
                                                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0))),
                                primaryBtn("Sync now", accent,
                                        () -> state.lastTimeSync.set("Last synchronized: Just now"), t))),

                groupHeader("Date & time", t).key("tl-hdr-dt"),
                settingCard("tl-auto-time", "Set time automatically",
                        "Synchronize with time.windows.com",
                        El.switchBox(state.autoTime)),
                settingCard("tl-auto-tz", "Set time zone automatically",
                        "Requires Location permission to detect your current time zone",
                        El.switchBox(state.autoTimeZone)),
                settingCard("tl-tz", "Time zone",
                        "Select your local time zone offset",
                        El.dropdown(state.timeZoneIdx).width(260)
                                .prop(PropId.OPTIONS, Forms.options(TIMEZONES))),

                groupHeader("Language & region", t).key("tl-hdr-lang"),
                settingCard("tl-lang", "Windows display language",
                        "Windows features like Settings and File Explorer appear in this language",
                        El.dropdown(state.languageIdx).width(210)
                                .prop(PropId.OPTIONS, Forms.options(
                                        "English (United States)", "Chinese (Simplified)", "Japanese", "Deutsch"))),
                settingCard("tl-region", "Country or region",
                        "Windows and apps might use your country or region to give you local content",
                        El.dropdown(state.regionIdx).width(210)
                                .prop(PropId.OPTIONS, Forms.options(
                                        "China", "United States", "Japan", "Germany", "United Kingdom"))));
    }
}
