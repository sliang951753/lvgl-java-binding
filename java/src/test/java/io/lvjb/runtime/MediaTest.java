package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/** W0 media descriptor byte-format tests (mirror of lvjb_media.c). */
class MediaTest {

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test void pivotBytes() {
        byte[] p = Media.pivot(40, 30);
        assertEquals(8, p.length);
        ByteBuffer b = le(p);
        assertEquals(40, b.getInt());
        assertEquals(30, b.getInt());
    }

    @Test void linePointsBytes() {
        byte[] l = Media.linePoints(new float[]{0, 100, 50}, new float[]{0, 80, 120});
        assertEquals(4 + 24, l.length);
        ByteBuffer b = le(l);
        assertEquals(1, b.get());            // version
        assertEquals(0, b.get());            // pad
        assertEquals(3, b.getShort());       // count
        assertEquals(0f, b.getFloat());
        assertEquals(0f, b.getFloat());
        assertEquals(100f, b.getFloat());
        assertEquals(80f, b.getFloat());
        assertEquals(50f, b.getFloat());
        assertEquals(120f, b.getFloat());
        assertFalse(b.hasRemaining());
    }

    @Test void imagePathPrefix() {
        assertEquals("A:/data/x.png", Media.imagePath("/data/x.png"));
        assertEquals("A:C:\\data\\x.png", Media.imagePath("C:\\data\\x.png"));
        assertEquals("A:D:/data/x.png", Media.imagePath("D:/data/x.png"));
        assertThrows(IllegalArgumentException.class, () -> Media.imagePath("rel/x.png"));
        assertThrows(IllegalArgumentException.class, () -> Media.imagePath("C:rel.png"));
        assertThrows(IllegalArgumentException.class, () -> Media.imagePath(null));
    }

    @Test void validation() {
        assertThrows(IllegalArgumentException.class,
                () -> Media.linePoints(new float[0], new float[0]));
        assertThrows(IllegalArgumentException.class,
                () -> Media.linePoints(new float[]{1}, new float[]{1, 2}));
        assertThrows(IllegalArgumentException.class,
                () -> Media.linePoints(null, new float[]{1}));
    }
}