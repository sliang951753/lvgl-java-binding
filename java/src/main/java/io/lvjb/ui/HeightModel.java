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

    private HeightModel(IntFunction<Integer> fn, int uniform) {
        this.heightFn = fn;
        this.uniformHeight = uniform;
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

    /** Row {@code index}'s height in pixels. */
    public int height(int index) {
        int h = heightFn.apply(index);
        return h > 0 ? h : 1;
    }

    boolean isUniform() { return uniformHeight > 0; }
}