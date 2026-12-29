package io.lvjb.ui;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Plan v2 Batch 4.2: estimate-and-converge height map for UNKNOWN row heights —
 * the Compose {@code LazyColumn} / SwiftUI {@code List} route (vs the exact
 * {@link HeightIndex} prefix-sum for known heights).
 *
 * <p>Rows report their real height once laid out ({@link #recordMeasurement}, driven
 * by per-row SIZE_CHANGED events in {@link LazyList}). A bounded LRU cache keeps only
 * viewport-near measured heights (memory O(viewport), NOT O(n)); a running mean over
 * all measurements seeds the estimate for unmeasured rows. Total height / scrollbar
 * are approximate until enough rows are measured, then converge — exactly the
 * Compose/SwiftUI trade-off (no O(n) full measurement for a "perfect" scrollbar).
 *
 * <p>{@code contentType} (optional) keeps a per-type running mean so同类 rows converge
 * faster and can reuse subtrees.
 */
public final class EstimatedHeightIndex implements HeightMap {
    /** Default LRU capacity (viewport rows + overscan + fixed margin). */
    public static final int DEFAULT_CAPACITY = 64;

    private final int count;
    private final int initialEstimate;
    private final IntFunction<Object> contentTypeFn;   // nullable
    private final int capacity;

    /** LRU measured-height cache (access-order), bounded to {@link #capacity}. */
    private final LinkedHashMap<Integer, Integer> measured;
    private long cachedSum;                 // sum of heights currently in the cache

    private long measureSum;                // running mean over ALL measurements (ever)
    private int measureCount;
    private final Map<Object, long[]> byType = new HashMap<>();  // type -> {sum, count}

    public EstimatedHeightIndex(HeightModel model, int count) {
        this(model, count, DEFAULT_CAPACITY);
    }

    public EstimatedHeightIndex(HeightModel model, int count, int capacity) {
        if (count < 0) throw new IllegalArgumentException("count >= 0");
        if (capacity <= 0) throw new IllegalArgumentException("capacity > 0");
        this.count = count;
        this.initialEstimate = model.initialEstimate > 0 ? model.initialEstimate : 1;
        this.contentTypeFn = model.contentTypeFn;
        this.capacity = capacity;
        this.measured = new LinkedHashMap<Integer, Integer>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer, Integer> e) {
                if (size() > EstimatedHeightIndex.this.capacity) {
                    cachedSum -= e.getValue();
                    return true;
                }
                return false;
            }
        };
    }

    /** Current global estimate (running mean of all measurements; initial until first). */
    public int estimate() {
        return measureCount > 0 ? Math.max(1, (int) (measureSum / measureCount)) : initialEstimate;
    }

    /** Per-contentType estimate (falls back to the global estimate). */
    public int estimateForType(Object type) {
        long[] sc = byType.get(type);
        if (sc != null && sc[1] > 0) return Math.max(1, (int) (sc[0] / sc[1]));
        return estimate();
    }

    /** Number of heights currently cached (≤ capacity). */
    public int measuredCount() { return measured.size(); }

    /** Record a row's measured height (from SIZE_CHANGED). Updates the running mean,
     *  the per-type mean, and the bounded LRU cache. */
    public void recordMeasurement(int index, int height) {
        if (index < 0 || index >= count || height <= 0) return;
        measureSum += height;
        measureCount++;
        if (contentTypeFn != null) {
            Object type = contentTypeFn.apply(index);
            long[] sc = byType.computeIfAbsent(type, k -> new long[2]);
            sc[0] += height;
            sc[1]++;
        }
        Integer prev = measured.put(index, height);   // access-order LRU touch
        if (prev != null) cachedSum -= prev;
        cachedSum += height;
        // removeEldestEntry (above) trims to capacity and adjusts cachedSum on eviction.
    }

    @Override public int count() { return count; }

    @Override public long totalHeight() {
        if (count == 0) return 0;
        return cachedSum + (long) (count - measured.size()) * estimate();
    }

    @Override public long prefixHeight(int index) {
        if (index <= 0) return 0;
        if (index >= count) return totalHeight();
        int est = estimate();
        long acc = (long) index * est;                 // estimate for every row…
        for (Map.Entry<Integer, Integer> e : measured.entrySet()) {
            if (e.getKey() < index) acc += e.getValue() - est;  // …correct measured ones
        }
        return Math.max(0, acc);
    }

    @Override public int indexAtOffset(long y) {
        if (count == 0) return 0;
        if (y <= 0) return 0;
        if (y >= totalHeight()) return count - 1;
        int est = estimate();
        int idx = clamp((int) (y / est), 0, count - 1);
        // Refine against cached measured heights near the landing point.
        while (idx > 0 && prefixHeight(idx) > y) idx--;
        while (idx < count - 1 && prefixHeight(idx + 1) <= y) idx++;
        return idx;
    }

    @Override public int[] rangeForViewport(long scrollY, int vh, int overscan) {
        if (count == 0) return new int[]{0, -1};
        int first = clamp(indexAtOffset(scrollY) - overscan, 0, count - 1);
        int last = clamp(indexAtOffset(scrollY + Math.max(vh, 0)) + overscan, 0, count - 1);
        return new int[]{first, last};
    }

    private static int clamp(int v, int lo, int hi) {
        return LazyListController.clamp(v, lo, hi);
    }
}