package io.lvjb.runtime;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import io.lvjb.runtime.DisplayList.Builder;
import static org.junit.jupiter.api.Assertions.*;

/** D1: LVGL-native draw ops (16..20) byte-level encoding, mixed with paths. */
class NativeDrawTest {

    private static ByteBuffer wrap(DisplayList d) {
        return ByteBuffer.wrap(d.bytes()).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void rectEncoding() {
        DisplayList d = DisplayList.builder()
                .rect(10, 20, 100, 50, 8,
                        Color.rgb(0x30, 0x80, 0xD0), 2, Color.rgb(0x10, 0x20, 0x40),
                        Color.rgb(0, 0, 0), 2, true)
                .build();
        ByteBuffer b = wrap(d);
        assertEquals(1, b.getShort());
        assertEquals(1, b.getShort());
        assertEquals(16, b.get());
        assertEquals(10f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(100f, b.getFloat()); assertEquals(50f, b.getFloat());
        assertEquals(8, b.getInt());                    // radius
        assertEquals(0xFF3080D0, b.getInt());           // bg
        assertEquals(2, b.get());                       // grad dir HOR
        assertEquals(0xFF102040, b.getInt());           // grad color
        assertEquals(0xFF000000, b.getInt());           // border color
        assertEquals(2, b.getInt());                    // border width
        assertEquals(1, b.get());                       // full side
        assertFalse(b.hasRemaining());
    }

    @Test
    void rectNoGradientNoBorder() {
        DisplayList d = DisplayList.builder()
                .rect(0, 0, 10, 10, 0, Color.rgb(1, 2, 3), 0, null, null, 0, false)
                .build();
        ByteBuffer b = wrap(d);
        b.position(4 + 1 + 16 + 4 + 4);                 // hdr+op+xywh+radius+bg
        assertEquals(0, b.get());                       // grad none
        assertEquals(0, b.getInt());                    // grad slot zeroed
        assertEquals(0, b.getInt());                    // border slot zeroed
        assertEquals(0, b.getInt());                    // width 0
        assertEquals(0, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void arcEncoding() {
        DisplayList d = DisplayList.builder()
                .arcDraw(60, 70, 40, 135, 405, 6, Color.rgb(0xE0, 0x50, 0x38), true)
                .build();
        ByteBuffer b = wrap(d);
        assertEquals(1, b.getShort()); assertEquals(1, b.getShort());
        assertEquals(17, b.get());
        assertEquals(60f, b.getFloat()); assertEquals(70f, b.getFloat());
        assertEquals(40, b.getInt());
        assertEquals(135f, b.getFloat()); assertEquals(405f, b.getFloat());
        assertEquals(6, b.getInt());
        assertEquals(0xFFE05038, b.getInt());
        assertEquals(1, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void lineEncoding() {
        DisplayList d = DisplayList.builder()
                .lineDraw(1, 2, 30, 40, 3, Color.rgb(0, 0x80, 0), false)
                .build();
        ByteBuffer b = wrap(d);
        assertEquals(1, b.getShort()); assertEquals(1, b.getShort());
        assertEquals(18, b.get());
        assertEquals(1f, b.getFloat()); assertEquals(2f, b.getFloat());
        assertEquals(30f, b.getFloat()); assertEquals(40f, b.getFloat());
        assertEquals(3, b.getInt());
        assertEquals(0xFF008000, b.getInt());
        assertEquals(0, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void textEncodingUtf8() {
        DisplayList d = DisplayList.builder()
                .text(5, 6, 16, 1, Color.rgb(0x22, 0x22, 0x22), "héllo")
                .build();
        ByteBuffer b = wrap(d);
        assertEquals(1, b.getShort()); assertEquals(1, b.getShort());
        assertEquals(19, b.get());
        assertEquals(5f, b.getFloat()); assertEquals(6f, b.getFloat());
        assertEquals(16, b.get());                      // font id
        assertEquals(1, b.get());                       // align
        assertEquals(0xFF222222, b.getInt());
        int len = b.getShort() & 0xFFFF;
        byte[] utf8 = "héllo".getBytes(StandardCharsets.UTF_8);
        assertEquals(utf8.length, len);                 // 6 bytes, not 5 chars
        byte[] got = new byte[len];
        b.get(got);
        assertArrayEquals(utf8, got);
        assertFalse(b.hasRemaining());
    }

    @Test
    void imageEncoding() {
        DisplayList d = DisplayList.builder()
                .imageDraw(12, 34, 512, 900, "J:logo")
                .build();
        ByteBuffer b = wrap(d);
        assertEquals(1, b.getShort()); assertEquals(1, b.getShort());
        assertEquals(20, b.get());
        assertEquals(12f, b.getFloat()); assertEquals(34f, b.getFloat());
        assertEquals(512, b.getInt());                  // zoom 200%
        assertEquals(900, b.getInt());                  // 90 deg
        int len = b.getShort() & 0xFFFF;
        assertEquals(6, len);
        byte[] got = new byte[len];
        b.get(got);
        assertEquals("J:logo", new String(got, StandardCharsets.UTF_8));
        assertFalse(b.hasRemaining());
    }

    @Test
    void mixedFamiliesOneBlob() {
        // path ops + native ops in ONE list: the "custom widget" pattern
        DisplayList d = DisplayList.builder()
                .beginPath(0).moveTo(0, 0).lineTo(10, 10).close()
                .fill(Color.rgb(1, 2, 3))
                .rect(0, 0, 50, 20, 4, Color.rgb(9, 9, 9), 0, null, null, 0, false)
                .text(0, 25, 14, 0, Color.rgb(0, 0, 0), "ok")
                .lineDraw(0, 45, 50, 45, 1, Color.rgb(0x80, 0x80, 0x80), false)
                .build();
        ByteBuffer b = wrap(d);
        assertEquals(1, b.getShort());
        assertEquals(8, b.getShort());   // begin,move,line,close,fill,rect,text,line
        assertFalse(d.bytes().length < 60);
    }

    @Test
    void nativeOpsDoNotNeedOpenPath() {
        // rect/text usable standalone AND while a path is open (independent)
        assertDoesNotThrow(() -> DisplayList.builder()
                .rect(0, 0, 1, 1, 0, Color.rgb(0, 0, 0), 0, null, null, 0, false)
                .build());
        assertDoesNotThrow(() -> DisplayList.builder()
                .beginPath(0).moveTo(0, 0)
                .text(0, 0, 12, 0, Color.rgb(0, 0, 0), "x")
                .close().build());
    }

    @Test
    void argumentValidation() {
        Builder bd = DisplayList.builder();
        assertThrows(IllegalArgumentException.class, () ->
                bd.rect(0, 0, 0, 10, 0, Color.rgb(0, 0, 0), 0, null, null, 0, false));
        assertThrows(IllegalArgumentException.class, () ->
                bd.rect(0, 0, 10, 10, 0, Color.rgb(0, 0, 0), 3, null, null, 0, false));
        assertThrows(IllegalArgumentException.class, () ->
                bd.arcDraw(0, 0, 70000, 0, 90, 2, Color.rgb(0, 0, 0), false));
        assertThrows(IllegalArgumentException.class, () ->
                bd.lineDraw(0, 0, 1, 1, 0, Color.rgb(0, 0, 0), false));
        assertThrows(IllegalArgumentException.class, () ->
                bd.text(0, 0, 15, 0, Color.rgb(0, 0, 0), "x"));   // 15 not a size id
        assertThrows(IllegalArgumentException.class, () ->
                bd.text(0, 0, 14, 0, Color.rgb(0, 0, 0), ""));
        assertThrows(IllegalArgumentException.class, () ->
                bd.imageDraw(0, 0, 0, 0, "J:x"));                  // zoom must be > 0
        assertThrows(IllegalArgumentException.class, () ->
                bd.imageDraw(0, 0, 256, 0, ""));
    }

    @Test
    void contentHashCoversNativeOps() {
        DisplayList a = DisplayList.builder()
                .text(0, 0, 14, 0, Color.rgb(0, 0, 0), "a").build();
        DisplayList b = DisplayList.builder()
                .text(0, 0, 14, 0, Color.rgb(0, 0, 0), "b").build();
        assertNotEquals(a, b);
        assertNotEquals(a.contentHash(), b.contentHash());
    }
}
