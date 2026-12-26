package io.lvjb.demo;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvDir;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.generated.LvFlexFlow;
import io.lvjb.generated.LvGridAlign;
import io.lvjb.generated.LvKeyboardMode;
import io.lvjb.generated.LvScaleMode;
import io.lvjb.runtime.ChartProxy;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Forms;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.Media;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Nav;
import io.lvjb.runtime.Transition;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.Style;
import io.lvjb.runtime.StyleSlot;
import io.lvjb.runtime.WidgetType;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;
import io.lvjb.ui.draw.TextStyle;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * LVGL 9.6.1 "widgets demo" re-implemented in the Java declarative DSL.
 * LARGE layout mirrors demos/widgets exactly (source grid descriptors).
 * State-driven: C1 sync, keyed calendar mount, native scale LINE needles,
 * Java-side data loop drives the live gauges.
 */
public final class WidgetsDemo {

    static final int RED    = 0xFFF44336;
    static final int BLUE   = 0xFF2196F3;
    static final int GREEN  = 0xFF4CAF50;
    static final int GREY   = 0xFF9E9E9E;
    static final int ORANGE = 0xFFFF9800;
    static final int PURPLE = 0xFF9C27B0;
    static final int TEAL   = 0xFF009688;
    static final int BLUE_GREY = 0xFF607D8B;
    static final int[] PALETTES = {BLUE, GREEN, BLUE_GREY, ORANGE, RED, PURPLE, TEAL};

    /** LV_DPX parity (lv_display.h:815): LV_DPX_CALC(dpi, n) =
     *  (dpi*n + 80) / 160, min 1. Both this demo and the reference run at
     *  LV_DPI_DEF = 130 (lv_conf_internal.h:394; no lv_conf override, no
     *  lv_display_set_dpi call anywhere) — NOT 160. Every LV_DPX() literal
     *  in the original demo must go through this helper. */
    private static int dpx(int n) {
        return n == 0 ? 0 : Math.max((130 * n + 80) / 160, 1);
    }

    /** Review follow-up: first-class refs replace host.node(key) escapes.
     *  The Host hands the runtime Node over on mount; handlers use these. */
    private static final Node[] usernameRef = new Node[1];
    private static final Node[] passwordRef = new Node[1];
    private static final Node[] calRef = new Node[1];
    /** Two-phase gauge mount: frame 1 ships start poses, frame 2 declares
     *  the oscillate policies (must be a LATER record — see gaugeArc). */
    private static final State<Boolean> gaugesMounted = State.of(false);

    /** Chart primitives (batch 2/3 dogfood): selection state is ORDINARY
     *  Java State — the SwiftUI chartXSelection shape. C reports the
     *  pressed DATA index (CHART_PRESSED prop -> TYPE_CHART_PRESSED);
     *  the overlay canvases below convert to pixels via ChartProxy and
     *  draw the highlight/bubble with generic draw ops. No C-side
     *  decoration, no private children. */
    private static final State<Integer> visPressed = State.of(-1);
    private static final State<Integer> revPressed = State.of(-1);
    private static final State<ChartProxy> visProxy = State.of(null);
    private static final State<ChartProxy> revProxy = State.of(null);
    /** Accumulates the TYPE_CHART_POINTS records of ONE pull; the proxy
     *  is published when the last series record lands (code 2+nser-1). */
    private static final List<EventRecord> visPull = new ArrayList<>();
    private static final List<EventRecord> revPull = new ArrayList<>();
    private static final Node[] visChartRef = new Node[1];
    private static final Node[] revChartRef = new Node[1];
    private static int visChartId = -1, revChartId = -1;
    private static boolean chartWired = false;

    /** Wire the chart feedback ONCE (ids are stable across reconciles).
     *  Called after the mount frame; pulls the initial layout proxies. */
    private static void wireCharts(Host host, EventDispatcher dispatcher) {
        Node vis = host.node("chart-vis"), rev = host.node("chart-rev");
        if (vis == null || rev == null) return;
        visChartRef[0] = vis; revChartRef[0] = rev;
        visChartId = vis.id(); revChartId = rev.id();
        vis.set(PropId.CHART_PRESSED, 1);
        rev.set(PropId.CHART_PRESSED, 1);
        dispatcher.onChart(visChartId, EventRecord.TYPE_CHART_PRESSED, e ->
                visPressed.set(e.payload0));
        dispatcher.onChart(revChartId, EventRecord.TYPE_CHART_PRESSED, e ->
                revPressed.set(e.payload0));
        dispatcher.onChart(visChartId, EventRecord.TYPE_CHART_POINTS, e -> {
            visPull.add(e.record);
            // series count is known from the SERIES blob we sent (1):
            // header 0, geometry 1, offsets 2, series0 -> code 3
            if (e.eventCode == 3) {
                ChartProxy p = ChartProxy.fromRecords(
                        visPull.toArray(new EventRecord[0]), visChartId);
                visPull.clear();
                if (p != null) visProxy.set(p);
            }
        });
        dispatcher.onChart(revChartId, EventRecord.TYPE_CHART_POINTS, e -> {
            revPull.add(e.record);
            if (e.eventCode == 4) {   // 2 series: last record code 3+2-1
                ChartProxy p = ChartProxy.fromRecords(
                        revPull.toArray(new EventRecord[0]), revChartId);
                revPull.clear();
                if (p != null) revProxy.set(p);
            }
        });
        vis.command(PropId.CHART_GET_POINTS, 1);
        rev.command(PropId.CHART_GET_POINTS, 1);
        chartWired = true;
    }

    /** S3: SHARED styles. One lv_style_t per slot serves every node that
     *  binds it, so the ~40 cards/labels of this demo no longer carry ~40
     *  private copies of the same look, and a palette switch refreshes them
     *  all without a single per-node UPDATE.
     *
     *  Slots are created once; only their CONTENTS change (stable wire id). */
    private static final StyleSlot CARD_SLOT  = StyleSlot.of("demo-card");
    private static final StyleSlot PAGE_SLOT  = StyleSlot.of("demo-page");
    private static final StyleSlot MUTED_SLOT = StyleSlot.of("demo-muted");
    /** Primary-tinted text. Labels inherit color_text (dark grey) from the
     *  theme, NOT primary, so tinted icons need an explicit style. Sharing
     *  it means a palette switch costs ONE STYLE_DEF instead of one UPDATE
     *  per icon. */
    private static final StyleSlot PRIMARY_TEXT_SLOT = StyleSlot.of("demo-primary-text");

    /** Declare the current contents of every slot. Called from the render
     *  lambda, so it is re-evaluated each frame — StateStore.setStyle is
     *  idempotent BY VALUE, so an unchanged palette costs nothing. */
    private static void declareStyles(StateStore store, int vw, int primary) {
        boolean small = vw <= 320, medium = vw < 720;
        int padDef = dpx(small ? 16 : medium ? 20 : 24);
        int radius = dpx(small || medium ? 8 : 12);
        // theme card: PAD_DEF + RADIUS_DEFAULT (lv_theme_default.c)
        store.setStyle(CARD_SLOT, Style.builder()
                .padAll(padDef).radius(radius).build());
        // tab page: pad_all + pad_row + pad_column = PAD_DEF
        store.setStyle(PAGE_SLOT, Style.builder()
                .padAll(padDef).padRow(padDef).padColumn(padDef).build());
        // muted text: LV_OPA_50 (127, not 128)
        store.setStyle(MUTED_SLOT, Style.builder().textOpa(LV_OPA_50).build());
        store.setStyle(PRIMARY_TEXT_SLOT, Style.builder()
                .textColor(primary).build());
    }

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("DEMO_INTERACTIVE") != null;
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int frames = Integer.getInteger("lvjb.demo.frames", 0);   // 0 = run forever
        NativeBridge.loadLibrary();
        int vw = Integer.getInteger("lvjb.demo.width", 480);
        int vh = Integer.getInteger("lvjb.demo.height", 640);
        NativeBridge.start(vw, vh, "lvjb widgets demo");

        final int fontLarge = vw <= 320 ? 18 : vw < 720 ? 20 : 24;
        final int fontNormal = vw <= 320 ? 12 : vw < 720 ? 14 : 16;
        final int barSize = vw >= 720 ? 75 : 45;

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<Integer> primaryIdx = State.of(0);
        State<Integer> activeTab = State.of(0);
        State<Integer> experience = State.of(0);   // source: slider default 0
        State<Boolean> teamPlayer = State.of(false);
        State<Boolean> hardWorking = State.of(false);
        State<Integer> gender = State.of(0);
        State<String> birthday = State.of("");
        State<Boolean> calOpen = State.of(false);
        State<Boolean> kbOpen = State.of(false);
        State<Integer> kbTarget = State.of(0);
        State<Integer> revenue = State.of(40);
        State<Integer> sales = State.of(60);
        State<Integer> costs = State.of(30);
        State<Integer> desktop = State.of(2100);
        State<Integer> tablet = State.of(1800);
        State<Integer> mobile = State.of(3200);
        State<Integer> mbps = State.of(25);
        State<Integer> visitors = State.of(0);
        State<Boolean> expanded = State.of(false);

