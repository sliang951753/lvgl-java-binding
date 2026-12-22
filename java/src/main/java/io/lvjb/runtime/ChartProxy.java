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
    public final List<Series> series;

    private ChartProxy(int pointCount, float w, float h, int type, List<Series> series) {
        this.pointCount = pointCount;
        this.contentW = w; this.contentH = h;
        this.chartType = type;
        this.series = series;
    }

    /** Assemble from the TYPE_CHART_POINTS records of ONE pull (any node
     *  filter is the caller's job). Returns null when the header/geometry
     *  records are missing (pull not answered yet). */
    public static ChartProxy fromRecords(EventRecord[] records, int nodeId) {
        int cnt = -1, w = -1, h = -1, type = -1;
        List<Series> ss = new ArrayList<>();
        for (EventRecord r : records) {
            if (r.recordType != EventRecord.TYPE_CHART_POINTS || r.nodeId != nodeId) continue;
            if (r.eventCode == 0) { cnt = r.payload0; w = r.payload1; }
            else if (r.eventCode == 1) { h = r.payload0; type = r.payload1; }
            else if (r.eventCode >= 2) {
                int mn = (r.payload0 >>> 16) - 32768;
                int mx = (r.payload0 & 0xFFFF) - 32768;
                while (ss.size() < r.eventCode - 2) ss.add(null);  // keep index alignment
                ss.add(new Series(mn, mx, Color.of(r.payload1)));
            }
        }
        if (cnt < 0 || w < 0 || h < 0) return null;
        return new ChartProxy(cnt, w, h, type, ss);
    }

    /** Content-local x of data index i (LINE/CURVE placement; for BAR
     *  charts this is the block LEFT edge — use barCenter for centers). */
    public float xOf(int i) {
        if (pointCount <= 1) return 0;
        return contentW * i / (pointCount - 1);
    }

    /** Content-local y of a data value on series 0's domain. */
    public float yOf(int value) { return yOf(value, 0); }

    /** Content-local y of a data value on the given series' domain. */
    public float yOf(int value, int seriesIdx) {
        Series s = series.get(seriesIdx);
        if (s.yMax == s.yMin) return contentH;
        float mapped = (float) (value - s.yMin) / (s.yMax - s.yMin) * contentH;
        return contentH - mapped;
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
        int i = Math.round(x * (pointCount - 1) / contentW);
        return Math.max(0, Math.min(pointCount - 1, i));
    }

    @Override public String toString() {
        return "ChartProxy(cnt=" + pointCount + ", " + contentW + "x" + contentH
                + ", series=" + series.size() + ")";
    }
}