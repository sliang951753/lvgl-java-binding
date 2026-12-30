package io.lvjb.ui;

import io.lvjb.runtime.Display;

import java.util.ArrayList;
import java.util.List;

/**
 * B5 (lesson 146): a virtualized, scrolling, line-numbered editor view (T2 composite).
 *
 * <p>Performance: only the VISIBLE window of lines is rendered into the RichEdit
 * (spangroup) — a 10k-line file costs the same as a 30-line file. Scrolling changes
 * {@code scrollLine} and re-renders the window; the cursor/selection are sent as
 * line indices RELATIVE to the window top (C draws them from font metrics). The
 * line-number gutter shows the visible line numbers, synchronized with the window.
 *
 * <p>The caller owns {@code scrollLine} (a State) and auto-scrolls to keep the cursor
 * visible (see {@link #clampScroll}). {@code lineHeight} comes from a FONT_METRICS pull.
 */
public final class RichEditView {
    private RichEditView() {}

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
     * Render the editor view: a gutter (width gutterW) + a virtualized RichEdit
     * (width contentW), both viewportH tall. Cursor/selection are window-relative.
     */
    public static El render(EditorModel m, int scrollLine, int lineHeight, int viewportH,
                            int fontSize, int gutterW, int contentW) {
        return render(m, scrollLine, lineHeight, viewportH, fontSize, gutterW, contentW, 0, null);
    }

    /** As {@link #render} but, when metricsPull &gt; 0, also emits a FONT_METRICS pull
     *  at that size on the RichEdit (so the caller can read advance/lineHeight). */
    public static El render(EditorModel m, int scrollLine, int lineHeight, int viewportH,
                            int fontSize, int gutterW, int contentW, int metricsPull) {
        return render(m, scrollLine, lineHeight, viewportH, fontSize, gutterW, contentW, metricsPull, null);
    }

    /** Full form: metricsPull (&gt;0 emits FONT_METRICS) + onKey (input handler; the
     *  RichEdit is always focusable so it can receive KEY events). */
    public static El render(EditorModel m, int scrollLine, int lineHeight, int viewportH,
                            int fontSize, int gutterW, int contentW, int metricsPull, El.IntHandler onKey) {
        int vc = visibleCount(viewportH, lineHeight);
        int first = clampScroll(scrollLine, m.lineCount(), vc);
        int last = Math.min(first + vc, m.lineCount());

        // visible-window spans (tokens per line + newline separators)
        List<String> texts = new ArrayList<>();
        List<Integer> argbs = new ArrayList<>(), sizes = new ArrayList<>(), flags = new ArrayList<>();
        for (int l = first; l < last; l++) {
            for (EditorModel.Span sp : m.lineSpans(l)) {
                texts.add(sp.text); argbs.add(sp.argb); sizes.add(fontSize); flags.add(sp.flags);
            }
            if (l < last - 1) { texts.add("\n"); argbs.add(0xFFCDD6F4); sizes.add(fontSize); flags.add(0); }
        }
        if (texts.isEmpty()) { texts.add(" "); argbs.add(0xFFCDD6F4); sizes.add(fontSize); flags.add(0); }
        int n = texts.size();
        int[] a = new int[n], sz = new int[n], fl = new int[n];
        for (int i = 0; i < n; i++) { a[i] = argbs.get(i); sz[i] = sizes.get(i); fl[i] = flags.get(i); }
        byte[] spansBlob = Display.spans(texts.toArray(new String[0]), a, sz, fl);

        // gutter: visible line numbers
        List<El> gutter = new ArrayList<>();
        for (int l = first; l < last; l++) {
            gutter.add(El.label().x(6).y((l - first) * lineHeight)
                    .width(gutterW - 12).height(lineHeight)
                    .text(String.valueOf(l + 1)).textColor(0xFF585B70));
        }

        // window-relative cursor
        int relCur = m.cursorLine() - first;
        boolean curVisible = relCur >= 0 && relCur < vc;
        // window-relative selection (clip to visible rows)
        List<int[]> relSel = new ArrayList<>();
        for (int[] r : m.selectionRects()) {
            int rel = r[0] - first;
            if (rel >= 0 && rel < vc) relSel.add(new int[]{rel, r[1], r[2]});
        }

        El re = El.richEdit().x(gutterW).y(0).width(contentW).height(viewportH)
                .padAll(0).bgColor(0xFF1E1E2E).fontFamily("mono")
                .spans(spansBlob)
                .cursorPos(Display.cursorPos(Math.max(0, relCur), m.cursorCol(), curVisible, fontSize))
                .selectionRects(Display.selectionRects(relSel.toArray(new int[0][])))
                .focusable();
        if (onKey != null) re = re.onKey(onKey);
        if (metricsPull > 0) re = re.fontMetrics(metricsPull);

        return El.box().width(gutterW + contentW).height(viewportH).padAll(0).bgColor(0xFF1E1E2E)
                .children(
                        El.box().x(0).y(0).width(gutterW).height(viewportH)
                                .bgColor(0xFF181825).padAll(0).children(gutter.toArray(new El[0])),
                        re);
    }
}