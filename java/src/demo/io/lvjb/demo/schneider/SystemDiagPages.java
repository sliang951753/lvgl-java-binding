package io.lvjb.demo.schneider;

import io.lvjb.demo.schneider.ConfigIntent.*;
import io.lvjb.demo.schneider.ConfigState.DiagLogRow;
import io.lvjb.demo.schneider.ConfigState.KeyboardMode;
import io.lvjb.demo.schneider.ConfigState.SubPage;
import io.lvjb.demo.schneider.ConfigTheme.LayoutMetrics;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Pure MVI View functions for System (2.0-2.5) and Diagnostics (3.0-3.2).
 * Zero direct state mutation — all actions flow through {@code dispatch}.
 */
public final class SystemDiagPages {

    private SystemDiagPages() {}

    public static El renderSystem(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        switch (s.subPage) {
            case DATE_TIME:  return dateTimePage(s, dispatch, m, t);
            case LANGUAGE:   return languagePage(s, dispatch, m, t);
            case VER_INFO:   return verInfoPage(m, t);
            case MEMORY:     return memoryPage(m, t);
            case BRIGHTNESS: return brightnessPage(s, dispatch, m, t);
            default:         return systemOverview(s, dispatch, m, t);
        }
    }

    public static El renderDiagnostics(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        switch (s.subPage) {
            case VARIABLES:  return variablesPage(s, dispatch, m, t);
            case STATISTICS: return statisticsPage(s, dispatch, m, t);
            default:         return diagnosticsOverview(s, dispatch, m, t);
        }
    }

