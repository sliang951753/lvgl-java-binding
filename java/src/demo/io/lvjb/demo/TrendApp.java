package io.lvjb.demo;

import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.Decimator;
import io.lvjb.ui.El;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.State;

/**
 * Plan v2 Batch 4.5 — Industrial trend console: REAL-TIME + HISTORICAL trends.
 *
 * <p>Real-time: a bounded ring buffer (no virtualization needed) streamed into an
 * LVGL chart with area fill — the Compose/SwiftUI sliding-window approach.
 *
 * <p>Historical: 200,000 synthetic samples. Loading/drawing them all is impossible,
 * so the visible time window is queried and <em>decimated</em> to ~chart-width
 * points (min/max per bucket preserves transients). This is data-domain
 * virtualization: render cost is O(visible pixels), not O(total samples) — the
 * Vico / SwiftUI Charts / TradingView pattern. Supports range query, pan (◀ ▶),
 * zoom (+/−), and cursor value reading (chart pressed-point → sample → time/value).
 *
 * <p>Run: {@code -Dlvjb.demo.frames=N} (headless selftest with DEMO_SELFTEST=1),
 * optional {@code -Dlvjb.demo.width/height}. SDL interactive otherwise.
 */
public final class TrendApp {

    private static final int BG = 0xFF101418, PANEL = 0xFF1C2230, TXT = 0xFFD8E0EA;
    private static final int DIM = 0xFF9AA4B2, ACCENT = 0xFF7FD4FF, GREEN = 0xFF6FE08A;
    private static final int AMBER = 0xFFFFC857, LINE_A = 0xFF4FC3F7, LINE_B = 0xFFFFB74D;

    // ---- state -------------------------------------------------------------
    static final class TrendState {
        static final int RT_N = 120;                 // realtime ring length
        static final int HIST_N = 200000;            // historical sample count
        static final long DT_MS = 60000;             // 1 sample / minute
        static final long T0 = 1700000000000L;       // epoch base

        final State<Integer> tab = State.of(0);      // 0 realtime, 1 historical
        // realtime
        final int[] rtA = new int[RT_N], rtB = new int[RT_N];
        final State<Boolean> paused = State.of(false);
        final State<Integer> rtTick = State.of(0);
        int rtPhase = 0;
        // historical
        final int[] hist = new int[HIST_N];
        final State<Integer> winStart = State.of(0);
        final State<Integer> winSpan = State.of(20000);
        final State<Integer> cursorSample = State.of(-1);
        final State<Integer> cursorValue = State.of(0);
        // cached decimation (keyed by window) so cursor-only changes don't re-decimate
        int cacheStart = -1, cacheSpan = -1, cacheBuckets = -1;
        Decimator.Result cache;

        TrendState() {
            for (int i = 0; i < RT_N; i++) { rtA[i] = 500; rtB[i] = 400; }
            java.util.Random rnd = new java.util.Random(42);
            for (int i = 0; i < HIST_N; i++) {
                double daily = 80 * Math.sin(i * 2 * Math.PI / 1440.0);
                double fast = 18 * Math.sin(i * 0.05);
                int v = (int) (220 + daily + fast + rnd.nextInt(12) - 6);
                if (i % 4999 == 0) v += 380;          // periodic spike
                if (i % 7919 == 0) v -= 260;          // periodic dip
                hist[i] = v;
            }
        }

        void tickRealtime() {
            if (paused.get()) return;
            rtPhase++;
            int a = (int) (500 + 220 * Math.sin(rtPhase * 0.10) + 40 * Math.sin(rtPhase * 0.4));
            int b = (int) (420 + 160 * Math.sin(rtPhase * 0.07 + 1.0));
            System.arraycopy(rtA, 1, rtA, 0, RT_N - 1); rtA[RT_N - 1] = a;
            System.arraycopy(rtB, 1, rtB, 0, RT_N - 1); rtB[RT_N - 1] = b;
            rtTick.set(rtTick.get() + 1);
        }

        Decimator.Result query(int buckets) {
            int s = winStart.get(), span = winSpan.get();
            if (cache != null && s == cacheStart && span == cacheSpan && buckets == cacheBuckets)
                return cache;
            int from = clamp(s, 0, HIST_N);
            int to = clamp(s + span, 0, HIST_N);
            cache = Decimator.minMax(hist, from, to, buckets);
            cacheStart = s; cacheSpan = span; cacheBuckets = buckets;
            return cache;
        }

