package io.lvjb.demo.editor;
import io.lvjb.ui.State;
import io.lvjb.ui.El;

import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * B5 fix (lesson 147): scroll handle for a {@link RichEditView} viewport, mirroring
 * {@link LazyListController}. The viewport scrolls NATIVELY (wheel / drag / scrollbar /
 * inertia); SCROLL feedback derives the visible window. {@link #scrollToLine} issues a
 * relative {@link PropId#SCROLL_TO} command so buttons / cursor auto-scroll position the
 * native scrollbar too (not just the Java window).
 */
public final class RichEditController {
    Node viewport;
    int scrollY;
    /** Absolute Y last commanded (resynced from SCROLL feedback) for relative deltas. */
    int commandedY;
    /** Monospace line height (from FONT_METRICS); set before/at render. */
    public int lineHeight = 24;
    /** Monospace glyph advance (from FONT_METRICS); for pointer column math. */
    public int advance = 11;
    /** Lesson 156: configurable editor palette (defaults preserve the original dark look;
     *  a host app — e.g. the VSCode demo — overrides these for its own theme). */
    public int bg = 0xFF1E1E2E, gutterBg = 0xFF181825, text = 0xFFCDD6F4, gutterText = 0xFF585B70;
    /** Lesson 156: the RichEdit display node, captured via ref (no structural navigation). */
    public Node editorNode;
    /** Lesson 163: editor internals — current-line highlight + brighter active line number. */
    public boolean showCurrentLine = true;
    public int gutterActive = 0xFFC6C6C6;        // active line number color (brighter than gutterText)
    public int currentLineBg = 0xFFFFFFFF;       // current-line band color (white in dark, blue/black in light)
    public int currentLineOpa = 22;              // current-line band overlay opacity (0..255)
    /** Lesson 163: minimap (right-side document overview); off by default. */
    public boolean showMinimap = false;
    public int minimapWidth = 64;
    public int minimapSliderBg = 0xFFFFFFFF;     // minimap viewport slider color
    /** Extra selection/highlight rects (e.g. Find & Replace matches) merged into SELECTION_RECTS. */
    public java.util.List<int[]> extraHighlights = java.util.Collections.emptyList();
    /** Desktop press+drag selection: disable scroll-chaining from RichEdit to viewport. */
    public boolean dragSelect = false;
    /** Incrementing focus-request trigger so RichEdit re-claims keypad focus. */
    public int focusSeq = 1;
    /** Deferred scroll target when scrollToLine is called before viewport mounts. */
    int pendingScrollLine = -1;
    int lineCount;
    int visibleCount = 1;

    final State<Integer> scrollLine = State.of(0);
    /** Exact native pixel scroll Y (tracks sub-line scrolling for zero-offset current-line band & gutter). */
    final State<Integer> scrollYState = State.of(0);
    /** True while a press/long-press drag is selecting text (disables viewport scroll). */
    public final State<Boolean> selecting = State.of(false);

    /** Pointer handlers (lesson 153): press/tap places cursor; drag selects. */
    public El.PointHandler onPress;
    public El.PointHandler onTap;
    public El.PointHandler onLongPress;
    public El.PointHandler onPressing;
    public El.PointHandler onReleased;
    /** Plan Item 6: first-class FONT_METRICS callback (advance, lineHeight). */
    public El.PointHandler onFontMetrics;

    /** Current top visible line. */
    public int scrollLine() { return scrollLine.get(); }

    /** Whole lines fitting the viewport (set by RichEditView.render from FONT_METRICS). */
    public int visibleCount() { return visibleCount; }

    /** The scroll-line State (read in a render lambda to subscribe to scroll changes). */
    public State<Integer> scrollLineState() { return scrollLine; }

    /** Scroll so {@code line} is at the top of the viewport (clamped); positions the
     *  native scrollbar via a relative SCROLL_TO command and updates the window. If called
     *  before the viewport mounts (e.g. opening a file from Search/Problems), defers until mount. */
    public void scrollToLine(int line) {
        if (viewport == null || lineCount <= 0) {
            int req = Math.max(0, line);
            pendingScrollLine = req;
            if (scrollLine.get() != req) scrollLine.set(req);
            return;
        }
        pendingScrollLine = -1;
        int max = Math.max(0, lineCount - visibleCount);
        int clamped = Math.max(0, Math.min(line, max));
        int target = clamped * lineHeight;
        int delta = commandedY - target;   // lv_obj_scroll_by: positive = scroll up
        commandedY = target;
        scrollY = target;
        if (scrollYState.get() != target) scrollYState.set(target);
        if (scrollLine.get() != clamped) scrollLine.set(clamped);
        if (delta != 0) {
            ByteBuffer b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(0).putInt(delta).putInt(0);
            viewport.command(PropId.SCROLL_TO, b.array());
        }
    }

    /** Called when viewport mounts to apply any deferred scrollToLine target. */
    void flushPendingScroll() {
        if (pendingScrollLine >= 0 && viewport != null && lineCount > 0) {
            int target = pendingScrollLine;
            pendingScrollLine = -1;
            scrollToLine(target);
        }
    }

    /** Scroll by a number of lines (page up/down). */
    public void scrollByLines(int deltaLines) {
        scrollToLine(scrollLine.get() + deltaLines);
    }

    static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}