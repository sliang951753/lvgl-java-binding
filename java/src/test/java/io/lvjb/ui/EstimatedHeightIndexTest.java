package io.lvjb.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Batch 4.2: estimate-and-converge height index contract. Pure Java —
 * running-mean estimate, bounded LRU measured cache, exact prefix once fully
 * measured, per-contentType means, and scrollbar convergence.
 */
class EstimatedHeightIndexTest {

    @Test
    void initialEstimateDrivesApproximateMapping() {
        EstimatedHeightIndex hi = new EstimatedHeightIndex(HeightModel.estimated(48), 1000);
        assertEquals(48, hi.estimate());
        assertEquals(0, hi.measuredCount());
        assertEquals(48000L, hi.totalHeight());          // 1000 * 48 (all estimated)
        assertEquals(480L, hi.prefixHeight(10));
        assertEquals(10, hi.indexAtOffset(480));
        assertEquals(0, hi.indexAtOffset(0));
    }

    @Test
    void fullyMeasuredSmallListBecomesExact() {
        EstimatedHeightIndex hi = new EstimatedHeightIndex(HeightModel.estimated(40), 5);
        int[] h = {30, 50, 70, 30, 50};
        for (int i = 0; i < 5; i++) hi.recordMeasurement(i, h[i]);
        assertEquals(46, hi.estimate());                 // mean(30,50,70,30,50)
        assertEquals(230L, hi.totalHeight());            // exact actual sum, no estimate term
        assertEquals(0L, hi.prefixHeight(0));
        assertEquals(30L, hi.prefixHeight(1));
        assertEquals(80L, hi.prefixHeight(2));           // 30+50
        assertEquals(150L, hi.prefixHeight(3));          // 30+50+70
        assertEquals(230L, hi.prefixHeight(5));
        assertEquals(2, hi.indexAtOffset(80));           // top of item 2
        assertEquals(4, hi.indexAtOffset(229));
    }

    @Test
    void lruCacheEvictsButEstimateConverges() {
        EstimatedHeightIndex hi = new EstimatedHeightIndex(HeightModel.estimated(40), 100, 4);
        for (int i = 0; i < 10; i++) hi.recordMeasurement(i, 50);
        assertEquals(4, hi.measuredCount());             // bounded to capacity 4
        assertEquals(50, hi.estimate());                 // running mean over all 10
        assertEquals(5000L, hi.totalHeight());           // 100 * 50 (converged)
    }

    @Test
    void contentTypeKeepsPerTypeMean() {
        EstimatedHeightIndex hi = new EstimatedHeightIndex(
                HeightModel.estimated(40, i -> (i % 2 == 0) ? "A" : "B"), 100);
        hi.recordMeasurement(0, 30);   // A
        hi.recordMeasurement(2, 50);   // A
        hi.recordMeasurement(1, 100);  // B
        assertEquals(40, hi.estimateForType("A"));       // mean(30,50)
        assertEquals(100, hi.estimateForType("B"));
        assertEquals(60, hi.estimate());                 // global mean(30,50,100)
        assertEquals(60, hi.estimateForType("unknown")); // unknown type falls back to global
    }

    @Test
    void emptyListIsEmptyWindow() {
        EstimatedHeightIndex hi = new EstimatedHeightIndex(HeightModel.estimated(48), 0);
        assertEquals(0L, hi.totalHeight());
        assertArrayEquals(new int[]{0, -1}, hi.rangeForViewport(0, 480, 2));
    }

    @Test
    void rangeForViewportPadsByOverscan() {
        EstimatedHeightIndex hi = new EstimatedHeightIndex(HeightModel.estimated(40), 1000);
        int[] r = hi.rangeForViewport(400, 480, 2);      // top index 10, bottom ~22
        assertEquals(8, r[0]);                           // 10 - 2
        assertTrue(r[1] >= 22);                          // 10 + 12 + 2
        assertTrue(r[1] - r[0] < 40);                    // bounded window
    }
}