package io.lvjb.ui;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Chart primitives batch 1: TRIANGLE per-stop opacity gradients
 * (wire dirs 5/6, append-only). The SwiftUI LinearGradient /
 * Compose Brush.verticalGradient shape — each stop carries its own
 * alpha, unlike the legacy 2-stop form (both LV_OPA_COVER).
 */
class TriangleStopsTest {

    private static ByteBuffer body(DisplayList dl) {
        return ByteBuffer.wrap(dl.bytes()).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void verStopsWireShape() {
        DisplayList dl = DisplayList.builder()
                .triangleStops(0, 0, 10, 10, 0, 10, Color.of(0xFF000000),
                        DisplayList.Builder.TRI_GRAD_VER_STOPS,
                        new DisplayList.Stop[]{
                                new DisplayList.Stop(Color.of(0xFF2196F3), 0),
                                new DisplayList.Stop(Color.of(0x002196F3), 255)})
                .build();
        ByteBuffer b = body(dl);
        assertEquals(1, b.getShort(0));            // ver
        assertEquals(1, b.getShort(2));            // 1 cmd
        assertEquals(24, b.get(4) & 0xFF);         // CMD_TRIANGLE
        b.position(4 + 1 + 24);                    // skip 6 f32
        assertEquals(0xFF000000, b.getInt());      // base color
        assertEquals(5, b.get() & 0xFF);           // VER_STOPS
        assertEquals(0, b.getInt());               // argb2 unused
        assertEquals(2, b.get() & 0xFF);           // stop count
        assertEquals(0xFF2196F3, b.getInt());      // stop0: opa 255
        assertEquals(0, b.get() & 0xFF);
        assertEquals(0x002196F3, b.getInt());      // stop1: opa 0  <-- the point
        assertEquals(255, b.get() & 0xFF);
        assertFalse(b.hasRemaining());
    }

    @Test
    void horStopsDir() {
        DisplayList dl = DisplayList.builder()
                .triangleStops(0, 0, 10, 0, 0, 10, Color.of(0xFF000000),
                        DisplayList.Builder.TRI_GRAD_HOR_STOPS,
                        new DisplayList.Stop[]{
                                new DisplayList.Stop(Color.of(0xFFE05038), 0),
                                new DisplayList.Stop(Color.of(0x00E05038), 255)})
                .build();
        ByteBuffer b = body(dl);
        b.position(4 + 1 + 24 + 4);
        assertEquals(6, b.get() & 0xFF);
    }

    @Test
    void legacyTwoStopFormUnchanged() {
        // byte-exact regression: the old form must not grow a stops tail
        DisplayList dl = DisplayList.builder()
                .triangle(1, 2, 3, 4, 5, 6, Color.of(0xFFFF0000), 1, Color.of(0xFF0000FF))
                .build();
        assertEquals(4 + 1 + 24 + 4 + 1 + 4, dl.size());
    }

    @Test
    void validation() {
        DisplayList.Builder b = DisplayList.builder();
        DisplayList.Stop[] two = {
                new DisplayList.Stop(Color.of(0xFF000000), 0),
                new DisplayList.Stop(Color.of(0xFF000000), 255)};
        assertThrows(IllegalArgumentException.class, () ->
                b.triangleStops(0, 0, 1, 1, 0, 1, Color.of(0xFF000000), 1, two));
        assertThrows(IllegalArgumentException.class, () ->
                b.triangleStops(0, 0, 1, 1, 0, 1, Color.of(0xFF000000), 3, two));
        assertThrows(IllegalArgumentException.class, () ->
                b.triangleStops(0, 0, 1, 1, 0, 1, Color.of(0xFF000000), 5,
                        new DisplayList.Stop[]{two[0]}));
        assertThrows(IllegalArgumentException.class, () ->
                b.triangleStops(0, 0, 1, 1, 0, 1, Color.of(0xFF000000), 5, null));
    }

    @Test
    void drawScopeFillTrianglePassthrough() {
        DisplayList.Builder b = DisplayList.builder();
        io.lvjb.ui.draw.DrawScope scope =
                new io.lvjb.ui.draw.DrawScope(b, new io.lvjb.ui.draw.DrawScope.Size(100, 100));
        scope.fillTriangle(0, 0, 50, 50, 0, 50,
                DisplayList.Builder.TRI_GRAD_VER_STOPS,
                new DisplayList.Stop(Color.of(0x802196F3), 0),
                new DisplayList.Stop(Color.of(0x002196F3), 255));
        DisplayList dl = b.build();
        ByteBuffer buf = body(dl);
        buf.position(4 + 1 + 24 + 4);
        assertEquals(5, buf.get() & 0xFF);
        buf.getInt();                              // argb2
        assertEquals(2, buf.get() & 0xFF);
        assertEquals(0x802196F3, buf.getInt());    // per-stop alpha survives
    }
}