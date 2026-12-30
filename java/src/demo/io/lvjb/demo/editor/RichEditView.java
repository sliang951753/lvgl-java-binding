package io.lvjb.demo.editor;
import io.lvjb.ui.El;

import io.lvjb.runtime.Display;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.Layout;

import java.util.ArrayList;
import java.util.List;

/**
 * B5 (lesson 146) + scroll fixes (lessons 147/148/149/150): a scrolling, line-numbered
 * editor view (T2 composite) with a hybrid rendering strategy.
 *
 * <p>Normal files ({@code lineCount <= FULL_RENDER_MAX}): the RichEdit renders the FULL
 * document and scrolls NATIVELY itself. Span content is static during scroll, so scrolling
 * triggers NO Java span re-render — pure LVGL, fast flings never flicker. Cursor/selection
 * use ABSOLUTE line indices (C subtracts the RichEdit's own scroll_y).
 *
 * <p>Very large files ({@code lineCount > FULL_RENDER_MAX}): LAZY virtualization (lesson
 * 150) — a natively-scrollable viewport over {@code topSpacer + visible-window RichEdit +
 * bottomSpacer} (full document height); only the visible window plus a generous overscan
 * is rendered, re-derived from SCROLL feedback. Cursor/selection are window-relative. This
 * bounds memory/layout regardless of file size (the scaling path for huge documents).
 *
 * <p>The gutter (fixed) shows the visible window from SCROLL feedback in both modes.
 * {@link RichEditController} owns scroll state + programmatic SCROLL_TO (buttons/auto-scroll).
 */
public final class RichEditView {
    private RichEditView() {}

    /** LV_DIR_VER = TOP(1&lt;&lt;2) | BOTTOM(1&lt;&lt;3): vertical scroll only. */
    private static final int DIR_VER = (1 << 2) | (1 << 3);

    /** Files up to this many lines render in full (smooth scroll); larger lazy-virtualize. */
    public static final int FULL_RENDER_MAX = 1500;

    /** How many whole lines fit in the viewport. */
    public static int visibleCount(int viewportH, int lineHeight) {
        if (lineHeight <= 0) return 1;
        return Math.max(1, viewportH / lineHeight);
    }

    /** Clamp a desired top line so the window stays within the document. */
    public static int clampScroll(int scrollLine, int lineCount, int visibleCount) {
        int max = Math.max(0, lineCount - visibleCount);
        return Math.max(0, Math.min(scrollLine, max));
    }

    /** Auto-scroll target keeping cursorLine inside [scroll, scroll+visibleCount). */
    public static int scrollToCursor(int scrollLine, int cursorLine, int lineCount, int visibleCount) {
        int s = scrollLine;
        if (cursorLine < s) s = cursorLine;
        else if (cursorLine >= s + visibleCount) s = cursorLine - visibleCount + 1;
        return clampScroll(s, lineCount, visibleCount);
    }

    /** Document {line,col} under a pointer event whose (x,y) are relative to the RichEdit
     *  obj top-left (lesson 153). Accounts for the rendered window start + font metrics. */
    public static int[] pointerToPosition(RichEditController ctl, EditorModel m, int viewportH, int x, int y) {
        int lh = Math.max(1, ctl.lineHeight);
        int vc = visibleCount(viewportH, lh);
        int lineCount = m.lineCount();
        int first = clampScroll(ctl.scrollLine.get(), lineCount, vc);
        boolean full = lineCount <= FULL_RENDER_MAX;
        int overscan = full ? 0 : Math.max(vc, 8);
        int renderFirst = full ? 0 : Math.max(0, first - overscan);
        int line = clampScroll(renderFirst + Math.max(0, y) / lh, lineCount, 1);
        int adv = Math.max(1, ctl.advance);
        int col = Math.min(Math.max(0, Math.round((float) Math.max(0, x) / adv)), m.lineText(line).length());
        return new int[]{line, col};
    }

