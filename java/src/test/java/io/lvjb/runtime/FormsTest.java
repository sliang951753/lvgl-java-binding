package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/** W1 form descriptor byte-format tests (mirror of lvjb_forms.c). */
class FormsTest {

    @Test void digitFormatBytes() {
        byte[] d = Forms.digitFormat(5, 2);
        assertEquals(2, d.length);
        assertEquals(5, d[0]);
        assertEquals(2, d[1]);
        assertThrows(IllegalArgumentException.class, () -> Forms.digitFormat(0, 0));
        assertThrows(IllegalArgumentException.class, () -> Forms.digitFormat(3, -1));
    }

    @Test void btnCtrlBytes() {
        byte[] c = Forms.btnCtrl(0x0001, 0x0080 | 0x0100, 0x0040);
        assertEquals(4 + 12, c.length);
        ByteBuffer b = ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.get());            // version
        assertEquals(0, b.get());            // pad
        assertEquals(3, b.getShort());       // count
        assertEquals(0x0001, b.getInt());
        assertEquals(0x0180, b.getInt());
        assertEquals(0x0040, b.getInt());
        assertFalse(b.hasRemaining());
        assertThrows(IllegalArgumentException.class, () -> Forms.btnCtrl());
    }

    @Test void btnMapJoinAndRowBreaks() {
        assertEquals("A\nB\n\nC", Forms.btnMap("A", "B", "", "C"));
        assertThrows(IllegalArgumentException.class, () -> Forms.btnMap("a\nb"));
        assertThrows(IllegalArgumentException.class, () -> Forms.btnMap());
    }

    @Test void optionsJoin() {
        assertEquals("red\ngreen\nblue", Forms.options("red", "green", "blue"));
        assertThrows(IllegalArgumentException.class, () -> Forms.options("a", ""));
        assertThrows(IllegalArgumentException.class, () -> Forms.options("a\nb"));
    }

    @Test void newWidgetWireIdsAppendOnly() {
        assertEquals(11, WidgetType.DROPDOWN.wire);
        assertEquals(12, WidgetType.TEXTAREA.wire);
        assertEquals(13, WidgetType.KEYBOARD.wire);
        assertEquals(14, WidgetType.ROLLER.wire);
        assertEquals(15, WidgetType.SPINBOX.wire);
        assertEquals(16, WidgetType.BUTTONMATRIX.wire);
        assertEquals(WidgetType.BUTTONMATRIX, WidgetType.fromWire(16));
    }

    @Test void readyCancelEventBits() {
        assertEquals(1 << 10, EventMask.READY);
        assertEquals(1 << 11, EventMask.CANCEL);
        assertEquals(io.lvjb.generated.LvEventCode.READY, EventMask.toLvEventCode(EventMask.READY));
        assertEquals(io.lvjb.generated.LvEventCode.CANCEL, EventMask.toLvEventCode(EventMask.CANCEL));
    }
}