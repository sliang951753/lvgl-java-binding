package io.lvjb.ui;

import io.lvjb.demo.editor.EditorModel;
import io.lvjb.demo.editor.RichEditController;
import io.lvjb.demo.editor.RichEditView;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontMetrics;
import io.lvjb.runtime.PropId;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/** B5 (lesson 146): virtualization window math + FONT_METRICS record decoding. */
class RichEditViewTest {
    @Test void visibleCount() {
        assertEquals(10, RichEditView.visibleCount(240, 24));
        assertEquals(1, RichEditView.visibleCount(10, 24));   // at least one line
        assertEquals(1, RichEditView.visibleCount(240, 0));    // guard zero lineHeight
    }

    @Test void clampScroll() {
        assertEquals(0, RichEditView.clampScroll(-5, 100, 10));
        assertEquals(90, RichEditView.clampScroll(200, 100, 10));   // max = lineCount - vc
        assertEquals(50, RichEditView.clampScroll(50, 100, 10));
        assertEquals(0, RichEditView.clampScroll(5, 5, 10));        // doc smaller than window
    }

    @Test void scrollToCursor() {
        // cursor above window -> scroll up to cursor
        assertEquals(2, RichEditView.scrollToCursor(5, 2, 100, 10));
        // cursor below window -> scroll down so cursor is last visible row
        assertEquals(11, RichEditView.scrollToCursor(5, 20, 100, 10));
        // cursor inside window -> unchanged
        assertEquals(5, RichEditView.scrollToCursor(5, 8, 100, 10));
        // clamped at bottom
        assertEquals(90, RichEditView.scrollToCursor(85, 99, 100, 10));
    }

