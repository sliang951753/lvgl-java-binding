package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** W3 descriptor byte-level tests (mirror lvjb_display.c decoding). */
class DisplayTest {

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test void seriesBytes() {
        byte[] s = Display.series(0, 0xFFFF0000, new int[]{10, 40, 25});
        assertEquals(10 + 12, s.length);
        ByteBuffer b = le(s);
        assertEquals(1, b.get());              // version
        assertEquals(0, b.get());              // axis PRIMARY_Y
        assertEquals(3, b.getShort());         // count
        assertEquals(0, b.getShort());         // pad
        assertEquals(0xFFFF0000, b.getInt());  // argb
        assertEquals(10, b.getInt());
        assertEquals(40, b.getInt());
        assertEquals(25, b.getInt());
        assertFalse(b.hasRemaining());
    }

    @Test void seriesRejectsBadInput() {
        assertThrows(IllegalArgumentException.class,
                () -> Display.series(0, 0, new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> Display.series(0, 0, new int[513]));
        assertThrows(IllegalArgumentException.class,
                () -> Display.series(0, 0, null));
    }

    @Test void chartAxisBytes() {
        byte[] a = Display.chartAxis(1, -20, 100);
        assertEquals(12, a.length);
        ByteBuffer b = le(a);
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        assertEquals(0, b.getShort());
        assertEquals(-20, b.getInt());
        assertEquals(100, b.getInt());
    }

    @Test void divLinesBytes() {
        byte[] d = Display.divLines(4, 6);
        assertEquals(4, d.length);
        ByteBuffer b = le(d);
        assertEquals(4, b.getShort());
        assertEquals(6, b.getShort());
    }

    @Test void colWidthBytes() {
        byte[] w = Display.colWidth(1, 90);
        assertEquals(8, w.length);
        ByteBuffer b = le(w);
        assertEquals(1, b.getShort());
        assertEquals(0, b.getShort());
        assertEquals(90, b.getInt());
    }

    @Test void cellBytes() {
        byte[] c = Display.cell(0, 1, 0, "Hello");
        assertEquals(8 + 5, c.length);
        ByteBuffer b = le(c);
        assertEquals(0, b.getShort());         // row
        assertEquals(1, b.getShort());         // col
        assertEquals(0, b.get());              // ctrl
        assertEquals(0, b.get());              // pad
        assertEquals(5, b.getShort());         // len
        byte[] txt = new byte[5];
        b.get(txt);
        assertEquals("Hello", new String(txt, StandardCharsets.UTF_8));
        assertFalse(b.hasRemaining());
    }

    @Test void cellUtf8LengthIsBytesNotChars() {
        byte[] c = Display.cell(2, 0, 1, "héllo");   // é = 2 bytes
        ByteBuffer b = le(c);
        assertEquals(2, b.getShort());
        assertEquals(0, b.getShort());
        assertEquals(1, b.get());
        b.get();
        assertEquals(6, b.getShort());         // 6 UTF-8 bytes, 5 chars
    }

    @Test void spansBytes() {
        byte[] s = Display.spans(new String[]{"Hello", "World"},
                new int[]{0xFFFF0000, 0xFF0000FF}, new int[]{16, 18}, new int[]{0, 1});
        assertEquals(4 + 15 + 15, s.length);   /* header + 2*(argb4+size2+flags2+len2+text5) */
        ByteBuffer b = le(s);
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        assertEquals(2, b.getShort());
        assertEquals(0xFFFF0000, b.getInt());
        assertEquals(16, b.getShort());
        assertEquals(0, b.getShort());
        assertEquals(5, b.getShort());
        byte[] t1 = new byte[5]; b.get(t1);
        assertEquals("Hello", new String(t1, StandardCharsets.UTF_8));
        assertEquals(0xFF0000FF, b.getInt());
        assertEquals(18, b.getShort());
        assertEquals(1, b.getShort());          /* bold flag */
        assertEquals(5, b.getShort());
        byte[] t2 = new byte[5]; b.get(t2);
        assertEquals("World", new String(t2, StandardCharsets.UTF_8));
        assertFalse(b.hasRemaining());
    }

    @Test void spansRejectMismatchedArrays() {
        assertThrows(IllegalArgumentException.class,
                () -> Display.spans(new String[]{"a"}, new int[]{1}, new int[]{16}, new int[]{0, 1}));
        assertThrows(IllegalArgumentException.class,
                () -> Display.spans(new String[0], new int[0], new int[0], new int[0]));
    }

    @Test void wireTypeAndPropIdsAppended() {
        assertEquals(27, WidgetType.CHART.wire);
        assertEquals(33, WidgetType.SPINNER.wire);
        assertEquals(WidgetType.TABLE, WidgetType.fromWire(28));
        assertEquals(70, PropId.CHART_TYPE);
        assertEquals(93, PropId.SPIN_ARC);
    }

    @Test void chartAreaFillPropAppended() {
        /* append-only wire contract: 152 follows CHART_PRESSED (151) */
        assertEquals(150, PropId.CHART_GET_POINTS);
        assertEquals(151, PropId.CHART_PRESSED);
        assertEquals(152, PropId.CHART_AREA_FILL);
    }

    @Test void richEditWireRefactoredInPlace() {
        /* lesson 142: RichEdit reuses the existing SPAN widget (30) + SPANS prop (85),
         * refactored in place (the old color-only span was unused). FONT_FAMILY=175 is new. */
        assertEquals(30, WidgetType.SPAN.wire);
        assertEquals(WidgetType.SPAN, WidgetType.fromWire(30));
        assertEquals(85, PropId.SPANS);
        assertEquals(175, PropId.FONT_FAMILY);
    }

    @Test void spanAtBytes() {
        byte[] s = Display.spanAt(2, 0xFFFAB387, 20, 1, "Hi");
        assertEquals(12 + 2, s.length);   /* index2+argb4+size2+flags2+len2+text2 */
        ByteBuffer b = le(s);
        assertEquals(2, b.getShort());
        assertEquals(0xFFFAB387, b.getInt());
        assertEquals(20, b.getShort());
        assertEquals(1, b.getShort());          /* bold flag */
        assertEquals(2, b.getShort());
        byte[] t = new byte[2]; b.get(t);
        assertEquals("Hi", new String(t, StandardCharsets.UTF_8));
        assertFalse(b.hasRemaining());
    }

    @Test void spanAtRejectBadIndex() {
        assertThrows(IllegalArgumentException.class, () -> Display.spanAt(-1, 0xFFFFFFFF, 16, 0, "x"));
        assertThrows(IllegalArgumentException.class, () -> Display.spanAt(70000, 0xFFFFFFFF, 16, 0, "x"));
    }

    @Test void incrementalSpanWireAppended() {
        /* append-only: 176/177 follow FONT_FAMILY=175 */
        assertEquals(176, PropId.SPAN_SET_AT);
        assertEquals(177, PropId.SPAN_DELETE_AT);
    }
}