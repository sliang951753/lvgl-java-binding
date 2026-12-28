package io.lvjb.demo.paint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable vector drawing model for {@code Win11PaintApp}.
 * Every shape is a pure value object rendered onto LVGL's vector
 * {@link io.lvjb.ui.draw.DrawScope}.
 */
public final class PaintModel {

    private PaintModel() {}

    public enum Tool {
        BRUSH("Brush"),
        MARKER("Marker"),
        ERASER("Eraser"),
        LINE("Line"),
        RECT("Rect"),
        ROUND_RECT("Round"),
        CIRCLE("Circle"),
        TRIANGLE("Tri"),
        STAR("Star"),
        BUCKET("Fill Bg");

        public final String label;
        Tool(String label) { this.label = label; }
    }

    public enum FillStyle {
        OUTLINE("Outline"),
        SOLID("Solid"),
        GRADIENT("Gradient");

        public final String label;
        FillStyle(String label) { this.label = label; }
    }

    /** Immutable committed or in-progress vector item. */
    public static final class ShapeItem {
        public final Tool tool;
        public final int primaryColor;
        public final int secondaryColor;
        public final float strokeWidth;
        public final FillStyle fillStyle;
        public final boolean dashed;
        public final float x1, y1, x2, y2;
        /** For BRUSH / MARKER / ERASER: interleaved [x0, y0, x1, y1, ...]. */
        public final float[] points;
        public final int pointCount; // number of (x,y) pairs

        public ShapeItem(Tool tool, int primaryColor, int secondaryColor,
                         float strokeWidth, FillStyle fillStyle, boolean dashed,
                         float x1, float y1, float x2, float y2,
                         float[] points, int pointCount) {
            this.tool = tool;
            this.primaryColor = primaryColor;
            this.secondaryColor = secondaryColor;
            this.strokeWidth = strokeWidth;
            this.fillStyle = fillStyle;
            this.dashed = dashed;
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
            this.points = points;
            this.pointCount = pointCount;
        }

        public static ShapeItem freehand(Tool tool, int color, float width, boolean dashed,
                                         float[] pts, int count) {
            return new ShapeItem(tool, color, color, width, FillStyle.OUTLINE, dashed,
                    0, 0, 0, 0, pts, count);
        }

        public static ShapeItem geometry(Tool tool, int primary, int secondary,
                                         float width, FillStyle fill, boolean dashed,
                                         float x1, float y1, float x2, float y2) {
            return new ShapeItem(tool, primary, secondary, width, fill, dashed,
                    x1, y1, x2, y2, null, 0);
        }
    }

    /**
     * Immutable document snapshot read inside {@code CanvasEl.dynamicLayer}
     * (draw-phase isolated State so drawing at 60fps triggers 0 root reconciles).
     */
    public static final class DrawingDoc {
        public final List<ShapeItem> shapes;
        public final ShapeItem preview;        // nullable live stroke/shape being dragged
        public final int canvasBg;
        public final boolean showGrid;
        public final float cursorX, cursorY;   // < 0 when not pressing
        public final float cursorRadius;
        public final int revision;

        public DrawingDoc(List<ShapeItem> shapes, ShapeItem preview, int canvasBg,
                          boolean showGrid, float cursorX, float cursorY,
                          float cursorRadius, int revision) {
            this.shapes = Collections.unmodifiableList(shapes);
            this.preview = preview;
            this.canvasBg = canvasBg;
            this.showGrid = showGrid;
            this.cursorX = cursorX;
            this.cursorY = cursorY;
            this.cursorRadius = cursorRadius;
            this.revision = revision;
        }

        public static DrawingDoc empty() {
            return new DrawingDoc(Collections.emptyList(), null, 0xFFFFFFFF, true, -1, -1, 4, 0);
        }

        public DrawingDoc withPreview(ShapeItem p, float cx, float cy, float cr) {
            return new DrawingDoc(shapes, p, canvasBg, showGrid, cx, cy, cr, revision + 1);
        }