        void pan(int deltaSamples) {
            winStart.set(clamp(winStart.get() + deltaSamples, 0, HIST_N - 1));
            cursorSample.set(-1);
        }
        void zoom(double factor) {
            int span = clamp((int) (winSpan.get() * factor), 200, HIST_N);
            int center = winStart.get() + winSpan.get() / 2;
            winSpan.set(span);
            winStart.set(clamp(center - span / 2, 0, HIST_N - span));
            cursorSample.set(-1);
        }
        void setRange(int span) {
            winSpan.set(clamp(span, 200, HIST_N));
            winStart.set(clamp(winStart.get(), 0, HIST_N - winSpan.get()));
            cursorSample.set(-1);
        }
        void onCursor(int decimatedIdx, int chartValue, int buckets) {
            if (decimatedIdx < 0) return;   // release/press-lost: keep last cursor (sticky readout)
            Decimator.Result r = query(buckets);
            if (decimatedIdx >= r.size()) return;
            int src = r.sourceIndex[decimatedIdx];
            cursorSample.set(src);
            cursorValue.set(hist[src]);
        }
        static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
        static String timeOf(long sample) {
            long ms = T0 + sample * DT_MS;
            java.time.Instant inst = java.time.Instant.ofEpochMilli(ms);
            return java.time.ZonedDateTime.ofInstant(inst, java.time.ZoneOffset.UTC)
                    .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"));
        }
    }

    // ---- UI ----------------------------------------------------------------
    private static El button(String key, String label, int bg, Runnable onClick) {
        return El.button().key(key).height(30).padAll(8).bgColor(bg)
                .radius(4).borderWidth(0).scrollOnFocus(false)
                .onClicked(() -> onClick.run())
                .children(El.label().text(label).textColor(0xFFFFFFFF));
    }

