package io.lvjb.ui;

import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Plan v2 Phase 2 Batch 2.1: handle for a {@link LazyList} viewport. Owns the
 * viewport-height and render-window {@link State}s (read by the LazyList scope,
 * written by the scroll/size handlers and {@link #scrollToIndex}). Captures the
 * runtime viewport node (via {@link El#ref}) and tracks the latest scroll_y so
 * scrollToIndex can also issue a relative {@link PropId#SCROLL_TO} command (the
 * existing W5d scroll command — no new wire op) to position the native
 * scrollbar.
 */
public final class LazyListController {
    Node viewport;
    int scrollX;
    int scrollY;
    /** Absolute Y offset last commanded by scrollToIndex (resynced from SCROLL
     *  feedback). Used for relative deltas so consecutive scrollToIndex calls stay
     *  correct even when native SCROLL feedback lags (first scroll after mount). */
    int commandedY;
    int itemHeight = 1;
    int count;
    int overscan;
    HeightMap heights;   // Batch 4.1 exact prefix-sum / 4.2 estimated (set by LazyList.column)

    final State<Integer> viewportW = State.of(0);
    final State<Integer> viewportH = State.of(0);
    final State<int[]> window = State.of(new int[]{0, -1});
    /** Batch 4.2: bumped when a row reports a measured height so the estimated index's
     *  new estimate/totalHeight re-renders the spacers (plain-field mutation alone would
     *  not recompose — same lesson as TrendApp panRev). */
    final State<Integer> measureRev = State.of(0);
    private Object viewKey;

    /** Bind this controller to a logical view (e.g. a directory). When the key
     *  changes, reset the scroll position + window to the top while KEEPING the
     *  resolved viewport height — so a reused viewport (whose size did not
     *  change, hence no fresh SIZE_CHANGED) still mounts its window immediately.
     *  Call once per render before {@link LazyList#column}. */
    public void bindView(Object key) {
        if (!java.util.Objects.equals(viewKey, key)) {
            int prevX = scrollX;
            int prevY = scrollY;
            viewKey = key;
            scrollX = 0;
            scrollY = 0;
            commandedY = 0;
            window.set(new int[]{0, -1});
            if (viewport != null && (prevX != 0 || prevY != 0)) {
                ByteBuffer b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
                b.putInt(prevX);      // lv_obj_scroll_by: positive shifts content right -> scroll_x back to 0
                b.putInt(prevY);      // lv_obj_scroll_by: positive shifts content down  -> scroll_y back to 0
                b.putInt(0);          // flags (instant, no anim)
                viewport.command(PropId.SCROLL_TO, b.array());
            }
        }
    }

    /** Scroll so item {@code index} lands at the top of the viewport. Mounts
     *  the target window immediately (window State) AND issues the SCROLL_TO
     *  command to position the native scrollbar/inertia. Uses the height index
     *  for an exact pixel target (variable-height safe). */
    public void scrollToIndex(int index) {
        if (count <= 0) return;
        int idx = clamp(index, 0, count - 1);
        int vh = viewportH.get();
        long target = heights != null ? heights.prefixHeight(idx) : (long) idx * itemHeight;
        int[] r = heights != null
                ? heights.rangeForViewport(target, vh, overscan)
                : new int[]{clamp(idx - overscan, 0, count - 1),
                            clamp(idx + vh / Math.max(itemHeight, 1) + overscan, 0, count - 1)};
        int[] cur = window.get();
        if (cur[0] != r[0] || cur[1] != r[1]) window.set(r);
        // Relative delta from the COMMANDED offset, not the async scrollY feedback:
        // the first scroll after mount fires before the viewport SCROLL handler is
        // wired, so scrollY stays stale and a feedback-based delta over-scrolls.
        int delta = (int) (commandedY - target); // lv_obj_scroll_by: positive = scroll up, negative = scroll down
        commandedY = (int) target;
        if (viewport != null) {
            if (delta != 0) {
                ByteBuffer b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
                b.putInt(0);          // x
                b.putInt(delta);      // y (relative scroll_by)
                b.putInt(0);          // flags
                viewport.command(PropId.SCROLL_TO, b.array());
            }
        }
    }

    /** Latest scroll_x reported by the viewport (pixels, for {@link LazyList#row}). */
    public int scrollX() { return scrollX; }

    /** Latest scroll_y reported by the viewport (pixels). */
    public int scrollY() { return scrollY; }

    /** Current render window [firstIndex,lastIndex] (inclusive; {0,-1} if empty). */
    public int[] windowRange() { return window.get(); }

    /** The active height map (exact {@link HeightIndex} or {@link EstimatedHeightIndex}). */
    public HeightMap heightMap() { return heights; }

    /** Compose-style anchor: index of the item at the top of the viewport. */
    public int firstVisibleIndex() {
        if (count <= 0) return 0;
        return heights != null ? heights.indexAtOffset(scrollY)
                : clamp(scrollY / Math.max(itemHeight, 1), 0, count - 1);
    }

    /** Compose-style anchor: pixel offset of {@link #firstVisibleIndex()} scrolled
     *  past the top of the viewport (0 .. itemHeight-1). */
    public int firstVisibleItemScrollOffset() {
        if (count <= 0) return 0;
        int idx = firstVisibleIndex();
        long top = heights != null ? heights.prefixHeight(idx) : (long) idx * itemHeight;
        return (int) Math.max(0, scrollY - top);
    }

    static int clamp(int v, int lo, int hi) {
        if (hi < lo) return lo;
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
