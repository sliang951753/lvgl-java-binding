package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** M4d font descriptor byte-format tests (mirror of lvjb_fonts.c decoding). */
class FontRegistryTest {

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static String str(ByteBuffer b) {
        int n = b.getShort() & 0xFFFF;
        byte[] s = new byte[n];
        b.get(s);
        return new String(s, StandardCharsets.UTF_8);
    }

    @Test void fontSrcBlobBytes() {
        FontRegistry reg = new FontRegistry();
        reg.register("sans", "/fonts/DejaVuSans.ttf");
        assertTrue(reg.hasPendingChanges());
        byte[] wire = RuntimePump.wireBytes(reg.collectDiff());
        assertFalse(reg.hasPendingChanges());
        assertNull(reg.collectDiff());

        ByteBuffer b = le(wire);
        assertEquals(BatchWriter.MAGIC, b.getInt());
        assertEquals(1, b.getShort());              // schema v1 unchanged
        assertEquals(1, b.getShort());              // one op
        b.getInt(); b.getInt();                     // seq + reserved
        assertEquals(BatchWriter.OP_UPDATE, b.get());
        assertEquals(0, b.getInt());                // pseudo node id 0
        assertEquals(1, b.getShort());              // one prop
        assertEquals(PropId.FONT_SRC, b.getShort());
        assertEquals(BatchWriter.VT_BLOB, b.get());
        int len = b.getInt();
        assertEquals(4 + 2 + 4 + 2 + "/fonts/DejaVuSans.ttf".length(), len);
        assertEquals(1, b.get());                   // blob version
        assertEquals(0, b.get());                   // flags: register
        assertEquals(0, b.getShort());              // pad
        assertEquals("sans", str(b));
        assertEquals("/fonts/DejaVuSans.ttf", str(b));
        assertFalse(b.hasRemaining());
    }

    @Test void aliasBlobBytes() {
        FontRegistry reg = new FontRegistry();
        reg.register("sans", "/f.ttf").alias("ui", "sans");
        byte[] wire = RuntimePump.wireBytes(reg.collectDiff());
        ByteBuffer b = le(wire);
        b.position(BatchWriter.HEADER_SIZE);
        // op 1: FONT_SRC — skip it
        assertEquals(BatchWriter.OP_UPDATE, b.get());
        b.getInt();
        int n1 = b.getShort();
        for (int i = 0; i < n1; i++) {
            b.getShort();
            assertEquals(BatchWriter.VT_BLOB, b.get());
            int blen = b.getInt();
            b.position(b.position() + blen);
        }
        // op 2: FONT_ALIAS
        assertEquals(BatchWriter.OP_UPDATE, b.get());
        assertEquals(0, b.getInt());
        assertEquals(1, b.getShort());
        assertEquals(PropId.FONT_ALIAS, b.getShort());
        assertEquals(BatchWriter.VT_BLOB, b.get());
        b.getInt();
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        b.getShort();
        assertEquals("ui", str(b));
        assertEquals("sans", str(b));
    }

    @Test void fontBlobChainBytes() {
        byte[] f = FontRegistry.font("ui", 24, FontRegistry.STYLE_BOLD,
                FontRegistry.KERNING_NONE, "emoji", "sans");
        assertEquals(8 + (2 + 2) + (2 + 5) + (2 + 4), f.length);
        ByteBuffer b = le(f);
        assertEquals(1, b.get());                   // version
        assertEquals(FontRegistry.STYLE_BOLD, b.get());
        assertEquals(FontRegistry.KERNING_NONE, b.get());
        assertEquals(FontRegistry.RENDER_BITMAP, b.get());
        assertEquals(24, b.getShort());
        assertEquals(3, b.getShort());              // chain length
        assertEquals("ui", str(b));
        assertEquals("emoji", str(b));
        assertEquals("sans", str(b));
        assertFalse(b.hasRemaining());
    }

    @Test void removalBlobsCarryFlagAndEmptyPayload() {
        FontRegistry reg = new FontRegistry();
        reg.register("sans", "/f.ttf").alias("ui", "sans");
        reg.collectDiff();
        reg.unregister("sans");
        reg.removeAlias("ui");
        byte[] wire = RuntimePump.wireBytes(reg.collectDiff());
        ByteBuffer b = le(wire);
        b.position(BatchWriter.HEADER_SIZE);
        for (int op = 0; op < 2; op++) {
            assertEquals(BatchWriter.OP_UPDATE, b.get());
            assertEquals(0, b.getInt());
            assertEquals(1, b.getShort());
            b.getShort();                            // FONT_SRC or FONT_ALIAS
            assertEquals(BatchWriter.VT_BLOB, b.get());
            int blen = b.getInt();
            int end = b.position() + blen;
            assertEquals(1, b.get());                // version
            assertEquals(1, b.get());                // flags: remove
            b.getShort();
            str(b);                                  // name still present
            assertEquals(0, b.getShort());           // empty payload
            assertEquals(end, b.position());
        }
    }

    @Test void validation() {
        FontRegistry reg = new FontRegistry();
        assertThrows(IllegalArgumentException.class, () -> reg.register("", "/f"));
        assertThrows(IllegalArgumentException.class,
                () -> reg.register("a".repeat(32), "/f"));       // > 31 bytes
        assertThrows(IllegalArgumentException.class, () -> reg.register("a,b", "/f"));
        assertThrows(IllegalArgumentException.class, () -> reg.register("x", ""));
        assertThrows(IllegalArgumentException.class, () -> reg.alias("a", "a"));
        assertThrows(IllegalArgumentException.class, () -> reg.unregister("nope"));
        assertThrows(IllegalArgumentException.class, () -> FontRegistry.font("x", 0));
        assertThrows(IllegalArgumentException.class, () -> FontRegistry.font("x", 16, 4, 0));
        assertThrows(IllegalArgumentException.class,
                () -> FontRegistry.font("x", 16, 0, 0, "a", "b", "c", "d", "e", "f", "g", "h"));
    }

    @Test void replaceIsNetUpdateNotRemovePlusAdd() {
        FontRegistry reg = new FontRegistry();
        reg.register("sans", "/a.ttf");
        reg.collectDiff();
        reg.register("sans", "/b.ttf");              // replace
        byte[] wire = RuntimePump.wireBytes(reg.collectDiff());
        ByteBuffer b = le(wire);
        assertEquals(1, b.getShort(6));              // exactly one op
        b.position(BatchWriter.HEADER_SIZE + 1 + 4 + 2 + 2 + 1 + 4);
        assertEquals(1, b.get());                    // version
        assertEquals(0, b.get());                    // flags: register (not remove)
    }
}