    @Test void fontMetricsFromRecords() {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_FONT_METRICS).putShort((short) 18)
         .putInt(7).putInt(0).putInt(11).putInt(24).putLong(1L);
        EventRecord[] rs = EventRecord.decode(b, 1);
        FontMetrics fm = FontMetrics.fromRecords(rs, 7);
        assertNotNull(fm);
        assertEquals(11, fm.advance);
        assertEquals(24, fm.lineHeight);
        assertEquals(18, fm.fontSize);
        assertNull(FontMetrics.fromRecords(rs, 999));   // wrong node
        assertNull(FontMetrics.fromRecords(null, 7));
    }

    @Test void fontMetricsWireAppended() {
        assertEquals(180, PropId.FONT_METRICS);
        assertEquals(11, EventRecord.TYPE_FONT_METRICS);
    }

    /** lesson 150: normal files render in full; huge files lazy-virtualize (bounded spans). */
    @Test void hybridFullVsLazyVirtualization() {
        // small file (<= FULL_RENDER_MAX) -> full render: scroll region IS the RichEdit
        EditorModel small = EditorModel.of(lines(100));
        RichEditController c1 = new RichEditController(); c1.lineHeight = 24;
        El smallTree = RichEditView.render(c1, small, 18, 240, 56, 400, 0, null);
        El smallRe = smallTree.children.get(1).children.get(0);   // full: viewport > RichEdit
        int smallCount = spanCount((byte[]) smallRe.props.get(PropId.SPANS));
        assertTrue(smallCount >= 100, "full render must include all lines, got " + smallCount);
        // lesson 154: pointer payload must be widget-local (scroll-aware) or tap lands wrong
        assertEquals(1, smallRe.props.get(PropId.POINTER_LOCAL), "RichEdit needs pointerLocal(true)");

        // huge file (> FULL_RENDER_MAX) -> viewport > content > [topSpacer, re, bottomSpacer]
        EditorModel huge = EditorModel.of(lines(2000));
        RichEditController c2 = new RichEditController(); c2.lineHeight = 24;
        El hugeTree = RichEditView.render(c2, huge, 18, 240, 56, 400, 0, null);
        El viewport = hugeTree.children.get(1);
        El content = viewport.children.get(0);
        assertEquals(3, content.children.size(), "virtualized content = topSpacer + re + bottomSpacer");
        El hugeRe = content.children.get(1);
        int hugeCount = spanCount((byte[]) hugeRe.props.get(PropId.SPANS));
        assertTrue(hugeCount < 200, "virtualized render must be bounded, got " + hugeCount);
        assertTrue(hugeCount < smallCount, "huge file renders far fewer spans than the small full doc");
        assertEquals(1, hugeRe.props.get(PropId.POINTER_LOCAL), "virtualized RichEdit needs pointerLocal(true)");
    }

    /** lesson 154: scrolled virtualized window — relative pointer maps via renderFirst. */
    @Test void pointerToPositionVirtualizedScrolled() {
        EditorModel m = EditorModel.of(lines(2000));
        RichEditController c = new RichEditController(); c.lineHeight = 24; c.advance = 11;
        c.scrollLineState().set(100);                // scrolled deep; overscan=max(vc,8)=10 -> renderFirst=90
        int[] p = RichEditView.pointerToPosition(c, m, 240, 0, 240);  // 10 lines into the rendered window
        assertEquals(100, p[0]);                     // renderFirst(90) + 240/24(10)
    }

    private static String lines(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) { sb.append('x'); if (i < n - 1) sb.append('\n'); }
        return sb.toString();
    }

    private static int spanCount(byte[] blob) {
        return (blob[2] & 0xFF) | ((blob[3] & 0xFF) << 8);   // ver,pad,count u16 LE
    }

    /** lesson 153: pointer (x,y) relative to RichEdit -> document {line,col}. */
    @Test void pointerToPositionFullMode() {
        EditorModel m = EditorModel.of("0123456789\n0123456789\n0123456789\n0123456789");
        RichEditController c = new RichEditController(); c.lineHeight = 24; c.advance = 11;
        int[] p = RichEditView.pointerToPosition(c, m, 240, 55, 72);   // col 5, line 3
        assertEquals(3, p[0]);
        assertEquals(5, p[1]);
        int[] q = RichEditView.pointerToPosition(c, m, 240, 999, 999); // clamped to last line
        assertEquals(3, q[0]);
        assertEquals(10, q[1]);
    }

    /** lesson 163 + Plan Item 4: native C current-line highlight prop + brighter active line number. */
    @Test void currentLineBandAndActiveGutter() {
        EditorModel m = EditorModel.of("aaa\nbbb\nccc");
        RichEditController c = new RichEditController(); c.lineHeight = 24; c.advance = 11;
        m.setCursor(1, 0, false);                       // cursor on line 1
        El tree = RichEditView.render(c, m, 18, 240, 56, 400, 0, null);
        El re = tree.children.get(1).children.get(0);
        int expectedBg = ((c.currentLineOpa & 0xFF) << 24) | (c.currentLineBg & 0x00FFFFFF);
        assertEquals(expectedBg, ((Number) re.props.get(PropId.CURRENT_LINE_BG)).intValue());
        assertEquals(CursorShape.TEXT, ((Number) re.props.get(PropId.CURSOR_SHAPE)).intValue());
        El gutter = tree.children.get(0);
        assertEquals(c.gutterActive, ((Color) gutter.children.get(1).props.get(PropId.TEXT_COLOR)).argb);
        assertEquals(c.gutterText, ((Color) gutter.children.get(0).props.get(PropId.TEXT_COLOR)).argb);
    }

    /** lesson 169 + Plan Item 4: gutter labels align pixel-for-pixel with scrollY while C draws current-line band. */
    @Test void currentLineBandTracksSubLineScrollOffset() {
        EditorModel m = EditorModel.of(lines(40));
        RichEditController c = new RichEditController(); c.lineHeight = 24; c.advance = 11;
        m.setCursor(5, 0, false);                       // line 5 -> y = 120px
        c.scrollToLine(2);                              // 48px
        El tree = RichEditView.render(c, m, 18, 240, 56, 400, 0, null);
        El gutter = tree.children.get(0);
        // First visible gutter label is line 3 (index 2) at y = 2*24 - 48 = 0
        assertEquals("3", gutter.children.get(0).props.get(PropId.TEXT));
        assertEquals(0, ((Number) gutter.children.get(0).props.get(PropId.Y)).intValue());
    }

    /** lesson 163: minimap appended only when enabled; reserves width and holds blocks. */
    @Test void minimapStructureAndToggle() {
        EditorModel m = EditorModel.of(lines(100));
        RichEditController c = new RichEditController(); c.lineHeight = 24;
        El off = RichEditView.render(c, m, 18, 240, 56, 400, 0, null);
        int nOff = off.children.size();
        c.showMinimap = true; c.minimapWidth = 64;
        El on = RichEditView.render(c, m, 18, 240, 56, 400, 0, null);
        assertEquals(nOff + 1, on.children.size());
        El mm = on.children.get(on.children.size() - 1);
        assertEquals(64, ((Number) mm.props.get(PropId.WIDTH)).intValue());
        assertTrue(mm.children.size() > 1);             // sampled line blocks + viewport slider
    }
}