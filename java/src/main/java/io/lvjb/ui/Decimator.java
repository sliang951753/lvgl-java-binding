package io.lvjb.ui;

/**
 * Plan v2 Batch 4.4: data-domain decimation for large trend series — the chart
 * analog of list virtualization. A chart should render ~O(pixel width) points
 * regardless of whether the visible time window spans 100 or 100M raw samples
 * (Compose Vico / SwiftUI Charts / TradingView all window + downsample). Two
 * strategies:
 *
 * <ul>
 *   <li>{@link #minMax}: min/max per pixel bucket — preserves spikes/transients,
 *       the industrial-trend default. Output ≤ 2*buckets points.</li>
 *   <li>{@link #lttb}: Largest-Triangle-Three-Buckets — preserves visual shape,
 *       good for smooth signals. Output exactly {@code buckets} points.</li>
 * </ul>
 *
 * <p>Each result keeps a {@code sourceIndex} per output point so a cursor reading
 * (chart pressed-point index) maps back to the original sample / timestamp.
 * Pure Java, no allocation beyond the output arrays.
 */
public final class Decimator {

    private Decimator() {}

    /** Decimated window: y values + their source indices + overall y range. */
    public static final class Result {
        public final int[] values;
        public final int[] sourceIndex;
        public final int yMin;
        public final int yMax;
        Result(int[] v, int[] s, int lo, int hi) {
            values = v; sourceIndex = s; yMin = lo; yMax = hi;
        }
        public int size() { return values.length; }
    }

    /** A contiguous sub-range {@code [from,to)} of a decimated result, with an
     *  explicit y range. Panning over a FROZEN decimation slices it this way so
     *  the rendered points translate rigidly (no per-frame re-decimation morph). */
    public static Result slice(Result r, int from, int to, int yMin, int yMax) {
        if (from < 0) from = 0;
        if (to > r.size()) to = r.size();
        if (to <= from) return new Result(new int[0], new int[0], yMin, yMax);
        return new Result(java.util.Arrays.copyOfRange(r.values, from, to),
                          java.util.Arrays.copyOfRange(r.sourceIndex, from, to), yMin, yMax);
    }

    /** Min/max per bucket over {@code data[from..to)} into {@code buckets} buckets.
     *  Emits each bucket's min and max in temporal order, so transients survive.
     *  If the span already has ≤ 2*buckets points, returns them verbatim. */
    public static Result minMax(int[] data, int from, int to, int buckets) {
        int n = to - from;
        if (n <= 0) return new Result(new int[0], new int[0], 0, 0);
        if (buckets < 1) buckets = 1;
        if (n <= buckets * 2) return verbatim(data, from, to);

        int[] vals = new int[2 * buckets];
        int[] src = new int[2 * buckets];
        int k = 0, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int b = 0; b < buckets; b++) {
            int bs = from + (int) ((long) n * b / buckets);
            int be = from + (int) ((long) n * (b + 1) / buckets);
            if (be <= bs) be = bs + 1;
            if (be > to) be = to;
            int minI = bs, maxI = bs;
            for (int i = bs; i < be; i++) {
                if (data[i] < data[minI]) minI = i;
                if (data[i] > data[maxI]) maxI = i;
            }
            int first = Math.min(minI, maxI), second = Math.max(minI, maxI);
            vals[k] = data[first]; src[k] = first; k++;
            if (second != first) { vals[k] = data[second]; src[k] = second; k++; }
            if (data[minI] < lo) lo = data[minI];
            if (data[maxI] > hi) hi = data[maxI];
        }
        return new Result(java.util.Arrays.copyOf(vals, k), java.util.Arrays.copyOf(src, k), lo, hi);
    }

    /** Largest-Triangle-Three-Buckets over {@code data[from..to)} to {@code buckets}
     *  points. Keeps the first and last sample; each middle bucket contributes the
     *  point maximizing the triangle area against the previous selected point and
     *  the next bucket's average. Preserves the visual shape of smooth signals. */
    public static Result lttb(int[] data, int from, int to, int buckets) {
        int n = to - from;
        if (n <= 0) return new Result(new int[0], new int[0], 0, 0);
        if (buckets < 3 || n <= buckets) return verbatim(data, from, to);

        int[] vals = new int[buckets];
        int[] src = new int[buckets];
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        vals[0] = data[from]; src[0] = from;
        vals[buckets - 1] = data[to - 1]; src[buckets - 1] = to - 1;

        double every = (double) (n - 2) / (buckets - 2);
        int a = from;                                   // previously selected point
        for (int i = 0; i < buckets - 2; i++) {
            // next bucket average (the triangle's third vertex)
            int ns = from + (int) Math.floor((i + 1) * every) + 1;
            int ne = from + (int) Math.floor((i + 2) * every) + 1;
            if (ne > to) ne = to;
            if (ns >= ne) ns = ne - 1;
            double avgX = 0, avgY = 0;
            int cnt = ne - ns;
            for (int j = ns; j < ne; j++) { avgX += j; avgY += data[j]; }
            avgX /= cnt; avgY /= cnt;

            // current bucket range
            int cs = from + (int) Math.floor(i * every) + 1;
            int ce = from + (int) Math.floor((i + 1) * every) + 1;
            if (ce > to) ce = to;

            double maxArea = -1; int chosen = cs;
            double ax = a, ay = data[a];
            for (int j = cs; j < ce; j++) {
                double area = Math.abs((ax - avgX) * (data[j] - ay)
                        - (ax - j) * (avgY - ay)) * 0.5;
                if (area > maxArea) { maxArea = area; chosen = j; }
            }
            vals[i + 1] = data[chosen]; src[i + 1] = chosen;
            a = chosen;
        }
        for (int v : vals) { if (v < lo) lo = v; if (v > hi) hi = v; }
        // range over the whole span is more faithful for axis scaling
        for (int i = from; i < to; i++) { if (data[i] < lo) lo = data[i]; if (data[i] > hi) hi = data[i]; }
        return new Result(vals, src, lo, hi);
    }

    private static Result verbatim(int[] data, int from, int to) {
        int n = to - from;
        int[] vals = new int[n], src = new int[n];
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) {
            vals[i] = data[from + i]; src[i] = from + i;
            if (vals[i] < lo) lo = vals[i];
            if (vals[i] > hi) hi = vals[i];
        }
        if (n == 0) { lo = 0; hi = 0; }
        return new Result(vals, src, lo, hi);
    }
}