        public DrawingDoc commitShape(ShapeItem item) {
            List<ShapeItem> next = new ArrayList<>(shapes.size() + 1);
            next.addAll(shapes);
            next.add(item);
            return new DrawingDoc(next, null, canvasBg, showGrid, -1, -1, cursorRadius, revision + 1);
        }

        public DrawingDoc withShapes(List<ShapeItem> nextShapes) {
            return new DrawingDoc(nextShapes, null, canvasBg, showGrid, -1, -1, cursorRadius, revision + 1);
        }

        public DrawingDoc withCanvasBg(int argb) {
            return new DrawingDoc(shapes, preview, argb, showGrid, cursorX, cursorY, cursorRadius, revision + 1);
        }

        public DrawingDoc withShowGrid(boolean grid) {
            return new DrawingDoc(shapes, preview, canvasBg, grid, cursorX, cursorY, cursorRadius, revision + 1);
        }
    }

    /** Sample vector artwork demonstrating gradients, stars, curves, dashed strokes, and shapes. */
    public static List<ShapeItem> sampleArtwork(float w, float h) {
        List<ShapeItem> list = new ArrayList<>();
        // Gradient sky backdrop card
        list.add(ShapeItem.geometry(Tool.ROUND_RECT, 0xFF0EA5E9, 0xFF6366F1, 2,
                FillStyle.GRADIENT, false, w * 0.06f, h * 0.08f, w * 0.94f, h * 0.62f));
        // Sun (radial gradient circle)
        list.add(ShapeItem.geometry(Tool.CIRCLE, 0xFFFDE047, 0xFFF97316, 2,
                FillStyle.GRADIENT, false, w * 0.72f, h * 0.14f, w * 0.86f, h * 0.38f));
        // Mountains (filled triangles)
        list.add(ShapeItem.geometry(Tool.TRIANGLE, 0xFF1E293B, 0xFF334155, 2,
                FillStyle.SOLID, false, w * 0.08f, h * 0.62f, w * 0.44f, h * 0.28f));
        list.add(ShapeItem.geometry(Tool.TRIANGLE, 0xFF334155, 0xFF475569, 2,
                FillStyle.SOLID, false, w * 0.30f, h * 0.62f, w * 0.68f, h * 0.22f));
        // Golden 5-point star
        list.add(ShapeItem.geometry(Tool.STAR, 0xFFFACC15, 0xFFEA580C, 3,
                FillStyle.GRADIENT, false, w * 0.15f, h * 0.14f, w * 0.27f, h * 0.34f));
        // Dashed horizon accent line
        list.add(ShapeItem.geometry(Tool.LINE, 0xFF0F172A, 0xFF0F172A, 3,
                FillStyle.OUTLINE, true, w * 0.06f, h * 0.68f, w * 0.94f, h * 0.68f));
        // Smooth freehand sine ribbon across the bottom
        int segs = 40;
        float[] wave = new float[segs * 2];
        for (int i = 0; i < segs; i++) {
            float t = (float) i / (segs - 1);
            wave[i * 2] = w * (0.08f + 0.84f * t);
            wave[i * 2 + 1] = h * 0.80f + (float) Math.sin(t * Math.PI * 4.0) * (h * 0.07f);
        }
        list.add(ShapeItem.freehand(Tool.BRUSH, 0xFF0078D4, 6f, false, wave, segs));
        // Translucent highlighter swoosh
        float[] hi = new float[segs * 2];
        for (int i = 0; i < segs; i++) {
            float t = (float) i / (segs - 1);
            hi[i * 2] = w * (0.12f + 0.76f * t);
            hi[i * 2 + 1] = h * 0.84f + (float) Math.cos(t * Math.PI * 3.0) * (h * 0.05f);
        }
        list.add(ShapeItem.freehand(Tool.MARKER, 0xFF10B981, 14f, false, hi, segs));
        return list;
    }
}
