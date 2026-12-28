package io.lvjb.ui;

import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.PropId;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Strongly-typed fluent builder for an LVGL {@link El#chart()} widget.
 * Encodes single or multi-series data, axes, division lines, area fills,
 * and cursors without exposing raw {@link PropId} or {@link Display} blobs.
 */
public final class ChartBuilder {

    private static final class SeriesData {
        final int axis;
        final int argb;
        final int[] values;
        SeriesData(int axis, int argb, int[] values) {
            this.axis = axis;
            this.argb = argb;
            this.values = values.clone();
        }
    }

    private String key;
    private int chartType = LvChartType.TYPE_LINE;
    private int pointCount = -1;
    private int hDiv = -1, vDiv = -1;
    private int areaFillMask = -1;
    private boolean hasCursor;
    private int cursorArgb, cursorDir;
    private El.PointHandler onPressed;
    private El.IntHandler onGesture;
    private Modifier modifier = Modifier.NONE;
    private final List<byte[]> axisRanges = new ArrayList<>();
    private final List<SeriesData> seriesList = new ArrayList<>();

    public ChartBuilder key(String key) {
        this.key = Objects.requireNonNull(key, "key");
        return this;
    }

    public ChartBuilder modifier(Modifier m) {
        this.modifier = m == null ? Modifier.NONE : m;
        return this;
    }

    /** {@link LvChartType} value (default {@code TYPE_LINE}). */
    public ChartBuilder type(int lvChartType) {
        this.chartType = lvChartType;
        return this;
    }

    public ChartBuilder pointCount(int count) {
        this.pointCount = count;
        return this;
    }

    /** Set min/max range for an axis (e.g. {@link LvChartAxis#AXIS_PRIMARY_Y}). */
    public ChartBuilder axisRange(int lvChartAxis, int min, int max) {
        axisRanges.add(Display.chartAxis(lvChartAxis, min, max));
        return this;
    }

    /** Shorthand for {@link LvChartAxis#AXIS_PRIMARY_Y} range. */
    public ChartBuilder primaryYRange(int min, int max) {
        return axisRange(LvChartAxis.AXIS_PRIMARY_Y, min, max);
    }

    public ChartBuilder divLines(int hDiv, int vDiv) {
        this.hDiv = hDiv;
        this.vDiv = vDiv;
        return this;
    }

    public ChartBuilder series(int argb, int... values) {
        return seriesOnAxis(LvChartAxis.AXIS_PRIMARY_Y, argb, values);
    }

    public ChartBuilder seriesOnAxis(int lvChartAxis, int argb, int... values) {
        Objects.requireNonNull(values, "values");
        seriesList.add(new SeriesData(lvChartAxis, argb, values));
        return this;
    }

    public ChartBuilder areaFillMask(int bitmask) {
        this.areaFillMask = bitmask;
        return this;
    }

    public ChartBuilder cursor(int argb, int lvDir) {
        this.hasCursor = true;
        this.cursorArgb = argb;
        this.cursorDir = lvDir;
        return this;
    }

    public ChartBuilder onPressed(El.PointHandler handler) {
        this.onPressed = handler;
        return this;
    }

    public ChartBuilder onGesture(El.IntHandler handler) {
        this.onGesture = handler;
        return this;
    }

    public El build() {
        El el = El.chart()
                .prop(PropId.CHART_TYPE, chartType)
                .modifier(modifier);
        if (key != null) el = el.key(key);

        int count = pointCount;
        if (count < 0 && !seriesList.isEmpty()) {
            count = seriesList.get(0).values.length;
        }
        if (count > 0) el = el.prop(PropId.POINT_COUNT, count);

        if (hDiv >= 0 && vDiv >= 0) {
            el = el.prop(PropId.DIV_LINES, Display.divLines(hDiv, vDiv));
        }
        if (axisRanges.size() == 1) {
            el = el.prop(PropId.CHART_AXIS, axisRanges.get(0));
        } else {
            for (byte[] ar : axisRanges) el = el.command(PropId.CHART_AXIS, ar);
        }

        if (seriesList.size() == 1) {
            SeriesData s = seriesList.get(0);
            el = el.prop(PropId.SERIES, Display.series(s.axis, s.argb, s.values));
        } else if (seriesList.size() > 1) {
            int n = seriesList.size();
            int[] axes = new int[n];
            int[] colors = new int[n];
            int[][] vals = new int[n][];
            for (int i = 0; i < n; i++) {
                axes[i] = seriesList.get(i).axis;
                colors[i] = seriesList.get(i).argb;
                vals[i] = seriesList.get(i).values;
            }
            el = el.prop(PropId.SERIES, Display.seriesMulti(axes, colors, vals));
        }

        if (areaFillMask >= 0) el = el.prop(PropId.CHART_AREA_FILL, areaFillMask);
        if (hasCursor) el = el.chartCursor(cursorArgb, cursorDir);
        if (onPressed != null) el = el.onChartPressed(onPressed);
        if (onGesture != null) el = el.onChartGesture(onGesture);
        return el;
    }
}
