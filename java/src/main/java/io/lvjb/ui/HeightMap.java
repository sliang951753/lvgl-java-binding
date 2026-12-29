package io.lvjb.ui;

/**
 * Plan v2 Batch 4.2: unified scroll-offset ↔ index map for a virtualized list.
 * Two implementations share this contract so {@link LazyList} / {@link LazyListController}
 * work identically regardless of how row heights are known:
 * <ul>
 *   <li>{@link HeightIndex} — exact blocked prefix-sum (heights known up front:
 *       {@link HeightModel#fixed} / {@link HeightModel#of}).</li>
 *   <li>{@link EstimatedHeightIndex} — estimate-and-converge (heights unknown until
 *       measured: {@link HeightModel#estimated}); Compose / SwiftUI style.</li>
 * </ul>
 * Offsets are {@code long} so a very tall list cannot overflow int.
 */
public interface HeightMap {
    /** Number of rows. */
    int count();

    /** Total scrollable content height (pixels). May be an estimate that converges
     *  as rows are measured (estimated route). */
    long totalHeight();

    /** Pixel offset of the TOP of item {@code index} (sum of heights [0,index)). */
    long prefixHeight(int index);

    /** Largest item index whose top is at or above pixel offset {@code y},
     *  clamped to [0, count-1]. */
    int indexAtOffset(long y);

    /** Render window [first,last] for a viewport at {@code scrollY} of height
     *  {@code vh}, padded by {@code overscan} rows each side. Empty list → {0,-1}. */
    int[] rangeForViewport(long scrollY, int vh, int overscan);
}