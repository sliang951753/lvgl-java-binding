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
        ctl.heights = new HeightIndex(model, count);
        final HeightIndex hi = ctl.heights;
        final int n = count, over = overscan;
        return El.scope(() -> {
            int vh = ctl.viewportH.get();
            int[] w = ctl.window.get();
            int first = w[0], last = w[1];
            if (last < 0 && vh > 0 && n > 0) {
                // Viewport height known but window not initialized (e.g. a reused
                // viewport after bindView reset whose size did not change, so no
                // fresh SIZE_CHANGED): derive the top window so items mount now.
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
                kids.add(El.scope("lazy-item-" + k, dep, () -> itemBuilder.apply(idx)));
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
                        setWindow(ctl, hi.rangeForViewport(sy, ctl.viewportH.get(), over));
                    })
                    .onValue(EventMask.SIZE_CHANGED, (vw, vh2) -> {
                        ctl.viewportH.set(vh2);
                        setWindow(ctl, hi.rangeForViewport(ctl.scrollY, vh2, over));
                    })
                    .children(content);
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

    /** LV_DIR_VER = LV_DIR_TOP(1<<2) | LV_DIR_BOTTOM(1<<3): vertical scroll only. */
    private static final int DIR_VER = (1 << 2) | (1 << 3);

    /** Neutralize a structural container: transparent bg, no border/pad/radius,
     *  so the list introduces no framing of its own (flat edge-to-edge rows). */
    private static El neutral(El e) {
        return e.bgColor(0x00000000).borderWidth(0).padAll(0).radius(0);
    }
}