        Host host = new Host(store, dispatcher, () -> {
            int primary = PALETTES[primaryIdx.get()];
            // S3/S2: drive the REAL LVGL theme instead of hand-copying its
            // values. lv_theme_default_init re-bakes every theme style and
            // calls lv_obj_report_style_change(NULL), so a palette switch
            // refreshes the whole tree with ONE op — no per-node UPDATEs.
            // Secondary is RED in the original components_init.
            store.setTheme(primary, RED, false, fontNormal);
            declareStyles(store, vw, primary);
            El profile = profileTab(primary, fontLarge, experience,
                    teamPlayer, hardWorking, gender, birthday, calOpen,
                    kbOpen, kbTarget, vw, vh);
            El analytics = analyticsTab(primary, fontLarge, revenue, sales, costs,
                    desktop, tablet, mobile, mbps, visitors, vw);
            El shop = shopTab(fontLarge, vw);
            // Original ta_event_cb (lv_demo_widgets_profile.c:378): on
            // textarea focus the TABVIEW shrinks by the keyboard height so
            // the screen-level keyboard always fits the display.
            boolean kbActive = kbOpen.get() && kbTarget.get() != 0;
            int kbH = vh / 3;
            El tabs = El.of(WidgetType.TABVIEW.wire).key("tabs")
                    .width(vw).height(kbActive ? vh - kbH : vh)
                    .prop(PropId.TAB_BAR_POS, LvDir.TOP)
                    .prop(PropId.TAB_BAR_SIZE, barSize)
                    .prop(PropId.ACTIVE, activeTab.get())
                    // The default theme attaches styles.scr (which SETS
                    // text_font = LV_FONT_DEFAULT) to the tabview itself
                    // (lv_theme_default.c:1215). A set font on an ancestor
                    // STOPS the inheritance walk, so the root's font_normal
                    // never reaches the pages. Re-declare it here — the C
                    // demo gets it for free because components_init sets the
                    // font on the SCREEN, above the tabview.
                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(fontNormal, 0, 0, 0))
                    // Theme styles.scr also paints the screen background:
                    // color_scr = lv_palette_lighten(GREY, 4) = 0xF5F5F5
                    // (lv_theme_default.c:30,213,248). Without it the pages
                    // render white instead of the demo's light grey.
                    .bgColor(0xFFF5F5F5)
                    .onValueChanged(activeTab::set)
                    .children(page("Profile", profile, vw), page("Analytics", analytics, vw),
                              page("Shop", shop, vw));
            if (vw >= 720) tabs = tabs.prop(PropId.TAB_BAR_PAD_LEFT, vw / 2);
            List<El> rootKids = new ArrayList<>();
            rootKids.add(tabs);
            if (vw >= 720) {
                String logo = Media.imagePath(new java.io.File(
                        System.getProperty("lvjb.demo.assets", "assets/images"),
                        "lvgl_logo.png").getAbsolutePath());
                rootKids.add(El.of(WidgetType.IMAGE.wire).key("bar-logo")
                        .width(42).height(42).prop(PropId.IMG_SRC, logo)
                        .prop(PropId.FLOATING, 1)
                        .prop(PropId.ALIGN, LvAlign.TOP_LEFT).x(25).y(16));
                // Source aligns these TO THE LOGO, not to fixed coords:
                //   align_to(label, logo, OUT_RIGHT_TOP,    10, 0)  (:92)
                //   align_to(label, logo, OUT_RIGHT_BOTTOM, 10, 0)  (:98)
                // logo box = (25,16)-(66,57), so OUT_RIGHT_TOP y = 16 and
                // OUT_RIGHT_BOTTOM y = 57 - textHeight. Hardcoding 14/44
                // put the title 2px high and the subtitle 4px low.
                // Logo OBJECT box is 42x42 at (25,16) -> right edge 67,
                // bottom 58 (the rendered ink is 1px inset on each side).
                // align_to uses the object box, not the ink bbox.
                int logoRight = 67, logoTop = 16, logoBottom = 58;
                int subH = 18;   // label CONTENT height for montserrat_14
                rootKids.add(title("LVGL v9.6.1", fontLarge).key("bar-title")
                        .prop(PropId.FLOATING, 1)
                        .prop(PropId.ALIGN, LvAlign.TOP_LEFT)
                        .x(logoRight + 10).y(logoTop));
                rootKids.add(muted("Widgets demo").key("bar-sub")
                        .prop(PropId.FLOATING, 1)
                        .prop(PropId.ALIGN, LvAlign.TOP_LEFT)
                        .x(logoRight + 10).y(logoBottom - subH));
            }
            rootKids.addAll(colorChanger(primaryIdx, expanded, vw));
            // Screen-level overlays, mounted as FLOATING siblings of the
            // tabview (original: kb on lv_screen_active(), calendar on
            // lv_layer_top() behind a 50% grey scrim — profile.c:407-409).
            if (calOpen.get()) {
                rootKids.add(El.box().key("cal-scrim")
                        .width(vw).height(vh)
                        .prop(PropId.FLOATING, 1)
                        .bgColor(GREY).prop(PropId.OPA, LV_OPA_50)
                        .prop(PropId.CLICKABLE, 1)   // swallow taps like the top layer
                        .scrollable(false).scrollbarMode(0));
                int calW = vw <= 320 ? 180 : vw < 720 ? 200 : 300;
                int calH = vw <= 320 ? 200 : vw < 720 ? 220 : 330;
                rootKids.add(El.of(WidgetType.CALENDAR.wire).key("birthday-cal")
                        .prop(PropId.FLOATING, 1)
                        .width(calW).height(calH)
                        // original: lv_obj_align(calendar, CENTER, 0, 30)
                        .prop(PropId.ALIGN, LvAlign.CENTER).y(30)
                        .prop(PropId.CAL_TODAY, Nav.date(2026, 12, 20))
                        .prop(PropId.CAL_SHOWN, Nav.date(1990, 1, 1))
                        .prop(PropId.CAL_HEADER, Nav.HEADER_DROPDOWN)
                        .ref(n -> calRef[0] = n)
                        .onClicked(() -> {
                            Node n = calRef[0];
                            if (n != null) n.command(PropId.CAL_PICK, 1);
                        })
                        .onValueChanged(packed -> {
                            if (packed > 0) {
                                int y = packed / 10000, m = (packed / 100) % 100,
                                    d = packed % 100;
                                birthday.set(String.format("%02d.%02d.%d", d, m, y));
                            }
                            calOpen.set(false);
                        }));
            }
            if (kbActive) {
                rootKids.add(El.of(WidgetType.KEYBOARD.wire).key("kb")
                        .width(vw).height(kbH)
                        .prop(PropId.FLOATING, 1)
                        .prop(PropId.ALIGN, LvAlign.BOTTOM_MID)
                        .prop(PropId.KB_TEXTAREA, kbTarget.get())
                        .prop(PropId.KB_MODE, LvKeyboardMode.MODE_TEXT_LOWER));
            }
            return El.box().width(vw).height(vh).borderWidth(0).padAll(0)
                    // original components_init sets font_normal on the
                    // SCREEN (theme default is LV_FONT_DEFAULT=14); text
                    // font is an inherited style — declaring it on the
                    // demo root gives every plain label/button the same
                    // 16/14/12 the C demo renders with.
                    .prop(PropId.TEXT_STYLE, StyleDescriptor.text(fontNormal, 0, 0, 0))
                    .scrollable(false).scrollbarMode(0)
                    .children(rootKids.toArray(new El[0]));
        });

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(64 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        // One declarative frame mounts the whole UI, then the main loop
        // below owns ALL cadence (pump ~100ms ticks). No pumping between
        // declaration steps — settle happens in the loop.
        // W5d oscillation is DECLARED in the El tree (gaugeArc / g3-scale),
        // gated by gaugesMounted: frame 1 ships the start poses, frame 2
        // declares policy+target (must be a LATER record, else the reverse
        // leg returns to the widget default). No imperative node.set().
        submit(host.frame(null));
        gaugesMounted.set(true);
        submit(host.frame(null));

        // Chart primitives: subscribe pressed feedback + pull the initial
        // layout proxies (ids exist after the mount frame).
        wireCharts(host, dispatcher);
        submit(host.store().collectDiff());

        if (selftest) {
            runSelfTest(host, eventBuf, activeTab, experience, birthday, calOpen,
                    primaryIdx, desktop, tablet, mobile, mbps, revenue, sales, costs);
        }

        // Main loop: periodic data update + pump. Also the headless gate
        // path (lvjb.demo.frames bounds it; EXAMPLE OK on clean exit).
        System.out.println("DEMO RUNNING" + (interactive ? " (interactive)" : ""));
        long t0 = System.currentTimeMillis();
        boolean d1 = false, d2 = false, d3 = false;
        int dv = 2100, tv = 1800, mv = 3200;
        int frame = 0;
        // W5d: ring values + needle are C-driven (oscillate policies).
        // Java only mirrors the ORIGINAL 100ms session timer + reads the
        // animated values back for the legend labels (poll, no upcall).
        while (frames <= 0 || frame < frames) {
            frame++;
            dv += d1 ? -137 : 116; if (dv > 4500) d1 = true; if (dv < 1400) d1 = false;
            tv += d2 ? -3 : 9;     if (tv > 4500) d2 = true; if (tv < 1400) d2 = false;
            mv += d3 ? -57 : 76;   if (mv > 4500) d3 = true; if (mv < 1400) d3 = false;
            long ms = System.currentTimeMillis() - t0;
            desktop.set(dv); tablet.set(tv); mobile.set(mv);
            // legend text mirrors the C anim phases (no upcalls; the
            // original reads the anim value in its exec cb — here the
            // same waveforms are recomputed for the labels only).
            revenue.set(20 + (int) (40 + 40 * Math.sin(ms / 4100.0 * Math.PI)));
            sales.set(20 + (int) (40 + 40 * Math.sin(ms / 2600.0 * Math.PI + 1)));
            costs.set(20 + (int) (40 + 40 * Math.sin(ms / 2800.0 * Math.PI + 2)));
            mbps.set(10 + (int) (25 + 25 * Math.sin(ms / 4100.0 * Math.PI)));
            visitors.set((int) (ms / 3000));
            pumpFor(host, eventBuf, 10);
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: WidgetsDemo (3 tabs, mount + main-loop pump"
                + (selftest ? ", selftest: C1 slider/tab, calendar pick, theme state, live gauges" : "")
                + ")");
    }

    /**
     * Opt-in contract assertions (DEMO_SELFTEST=1). This is the ONLY place
     * besides the main loop that pumps: each assertion needs the C round
     * trip to settle, so it advances a few ticks before checking — the
     * same advanceTime() pattern the feature examples use. The app path
     * (no env var) never calls this.
     */
    private static void runSelfTest(Host host, ByteBuffer eventBuf,
            State<Integer> activeTab, State<Integer> experience,
            State<String> birthday, State<Boolean> calOpen,
            State<Integer> primaryIdx, State<Integer> desktop, State<Integer> tablet,
            State<Integer> mobile, State<Integer> mbps, State<Integer> revenue,
            State<Integer> sales, State<Integer> costs) throws InterruptedException {
        pumpFor(host, eventBuf, 25);   // let the mount + osc policies settle

        Node tabsNode = host.node("tabs");
        if (tabsNode == null) throw new AssertionError("tabview must mount");
        int tabsId = tabsNode.id();

        submit(host.frame(new EventRecord[]{ valueRecord(tabsId, 1) }));
        if (activeTab.get() != 1) throw new AssertionError("C1: tab sync");
        submit(host.frame(null));
        pumpFor(host, eventBuf, 10);

        Node slider = host.node("exp-slider");
        if (slider == null) throw new AssertionError("experience slider must mount");
        ByteBuffer accept = host.frame(new EventRecord[]{ valueRecord(slider.id(), 75) });
        if (experience.get() != 75) throw new AssertionError("slider state sync");
        assertNoValueEcho(accept, slider.id());
        submit(accept);
        submit(host.frame(null));
        pumpFor(host, eventBuf, 6);

        Node bdayTa = host.node("birthday-ta");
        if (bdayTa == null) throw new AssertionError("birthday textarea");
        submit(host.frame(new EventRecord[]{ inputRecord(bdayTa.id(),
                io.lvjb.generated.LvEventCode.FOCUSED) }));
        if (!calOpen.get()) throw new AssertionError("calendar must open on focus");
        submit(host.frame(null));
        pumpFor(host, eventBuf, 10);
        Node cal = host.node("birthday-cal");
        if (cal == null) throw new AssertionError("calendar node");
        // Screen-level scrim must accompany the calendar (original
        // lv_layer_top 50% grey backdrop, profile.c:408) and unmount with it.
        if (host.node("cal-scrim") == null) throw new AssertionError("calendar scrim");
        cal.command(PropId.CAL_PICK, 1);
        submit(host.store().collectDiff());
        pumpFor(host, eventBuf, 8);
        submit(host.frame(new EventRecord[]{ valueRecord(cal.id(), 19900115) }));
        if (!"15.01.1990".equals(birthday.get()))
            throw new AssertionError("birthday format: " + birthday.get());
        if (calOpen.get()) throw new AssertionError("calendar must close after pick");
        if (host.node("cal-scrim") != null) throw new AssertionError("scrim must unmount with calendar");
        submit(host.frame(null));
        pumpFor(host, eventBuf, 8);

        Node redBtn = host.node("palette-4");
        if (redBtn == null) throw new AssertionError("palette buttons");
        // S3 measurement: the click renders AND collects in one frame, so
        // the re-skin rides this batch. One OP_THEME_SET re-bakes the palette
        // for every themed widget; the shared slots are palette-independent
        // and unchanged, so NO per-node UPDATE may ride along.
        ByteBuffer reskin = host.frame(new EventRecord[]{ clickRecord(redBtn.id()) });
        if (primaryIdx.get() != 4) throw new AssertionError("theme state");
        if (reskin == null) throw new AssertionError("palette switch must emit a batch");
        int[] kinds = opKinds(reskin);
        if (kinds[6] != 1) {
            throw new AssertionError("expected exactly 1 THEME_SET, got " + kinds[6]);
        }
        if (kinds[7] != 1) {
            throw new AssertionError("expected exactly 1 STYLE_DEF (primary text), got "
                    + kinds[7]);
        }
        // The ONLY surviving per-node ops are node-scoped DATA whose colour
        // rides inside the payload: the two chart SERIES blobs. The area
        // fill is a declarative series style (CHART_AREA_FILL) — C reads the
        // series colour at draw time, so a palette switch costs ZERO extra
        // ops for it (the overlay DL mirror is gone). Both pressed overlays
        // stay EMPTY (no selection) and send nothing. Everything else
        // (cards, pages, muted labels, tinted icons, the FAB) refreshes for
        // free via THEME_SET / STYLE_DEF.
        if (kinds[2] != 2) {
            throw new AssertionError("re-skin emitted " + kinds[2]
                    + " per-node UPDATEs; expected 2 (2 chart SERIES; fill is C-side)");
        }
        System.out.println("S3 re-skin ops: theme=" + kinds[6] + " styleDef=" + kinds[7]
                + " update=" + kinds[2] + " create=" + kinds[1]);
        submit(reskin);
        pumpFor(host, eventBuf, 8);
        Node blueBtn = host.node("palette-0");
        submit(host.frame(new EventRecord[]{ clickRecord(blueBtn.id()) }));
        submit(host.frame(null));
        pumpFor(host, eventBuf, 6);

        int before = host.submitCount();
        desktop.set(3000); tablet.set(2000); mobile.set(4000); mbps.set(48);
        revenue.set(72); sales.set(55); costs.set(38);
        submit(host.frame(null));
        pumpFor(host, eventBuf, 10);
        if (host.submitCount() <= before) throw new AssertionError("gauge batch");

        // perf item 2 dogfood gate: a lone mbps tick must re-render ONLY
        // the g3-val scope — the root render counter must not move.
        int rootBefore = host.renderCount();
        int scopeBefore = host.scopeRenderCount();
        mbps.set(49);
        submit(host.frame(null));
        pumpFor(host, eventBuf, 4);
        if (host.renderCount() != rootBefore)
            throw new AssertionError("mbps tick leaked into root render: "
                    + rootBefore + " -> " + host.renderCount());
        if (host.scopeRenderCount() <= scopeBefore)
            throw new AssertionError("mbps tick did not re-render its scope");
        System.out.println("PERF scope gate OK: mbps tick -> root renders +"
                + (host.renderCount() - rootBefore) + ", scope renders +"
                + (host.scopeRenderCount() - scopeBefore));
    }

    private static El page(String name, El content, int vw) {
        // theme pad_normal on tabview pages (lv_theme_default.c:776,313-315):
        // pad_all / pad_row / pad_column = PAD_DEF = DPX(24|20|16)
        // S3: all three pads ride the SHARED page style.
        return El.of(WidgetType.TAB_PAGE.wire).text(name)
                .style(PAGE_SLOT)
                .scrollMode(LvDir.TOP | LvDir.BOTTOM).scrollbarMode(3)
                .children(content);
    }

    private static El profileTab(int primary, int fontLarge,
                                 State<Integer> experience, State<Boolean> teamPlayer,
                                 State<Boolean> hardWorking, State<Integer> gender,
                                 State<String> birthday, State<Boolean> calOpen,
                                 State<Boolean> kbOpen, State<Integer> kbTarget,
                                 int vw, int vh) {
        final boolean large = vw >= 720;
        String avatar = Media.imagePath(new java.io.File(
                System.getProperty("lvjb.demo.assets", "assets/images"),
                "avatar.png").getAbsolutePath());
        El avatarImg = El.of(WidgetType.IMAGE.wire).key("avatar")
                .prop(PropId.IMG_SRC, avatar);
        if (!large) avatarImg = avatarImg.width(80).height(77).prop(PropId.IMG_ZOOM, 128);
        El nameLbl = title("Elena Smith", fontLarge).key("p1-name");
        El dscLbl = El.label().key("p1-dsc")
                .text("This is a short description of me. Take a look at my profile!")
                .width(Layout.pct(100)).height(Layout.contentSize())
                .prop(PropId.LABEL_LONG_MODE, 0)
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_TEXT_OPA, LV_OPA_50).build());
        El emailIcn = El.label().key("p1-email-icn").text("\uF0E0").style(PRIMARY_TEXT_SLOT)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(fontLarge, 0, 0, 0));
        El emailLbl = El.label().key("p1-email-lbl").text("elena@smith.com");
        El callIcn = El.label().key("p1-call-icn").text("\uF095").style(PRIMARY_TEXT_SLOT)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(fontLarge, 0, 0, 0));
        El callLbl = El.label().key("p1-call-lbl").text("+79 246 123 4567");
        // theme styles.btn: pad_ver = PAD_SMALL, pad_hor = PAD_DEF,
        // radius DPX(16|12|8) — Java buttons have no theme, declare it
        int btnPadV = dpx(vw <= 320 ? 10 : vw < 720 ? 12 : 14);
        int btnPadH = dpx(vw <= 320 ? 16 : vw < 720 ? 20 : 24);
        int btnRad = dpx(vw <= 320 || vw < 720 ? 8 : 16);
        El logoutBtn = El.button().key("p1-logout").text("Log out")
                .height(Layout.contentSize()).radius(btnRad)
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_TOP, btnPadV)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_BOTTOM, btnPadV)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_LEFT, btnPadH)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_RIGHT, btnPadH).build());
        El inviteBtn = El.button().key("p1-invite").text("Invite")
                .height(Layout.contentSize()).disabled(true).radius(btnRad)
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_TOP, btnPadV)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_BOTTOM, btnPadV)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_LEFT, btnPadH)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_RIGHT, btnPadH).build());
        if (!large) {
            logoutBtn = logoutBtn.width(Layout.pct(48));
            inviteBtn = inviteBtn.width(Layout.pct(48));
        }
        El panel1;
        if (large) {
            // source grid_1: cols {CONTENT,5,CONTENT,FR2,FR1,FR1}
            panel1 = card(vw).key("p1").width(Layout.pct(100)).height(Layout.contentSize())
                    .prop(PropId.FLEX, Layout.flexClear())
                    .prop(PropId.GRID, Layout.gridContainer(
                            new int[]{Layout.GRID_CONTENT, 5, Layout.GRID_CONTENT,
                                      Layout.gridFr(2), Layout.gridFr(1), Layout.gridFr(1)},
                            new int[]{Layout.GRID_CONTENT, Layout.GRID_CONTENT, 10,
                                      Layout.GRID_CONTENT, Layout.GRID_CONTENT}))
                    .children(
                            avatarImg.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 0, 5,
                                    LvGridAlign.ALIGN_CENTER, LvGridAlign.ALIGN_CENTER)),
                            nameLbl.prop(PropId.GRID_CELL, Layout.gridCell(2, 2, 0, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_CENTER)),
                            dscLbl.prop(PropId.GRID_CELL, Layout.gridCell(2, 4, 1, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_START)),
                            emailIcn.prop(PropId.GRID_CELL, Layout.gridCell(2, 1, 3, 1,
                                    LvGridAlign.ALIGN_CENTER, LvGridAlign.ALIGN_CENTER)),
                            emailLbl.prop(PropId.GRID_CELL, Layout.gridCell(3, 1, 3, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_CENTER)),
                            callIcn.prop(PropId.GRID_CELL, Layout.gridCell(2, 1, 4, 1,
                                    LvGridAlign.ALIGN_CENTER, LvGridAlign.ALIGN_CENTER)),
                            callLbl.prop(PropId.GRID_CELL, Layout.gridCell(3, 1, 4, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_CENTER)),
                            logoutBtn.prop(PropId.GRID_CELL, Layout.gridCell(4, 1, 3, 2,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_CENTER)),
                            inviteBtn.prop(PropId.GRID_CELL, Layout.gridCell(5, 1, 3, 2,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_CENTER)));
        } else {
            panel1 = card(vw).key("p1").width(Layout.pct(100)).height(Layout.contentSize())
                    .children(avatarImg, nameLbl, dscLbl,
                            row(emailIcn, emailLbl).key("p1-email"),
                            row(callIcn, callLbl).key("p1-call"),
                            row(logoutBtn, inviteBtn).key("p1-btnrow"));
        }

        El userNameTa = El.of(WidgetType.TEXTAREA.wire).key("username-ta")
                .width(Layout.pct(100))
                .prop(PropId.ONE_LINE, 1).prop(PropId.PLACEHOLDER, "Your name")
                .prop(PropId.MAX_LENGTH, 32)
                .ref(n -> usernameRef[0] = n)
                .onFocused(() -> { Node n = usernameRef[0];
                                   kbTarget.set(n.id()); kbOpen.set(true);
                                   // original: scroll_to_view_recursive(ta)
                                   n.command(PropId.SCROLL_TO,
                                           PropId.scrollIntoView(n.id(), true, false)); })
                .onDefocused(() -> kbOpen.set(false))
                .on(EventMask.READY, () -> kbOpen.set(false))
                .on(EventMask.CANCEL, () -> kbOpen.set(false));
        El passwordTa = El.of(WidgetType.TEXTAREA.wire).key("password-ta")
                .width(Layout.pct(100))
                .prop(PropId.ONE_LINE, 1).prop(PropId.PASSWORD, 1)
                .prop(PropId.PLACEHOLDER, "Min. 8 chars.")
                .ref(n -> passwordRef[0] = n)
                .onFocused(() -> { Node n = passwordRef[0];
                                   kbTarget.set(n.id()); kbOpen.set(true);
                                   n.command(PropId.SCROLL_TO,
                                           PropId.scrollIntoView(n.id(), true, false)); })
                .onDefocused(() -> kbOpen.set(false))
                .on(EventMask.READY, () -> kbOpen.set(false))
                .on(EventMask.CANCEL, () -> kbOpen.set(false));
        El genderDd = El.of(WidgetType.DROPDOWN.wire).key("gender-dd")
                .width(Layout.pct(100))
                .prop(PropId.OPTIONS, Forms.options("Male", "Female", "Other"))
                .prop(PropId.SELECTED, gender.get())
                .onValueChanged(gender::set);
        El birthdayTa = El.of(WidgetType.TEXTAREA.wire).key("birthday-ta")
                .width(Layout.pct(100))
                .prop(PropId.ONE_LINE, 1)
                .text(birthday.get())
                // source has NO placeholder on the birthday textarea
                .onFocused(() -> calOpen.set(true));
        if (!large) {
            userNameTa = userNameTa.height(44);
            passwordTa = passwordTa.height(44);
            birthdayTa = birthdayTa.height(44);
        }
        El panel2;
        El p2Title = title("Your profile", fontLarge).key("p2-title");
        El unLbl = muted("User name").key("p2-un-lbl");
        El pwLbl = muted("Password").key("p2-pw-lbl");
        El gdLbl = muted("Gender").key("p2-gd-lbl");
        El bdLbl = muted("Birthday").key("p2-bd-lbl");
        int[] g2rows = {Layout.GRID_CONTENT, 5, Layout.GRID_CONTENT, 30,
                        5, Layout.GRID_CONTENT, 30};
        if (large) {
            panel2 = card(vw).key("p2").width(Layout.pct(100)).height(Layout.contentSize())
                    .prop(PropId.FLEX, Layout.flexClear())
                    .prop(PropId.GRID, Layout.gridContainer(
                            new int[]{Layout.gridFr(1), Layout.gridFr(1)}, g2rows))
                    .children(
                            p2Title.prop(PropId.GRID_CELL, Layout.gridCell(0, 2, 0, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_CENTER)),
                            unLbl.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 2, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            userNameTa.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 3, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_CENTER)),
                            pwLbl.prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 2, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            passwordTa.prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 3, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_CENTER)),
                            gdLbl.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 5, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            genderDd.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 6, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_CENTER)),
                            bdLbl.prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 5, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            birthdayTa.prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 6, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_CENTER)));
        } else {
            panel2 = card(vw).key("p2").width(Layout.pct(100)).height(Layout.contentSize())
                    .children(p2Title, unLbl, userNameTa, pwLbl, passwordTa,
                              gdLbl, genderDd, bdLbl, birthdayTa);
        }

        El p3Title = title("Your skills", fontLarge).key("p3-title");
        El expLbl = muted("Experience").key("p3-exp-lbl");
        El slider = El.slider().key("exp-slider").width(Layout.pct(95))
                .minValue(0).maxValue(100)
                .value(experience.get())
                .onValueChanged(experience::set);
        El swTeam = El.of(WidgetType.SWITCH.wire).key("sw-team")
                .checked(teamPlayer.get())
                .onChecked(() -> teamPlayer.set(true))
                .onUnchecked(() -> teamPlayer.set(false));
        El swHard = El.of(WidgetType.SWITCH.wire).key("sw-hard")
                .checked(hardWorking.get())
                .onChecked(() -> hardWorking.set(true))
                .onUnchecked(() -> hardWorking.set(false));
        El tpLbl = muted("Team player").key("p3-tp-lbl");
        El hwLbl = muted("Hard-working").key("p3-hw-lbl");
        El panel3;
        if (large) {
            // source LARGE: hard_working_label col0 / sw2 col1 (row5-6),
            // team_player_label col1 / sw1 col0 — labels sit DIAGONALLY
            // opposite their switches (lv_demo_widgets_profile.c:214-219)
            panel3 = card(vw).key("p3").width(Layout.pct(100)).height(Layout.contentSize())
                    .prop(PropId.FLEX, Layout.flexClear())
                    .prop(PropId.GRID, Layout.gridContainer(
                            new int[]{Layout.gridFr(1), Layout.gridFr(1)}, g2rows))
                    .children(
                            p3Title.prop(PropId.GRID_CELL, Layout.gridCell(0, 2, 0, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_CENTER)),
                            expLbl.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 2, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            slider.prop(PropId.GRID_CELL, Layout.gridCell(0, 2, 3, 1,
                                    LvGridAlign.ALIGN_CENTER, LvGridAlign.ALIGN_CENTER)),
                            hwLbl.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 5, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            swHard.prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 6, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_CENTER)),
                            tpLbl.prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 5, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            swTeam.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 6, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_CENTER)));
        } else {
            panel3 = card(vw).key("p3").width(Layout.pct(100)).height(Layout.contentSize())
                    .children(p3Title, expLbl, slider,
                            row(tpLbl, swTeam).key("p3-tp-row"),
                            row(hwLbl, swHard).key("p3-hw-row"));
        }
        List<El> kids = new ArrayList<>();
        if (large) {
            // Source puts grid_main directly on the TAB PAGE (profile.c:184,
            // `parent` == t1), so the row gap comes from the page's theme
            // pad_normal (PAD_DEF = 20), NOT from a card's PAD_SMALL (11).
            // An extra wrapper box here inherited 11 and lost 9px per gap.
            kids.add(wrap().key("profile-col")
                    .prop(PropId.FLEX, Layout.flexClear())
                    .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                            .num(StyleDescriptor.selector(0, 0),
                                 StyleDescriptor.STYLE_PAD_ROW, dpx(24))
                            .num(StyleDescriptor.selector(0, 0),
                                 StyleDescriptor.STYLE_PAD_COLUMN, dpx(24)).build())
                    .prop(PropId.GRID, Layout.gridContainer(
                            new int[]{Layout.gridFr(1), Layout.gridFr(1)},
                            new int[]{Layout.GRID_CONTENT, Layout.GRID_CONTENT}))
                    .children(
                            panel1.prop(PropId.GRID_CELL, Layout.gridCell(0, 2, 0, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_CENTER)),
                            panel2.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 1, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_START)),
                            panel3.prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 1, 1,
                                    LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_STRETCH))));
        } else {
            kids.add(column(vw, panel1, panel2, panel3).key("profile-col"));
        }
        // Keyboard + calendar are SCREEN-level overlays now (root render):
        // original mounts kb on lv_screen_active() and the calendar on
        // lv_layer_top() with a scrim; tab-internal placement put the kb
        // below the scroll fold and left the calendar without its scrim.
        return wrap()
                .prop(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_COLUMN,
                        LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_START,
                        LvFlexAlign.ALIGN_START, 10, 0))
                .children(kids.toArray(new El[0]));
    }

    private static El analyticsTab(int primary, int fontLarge,
                                   State<Integer> revenue, State<Integer> sales,
                                   State<Integer> costs, State<Integer> desktop,
                                   State<Integer> tablet, State<Integer> mobile,
                                   State<Integer> mbps, State<Integer> visitors,
                                   int vw) {
        final boolean large = vw >= 720;
        int tick = visitors.get();
        int[] vis = new int[12];
        for (int i = 0; i < 12; i++) vis[i] = 10 + ((i * 37 + tick * 11) % 70);
        int[] rev = new int[12], rev2 = new int[12];
        for (int i = 0; i < 12; i++) {
            rev[i] = 10 + ((i * 23 + 5) % 70);
            rev2[i] = 10 + ((i * 41 + 17) % 70);
        }
        byte[] revSeries = Display.seriesMulti(
                new int[]{LvChartAxis.AXIS_PRIMARY_Y, LvChartAxis.AXIS_PRIMARY_Y},
                new int[]{GREY, primary}, new int[][]{rev, rev2});
        byte[] visSeries = Display.series(LvChartAxis.AXIS_PRIMARY_Y, primary, vis);
        El chart1 = chartCard("chart1", "Unique visitors", fontLarge,
                El.of(WidgetType.CHART.wire).key("chart-vis")
                        .width(Layout.pct(200)).height(Layout.pct(100))
                        .borderWidth(0).radius(0)
                        .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
                        .prop(PropId.POINT_COUNT, 12)
                        .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, 0, 100))
                        .prop(PropId.DIV_LINES, Display.divLines(0, 12))
                        .prop(PropId.SERIES, visSeries)
                        // Area fill = declarative series style (prop 152):
                        // C draws it in the chart's OWN pass from the live
                        // line points — same frame/coords/scroll as the line
                        // (SwiftUI AreaMark / Compose drawBehind shape).
                        .prop(PropId.CHART_AREA_FILL, 1),
                new String[]{"Jan", "Feb", "March", "April", "May", "Jun",
                             "July", "Aug", "Sept", "Oct", "Nov", "Dec"}, vw,
                visOverlay(primary, vis, fontNormalOf(fontLarge)));
        El chart2 = chartCard("chart2", "Monthly revenue", fontLarge,
                El.of(WidgetType.CHART.wire).key("chart-rev")
                        .width(Layout.pct(200)).height(Layout.pct(100))
                        .borderWidth(0).radius(0)
                        .prop(PropId.CHART_TYPE, LvChartType.TYPE_BAR)
                        .prop(PropId.POINT_COUNT, 12)
                        .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, 0, 100))
                        .prop(PropId.DIV_LINES, Display.divLines(0, 12))
                        .prop(PropId.SERIES, revSeries),
                new String[]{"I", "II", "III", "IV", "V", "VI",
                             "VII", "VIII", "IX", "X", "XI", "XII"}, vw,
                revOverlay(primary, rev, rev2, fontNormalOf(fontLarge)));

        // source LARGE: scale width pct(100), height = resolved width
        // (card inner width). Fixed px would not track flex stretch.
        int pagePad = dpx(vw <= 320 ? 16 : vw < 720 ? 20 : 24);
        int cardPad = dpx(vw <= 320 ? 16 : vw < 720 ? 20 : 24);
        int innerW = (large ? (vw - 2 * pagePad - 2 * pagePad) / 3
                            : (vw - 2 * pagePad - pagePad) / 2) - 2 * cardPad;
        int gside = large ? innerW : 200;
        El g1scale = El.of(WidgetType.SCALE.wire).key("g1-scale")
                .width(Layout.pct(100)).height(gside)
                .prop(PropId.SCALE_MODE, LvScaleMode.MODE_ROUND_OUTER)
                .prop(PropId.SCALE_POST_DRAW, 1)
                .prop(PropId.TICK_COUNT, 11).prop(PropId.MAJOR_EVERY, 5)
                .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100)
                .padAll(30)
                .children(gaugeArc("g1-a1", 0, BLUE, 15, 20, gaugesMounted.get(), 100, 4100, 2700),
                          gaugeArc("g1-a2", 20, RED, 15, 20, gaugesMounted.get(), 100, 2600, 3200),
                          gaugeArc("g1-a3", 40, GREEN, 15, 20, gaugesMounted.get(), 100, 2800, 1800));
        El gauge1 = gaugeCard(vw, "Monthly Target", fontLarge, g1scale,
                bullet(RED, "Revenue: " + revenue.get() + " %"),
                bullet(BLUE, "Sales: " + sales.get() + " %"),
                bullet(GREEN, "Costs: " + costs.get() + " %"));

        int all = desktop.get() + tablet.get() + mobile.get();
        float a1 = 354f * desktop.get() / all, a2 = 354f * tablet.get() / all;
        El g2scale = El.of(WidgetType.SCALE.wire).key("g2-scale")
                .width(Layout.pct(100)).height(gside)
                .prop(PropId.SCALE_MODE, LvScaleMode.MODE_ROUND_INNER)
                .prop(PropId.SCALE_POST_DRAW, 1)
                .prop(PropId.TICK_COUNT, 11).prop(PropId.MAJOR_EVERY, 1)
                .prop(PropId.ANGLE_RANGE, 360)
                .prop(PropId.SCALE_TEXT_SRC, Display.scaleText(
                        "0", "10", "20", "30", "40", "50", "60", "70", "80", "90"))
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(1, 0),
                             StyleDescriptor.STYLE_LENGTH, 30).build())
                .children(segmentArc("g2-a1", 10, BLUE, 10, 0, a1),
                          segmentArc("g2-a2", 5, RED, 20, a1 + 2, a1 + 2 + a2),
                          segmentArc("g2-a3", 0, GREEN, 30, a1 + a2 + 4, 358));
        El gauge2 = gaugeCard(vw, "Sessions", fontLarge, g2scale,
                bullet(RED, "Desktop: " + desktop.get()),
                bullet(BLUE, "Tablet: " + tablet.get()),
                bullet(GREEN, "Mobile: " + mobile.get()));

        El g3scale = El.of(WidgetType.SCALE.wire).key("g3-scale")
                .width(Layout.pct(100)).height(gside)
                .prop(PropId.SCALE_MODE, LvScaleMode.MODE_ROUND_INNER)
                .prop(PropId.SCALE_POST_DRAW, 1)
                .prop(PropId.MIN_VALUE, 10).prop(PropId.MAX_VALUE, 60)
                .prop(PropId.TICK_COUNT, 21).prop(PropId.MAJOR_EVERY, 4)
                .prop(PropId.ANGLE_RANGE, 225).prop(PropId.ROTATION, 135)
                .prop(PropId.SCALE_SECTIONS, Display.scaleSections(
                        new int[]{0, 40}, new int[]{20, 60},
                        new int[]{BLUE, GREEN}))
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(3, 0),
                             StyleDescriptor.STYLE_LENGTH, 10)
                        .num(StyleDescriptor.selector(1, 0),
                             StyleDescriptor.STYLE_LENGTH, 20).build())
                .prop(PropId.SCALE_LINE_NEEDLE, gside / 2 - 30)
                .prop(PropId.SCALE_NEEDLE_VALUE, 10)
                // W5d needle oscillation, declared (see gaugeArc comment)
                .applyIf(gaugesMounted.get(), a -> a
                        .transition(Transition.oscillate(PropId.SCALE_NEEDLE_VALUE,
                                4100, 800, Transition.Curve.EASE_IN_OUT))
                        .prop(PropId.SCALE_NEEDLE_VALUE, 60))
                .children(
                        // perf item 2 dogfood: the live Mbps readout is a
                        // scope — a 20Hz mbps tick re-renders ONLY this
                        // label, not the 150-node demo tree.
                        El.box().key("g3-val").scope(() ->
                                title(String.valueOf(mbps.get()), fontLarge)
                                        .prop(PropId.ALIGN, LvAlign.TOP_MID)
                                        .x(0).y(gside * 55 / 100)),
                        El.label().key("g3-unit").text("Mbps")
                                .prop(PropId.ALIGN, LvAlign.TOP_MID)
                                .x(34).y(gside * 55 / 100 + fontLarge - fontNormalOf(fontLarge)));
        El gauge3 = gaugeCard(vw, "Network Speed", fontLarge, g3scale,
                bullet(RED, "Low speed"), bullet(BLUE, "Normal Speed"),
                bullet(GREEN, "High Speed"));

        // source: ROW flex; chart2 + gauge1 NEW TRACK always; gauge2/3
        // NEW TRACK only below LARGE. Chart cards h100% max 300.
        chart1 = chart1.height(300)
                .prop(PropId.FLEX_ITEM, Layout.flexItem(1));
        chart2 = chart2.height(300)
                .prop(PropId.FLEX_ITEM, Layout.flexItem(1, true));
        gauge1 = gauge1.prop(PropId.FLEX_ITEM, Layout.flexItem(1, true));
        gauge2 = gauge2.prop(PropId.FLEX_ITEM, Layout.flexItem(1, !large));
        gauge3 = gauge3.prop(PropId.FLEX_ITEM, Layout.flexItem(1, !large));
        // source page gets theme pad_normal: pad_row/col = PAD_DEF (20 at
        // dpi 130 LARGE) — the page itself carries the inter-card gaps
        return wrap()
                .prop(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_ROW,
                        LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_START,
                        LvFlexAlign.ALIGN_START,
                        dpx(vw <= 320 ? 16 : vw < 720 ? 20 : 24),
                        dpx(vw <= 320 ? 16 : vw < 720 ? 20 : 24)))
                .children(keyAll("an-", chart1, chart2, gauge1, gauge2, gauge3));
    }

    private static El gaugeArc(String key, int margin, int color, int width,
                               int startValue, boolean mounted,
                               int oscTarget, int fwdMs, int revMs) {
        // binding parts: 0 MAIN, 1 INDICATOR, 2 KNOB (s_selector table)
        StyleDescriptor.ExtBuilder ext = StyleDescriptor.ext()
                .num(StyleDescriptor.selector(0, 0), StyleDescriptor.STYLE_ARC_OPA, 0)
                .num(StyleDescriptor.selector(1, 0), StyleDescriptor.STYLE_ARC_WIDTH, width)
                .color(StyleDescriptor.selector(1, 0), StyleDescriptor.STYLE_ARC_COLOR,
                       Color.of(color));
        if (margin > 0)
            ext.num(StyleDescriptor.selector(0, 0), StyleDescriptor.STYLE_MARGIN_ALL, margin);
        // W5d oscillation DECLARED (review follow-up): frame 1 mounts the
        // start pose; frame 2 (mounted=true) declares policy+target. C must
        // see the start pose in an EARLIER record, else the reverse leg
        // returns to the widget default. No imperative node.set() escapes.
        El arc = El.of(WidgetType.ARC.wire).key(key)
                .width(Layout.pct(100)).height(Layout.pct(100))
                .prop(PropId.ALIGN, LvAlign.CENTER)
                .prop(PropId.STYLE_CLEAR, StyleDescriptor.selector(2, 0))
                .prop(PropId.CLICKABLE, 0)
                .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100)
                .value(startValue)
                .prop(PropId.STYLE_EXT, ext
                        .num(StyleDescriptor.selector(2, 0),
                             StyleDescriptor.STYLE_BG_OPA, 0).build());
        if (mounted)
            arc = arc.transition(Transition.oscillate(PropId.VALUE, fwdMs, revMs,
                            Transition.Curve.EASE_IN_OUT))
                     .value(oscTarget);
        return arc;
    }

    private static El segmentArc(String key, int margin, int color, int width,
                                 float start, float end) {
        StyleDescriptor.ExtBuilder ext = StyleDescriptor.ext()
                .num(StyleDescriptor.selector(0, 0), StyleDescriptor.STYLE_ARC_OPA, 0)
                .num(StyleDescriptor.selector(0, 0), StyleDescriptor.STYLE_BG_OPA, 0)
                .num(StyleDescriptor.selector(2, 0), StyleDescriptor.STYLE_BG_OPA, 0)
                .num(StyleDescriptor.selector(1, 0), StyleDescriptor.STYLE_ARC_WIDTH, width)
                .num(StyleDescriptor.selector(1, 0), StyleDescriptor.STYLE_ARC_ROUNDED, 0)
                .color(StyleDescriptor.selector(1, 0), StyleDescriptor.STYLE_ARC_COLOR,
                       Color.of(color));
        if (margin > 0)
            ext.num(StyleDescriptor.selector(0, 0), StyleDescriptor.STYLE_MARGIN_ALL, margin);
        return El.of(WidgetType.ARC.wire).key(key)
                .width(Layout.pct(100)).height(Layout.pct(100))
                .prop(PropId.ALIGN, LvAlign.CENTER)
                .prop(PropId.CLICKABLE, 0)
                .prop(PropId.ARC_ANGLE_START, start)
                .prop(PropId.ARC_ANGLE_END, end)
                .prop(PropId.STYLE_EXT, ext.build());
    }

    // --- Chart overlays (pressed feedback only) ------------------------------
    // The area gradient is NOT here anymore: it is a declarative series
    // style (PropId.CHART_AREA_FILL) drawn by C in the chart's own pass —
    // one geometry source, one clock (SwiftUI AreaMark / Compose drawBehind
    // shape). What remains is the pressed-point decoration: white ring +
    // value bubble (LINE) / column shadow + bubble (BAR), painted from
    // ordinary State (selection index, ChartProxy) with generic draw ops.
    // Coordinates: ChartProxy is CONTENT-local; the overlay canvas covers
    // the chart's OBJECT box, so add proxy.ofsX/ofsY (reported by the pull).

    /** Pressed-point ring + value bubble on the visitors LINE chart.
     *  NOT FLOATING: a floating child is skipped by grid item_repos, so
     *  it never gets the cell size NOR scrolls with the wrapper. */
    private static io.lvjb.ui.CanvasEl visOverlay(int primary, int[] vis, int fontSize) {
        return El.canvas().key("chart-vis-overlay")
                .width(Layout.pct(200)).height(Layout.pct(100))
                .prop(PropId.CLICKABLE, 0)
                .draw((scope, size) -> {
                    ChartProxy p = visProxy.get();
                    int pressed = visPressed.get();
                    if (p == null || p.pointCount != vis.length) return;
                    if (pressed < 0 || pressed >= vis.length) return;
                    float ox = p.ofsX, oy = p.ofsY;
                    float cx = ox + p.xOf(pressed), cy = oy + p.yOf(vis[pressed]);
                    // white ring on the indicator (original: outline 2px,
                    // indicator box = LV_DPX(8) square -> r = 4 + 1)
                    float r = dpx(8) / 2f + 1;
                    scope.drawCircle(cx, cy, r, new Stroke(2, 0xFFFFFFFF));
                    valueBubble(scope, String.valueOf(vis[pressed]), cx, cy,
                            primary, fontSize);
                });
    }

    /** BAR chart: pressed column gets a series-colored shadow + bubble.
     *  Column geometry comes from ChartProxy's BAR helpers (same integer
     *  math as lv_chart draw_series_bar); gaps are the theme's DPX pads. */
    private static io.lvjb.ui.CanvasEl revOverlay(int primary, int[] rev, int[] rev2,
                                                  int fontSize) {
        return El.canvas().key("chart-rev-overlay")
                .width(Layout.pct(200)).height(Layout.pct(100))
                .prop(PropId.CLICKABLE, 0)
                .draw((scope, size) -> {
                    ChartProxy p = revProxy.get();
                    int pressed = revPressed.get();
                    if (p == null || pressed < 0 || pressed >= p.pointCount) return;
                    int blockGap = dpx(10), serGap = dpx(2);
                    int blockW = p.barBlockW(blockGap);
                    int colW = p.barColW(blockW, serGap, 2);
                    int[][] data = {rev, rev2};
                    int[] colors = {GREY, primary};
                    float ofsX = p.ofsX;
                    // original: the shadow rides the pressed point of EACH
                    // series (id1 selects the series); bubble shows series 0
                    for (int s = 0; s < 2; s++) {
                        float x = ofsX + p.barColX(pressed, s, blockW, colW, serGap);
                        float y = p.ofsY + p.yOf(data[s][pressed], s);
                        float h = p.ofsY + p.contentH - y;
                        if (h <= 0) continue;
                        scope.raw().boxShadow(x, y, colW, h, dpx(3), 15, 0, 0, 0,
                                Color.of(colors[s]), false);
                    }
                    float bx = ofsX + p.barColX(pressed, 0, blockW, colW, serGap) + colW / 2f;
                    float by = p.ofsY + p.yOf(rev[pressed]);
                    valueBubble(scope, String.valueOf(rev[pressed]), bx, by,
                            GREY, fontSize);
                });
    }

    /** Value bubble: series-colored rounded rect + white text, centered
     *  above the point (original: 15dp gap, 8dp pad, 5dp radius). */
    private static void valueBubble(io.lvjb.ui.draw.DrawScope scope, String text,
                                    float cx, float pointY, int argb, int fontSize) {
        // montserrat glyph metrics: width ~ 0.6*size per digit, height = size
        float tw = text.length() * fontSize * 0.6f;
        float th = fontSize;
        float pad = dpx(8), gap = dpx(15), rad = dpx(5);
        float tx = cx - tw / 2, ty = pointY - gap - th;
        scope.fillRoundRect(tx - pad, ty - pad, tw + 2 * pad, th + 2 * pad,
                rad, Brush.solid(argb));
        scope.drawText(text, tx, ty, TextStyle.builtin(fontSize, 0xFFFFFFFF));
    }

    private static El chartCard(String key, String title, int fontLarge,
                                El chart, String[] horLabels, int vw,
                                io.lvjb.ui.CanvasEl overlay) {
        El verScale = El.of(WidgetType.SCALE.wire).key(key + "-vscale")
                .prop(PropId.SCALE_MODE, LvScaleMode.MODE_VERTICAL_LEFT)
                .prop(PropId.TICK_COUNT, 11).prop(PropId.MAJOR_EVERY, 2)
                .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100)
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_TOP, 8)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_BOTTOM, 8).build())
                .prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 1, 1,
                        LvGridAlign.ALIGN_END, LvGridAlign.ALIGN_STRETCH));
        El horScale = El.of(WidgetType.SCALE.wire).key(key + "-hscale")
                .width(Layout.pct(200)).height(40)
                .prop(PropId.SCALE_MODE, LvScaleMode.MODE_HORIZONTAL_BOTTOM)
                .prop(PropId.TICK_COUNT, 12).prop(PropId.MAJOR_EVERY, 1)
                .prop(PropId.SCALE_TEXT_SRC, Display.scaleText(horLabels))
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_LEFT, 8)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_RIGHT, 8).build())
                .prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 1, 1,
                        LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START));
        // Chart + horizontal scale + (optional) overlay share ONE children()
        // call: children() REPLACES the list, so a second call would drop the
        // chart and scale. The overlay (SwiftUI chartOverlay shape) is a
        // FLOATING canvas stacked on the chart's OBJECT box, same grid cell;
        // it reads selection State + ChartProxy and paints with GENERIC ops.
        El chartEl = chart.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 0, 1,
                LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_STRETCH));
        El wrapper = El.box().key(key + "-wrap")
                .prop(PropId.STYLE_CLEAR, PropId.SELECTOR_ALL)
                .scrollMode(LvDir.LEFT | LvDir.RIGHT).scrollbarMode(3)
                .prop(PropId.SCROLL_CHAIN, 0)
                .prop(PropId.FLEX, Layout.flexClear())
                // original: grid_dsc_array(NULL,NULL) — inherit the card's
                // tracks sliced at this cell (W5d subgrid, v2 wire)
                .prop(PropId.GRID, Layout.subgrid())
                .prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 1, 2,
                        LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_STRETCH));
        if (overlay != null) {
            wrapper = wrapper.children(chartEl, horScale, overlay
                    .prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 0, 1,
                            LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_STRETCH))
                    .element());
        } else {
            wrapper = wrapper.children(chartEl, horScale);
        }
        return card(vw).key(key).width(Layout.pct(100)).height(Layout.contentSize())
                .prop(PropId.FLEX, Layout.flexClear())
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_ROW, 0)
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_COLUMN, 0).build())
                .prop(PropId.GRID, Layout.gridContainer(
                        new int[]{40, Layout.gridFr(1)},
                        new int[]{Layout.GRID_CONTENT, Layout.gridFr(1), 40}))
                .children(
                        title(title, fontLarge).key(key + "-title")
                                .prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 0, 1,
                                        LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_STRETCH)),
                        verScale, wrapper);
    }

    private static El shopTab(int fontLarge, int vw) {
        String clothes = Media.imagePath(new java.io.File(
                System.getProperty("lvjb.demo.assets", "assets/images"),
                "clothes.png").getAbsolutePath());
        int[][] stack = new int[3][7];
        for (int i = 0; i < 7; i++) {
            stack[0][i] = 20 + (i * 7) % 20;
            stack[1][i] = 15 + (i * 11) % 15;
            stack[2][i] = 15 + (i * 5) % 15;
        }
        final boolean large = vw >= 720;
        El sumTitle = title("Monthly Summary", fontLarge).key("sum-title");
        El sumDate = title("8-15 July, 2021", fontLarge).key("sum-date")
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_TEXT_OPA, LV_OPA_50).build());
        El sumAmount = title("$27,123.25", fontLarge).key("sum-amt");
        El sumHint = El.label().key("sum-hint")
                .text("\uF077 17% growth this week").textColor(GREEN);
        El shopChart = El.of(WidgetType.CHART.wire).key("chart-shop")
                .width(Layout.pct(95)).height(180)
                .prop(PropId.CHART_TYPE, LvChartType.TYPE_STACKED)
                .prop(PropId.POINT_COUNT, 7)
                .prop(PropId.DIV_LINES, Display.divLines(6, 0))
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_PAD_COLUMN, dpx(30)).build())
                .prop(PropId.SERIES, Display.seriesMulti(
                        new int[]{0, 0, 0},
                        new int[]{GREEN, BLUE, RED}, stack));
        El summary;
        if (large) {
            summary = card(vw).key("shop-summary").width(Layout.pct(100))
                    .height(Layout.contentSize())
                    .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                            .num(StyleDescriptor.selector(0, 0),
                                 StyleDescriptor.STYLE_PAD_BOTTOM, 30).build())
                    .prop(PropId.FLEX, Layout.flexClear())
                    .prop(PropId.GRID, Layout.gridContainer(
                            new int[]{Layout.gridFr(1), Layout.gridFr(1)},
                            new int[]{Layout.GRID_CONTENT, Layout.GRID_CONTENT, 20,
                                      Layout.GRID_CONTENT, Layout.GRID_CONTENT}))
                    .children(
                            sumTitle.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 0, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            sumDate.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 1, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            sumAmount.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 3, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            sumHint.prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 4, 1,
                                    LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            shopChart.width(Layout.pct(100)).height(Layout.pct(100))
                                    .prop(PropId.GRID_CELL, Layout.gridCell(1, 1, 0, 5,
                                            LvGridAlign.ALIGN_STRETCH, LvGridAlign.ALIGN_STRETCH)));
        } else {
            summary = card(vw).key("shop-summary").width(Layout.pct(100))
                    .height(Layout.contentSize())
                    .children(sumTitle, sumDate, sumAmount, sumHint, shopChart);
        }

        List<El> items = new ArrayList<>();
        items.add(title("Top products", fontLarge));
        String[] prices = {"$722", "$411", "$917", "$64", "$805"};
        for (int i = 0; i < prices.length; i++) {
            // STYLE_CLEAR FIRST: width/height ARE style props in LVGL —
            // declaring them before the clear erases them and the row
            // collapses to content size (the C demo does remove_style_all
            // BEFORE set_size, shop.c:221-222). Same rule as wrap().
            El item = El.box().key("prod-" + i)
                    .prop(PropId.STYLE_CLEAR, PropId.SELECTOR_ALL)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .prop(PropId.GRID, Layout.gridContainer(
                            new int[]{Layout.GRID_CONTENT, 5, Layout.gridFr(1), Layout.gridFr(1)},
                            new int[]{Layout.gridFr(1), Layout.gridFr(1)}))
                    .children(
                            El.of(WidgetType.IMAGE.wire).key("prod-img-" + i)
                                    .prop(PropId.IMG_SRC, clothes)
                                    .prop(PropId.GRID_CELL, Layout.gridCell(0, 1, 0, 2,
                                            LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            El.label().key("prod-name-" + i).text("Blue T-shirt")
                                    .prop(PropId.GRID_CELL, Layout.gridCell(2, 1, 0, 1,
                                            LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_END)),
                            muted("Clothes").key("prod-cat-" + i)
                                    .prop(PropId.GRID_CELL, Layout.gridCell(2, 1, 1, 1,
                                            LvGridAlign.ALIGN_START, LvGridAlign.ALIGN_START)),
                            El.label().key("prod-price-" + i).text(prices[i])
                                    .prop(PropId.GRID_CELL, Layout.gridCell(3, 1, 0, 1,
                                            LvGridAlign.ALIGN_END, LvGridAlign.ALIGN_END)));
            items.add(item);
        }
        // NOTE: source uses height PCT(100) + max-height 300 (shop.c:150).
        // Fixed 300 renders 6px taller than ref (~294): inside wrap()'s
        // CONTENT-height track LVGL resolves the pct against the flex
        // track, but the binding's PCT(100) collapses to 0 there (cards
        // vanish — measured). Keep 300 until pct-in-content-track is
        // understood; the 6px is the only Shop layout delta.
        El products = card(vw).key("shop-products").width(Layout.pct(100))
                .height(300)
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_MAX_HEIGHT, 300).build())
                .children(keyAll("prod-list-", items.toArray(new El[0])));

        El notifications = card(vw).key("shop-notif").width(Layout.pct(100))
                .height(300)
                .prop(PropId.STYLE_EXT, StyleDescriptor.ext()
                        .num(StyleDescriptor.selector(0, 0),
                             StyleDescriptor.STYLE_MAX_HEIGHT, 300).build())
                .children(keyAll("notif-",
                        title("Notification", fontLarge),
                        El.of(WidgetType.CHECKBOX.wire).text("Item purchased"),
                        El.of(WidgetType.CHECKBOX.wire).text("New connection"),
                        El.of(WidgetType.CHECKBOX.wire).text("New subscriber").checked(true),
                        El.of(WidgetType.CHECKBOX.wire).text("New message").disabled(true),
                        El.of(WidgetType.CHECKBOX.wire).text("Milestone reached")
                                .checked(true).disabled(true),
                        El.of(WidgetType.CHECKBOX.wire).text("Out of stock")));

        products = products.prop(PropId.FLEX_ITEM, Layout.flexItem(1, true));
        notifications = notifications.prop(PropId.FLEX_ITEM, Layout.flexItem(1, vw <= 320));
        return wrap()
                .prop(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_ROW_WRAP,
                        LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_START,
                        LvFlexAlign.ALIGN_START, 14, 14))
                .children(keyAll("sh-", summary, products, notifications));
    }

    private static List<El> colorChanger(State<Integer> primaryIdx, State<Boolean> expanded, int vw) {
        boolean open = expanded.get();
        int primary = PALETTES[primaryIdx.get()];
        boolean small = vw <= 320;
        // source (lv_demo_widgets.c color_changer_create): the pill is
        // DPX(60) collapsed / DPX(52) small, aligned -DPX(10); the round
        // toggle BUTTON is a separate floating object, DPX(50)/DPX(42),
        // aligned -DPX(15), pad 10, NO shadow, tint symbol as bg image
        // (inherits theme primary text color on white bg).
        int pill = dpx(small ? 52 : 60);
        int btn = dpx(small ? 42 : 50);
        List<El> dots = new ArrayList<>();
        for (int i = 0; i < PALETTES.length; i++) {
            final int idx = i;
            dots.add(El.button().key("palette-" + i).width(20).height(20)
                    .radius(10).bgColor(PALETTES[i]).padAll(0).borderWidth(0)
                    .opa(open ? 255 : 0)
                    .prop(PropId.CLICKABLE, open ? 1 : 0)
                    .onClicked(() -> { primaryIdx.set(idx); expanded.set(false); }));
        }
        El pillEl = El.box().key("color-changer")
                .width(open ? 260 : pill).height(pill)
                .prop(PropId.FLOATING, 1)
                .prop(PropId.ALIGN, LvAlign.BOTTOM_RIGHT).x(-dpx(10)).y(-dpx(10))
                .bgColor(0xFFFFFFFF).radius(pill / 2).borderWidth(0)
                .padAll(0)
                .prop(PropId.STYLE_EXT, io.lvjb.runtime.StyleDescriptor.ext()
                        .num(io.lvjb.runtime.StyleDescriptor.selector(0, 0),
                             io.lvjb.runtime.StyleDescriptor.STYLE_PAD_RIGHT,
                             small ? dpx(47) : dpx(55)).build())
                .scrollable(false).scrollbarMode(0)
                .prop(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_ROW,
                        LvFlexAlign.ALIGN_SPACE_EVENLY, LvFlexAlign.ALIGN_CENTER,
                        LvFlexAlign.ALIGN_CENTER, 0, 0))
                .transition(io.lvjb.runtime.Transition.of(PropId.WIDTH, 200,
                        io.lvjb.runtime.Transition.Curve.EASE_OUT))
                .children(keyAll("cc-", dots.toArray(new El[0])));
        // source (lv_demo_widgets.c:168-185): btn is a plain themed button
        // — theme default paints primary bg + white text; bg WHITE applies
        // only in LV_STATE_CHECKED (never set here). pad 10, NO shadow,
        // tint symbol as bg image (white via theme text color).
        // S3: bgColor(primary) REMOVED — OP_THEME_SET already re-bakes the
        // theme's primary bg for this button, so declaring it locally was
        // duplicate work that cost one UPDATE per palette switch.
        El toggle = El.button().key("cc-toggle")
                .width(btn).height(btn).radius(btn / 2)
                .padAll(10).borderWidth(0)
                .prop(PropId.SHADOW, io.lvjb.runtime.StyleDescriptor.shadow(
                        0, 0, 0, 0, Color.of(0xFF000000), 0))
                .prop(PropId.FLOATING, 1)
                .prop(PropId.ALIGN, LvAlign.BOTTOM_RIGHT).x(-dpx(15)).y(-dpx(15))
                .onClicked(() -> expanded.set(!expanded.get()))
                .children(El.label().key("cc-tint").text("\uF043")
                        .textColor(0xFFFFFFFF)
                        .prop(PropId.ALIGN, LvAlign.CENTER)
                        // Source draws the tint via bg_image_src, which
                        // renders at bg_image_symbol_font == the theme's
                        // font_normal (16 at LARGE), NOT font_large.
                        .prop(PropId.TEXT_STYLE,
                              io.lvjb.runtime.StyleDescriptor.text(
                                      vw <= 320 ? 12 : vw < 720 ? 14 : 16,
                                      1, 0, 0)));
        // floating siblings directly under root — source parents both to
        // the tabview (full-screen); any smaller wrapper would mis-anchor
        // BOTTOM_RIGHT
        return List.of(pillEl, toggle);
    }

    private static El card() {
        return card(Integer.MAX_VALUE);
    }

    /** Size-aware card — theme picks the DPX arguments by disp_size
     *  (lv_theme_default.c PAD_DEF / PAD_SMALL / RADIUS_DEFAULT). */
    private static El card(int vw) {
        boolean small = vw <= 320, medium = vw < 720;
        int padDef = dpx(small ? 16 : medium ? 20 : 24);
        int padSmall = dpx(small ? 10 : medium ? 12 : 14);
        int radius = dpx(small || medium ? 8 : 12);
        // S3: pad/radius come from the SHARED card style (one lv_style_t
        // for every card). The flex descriptor stays local: it is per-card
        // layout, not a shared look.
        return El.box().style(CARD_SLOT)
                .prop(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_COLUMN,
                        LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_START,
                        LvFlexAlign.ALIGN_START, padSmall, padSmall));
    }

    private static El[] keyAll(String prefix, El[] kids, El... tail) {
        El[] all = new El[kids.length + tail.length];
        System.arraycopy(kids, 0, all, 0, kids.length);
        System.arraycopy(tail, 0, all, kids.length, tail.length);
        return keyAll(prefix, all);
    }

    private static El[] keyAll(String prefix, El... kids) {
        El[] ks = new El[kids.length];
        for (int i = 0; i < kids.length; i++)
            ks[i] = kids[i].key == null ? kids[i].key(prefix + i) : kids[i];
        return ks;
    }

    /** Transparent layout wrapper.
     *
     *  A plain El.box() is an lv_obj_t, so the default theme attaches
     *  styles.card to it (lv_theme_default.c:808): OPAQUE white bg + border +
     *  radius + PAD_DEF. borderWidth(0)/padAll(0) only override two of those
     *  — the white background still paints over the page's grey. The C demo
     *  never has this problem because it puts layouts directly on the tab
     *  page, or calls lv_obj_remove_style(wrapper, NULL, LV_PART_MAIN)
     *  (analytics.c:559). STYLE_CLEAR(SELECTOR_ALL) is our equivalent.
     *
     *  ORDER MATTERS: STYLE_CLEAR must be declared BEFORE any local prop,
     *  otherwise it wipes the props declared ahead of it. */
    /** lv_color.h:47 — LV_OPA_50 is 127, NOT 128. Using 128 shifts every
     *  blended muted-text pixel by one level (145 -> 144). */
    private static final int LV_OPA_50 = 127;

    private static El wrap() {
        return El.box().prop(PropId.STYLE_CLEAR, PropId.SELECTOR_ALL)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .borderWidth(0).padAll(0).scrollable(false).scrollbarMode(0);
    }

    private static El column(int vw, El... kids) {
        El[] ks = new El[kids.length];
        for (int i = 0; i < kids.length; i++)
            ks[i] = kids[i].key == null ? kids[i].key("col-" + i) : kids[i];
        int gap = dpx(vw <= 320 ? 16 : vw < 720 ? 20 : 24);
        return wrap()
                .prop(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_COLUMN,
                        LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_START,
                        LvFlexAlign.ALIGN_START, gap, gap))
                .children(ks);
    }

    private static int fontNormalOf(int fontLarge) {
        return fontLarge == 24 ? 16 : fontLarge == 20 ? 14 : 12;
    }

    private static El title(String text, int fontLarge) {
        return El.label().text(text)
                .prop(PropId.TEXT_STYLE, StyleDescriptor.text(fontLarge, 0, 0, 0));
    }

    private static El muted(String text) {
        // S3: one shared style for every muted label in the demo.
        return El.label().text(text).style(MUTED_SLOT);
    }

    private static El row(El... kids) {
        return wrap()
                .prop(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_ROW,
                        LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_CENTER,
                        LvFlexAlign.ALIGN_START, 0, 8))
                .children(keyAll("row-", kids));
    }

    private static El gaugeCard(int vw, String title, int fontLarge, El scale, El... legend) {
        List<El> kids = new ArrayList<>();
        kids.add(title(title, fontLarge));
        kids.add(scale);
        for (El l : legend) kids.add(l);
        return card(vw).width(Layout.pct(100)).height(Layout.contentSize())
                .children(keyAll("gc-", kids.toArray(new El[0])));
    }

    private static El bullet(int color, String text) {
        return row(El.box().width(13).height(13).radius(7).bgColor(color)
                        .borderWidth(0).padAll(0).scrollable(false).scrollbarMode(0),
                El.label().text(text));
    }

    private static EventRecord valueRecord(int nodeId, int value) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_VALUE)
         .putShort((short) io.lvjb.generated.LvEventCode.VALUE_CHANGED)
         .putInt(nodeId).putInt(1).putInt(value).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static EventRecord clickRecord(int nodeId) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.CLICKED)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static EventRecord inputRecord(int nodeId, int code) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT).putShort((short) code)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static void assertNoValueEcho(ByteBuffer batch, int nodeId) {
        if (batch == null) return;
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort(); int vt = b.get();
                    if (id == nodeId && prop == PropId.VALUE)
                        throw new AssertionError("C1 violated: VALUE echo");
                    if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else b.getInt();
                }
            } else if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
        }
    }

    private static void pumpFor(Host host, ByteBuffer eventBuf, int ticks)
            throws InterruptedException {
        for (int i = 0; i < ticks; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            submit(host.frame(rs));
            Thread.sleep(10);
        }
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }

    /** Histogram of op kinds in a batch (index = op code). Walks payloads
     *  without interpreting them; used by the S3 re-skin measurement. */
    private static int[] opKinds(ByteBuffer batch) {
        int[] h = new int[16];
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get();
            h[op]++;
            if (op == 1) { b.getInt(); b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                b.getInt();
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    b.getShort();
                    int vt = b.get();
                    if (vt == 1 || vt == 2 || vt == 3) b.getInt();
                    else if (vt == 4) { int l = b.getShort(); b.position(b.position() + l); }
                    else if (vt == 5) { int l = b.getInt(); b.position(b.position() + l); }
                    else throw new AssertionError("bad vt " + vt);
                }
            }
            else if (op == 3) b.getInt();
            else if (op == 4) { b.getInt(); b.getInt(); b.getShort(); }
            else if (op == 5) { b.getInt(); b.getShort(); }
            else if (op == 6) b.position(b.position() + 12);
            else if (op == 7) {
                b.getInt(); b.get(); b.get();
                int n = b.getShort();
                b.position(b.position() + n * 8);
            }
            else if (op == 8) b.getInt();
            else throw new AssertionError("bad op " + op);
        }
        return h;
    }
}
