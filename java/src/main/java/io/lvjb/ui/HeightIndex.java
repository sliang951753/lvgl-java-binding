package io.lvjb.ui;

/**
 * Plan v2 Batch 4.1: blocked prefix-sum index over row heights — the exact
 * {@code scrollY <-> index} map for a variable-height virtualized list.
 *
 * <p>Memory is O(n / {@value #BLOCK}) longs (≈3&nbsp;KB per 100k rows at
 * BLOCK=256), not O(n): only per-block totals are stored; per-item heights are
 * re-queried from the {@link HeightModel} on demand (a ≤BLOCK linear scan inside
 * the located block). This is the embedded-friendly form of the Fenwick /
 * prefix-sum idea in the design doc. A uniform model takes an O(1) fast path so
 * the fixed-height MVP keeps its original performance.
 *
 * <p>All offsets are {@code long} so a very tall list (many rows × tall rows)
 * cannot overflow int. Heights are assumed static for the life of the index
 * (data-driven); rebuild the index if the height function changes.
 */
public final class HeightIndex implements HeightMap {
    static final int BLOCK = 256;

    private final HeightModel model;
    private final int count;
    private final long[] blockPrefix;   // blockPrefix[b] = sum heights [0, b*BLOCK)
    private final int uniform;          // >0 fast path, else 0

    public HeightIndex(HeightModel model, int count) {
        if (count < 0) throw new IllegalArgumentException("count >= 0");
        this.model = model;
        this.count = count;
        this.uniform = model.isUniform() ? model.uniformHeight : 0;
        int blocks = (count + BLOCK - 1) / BLOCK;
        this.blockPrefix = new long[blocks + 1];
        if (uniform > 0) {
            for (int b = 0; b <= blocks; b++) {
                long items = Math.min((long) b * BLOCK, count);
                blockPrefix[b] = items * uniform;
            }
        } else {
            long acc = 0;
            for (int b = 0; b < blocks; b++) {
                blockPrefix[b] = acc;
                int start = b * BLOCK, end = Math.min(start + BLOCK, count);
                for (int i = start; i < end; i++) acc += model.height(i);
            }
            blockPrefix[blocks] = acc;
        }
    }

    public int count() { return count; }

    /** Total scrollable content height (pixels). */
    public long totalHeight() {
        return uniform > 0 ? (long) count * uniform : blockPrefix[blockPrefix.length - 1];
    }

    /** Pixel offset of the TOP of item {@code index} (sum of heights [0,index)). */
    public long prefixHeight(int index) {
        if (index <= 0) return 0;
        if (index >= count) return totalHeight();
        if (uniform > 0) return (long) index * uniform;
        int b = index / BLOCK;
        long acc = blockPrefix[b];
        int start = b * BLOCK;
        for (int i = start; i < index; i++) acc += model.height(i);
        return acc;
    }

    /** Largest item index whose top is at or above pixel offset {@code y},
     *  clamped to [0, count-1]. The item visible at the top of the viewport. */
    public int indexAtOffset(long y) {
        if (count == 0) return 0;
        if (y <= 0) return 0;
        if (uniform > 0) {
            long i = y / uniform;
            return (int) Math.min(i, count - 1);
        }
        if (y >= totalHeight()) return count - 1;
        // Binary search the block whose [blockPrefix[b], blockPrefix[b+1]) holds y.
        int lo = 0, hi = blockPrefix.length - 2;   // last real block index
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (blockPrefix[mid] <= y) lo = mid; else hi = mid - 1;
        }
        int b = lo;
        long acc = blockPrefix[b];
        int start = b * BLOCK, end = Math.min(start + BLOCK, count);
        int idx = start;
        for (int i = start; i < end; i++) {
            long next = acc + model.height(i);
            if (next > y) break;
            acc = next;
            idx = i + 1;
        }
        return Math.min(idx, count - 1);
    }

    /** Render window [first,last] for a viewport at {@code scrollY} of height
     *  {@code vh}, padded by {@code overscan} rows each side. Empty list → {0,-1}. */
    public int[] rangeForViewport(long scrollY, int vh, int overscan) {
        if (count == 0) return new int[]{0, -1};
        int first = clamp(indexAtOffset(scrollY) - overscan, 0, count - 1);
        int last = clamp(indexAtOffset(scrollY + Math.max(vh, 0)) + overscan, 0, count - 1);
        return new int[]{first, last};
    }

    private static int clamp(int v, int lo, int hi) {
        return LazyListController.clamp(v, lo, hi);
    }
}