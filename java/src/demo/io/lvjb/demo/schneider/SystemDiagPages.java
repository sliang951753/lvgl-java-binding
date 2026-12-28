package io.lvjb.demo.schneider;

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

import static io.lvjb.demo.schneider.ConfigTheme.*;

/**
 * Complete modernized System (2.0-2.5) and Diagnostics (3.0-3.2) pages with
 * 100% feature parity to System.zip and Diagnostic.zip.
 */
public final class SystemDiagPages {

    private SystemDiagPages() {}

    public static El renderSystem(ConfigState state, SubPage page, LayoutMetrics m, Theme t) {
        switch (page) {
            case DATE_TIME:  return dateTimePage(state, m, t);
            case LANGUAGE:   return languagePage(state, m, t);
            case VER_INFO:   return verInfoPage(m, t);
            case MEMORY:     return memoryPage(m, t);
            case BRIGHTNESS: return brightnessPage(state, m, t);
            default:         return systemOverview(state, m, t);
        }
    }

    public static El renderDiagnostics(ConfigState state, SubPage page, LayoutMetrics m, Theme t) {
        switch (page) {
            case VARIABLES:  return variablesPage(state, m, t);
            case STATISTICS: return statisticsPage(state, m, t);
            default:         return diagnosticsOverview(state, m, t);
        }
    }

    // --- 2.0 System Overview ---

