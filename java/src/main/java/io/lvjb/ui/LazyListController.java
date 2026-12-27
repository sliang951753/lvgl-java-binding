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
    int scrollY;
    int itemHeight = 1;
    int count;
    int overscan;

    final State<Integer> viewportH = State.of(0);
    final State<int[]> window = State.of(new int[]{0, -1});
    private Object viewKey;

    /** Bind this controller to a logical view (e.g. a directory). When the key
     *  changes, reset the scroll position + window to the top while KEEPING the
     *  resolved viewport height — so a reused viewport (whose size did not
     *  change, hence no fresh SIZE_CHANGED) still mounts its window immediately.
     *  Call once per render before {@link LazyList#column}. */
    public void bindView(Object key) {
        if (!java.util.Objects.equals(viewKey, key)) {
            viewKey = key;
            scrollY = 0;
            window.set(new int[]{0, -1});
        }
    }

    /** Scroll so item {@code index} lands at the top of the viewport. Mounts
     *  the target window immediately (window State) AND issues the SCROLL_TO
     *  command to position the native scrollbar/inertia. */
    public void scrollToIndex(int index) {
        if (itemHeight <= 0 || count <= 0) return;
        int vh = viewportH.get();
        int f = clamp(index - overscan, 0, count - 1);
        int l = clamp(index + vh / itemHeight + overscan, 0, count - 1);
        int[] cur = window.get();
        if (cur[0] != f || cur[1] != l) window.set(new int[]{f, l});
        if (viewport != null) {
            int delta = index * itemHeight - scrollY;
            if (delta != 0) {
                ByteBuffer b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
                b.putInt(0);          // x
                b.putInt(delta);      // y (relative scroll_by)
                b.putInt(0);          // flags
                viewport.command(PropId.SCROLL_TO, b.array());
            }
        }
    }

    /** Latest scroll_y reported by the viewport (pixels). */
    public int scrollY() { return scrollY; }

    static int clamp(int v, int lo, int hi) {
        if (hi < lo) return lo;
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
