package io.lvjb.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Batch 4.4: data-domain decimation contract. min/max preserves transients
 * and bounds output to 2*buckets; LTTB preserves shape at exactly buckets points;
 * sourceIndex always maps back to the original sample; large spans stay bounded.
 */
class DecimatorTest {

    private static int[] signal(int n) {
        int[] d = new int[n];
        for (int i = 0; i < n; i++) {
            d[i] = (int) (500 + 300 * Math.sin(i * 0.01) + 50 * Math.sin(i * 0.1));
        }
        // inject sharp transients that must survive decimation
        d[n / 4] = 5000;
        d[n / 2] = -4000;
        d[3 * n / 4] = 6000;
        return d;
    }

    @Test
    void minMaxPreservesTransientsAndBoundsOutput() {
        int[] d = signal(200000);
        Decimator.Result r = Decimator.minMax(d, 0, d.length, 200);
        assertTrue(r.size() <= 400, "output <= 2*buckets, got " + r.size());
        assertEquals(6000, r.yMax, "global max spike preserved");
        assertEquals(-4000, r.yMin, "global min spike preserved");
        boolean hasMax = false, hasMin = false;
        for (int v : r.values) { if (v == 6000) hasMax = true; if (v == -4000) hasMin = true; }
        assertTrue(hasMax && hasMin, "spike samples present in decimated output");
    }

    @Test
    void minMaxSourceIndexMapsBack() {
        int[] d = signal(50000);
        Decimator.Result r = Decimator.minMax(d, 1000, 40000, 150);
        for (int k = 0; k < r.size(); k++) {
            assertEquals(d[r.sourceIndex[k]], r.values[k], "value matches source sample");
            assertTrue(r.sourceIndex[k] >= 1000 && r.sourceIndex[k] < 40000);
        }
        // temporal order non-decreasing
        for (int k = 1; k < r.size(); k++)
            assertTrue(r.sourceIndex[k] >= r.sourceIndex[k - 1], "temporal order");
    }

    @Test
    void minMaxVerbatimWhenFewPoints() {
        int[] d = {10, 20, 30, 40, 50};
        Decimator.Result r = Decimator.minMax(d, 0, 5, 100);   // n <= 2*buckets
        assertEquals(5, r.size());
        assertArrayEquals(d, r.values);
        assertEquals(10, r.yMin);
        assertEquals(50, r.yMax);
    }

    @Test
    void lttbKeepsEndpointsAndExactCount() {
        int[] d = signal(100000);
        Decimator.Result r = Decimator.lttb(d, 0, d.length, 300);
        assertEquals(300, r.size(), "LTTB outputs exactly buckets points");
        assertEquals(d[0], r.values[0], "first sample kept");
        assertEquals(d[d.length - 1], r.values[r.size() - 1], "last sample kept");
        assertEquals(d[0], r.sourceIndex[0] == 0 ? d[0] : Integer.MIN_VALUE);
        for (int k = 0; k < r.size(); k++)
            assertEquals(d[r.sourceIndex[k]], r.values[k]);
    }

    @Test
    void lttbVerbatimWhenFewPoints() {
        int[] d = {5, 15, 25};
        Decimator.Result r = Decimator.lttb(d, 0, 3, 100);
        assertArrayEquals(d, r.values);
    }

    @Test
    void emptySpanIsEmpty() {
        Decimator.Result a = Decimator.minMax(new int[0], 0, 0, 100);
        assertEquals(0, a.size());
        Decimator.Result b = Decimator.lttb(new int[]{1, 2, 3}, 1, 1, 100);
        assertEquals(0, b.size());
    }

    @Test
    void subWindowDecimation() {
        int[] d = signal(100000);
        Decimator.Result r = Decimator.minMax(d, 20000, 60000, 100);
        assertTrue(r.size() <= 200);
        for (int s : r.sourceIndex) assertTrue(s >= 20000 && s < 60000);
        // the -4000 spike at n/2=50000 is inside [20000,60000)
        assertEquals(-4000, r.yMin);
    }
}