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
        static final int HIST_N = 200000;            // initial recorded samples
        static final int HIST_CAP = 400000;          // growable buffer capacity
        static final long DT_MS = 60000;             // 1 sample / minute
        static final long T0 = 1700000000000L;       // epoch base

        final State<Integer> tab = State.of(0);      // 0 realtime, 1 historical
        // realtime
        final int[] rtA = new int[RT_N], rtB = new int[RT_N];
        final State<Boolean> paused = State.of(false);
        final State<Integer> rtTick = State.of(0);
        int rtPhase = 0;
        // historical: a growable recorded series. histLive = "follow the tail":
        // new samples append and the window tracks the latest span. Any query /
        // pan / zoom / cursor interaction pauses following (freezes the view).
        final int[] hist = new int[HIST_CAP];
        final int[] histB = new int[HIST_CAP];   // 2nd channel: pressure (kPa x10), independent Y axis
        int histSize = HIST_N;
        final State<Boolean> histLive = State.of(true);
        final State<Integer> winStart = State.of(HIST_N - 20000);
        final State<Integer> winSpan = State.of(20000);
        final State<Integer> cursorSample = State.of(-1);
        final State<Integer> cursorValue = State.of(0);
        final State<Integer> cursorPoint = State.of(-1);   // decimated idx for the chart cursor
        // Independent per-axis Y control: each axis toggles between auto-fit and a
        // locked range (captured when the user switches that axis to Fixed). Axis 1
        // = primary (left, temperature C); axis 2 = secondary (right, pressure kPa).
        final State<Boolean> y1Auto = State.of(true);
        int y1FixLo = -60, y1FixHi = 700;
        final State<Boolean> y2Auto = State.of(true);
        int y2FixLo = 950, y2FixHi = 1080;
        int dragY2Min, dragY2Max;  // secondary y range held for the duration of a drag
        // cached decimation (keyed by window) so cursor-only changes don't re-decimate
        int cacheStart = -1, cacheSpan = -1, cacheBuckets = -1;
        Decimator.Result cache;
        // Stable absolute-grid LOD (level-of-detail) decimation, keyed by zoom (step).
        // Used for ALL rendering (normal + drag) so panning never re-samples or
        // switches representation — the TradingView / SwiftUI Charts approach: an
        // immutable data model + a continuous viewport transform, no per-frame morph.
        Decimator.Result lod;
        int lodStep, lodFrom, lodTo;
        int dragYMin, dragYMax;    // y range held fixed for the duration of a pan drag
        boolean dragYSet;

        TrendState() {
            for (int i = 0; i < RT_N; i++) { rtA[i] = 500; rtB[i] = 400; }
            java.util.Random rnd = new java.util.Random(42);
            for (int i = 0; i < HIST_N; i++) { hist[i] = sample(i, rnd); histB[i] = sampleB(i, rnd); }
        }

        private static int sample(int i, java.util.Random rnd) {
            double daily = 80 * Math.sin(i * 2 * Math.PI / 1440.0);
            double fast = 18 * Math.sin(i * 0.05);
            int v = (int) (220 + daily + fast + rnd.nextInt(12) - 6);
            if (i % 4999 == 0) v += 380;          // periodic spike
            if (i % 7919 == 0) v -= 260;          // periodic dip
            return v;
        }
        /** Pressure channel (kPa x10): a different unit + scale, drawn on its own
         *  (secondary) Y axis so the two ranges are controlled independently. */
        private static int sampleB(int i, java.util.Random rnd) {
            double slow = 28 * Math.sin(i * 2 * Math.PI / 2600.0);
            double fast = 9 * Math.sin(i * 0.031 + 1.3);
            int v = (int) (1013 + slow + fast + rnd.nextInt(8) - 4);
            if (i % 6011 == 0) v += 45;           // occasional pressure bump
            return v;
        }
        private final java.util.Random liveRnd = new java.util.Random(7);

        void tickRealtime() {
            if (paused.get()) return;
            rtPhase++;
            int a = (int) (500 + 220 * Math.sin(rtPhase * 0.10) + 40 * Math.sin(rtPhase * 0.4));
            int b = (int) (420 + 160 * Math.sin(rtPhase * 0.07 + 1.0));
            System.arraycopy(rtA, 1, rtA, 0, RT_N - 1); rtA[RT_N - 1] = a;
            System.arraycopy(rtB, 1, rtB, 0, RT_N - 1); rtB[RT_N - 1] = b;
            rtTick.set(rtTick.get() + 1);
        }

        /** Append one live sample to the historical series. While histLive, the
         *  window follows the tail; otherwise the view stays frozen (data still
         *  accumulates in the background). */
        void liveTick() {
            if (histSize >= HIST_CAP) return;
            hist[histSize] = sample(histSize, liveRnd);
            histB[histSize] = sampleB(histSize, liveRnd);
            histSize++;
            if (histLive.get()) {
                winStart.set(clamp(histSize - winSpan.get(), 0, histSize - 1));
                cursorSample.set(-1);
                cursorPoint.set(-1);
            }
        }

        Decimator.Result query(int buckets) {
            int s = winStart.get(), span = winSpan.get();
            if (cache != null && s == cacheStart && span == cacheSpan && buckets == cacheBuckets)
                return cache;
            int from = clamp(s, 0, histSize);
            int to = clamp(s + span, 0, histSize);
            cache = Decimator.minMax(hist, from, to, buckets);
            cacheStart = s; cacheSpan = span; cacheBuckets = buckets;
            return cache;
        }

        private void pauseFollow() { histLive.set(false); cursorSample.set(-1); cursorPoint.set(-1); }

        /** The decimation to render — ALWAYS a rigid slice of one stable absolute-grid
         *  LOD, for both normal viewing and panning. The LOD is rebuilt only when the
         *  zoom (bucket step) changes or the window leaves its cached region; panning
         *  just slides the slice, so the points never re-sample or jump. The y range
         *  auto-fits the visible slice normally and is held fixed during a pan drag. */
        Decimator.Result viewResult(int buckets) {
            int span = winSpan.get(), s = winStart.get();
            int per = Math.max(buckets - 2, 1);
            int step = Math.max(1, (span + per - 1) / per);   // ceil(span/per): slice <=512
            if (lod == null || step != lodStep || s < lodFrom || s + span > lodTo) {
                int from = clamp(s - span, 0, histSize);
                int to = clamp(s + 2 * span, 0, histSize);
                from = (from / step) * step;                   // align to absolute grid
                int b = Math.max(1, (to - from) / step);
                to = Math.min(from + b * step, histSize);
                lod = Decimator.minMax(hist, from, to, b);
                lodStep = step; lodFrom = from; lodTo = to;
            }
            int[] si = lod.sourceIndex;
            int lo = lowerBound(si, s), hi = lowerBound(si, s + span + 1);
            if (hi - lo > 512) hi = lo + 512;                  // SERIES cap safety
            if (hi <= lo) return query(buckets);
            int yMin, yMax;
            if (!y1Auto.get()) {                               // user locked the primary Y
                yMin = y1FixLo; yMax = y1FixHi;
            } else if (dragMode == 3 && dragYSet) {            // hold y for the whole drag
                yMin = dragYMin; yMax = dragYMax;
            } else {                                           // auto-fit the visible slice
                yMin = Integer.MAX_VALUE; yMax = Integer.MIN_VALUE;
                for (int i = lo; i < hi; i++) {
                    int v = lod.values[i]; if (v < yMin) yMin = v; if (v > yMax) yMax = v;
                }
                if (yMin > yMax) { yMin = 0; yMax = 0; }
            }
            return Decimator.slice(lod, lo, hi, yMin, yMax);
        }

        /** First index with a[i] >= key (a is ascending). */
        private static int lowerBound(int[] a, int key) {
            int lo = 0, hi = a.length;
            while (lo < hi) { int m = (lo + hi) >>> 1; if (a[m] < key) lo = m + 1; else hi = m; }
            return lo;
        }

        /** Toggle the PRIMARY (left) Y axis between auto-fit and a locked range.
         *  Switching to Fixed captures the CURRENT visible range (no jump). */
        void toggleY1Auto(int buckets) {
            if (y1Auto.get()) {                      // Auto -> Fixed: lock current range
                Decimator.Result r = viewResult(buckets);
                int span = Math.max(r.yMax - r.yMin, 1);
                y1FixLo = r.yMin - span / 10; y1FixHi = r.yMax + span / 10;
            }
            y1Auto.set(!y1Auto.get());
            panRev.set(panRev.get() + 1);            // recompose so the new range applies now
        }

        /** Toggle the SECONDARY (right) Y axis independently of the primary. */
        void toggleY2Auto(int buckets) {
            if (y2Auto.get()) {
                int[] yr = secondaryRange(viewResult(buckets));
                int span = Math.max(yr[1] - yr[0], 1);
                y2FixLo = yr[0] - span / 10; y2FixHi = yr[1] + span / 10;
            }
            y2Auto.set(!y2Auto.get());
            panRev.set(panRev.get() + 1);
        }

        /** Secondary Y range honoring its own auto/fix toggle and the drag hold:
         *  locked when Fixed, held during a pan drag, else auto-fit to the slice. */
        int[] secondaryRange(Decimator.Result r) {
            if (!y2Auto.get()) return new int[]{ y2FixLo, y2FixHi };
            if (dragMode == 3 && dragYSet) return new int[]{ dragY2Min, dragY2Max };
            int[] b = secondaryValues(r);
            int mn = Integer.MAX_VALUE, mx = Integer.MIN_VALUE;
            for (int v : b) { if (v < mn) mn = v; if (v > mx) mx = v; }
            if (mn > mx) { mn = 0; mx = 0; }
            return new int[]{ mn, mx };
        }

        /** Pressure samples aligned to the SAME decimated points as the primary
         *  series (sample histB at the primary slice's sourceIndex), so the two
         *  channels share x positions while keeping independent Y axes/units. */
        int[] secondaryValues(Decimator.Result r) {
            int[] b = new int[r.size()];
            for (int i = 0; i < r.size(); i++) {
                int src = r.sourceIndex[i];
                b[i] = (src >= 0 && src < histSize) ? histB[src] : 0;
            }
            return b;
        }

        void pan(int deltaSamples) {
            pauseFollow();
            // keep the FULL time width visible: winStart in [0, histSize-winSpan]
            winStart.set(clamp(winStart.get() + deltaSamples, 0, Math.max(0, histSize - winSpan.get())));
        }
        void zoom(double factor) {
            pauseFollow();
            int span = clamp((int) (winSpan.get() * factor), 200, histSize);
            int center = winStart.get() + winSpan.get() / 2;
            winSpan.set(span);
            winStart.set(clamp(center - span / 2, 0, histSize - span));
        }
        void setRange(int span) {
            pauseFollow();
            winSpan.set(clamp(span, 200, histSize));
            winStart.set(clamp(winStart.get(), 0, histSize - winSpan.get()));
        }
        void goLive() {
            histLive.set(true);
            winStart.set(clamp(histSize - winSpan.get(), 0, histSize - 1));
            cursorSample.set(-1);
            cursorPoint.set(-1);
        }
        // ---- pointer interaction (model A): a DRAG always pans the window; a TAP
        // (press + release with <8px travel) places/moves the cursor. There is no
        // invisible cursor-grab zone, so pan vs cursor can never be mis-triggered.
        // Driven by the plot-relative pixel x (reliable with mouse and touch). ----
        int dragMode = 0;          // 0 idle, 1 deciding (tap?), 3 panning
        int dragStartX, dragStartWin, lastIdx;
        static final int DRAG_THRESHOLD = 8;   // px of travel before a press is a drag
        // Bumped on gesture transitions (esp. release) to force a recomposition: the
        // y range auto-fits only when viewResult re-runs, and dragMode/dragYSet are
        // plain fields (not State) so releasing alone would not re-render the chart.
        final State<Integer> panRev = State.of(0);

        void onChartPoint(int idx, int x, int buckets, int plotW) {
            if (idx < 0) {                       // release / press-lost
                if (dragMode == 1) placeCursor(lastIdx, buckets);  // it was a tap
                dragMode = 0;
                dragYSet = false;                // resume auto-fit y range (LOD persists)
                panRev.set(panRev.get() + 1);    // force recompose so the y range re-fits NOW
                return;
            }
            lastIdx = idx;
            if (dragMode == 0) {                 // first press: anchor the gesture
                dragMode = 1;
                dragStartX = x; dragStartWin = winStart.get();
                return;
            }
            int dx = x - dragStartX;
            if (dragMode == 1) {
                if (Math.abs(dx) < DRAG_THRESHOLD) return;       // still maybe a tap
                dragMode = 3; pauseFollow();                     // drag = pan (always)
                Decimator.Result cur = viewResult(buckets);      // hold the CURRENT y ranges
                int[] yr2 = secondaryRange(cur);                 // (both axes, independently)
                dragYMin = cur.yMin; dragYMax = cur.yMax;
                dragY2Min = yr2[0]; dragY2Max = yr2[1]; dragYSet = true;
            }
            if (dragMode == 3) {
                // data follows the finger: drag right (dx>0) -> earlier samples.
                // Clamp to [0, histSize-winSpan] so the FULL time width stays visible
                // (panning translates the window; it must never shrink/zoom it).
                long shift = (long) dx * winSpan.get() / Math.max(plotW, 1);
                winStart.set(clamp(dragStartWin - (int) shift, 0, Math.max(0, histSize - winSpan.get())));
            }
        }

        /** Place the cursor at a decimated index (a tap). Maps through the SAME LOD
         *  the chart renders, so the index lines up with the drawn points. */
        void placeCursor(int decimatedIdx, int buckets) {
            Decimator.Result r = viewResult(buckets);
            if (decimatedIdx < 0 || decimatedIdx >= r.size()) return;
            histLive.set(false);                 // inspecting a point pauses following
            int src = r.sourceIndex[decimatedIdx];
            cursorSample.set(src);
            cursorValue.set(hist[src]);
            cursorPoint.set(decimatedIdx);
        }
        /** Primitive used by the selftest: place the cursor at a decimated index. */
        void onCursor(int decimatedIdx, int chartValue, int buckets) {
            placeCursor(decimatedIdx, buckets);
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
        return El.button().key(key).height(56).padAll(16).bgColor(bg)
                .radius(6).borderWidth(0).scrollOnFocus(false)
                .onClicked(() -> onClick.run())
                .children(El.label().text(label).textColor(0xFFFFFFFF)
                        .prop(PropId.TEXT_STYLE, io.lvjb.runtime.StyleDescriptor.text(20, 0, 0, 0)));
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
                .scrollable(false).scrollbarMode(0).scrollOnFocus(false)
                .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
                .prop(PropId.POINT_COUNT, pointCount)
                .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, lo, hi))
                .prop(PropId.DIV_LINES, Display.divLines(4, 6))
                .prop(PropId.SERIES, Display.seriesMulti(axes, colors, series))
                .prop(PropId.CHART_AREA_FILL, fillMask);
    }

    /** Dual-axis line chart: series a on the PRIMARY Y axis, series b on the
     *  SECONDARY Y axis, each with its own range/unit. Two CHART_AXIS commands
     *  (append-only command path) set both axis ranges in one frame. */
    private static El chartDual(String key, int w, int h, int pointCount,
                                int[] a, int[] b, int y1Lo, int y1Hi, int y2Lo, int y2Hi, int fillMask) {
        int[] axes = { LvChartAxis.AXIS_PRIMARY_Y, LvChartAxis.AXIS_SECONDARY_Y };
        int[] colors = { LINE_A, LINE_B };
        int[][] series = { a, b };
        return El.chart().key(key).width(w).height(h)
                .bgColor(0xFF141922).borderWidth(0).radius(4).padAll(0)
                .scrollable(false).scrollbarMode(0).scrollOnFocus(false)
                .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
                .prop(PropId.POINT_COUNT, pointCount)
                .command(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, y1Lo, y1Hi))
                .command(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_SECONDARY_Y, y2Lo, y2Hi))
                .prop(PropId.DIV_LINES, Display.divLines(4, 6))
                .prop(PropId.SERIES, Display.seriesMulti(axes, colors, series))
                .prop(PropId.CHART_AREA_FILL, fillMask);
    }

    private static El axisLabel(String key, String text, int x, int y, int w, int color) {
        return El.label().key(key).text(text).textColor(color).width(w).x(x).y(y)
                .prop(PropId.TEXT_STYLE, io.lvjb.runtime.StyleDescriptor.text(14, 0, 0, 0));
    }

    /** Historical chart with labeled axes: left Y = temperature (C, primary axis),
     *  right Y = pressure (kPa, secondary axis, independent range), bottom X = the
     *  time range across the current window. Labels are Java-positioned widgets
     *  (LVGL 9 charts have no built-in tick labels), computed from the live ranges. */
    private static El histChartLabeled(TrendState st, Decimator.Result r, int W, int H, int buckets) {
        int[] b = st.secondaryValues(r);
        int s1 = Math.max(r.yMax - r.yMin, 1);
        int y1Lo = r.yMin - s1 / 10, y1Hi = r.yMax + s1 / 10;
        int[] yr2 = st.secondaryRange(r);              // independent auto/fix + drag hold
        int s2 = Math.max(yr2[1] - yr2[0], 1);
        int y2Lo = yr2[0] - s2 / 10, y2Hi = yr2[1] + s2 / 10;
        int leftW = 56, rightW = 60, bottomH = 26;
        int chartW = W - leftW - rightW, chartH = H - bottomH;
        El chart = chartDual("hist-chart", chartW, chartH, r.size(), r.values, b,
                y1Lo, y1Hi, y2Lo, y2Hi, 1)
                .chartCursor(0xFFFFC857, 12)
                .chartCursorStyle(2, 255, 8, 6, 16, 8, 255)
                .chartCursorPoint(0, st.cursorPoint.get())
                .onChartPressed((idx, x) -> st.onChartPoint(idx, x, buckets, chartW))
                .x(leftW).y(0);
        El[] kids = new El[16];
        kids[0] = chart;
        int ticks = 5, k = 1;
        for (int i = 0; i < ticks; i++) {
            double f = i / (double) (ticks - 1);
            int yy = Math.max(0, Math.min(chartH - 16, (int) (chartH * (1 - f)) - 8));
            int v1 = (int) (y1Lo + f * (y1Hi - y1Lo));
            kids[k++] = axisLabel("y1-" + i, String.format("%.0f", v1 / 10.0), 0, yy, leftW - 4, LINE_A);
            int v2 = (int) (y2Lo + f * (y2Hi - y2Lo));
            kids[k++] = axisLabel("y2-" + i, String.format("%.0f", v2 / 10.0), leftW + chartW + 4, yy, rightW - 4, LINE_B);
            long samp = st.winStart.get() + (long) (f * st.winSpan.get());
            int xx = leftW + (int) (chartW * f) - 50;
            kids[k++] = axisLabel("x-" + i, TrendState.timeOf(samp), xx, chartH + 4, 100, DIM);
        }
        return El.box().key("hist-chart-labeled").width(W).height(H).padAll(0)
                .bgColor(0xFF141922).radius(4).scrollable(false).children(kids);
    }

    private static El realtimePane(TrendState st, int vw, int vh) {
        int cw = vw - 24, ch = vh - 185;
        int[] a = st.rtA.clone(), b = st.rtB.clone();
        return El.column(8).key("rt-pane").width(vw).height(vh - 72).padAll(8)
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
        st.panRev.get();   // depend on gesture transitions so release re-fits the y range
        int cw = vw - 24, ch = vh - 215;
        int buckets = Math.max(Math.min(cw - 12, 256), 16);   // SERIES cap 512 -> <=256 buckets
        Decimator.Result r = st.viewResult(buckets);
        int cs = st.cursorSample.get();
        boolean live = st.histLive.get();
        boolean y1Auto = st.y1Auto.get(), y2Auto = st.y2Auto.get();
        String readout = cs < 0 ? "tap = read cursor   |   drag = pan window   |   left: C  right: kPa"
                : "cursor: " + TrendState.timeOf(cs) + "   |   "
                        + String.format("%.1f C", st.cursorValue.get() / 10.0) + "   |   "
                        + String.format("%.1f kPa", st.histB[cs] / 10.0);
        String status = st.histSize + " samples | " + r.size() + " pts | span " + st.winSpan.get()
                + (live ? " | LIVE" : " | paused")
                + " | Y1 " + (y1Auto ? "auto" : "fix") + " | Y2 " + (y2Auto ? "auto" : "fix");
        return El.column(6).key("hist-pane").width(vw).height(vh - 72).padAll(8)
                .bgColor(BG).scrollable(false)
                .children(
                        El.label().key("hist-status").text(status).textColor(live ? GREEN : DIM)
                                .prop(PropId.TEXT_STYLE, io.lvjb.runtime.StyleDescriptor.text(20, 0, 0, 0)),
                        El.box().key("hist-chart-box").width(cw).height(ch)
                                .bgColor(PANEL).radius(6).padAll(6).scrollable(false)
                                .children(histChartLabeled(st, r, cw - 12, ch - 12, buckets)),
                        El.label().key("hist-readout").text(readout)
                                .textColor(cs < 0 ? DIM : GREEN)
                                .prop(PropId.TEXT_STYLE, io.lvjb.runtime.StyleDescriptor.text(20, 0, 0, 0)),
                        El.row(6).key("hist-ctrl").width(Layout.pct(100)).scrollable(false)
                                .bgColor(0x00000000).borderWidth(0).padAll(0).children(
                                button("h-left", "<", 0xFF2A3140, () -> st.pan(-st.winSpan.get() / 4)),
                                button("h-right", ">", 0xFF2A3140, () -> st.pan(st.winSpan.get() / 4)),
                                button("h-zout", "-", 0xFF2A3140, () -> st.zoom(1.6)),
                                button("h-zin", "+", 0xFF2A3140, () -> st.zoom(0.625)),
                                button("h-1k", "1k", 0xFF2D6CDF, () -> st.setRange(1000)),
                                button("h-10k", "10k", 0xFF2D6CDF, () -> st.setRange(10000)),
                                button("h-all", "All", 0xFF2D6CDF, () -> st.setRange(st.histSize)),
                                button("h-y1", y1Auto ? "Y1:Auto" : "Y1:Fix",
                                        y1Auto ? 0xFF2A3140 : 0xFF8E5A2D, () -> st.toggleY1Auto(buckets)),
                                button("h-y2", y2Auto ? "Y2:Auto" : "Y2:Fix",
                                        y2Auto ? 0xFF2A3140 : 0xFF8E5A2D, () -> st.toggleY2Auto(buckets)),
                                button("h-live", live ? "Live*" : "Live",
                                        live ? 0xFF2E7D32 : 0xFF2A3140, st::goLive)));
    }

    private static El root(TrendState st, int vw, int vh) {
        int tab = st.tab.get();
        return El.column(0).key("trend-root").width(vw).height(vh).bgColor(BG)
                .scrollable(false).padAll(0).borderWidth(0)
                .children(
                        El.row(6).key("trend-tabs").width(vw).height(72).padAll(8)
                                .bgColor(PANEL).scrollable(false).borderWidth(0).children(
                                El.label().key("trend-title").text("TREND CONSOLE").textColor(ACCENT).flexGrow(1)
                                        .prop(PropId.TEXT_STYLE, io.lvjb.runtime.StyleDescriptor.text(28, 0, 0, 0)),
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

        // pan + zoom + range query (start at the live tail = right edge, so pan left)
        int s0 = st.winStart.get();
        st.pan(-5000); pump.tick();
        if (st.winStart.get() == s0) throw new AssertionError("pan must move window");
        int span0 = st.winSpan.get();
        st.zoom(0.5); pump.tick();
        if (st.winSpan.get() >= span0) throw new AssertionError("zoom-in must shrink span");
        st.setRange(1000); pump.tick();
        if (st.winSpan.get() != 1000) throw new AssertionError("range query must set span");
        Decimator.Result r2 = st.query(buckets);
        if (r2.size() > 2 * buckets) throw new AssertionError("still bounded after query");

        // panning to the right edge keeps the FULL time width (translate, never zoom)
        st.setRange(1000);
        int spanEdge = st.winSpan.get();
        st.pan(st.histSize);                       // far past the right edge
        if (st.winStart.get() != st.histSize - spanEdge)
            throw new AssertionError("pan must clamp to histSize-winSpan (full width)");
        if (st.winSpan.get() != spanEdge)
            throw new AssertionError("pan must not change the time width");

        // cursor mapping (decimated index -> original sample) + chart cursor point
        st.onCursor(0, 0, buckets);
        if (st.cursorSample.get() < 0) throw new AssertionError("cursor must map to a sample");
        int src = st.cursorSample.get();
        if (st.cursorValue.get() != st.hist[src])
            throw new AssertionError("cursor value must equal original sample");
        if (st.cursorPoint.get() != 0) throw new AssertionError("cursor point must track decimated idx");
        if (st.histLive.get()) throw new AssertionError("inspecting a point must pause following");

        // live follow: goLive resumes tail-tracking; liveTick grows data + moves window
        st.goLive();
        if (!st.histLive.get()) throw new AssertionError("goLive must resume following");
        int size0 = st.histSize, ws0 = st.winStart.get();
        for (int i = 0; i < 20; i++) { st.liveTick(); pump.tick(); }
        if (st.histSize <= size0) throw new AssertionError("liveTick must append samples");
        if (st.winStart.get() <= ws0) throw new AssertionError("live follow must advance the window");

        // interaction pauses following: window freezes while data still accumulates
        st.pan(-st.winSpan.get() / 4);
        if (st.histLive.get()) throw new AssertionError("pan must pause following");
        int wsFrozen = st.winStart.get(), sizeFrozen = st.histSize;
        for (int i = 0; i < 20; i++) { st.liveTick(); pump.tick(); }
        if (st.winStart.get() != wsFrozen) throw new AssertionError("paused window must stay frozen");
        if (st.histSize <= sizeFrozen) throw new AssertionError("data must still accumulate while paused");

        // drag-to-pan (pixel-based): dragging empty space pans + pauses following.
        // goLive sits at the right edge, so drag RIGHT (backward in time) to move.
        st.goLive();
        st.cursorPoint.set(-1);                  // no cursor -> a drag pans
        int wsBeforeDrag = st.winStart.get();
        int plotW = Math.max(vw - 52, 1);
        st.onChartPoint(10, 100, buckets, plotW);   // press anchor
        st.onChartPoint(10, 180, buckets, plotW);   // drag right 80px -> earlier data
        if (st.winStart.get() >= wsBeforeDrag) throw new AssertionError("drag-right must pan backward");
        if (st.histLive.get()) throw new AssertionError("drag pan must pause following");
        st.onChartPoint(-1, 0, buckets, plotW);     // release
        // pan-drag renders STABLE points: a fixed source sample keeps its value as
        // the window slides (frozen decimation, not per-frame re-decimation).
        st.goLive(); st.cursorPoint.set(-1);
        st.onChartPoint(10, 100, buckets, plotW);   // anchor
        st.onChartPoint(10, 160, buckets, plotW);   // enter pan (freezes decimation)
        Decimator.Result d1 = st.viewResult(buckets);
        int probeSrc = d1.sourceIndex[d1.size() / 2];
        int probeVal = d1.values[d1.size() / 2];
        st.onChartPoint(10, 220, buckets, plotW);   // pan further
        Decimator.Result d2 = st.viewResult(buckets);
        int foundAt = -1;
        for (int i = 0; i < d2.size(); i++) if (d2.sourceIndex[i] == probeSrc) { foundAt = i; break; }
        if (foundAt < 0) throw new AssertionError("frozen point must persist during pan");
        if (d2.values[foundAt] != probeVal) throw new AssertionError("pan must not change data points");
        if (d1.size() < 1 || d1.size() > 512 || d2.size() < 1 || d2.size() > 512)
            throw new AssertionError("drag slice must stay within SERIES cap 1..512");
        st.onChartPoint(-1, 0, buckets, plotW);     // release
        // stress: a long drag across the range keeps every slice within the cap
        st.setRange(20000); st.goLive(); st.cursorPoint.set(-1);
        st.onChartPoint(10, 100, buckets, plotW);
        for (int x = 160; x <= 1500; x += 60) {
            st.onChartPoint(10, x, buckets, plotW);
            Decimator.Result dr = st.viewResult(buckets);
            if (dr.size() < 1 || dr.size() > 512)
                throw new AssertionError("drag slice out of SERIES cap: " + dr.size());
        }
        st.onChartPoint(-1, 0, buckets, plotW);
        // 1k span: panning across re-freeze boundaries is reversible — absolute-grid
        // decimation restores IDENTICAL points when returning to the same window.
        st.setRange(1000); st.goLive(); st.cursorPoint.set(-1);
        st.onChartPoint(10, 100, buckets, plotW);
        st.onChartPoint(10, 160, buckets, plotW);
        Decimator.Result k1 = st.viewResult(buckets);
        for (int x = 220; x <= 1400; x += 60) st.onChartPoint(10, x, buckets, plotW);
        for (int x = 1360; x >= 160; x -= 60) st.onChartPoint(10, x, buckets, plotW);
        Decimator.Result kBack = st.viewResult(buckets);
        if (kBack.size() != k1.size()) throw new AssertionError("absolute-grid pan must be reversible");
        for (int i = 0; i < k1.size(); i++)
            if (kBack.sourceIndex[i] != k1.sourceIndex[i] || kBack.values[i] != k1.values[i])
                throw new AssertionError("pan back must restore identical points (no morph)");
        st.onChartPoint(-1, 0, buckets, plotW);
        // no discontinuity at drag ONSET: at the same window, normal render and drag
        // render must yield identical points (one shared LOD, no representation switch)
        st.setRange(1000); st.goLive(); st.cursorPoint.set(-1);
        Decimator.Result n0 = st.viewResult(buckets);
        st.dragMode = 3; st.dragYSet = true; st.dragYMin = n0.yMin; st.dragYMax = n0.yMax;
        Decimator.Result d0 = st.viewResult(buckets);
        if (n0.size() != d0.size()) throw new AssertionError("drag onset must not change point count");
        for (int i = 0; i < n0.size(); i++)
            if (n0.sourceIndex[i] != d0.sourceIndex[i] || n0.values[i] != d0.values[i])
                throw new AssertionError("drag onset must not change points");
        st.dragMode = 0; st.dragYSet = false;
        // release must bump panRev so the chart recomposes and the y range re-fits
        // immediately (not deferred to the next drag's onset)
        int rev0 = st.panRev.get();
        st.onChartPoint(10, 100, buckets, plotW);
        st.onChartPoint(10, 200, buckets, plotW);
        st.onChartPoint(-1, 0, buckets, plotW);
        if (st.panRev.get() <= rev0) throw new AssertionError("release must bump panRev (force y re-fit)");
        // independent per-axis Y control: each axis locks/auto-fits on its own
        st.setRange(1000); st.goLive();
        st.toggleY1Auto(buckets);                      // Y1 Auto -> Fixed
        if (st.y1Auto.get()) throw new AssertionError("Y1 toggle must switch to Fixed");
        if (!st.y2Auto.get()) throw new AssertionError("Y1 toggle must not affect Y2");
        Decimator.Result rf = st.viewResult(buckets);
        if (rf.yMin != st.y1FixLo || rf.yMax != st.y1FixHi)
            throw new AssertionError("Fixed Y1 must use the locked range");
        st.toggleY2Auto(buckets);                      // Y2 Auto -> Fixed (independent)
        if (st.y2Auto.get()) throw new AssertionError("Y2 toggle must switch to Fixed");
        if (st.y1Auto.get()) throw new AssertionError("Y2 toggle must not affect Y1");
        int[] yr2f = st.secondaryRange(st.viewResult(buckets));
        if (yr2f[0] != st.y2FixLo || yr2f[1] != st.y2FixHi)
            throw new AssertionError("Fixed Y2 must use the locked range");
        st.pan(-3000); pump.tick();
        Decimator.Result rf2 = st.viewResult(buckets);
        if (rf2.yMin != rf.yMin || rf2.yMax != rf.yMax)
            throw new AssertionError("Fixed Y1 must stay locked while panning");
        int[] yr2f2 = st.secondaryRange(rf2);
        if (yr2f2[0] != yr2f[0] || yr2f2[1] != yr2f[1])
            throw new AssertionError("Fixed Y2 must stay locked while panning");
        st.toggleY1Auto(buckets); st.toggleY2Auto(buckets);   // back to Auto
        if (!st.y1Auto.get() || !st.y2Auto.get()) throw new AssertionError("toggles must switch back to Auto");
        // secondary (pressure) series aligns to the primary decimated points
        Decimator.Result rp = st.viewResult(buckets);
        int[] sec = st.secondaryValues(rp);
        if (sec.length != rp.size()) throw new AssertionError("secondary must align to primary count");
        for (int i = 0; i < rp.size(); i++)
            if (sec[i] != st.histB[rp.sourceIndex[i]])
                throw new AssertionError("secondary must sample histB at primary sourceIndex");
        // a tap (press + release, no travel) places the cursor
        st.onChartPoint(5, 50, buckets, plotW);
        st.onChartPoint(-1, 0, buckets, plotW);
        if (st.cursorPoint.get() != 5) throw new AssertionError("tap must place the cursor");
        // model A: a drag starting ON the cursor still PANS (no ambiguous grab zone)
        int wsOnCursor = st.winStart.get();
        st.onChartPoint(5, 50, buckets, plotW);     // press right on the cursor
        st.onChartPoint(5, 150, buckets, plotW);    // drag 100px -> must pan, not grab
        if (st.cursorPoint.get() != -1) throw new AssertionError("drag must pan even from the cursor");
        if (st.winStart.get() == wsOnCursor) throw new AssertionError("drag from cursor must move window");
        st.onChartPoint(-1, 0, buckets, plotW);

        // back to realtime keepAlive-ish: tab switch re-mounts cleanly
        st.tab.set(0); pump.tick();
        if (pump.host().node("rt-chart") == null)
            throw new AssertionError("realtime must remount on tab return");
    }

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1600);
        int vh = Integer.getInteger("lvjb.demo.height", 900);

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
                if (frame % 30 == 0) st.liveTick();      // historical live append ~2 Hz
                pump.tick();
                Thread.sleep(16);
            }
        }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: TrendApp (realtime ring + historical "
                + TrendState.HIST_N + "+ live samples decimated, query/pan/zoom/cursor/follow)");
    }
}