    private static El chart(String key, int width, int height, int pointCount,
                            int yMin, int yMax, int[] a, int[] b, int fillMask) {
        int[][] series = b == null ? new int[][]{a} : new int[][]{a, b};
        int[] axes = new int[series.length], colors = new int[series.length];
        for (int i = 0; i < series.length; i++) {
            axes[i] = LvChartAxis.AXIS_PRIMARY_Y;
            colors[i] = i == 0 ? LINE_A : LINE_B;
        }
        int span = Math.max(yMax - yMin, 1);
        int lo = yMin - span / 10, hi = yMax + span / 10;
        return El.chart().key(key).width(width).height(height)
                .bgColor(0xFF141922).borderWidth(0).radius(4)
                .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
                .prop(PropId.POINT_COUNT, pointCount)
                .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, lo, hi))
                .prop(PropId.DIV_LINES, Display.divLines(4, 6))
                .prop(PropId.SERIES, Display.seriesMulti(axes, colors, series))
                .prop(PropId.CHART_AREA_FILL, fillMask);
    }

    private static El realtimePane(TrendState st, int vw, int vh) {
        int cw = vw - 24, ch = vh - 150;
        int[] a = st.rtA.clone(), b = st.rtB.clone();
        return El.column(8).key("rt-pane").width(vw).height(vh - 44).padAll(8)
                .bgColor(BG).scrollable(false)
                .children(
                        El.label().key("rt-hdr")
                                .text("REAL-TIME | 2 channels | 120-pt | tick " + st.rtTick.get())
                                .textColor(ACCENT),
                        El.box().key("rt-chart-box").width(cw).height(ch)
                                .bgColor(PANEL).radius(6).padAll(6).scrollable(false)
                                .children(chart("rt-chart", cw - 12, ch - 12, TrendState.RT_N,
                                        0, 800, a, b, 3)),
                        El.row(8).key("rt-ctrl").width(Layout.pct(100)).height(32)
                                .scrollable(false).bgColor(0x00000000).borderWidth(0).padAll(0)
                                .children(
                                button("rt-pause", st.paused.get() ? "Resume" : "Pause",
                                        0xFF2D6CDF, () -> st.paused.set(!st.paused.get())),
                                El.label().key("rt-leg-a").text("Temperature").textColor(LINE_A),
                                El.label().key("rt-leg-b").text("Pressure").textColor(LINE_B)));
    }

    private static El historicalPane(TrendState st, int vw, int vh) {
        int cw = vw - 24, ch = vh - 140;
        int buckets = Math.max(Math.min(cw - 12, 256), 16);   // SERIES cap 512 -> <=256 buckets
        Decimator.Result r = st.query(buckets);
        int cs = st.cursorSample.get();
        String readout = cs < 0 ? "cursor: tap the chart to read a value"
                : "cursor: " + TrendState.timeOf(cs) + "   |   "
                        + String.format("%.1f C", st.cursorValue.get() / 10.0);
        String status = TrendState.HIST_N + " samples | " + r.size() + " pts | span " + st.winSpan.get();
        return El.column(6).key("hist-pane").width(vw).height(vh - 44).padAll(8)
                .bgColor(BG).scrollable(false)
                .children(
                        El.label().key("hist-status").text(status).textColor(DIM),
                        El.box().key("hist-chart-box").width(cw).height(ch)
                                .bgColor(PANEL).radius(6).padAll(6).scrollable(false)
                                .children(chart("hist-chart", cw - 12, ch - 12, r.size(),
                                        r.yMin, r.yMax, r.values, null, 1)
                                        .onChartPressed((idx, val) -> st.onCursor(idx, val, buckets))),
                        El.label().key("hist-readout").text(readout)
                                .textColor(cs < 0 ? DIM : GREEN),
                        El.row(6).key("hist-ctrl").width(Layout.pct(100)).scrollable(false)
                                .bgColor(0x00000000).borderWidth(0).padAll(0).children(
                                button("h-left", "<", 0xFF2A3140, () -> st.pan(-st.winSpan.get() / 4)),
                                button("h-right", ">", 0xFF2A3140, () -> st.pan(st.winSpan.get() / 4)),
                                button("h-zout", "-", 0xFF2A3140, () -> st.zoom(1.6)),
                                button("h-zin", "+", 0xFF2A3140, () -> st.zoom(0.625)),
                                button("h-1k", "1k", 0xFF2D6CDF, () -> st.setRange(1000)),
                                button("h-10k", "10k", 0xFF2D6CDF, () -> st.setRange(10000)),
                                button("h-all", "All", 0xFF2D6CDF, () -> st.setRange(TrendState.HIST_N))));
    }

    private static El root(TrendState st, int vw, int vh) {
        int tab = st.tab.get();
        return El.column(0).key("trend-root").width(vw).height(vh).bgColor(BG)
                .scrollable(false).padAll(0).borderWidth(0)
                .children(
                        El.row(6).key("trend-tabs").width(vw).height(44).padAll(8)
                                .bgColor(PANEL).scrollable(false).borderWidth(0).children(
                                El.label().key("trend-title").text("TREND CONSOLE").textColor(ACCENT).flexGrow(1),
                                button("tab-rt", "Realtime", tab == 0 ? 0xFF2D6CDF : 0xFF2A3140,
                                        () -> st.tab.set(0)),
                                button("tab-hist", "Historical", tab == 1 ? 0xFF2D6CDF : 0xFF2A3140,
                                        () -> st.tab.set(1))),
                        El.scope("trend-body", () -> tab == 0
                                ? realtimePane(st, vw, vh)
                                : historicalPane(st, vw, vh)));
    }

    // ---- selftest ----------------------------------------------------------
    private static void runSelfTest(HostPump pump, TrendState st, int vw, int vh) {
        for (int i = 0; i < 5; i++) pump.tick();
        if (pump.host().node("rt-chart") == null)
            throw new AssertionError("realtime chart must mount");
        int t0 = st.rtTick.get();
        for (int i = 0; i < 10; i++) { st.tickRealtime(); pump.tick(); }
        if (st.rtTick.get() <= t0) throw new AssertionError("realtime tick must advance");

        // switch to historical
        st.tab.set(1);
        for (int i = 0; i < 5; i++) pump.tick();
        if (pump.host().node("hist-chart") == null)
            throw new AssertionError("historical chart must mount");
        int buckets = Math.max(Math.min(vw - 36, 256), 16);
        Decimator.Result r = st.query(buckets);
        if (r.size() > 2 * buckets)
            throw new AssertionError("historical must decimate to <=2*buckets, got " + r.size());
        if (r.size() >= TrendState.HIST_N)
            throw new AssertionError("must not load all samples");

        // pan + zoom + range query
        int s0 = st.winStart.get();
        st.pan(5000); pump.tick();
        if (st.winStart.get() == s0) throw new AssertionError("pan must move window");
        int span0 = st.winSpan.get();
        st.zoom(0.5); pump.tick();
        if (st.winSpan.get() >= span0) throw new AssertionError("zoom-in must shrink span");
        st.setRange(1000); pump.tick();
        if (st.winSpan.get() != 1000) throw new AssertionError("range query must set span");
        Decimator.Result r2 = st.query(buckets);
        if (r2.size() > 2 * buckets) throw new AssertionError("still bounded after query");

        // cursor mapping (decimated index -> original sample)
        st.onCursor(0, 0, buckets);
        if (st.cursorSample.get() < 0) throw new AssertionError("cursor must map to a sample");
        int src = st.cursorSample.get();
        if (st.cursorValue.get() != st.hist[src])
            throw new AssertionError("cursor value must equal original sample");

        // back to realtime keepAlive-ish: tab switch re-mounts cleanly
        st.tab.set(0); pump.tick();
        if (pump.host().node("rt-chart") == null)
            throw new AssertionError("realtime must remount on tab return");
    }

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 480);
        int vh = Integer.getInteger("lvjb.demo.height", 320);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "Trend Console — lvjb");
        TrendState st = new TrendState();
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        try (HostPump pump = new HostPump(store, dispatcher, () -> root(st, vw, vh),
                HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
            pump.tick();
            if (selftest) {
                runSelfTest(pump, st, vw, vh);
            }
            System.out.println("TREND RUNNING");
            int frame = 0;
            while (maxFrames <= 0 || frame < maxFrames) {
                frame++;
                if (frame % 6 == 0) st.tickRealtime();   // ~10 Hz at 60 fps
                pump.tick();
                Thread.sleep(16);
            }
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: TrendApp (realtime ring + historical "
                + TrendState.HIST_N + " samples decimated, query/pan/zoom/cursor)");
    }
}