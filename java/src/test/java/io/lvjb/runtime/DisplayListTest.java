package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import io.lvjb.generated.LvVectorStrokeCap;
import io.lvjb.generated.LvVectorStrokeJoin;

import static org.junit.jupiter.api.Assertions.*;

/** Display list encoding + immutability + color value semantics. */
class DisplayListTest {

    private static DisplayList sample() {
        return DisplayList.builder()
                .beginPath(0)
                .moveTo(0, 0).lineTo(100, 50).close()
                .fill(Color.rgb(0xFF, 0x33, 0x55))
                .stroke(2.5f, Color.rgb(0, 0, 0), LvVectorStrokeCap.ROUND, LvVectorStrokeJoin.ROUND)
                .build();
    }

    @Test
    void headerAndCommandStream() {
        byte[] raw = sample().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.getShort());   // version
        assertEquals(6, b.getShort());   // begin,move,line,close,fill,stroke
        assertEquals(1, b.get()); assertEquals(0, b.get());          // PATH_BEGIN q=0
        assertEquals(2, b.get()); assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(3, b.get()); assertEquals(100f, b.getFloat()); assertEquals(50f, b.getFloat());
        assertEquals(6, b.get());                                       // CLOSE
        assertEquals(7, b.get()); assertEquals(0xFFFF3355, b.getInt()); // FILL
        assertEquals(8, b.get()); assertEquals(2.5f, b.getFloat());     // STROKE
        assertEquals(0xFF000000, b.getInt());
        assertEquals(LvVectorStrokeCap.ROUND, b.get());
        assertEquals(LvVectorStrokeJoin.ROUND, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void contentHashEquality() {
        DisplayList a = sample();
        DisplayList b = sample();
        assertEquals(a, b);
        assertEquals(a.contentHash(), b.contentHash());
        DisplayList c = DisplayList.builder().beginPath(0).moveTo(1, 1).close().build();
        assertNotEquals(a, c);
    }

    @Test
    void bytesAreDefensivelyCopied() {
        DisplayList d = sample();
        byte[] raw = d.bytes();
        raw[0] = 99;
        assertNotEquals(99, d.bytes()[0]);
    }

    @Test
    void unclosedPathRejected() {
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().beginPath(0).moveTo(0, 0).build());
    }

    @Test
    void pathOpOutsidePathRejected() {
        assertThrows(IllegalStateException.class, () -> DisplayList.builder().lineTo(1, 1));
    }

    @Test
    void doubleBeginRejected() {
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().beginPath(0).beginPath(0));
    }

    @Test
    void colorChannels() {
        Color c = Color.rgba(0x11, 0x22, 0x33, 0x80);
        assertEquals(0x80112233, c.argb);
        assertEquals(0x80, c.alpha());
        assertEquals(0x11, c.red());
        assertEquals(0x22, c.green());
        assertEquals(0x33, c.blue());
        assertEquals(Color.of(0x80112233), c);
        assertThrows(IllegalArgumentException.class, () -> Color.rgb(256, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Color.rgb(0, -1, 0));
    }
}