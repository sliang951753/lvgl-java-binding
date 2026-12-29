package io.lvjb.ui;

import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.Layout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Virtualized scrolling list (the Compose LazyColumn / SwiftUI LazyVStack
 * analog). Pure Java — reuses the existing {@link EventMask#SCROLL}
 * (TYPE_SCROLL scroll_x/y, C-side coalesced), {@link EventMask#SIZE_CHANGED}
 * (TYPE_SIZE viewport w/h) and {@link io.lvjb.runtime.PropId#SCROLL_TO} command;
 * no C or wire change.
 *
 * <p>Only the visible window plus {@code overscan} rows on each side are mounted.
 * The content is {@code topSpacer + window items + bottomSpacer}; the spacers are
 * sized from a {@link HeightIndex} prefix-sum so the total scrollable height and
 * LVGL's native scrollbar ratio + inertial scrolling are preserved. Batch 2.1 was
 * fixed-height; Batch 4.1 generalizes to a {@link HeightModel} (constant or
 * data-driven variable height) with exact {@code scrollY <-> index} mapping.
 *
 * <p>The scroll handler writes the window {@link State} ONLY when the computed
 * [first,last] crosses a row boundary — pixel-level micro-scrolls trigger no
 * reconcile. Each item is a keyed {@link El#scope(String, Object,
 * java.util.function.Supplier)} (memo by dep), so rows that stay in the window
 * across a scroll skip re-rendering (Host.scopeSkipCount).
 */
public final class LazyList {

    private LazyList() {}

    // ---- fixed-height convenience (Batch 2.1 API, unchanged behavior) ----

    public static El column(LazyListController ctl, int count, int itemHeightPx,
                            int overscan, IntFunction<Object> keyFn,
                            IntFunction<El> itemBuilder) {
        return column(ctl, count, HeightModel.fixed(itemHeightPx), overscan, keyFn, keyFn, itemBuilder);
    }

    public static El column(LazyListController ctl, int count, int itemHeightPx,
                            int overscan, IntFunction<Object> keyFn,
                            IntFunction<Object> depFn, IntFunction<El> itemBuilder) {
        return column(ctl, count, HeightModel.fixed(itemHeightPx), overscan, keyFn, depFn, itemBuilder);
    }

    // ---- variable-height (Batch 4.1) ----

    /** Variable-height column with a {@link HeightModel}; memo dep defaults to key. */
    public static El column(LazyListController ctl, int count, HeightModel model,
                            int overscan, IntFunction<Object> keyFn,
                            IntFunction<El> itemBuilder) {
        return column(ctl, count, model, overscan, keyFn, keyFn, itemBuilder);
    }

    /** Variable-height column with separate identity ({@code keyFn}) and content
     *  version ({@code depFn}) functions. {@code model} supplies each row's height
     *  (constant via {@link HeightModel#fixed} or data-driven via {@link HeightModel#of}). */
    public static El column(LazyListController ctl, int count, HeightModel model,
                            int overscan, IntFunction<Object> keyFn,
                            IntFunction<Object> depFn, IntFunction<El> itemBuilder) {
        if (count < 0) throw new IllegalArgumentException("count >= 0");
        if (model == null) throw new IllegalArgumentException("model != null");
        if (overscan < 0) overscan = 0;
        ctl.count = count;
        ctl.overscan = overscan;
        ctl.itemHeight = model.isUniform() ? model.uniformHeight : 0;
        ctl.heights = model.isEstimated()
                ? new EstimatedHeightIndex(model, count)
                : new HeightIndex(model, count);
        final HeightMap hi = ctl.heights;
        final EstimatedHeightIndex ehi = model.isEstimated() ? (EstimatedHeightIndex) hi : null;
        final int n = count, over = overscan;
        return El.scope(() -> {
            if (ehi != null) ctl.measureRev.get();   // subscribe: re-render spacers on measurement
            int vh = ctl.viewportH.get();
            int[] w = ctl.window.get();
            int first = w[0], last = w[1];
            if ((last < 0 || first >= n) && vh > 0 && n > 0) {
                // Viewport height known but window not initialized (e.g. a reused
                // viewport after bindView reset whose size did not change, so no
                // fresh SIZE_CHANGED) or list shrank past previous window:
                // derive the current window so items mount now.
                int[] r = hi.rangeForViewport(ctl.scrollY, vh, over);
                first = r[0]; last = r[1];
            }

            List<El> kids = new ArrayList<>();
            kids.add(neutral(El.box().key("lazy-top").width(Layout.pct(100))
                    .height(px(hi.prefixHeight(first)))).scrollable(false));
            for (int i = first; i <= last && i < n; i++) {
                final int idx = i;
                Object k = keyFn.apply(idx);
                Object dep = depFn.apply(idx);
                kids.add(El.scope("lazy-item-" + k, dep, () -> {
                    El row = itemBuilder.apply(idx);
                    if (ehi != null) {
                        // Measure the laid-out row height -> converge the estimate.
                        row = row.onValue(EventMask.SIZE_CHANGED, (rw, rh) -> {
                            ehi.recordMeasurement(idx, rh);
                            ctl.measureRev.set(ctl.measureRev.get() + 1);
                        });
                    }
                    return row;
                }));
            }
            long bottomH = hi.totalHeight() - hi.prefixHeight(last + 1);
            kids.add(neutral(El.box().key("lazy-bottom").width(Layout.pct(100))
                    .height(px(bottomH))).scrollable(false));

            El content = neutral(El.column(0).key("lazy-content").width(Layout.pct(100))
                    .height(Layout.contentSize())).scrollable(false)
                    .children(kids.toArray(new El[0]));

            return neutral(El.column(0).key("lazy-viewport").width(Layout.pct(100))
                    .height(Layout.pct(100))).scrollable(true).scrollMode(DIR_VER)
                    .scrollOnFocus(false)
                    .ref(node -> ctl.viewport = node)
                    .onValue(EventMask.SCROLL, (sx, sy) -> {
                        ctl.scrollY = sy;
                        ctl.commandedY = sy;   // resync commanded offset with native truth
                        setWindow(ctl, hi.rangeForViewport(sy, ctl.viewportH.get(), over));
                    })
                    .onValue(EventMask.SIZE_CHANGED, (vw, vh2) -> {
                        ctl.viewportH.set(vh2);
                        setWindow(ctl, hi.rangeForViewport(ctl.scrollY, vh2, over));
                    })
                    .children(content);
        });
    }

    // ---- horizontal LazyRow & multi-column LazyGrid (Compose P1 parity) ----

    /** Virtualized horizontal scrolling list (Compose {@code LazyRow} analog). */
    public static El row(LazyListController ctl, int count, int itemWidthPx,
                         int overscan, IntFunction<Object> keyFn,
                         IntFunction<El> itemBuilder) {
        return row(ctl, count, itemWidthPx, overscan, keyFn, keyFn, itemBuilder);
    }

    /** Virtualized horizontal scrolling list with explicit memo {@code depFn}. */
    public static El row(LazyListController ctl, int count, int itemWidthPx,
                         int overscan, IntFunction<Object> keyFn,
                         IntFunction<Object> depFn, IntFunction<El> itemBuilder) {
        if (count < 0) throw new IllegalArgumentException("count >= 0");
        if (itemWidthPx <= 0) throw new IllegalArgumentException("itemWidthPx > 0");
        if (overscan < 0) overscan = 0;
        ctl.count = count;
        ctl.overscan = overscan;
        ctl.itemHeight = itemWidthPx;
        ctl.heights = new HeightIndex(HeightModel.fixed(itemWidthPx), count);
        final HeightMap wi = ctl.heights;
        final int n = count, over = overscan;
        return El.scope(() -> {
            int vw = ctl.viewportW.get();
            int[] w = ctl.window.get();
            int first = w[0], last = w[1];
            if (last < 0 && vw > 0 && n > 0) {
                int[] r = wi.rangeForViewport(ctl.scrollX, vw, over);
                first = r[0]; last = r[1];
            }

            List<El> kids = new ArrayList<>();
            kids.add(neutral(El.box().key("lazy-left").height(Layout.pct(100))
                    .width(px(wi.prefixHeight(first)))).scrollable(false));
            for (int i = first; i <= last && i < n; i++) {
                final int idx = i;
                Object k = keyFn.apply(idx);
                Object dep = depFn.apply(idx);
                kids.add(El.scope("lazy-item-" + k, dep, () -> itemBuilder.apply(idx)));
            }
            long rightW = wi.totalHeight() - wi.prefixHeight(last + 1);
            kids.add(neutral(El.box().key("lazy-right").height(Layout.pct(100))
                    .width(px(rightW))).scrollable(false));

            El content = neutral(El.row(0).key("lazy-content").width(Layout.contentSize())
                    .height(Layout.pct(100))).scrollable(false)
                    .children(kids.toArray(new El[0]));

            return neutral(El.row(0).key("lazy-viewport").width(Layout.pct(100))
                    .height(Layout.pct(100))).scrollable(true).scrollMode(DIR_HOR)
                    .scrollOnFocus(false)
                    .ref(node -> ctl.viewport = node)
                    .onValue(EventMask.SCROLL, (sx, sy) -> {
                        ctl.scrollX = sx;
                        setWindow(ctl, wi.rangeForViewport(sx, ctl.viewportW.get(), over));
                    })
                    .onValue(EventMask.SIZE_CHANGED, (vw2, vh2) -> {
                        ctl.viewportW.set(vw2);
                        setWindow(ctl, wi.rangeForViewport(ctl.scrollX, vw2, over));
                    })
                    .children(content);
        });
    }

    /** Virtualized multi-column vertical grid (Compose {@code LazyVerticalGrid} analog). */
    public static El grid(LazyListController ctl, int count, int columns,
                          int rowHeightPx, int gapPx, int overscan,
                          IntFunction<Object> keyFn, IntFunction<El> itemBuilder) {
        return grid(ctl, count, columns, rowHeightPx, gapPx, overscan, keyFn, keyFn, itemBuilder);
    }

    /** Virtualized multi-column vertical grid with explicit memo {@code depFn}. */
    public static El grid(LazyListController ctl, int count, int columns,
                          int rowHeightPx, int gapPx, int overscan,
                          IntFunction<Object> keyFn, IntFunction<Object> depFn,
                          IntFunction<El> itemBuilder) {
        if (count < 0) throw new IllegalArgumentException("count >= 0");
        if (columns <= 0) throw new IllegalArgumentException("columns > 0");
        if (rowHeightPx <= 0) throw new IllegalArgumentException("rowHeightPx > 0");
        int gap = Math.max(0, gapPx);
        int rowCount = (count + columns - 1) / columns;
        int stride = rowHeightPx + gap;
        return column(ctl, rowCount, stride, overscan,
                rowIdx -> "r" + rowIdx,
                rowIdx -> {
                    int start = rowIdx * columns;
                    int end = Math.min(count, start + columns);
                    List<Object> deps = new ArrayList<>(end - start);
                    for (int i = start; i < end; i++) deps.add(depFn.apply(i));
                    return deps;
                },
                rowIdx -> {
                    int start = rowIdx * columns;
                    List<El> cells = new ArrayList<>(columns);
                    for (int c = 0; c < columns; c++) {
                        int idx = start + c;
                        if (idx < count) {
                            Object k = keyFn.apply(idx);
                            El item = itemBuilder.apply(idx);
                            cells.add(neutral(El.box().key("g-" + k).height(rowHeightPx).flexGrow(1))
                                    .scrollable(false)
                                    .children(item));
                        } else {
                            cells.add(neutral(El.box().key("g-pad-" + rowIdx + "-" + c)
                                    .height(rowHeightPx).flexGrow(1))
                                    .scrollable(false).clickable(false));
                        }
                    }
                    return neutral(El.row(gap).fillMaxWidth().height(stride))
                            .padBottom(gap)
                            .scrollable(false)
                            .children(cells.toArray(new El[0]));
                });
    }

    private static void setWindow(LazyListController ctl, int[] r) {
        int[] cur = ctl.window.get();
        if (cur[0] != r[0] || cur[1] != r[1]) ctl.window.set(r);
    }

    /** Clamp a long pixel height to the int range LVGL accepts. */
    private static int px(long h) {
        if (h < 0) return 0;
        return h > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) h;
    }

    /** LV_DIR_HOR = LV_DIR_LEFT(1<<0) | LV_DIR_RIGHT(1<<1): horizontal scroll only. */
    private static final int DIR_HOR = (1 << 0) | (1 << 1);
    /** LV_DIR_VER = LV_DIR_TOP(1<<2) | LV_DIR_BOTTOM(1<<3): vertical scroll only. */
    private static final int DIR_VER = (1 << 2) | (1 << 3);

    /** Neutralize a structural container: transparent bg, no border/pad/radius,
     *  so the list introduces no framing of its own (flat edge-to-edge rows). */
    private static El neutral(El e) {
        return e.bgColor(0x00000000).borderWidth(0).padAll(0).radius(0);
    }
}