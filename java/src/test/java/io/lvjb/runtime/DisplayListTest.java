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

    // ---- D1d: internal clip regions (ops 10/11) ---------------------------

    @Test
    void clipRegionEncoding() {
        byte[] raw = DisplayList.builder()
                .rect(0, 0, 200, 100, 0, Color.rgb(0x20, 0x30, 0x40), 0, null, null, 0, false)
                .clipBegin(20, 20, 60, 30, 12)
                .rect(20, 20, 180, 30, 0, Color.rgb(0x30, 0xB0, 0x60), 0, null, null, 0, false)
                .clipEnd()
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.getShort());
        assertEquals(4, b.getShort());            // rect, clipBegin, rect, clipEnd
        assertEquals(16, b.get());                // RECT
        b.position(b.position() + 38);            // RECT payload is 38B -> pos 43
        assertEquals(10, b.get());                // CLIP_BEGIN
        assertEquals(20f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(60f, b.getFloat()); assertEquals(30f, b.getFloat());
        assertEquals(12, b.getInt());             // radius
        assertEquals(255, b.getInt());            // default group opacity (lesson 140)
        assertEquals(16, b.get());                // enclosed RECT
        b.position(b.position() + 38);
        assertEquals(11, b.get());                // CLIP_END
        assertFalse(b.hasRemaining());
    }

    @Test
    void clipNestingEncoding() {
        byte[] raw = DisplayList.builder()
                .clipBegin(0, 0, 100, 100, 0)
                .clipBegin(10, 10, 50, 50, 4)
                .clipEnd()
                .clipEnd()
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(4, b.getShort());
        assertEquals(10, b.get()); b.position(b.position() + 24);   // 4 f32 + radius + alpha
        assertEquals(10, b.get()); b.position(b.position() + 24);
        assertEquals(11, b.get());
        assertEquals(11, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void clipValidation() {
        // unclosed clip rejected at build
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().clipBegin(0, 0, 10, 10, 0).build());
        // stray end
        assertThrows(IllegalStateException.class, () -> DisplayList.builder().clipEnd());
        // clip inside an open path
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().beginPath(0).clipBegin(0, 0, 10, 10, 0));
        // path opened inside a clip must close before clipEnd
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().clipBegin(0, 0, 10, 10, 0).beginPath(0).clipEnd());
        // bad geometry
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().clipBegin(0, 0, 0, 10, 0));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().clipBegin(0, 0, 10, 10, -1));
        // nesting cap
        DisplayList.Builder deep = DisplayList.builder();
        for (int i = 0; i < 8; i++) deep.clipBegin(0, 0, 10, 10, 0);
        assertThrows(IllegalStateException.class, () -> deep.clipBegin(0, 0, 10, 10, 0));
    }

    @Test
    void clipContentHashDiffers() {
        DisplayList a = DisplayList.builder()
                .clipBegin(0, 0, 60, 30, 0)
                .rect(0, 0, 180, 30, 0, Color.rgb(1, 2, 3), 0, null, null, 0, false)
                .clipEnd().build();
        DisplayList b = DisplayList.builder()
                .clipBegin(0, 0, 90, 30, 0)   // wider fill window
                .rect(0, 0, 180, 30, 0, Color.rgb(1, 2, 3), 0, null, null, 0, false)
                .clipEnd().build();
        assertNotEquals(a, b);
        assertNotEquals(a.contentHash(), b.contentHash());
    }

    @Test
    void clipLayerAlphaEncoding() {
        // explicit group opacity is encoded after radius (lesson 140)
        byte[] raw = DisplayList.builder()
                .clipBegin(20, 20, 60, 30, 0, 128)
                .rect(20, 20, 60, 30, 0, Color.rgb(0xE0, 0x50, 0x38), 0, null, null, 0, false)
                .clipEnd()
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(3, b.getShort());      // clipBegin, rect, clipEnd
        assertEquals(10, b.get());                        // CLIP_BEGIN
        assertEquals(20f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(60f, b.getFloat()); assertEquals(30f, b.getFloat());
        assertEquals(0, b.getInt());                      // radius
        assertEquals(128, b.getInt());                    // group opacity
        assertEquals(16, b.get());                        // enclosed RECT
        b.position(b.position() + 38);
        assertEquals(11, b.get());                        // CLIP_END
        assertFalse(b.hasRemaining());

        // alpha out of range rejected
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().clipBegin(0, 0, 10, 10, 0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().clipBegin(0, 0, 10, 10, 0, 256));

        // different group opacity -> different display list
        DisplayList opaque = DisplayList.builder()
                .clipBegin(0, 0, 60, 30, 0, 255)
                .rect(0, 0, 60, 30, 0, Color.rgb(1, 2, 3), 0, null, null, 0, false)
                .clipEnd().build();
        DisplayList translucent = DisplayList.builder()
                .clipBegin(0, 0, 60, 30, 0, 128)
                .rect(0, 0, 60, 30, 0, Color.rgb(1, 2, 3), 0, null, null, 0, false)
                .clipEnd().build();
        assertNotEquals(opaque.contentHash(), translucent.contentHash());
    }

    // ---- D1e: complete native draw family (ops 21..29) --------------------

    @Test
    void fillRectEncoding() {
        byte[] raw = DisplayList.builder()
                .fillRect(10, 20, 100, 40, 8, Color.rgb(0x30, 0x80, 0xD0))
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.getShort()); assertEquals(1, b.getShort());
        assertEquals(21, b.get());
        assertEquals(10f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(100f, b.getFloat()); assertEquals(40f, b.getFloat());
        assertEquals(8, b.getInt());
        assertEquals(0xFF3080D0, b.getInt());
        assertEquals(0, b.get());                 // gradDir none
        assertEquals(0, b.getInt());              // grad color unused
        assertFalse(b.hasRemaining());
    }

    @Test
    void fillRectLinearGradientEncoding() {
        DisplayList.Stop[] stops = {
                new DisplayList.Stop(Color.rgb(255, 0, 0), 0),
                new DisplayList.Stop(Color.rgb(0, 255, 0), 128),
                new DisplayList.Stop(Color.rgb(0, 0, 255), 255),
        };
        byte[] raw = DisplayList.builder()
                .fillRect(0, 0, 100, 40, 0, Color.rgb(255, 0, 0), 3, Color.rgb(0, 0, 255),
                        0, 0, 100, 0, 0, stops)
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); b.getShort();
        assertEquals(21, b.get());
        b.position(b.position() + 16 + 4 + 4);    // x/y/w/h + radius + bg
        assertEquals(3, b.get());                 // LINEAR
        assertEquals(0xFF0000FF, b.getInt());
        assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(100f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(0, b.getInt());              // radial radius unused
        assertEquals(3, b.get());                 // stop count
        assertEquals(0xFFFF0000, b.getInt()); assertEquals(0, b.get());
        assertEquals(0xFF00FF00, b.getInt()); assertEquals(128, b.get() & 0xFF);
        assertEquals(0xFF0000FF, b.getInt()); assertEquals(255, b.get() & 0xFF);
        assertFalse(b.hasRemaining());
    }

    @Test
    void borderShadowTriangleEncoding() {
        byte[] raw = DisplayList.builder()
                .border(130, 10, 60, 40, 0, 3, Color.rgb(0xFF, 0xC1, 0x07), 0x06)
                .boxShadow(40, 130, 80, 50, 6, 12, 0, 6, 8, Color.rgba(0, 0, 0, 0xC0), false)
                .triangle(200, 10, 260, 50, 200, 50, Color.rgb(0x30, 0xB0, 0x60), 0, null)
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(3, b.getShort());
        assertEquals(22, b.get());                // BORDER
        b.position(b.position() + 16 + 4 + 4 + 4);
        assertEquals(0x06, b.get());              // TOP|LEFT
        assertEquals(23, b.get());                // BOX_SHADOW
        b.position(b.position() + 16 + 5 * 4 + 4);
        assertEquals(0, b.get());                 // bgCover false
        assertEquals(24, b.get());                // TRIANGLE
        b.position(b.position() + 24 + 4);
        assertEquals(0, b.get());                 // gradDir none
        assertEquals(0, b.getInt());
        assertFalse(b.hasRemaining());
    }

    @Test
    void blurMaskTextLineEncoding() {
        byte[] raw = DisplayList.builder()
                .blur(150, 130, 100, 40, 10, 0, 0)
                .maskRect(100, 80, 120, 80, 12, true)
                .textExt(10, 120, 110, 60, 14, 0, Color.rgb(0x22, 0x22, 0x22),
                        0, 4, 1, 0, "hello")
                .lineExt(10, 210, 300, 210, 4, Color.rgb(0xE0, 0x50, 0x38), false, 10, 10)
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(4, b.getShort());
        assertEquals(25, b.get());                // BLUR
        b.position(b.position() + 16 + 4 + 4);
        assertEquals(0, b.get());                 // quality AUTO
        assertEquals(26, b.get());                // MASK_RECT
        b.position(b.position() + 16 + 4);
        assertEquals(1, b.get());                 // keepOutside
        assertEquals(27, b.get());                // TEXT_EXT
        b.position(b.position() + 16);
        assertEquals(14, b.get()); assertEquals(0, b.get());   // font, align
        assertEquals(0xFF222222, b.getInt());
        assertEquals(0, b.getInt()); assertEquals(4, b.getInt());
        assertEquals(1, b.get()); assertEquals(0, b.get());    // decor, flags
        assertEquals(5, b.getShort());
        byte[] s = new byte[5]; b.get(s);
        assertEquals("hello", new String(s, java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(28, b.get());                // LINE_EXT
        b.position(b.position() + 16 + 4 + 4);
        assertEquals(0, b.get());                 // rounded false
        assertEquals(10, b.getInt()); assertEquals(10, b.getInt());
        assertFalse(b.hasRemaining());
    }

    @Test
    void fillGradEncoding() {
        DisplayList.Stop[] stops = {
                new DisplayList.Stop(Color.rgb(255, 0, 0), 0),
                new DisplayList.Stop(Color.rgb(0, 0, 255), 255),
        };
        byte[] raw = DisplayList.builder()
                .beginPath(0).moveTo(0, 0).lineTo(80, 0).lineTo(80, 70).lineTo(0, 70).close()
                .fillGrad(3, 0, 0, 0, 80, 70, stops)
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(7, b.getShort());  // begin,move,line,line,line,close,fillGrad
        b.position(b.position() + 2 + 9 + 9 + 9 + 9 + 1);
        assertEquals(29, b.get());
        assertEquals(3, b.get()); assertEquals(0, b.get());    // dir, spread
        assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(80f, b.getFloat()); assertEquals(70f, b.getFloat());
        assertEquals(2, b.get());
        assertEquals(0xFFFF0000, b.getInt()); assertEquals(0, b.get());
        assertEquals(0xFF0000FF, b.getInt()); assertEquals(255, b.get() & 0xFF);
        assertFalse(b.hasRemaining());
    }

    @Test
    void drawFamilyValidation() {
        Color c = Color.rgb(1, 2, 3);
        DisplayList.Stop[] two = { new DisplayList.Stop(c, 0), new DisplayList.Stop(c, 255) };
        // fillRect: bad geometry / dir / missing stops
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().fillRect(0, 0, 0, 10, 0, c));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().fillRect(0, 0, 10, 10, 0, c, 5, null, 0, 0, 0, 0, 0, null));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().fillRect(0, 0, 10, 10, 0, c, 3, null, 0, 0, 0, 0, 0, null));
        // border: bad sides bits
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().border(0, 0, 10, 10, 0, 1, c, 0x10));
        // triangle: complex dir rejected (SW renderer limitation)
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().triangle(0, 0, 10, 0, 0, 10, c, 3, c));
        // blur: radius / quality
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().blur(0, 0, 10, 10, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().blur(0, 0, 10, 10, 5, 0, 3));
        // textExt: font id
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().textExt(0, 0, 0, 0, 13, 0, c, 0, 0, 0, 0, "x"));
        // lineExt: negative dash
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().lineExt(0, 0, 10, 0, 1, c, false, -1, 0));
        // fillGrad: inside an open path / bad dir / stop count
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().beginPath(0).fillGrad(3, 0, 0, 0, 10, 10, two));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).close().fillGrad(2, 0, 0, 0, 10, 10, two));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).close().fillGrad(3, 0, 0, 0, 10, 10,
                        new DisplayList.Stop[]{ new DisplayList.Stop(c, 0) }));
        // Stop frac range
        assertThrows(IllegalArgumentException.class, () -> new DisplayList.Stop(c, 256));
    }

    // ---- D3: vector family completion (ops 30..41) ------------------------

    @Test
    void arcToAndAppendEncoding() {
        byte[] raw = DisplayList.builder()
                .beginPath(0)
                .moveTo(20, 60)
                .arcTo(40, 40, 0, false, true, 100, 60)
                .appendRect(20, 100, 80, 80, 0, 0)
                .appendCircle(60, 140, 20, 20)
                .appendArc(200, 60, 40, 0, 90, true)
                .close()
                .fill(Color.rgb(0x30, 0x80, 0xD0))
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.getShort()); assertEquals(8, b.getShort());
        assertEquals(1, b.get()); assertEquals(0, b.get());          // PATH_BEGIN
        assertEquals(2, b.get()); assertEquals(20f, b.getFloat()); assertEquals(60f, b.getFloat());
        assertEquals(30, b.get());                                    // ARC_TO
        assertEquals(40f, b.getFloat()); assertEquals(40f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(0, b.get()); assertEquals(1, b.get());           // large=0 cw=1
        assertEquals(100f, b.getFloat()); assertEquals(60f, b.getFloat());
        assertEquals(31, b.get());                                    // APPEND_RECT
        assertEquals(20f, b.getFloat()); assertEquals(100f, b.getFloat());
        assertEquals(80f, b.getFloat()); assertEquals(80f, b.getFloat());
        assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(32, b.get());                                    // APPEND_CIRCLE
        assertEquals(60f, b.getFloat()); assertEquals(140f, b.getFloat());
        assertEquals(20f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(33, b.get());                                    // APPEND_ARC
        assertEquals(200f, b.getFloat()); assertEquals(60f, b.getFloat()); assertEquals(40f, b.getFloat());
        assertEquals(0f, b.getFloat()); assertEquals(90f, b.getFloat());
        assertEquals(1, b.get());                                     // pie
        assertEquals(6, b.get());                                     // CLOSE
        assertEquals(7, b.get()); assertEquals(0xFF3080D0, b.getInt());
        assertFalse(b.hasRemaining());
    }

    @Test
    void fillRuleAndImageEncoding() {
        byte[] raw = DisplayList.builder()
                .beginPath(0)
                .appendRect(0, 0, 60, 60, 0, 0)
                .fillRule(1, 1)                       // EVENODD, user units
                .fillImage(200, 0, "J:vx")            // flush BEFORE close
                .close()
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(5, b.getShort());
        assertEquals(1, b.get()); b.get();
        assertEquals(31, b.get()); b.position(b.position() + 24);
        assertEquals(34, b.get()); assertEquals(1, b.get()); assertEquals(1, b.get());
        assertEquals(35, b.get()); assertEquals(200, b.get() & 0xFF); assertEquals(0, b.get());
        assertEquals(4, b.getShort());
        byte[] s = new byte[4]; b.get(s);
        assertEquals("J:vx", new String(s, java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(6, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void strokeExtGradTransEncoding() {
        DisplayList.Stop[] stops = {
                new DisplayList.Stop(Color.rgb(255, 0, 0), 0),
                new DisplayList.Stop(Color.rgb(0, 0, 255), 255),
        };
        byte[] raw = DisplayList.builder()
                .beginPath(0)
                .moveTo(20, 20).lineTo(300, 20)
                .strokeExt(4, 10f, 6f, 2f, 6f)        // miter 4 + 4-float dash
                .stroke(6f, Color.rgb(255, 255, 255), 0, 0)
                .strokeGrad(3, 0, 20, 20, 300, 20, stops)
                .close()
                .strokeTrans(1, 0, 0, 1, 5, 0)
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(8, b.getShort());
        b.position(b.position() + 2 + 9 + 9);          // begin,move,line
        assertEquals(37, b.get());                     // STROKE_EXT
        assertEquals(4, b.getShort() & 0xFFFF);        // miter u16
        assertEquals(4, b.get());                      // dash count
        assertEquals(10f, b.getFloat()); assertEquals(6f, b.getFloat());
        assertEquals(2f, b.getFloat()); assertEquals(6f, b.getFloat());
        assertEquals(8, b.get()); b.position(b.position() + 4 + 4 + 2);  // STROKE
        assertEquals(38, b.get());                     // STROKE_GRAD
        assertEquals(3, b.get()); assertEquals(0, b.get());
        assertEquals(20f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(300f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(2, b.get());
        assertEquals(0xFFFF0000, b.getInt()); assertEquals(0, b.get());
        assertEquals(0xFF0000FF, b.getInt()); assertEquals(255, b.get() & 0xFF);
        assertEquals(6, b.get());                      // CLOSE
        assertEquals(39, b.get());                     // STROKE_TRANS
        assertEquals(1f, b.getFloat()); assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(1f, b.getFloat()); assertEquals(5f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertFalse(b.hasRemaining());
    }

    @Test
    void blendClearFillTransEncoding() {
        byte[] raw = DisplayList.builder()
                .fill(Color.rgb(0xFF, 0xC1, 0x07))    // sets fill color, no path
                .blendMode(7)                          // ADDITIVE
                .clearArea(150, 180, 80, 30)
                .fillTrans(1, 0, 0, 1, 40, 0)
                .build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(4, b.getShort());
        assertEquals(7, b.get()); assertEquals(0xFFFFC107, b.getInt());
        assertEquals(40, b.get()); assertEquals(7, b.get());
        assertEquals(41, b.get());
        assertEquals(150f, b.getFloat()); assertEquals(180f, b.getFloat());
        assertEquals(80f, b.getFloat()); assertEquals(30f, b.getFloat());
        assertEquals(36, b.get());
        assertEquals(1f, b.getFloat()); assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(1f, b.getFloat()); assertEquals(40f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertFalse(b.hasRemaining());
    }

    @Test
    void vectorExtValidation() {
        Color c = Color.rgb(1, 2, 3);
        DisplayList.Stop[] two = { new DisplayList.Stop(c, 0), new DisplayList.Stop(c, 255) };
        // path ops need an open path
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().arcTo(10, 10, 0, false, true, 20, 20));
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().appendRect(0, 0, 10, 10, 0, 0));
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().appendCircle(0, 0, 5, 5));
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().appendArc(0, 0, 5, 0, 90, true));
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().fillImage(255, 0, "J:x"));
        assertThrows(IllegalStateException.class,
                () -> DisplayList.builder().strokeGrad(3, 0, 0, 0, 10, 10, two));
        // geometry / enum ranges
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).appendRect(0, 0, 0, 10, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).appendCircle(0, 0, 0, 5));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).appendArc(0, 0, 0, 0, 90, true));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().fillRule(2, 0));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().fillRule(0, 2));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).fillImage(256, 0, "J:x"));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).fillImage(255, 0, ""));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().strokeExt(-1));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().strokeExt(4, 0f));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().strokeExt(4, new float[17]));
        assertThrows(IllegalArgumentException.class,
                () -> DisplayList.builder().beginPath(0).strokeGrad(2, 0, 0, 0, 10, 10, two));
        assertThrows(IllegalArgumentException.class, () -> DisplayList.builder().blendMode(9));
        assertThrows(IllegalArgumentException.class, () -> DisplayList.builder().clearArea(0, 0, 0, 10));
        // strokeExt with no dash args = clear pattern (n=0), 4 bytes total
        byte[] raw = DisplayList.builder().strokeExt(4).build().bytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(1, b.getShort());
        assertEquals(37, b.get()); assertEquals(4, b.getShort() & 0xFFFF); assertEquals(0, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void vectorExtContentHashDiffers() {
        DisplayList a = DisplayList.builder().beginPath(0)
                .appendCircle(30, 30, 20, 20).close().fill(Color.rgb(1, 2, 3)).build();
        DisplayList b = DisplayList.builder().beginPath(0)
                .appendCircle(30, 30, 21, 20).close().fill(Color.rgb(1, 2, 3)).build();
        assertNotEquals(a, b);
        assertNotEquals(a.contentHash(), b.contentHash());
    }

    // ---- D0: scope stack + FONT_BOUND --------------------------------------

    @Test
    void scopeStackByteExact() {
        DisplayList d = DisplayList.builder()
                .save().translate(40, 20)
                .beginPath(0).appendRect(0, 0, 30, 30, 0, 0).close()
                .fill(Color.rgb(0x30, 0xB0, 0x60))
                .restore()
                .build();
        ByteBuffer b = ByteBuffer.wrap(d.bytes()).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort();                          // version
        assertEquals(7, b.getShort());         // save,transform,begin,append,close,fill,restore
        assertEquals(42, b.get());             // SAVE
        assertEquals(9, b.get());              // TRANSFORM (translate)
        assertEquals(1f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(0f, b.getFloat()); assertEquals(1f, b.getFloat());
        assertEquals(40f, b.getFloat()); assertEquals(20f, b.getFloat());
        assertEquals(1, b.get()); assertEquals(0, b.get());   // PATH_BEGIN q0
        assertEquals(31, b.get());             // APPEND_RECT
        for (int i = 0; i < 6; i++) b.getFloat();
        assertEquals(6, b.get());              // CLOSE
        assertEquals(7, b.get()); assertEquals(0xFF30B060, b.getInt());
        assertEquals(43, b.get());             // RESTORE
        assertFalse(b.hasRemaining());
    }

    @Test
    void scopeValidation() {
        // restore without save
        assertThrows(IllegalStateException.class, () -> DisplayList.builder().restore());
        // unclosed save rejected at build
        assertThrows(IllegalStateException.class, () -> DisplayList.builder().save().build());
        // nesting cap 15
        DisplayList.Builder b = DisplayList.builder();
        for (int i = 0; i < 15; i++) b.save();
        assertThrows(IllegalStateException.class, b::save);
        for (int i = 0; i < 15; i++) b.restore();
        assertNotNull(b.build());              // balanced again (0 cmds? no: 30 cmds)
    }

    @Test
    void rotateScaleHelpers() {
        DisplayList d = DisplayList.builder()
                .save().rotate(90).scale(2, 3).restore().build();
        ByteBuffer b = ByteBuffer.wrap(d.bytes()).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(4, b.getShort());
        assertEquals(42, b.get());
        assertEquals(9, b.get());
        assertEquals(0f, b.getFloat(), 1e-6);  // cos90
        assertEquals(1f, b.getFloat(), 1e-6);  // sin90
        assertEquals(-1f, b.getFloat(), 1e-6);
        assertEquals(0f, b.getFloat(), 1e-6);
        assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(9, b.get());              // scale
        assertEquals(2f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(0f, b.getFloat()); assertEquals(3f, b.getFloat());
        assertEquals(0f, b.getFloat()); assertEquals(0f, b.getFloat());
        assertEquals(43, b.get());
        assertFalse(b.hasRemaining());
    }

    @Test
    void fontBoundTextEncoding() {
        DisplayList d = DisplayList.builder()
                .text(10, 10, DisplayList.FONT_BOUND, 0, Color.rgb(255, 255, 255), "你好")
                .build();
        ByteBuffer b = ByteBuffer.wrap(d.bytes()).order(ByteOrder.LITTLE_ENDIAN);
        b.getShort(); assertEquals(1, b.getShort());
        assertEquals(19, b.get());             // TEXT
        assertEquals(10f, b.getFloat()); assertEquals(10f, b.getFloat());
        assertEquals((byte) 0x80, b.get());    // FONT_BOUND flag
        assertEquals(0, b.get());              // align
        assertEquals(0xFFFFFFFF, b.getInt());
        byte[] utf8 = "你好".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(utf8.length, b.getShort() & 0xFFFF);
        byte[] got = new byte[utf8.length];
        b.get(got);
        assertArrayEquals(utf8, got);
        assertFalse(b.hasRemaining());
        // textExt accepts FONT_BOUND too
        assertNotNull(DisplayList.builder()
                .textExt(0, 0, 100, 40, DisplayList.FONT_BOUND, 0, Color.rgb(0, 0, 0),
                         0, 0, 0, 0, "x").build());
    }
}