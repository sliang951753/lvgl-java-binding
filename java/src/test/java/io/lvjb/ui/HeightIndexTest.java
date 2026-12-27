package io.lvjb.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Batch 4.1: exact prefix-sum height index for variable-height
 * virtualization. Verifies the blocked prefix-sum math (uniform fast path +
 * data-driven variable heights), boundary clamping, and viewport-range mapping.
 */
class HeightIndexTest {

    @Test
    void uniformFastPathIsExact() {
        HeightIndex hi = new HeightIndex(HeightModel.fixed(40), 10000);
        assertEquals(400000L, hi.totalHeight());
        assertEquals(0L, hi.prefixHeight(0));
        assertEquals(4000L, hi.prefixHeight(100));
        assertEquals(400000L, hi.prefixHeight(10000));
        assertEquals(0, hi.indexAtOffset(0));
        assertEquals(100, hi.indexAtOffset(4000));
        assertEquals(100, hi.indexAtOffset(4039));   // within row 100
        assertEquals(101, hi.indexAtOffset(4040));
        assertEquals(9999, hi.indexAtOffset(999999)); // clamp past end
    }

    @Test
    void variableHeightsPrefixAndLookup() {
        int[] heights = {10, 20, 30, 40, 50};        // prefix: 0,10,30,60,100,150
        HeightIndex hi = new HeightIndex(HeightModel.of(i -> heights[i]), heights.length);
        assertEquals(150L, hi.totalHeight());
        assertEquals(0L, hi.prefixHeight(0));
        assertEquals(10L, hi.prefixHeight(1));
        assertEquals(30L, hi.prefixHeight(2));
        assertEquals(60L, hi.prefixHeight(3));
        assertEquals(100L, hi.prefixHeight(4));
        assertEquals(150L, hi.prefixHeight(5));
        assertEquals(0, hi.indexAtOffset(0));
        assertEquals(0, hi.indexAtOffset(9));
        assertEquals(1, hi.indexAtOffset(10));
        assertEquals(1, hi.indexAtOffset(29));
        assertEquals(2, hi.indexAtOffset(30));
        assertEquals(3, hi.indexAtOffset(60));
        assertEquals(4, hi.indexAtOffset(149));
        assertEquals(4, hi.indexAtOffset(150));       // clamp to last
        assertEquals(4, hi.indexAtOffset(9999));
    }

    @Test
    void variableHeightsCrossBlockBoundary() {
        // Heights vary across many blocks (BLOCK=256); verify lookup deep in the list.
        HeightModel m = HeightModel.of(i -> 30 + (i % 3) * 20);   // 30,50,70 cycle
        int n = 2000;
        HeightIndex hi = new HeightIndex(m, n);
        // Reference prefix by brute force.
        long[] ref = new long[n + 1];
        for (int i = 0; i < n; i++) ref[i + 1] = ref[i] + m.height(i);
        assertEquals(ref[n], hi.totalHeight());
        for (int idx : new int[]{0, 1, 255, 256, 257, 511, 512, 1000, 1999, 2000}) {
            assertEquals(ref[idx], hi.prefixHeight(idx), "prefixHeight(" + idx + ")");
        }
        // indexAtOffset at each row top must return that row.
        for (int idx : new int[]{0, 256, 512, 1000, 1500, 1999}) {
            assertEquals(idx, hi.indexAtOffset(ref[idx]), "indexAtOffset(top of " + idx + ")");
            if (idx > 0) assertEquals(idx - 1, hi.indexAtOffset(ref[idx] - 1),
                    "just above top of " + idx);
        }
    }

    @Test
    void rangeForViewportPadsOverscan() {
        HeightIndex hi = new HeightIndex(HeightModel.fixed(40), 1000);
        int[] r = hi.rangeForViewport(4000, 240, 2);   // top row 100, 6 visible
        assertEquals(98, r[0]);
        assertEquals(108, r[1]);
        int[] top = hi.rangeForViewport(0, 240, 2);
        assertEquals(0, top[0]);                        // clamp at start
        int[] end = hi.rangeForViewport(39900, 240, 2);
        assertEquals(999, end[1]);                      // clamp at end
    }

    @Test
    void emptyListIsEmptyWindow() {
        HeightIndex hi = new HeightIndex(HeightModel.fixed(40), 0);
        assertEquals(0L, hi.totalHeight());
        assertEquals(0, hi.indexAtOffset(100));
        assertArrayEquals(new int[]{0, -1}, hi.rangeForViewport(0, 240, 2));
    }
}