    private static El systemOverview(ConfigState state, LayoutMetrics m, Theme t) {
        El kpiRow = pairRow(m,
                kpiCard("DRAM Utilization", "39%", "51,635 KB / 131,072 KB", t.accent,
                        () -> state.openSubPage(SubPage.MEMORY), m, t),
                kpiCard("Display & Clock", state.brightness.get() + "% Brightness",
                        state.language.get() + " • " + state.formattedTime(), infoBlue(t),
                        () -> state.openSubPage(SubPage.BRIGHTNESS), m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        kpiRow,
                        pairRow(m,
                                menuTile("\uF017", "Datetime", "Date, Time, Time Zone & DST Date/Rule",
                                        state.timeZone.get(), () -> state.openSubPage(SubPage.DATE_TIME), m, t),
                                menuTile("\uF0AC", "Language", "System display language",
                                        "EN", () -> state.openSubPage(SubPage.LANGUAGE), m, t)),
                        pairRow(m,
                                menuTile("\uF05A", "Ver. Info", "Vijeo-Designer Runtime & Build Number",
                                        "6.2.12", () -> state.openSubPage(SubPage.VER_INFO), m, t),
                                menuTile("\uF1C0", "Memory", "DRAM, Main, Secondary & Optional",
                                        "39%", () -> state.openSubPage(SubPage.MEMORY), m, t)),
                        pairRow(m,
                                menuTile("\uF185", "Brightness", "Display backlight brightness (0-100%)",
                                        state.brightness.get() + "%",
                                        () -> state.openSubPage(SubPage.BRIGHTNESS), m, t),
                                null));
    }

    // --- 2.1 System - Datetime (Year/Month/Day/Hour/Min/Sec + TimeZone + DST Date/Rule) ---

    private static El dateTimePage(ConfigState state, LayoutMetrics m, Theme t) {
        boolean dstOn = state.dstAuto.get();
        String dType = state.dstType.get();
        String dAmt = state.dstAmount.get();

        El dtCard = card(m,
                cardHeader("Date Time", state.formattedDate() + "  " + state.formattedTime(),
                        infoTint(t), infoBlue(t), m, t),
                tripleRow(m,
                        inputField("Year", state.dtYear.get(), false,
                                () -> state.openKeyboard("Year", state.dtYear.peek(), KeyboardMode.NUMERIC, state.dtYear::set), m, t),
                        inputField("Month", state.dtMonth.get(), false,
                                () -> state.openKeyboard("Month", state.dtMonth.peek(), KeyboardMode.NUMERIC, state.dtMonth::set), m, t),
                        inputField("Day", state.dtDay.get(), false,
                                () -> state.openKeyboard("Day", state.dtDay.peek(), KeyboardMode.NUMERIC, state.dtDay::set), m, t)),
                tripleRow(m,
                        inputField("Hour", state.dtHour.get(), false,
                                () -> state.openKeyboard("Hour", state.dtHour.peek(), KeyboardMode.NUMERIC, state.dtHour::set), m, t),
                        inputField("Minutes", state.dtMin.get(), false,
                                () -> state.openKeyboard("Minutes", state.dtMin.peek(), KeyboardMode.NUMERIC, state.dtMin::set), m, t),
                        inputField("Seconds", state.dtSec.get(), false,
                                () -> state.openKeyboard("Seconds", state.dtSec.peek(), KeyboardMode.NUMERIC, state.dtSec::set), m, t)));

        El tzCard = card(m,
                boldText("Time Zone", m.titlePx, t.text),
                choiceRow("Time Zone", m, t,
                        choicePill("GMT-08:00", "(GMT-08:00)".equals(state.timeZone.get()),
                                () -> { state.timeZone.set("(GMT-08:00)"); state.markDirty(); }, m, t),
                        choicePill("GMT+00:00", "(GMT+00:00)".equals(state.timeZone.get()),
                                () -> { state.timeZone.set("(GMT+00:00)"); state.markDirty(); }, m, t),
                        choicePill("GMT+08:00", "(GMT+08:00)".equals(state.timeZone.get()),
                                () -> { state.timeZone.set("(GMT+08:00)"); state.markDirty(); }, m, t)),
                hDivider(t),
                toggleRow("Automatically adjust clock for daylight saving time", null,
                        dstOn, () -> { state.dstAuto.set(!dstOn); state.markDirty(); }, m, t));

        El dstCard = card(m,
                cardHeader("DST", dstOn ? dType + " (" + dAmt + ")" : "Disabled",
                        dstOn ? greenTint(t) : subtleBg(t), dstOn ? t.accent : mutedText(t), m, t),
                choiceRow("Type", m, t,
                        choicePill("Date", "Date".equals(dType), () -> {
                            state.dstType.set("Date");
                            state.dstAddSpec.set("Jan 01 @ 00:00");
                            state.dstSubSpec.set("Oct 01 @ 00:00");
                            state.markDirty();
                        }, m, t),
                        choicePill("Rule", "Rule".equals(dType), () -> {
                            state.dstType.set("Rule");
                            state.dstAddSpec.set("Second Sun Mar @ 02:00");
                            state.dstSubSpec.set("First Sun Nov @ 02:00");
                            state.markDirty();
                        }, m, t)),
                choiceRow("Amount", m, t,
                        choicePill("0 Min", "0 Minutes".equals(dAmt),
                                () -> { state.dstAmount.set("0 Minutes"); state.markDirty(); }, m, t),
                        choicePill("+30 Min", "+30 Minutes".equals(dAmt),
                                () -> { state.dstAmount.set("+30 Minutes"); state.markDirty(); }, m, t),
                        choicePill("+60 Min", "+60 Minutes".equals(dAmt),
                                () -> { state.dstAmount.set("+60 Minutes"); state.markDirty(); }, m, t)),
                pairRow(m,
                        inputField("Add Time", state.dstAddSpec.get(), !dstOn,
                                () -> state.openKeyboard("DST Add Time", state.dstAddSpec.peek(),
                                        KeyboardMode.QWERTY, state.dstAddSpec::set), m, t),
                        inputField("Subtract Time", state.dstSubSpec.get(), !dstOn,
                                () -> state.openKeyboard("DST Subtract Time", state.dstSubSpec.peek(),
                                        KeyboardMode.QWERTY, state.dstSubSpec::set), m, t)));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(dtCard, tzCard, dstCard);
    }

    // --- 2.2 Language ---

    private static El languagePage(ConfigState state, LayoutMetrics m, Theme t) {
        String cur = state.language.get();
        String[] langs = { "English (US)", "French (FR)", "German (DE)", "Chinese (Simplified)", "Japanese (JP)", "Spanish (ES)" };
        int rowH = m.iconOnlyRail ? 34 : 42;
        El[] rows = new El[langs.length];
        for (int i = 0; i < langs.length; i++) {
            String lang = langs[i];
            boolean sel = lang.equals(cur);
            rows[i] = El.box().width(Layout.pct(100)).height(rowH).padAll(0).radius(6)
                    .bgColor(sel ? greenTint(t) : subtleBg(t))
                    .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(sel ? t.accent : borderCol(t)))
                    .prop(PropId.CLICKABLE, 1).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> { state.language.set(lang); state.markDirty(); })
                    .children(
                            text(lang, m.bodyPx, sel ? t.accent : t.text).align(LvAlign.LEFT_MID).x(12),
                            text(sel ? "Active" : "", m.subPx, t.accent).align(LvAlign.RIGHT_MID).x(-12));
        }
        return card(m,
                cardHeader("System Language", cur, greenTint(t), t.accent, m, t),
                El.column(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                        .children(rows));
    }

