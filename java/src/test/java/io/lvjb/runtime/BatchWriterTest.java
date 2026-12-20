package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Byte-for-byte wire format tests against docs/design.md §7.2 / lvjb_batch.h. */
class BatchWriterTest {

    private static ByteBuffer le(byte[] raw) {
        return ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void headerLayout() {
        BatchWriter w = new BatchWriter(256);
        w.delete(42);
        ByteBuffer b = w.finish(7);
        assertEquals(0, b.position());
        assertEquals(BatchWriter.HEADER_SIZE + 5, b.remaining());
        assertEquals(0x31424A4C, b.getInt(0));
        assertEquals(1, b.getShort(4));
        assertEquals(1, b.getShort(6));
        assertEquals(7, b.getInt(8));
        assertEquals(0, b.getInt(12));
    }

    @Test
    void createOpBytes() {
        BatchWriter w = new BatchWriter(256);
        w.create(5, 0, WidgetType.BUTTON, EventMask.CLICKED | EventMask.PRESSED);
        ByteBuffer b = w.finish(1);
        assertEquals(15, b.remaining() - BatchWriter.HEADER_SIZE);
        assertEquals(1, b.get(16));            // op
        assertEquals(5, b.getInt(17));         // id
        assertEquals(0, b.getInt(21));         // parent = screen
        assertEquals(2, b.getShort(25));       // BUTTON wire
        assertEquals(3, b.getInt(27));         // mask bits 0|1
    }

    @Test
    void updateMixedTypes() {
        BatchWriter w = new BatchWriter(1024);
        Map<Integer, Object> props = new LinkedHashMap<>();
        props.put(PropId.X, 10);                          // I32
        props.put(PropId.VALUE_F, 1.5f);                  // F32
        props.put(PropId.TEXT, "héllo");                  // STR utf8
        props.put(PropId.BG_COLOR, Color.of(0xFF112233)); // U32 (typed Color)
        props.put(PropId.DISPLAY_LIST, new byte[]{9, 8}); // BLOB
        w.update(3, props);
        ByteBuffer b = w.finish(1);
        b.position(16);
        assertEquals(2, b.get());
        assertEquals(3, b.getInt());
        assertEquals(5, b.getShort());
        // X: I32
        assertEquals(PropId.X, b.getShort()); assertEquals(1, b.get()); assertEquals(10, b.getInt());
        // VALUE_F: F32
        assertEquals(PropId.VALUE_F, b.getShort()); assertEquals(3, b.get()); assertEquals(1.5f, b.getFloat());
        // TEXT: STR (utf8 'héllo' = 6 bytes)
        assertEquals(PropId.TEXT, b.getShort()); assertEquals(4, b.get());
        assertEquals(6, b.getShort());
        byte[] s = new byte[6]; b.get(s);
        assertEquals("héllo", new String(s, java.nio.charset.StandardCharsets.UTF_8));
        // BG_COLOR: U32
        assertEquals(PropId.BG_COLOR, b.getShort()); assertEquals(2, b.get()); assertEquals(0xFF112233, b.getInt());
        // DISPLAY_LIST: BLOB
        assertEquals(PropId.DISPLAY_LIST, b.getShort()); assertEquals(5, b.get());
        assertEquals(2, b.getInt()); assertEquals(9, b.get()); assertEquals(8, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void reparentAndReorderBytes() {
        BatchWriter w = new BatchWriter(256);
        w.reparent(7, 2, 3);
        w.reorder(8, 1);
        ByteBuffer b = w.finish(1);
        b.position(16);
        assertEquals(4, b.get()); assertEquals(7, b.getInt()); assertEquals(2, b.getInt()); assertEquals(3, b.getShort());
        assertEquals(5, b.get()); assertEquals(8, b.getInt()); assertEquals(1, b.getShort());
        assertEquals(2, w.opCount());
    }

    @Test
    void emptyUpdateRejected() {
        BatchWriter w = new BatchWriter(64);
        assertThrows(IllegalArgumentException.class, () -> w.update(1, new LinkedHashMap<>()));
    }

    @Test
    void unsupportedValueTypeRejected() {
        BatchWriter w = new BatchWriter(64);
        Map<Integer, Object> p = new LinkedHashMap<>();
        p.put(PropId.X, 1.0d); // Double not allowed
        assertThrows(IllegalArgumentException.class, () -> w.update(1, p));
    }
}