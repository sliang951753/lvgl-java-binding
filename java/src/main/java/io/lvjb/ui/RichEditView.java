package io.lvjb.ui;

import io.lvjb.runtime.Display;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.Layout;

import java.util.ArrayList;
import java.util.List;

/**
 * B5 (lesson 146) + scroll fix (lesson 147): a virtualized, scrolling, line-numbered
 * editor view (T2 composite), mirroring the proven {@link LazyList} pattern.
 *
 * <p>Performance: only the VISIBLE window of lines is rendered into the RichEdit
 * (spangroup). The viewport scrolls NATIVELY (wheel / drag / scrollbar / inertia) over
 * a {@code topSpacer + RichEdit + bottomSpacer} content whose total height is the full
 * document; SCROLL feedback derives the visible window (re-render only when a line
 * boundary is crossed). Cursor/selection are window-RELATIVE line indices (C draws them
 * from font metrics). The gutter shows visible line numbers. {@link RichEditController}
 * owns the scroll state + programmatic {@code SCROLL_TO} (buttons / cursor auto-scroll).
 */
public final class RichEditView {
    private RichEditView() {}

    /** LV_DIR_VER = TOP(1&lt;&lt;2) | BOTTOM(1&lt;&lt;3): vertical scroll only. */
    private static final int DIR_VER = (1 << 2) | (1 << 3);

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

    /**
     * Render the editor view: a gutter (gutterW) + a natively-scrolling virtualized
     * viewport (contentW), both viewportH tall. {@code ctl.lineHeight} must be set
     * (from FONT_METRICS). metricsPull &gt; 0 emits a FONT_METRICS pull on the RichEdit.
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
        // Overscan: render extra lines above/below the snapped window so the partial
        // lines at the viewport's top/bottom edges (continuous native scroll between line
        // boundaries) are covered — eliminates edge flicker (lesson 148).
        final int overscan = 2;
        int renderFirst = Math.max(0, first - overscan);
        int renderLast = Math.min(lineCount, last + overscan);
        int renderCount = renderLast - renderFirst;

        // rendered-window spans (tokens per line + newline separators)
        List<String> texts = new ArrayList<>();
        List<Integer> argbs = new ArrayList<>(), sizes = new ArrayList<>(), flags = new ArrayList<>();
        for (int l = renderFirst; l < renderLast; l++) {
            for (EditorModel.Span sp : m.lineSpans(l)) {
                texts.add(sp.text); argbs.add(sp.argb); sizes.add(fontSize); flags.add(sp.flags);
            }
            if (l < renderLast - 1) { texts.add("\n"); argbs.add(0xFFCDD6F4); sizes.add(fontSize); flags.add(0); }
        }
        if (texts.isEmpty()) { texts.add(" "); argbs.add(0xFFCDD6F4); sizes.add(fontSize); flags.add(0); }
        int n = texts.size();
        int[] a = new int[n], sz = new int[n], fl = new int[n];
        for (int i = 0; i < n; i++) { a[i] = argbs.get(i); sz[i] = sizes.get(i); fl[i] = flags.get(i); }
        byte[] spansBlob = Display.spans(texts.toArray(new String[0]), a, sz, fl);

        // gutter: visible line numbers (fixed, outside the scrolling viewport)
        List<El> gutter = new ArrayList<>();
        for (int l = first; l < last; l++) {
            gutter.add(El.label().x(6).y((l - first) * lh)
                    .width(gutterW - 12).height(lh)
                    .text(String.valueOf(l + 1)).textColor(0xFF585B70));
        }

        // window-relative cursor + selection (relative to the rendered window start)
        int relCur = m.cursorLine() - renderFirst;
        boolean curVisible = relCur >= 0 && relCur < renderCount;
        List<int[]> relSel = new ArrayList<>();
        for (int[] r : m.selectionRects()) {
            int rel = r[0] - renderFirst;
            if (rel >= 0 && rel < renderCount) relSel.add(new int[]{rel, r[1], r[2]});
        }

        El re = El.richEdit().width(contentW).height(Math.max(lh, renderCount * lh))
                .padAll(0).bgColor(0xFF1E1E2E).fontFamily("mono")
                .spans(spansBlob)
                .cursorPos(Display.cursorPos(Math.max(0, relCur), m.cursorCol(), curVisible, fontSize))
                .selectionRects(Display.selectionRects(relSel.toArray(new int[0][])))
                .focusable();
        if (onKey != null) re = re.onKey(onKey);
        if (metricsPull > 0) re = re.fontMetrics(metricsPull);

        // content = topSpacer + rendered RichEdit + bottomSpacer (full document height)
        El topSpacer = El.box().width(contentW).height(renderFirst * lh).scrollable(false);
        El bottomSpacer = El.box().width(contentW).height(Math.max(0, (lineCount - renderLast) * lh)).scrollable(false);
        El content = El.column(0).width(contentW).height(Layout.contentSize())
                .padAll(0).scrollable(false)
                .children(topSpacer, re, bottomSpacer);

        El viewport = El.column(0).width(contentW).height(viewportH)
                .padAll(0).bgColor(0xFF1E1E2E)
                .scrollable(true).scrollMode(DIR_VER).scrollOnFocus(false)
                .ref(node -> ctl.viewport = node)
                .onValue(EventMask.SCROLL, (sx, sy) -> {
                    ctl.scrollY = sy;
                    ctl.commandedY = sy;   // resync commanded offset with native truth
                    int sl = clampScroll(Math.round((float) sy / lh), lineCount, vc);
                    if (sl != ctl.scrollLine.get()) ctl.scrollLine.set(sl);  // only on line boundary
                })
                .children(content);

        return El.box().width(gutterW + contentW).height(viewportH).padAll(0).bgColor(0xFF1E1E2E)
                .children(
                        El.box().x(0).y(0).width(gutterW).height(viewportH)
                                .bgColor(0xFF181825).padAll(0).children(gutter.toArray(new El[0])),
                        viewport.x(gutterW).y(0));
    }
}