package io.lvjb.demo.paint;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Immutable V2 vector drawing model for {@code Win11PaintApp}.
 * Supports 13 primitives, editable multi-node Polyline/Polygon/Bezier paths,
 * 2-step Arc with dotted guide circle, direct Sector angle handles,
 * 8 industrial fill patterns (2..9), true vector Text, rotation, opacity, and blend modes.
 */
public final class PaintModel {

    public static final int DEFAULT_CANVAS_W = 1060;
    public static final int DEFAULT_CANVAS_H = 548;

    private PaintModel() {}

    public enum Tool {
        SELECT("Select"),
        HAND("Hand"),
        BRUSH("Brush"),
        MARKER("Marker"),
        ERASER("Eraser"),
        BUCKET("Fill Bg"),
        TEXT("Text"),
        // Lines & Curves popup
        LINE("Line"),
        POLYLINE("Polyline"),
        BEZIER("Bezier"),
        ARC("Arc"),
        // Shapes popup (Basic Shapes + Polygons)
        RECT("Rect"),
        ROUND_RECT("Round"),
        CIRCLE("Circle"),
        ELLIPSE("Ellipse"),
        SECTOR("Sector"),
        TRIANGLE("Triangle"),
        POLYGON("Polygon"),
        REGULAR_POLY("Regular Poly"),
        STAR("Star");

        public final String label;
        Tool(String label) { this.label = label; }

        public boolean isCurve() {
            return this == LINE || this == POLYLINE || this == BEZIER || this == ARC;
        }

        public boolean isShape() {
            return this == RECT || this == ROUND_RECT || this == CIRCLE
                    || this == ELLIPSE || this == SECTOR
                    || this == TRIANGLE || this == POLYGON
                    || this == REGULAR_POLY || this == STAR;
        }

        public boolean isNodeEditable() {
            return this == POLYLINE || this == POLYGON || this == BEZIER;
        }
    }

    public enum FillStyle {
        NONE("None"),
        SOLID("Solid"),
        GRADIENT("Gradient"),
        PATTERN("Pattern"),
        SWEEP("Sweep");

        public final String label;
        FillStyle(String label) { this.label = label; }
    }

    /** 8 Fill Patterns (2..9) matching the user's pattern specification (0=None, 1=Solid). */
    public enum PatternType {
        DENSITY_75("2: 75%"),
        DENSITY_50("3: 50%"),
        THIN_VERTICAL("4: Vertical"),
        THIN_HORIZONTAL("5: Horizontal"),
        DOWN_DIAGONAL("6: Down Diag"),
        UP_DIAGONAL("7: Up Diag"),
        SMALL_CHECKER("8: Sm Checker"),
        LARGE_CHECKER("9: Lg Checker");

        public final String label;
        PatternType(String label) { this.label = label; }
    }

    public enum StrokeStyle {
        SOLID("Solid"),
        DASHED("Dashed"),
        DOTTED("Dotted"),
        NONE("None");

        public final String label;
        StrokeStyle(String label) { this.label = label; }
    }

    public enum BlendMode {
        NORMAL("Normal"),
        MULTIPLY("Multiply"),
        SCREEN("Screen"),
        ADDITIVE("Additive"),
        SUBTRACTIVE("Subtractive");

        public final String label;
        BlendMode(String label) { this.label = label; }
    }

    public enum GalleryPreset {
        FLUENT_HEX("Fluent V2 Showcase", "Rotated hexagon with upward diagonal hatch", 0xFF0067C0, 0xFF60CDFF),
        SUNSET("Mountain Sunset", "Gradient sky, sun, peaks & ribbon", 0xFF0EA5E9, 0xFFF97316),
        BAUHAUS("Bauhaus Geometry", "Patterns, sector, dashed line & star", 0xFF0067C0, 0xFFEF4444),
        AURORA("Fluent Aurora", "Soft radial orbs, regular polygons & text", 0xFF6366F1, 0xFF14B8A6);

        public final String title;
        public final String subtitle;
        public final int accentA;
        public final int accentB;

        GalleryPreset(String title, String subtitle, int accentA, int accentB) {
            this.title = title;
            this.subtitle = subtitle;
            this.accentA = accentA;
            this.accentB = accentB;
        }
    }