    /**
     * Render the editor view: a gutter (gutterW) + a natively-scrolling editor (contentW),
     * both viewportH tall. {@code ctl.lineHeight} must be set (from FONT_METRICS).
     * metricsPull &gt; 0 emits a FONT_METRICS pull on the RichEdit.
     */
    public static El render(RichEditController ctl, EditorModel m, int fontSize, int viewportH,
                            int gutterW, int contentW, int metricsPull, El.IntHandler onKey) {
        final int lh = Math.max(1, ctl.lineHeight);
        final int vc = visibleCount(viewportH, lh);
        final int lineCount = m.lineCount();
        ctl.lineCount = lineCount;
        ctl.visibleCount = vc;
        int first = clampScroll(ctl.scrollLine.get(), lineCount, vc);
        int last = Math.min(first + vc, lineCount);

        final boolean full = lineCount <= FULL_RENDER_MAX;
        // Lazy virtualization for huge files: render visible window + generous overscan
        // (covers fast-scroll lag); full render otherwise (static content, no flicker).
        final int overscan = full ? 0 : Math.max(vc, 8);
        int renderFirst = full ? 0 : Math.max(0, first - overscan);
        int renderLast = full ? lineCount : Math.min(lineCount, last + overscan);
        int renderCount = renderLast - renderFirst;

        // spans for the rendered range
        List<String> texts = new ArrayList<>();
        List<Integer> argbs = new ArrayList<>(), sizes = new ArrayList<>(), flags = new ArrayList<>();
        for (int l = renderFirst; l < renderLast; l++) {
            for (EditorModel.Span sp : m.lineSpans(l)) {
                texts.add(sp.text); argbs.add(sp.argb); sizes.add(fontSize); flags.add(sp.flags);
            }
            if (l < renderLast - 1) { texts.add("\n"); argbs.add(ctl.text); sizes.add(fontSize); flags.add(0); }
        }
        if (texts.isEmpty()) { texts.add(" "); argbs.add(ctl.text); sizes.add(fontSize); flags.add(0); }
        int n = texts.size();
        int[] a = new int[n], sz = new int[n], fl = new int[n];
        for (int i = 0; i < n; i++) { a[i] = argbs.get(i); sz[i] = sizes.get(i); fl[i] = flags.get(i); }
        byte[] spansBlob = Display.spans(texts.toArray(new String[0]), a, sz, fl);

        // gutter: visible line numbers (fixed, outside the scrolling region)
        List<El> gutter = new ArrayList<>();
        for (int l = first; l < last; l++) {
            gutter.add(El.label().x(6).y((l - first) * lh)
                    .width(gutterW - 12).height(lh)
                    .text(String.valueOf(l + 1)).textColor(ctl.gutterText));
        }

        // cursor/selection: absolute in full mode, window-relative in virtualized mode
        int curLineArg = full ? m.cursorLine() : m.cursorLine() - renderFirst;
        boolean curVisible = full || (curLineArg >= 0 && curLineArg < renderCount);
        List<int[]> sel = new ArrayList<>();
        for (int[] r : m.selectionRects()) {
            int line = full ? r[0] : r[0] - renderFirst;
            if (full || (line >= 0 && line < renderCount)) sel.add(new int[]{line, r[1], r[2]});
        }

        El re = El.richEdit().width(contentW)
                .padAll(0).bgColor(ctl.bg).fontFamily("mono")
                .spans(spansBlob)
                .cursorPos(Display.cursorPos(Math.max(0, curLineArg), m.cursorCol(), curVisible, fontSize))
                .selectionRects(Display.selectionRects(sel.toArray(new int[0][])))
                .ref(node -> ctl.editorNode = node)   // lesson 156: direct node capture (no struct nav)
                .focusable().pointerLocal(true);   // pointer payload relative to obj (scroll-aware), lesson 154
        if (onKey != null) re = re.onKey(onKey);
        if (metricsPull > 0) re = re.fontMetrics(metricsPull);
        // pointer interaction (lesson 153): tap=cursor, long-press+drag=selection
        if (ctl.onTap != null) re = re.onValue(EventMask.CLICKED, ctl.onTap);
        if (ctl.onLongPress != null) re = re.onValue(EventMask.LONG_PRESSED, ctl.onLongPress);
        if (ctl.onPressing != null) re = re.onValue(EventMask.PRESSING, ctl.onPressing);
        if (ctl.onReleased != null) re = re.onValue(EventMask.RELEASED, ctl.onReleased);
        final boolean canScroll = !ctl.selecting.get();   // selecting disables scroll

        El.PointHandler onScroll = (sx, sy) -> {
            ctl.scrollY = sy;
            ctl.commandedY = sy;   // resync commanded offset with native truth
            int sl = clampScroll(Math.round((float) sy / lh), lineCount, vc);
            if (sl != ctl.scrollLine.get()) ctl.scrollLine.set(sl);
        };

        El scrollRegion;
        if (full) {
            // Full-document RichEdit (static, full height) inside a natively-scrollable
            // viewport. The spangroup itself does not scroll a fixed-height box reliably,
            // so the viewport scrolls over the full-height content (proven LazyList pattern).
            // Content static during scroll -> no Java re-render -> no flicker (lesson 149).
            re = re.height(Math.max(lh, lineCount * lh));
            scrollRegion = El.column(0).width(contentW).height(viewportH)
                    .padAll(0).bgColor(ctl.bg)
                    .scrollable(canScroll).scrollMode(DIR_VER).scrollOnFocus(false)
                    .ref(node -> ctl.viewport = node)
                    .onValue(EventMask.SCROLL, onScroll)
                    .children(re)
                    .x(gutterW).y(0);
        } else {
            // viewport scrolls over topSpacer + visible RichEdit + bottomSpacer
            re = re.height(Math.max(lh, renderCount * lh));
            El topSpacer = El.box().width(contentW).height(renderFirst * lh).bgColor(ctl.bg).scrollable(false);
            El bottomSpacer = El.box().width(contentW).height(Math.max(0, (lineCount - renderLast) * lh)).bgColor(ctl.bg).scrollable(false);
            El content = El.column(0).width(contentW).height(Layout.contentSize())
                    .padAll(0).bgColor(ctl.bg).scrollable(false).children(topSpacer, re, bottomSpacer);
            scrollRegion = El.column(0).width(contentW).height(viewportH)
                    .padAll(0).bgColor(ctl.bg)
                    .scrollable(canScroll).scrollMode(DIR_VER).scrollOnFocus(false)
                    .ref(node -> ctl.viewport = node)
                    .onValue(EventMask.SCROLL, onScroll)
                    .children(content)
                    .x(gutterW).y(0);
        }

        return El.box().width(gutterW + contentW).height(viewportH).padAll(0).bgColor(ctl.bg)
                .children(
                        El.box().x(0).y(0).width(gutterW).height(viewportH)
                                .bgColor(ctl.gutterBg).padAll(0).children(gutter.toArray(new El[0])),
                        scrollRegion);
    }
}