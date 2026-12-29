package io.lvjb.ui;

import java.util.function.IntFunction;

/**
 * Plan v2 Batch 4.1: height model for a virtualized list — the variable-height
 * extension of the fixed-height MVP (Batch 2.1). The Compose / SwiftUI analog:
 * a row's height is either a known constant ({@link #fixed}) or a data-driven
 * function ({@link #of}), e.g. {@code base + wrapLines(text) * lineHeight}.
 *
 * <p>When heights are data-driven and known up front, {@link HeightIndex} builds
 * a blocked prefix-sum so {@code scrollY <-> index} mapping and the native
 * scrollbar ratio stay <em>exact</em> (unlike the estimate-and-converge route,
 * which is Batch 4.2). Heights are queried on demand from {@code heightFn}; no
 * per-item height array is stored.
 */
public final class HeightModel {
    final IntFunction<Integer> heightFn;
    final int uniformHeight;   // >0 for a constant model, else 0
    final boolean estimated;   // true: heights unknown until measured (Batch 4.2)
    final int initialEstimate; // starting estimate for the estimated route
    final IntFunction<Object> contentTypeFn;  // nullable; per-type mean + reuse

    private HeightModel(IntFunction<Integer> fn, int uniform) {
        this(fn, uniform, false, 0, null);
    }

    private HeightModel(IntFunction<Integer> fn, int uniform, boolean estimated,
                        int initialEstimate, IntFunction<Object> contentTypeFn) {
        this.heightFn = fn;
        this.uniformHeight = uniform;
        this.estimated = estimated;
        this.initialEstimate = initialEstimate;
        this.contentTypeFn = contentTypeFn;
    }

    /** Constant row height (the fixed-height MVP behavior). */
    public static HeightModel fixed(int heightPx) {
        if (heightPx <= 0) throw new IllegalArgumentException("heightPx > 0");
        return new HeightModel(i -> heightPx, heightPx);
    }

    /** Data-driven variable height: {@code heightFn.apply(i)} is row i's height
     *  in pixels (must be &gt; 0). Queried on demand; keep it cheap and pure. */
    public static HeightModel of(IntFunction<Integer> heightFn) {
        if (heightFn == null) throw new IllegalArgumentException("heightFn != null");
        return new HeightModel(heightFn, 0);
    }

    /** Batch 4.2 estimate-and-converge route: row heights are UNKNOWN until measured.
     *  {@code initialEstimate} seeds the running mean; as rows report their real height
     *  (via SIZE_CHANGED) the estimate converges and the scrollbar approximates then
     *  settles (Compose LazyColumn / SwiftUI List style). Memory is O(viewport). */
    public static HeightModel estimated(int initialEstimate) {
        return estimated(initialEstimate, null);
    }

    /** Estimated route with a {@code contentTypeFn}: rows of the same content type share
     *  a per-type running mean (faster convergence) and reuse同类子树. */
    public static HeightModel estimated(int initialEstimate, IntFunction<Object> contentTypeFn) {
        if (initialEstimate <= 0) throw new IllegalArgumentException("initialEstimate > 0");
        return new HeightModel(i -> initialEstimate, 0, true, initialEstimate, contentTypeFn);
    }

    /** True if heights are unknown until measured (estimated route). */
    public boolean isEstimated() { return estimated; }

    /** Row {@code index}'s height in pixels. */
    public int height(int index) {
        int h = heightFn.apply(index);
        return h > 0 ? h : 1;
    }

    boolean isUniform() { return uniformHeight > 0; }
}