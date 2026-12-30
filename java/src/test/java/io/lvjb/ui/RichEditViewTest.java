package io.lvjb.ui;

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
}