package io.lvjb.runtime;

import java.util.ArrayList;
import java.util.List;

/**
 * Data-domain ↔ pixel conversion for a chart — the SwiftUI ChartProxy /
 * Vico ChartLayoutContext shape. C reports layout + domain parameters
 * (TYPE_CHART_POINTS records after a CHART_GET_POINTS pull); this value
 * object does the math in pure Java, both directions:
 *
 * <pre>
 *   float px = proxy.xOf(idx);          // data index -> content-local x
 *   float py = proxy.yOf(value);        // data value -> content-local y
 *   int   i  = proxy.indexAt(px);       // pixel -> nearest data index
 * </pre>
 *
 * Coordinates are CONTENT-LOCAL (0..w, 0..h), matching LVGL's chart
 * point placement (lv_chart.c draw_series_line: x = w*i/(cnt-1),
 * y = h - map(v, ymin, ymax, 0, h)). Overlay canvases stacked on the
 * chart with the same content box can use them directly.
 *
 * Immutable value; rebuild after layout/data-domain changes (pull again).
 */
public final class ChartProxy {

    /** One series' data domain + color (from a TYPE_CHART_POINTS record). */
    public static final class Series {
        public final int yMin, yMax;
        public final Color color;
        Series(int yMin, int yMax, Color color) {
            this.yMin = yMin; this.yMax = yMax; this.color = color;
        }
    }

    public final int pointCount;
    public final float contentW, contentH;
    public final int chartType;              // LvChartType wire value
    /** Object-box origin of the content area (pad_left/top + border).
     *  Overlays stacked on the chart's OBJECT box add these to the
     *  content-local xOf/yOf results. */
    public final int ofsX, ofsY;
    public final List<Series> series;

    private ChartProxy(int pointCount, float w, float h, int type,
                       int ofsX, int ofsY, List<Series> series) {
        this.pointCount = pointCount;
        this.contentW = w; this.contentH = h;
        this.chartType = type;
        this.ofsX = ofsX; this.ofsY = ofsY;
        this.series = series;
    }

    /** Assemble from the TYPE_CHART_POINTS records of ONE pull (any node
     *  filter is the caller's job). Returns null when the header/geometry/
     *  offset records are missing (pull not answered yet). */
    public static ChartProxy fromRecords(EventRecord[] records, int nodeId) {
        int cnt = -1, w = -1, h = -1, type = -1, ox = -1, oy = -1;
        List<Series> ss = new ArrayList<>();
        for (EventRecord r : records) {
            if (r.recordType != EventRecord.TYPE_CHART_POINTS || r.nodeId != nodeId) continue;
            if (r.eventCode == 0) { cnt = r.payload0; w = r.payload1; }
            else if (r.eventCode == 1) { h = r.payload0; type = r.payload1; }
            else if (r.eventCode == 2) { ox = r.payload0; oy = r.payload1; }
            else if (r.eventCode >= 3) {
                int mn = (r.payload0 >>> 16) - 32768;
                int mx = (r.payload0 & 0xFFFF) - 32768;
                while (ss.size() < r.eventCode - 3) ss.add(null);  // keep index alignment
                ss.add(new Series(mn, mx, Color.of(r.payload1)));
            }
        }
        if (cnt < 0 || w < 0 || h < 0 || ox < 0) return null;
        return new ChartProxy(cnt, w, h, type, ox, oy, ss);
    }

    /** Content-local x of data index i, INTEGER division — byte-for-byte
     *  lv_chart draw_series_line: p_x = (w*i)/(cnt-1) + x_ofs. For BAR
     *  charts this is the block LEFT edge — use barBlockX for centers. */
    public float xOf(int i) {
        if (pointCount <= 1) return 0;
        return (int) contentW * i / (pointCount - 1);
    }

    /** Content-local y of a data value on series 0's domain. */
    public float yOf(int value) { return yOf(value, 0); }

    /** Content-local y of a data value on the given series' domain.
     *  INTEGER lv_map semantics: (v-min)*h/(max-min), clamped at the
     *  domain ends (lv_math.c lv_map) — matches the C point placement. */
    public float yOf(int value, int seriesIdx) {
        Series s = series.get(seriesIdx);
        int h = (int) contentH;
        if (s.yMax == s.yMin) return h;
        if (value >= s.yMax) return 0;
        if (value <= s.yMin) return h;
        return h - (value - s.yMin) * h / (s.yMax - s.yMin);
    }

    /** Inverse of yOf: data value at a content-local y (series 0). */
    public int valueAt(float y) { return valueAt(y, 0); }

    public int valueAt(float y, int seriesIdx) {
        Series s = series.get(seriesIdx);
        return Math.round(s.yMin + (contentH - y) / contentH * (s.yMax - s.yMin));
    }

    /** Nearest data index at a content-local x (LINE rounding, matches
     *  lv_chart get_index_from_x: (x*(cnt-1) + w/2) / w). */
    public int indexAt(float x) {
        if (pointCount <= 1 || contentW <= 0) return 0;
        int i = ((int) x * (pointCount - 1) + (int) contentW / 2) / (int) contentW;
        return Math.max(0, Math.min(pointCount - 1, i));
    }

    // --- BAR layout (lv_chart draw_series_bar, integer math) ---------------

    /** Block width: (w - (cnt-1)*blockGap) / cnt. blockGap = MAIN
     *  pad_column (theme chart_bg: LV_DPX(10)). */
    public int barBlockW(int blockGap) {
        if (pointCount <= 0) return 0;
        return ((int) contentW - (pointCount - 1) * blockGap) / pointCount;
    }

    /** Per-series column width: (blockW - (nser-1)*serGap) / nser, min 1.
     *  serGap = ITEMS pad_column (theme chart_series: LV_DPX(2)). */
    public int barColW(int blockW, int serGap, int nser) {
        int cw = (blockW - (nser - 1) * serGap) / nser;
        return Math.max(1, cw);
    }

    /** Block LEFT x of index i: (w-blockW)*i/(cnt-1) (cnt>1). */
    public float barBlockX(int i, int blockW) {
        if (pointCount <= 1) return 0;
        return (int) ((int) (contentW - blockW) * i) / (pointCount - 1);
    }

    /** Column LEFT x of (index, series): blockX + s*(colW+serGap). */
    public float barColX(int i, int seriesIdx, int blockW, int colW, int serGap) {
        return barBlockX(i, blockW) + seriesIdx * (colW + serGap);
    }

    @Override public String toString() {
        return "ChartProxy(cnt=" + pointCount + ", " + contentW + "x" + contentH
                + ", series=" + series.size() + ")";
    }
}