    private static El systemOverview(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        El kpiRow = pairRow(m,
                kpiCard("DRAM Utilization", "39%", "51,635 KB / 131,072 KB", t.accent,
                        () -> dispatch.accept(new OpenSubPage(SubPage.MEMORY)), m, t),
                kpiCard("Display & Clock", s.brightness + "% Brightness",
                        s.language + " • " + s.formattedTime(), infoBlue(t),
                        () -> dispatch.accept(new OpenSubPage(SubPage.BRIGHTNESS)), m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        kpiRow,
                        pairRow(m,
                                menuTile("\uF017", "Datetime", "Date, Time, Time Zone & DST Date/Rule",
                                        s.timeZone, () -> dispatch.accept(new OpenSubPage(SubPage.DATE_TIME)), m, t),
                                menuTile("\uF0AC", "Language", "System display language",
                                        "EN", () -> dispatch.accept(new OpenSubPage(SubPage.LANGUAGE)), m, t)),
                        pairRow(m,
                                menuTile("\uF05A", "Ver. Info", "Vijeo-Designer Runtime & Build Number",
                                        "6.2.12", () -> dispatch.accept(new OpenSubPage(SubPage.VER_INFO)), m, t),
                                menuTile("\uF1C0", "Memory", "DRAM, Main, Secondary & Optional",
                                        "39%", () -> dispatch.accept(new OpenSubPage(SubPage.MEMORY)), m, t)),
                        pairRow(m,
                                menuTile("\uF185", "Brightness", "Display backlight brightness (0-100%)",
                                        s.brightness + "%",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.BRIGHTNESS)), m, t),
                                null));
    }

    private static El dateTimePage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        El dtCard = card(m,
                cardHeader("Date Time", s.formattedDate() + "  " + s.formattedTime(),
                        infoTint(t), infoBlue(t), m, t),
                tripleRow(m,
                        inputField("Year", s.dtYear, false,
                                () -> dispatch.accept(new OpenKeyboard("Year", s.dtYear, KeyboardMode.NUMERIC,
                                        v -> new SetDatePart(SetDatePart.Part.YEAR, v))), m, t),
                        inputField("Month", s.dtMonth, false,
                                () -> dispatch.accept(new OpenKeyboard("Month", s.dtMonth, KeyboardMode.NUMERIC,
                                        v -> new SetDatePart(SetDatePart.Part.MONTH, v))), m, t),
                        inputField("Day", s.dtDay, false,
                                () -> dispatch.accept(new OpenKeyboard("Day", s.dtDay, KeyboardMode.NUMERIC,
                                        v -> new SetDatePart(SetDatePart.Part.DAY, v))), m, t)),
                tripleRow(m,
                        inputField("Hour", s.dtHour, false,
                                () -> dispatch.accept(new OpenKeyboard("Hour", s.dtHour, KeyboardMode.NUMERIC,
                                        v -> new SetDatePart(SetDatePart.Part.HOUR, v))), m, t),
                        inputField("Minutes", s.dtMin, false,
                                () -> dispatch.accept(new OpenKeyboard("Minutes", s.dtMin, KeyboardMode.NUMERIC,
                                        v -> new SetDatePart(SetDatePart.Part.MIN, v))), m, t),
                        inputField("Seconds", s.dtSec, false,
                                () -> dispatch.accept(new OpenKeyboard("Seconds", s.dtSec, KeyboardMode.NUMERIC,
                                        v -> new SetDatePart(SetDatePart.Part.SEC, v))), m, t)));

        El tzCard = card(m,
                boldText("Time Zone", m.titlePx, t.text),
                choiceRow("Time Zone", m, t,
                        choicePill("GMT-08:00", "(GMT-08:00)".equals(s.timeZone),
                                () -> dispatch.accept(new SetTimeZone("(GMT-08:00)")), m, t),
                        choicePill("GMT+00:00", "(GMT+00:00)".equals(s.timeZone),
                                () -> dispatch.accept(new SetTimeZone("(GMT+00:00)")), m, t),
                        choicePill("GMT+08:00", "(GMT+08:00)".equals(s.timeZone),
                                () -> dispatch.accept(new SetTimeZone("(GMT+08:00)")), m, t)),
                hDivider(t),
                toggleRow("Automatically adjust clock for daylight saving time", null,
                        s.dstAuto, () -> dispatch.accept(new ToggleDstAuto()), m, t));

        El dstCard = card(m,
                cardHeader("DST", s.dstAuto ? s.dstType + " (" + s.dstAmount + ")" : "Disabled",
                        s.dstAuto ? greenTint(t) : subtleBg(t), s.dstAuto ? t.accent : mutedText(t), m, t),
                choiceRow("Type", m, t,
                        choicePill("Date", "Date".equals(s.dstType),
                                () -> dispatch.accept(new SetDstType("Date")), m, t),
                        choicePill("Rule", "Rule".equals(s.dstType),
                                () -> dispatch.accept(new SetDstType("Rule")), m, t)),
                choiceRow("Amount", m, t,
                        choicePill("0 Min", "0 Minutes".equals(s.dstAmount),
                                () -> dispatch.accept(new SetDstAmount("0 Minutes")), m, t),
                        choicePill("+30 Min", "+30 Minutes".equals(s.dstAmount),
                                () -> dispatch.accept(new SetDstAmount("+30 Minutes")), m, t),
                        choicePill("+60 Min", "+60 Minutes".equals(s.dstAmount),
                                () -> dispatch.accept(new SetDstAmount("+60 Minutes")), m, t)),
                pairRow(m,
                        inputField("Add Time", s.dstAddSpec, !s.dstAuto,
                                () -> dispatch.accept(new OpenKeyboard("DST Add Time", s.dstAddSpec,
                                        KeyboardMode.QWERTY, v -> new SetDstSpec(false, v))), m, t),
                        inputField("Subtract Time", s.dstSubSpec, !s.dstAuto,
                                () -> dispatch.accept(new OpenKeyboard("DST Subtract Time", s.dstSubSpec,
                                        KeyboardMode.QWERTY, v -> new SetDstSpec(true, v))), m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(dtCard, tzCard, dstCard);
    }

    private static El languagePage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        String[] langs = { "English (US)", "French (FR)", "German (DE)", "Chinese (Simplified)", "Japanese (JP)", "Spanish (ES)" };
        int rowH = m.iconOnlyRail ? 34 : 42;
        El[] rows = new El[langs.length];
        for (int i = 0; i < langs.length; i++) {
            String lang = langs[i];
            boolean sel = lang.equals(s.language);
            rows[i] = El.box().width(Layout.pct(100)).height(rowH).padAll(0).radius(6)
                    .bgColor(sel ? greenTint(t) : subtleBg(t))
                    .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(sel ? t.accent : borderCol(t)))
                    .prop(PropId.CLICKABLE, 1).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> dispatch.accept(new SelectLanguage(lang)))
                    .children(
                            text(lang, m.bodyPx, sel ? t.accent : t.text).align(LvAlign.LEFT_MID).x(12),
                            text(sel ? "Active" : "", m.subPx, t.accent).align(LvAlign.RIGHT_MID).x(-12));
        }
        return card(m,
                cardHeader("System Language", s.language, greenTint(t), t.accent, m, t),
                El.column(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                        .children(rows));
    }

    private static El verInfoPage(LayoutMetrics m, Theme t) {
        return card(m,
                cardHeader("Version Information", "Certified", greenTint(t), t.accent, m, t),
                pairRow(m,
                        inputField("Vijeo-Designer Runtime Version", "6 . 2 . 12 . 21", true, null, m, t),
                        inputField("Vijeo-Designer Version", "6 . 2 . 12", true, null, m, t)),
                pairRow(m,
                        inputField("Build Number", "2202", true, null, m, t),
                        inputField("UI Framework", "LVJB MVI Engine", true, null, m, t)));
    }

    private static El memoryPage(LayoutMetrics m, Theme t) {
        return card(m,
                cardHeader("Memory & Storage Usage", "Healthy", greenTint(t), t.accent, m, t),
                progressRow("DRAM", "51635KB / 131072KB (39%)", 39, m, t),
                hDivider(t),
                progressRow("Main", "218 MB / 512 MB (43%)", 43, m, t),
                hDivider(t),
                progressRow("Secondary", "1.4 GB / 8.0 GB (18%)", 18, m, t),
                hDivider(t),
                progressRow("Optional (SD / USB)", "3.2 GB / 32.0 GB (10%)", 10, m, t));
    }

    private static El brightnessPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        return card(m,
                cardHeader("Brightness", s.brightness + "%", greenTint(t), t.accent, m, t),
                El.slider().width(Layout.pct(100)).minValue(0).maxValue(100).value(s.brightness)
                        .onValueChanged(v -> dispatch.accept(new SetBrightness(v))),
                El.row(0).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                        .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                        .children(
                                text("0", m.subPx, mutedText(t)),
                                text("20", m.subPx, mutedText(t)),
                                text("40", m.subPx, mutedText(t)),
                                text("60", m.subPx, mutedText(t)),
                                text("80", m.subPx, mutedText(t)),
                                text("100", m.subPx, mutedText(t))));
    }

    private static El diagnosticsOverview(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        double rate = (s.diagGood + s.diagBad) > 0 ? (s.diagGood * 100.0 / (s.diagGood + s.diagBad)) : 100.0;
        String rateStr = String.format(Locale.ROOT, "%.2f%%", rate);

        El kpiRow = pairRow(m,
                kpiCard("PLC Link Health", rateStr, s.diagGood + " good / " + s.diagBad + " bad frames", t.accent,
                        () -> dispatch.accept(new OpenSubPage(SubPage.STATISTICS)), m, t),
                kpiCard("Active Equipment", s.diagStatEquip,
                        s.diagScanning ? "Onscan • Live Polling" : "Offscan • Paused",
                        s.diagScanning ? t.accent : warnCol(t),
                        () -> dispatch.accept(new OpenSubPage(SubPage.VARIABLES)), m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        kpiRow,
                        pairRow(m,
                                menuTile("\uF0CE", "Variables", "Start/Stop Test & Date/Time/Message log",
                                        s.diagVarRunning ? "Running" : "Idle",
                                        () -> dispatch.accept(new OpenSubPage(SubPage.VARIABLES)), m, t),
                                menuTile("\uF080", "Statistics", "@stat vs @prevstat, Offscan & Rollover",
                                        rateStr, () -> dispatch.accept(new OpenSubPage(SubPage.STATISTICS)), m, t)));
    }

    private static El variablesPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        El ctrlCard = card(m,
                cardHeader("Select Equipment", s.diagVarRunning ? "Testing" : "Idle",
                        s.diagVarRunning ? greenTint(t) : subtleBg(t),
                        s.diagVarRunning ? t.accent : mutedText(t), m, t),
                choiceRow("Equipment", m, t,
                        choicePill("ModbusEquipment01", "ModbusEquipment01".equals(s.diagVarEquip),
                                () -> dispatch.accept(new SelectDiagVarEquip("ModbusEquipment01")), m, t),
                        choicePill("ATV320_Drive02", "ATV320_Drive02".equals(s.diagVarEquip),
                                () -> dispatch.accept(new SelectDiagVarEquip("ATV320_Drive02")), m, t),
                        choicePill("Modicon_M580", "Modicon_M580".equals(s.diagVarEquip),
                                () -> dispatch.accept(new SelectDiagVarEquip("Modicon_M580")), m, t)),
                El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                        .mainAlign(LvFlexAlign.ALIGN_END)
                        .children(
                                button("Delete", 92, m.btnH, false,
                                        () -> dispatch.accept(new DeleteDiagVarLogs()), m, t),
                                button(s.diagVarRunning ? "Stop Test" : "Start Test", 116, m.btnH, true,
                                        () -> dispatch.accept(new ToggleDiagVarTest()), m, t)));

        List<El> logRows = new ArrayList<>();
        logRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(24)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        boldText("Date", m.subPx, mutedText(t)).width(m.iconOnlyRail ? 76 : 96),
                        boldText("Time", m.subPx, mutedText(t)).width(m.iconOnlyRail ? 62 : 82),
                        boldText("Message", m.subPx, mutedText(t)).flexGrow(1)));
        logRows.add(hDivider(t));
        if (s.diagVarLogs.isEmpty()) {
            logRows.add(alertBanner("info", "No log messages. Tap Start Test to begin diagnostics.", m, t));
        } else {
            int limit = Math.min(8, s.diagVarLogs.size());
            for (int i = 0; i < limit; i++) {
                DiagLogRow row = s.diagVarLogs.get(i);
                logRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(26)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .children(
                                text(row.date, m.subPx, mutedText(t)).width(m.iconOnlyRail ? 76 : 96),
                                text(row.time, m.subPx, t.accent).width(m.iconOnlyRail ? 62 : 82),
                                text(row.message, m.subPx, t.text).flexGrow(1)));
                if (i + 1 < limit) logRows.add(hDivider(t));
            }
        }

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(ctrlCard, card(m, logRows.toArray(new El[0])));
    }

    private static El statisticsPage(ConfigState s, Consumer<ConfigIntent> dispatch, LayoutMetrics m, Theme t) {
        int total = s.diagGood + s.diagBad;
        El topCard = card(m,
                choiceRow("Show Stats for", m, t,
                        choicePill("ModbusEquipment01", "ModbusEquipment01".equals(s.diagStatEquip),
                                () -> dispatch.accept(new SelectDiagStatEquip("ModbusEquipment01")), m, t),
                        choicePill("ATV320_Drive02", "ATV320_Drive02".equals(s.diagStatEquip),
                                () -> dispatch.accept(new SelectDiagStatEquip("ATV320_Drive02")), m, t)),
                alertBanner(s.diagScanning ? "success" : "error",
                        s.diagScanning ? "Connection Status: Connected (Onscan)" : "Connection Status: Disconnected (Offscan)",
                        m, t));

        El tableCard = card(m,
                El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(24)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .children(
                                boldText("Stat Name:Num", m.subPx, mutedText(t)).flexGrow(2),
                                boldText("@stat", m.subPx, mutedText(t)).flexGrow(1),
                                boldText("@prevstat", m.subPx, mutedText(t)).flexGrow(1)),
                hDivider(t),
                statRow("Total Good : 00", s.diagGood, s.diagPrevGood, t.accent, m, t),
                statRow("Total Bad : 01", s.diagBad, s.diagPrevBad, s.diagBad > 0 ? dangerCol(t) : t.text, m, t),
                statRow("Total Count : 02", total, s.diagPrevGood + s.diagPrevBad, t.text, m, t),
                statRow("No Reply : 03", s.diagNoReply, 0, s.diagNoReply > 0 ? dangerCol(t) : t.text, m, t),
                statRow("Chksum Fail : 04", s.diagChksum, 0, s.diagChksum > 0 ? dangerCol(t) : t.text, m, t),
                statRow("Wrong Addr. : 05", 0, 0, t.text, m, t),
                statRow("ErrorResp. : 06", 0, 0, t.text, m, t),
                statRow("Inv. Resp. : 07", 0, 0, t.text, m, t),
                statRow("Init. Fail : 08", 0, 0, t.text, m, t),
                statRow("Write Fail : 09", 0, 0, t.text, m, t),
                statRow("Intrn Error : 10", 0, 0, t.text, m, t),
                statRow("Xmit Fail : 11", 0, 0, t.text, m, t),
                statRow("Unsupp. Req. : 12", 0, 0, t.text, m, t),
                statRow("Inv. Request : 13", 0, 0, t.text, m, t),
                hDivider(t),
                El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                        .children(
                                button(s.diagScanning ? "Go Offscan" : "Go Onscan", m.iconOnlyRail ? 96 : 124, m.btnH, false,
                                        () -> dispatch.accept(new ToggleDiagScanning()), m, t),
                                button("Rollover", m.iconOnlyRail ? 82 : 112, m.btnH, true,
                                        () -> dispatch.accept(new RolloverStats()), m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(topCard, tableCard);
    }

    private static El statRow(String name, int cur, int prev, int curCol, LayoutMetrics m, Theme t) {
        return El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(m.iconOnlyRail ? 24 : 28)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        text(name, m.subPx, t.text).flexGrow(2),
                        boldText(String.valueOf(cur), m.bodyPx, curCol).flexGrow(1),
                        text(String.valueOf(prev), m.subPx, mutedText(t)).flexGrow(1));
    }
}
