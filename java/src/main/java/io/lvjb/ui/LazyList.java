package io.lvjb.ui;

import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.Layout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Plan v2 Phase 2 Batch 2.1: fixed-height virtualized scrolling list (the
 * Compose LazyColumn / SwiftUI LazyVStack analog). Pure Java — reuses the
 * existing {@link EventMask#SCROLL} (TYPE_SCROLL scroll_x/y, C-side coalesced),
 * {@link EventMask#SIZE_CHANGED} (TYPE_SIZE viewport w/h) and
 * {@link io.lvjb.runtime.PropId#SCROLL_TO} command; no C or wire change.
 *
 * <p>Only the visible window plus {@code overscan} rows on each side are
 * mounted. The content is {@code topSpacer(first*h) + window items +
 * bottomSpacer((count-1-last)*h)}, so the total scrollable height stays
 * {@code count*h} and LVGL's native scrollbar ratio + inertial scrolling are
 * preserved. The scroll handler writes the window {@link State} ONLY when the
 * computed [first,last] crosses a row boundary — pixel-level micro-scrolls
 * trigger no reconcile. Each item is a keyed {@link El#scope(String, Object,
 * java.util.function.Supplier)} (memo by key), so rows that stay in the window
 * across a scroll skip re-rendering (Host.scopeSkipCount).
 */
public final class LazyList {

    private LazyList() {}

    /** Build a virtualized column with an external controller (for
     *  {@link LazyListController#scrollToIndex}). The memo dep defaults to the
     *  key, so surviving rows skip re-render across a scroll. */
    public static El column(LazyListController ctl, int count, int itemHeightPx,
                            int overscan, IntFunction<Object> keyFn,
                            IntFunction<El> itemBuilder) {
        return column(ctl, count, itemHeightPx, overscan, keyFn, keyFn, itemBuilder);
    }

    /** As above with a separate memo-dep function: {@code keyFn} gives the
     *  stable identity key, {@code depFn} gives the content version. Use it
     *  when row content depends on state outside the key (e.g. a selection
     *  highlight) — bump the dep when that state changes so visible rows
     *  re-render, while pure scrolling (dep unchanged) still memo-skips. */
    public static El column(LazyListController ctl, int count, int itemHeightPx,
                            int overscan, IntFunction<Object> keyFn,
                            IntFunction<Object> depFn, IntFunction<El> itemBuilder) {
        if (count < 0) throw new IllegalArgumentException("count >= 0");
        if (itemHeightPx <= 0) throw new IllegalArgumentException("itemHeightPx > 0");
        if (overscan < 0) overscan = 0;
        ctl.itemHeight = itemHeightPx;
        ctl.count = count;
        ctl.overscan = overscan;
        final int n = count, h = itemHeightPx, over = overscan;
        return El.scope(() -> {
            int vh = ctl.viewportH.get();
            int[] w = ctl.window.get();
            int first = w[0], last = w[1];
            if (last < 0 && vh > 0 && n > 0) {
                // Viewport height known but window not yet initialized (e.g. a
                // reused viewport after bindView reset, whose size did not change
                // so no fresh SIZE_CHANGED fires): derive the top window so items
                // mount immediately.
                first = clamp(ctl.scrollY / h - over, 0, n - 1);
                last = clamp((ctl.scrollY + vh) / h + over, 0, n - 1);
            }

            List<El> kids = new ArrayList<>();
            kids.add(neutral(El.box().key("lazy-top").width(Layout.pct(100))
                    .height(first * h)).scrollable(false));
            for (int i = first; i <= last && i < n; i++) {
                final int idx = i;
                Object k = keyFn.apply(idx);
                Object dep = depFn.apply(idx);
                kids.add(El.scope("lazy-item-" + k, dep, () -> itemBuilder.apply(idx)));
            }
            int bottomH = (n - 1 - last) * h;
            if (bottomH < 0) bottomH = 0;
            kids.add(neutral(El.box().key("lazy-bottom").width(Layout.pct(100))
                    .height(bottomH)).scrollable(false));

            El content = neutral(El.column(0).key("lazy-content").width(Layout.pct(100))
                    .height(Layout.contentSize())).scrollable(false)
                    .children(kids.toArray(new El[0]));

            return neutral(El.column(0).key("lazy-viewport").width(Layout.pct(100))
                    .height(Layout.pct(100))).scrollable(true).scrollMode(DIR_VER)
                    .scrollOnFocus(false)
                    .ref(node -> ctl.viewport = node)
                    .onValue(EventMask.SCROLL, (sx, sy) -> {
                        ctl.scrollY = sy;
                        int vhCur = ctl.viewportH.get();
                        int f = clamp(sy / h - over, 0, n - 1);
                        int l = clamp((sy + vhCur) / h + over, 0, n - 1);
                        int[] cur = ctl.window.get();
                        if (cur[0] != f || cur[1] != l) ctl.window.set(new int[]{f, l});
                    })
                    .onValue(EventMask.SIZE_CHANGED, (vw, vh2) -> {
                        ctl.viewportH.set(vh2);
                        int sy = ctl.scrollY;
                        int f = clamp(sy / h - over, 0, n - 1);
                        int l = clamp((sy + vh2) / h + over, 0, n - 1);
                        int[] cur = ctl.window.get();
                        if (cur[0] != f || cur[1] != l) ctl.window.set(new int[]{f, l});
                    })
                    .children(content);
        });
    }

    private static int clamp(int v, int lo, int hi) {
        return LazyListController.clamp(v, lo, hi);
    }

    /** LV_DIR_VER = LV_DIR_TOP(1<<2) | LV_DIR_BOTTOM(1<<3): a column scrolls
     *  vertically only, so no stray horizontal scrollbar appears. */
    private static final int DIR_VER = (1 << 2) | (1 << 3);

    /** Neutralize a structural container so the list introduces no framing of
     *  its own: transparent bg (ARGB alpha 0 -> bg_opa 0), no border/pad/radius.
     *  Without this, raw LVGL obj defaults paint nested borders + padding around
     *  the rows (the host's row styles assume a flat, edge-to-edge container). */
    private static El neutral(El e) {
        return e.bgColor(0x00000000).borderWidth(0).padAll(0).radius(0);
    }
}
