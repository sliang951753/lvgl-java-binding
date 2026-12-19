package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** W4 descriptor + asset-registry byte-level tests (mirror lvjb_assets.c /
 *  lvjb_media2.c decoding). */
class Media2Test {

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test void animFramesBytes() {
        byte[] f = Media2.animFrames("J:a", "A:/tmp/b.png");
        ByteBuffer b = le(f);
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        assertEquals(2, b.getShort());
        assertEquals(3, b.getShort());
        byte[] p1 = new byte[3]; b.get(p1);
        assertEquals("J:a", new String(p1, StandardCharsets.UTF_8));
        assertEquals(12, b.getShort());
        byte[] p2 = new byte[12]; b.get(p2);
        assertEquals("A:/tmp/b.png", new String(p2, StandardCharsets.UTF_8));
        assertFalse(b.hasRemaining());
    }

    @Test void animFramesRejectsBadInput() {
        assertThrows(IllegalArgumentException.class, Media2::animFrames);
        assertThrows(IllegalArgumentException.class, () -> Media2.animFrames(""));
    }

    @Test void imageButtonSrcBytes() {
        byte[] s = Media2.imageButtonSrc(1, null, "J:mid", null);
        ByteBuffer b = le(s);
        assertEquals(1, b.get());              // state PRESSED
        assertEquals(0, b.get());
        assertEquals(0, b.getShort());
        assertEquals(0, b.getShort());         // left unset
        assertEquals(5, b.getShort());         // mid
        byte[] mid = new byte[5]; b.get(mid);
        assertEquals("J:mid", new String(mid, StandardCharsets.UTF_8));
        assertEquals(0, b.getShort());         // right unset
        assertFalse(b.hasRemaining());
    }

    @Test void lottieSizeBytes() {
        byte[] s = Media2.lottieSize(64, 64);
        assertEquals(8, s.length);
        ByteBuffer b = le(s);
        assertEquals(64, b.getInt());
        assertEquals(64, b.getInt());
    }

    @Test void assetPathPrefix() {
        assertEquals("J:logo", AssetRegistry.path("logo"));
        assertThrows(IllegalArgumentException.class, () -> AssetRegistry.path("a/b"));
        assertThrows(IllegalArgumentException.class, () -> AssetRegistry.path("a:b"));
    }

    @Test void assetRegistryDiffBytes() {
        AssetRegistry reg = new AssetRegistry();
        byte[] png = {1, 2, 3, 4, 5};
        reg.register("logo", png);
        ByteBuffer batch = reg.collectDiff();
        assertNotNull(batch);
        assertFalse(reg.hasPendingChanges());
        assertNull(reg.collectDiff());

        // batch: hdr16 | op2 | id0 u32 | count1 u16 | prop94 u16 | vt5 | len u32 | blob
        assertEquals(BatchWriter.OP_UPDATE, batch.get(16));
        assertEquals(0, batch.getInt(17));
        assertEquals(1, batch.getShort(21));
        assertEquals(PropId.ASSET_SRC, batch.getShort(23));
        assertEquals(BatchWriter.VT_BLOB, batch.get(25));
        int blobLen = batch.getInt(26);
        byte[] blob = new byte[blobLen];
        batch.position(30);
        batch.get(blob);
        ByteBuffer bb = le(blob);
        assertEquals(1, bb.get());             // ver
        assertEquals(0, bb.get());             // flags: register
        assertEquals(0, bb.getShort());        // pad
        assertEquals(4, bb.getShort());        // nameLen
        byte[] n = new byte[4]; bb.get(n);
        assertEquals("logo", new String(n, StandardCharsets.UTF_8));
        assertEquals(5, bb.getInt());          // dataLen u32
        byte[] data = new byte[5]; bb.get(data);
        assertArrayEquals(png, data);
        assertFalse(bb.hasRemaining());
    }

    @Test void assetRegistryRemoveAndReplace() {
        AssetRegistry reg = new AssetRegistry();
        reg.register("x", new byte[]{9});
        reg.collectDiff();
        reg.unregister("x");
        ByteBuffer batch = reg.collectDiff();
        assertNotNull(batch);
        int blobLen = batch.getInt(26);
        byte[] blob = new byte[blobLen];
        batch.position(30); batch.get(blob);
        assertEquals(1, blob[1]);              // flags bit0 = remove
        ByteBuffer bb = le(blob);
        bb.position(6 + 1);                    // skip header + name "x"
        assertEquals(0, bb.getInt());          // dataLen 0 on remove
        assertThrows(IllegalArgumentException.class, () -> reg.unregister("x"));
    }

    @Test void assetRegistryFromStream() {
        AssetRegistry reg = new AssetRegistry();
        reg.register("s", new ByteArrayInputStream(new byte[]{7, 7}));
        assertTrue(reg.hasPendingChanges());
        assertNotNull(reg.collectDiff());
    }

    @Test void wireTypeAndPropIdsAppended() {
        assertEquals(34, WidgetType.ANIMIMAGE.wire);
        assertEquals(39, WidgetType.LOTTIE.wire);
        assertEquals(WidgetType.GIF, WidgetType.fromWire(38));
        assertEquals(94, PropId.ASSET_SRC);
        assertEquals(113, PropId.LOTTIE_SIZE);
    }
}