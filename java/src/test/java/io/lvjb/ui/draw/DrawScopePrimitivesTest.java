package io.lvjb.ui.draw;

import io.lvjb.runtime.DisplayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * lesson 138: DrawScope oval / points / sweep primitives + gradient stop sampling.
 * Pure Java (no native library): asserts the emitted DisplayList command stream.
 */
class DrawScopePrimitivesTest {

    private static DisplayList draw(java.util.function.Consumer<DrawScope> body) {
        DisplayList.Builder b = DisplayList.builder();
        DrawScope g = new DrawScope(b, new DrawScope.Size(200, 200));
        body.accept(g);
        return b.build();
    }

    private static int cmdCount(DisplayList dl) {
        byte[] by = dl.bytes();
        return (by[2] & 0xFF) | ((by[3] & 0xFF) << 8);
    }

    @Test
    void fillOvalUsesTrueArcsNotRect() {
        DisplayList oval = draw(g -> g.fillOval(20, 40, 120, 60, Brush.solid(0xFF0067C0)));
        DisplayList rect = draw(g -> g.fillRect(20, 40, 120, 60, Brush.solid(0xFF0067C0)));
        // oval = beginPath + moveTo + 2 arcTo + close + fill (6); rect = 4 commands.
        assertTrue(cmdCount(oval) > cmdCount(rect),
                "oval must emit arc commands beyond a rect: oval=" + cmdCount(oval) + " rect=" + cmdCount(rect));
        assertNotEquals(oval.contentHash(), rect.contentHash(), "oval and rect output must differ");
    }

    @Test
    void drawOvalEmitsStroke() {
        DisplayList fill = draw(g -> g.fillOval(10, 10, 80, 40, Brush.solid(0xFF112233)));
        DisplayList stroke = draw(g -> g.drawOval(10, 10, 80, 40, new Stroke(3f, 0xFF445566)));
        assertNotEquals(fill.contentHash(), stroke.contentHash(), "oval fill vs stroke must differ");
        assertTrue(cmdCount(stroke) >= 5, "stroked oval needs path + stroke ops");
    }

    @Test
    void drawPointsScalesWithCount() {
        float[] one = {50, 50};
        float[] three = {20, 20, 80, 40, 140, 120};
        DisplayList d1 = draw(g -> g.drawPoints(one, 1, 5f, Brush.solid(0xFFAA0000)));
        DisplayList d3 = draw(g -> g.drawPoints(three, 3, 5f, Brush.solid(0xFFAA0000)));
        assertTrue(cmdCount(d3) > cmdCount(d1), "3 points must emit more commands than 1");
        assertEquals(cmdCount(d3), cmdCount(d1) * 3, "each point is one filled circle");
    }

    @Test
    void fillSweepEmitsWedgeFan() {
        Brush.Sweep sw = (Brush.Sweep) Brush.sweep(100, 100, 0f,
                Brush.stop(0xFFFF0000, 0), Brush.stop(0xFF0000FF, 255));
        DisplayList dl = draw(g -> g.fillSweep(100, 100, 80, sw));
        // 72 pie wedges, each a filled arc path -> far more commands than a single fill.
        assertTrue(cmdCount(dl) > 100, "sweep must emit a wedge fan, cmds=" + cmdCount(dl));
    }

    @Test
    void sweepBrushRequiresTwoStops() {
        assertThrows(IllegalArgumentException.class,
                () -> Brush.sweep(0, 0, 0, Brush.stop(0xFF000000, 0)));
    }

    @Test
    void sweepRejectedByGenericPaint() {
        Brush.Sweep sw = (Brush.Sweep) Brush.sweep(0, 0, 0,
                Brush.stop(0xFFFF0000, 0), Brush.stop(0xFF0000FF, 255));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> draw(g -> g.fillCircle(50, 50, 20, sw)));
        assertTrue(e.getMessage().contains("fillSweep"), "must guide to fillSweep: " + e.getMessage());
    }

    @Test
    void sampleStopsEndpointsAndMidpoint() {
        DisplayList.Stop[] stops = {
                Brush.stop(0xFF000000, 0), Brush.stop(0xFFFFFFFF, 255)};
        assertEquals(0xFF000000, DrawScope.sampleStops(stops, 0f), "t=0 -> first stop");
        assertEquals(0xFFFFFFFF, DrawScope.sampleStops(stops, 1f), "t=1 -> last stop");
        int mid = DrawScope.sampleStops(stops, 0.5f);
        assertEquals(0xFF808080, mid, "midpoint lerp black->white: frac round(127.5)=128=0x80: " + Integer.toHexString(mid));
    }

    @Test
    void sampleStopsClampsOutOfRange() {
        DisplayList.Stop[] stops = {
                Brush.stop(0xFF102030, 64), Brush.stop(0xFF405060, 192)};
        assertEquals(0xFF102030, DrawScope.sampleStops(stops, 0f), "below first frac clamps");
        assertEquals(0xFF405060, DrawScope.sampleStops(stops, 1f), "above last frac clamps");
    }

    // ---- lesson 140: withLayer group opacity ------------------------------

    @Test
    void withLayerEmitsClipWithAlpha() {
        DisplayList dl = draw(g -> g.withLayer(128, 10, 10, 80, 60,
                () -> g.fillRect(10, 10, 80, 60, Brush.solid(0xFFE05038))));
        byte[] by = dl.bytes();
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(by).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.getShort(); b.getShort();                      // schema + cmd count
        assertEquals(10, b.get());                       // CLIP_BEGIN opens the layer
        b.position(b.position() + 16);                   // x,y,w,h
        assertEquals(0, b.getInt());                     // sharp corners
        assertEquals(128, b.getInt());                   // group opacity
        assertEquals(11, by[by.length - 1]);             // CLIP_END closes it
    }

    @Test
    void withLayerClosesOnThrow() {
        DisplayList.Builder b = DisplayList.builder();
        DrawScope g = new DrawScope(b, new DrawScope.Size(200, 200));
        assertThrows(RuntimeException.class, () ->
                g.withLayer(128, 0, 0, 50, 50, () -> { throw new RuntimeException("boom"); }));
        assertDoesNotThrow(b::build, "clip must be balanced even when the body throws");
    }

    @Test
    void withLayerAlphaChangesOutput() {
        DisplayList opaque = draw(g -> g.withLayer(255, 0, 0, 60, 30,
                () -> g.fillRect(0, 0, 60, 30, Brush.solid(0xFF102030))));
        DisplayList translucent = draw(g -> g.withLayer(128, 0, 0, 60, 30,
                () -> g.fillRect(0, 0, 60, 30, Brush.solid(0xFF102030))));
        assertNotEquals(opaque.contentHash(), translucent.contentHash(),
                "group opacity must change the display list");
    }
}