    /** Immutable committed or in-progress vector item. */
    public static final class ShapeItem {
        public final Tool tool;
        public final int strokeColor;
        public final int fillColor;
        public final float strokeWidth;
        public final FillStyle fillStyle;
        public final PatternType patternType;
        public final StrokeStyle strokeStyle;
        public final int opacityPct;     // 0..100
        public final BlendMode blendMode;
        public final float rotationDeg;  // degrees clockwise around bbox center
        public final int sides;          // REGULAR_POLY (3..12)
        public final float startDeg;     // ARC / SECTOR start angle in degrees
        public final float sweepDeg;     // ARC / SECTOR sweep angle in degrees
        public final float cornerRadius; // ROUND_RECT (0..64)
        public final String textContent; // TEXT
        public final int fontSize;       // TEXT (12..96)
        public final int textAlign;      // 0=LEFT, 1=CENTER, 2=RIGHT
        public final float x1, y1, x2, y2;
        /** For BRUSH / MARKER / POLYLINE / POLYGON / BEZIER: interleaved [x0, y0, ...]. */
        public final float[] points;
        public final int pointCount;
        /** Stroke end-cap / corner-join (lesson 137); default ROUND. */
        public final io.lvjb.ui.draw.Stroke.Cap cap;
        public final io.lvjb.ui.draw.Stroke.Join join;
        /** Linear-gradient direction in degrees; NaN = auto bbox diagonal (lesson 137). */
        public final float gradientDeg;
        /** Owning layer id (lesson 141); 0 = default base layer. */
        public final int layerId;

        public ShapeItem(Tool tool, int strokeColor, int fillColor,
                         float strokeWidth, FillStyle fillStyle, PatternType patternType,
                         StrokeStyle strokeStyle, int opacityPct, BlendMode blendMode,
                         float rotationDeg, int sides, float startDeg, float sweepDeg,
                         float cornerRadius, String textContent, int fontSize, int textAlign,
                         float x1, float y1, float x2, float y2,
                         float[] points, int pointCount) {
            this(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType, strokeStyle,
                    opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg, cornerRadius,
                    textContent, fontSize, textAlign, x1, y1, x2, y2, points, pointCount,
                    io.lvjb.ui.draw.Stroke.Cap.ROUND, io.lvjb.ui.draw.Stroke.Join.ROUND, Float.NaN, 0);
        }

        /** Canonical constructor incl. stroke cap/join + gradient direction (lesson 137).
         *  gradientDeg NaN = auto bbox-diagonal linear gradient. */
        public ShapeItem(Tool tool, int strokeColor, int fillColor,
                         float strokeWidth, FillStyle fillStyle, PatternType patternType,
                         StrokeStyle strokeStyle, int opacityPct, BlendMode blendMode,
                         float rotationDeg, int sides, float startDeg, float sweepDeg,
                         float cornerRadius, String textContent, int fontSize, int textAlign,
                         float x1, float y1, float x2, float y2,
                         float[] points, int pointCount,
                         io.lvjb.ui.draw.Stroke.Cap cap, io.lvjb.ui.draw.Stroke.Join join,
                         float gradientDeg, int layerId) {
            this.tool = tool;
            this.strokeColor = strokeColor;
            this.fillColor = fillColor;
            this.strokeWidth = strokeWidth;
            this.fillStyle = fillStyle;
            this.patternType = patternType != null ? patternType : PatternType.UP_DIAGONAL;
            this.strokeStyle = strokeStyle;
            this.opacityPct = Math.max(0, Math.min(100, opacityPct));
            this.blendMode = blendMode != null ? blendMode : BlendMode.NORMAL;
            this.rotationDeg = rotationDeg;
            this.sides = Math.max(3, Math.min(12, sides));
            this.startDeg = startDeg;
            this.sweepDeg = Math.max(10f, Math.min(355f, sweepDeg));
            this.cornerRadius = Math.max(0f, Math.min(64f, cornerRadius));
            this.textContent = textContent != null ? textContent : "Vector Text";
            this.fontSize = Math.max(12, Math.min(96, fontSize));
            this.textAlign = Math.max(0, Math.min(2, textAlign));
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
            this.points = points;
            this.pointCount = pointCount;
            this.cap = cap != null ? cap : io.lvjb.ui.draw.Stroke.Cap.ROUND;
            this.join = join != null ? join : io.lvjb.ui.draw.Stroke.Join.ROUND;
            this.gradientDeg = gradientDeg;
            this.layerId = layerId;
        }

        public static ShapeItem freehand(Tool tool, int color, float width, StrokeStyle strokeStyle,
                                         int opacityPct, float[] pts, int count) {
            return new ShapeItem(tool, color, color, width, FillStyle.NONE, PatternType.UP_DIAGONAL,
                    strokeStyle, opacityPct, BlendMode.NORMAL, 0f, 6, -90f, 270f, 14f, null, 24, 0,
                    0, 0, 0, 0, pts, count);
        }

        public static ShapeItem nodePath(Tool tool, int strokeCol, int fillCol, float width,
                                         FillStyle fill, PatternType pat, StrokeStyle strokeStyle,
                                         int opacityPct, BlendMode blend, float[] pts, int count) {
            return new ShapeItem(tool, strokeCol, fillCol, width, fill, pat, strokeStyle,
                    opacityPct, blend, 0f, 6, -90f, 270f, 14f, null, 24, 0,
                    0, 0, 0, 0, pts, count);
        }

