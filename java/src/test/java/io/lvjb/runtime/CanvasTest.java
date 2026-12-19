package io.lvjb.runtime;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import static org.junit.jupiter.api.Assertions.*;

/** D2: CANVAS widget (40) + props 118..120 — id space, wire encoding, helper. */
class CanvasTest {

    @Test
    void idsAppendOnly() {
        assertEquals(40, WidgetType.CANVAS.wire);
        assertEquals(118, PropId.CANVAS_BUFFER);
        assertEquals(119, PropId.CANVAS_CLEAR);
        assertEquals(120, PropId.CANVAS_EXPORT);
        // must not collide with the D1c tail
        assertEquals(117, PropId.INVALIDATE_AREA);
        assertEquals(39, WidgetType.LOTTIE.wire);
        assertEquals(WidgetType.CANVAS, WidgetType.fromWire(40));
    }

    @Test
    void bufferBlobEncoding() {
        byte[] blob = PropId.canvasBuffer(120, 80);
        assertEquals(12, blob.length);
        ByteBuffer b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, b.get());          // ver
        assertEquals(0, b.get());          // cf ARGB8888
        assertEquals(0, b.getShort());     // pad
        assertEquals(120, b.getInt());
        assertEquals(80, b.getInt());
        assertFalse(b.hasRemaining());
    }

    @Test
    void bufferRejectsBadSizes() {
        assertThrows(IllegalArgumentException.class, () -> PropId.canvasBuffer(0, 10));
        assertThrows(IllegalArgumentException.class, () -> PropId.canvasBuffer(10, -1));
        assertThrows(IllegalArgumentException.class, () -> PropId.canvasBuffer(4097, 10));
    }

    /** Scan UPDATE ops for a node: {prop, vt, rawI32} triples. */
    private static java.util.List<int[]> updates(ByteBuffer b, int nodeId) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get();
            int id = b.getInt();
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort() & 0xFFFF;
                    int vt = b.get();
                    int val = 0;
                    if (vt == 1 || vt == 2 || vt == 3) val = b.getInt();
                    else if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else fail("bad vt " + vt);
                    if (id == nodeId) out.add(new int[]{prop, vt, val});
                }
            }
            else if (op == 3) { /* delete */ }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
            else fail("bad op " + op);
        }
        return out;
    }

    @Test
    void clearEncodesAsU32() {
        StateStore s = new StateStore();
        Node cv = s.create(WidgetType.CANVAS, null);
        Canvas.buffer(cv, 100, 60);
        Canvas.clear(cv, Color.rgb(0x10, 0x20, 0x30));
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        var ups = updates(b, cv.id());
        boolean foundClear = false;
        for (int[] u : ups) {
            if (u[0] == PropId.CANVAS_CLEAR) {
                assertEquals(2, u[1]);                 // VT_U32 (color)
                assertEquals(0xFF102030, u[2]);
                foundClear = true;
            }
            if (u[0] == PropId.CANVAS_BUFFER) assertEquals(5, u[1]); // VT_BLOB
        }
        assertTrue(foundClear);
    }

    @Test
    void exportEncodesAsStrAndSrcPrefix() {
        StateStore s = new StateStore();
        Node cv = s.create(WidgetType.CANVAS, null);
        Canvas.buffer(cv, 10, 10);
        Canvas.export(cv, "thumb");
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        // CREATE op
        assertEquals(1, b.get()); b.getInt(); b.getInt();
        assertEquals(40, b.getShort() & 0xFFFF);         // CANVAS wire type
        b.getInt();                                      // event mask
        // UPDATE op
        assertEquals(2, b.get());
        assertEquals(cv.id(), b.getInt());
        int n = b.getShort();
        boolean foundExport = false;
        for (int i = 0; i < n; i++) {
            int prop = b.getShort() & 0xFFFF;
            int vt = b.get();
            if (prop == PropId.CANVAS_EXPORT) {
                assertEquals(4, vt);                     // VT_STR
                int len = b.getShort();
                byte[] str = new byte[len];
                b.get(str);
                assertEquals("thumb", new String(str, java.nio.charset.StandardCharsets.UTF_8));
                foundExport = true;
            } else if (vt == 5) {
                int len = b.getInt(); b.position(b.position() + len);
            } else fail("unexpected vt " + vt);
        }
        assertTrue(foundExport);
        assertEquals("C:thumb", Canvas.src("thumb"));
    }

    @Test
    void helperGuards() {
        StateStore s = new StateStore();
        Node obj = s.create(WidgetType.OBJ, null);
        assertThrows(IllegalArgumentException.class, () -> Canvas.buffer(obj, 10, 10));
        Node cv = s.create(WidgetType.CANVAS, null);
        assertThrows(IllegalArgumentException.class, () -> Canvas.export(cv, ""));
        assertThrows(IllegalArgumentException.class, () -> Canvas.export(cv, "a:b"));
        assertThrows(IllegalArgumentException.class, () -> Canvas.export(cv, "a/b"));
        assertThrows(IllegalArgumentException.class, () -> Canvas.src(""));
        // unexport sends an empty STR
        Canvas.buffer(cv, 4, 4);
        Canvas.unexport(cv);
        assertEquals("", cv.get(PropId.CANVAS_EXPORT));
    }

    @Test
    void displayListReusesSameBlob() {
        // the CANVAS node takes the SAME DISPLAY_LIST prop as VECTOR
        StateStore s = new StateStore();
        Node cv = s.create(WidgetType.CANVAS, null);
        Canvas.buffer(cv, 50, 50);
        byte[] list = DisplayList.builder()
                .rect(0, 0, 50, 50, 0, Color.rgb(1, 2, 3), 0, null, null, 0, false)
                .build().bytes();
        cv.set(PropId.DISPLAY_LIST, list);
        assertEquals(21, PropId.DISPLAY_LIST);
        ByteBuffer b = s.collectDiff();
        assertNotNull(b);
        var ups = updates(b, cv.id());
        boolean foundList = false;
        for (int[] u : ups) if (u[0] == 21 && u[1] == 5) foundList = true;
        assertTrue(foundList);
    }
}