    // --- 2.3 Ver. Info (exact Vijeo-Designer fields) ---

    private static El verInfoPage(LayoutMetrics m, Theme t) {
        return card(m,
                cardHeader("Version Information", "Certified", greenTint(t), t.accent, m, t),
                pairRow(m,
                        inputField("Vijeo-Designer Runtime Version", "6 . 2 . 12 . 21", true, null, m, t),
                        inputField("Vijeo-Designer Version", "6 . 2 . 12", true, null, m, t)),
                pairRow(m,
                        inputField("Build Number", "2202", true, null, m, t),
                        inputField("UI Framework", "LVJB State-Driven Engine", true, null, m, t)));
    }

    // --- 2.4 Memory ---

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

    // --- 2.5 Brightness (with 0-100 scale ticks matching original) ---

    private static El brightnessPage(ConfigState state, LayoutMetrics m, Theme t) {
        int bri = state.brightness.get();
        return card(m,
                cardHeader("Brightness", bri + "%", greenTint(t), t.accent, m, t),
                El.slider(state.brightness).width(Layout.pct(100)).minValue(0).maxValue(100),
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

    // --- 3.0 Diagnostics Overview ---

    private static El diagnosticsOverview(ConfigState state, LayoutMetrics m, Theme t) {
        int good = state.diagGood.get();
        int bad = state.diagBad.get();
        double rate = (good + bad) > 0 ? (good * 100.0 / (good + bad)) : 100.0;
        String rateStr = String.format(Locale.ROOT, "%.2f%%", rate);

        El kpiRow = pairRow(m,
                kpiCard("PLC Link Health", rateStr, good + " good / " + bad + " bad frames", t.accent,
                        () -> state.openSubPage(SubPage.STATISTICS), m, t),
                kpiCard("Active Equipment", state.diagStatEquip.get(),
                        state.diagScanning.get() ? "Onscan • Live Polling" : "Offscan • Paused",
                        state.diagScanning.get() ? t.accent : warnCol(t),
                        () -> state.openSubPage(SubPage.VARIABLES), m, t));

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        kpiRow,
                        pairRow(m,
                                menuTile("\uF0CE", "Variables", "Start/Stop Test & Date/Time/Message log",
                                        state.diagVarRunning.get() ? "Running" : "Idle",
                                        () -> state.openSubPage(SubPage.VARIABLES), m, t),
                                menuTile("\uF080", "Statistics", "@stat vs @prevstat, Offscan & Rollover",
                                        rateStr, () -> state.openSubPage(SubPage.STATISTICS), m, t)));
    }

    // --- 3.1 Diagnostics - Variables (Select Equipment + Start/Stop Test + Date/Time/Message + Delete) ---

    private static El variablesPage(ConfigState state, LayoutMetrics m, Theme t) {
        String eq = state.diagVarEquip.get();
        boolean running = state.diagVarRunning.get();
        state.diagVarVer.get();

        El ctrlCard = card(m,
                cardHeader("Select Equipment", running ? "Testing" : "Idle",
                        running ? greenTint(t) : subtleBg(t), running ? t.accent : mutedText(t), m, t),
                choiceRow("Equipment", m, t,
                        choicePill("ModbusEquipment01", "ModbusEquipment01".equals(eq),
                                () -> state.diagVarEquip.set("ModbusEquipment01"), m, t),
                        choicePill("ATV320_Drive02", "ATV320_Drive02".equals(eq),
                                () -> state.diagVarEquip.set("ATV320_Drive02"), m, t),
                        choicePill("Modicon_M580", "Modicon_M580".equals(eq),
                                () -> state.diagVarEquip.set("Modicon_M580"), m, t)),
                El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                        .mainAlign(LvFlexAlign.ALIGN_END)
                        .children(
                                button("Delete", 92, m.btnH, false, state::deleteVarLogs, m, t),
                                button(running ? "Stop Test" : "Start Test", 116, m.btnH, true,
                                        state::toggleVarTest, m, t)));

        List<El> logRows = new ArrayList<>();
        logRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(24)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        boldText("Date", m.subPx, mutedText(t)).width(m.iconOnlyRail ? 76 : 96),
                        boldText("Time", m.subPx, mutedText(t)).width(m.iconOnlyRail ? 62 : 82),
                        boldText("Message", m.subPx, mutedText(t)).flexGrow(1)));
        logRows.add(hDivider(t));
        if (state.diagVarLogs.isEmpty()) {
            logRows.add(alertBanner("info", "No log messages. Tap Start Test to begin diagnostics.", m, t));
        } else {
            for (int i = 0; i < Math.min(8, state.diagVarLogs.size()); i++) {
                DiagLogRow row = state.diagVarLogs.get(i);
                logRows.add(El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(26)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .children(
                                text(row.date, m.subPx, mutedText(t)).width(m.iconOnlyRail ? 76 : 96),
                                text(row.time, m.subPx, t.accent).width(m.iconOnlyRail ? 62 : 82),
                                text(row.message, m.subPx, t.text).flexGrow(1)));
                if (i + 1 < Math.min(8, state.diagVarLogs.size())) logRows.add(hDivider(t));
            }
        }