        public static ShapeItem geometry(Tool tool, int strokeColor, int fillColor,
                                         float width, FillStyle fill, PatternType pattern,
                                         StrokeStyle strokeStyle, int opacityPct, BlendMode blend,
                                         float rotationDeg, int sides, float startDeg, float sweepDeg,
                                         float cornerRadius, float x1, float y1, float x2, float y2) {
            return new ShapeItem(tool, strokeColor, fillColor, width, fill, pattern, strokeStyle,
                    opacityPct, blend, rotationDeg, sides, startDeg, sweepDeg, cornerRadius, null, 24, 0,
                    x1, y1, x2, y2, null, 0);
        }

        public static ShapeItem textBox(String content, int fontSize, int textAlign,
                                        int color, int opacityPct, float x, float y) {
            String safe = (content == null || content.isEmpty()) ? "Vector Text" : content;
            float w = Math.max(80f, safe.length() * (fontSize * 0.58f) + 20f);
            float h = Math.max(28f, fontSize * 1.35f);
            return new ShapeItem(Tool.TEXT, color, color, 2f, FillStyle.SOLID, PatternType.UP_DIAGONAL,
                    StrokeStyle.NONE, opacityPct, BlendMode.NORMAL, 0f, 6, -90f, 270f, 0f,
                    safe, fontSize, textAlign, x, y, x + w, y + h, null, 0);
        }

        public float[] bounds() {
            if (points != null && pointCount > 0) {
                float minX = points[0], maxX = points[0];
                float minY = points[1], maxY = points[1];
                for (int i = 1; i < pointCount; i++) {
                    float px = points[i * 2], py = points[i * 2 + 1];
                    if (px < minX) minX = px;
                    if (px > maxX) maxX = px;
                    if (py < minY) minY = py;
                    if (py > maxY) maxY = py;
                }
                float pad = Math.max(4f, strokeWidth * 0.5f);
                return new float[]{ minX - pad, minY - pad, maxX + pad, maxY + pad };
            }
            if (tool == Tool.CIRCLE || tool == Tool.ARC) {
                float cx = (x1 + x2) * 0.5f, cy = (y1 + y2) * 0.5f;
                float r = Math.max(8f, (float) Math.hypot((x2 - x1) * 0.5f, (y2 - y1) * 0.5f));
                return new float[]{ cx - r, cy - r, cx + r, cy + r };
            }
            if (tool == Tool.STAR || tool == Tool.REGULAR_POLY) {
                float cx = (x1 + x2) * 0.5f, cy = (y1 + y2) * 0.5f;
                float rx = Math.max(8f, Math.abs(x2 - x1) * 0.5f);
                float ry = Math.max(8f, Math.abs(y2 - y1) * 0.5f);
                return new float[]{ cx - rx, cy - ry, cx + rx, cy + ry };
            }
            return new float[]{
                    Math.min(x1, x2), Math.min(y1, y2),
                    Math.max(x1, x2), Math.max(y1, y2)
            };
        }

