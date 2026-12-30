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
                                 new int[]{0xFFFF0000, 0xFF0000FF});
        assertEquals(4 + 11 + 11, s.length);
        ByteBuffer b = le(s);
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        assertEquals(2, b.getShort());
        assertEquals(0xFFFF0000, b.getInt());
        assertEquals(5, b.getShort());
        byte[] t1 = new byte[5]; b.get(t1);
        assertEquals("Hello", new String(t1, StandardCharsets.UTF_8));
        assertEquals(0xFF0000FF, b.getInt());
        assertEquals(5, b.getShort());
        byte[] t2 = new byte[5]; b.get(t2);
        assertEquals("World", new String(t2, StandardCharsets.UTF_8));
        assertFalse(b.hasRemaining());
    }

    @Test void spansRejectMismatchedArrays() {
        assertThrows(IllegalArgumentException.class,
                () -> Display.spans(new String[]{"a"}, new int[]{1, 2}));
        assertThrows(IllegalArgumentException.class,
                () -> Display.spans(new String[0], new int[0]));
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

    @Test void spansV2Bytes() {
        byte[] s = Display.spansV2(new String[]{"Hi", "Yo"},
                new int[]{0xFFFF0000, 0xFF00FF00}, new int[]{16, 18}, new int[]{0, 1});
        assertEquals(4 + 12 + 12, s.length);   /* header + 2*(argb4+size2+flags2+len2+text2) */
        ByteBuffer b = le(s);
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        assertEquals(2, b.getShort());
        assertEquals(0xFFFF0000, b.getInt());
        assertEquals(16, b.getShort());
        assertEquals(0, b.getShort());
        assertEquals(2, b.getShort());
        byte[] t1 = new byte[2]; b.get(t1);
        assertEquals("Hi", new String(t1, StandardCharsets.UTF_8));
        assertEquals(0xFF00FF00, b.getInt());
        assertEquals(18, b.getShort());
        assertEquals(1, b.getShort());          /* bold flag */
        assertEquals(2, b.getShort());
        byte[] t2 = new byte[2]; b.get(t2);
        assertEquals("Yo", new String(t2, StandardCharsets.UTF_8));
        assertFalse(b.hasRemaining());
    }

    @Test void spansV2RejectMismatchedArrays() {
        assertThrows(IllegalArgumentException.class,
                () -> Display.spansV2(new String[]{"a"}, new int[]{1}, new int[]{16}, new int[]{0, 1}));
        assertThrows(IllegalArgumentException.class,
                () -> Display.spansV2(new String[0], new int[0], new int[0], new int[0]));
    }

    @Test void richEditWireAppended() {
        /* append-only: RICHEDIT=41 follows CANVAS=40; props 170/175 follow 169 */
        assertEquals(40, WidgetType.CANVAS.wire);
        assertEquals(41, WidgetType.RICHEDIT.wire);
        assertEquals(WidgetType.RICHEDIT, WidgetType.fromWire(41));
        assertEquals(170, PropId.SPANS_V2);
        assertEquals(175, PropId.FONT_FAMILY);
    }
}