        return El.column(m.cardGap).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(ctrlCard, card(m, logRows.toArray(new El[0])));
    }

    // --- 3.2 Diagnostics - Statistics (Show Stats for + Connection Status + @stat/@prevstat + Go Offscan + Rollover) ---

    private static El statisticsPage(ConfigState state, LayoutMetrics m, Theme t) {
        String eq = state.diagStatEquip.get();
        boolean scanning = state.diagScanning.get();
        int good = state.diagGood.get();
        int prevGood = state.diagPrevGood.get();
        int bad = state.diagBad.get();
        int prevBad = state.diagPrevBad.get();
        int total = good + bad;
        int noReply = state.diagNoReply.get();
        int chksum = state.diagChksum.get();

        El topCard = card(m,
                choiceRow("Show Stats for", m, t,
                        choicePill("ModbusEquipment01", "ModbusEquipment01".equals(eq),
                                () -> state.diagStatEquip.set("ModbusEquipment01"), m, t),
                        choicePill("ATV320_Drive02", "ATV320_Drive02".equals(eq),
                                () -> state.diagStatEquip.set("ATV320_Drive02"), m, t)),
                alertBanner(scanning ? "success" : "error",
                        scanning ? "Connection Status: Connected (Onscan)" : "Connection Status: Disconnected (Offscan)",
                        m, t));

        El tableCard = card(m,
                El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(24)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                        .children(
                                boldText("Stat Name:Num", m.subPx, mutedText(t)).flexGrow(2),
                                boldText("@stat", m.subPx, mutedText(t)).flexGrow(1),
                                boldText("@prevstat", m.subPx, mutedText(t)).flexGrow(1)),
                hDivider(t),
                statRow("Total Good : 00", good, prevGood, t.accent, m, t),
                statRow("Total Bad : 01", bad, prevBad, bad > 0 ? dangerCol(t) : t.text, m, t),
                statRow("Total Count : 02", total, prevGood + prevBad, t.text, m, t),
                statRow("No Reply : 03", noReply, 0, noReply > 0 ? dangerCol(t) : t.text, m, t),
                statRow("Chksum Fail : 04", chksum, 0, chksum > 0 ? dangerCol(t) : t.text, m, t),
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
                                button(scanning ? "Go Offscan" : "Go Onscan", m.iconOnlyRail ? 96 : 124, m.btnH, false,
                                        () -> state.diagScanning.set(!scanning), m, t),
                                button("Rollover", m.iconOnlyRail ? 82 : 112, m.btnH, true,
                                        state::rolloverStats, m, t)));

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