        public ShapeItem translated(float dx, float dy) {
            if (points != null && pointCount > 0) {
                float[] moved = new float[pointCount * 2];
                for (int i = 0; i < pointCount; i++) {
                    moved[i * 2] = points[i * 2] + dx;
                    moved[i * 2 + 1] = points[i * 2 + 1] + dy;
                }
                return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                        strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                        cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, moved, pointCount, cap, join, gradientDeg, layerId);
            }
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                    cornerRadius, textContent, fontSize, textAlign,
                    x1 + dx, y1 + dy, x2 + dx, y2 + dy, null, 0, cap, join, gradientDeg, layerId);
        }

        public ShapeItem resized(float oldMinX, float oldMinY, float oldMaxX, float oldMaxY,
                                 float newMinX, float newMinY, float newMaxX, float newMaxY) {
            float oldW = Math.max(1f, oldMaxX - oldMinX);
            float oldH = Math.max(1f, oldMaxY - oldMinY);
            float newW = Math.max(12f, newMaxX - newMinX);
            float newH = Math.max(12f, newMaxY - newMinY);

            if (points != null && pointCount > 0) {
                float[] scaled = new float[pointCount * 2];
                for (int i = 0; i < pointCount; i++) {
                    float tx = (points[i * 2] - oldMinX) / oldW;
                    float ty = (points[i * 2 + 1] - oldMinY) / oldH;
                    scaled[i * 2] = newMinX + tx * newW;
                    scaled[i * 2 + 1] = newMinY + ty * newH;
                }
                return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                        strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                        cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, scaled, pointCount, cap, join, gradientDeg, layerId);
            }
            if (tool == Tool.CIRCLE || tool == Tool.ARC) {
                float cx = (newMinX + newMaxX) * 0.5f;
                float cy = (newMinY + newMaxY) * 0.5f;
                float r = Math.min(newW, newH) * 0.5f;
                return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                        strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                        cornerRadius, textContent, fontSize, textAlign, cx - r, cy, cx + r, cy, null, 0, cap, join, gradientDeg, layerId);
            }
            float tx1 = (x1 - oldMinX) / oldW, ty1 = (y1 - oldMinY) / oldH;
            float tx2 = (x2 - oldMinX) / oldW, ty2 = (y2 - oldMinY) / oldH;
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                    cornerRadius, textContent, fontSize, textAlign,
                    newMinX + tx1 * newW, newMinY + ty1 * newH,
                    newMinX + tx2 * newW, newMinY + ty2 * newH, null, 0, cap, join, gradientDeg, layerId);
        }

        /** Move a single vertex or Bezier control point (Issues #7, #8, #12). */
        public ShapeItem withNodeMoved(int nodeIdx, float nx, float ny) {
            if (points == null || nodeIdx < 0 || nodeIdx >= pointCount) return this;
            float[] copy = Arrays.copyOf(points, pointCount * 2);
            copy[nodeIdx * 2] = nx;
            copy[nodeIdx * 2 + 1] = ny;
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                    cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, copy, pointCount, cap, join, gradientDeg, layerId);
        }

        /** Direct start/sweep angle update for Sector & Arc handles (Issues #9, #11). */
        public ShapeItem withArcAngles(float newStartDeg, float newSweepDeg) {
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, rotationDeg, sides, newStartDeg, newSweepDeg,
                    cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, points, pointCount, cap, join, gradientDeg, layerId);
        }

        public ShapeItem withRotation(float deg) {
            float norm = ((deg % 360f) + 360f) % 360f;
            if (norm > 180f) norm -= 360f;
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, Math.round(norm), sides, startDeg, sweepDeg,
                    cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, points, pointCount, cap, join, gradientDeg, layerId);
        }

        /** Stroke cap/join copy (lesson 137). */
        public ShapeItem withCapJoin(io.lvjb.ui.draw.Stroke.Cap newCap, io.lvjb.ui.draw.Stroke.Join newJoin) {
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                    cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, points, pointCount,
                    newCap, newJoin, gradientDeg, layerId);
        }

        /** Linear-gradient direction copy (lesson 137); NaN = auto bbox diagonal. */
        public ShapeItem withGradientDeg(float deg) {
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                    cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, points, pointCount,
                    cap, join, deg, layerId);
        }

        /** Owning-layer copy (lesson 141). */
        public ShapeItem withLayer(int newLayerId) {
            return new ShapeItem(tool, strokeColor, fillColor, strokeWidth, fillStyle, patternType,
                    strokeStyle, opacityPct, blendMode, rotationDeg, sides, startDeg, sweepDeg,
                    cornerRadius, textContent, fontSize, textAlign, x1, y1, x2, y2, points, pointCount,
                    cap, join, gradientDeg, newLayerId);
        }

        public ShapeItem withStyle(int strokeCol, int fillCol, float width,
                                   FillStyle fill, PatternType pat, StrokeStyle stroke,
                                   int opacity, BlendMode blend, int polySides, float sweep,
                                   float radius, String txt, int fSize, int align) {
            float nx2 = x2, ny2 = y2;
            if (tool == Tool.TEXT) {
                String safe = (txt == null || txt.isEmpty()) ? "Vector Text" : txt;
                float minX = Math.min(x1, x2), minY = Math.min(y1, y2);
                nx2 = minX + Math.max(80f, safe.length() * (fSize * 0.58f) + 20f);
                ny2 = minY + Math.max(28f, fSize * 1.35f);
                return new ShapeItem(tool, strokeCol, fillCol, width, fill, pat, stroke,
                        opacity, blend, rotationDeg, polySides, startDeg, sweep, radius,
                        safe, fSize, align, minX, minY, nx2, ny2, points, pointCount, cap, join, gradientDeg, layerId);
            }
            return new ShapeItem(tool, strokeCol, fillCol, width, fill, pat, stroke,
                    opacity, blend, rotationDeg, polySides, startDeg, sweep, radius,
                    txt, fSize, align, x1, y1, nx2, ny2, points, pointCount, cap, join, gradientDeg, layerId);
        }

        public boolean intersectsRect(float rx1, float ry1, float rx2, float ry2) {
            float[] b = bounds();
            float minX = Math.min(rx1, rx2), maxX = Math.max(rx1, rx2);
            float minY = Math.min(ry1, ry2), maxY = Math.max(ry1, ry2);
            return b[2] >= minX && b[0] <= maxX && b[3] >= minY && b[1] <= maxY;
        }

        public boolean contains(float px, float py) {
            float[] b = bounds();
            float cx = (b[0] + b[2]) * 0.5f, cy = (b[1] + b[3]) * 0.5f;
            float lx = px, ly = py;
            if (Math.abs(rotationDeg) > 0.1f) {
                double rad = Math.toRadians(-rotationDeg);
                float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
                float dx = px - cx, dy = py - cy;
                lx = cx + dx * cos - dy * sin;
                ly = cy + dx * sin + dy * cos;
            }
            if (tool == Tool.POLYLINE && points != null && pointCount >= 2) {
                float tol = Math.max(10f, strokeWidth * 0.8f);
                for (int i = 0; i < pointCount - 1; i++) {
                    if (distToSegment(lx, ly, points[i * 2], points[i * 2 + 1],
                            points[(i + 1) * 2], points[(i + 1) * 2 + 1]) <= tol) return true;
                }
                return false;
            }
            if ((tool == Tool.BRUSH || tool == Tool.MARKER) && points != null && pointCount > 0) {
                float hitR = Math.max(10f, strokeWidth * 0.75f);
                float hitR2 = hitR * hitR;
                for (int i = 0; i < pointCount; i++) {
                    float dx = lx - points[i * 2], dy = ly - points[i * 2 + 1];
                    if (dx * dx + dy * dy <= hitR2) return true;
                }
                return false;
            }
            if (tool == Tool.LINE) {
                return distToSegment(lx, ly, x1, y1, x2, y2) <= Math.max(10f, strokeWidth * 0.75f);
            }
            float pad = Math.max(6f, strokeWidth * 0.5f);
            return lx >= b[0] - pad && lx <= b[2] + pad && ly >= b[1] - pad && ly <= b[3] + pad;
        }

        public int sampleColor() {
            if (tool.isShape() && fillStyle != FillStyle.NONE) return fillColor;
            return strokeColor;
        }
    }

    /** Immutable paint layer (lesson 141). Shapes reference a layer via ShapeItem.layerId;
     *  the ordered layers list defines bottom-to-top compositing order. */
    public static final class Layer {
        public final int id;
        public final String name;
        public final boolean visible;
        public final int opacityPct;       // 0..100 group opacity
        public final BlendMode blendMode;
        public Layer(int id, String name, boolean visible, int opacityPct, BlendMode blendMode) {
            this.id = id;
            this.name = (name == null || name.isEmpty()) ? ("Layer " + (id + 1)) : name;
            this.visible = visible;
            this.opacityPct = Math.max(0, Math.min(100, opacityPct));
            this.blendMode = blendMode != null ? blendMode : BlendMode.NORMAL;
        }
        public static Layer base() { return new Layer(0, "Layer 1", true, 100, BlendMode.NORMAL); }
        public Layer withName(String n) { return new Layer(id, n, visible, opacityPct, blendMode); }
        public Layer withVisible(boolean v) { return new Layer(id, name, v, opacityPct, blendMode); }
        public Layer withOpacity(int pct) { return new Layer(id, name, visible, pct, blendMode); }
        public Layer withBlend(BlendMode b) { return new Layer(id, name, visible, opacityPct, b); }
    }

    /** Immutable document snapshot read inside CanvasEl draw lambda (C4b fast path). */
    public static final class DrawingDoc {
        public final List<ShapeItem> shapes;
        public final ShapeItem preview;
        public final int selectedIndex;
        public final int[] multiSelected;
        public final float[] marqueeRect;
        /** Nullable [cx, cy, r, startDeg (NaN if not picked)] for 2-step Arc dotted circle guide. */
        public final float[] arcGuide;
        public final int canvasBg;
        public final boolean showGrid;
        public final float cursorX, cursorY;
        public final float cursorRadius;
        public final boolean rotatingLive;
        public final int revision;
        /** Ordered bottom-to-top layers (lesson 141); never empty (base layer always present). */
        public final List<Layer> layers;
        public final int activeLayerId;

        public DrawingDoc(List<ShapeItem> shapes, ShapeItem preview, int selectedIndex,
                          int[] multiSelected, float[] marqueeRect, float[] arcGuide,
                          int canvasBg, boolean showGrid, float cursorX, float cursorY,
                          float cursorRadius, boolean rotatingLive,
                          List<Layer> layers, int activeLayerId, int revision) {
            this.shapes = Collections.unmodifiableList(shapes);
            this.preview = preview;
            this.selectedIndex = (selectedIndex >= 0 && selectedIndex < shapes.size()) ? selectedIndex : -1;
            this.multiSelected = multiSelected;
            this.marqueeRect = marqueeRect;
            this.arcGuide = arcGuide;
            this.canvasBg = canvasBg;
            this.showGrid = showGrid;
            this.cursorX = cursorX;
            this.cursorY = cursorY;
            this.cursorRadius = cursorRadius;
            this.rotatingLive = rotatingLive;
            this.layers = Collections.unmodifiableList(
                    (layers == null || layers.isEmpty()) ? Collections.singletonList(Layer.base()) : layers);
            this.activeLayerId = activeLayerId;
            this.revision = revision;
        }

        public static DrawingDoc empty() {
            return new DrawingDoc(Collections.emptyList(), null, -1, null, null, null,
                    0xFFFFFFFF, true, -1, -1, 4, false,
                    Collections.singletonList(Layer.base()), 0, 0);
        }

        public DrawingDoc withPreview(ShapeItem p, float cx, float cy, float cr) {
            return new DrawingDoc(shapes, p, selectedIndex, null, null, arcGuide,
                    canvasBg, showGrid, cx, cy, cr, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc withArcGuide(float[] guide, ShapeItem p) {
            return new DrawingDoc(shapes, p, -1, null, null, guide,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc commitShape(ShapeItem item) {
            List<ShapeItem> next = new ArrayList<>(shapes.size() + 1);
            next.addAll(shapes);
            next.add(item);
            return new DrawingDoc(next, null, -1, null, null, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc withShapes(List<ShapeItem> nextShapes, int selIdx) {
            return new DrawingDoc(nextShapes, null, selIdx, null, null, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc withSelected(int index) {
            return new DrawingDoc(shapes, preview, index, null, null, null,
                    canvasBg, showGrid, cursorX, cursorY, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc withMarquee(float[] rect, int[] multi) {
            int primary = (multi != null && multi.length > 0) ? multi[multi.length - 1] : -1;
            return new DrawingDoc(shapes, null, primary, multi, rect, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc replaceShape(int index, ShapeItem updated, boolean rotating) {
            if (index < 0 || index >= shapes.size()) return this;
            List<ShapeItem> next = new ArrayList<>(shapes);
            next.set(index, updated);
            return new DrawingDoc(next, null, index, null, null, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, rotating, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc replaceShapes(List<ShapeItem> nextShapes, int selIdx, int[] multi) {
            return new DrawingDoc(nextShapes, null, selIdx, multi, null, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc removeShape(int index) {
            if (index < 0 || index >= shapes.size()) return this;
            List<ShapeItem> next = new ArrayList<>(shapes);
            next.remove(index);
            return new DrawingDoc(next, null, -1, null, null, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc withCanvasBg(int argb) {
            return new DrawingDoc(shapes, preview, selectedIndex, multiSelected, marqueeRect, arcGuide,
                    argb, showGrid, cursorX, cursorY, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        public DrawingDoc withShowGrid(boolean grid) {
            return new DrawingDoc(shapes, preview, selectedIndex, multiSelected, marqueeRect, arcGuide,
                    canvasBg, grid, cursorX, cursorY, cursorRadius, false, layers, activeLayerId, revision + 1);
        }

        // ---- layer management (lesson 141) ----
        public DrawingDoc withLayers(List<Layer> next, int active) {
            return new DrawingDoc(shapes, preview, selectedIndex, multiSelected, marqueeRect, arcGuide,
                    canvasBg, showGrid, cursorX, cursorY, cursorRadius, false, next, active, revision + 1);
        }
        private int maxLayerId() {
            int m = 0; for (Layer l : layers) if (l.id > m) m = l.id; return m;
        }
        public DrawingDoc addLayer() {
            int id = maxLayerId() + 1;
            List<Layer> next = new ArrayList<>(layers);
            next.add(new Layer(id, "Layer " + (next.size() + 1), true, 100, BlendMode.NORMAL));
            return withLayers(next, id);
        }
        public DrawingDoc selectLayer(int id) { return withLayers(layers, id); }
        public DrawingDoc updateLayer(Layer updated) {
            List<Layer> next = new ArrayList<>(layers.size());
            for (Layer l : layers) next.add(l.id == updated.id ? updated : l);
            return withLayers(next, activeLayerId);
        }
        public DrawingDoc moveLayer(int id, int delta) {
            int idx = -1;
            for (int i = 0; i < layers.size(); i++) if (layers.get(i).id == id) { idx = i; break; }
            int j = idx + delta;
            if (idx < 0 || j < 0 || j >= layers.size()) return this;
            List<Layer> next = new ArrayList<>(layers);
            Layer tmp = next.get(idx); next.set(idx, next.get(j)); next.set(j, tmp);
            return withLayers(next, activeLayerId);
        }
        public DrawingDoc removeLayer(int id) {
            if (layers.size() <= 1) return this;
            List<Layer> next = new ArrayList<>();
            for (Layer l : layers) if (l.id != id) next.add(l);
            int baseId = next.get(0).id;                 // reassign orphans to bottom layer
            List<ShapeItem> ns = new ArrayList<>(shapes.size());
            for (ShapeItem s : shapes) ns.add(s.layerId == id ? s.withLayer(baseId) : s);
            int active = activeLayerId == id ? baseId : activeLayerId;
            return new DrawingDoc(ns, null, selectedIndex, null, null, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, next, active, revision + 1);
        }
        public DrawingDoc moveShapeToLayer(int shapeIndex, int layerId) {
            if (shapeIndex < 0 || shapeIndex >= shapes.size()) return this;
            List<ShapeItem> ns = new ArrayList<>(shapes);
            ns.set(shapeIndex, ns.get(shapeIndex).withLayer(layerId));
            return new DrawingDoc(ns, null, shapeIndex, null, null, null,
                    canvasBg, showGrid, -1, -1, cursorRadius, false, layers, activeLayerId, revision + 1);
        }
        public Layer layerById(int id) {
            for (Layer l : layers) if (l.id == id) return l;
            return layers.get(0);
        }

        public int hitTestShape(float x, float y) {
            for (int i = shapes.size() - 1; i >= 0; i--) {
                if (shapes.get(i).contains(x, y)) return i;
            }
            return -1;
        }

        public int sampleColorAt(float x, float y) {
            int hit = hitTestShape(x, y);
            return hit >= 0 ? shapes.get(hit).sampleColor() : canvasBg;
        }

        public String toSvg(int w, int h) {
            StringBuilder sb = new StringBuilder();
            sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(w)
              .append("\" height=\"").append(h).append("\" viewBox=\"0 0 ").append(w).append(" ").append(h).append("\">\n");
            sb.append("  <rect width=\"100%\" height=\"100%\" fill=\"").append(PaintTheme.formatHex(canvasBg)).append("\"/>\n");
            for (ShapeItem s : shapes) {
                float[] b = s.bounds();
                float cx = (b[0] + b[2]) * 0.5f, cy = (b[1] + b[3]) * 0.5f;
                String fill = s.fillStyle == FillStyle.NONE ? "none" : PaintTheme.formatHex(s.fillColor);
                String stroke = s.strokeStyle == StrokeStyle.NONE ? "none" : PaintTheme.formatHex(s.strokeColor);
                String tf = Math.abs(s.rotationDeg) > 0.1f
                        ? String.format(" transform=\"rotate(%.1f %.1f %.1f)\"", s.rotationDeg, cx, cy) : "";
                String op = String.format(" opacity=\"%.2f\"", s.opacityPct / 100f);
                if (s.tool == Tool.TEXT) {
                    sb.append(String.format("  <text x=\"%.1f\" y=\"%.1f\" font-size=\"%d\" fill=\"%s\"%s%s>%s</text>\n",
                            b[0] + 4, b[1] + s.fontSize, s.fontSize, fill, op, tf, s.textContent));
                } else {
                    sb.append(String.format("  <rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" fill=\"%s\" stroke=\"%s\" stroke-width=\"%.1f\"%s%s/>\n",
                            b[0], b[1], Math.max(2f, b[2] - b[0]), Math.max(2f, b[3] - b[1]),
                            fill, stroke, s.strokeWidth, op, tf));
                }
            }
            sb.append("</svg>\n");
            return sb.toString();
        }
    }

    public static List<ShapeItem> sampleArtwork(float w, float h) {
        return presetArtwork(GalleryPreset.SUNSET, w, h);
    }

    public static List<ShapeItem> presetArtwork(GalleryPreset preset, float w, float h) {
        switch (preset) {
            case FLUENT_HEX: return fluentHexShowcase(w, h);
            case BAUHAUS:    return bauhausArtwork(w, h);
            case AURORA:     return auroraArtwork(w, h);
            case SUNSET:
            default:         return sunsetArtwork(w, h);
        }
    }

    private static List<ShapeItem> fluentHexShowcase(float w, float h) {
        List<ShapeItem> list = new ArrayList<>();
        float hw = Math.min(360f, w * 0.36f);
        float hh = Math.min(320f, h * 0.58f);
        float cx = w * 0.5f, cy = h * 0.52f;
        list.add(ShapeItem.geometry(Tool.REGULAR_POLY, 0xFF0067C0, 0xFF0067C0, 2.5f,
                FillStyle.PATTERN, PatternType.UP_DIAGONAL, StrokeStyle.SOLID,
                85, BlendMode.NORMAL, 15f, 6, -90f, 270f, 14f,
                cx - hw * 0.5f, cy - hh * 0.5f, cx + hw * 0.5f, cy + hh * 0.5f));
        return list;
    }

    private static List<ShapeItem> sunsetArtwork(float w, float h) {
        List<ShapeItem> list = new ArrayList<>();
        list.add(ShapeItem.geometry(Tool.ROUND_RECT, 0xFF0EA5E9, 0xFF6366F1, 2,
                FillStyle.GRADIENT, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.06f, h * 0.08f, w * 0.94f, h * 0.62f));
        list.add(ShapeItem.geometry(Tool.CIRCLE, 0xFFFDE047, 0xFFF97316, 2,
                FillStyle.GRADIENT, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.72f, h * 0.14f, w * 0.86f, h * 0.38f));
        list.add(ShapeItem.geometry(Tool.TRIANGLE, 0xFF0F172A, 0xFF1E293B, 2,
                FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.08f, h * 0.62f, w * 0.44f, h * 0.28f));
        list.add(ShapeItem.geometry(Tool.TRIANGLE, 0xFF1E293B, 0xFF334155, 2,
                FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.30f, h * 0.62f, w * 0.68f, h * 0.22f));
        list.add(ShapeItem.geometry(Tool.STAR, 0xFFFACC15, 0xFFEA580C, 2,
                FillStyle.GRADIENT, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.15f, h * 0.14f, w * 0.27f, h * 0.34f));
        list.add(ShapeItem.geometry(Tool.LINE, 0xFF0F172A, 0xFF0F172A, 3,
                FillStyle.NONE, PatternType.UP_DIAGONAL, StrokeStyle.DASHED, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.06f, h * 0.68f, w * 0.94f, h * 0.68f));
        return list;
    }

    private static List<ShapeItem> bauhausArtwork(float w, float h) {
        List<ShapeItem> list = new ArrayList<>();
        list.add(ShapeItem.geometry(Tool.RECT, 0xFF0F172A, 0xFF0067C0, 3,
                FillStyle.PATTERN, PatternType.THIN_VERTICAL, StrokeStyle.SOLID, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.10f, h * 0.12f, w * 0.40f, h * 0.82f));
        list.add(ShapeItem.geometry(Tool.SECTOR, 0xFF0F172A, 0xFFEF4444, 3,
                FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 90, BlendMode.NORMAL, 0, 6, -90, 240, 14,
                w * 0.36f, h * 0.16f, w * 0.68f, h * 0.74f));
        list.add(ShapeItem.geometry(Tool.REGULAR_POLY, 0xFF0F172A, 0xFF0F172A, 3,
                FillStyle.PATTERN, PatternType.LARGE_CHECKER, StrokeStyle.SOLID, 100, BlendMode.NORMAL, 15, 6, -90, 270, 14,
                w * 0.62f, h * 0.22f, w * 0.90f, h * 0.78f));
        list.add(ShapeItem.geometry(Tool.LINE, 0xFF0F172A, 0xFF0F172A, 6,
                FillStyle.NONE, PatternType.UP_DIAGONAL, StrokeStyle.DASHED, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.08f, h * 0.50f, w * 0.92f, h * 0.50f));
        list.add(ShapeItem.geometry(Tool.STAR, 0xFF0F172A, 0xFFFFFFFF, 2,
                FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.70f, h * 0.08f, w * 0.84f, h * 0.32f));
        return list;
    }

    private static List<ShapeItem> auroraArtwork(float w, float h) {
        List<ShapeItem> list = new ArrayList<>();
        list.add(ShapeItem.geometry(Tool.ROUND_RECT, 0xFF1E1B4B, 0xFF0F172A, 2,
                FillStyle.GRADIENT, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                w * 0.05f, h * 0.07f, w * 0.95f, h * 0.93f));
        list.add(ShapeItem.geometry(Tool.ELLIPSE, 0xCC60CDFF, 0x226366F1, 1,
                FillStyle.GRADIENT, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 85, BlendMode.SCREEN, -12, 6, -90, 270, 14,
                w * 0.14f, h * 0.14f, w * 0.54f, h * 0.76f));
        list.add(ShapeItem.geometry(Tool.REGULAR_POLY, 0xFF60CDFF, 0xFF14B8A6, 2,
                FillStyle.PATTERN, PatternType.DOWN_DIAGONAL, StrokeStyle.SOLID, 80, BlendMode.NORMAL, 20, 6, -90, 270, 14,
                w * 0.52f, h * 0.20f, w * 0.84f, h * 0.78f));
        list.add(ShapeItem.textBox("Fluent Vector Studio", 36, 0, 0xFFFFFFFF, 95, w * 0.12f, h * 0.74f));
        return list;
    }

    private static float distToSegment(float px, float py, float x1, float y1, float x2, float y2) {
        float vx = x2 - x1, vy = y2 - y1;
        float len2 = vx * vx + vy * vy;
        if (len2 < 1e-4f) return (float) Math.hypot(px - x1, py - y1);
        float t = Math.max(0f, Math.min(1f, ((px - x1) * vx + (py - y1) * vy) / len2));
        return (float) Math.hypot(px - (x1 + t * vx), py - (y1 + t * vy));
    }
}
