package io.lvjb.demo.paint;

import io.lvjb.demo.paint.PaintModel.BlendMode;
import io.lvjb.demo.paint.PaintModel.DrawingDoc;
import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.PatternType;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.StrokeStyle;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.generated.LvVectorBlend;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.CanvasEl;
import io.lvjb.ui.El;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.DrawScope;
import io.lvjb.ui.draw.Stroke;
import io.lvjb.ui.draw.TextStyle;

import static io.lvjb.demo.paint.PaintTheme.applyOpacity;

/**
 * Interactive V2 vector artboard built on {@link CanvasEl}.
 *
 * <p>Uses {@code lvjb}'s first-class framework APIs: stateless {@link DrawScope}
 * with {@link DrawScope#withBlendMode}, widget-local pointer coordinates
 * ({@link CanvasEl#pointerLocal}), transformed arbitrary-size FreeType
 * {@link TextStyle#ttf} (ASCII + CJK + smooth rotation), and native
 * {@link Brush#pattern} fills clipped in C.
 */
public final class PaintCanvasView {

    private PaintCanvasView() {}

    public static CanvasEl create(PaintStore store, int originX, int originY,
                                  int logicalW, int logicalH, int visW, int visH, float zoom) {
        final float invZoom = zoom > 0.01f ? (1f / zoom) : 1f;
        return El.canvas()
                .key("paint-canvas")
                .width(visW)
                .height(visH)
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.SCROLLABLE, 0)
                .prop(PropId.CURSOR_SHAPE, io.lvjb.ui.CursorShape.CROSSHAIR)
                .pointerLocal(true)
                .onValue(EventMask.PRESSING, (lx, ly) ->
                        store.onPointerMove(originX + lx, originY + ly, lx * invZoom, ly * invZoom,
                                logicalW, logicalH, zoom))
                .on(EventMask.LONG_PRESSED, store::onPointerLongPress)
                .onReleased(store::onPointerRelease)
                .draw((g, sz) -> {
                    DrawingDoc d = store.doc().get(); // C4b draw-only tracking (0 root renders!)
                    g.withTransform(ts -> ts.scale(zoom, zoom), () -> {
                        g.fillRect(0, 0, logicalW, logicalH, Brush.solid(d.canvasBg));
                        if (d.showGrid) {
                            int gridCol = isDark(d.canvasBg) ? 0x28FFFFFF : 0x22000000;
                            Stroke gridStroke = new Stroke(1f / Math.max(0.5f, zoom), gridCol);
                            for (float x = 24f; x < logicalW; x += 24f) {
                                g.drawLine(x, 0, x, logicalH, gridStroke);
                            }
                            for (float y = 24f; y < logicalH; y += 24f) {
                                g.drawLine(0, y, logicalW, y, gridStroke);
                            }
                        }
                        // Render shapes grouped by layer, bottom-to-top (lesson 141).
                        // Each visible layer composites as a group at its opacity; the
                        // clip rect is the layer's content bbox (rotation-safe), NOT the
                        // whole canvas, to keep the offscreen buffer small. Opaque normal
                        // layers skip the offscreen path entirely (zero-copy fast path).
                        for (PaintModel.Layer layer : d.layers) {
                            if (!layer.visible) continue;
                            float[] lb = layerBounds(d, layer.id, logicalW, logicalH);
                            if (lb == null) continue;
                            int alpha = Math.round(layer.opacityPct * 255f / 100f);
                            Runnable layerBody = () -> {
                                for (ShapeItem item : d.shapes)
                                    if (item.layerId == layer.id) renderShapeTransformed(g, item);
                            };
                            if (alpha >= 255 && layer.blendMode == BlendMode.NORMAL) {
                                layerBody.run();
                            } else {
                                g.withLayer(alpha, lvBlend(layer.blendMode),
                                        lb[0], lb[1], lb[2] - lb[0], lb[3] - lb[1], layerBody);
                            }
                        }
                        if (d.arcGuide != null && d.arcGuide.length >= 4) {
                            renderArcGuideCircle(g, d.arcGuide, zoom);
                        }
                        if (d.preview != null) {
                            renderShapeTransformed(g, d.preview);
                            if (d.preview.tool.isNodeEditable() && d.preview.points != null) {
                                renderNodeHandles(g, d.preview, zoom);
                            }
                        }
                        if (d.multiSelected != null && d.multiSelected.length > 1) {
                            for (int idx : d.multiSelected) {
                                if (idx >= 0 && idx < d.shapes.size()) {
                                    ShapeItem ms = d.shapes.get(idx);
                                    withShapeRotation(g, ms, () -> renderMultiSelectOutline(g, ms, zoom));
                                }
                            }
                        } else if (d.selectedIndex >= 0 && d.selectedIndex < d.shapes.size()) {
                            ShapeItem sel = d.shapes.get(d.selectedIndex);
                            renderSelectionBox(g, sel, d.rotatingLive, zoom);
                            withShapeRotation(g, sel, () -> {
                                if (sel.tool.isNodeEditable() && sel.points != null) {
                                    renderNodeHandles(g, sel, zoom);
                                }
                                if (sel.tool == Tool.SECTOR || sel.tool == Tool.ARC) {
                                    renderAngleHandles(g, sel, zoom);
                                }
                            });
                        }
                        if (d.marqueeRect != null) {
                            float mx1 = Math.min(d.marqueeRect[0], d.marqueeRect[2]);
                            float my1 = Math.min(d.marqueeRect[1], d.marqueeRect[3]);
                            float mw = Math.max(2f, Math.abs(d.marqueeRect[2] - d.marqueeRect[0]));
                            float mh = Math.max(2f, Math.abs(d.marqueeRect[3] - d.marqueeRect[1]));
                            g.fillRect(mx1, my1, mw, mh, Brush.solid(0x220067C0));
                            g.drawRoundRect(mx1, my1, mw, mh, 0, new Stroke(1.2f / Math.max(0.25f, zoom), 0xFF0067C0));
                        }
                        if (d.cursorX >= 0 && d.cursorY >= 0) {
                            g.drawCircle(d.cursorX, d.cursorY, d.cursorRadius,
                                    new Stroke(1.5f / Math.max(0.5f, zoom), 0xCC0067C0));
                        }
                    });
                });
    }

    private static void withShapeRotation(DrawScope g, ShapeItem s, Runnable body) {
        if (Math.abs(s.rotationDeg) > 0.1f) {
            float[] b = s.bounds();
            float cx = (b[0] + b[2]) * 0.5f, cy = (b[1] + b[3]) * 0.5f;
            g.withTransform(ts -> ts.rotate(s.rotationDeg, cx, cy), body);
        } else {
            body.run();
        }
    }

    /** Union of a layer's shape bounds, expanded to be rotation-safe (center ± half
     *  diagonal) and clamped to the canvas; null if the layer has no shapes (lesson 141). */
    private static float[] layerBounds(DrawingDoc d, int layerId, float cw, float ch) {
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        boolean any = false;
        for (ShapeItem s : d.shapes) {
            if (s.layerId != layerId) continue;
            any = true;
            float[] b = s.bounds();
            float cx = (b[0] + b[2]) * 0.5f, cy = (b[1] + b[3]) * 0.5f;
            float hd = (float) Math.hypot(b[2] - b[0], b[3] - b[1]) * 0.5f + 2f;
            minX = Math.min(minX, cx - hd); minY = Math.min(minY, cy - hd);
            maxX = Math.max(maxX, cx + hd); maxY = Math.max(maxY, cy + hd);
        }
        if (!any) return null;
        minX = Math.max(0, minX - 1); minY = Math.max(0, minY - 1);
        maxX = Math.min(cw, maxX + 1); maxY = Math.min(ch, maxY + 1);
        if (maxX <= minX || maxY <= minY) return null;
        return new float[]{ minX, minY, maxX, maxY };
    }

    private static int lvBlend(BlendMode m) {
        switch (m) {
            case MULTIPLY: return LvVectorBlend.MULTIPLY;
            case SCREEN: return LvVectorBlend.SCREEN;
            case ADDITIVE: return LvVectorBlend.ADDITIVE;
            case SUBTRACTIVE: return LvVectorBlend.SUBTRACTIVE;
            default: return 0;   // SRC_OVER
        }
    }

    private static void renderShapeTransformed(DrawScope g, ShapeItem s) {
        Runnable drawBody = () -> withShapeRotation(g, s, () -> renderShape(g, s));
        if (s.blendMode == BlendMode.MULTIPLY) {
            g.withBlendMode(LvVectorBlend.MULTIPLY, drawBody);
        } else if (s.blendMode == BlendMode.SCREEN) {
            g.withBlendMode(LvVectorBlend.SCREEN, drawBody);
        } else if (s.blendMode == BlendMode.ADDITIVE) {
            g.withBlendMode(LvVectorBlend.ADDITIVE, drawBody);
        } else if (s.blendMode == BlendMode.SUBTRACTIVE) {
            g.withBlendMode(LvVectorBlend.SUBTRACTIVE, drawBody);
        } else {
            drawBody.run();
        }
    }

    private static void renderShape(DrawScope g, ShapeItem s) {
        int strokeCol = applyOpacity(s.strokeColor, s.opacityPct);
        // Sweep (conical) fill is drawn centrally as a wedge fan; the per-tool path
        // then adds only the stroke (makeFill returns null for SWEEP) — lesson 139.
        if (s.fillStyle == FillStyle.SWEEP) {
            switch (s.tool) {
                case RECT: case ROUND_RECT: case CIRCLE: case ELLIPSE: case SECTOR:
                case TRIANGLE: case POLYGON: case REGULAR_POLY: case STAR:
                    fillSweepForShape(g, s);
                    break;
                default:
                    break;
            }
        }
        switch (s.tool) {
            case BRUSH:
            case MARKER:
                renderFreehand(g, s);
                break;
            case TEXT:
                renderVectorText(g, s);
                break;
            case LINE:
                if (s.strokeStyle != StrokeStyle.NONE) {
                    g.drawLine(s.x1, s.y1, s.x2, s.y2, makeStroke(s, strokeCol));
                }
                break;
            case POLYLINE:
                renderPolyline(g, s, strokeCol);
                break;
            case BEZIER:
                renderBezier(g, s, strokeCol);
                break;
            case ARC:
                renderArc(g, s, strokeCol);
                break;
            case RECT:
                renderRect(g, s, 0f, strokeCol);
                break;
            case ROUND_RECT:
                renderRect(g, s, s.cornerRadius, strokeCol);
                break;
            case CIRCLE:
                renderCircle(g, s, strokeCol);
                break;
            case ELLIPSE:
                renderEllipse(g, s, strokeCol);
                break;
            case SECTOR:
                renderSector(g, s, strokeCol);
                break;
            case TRIANGLE:
                renderPolygonShape(g, s, buildTrianglePoly(s), strokeCol);
                break;
            case POLYGON:
                if (s.points != null && s.pointCount >= 3) {
                    float[] poly = new float[s.pointCount * 2];
                    System.arraycopy(s.points, 0, poly, 0, s.pointCount * 2);
                    renderPolygonShape(g, s, poly, strokeCol);
                } else if (s.points != null && s.pointCount == 2) {
                    g.drawLine(s.points[0], s.points[1], s.points[2], s.points[3], makeStroke(s, strokeCol));
                } else {
                    renderPolygonShape(g, s, buildRegularPoly(s, 5), strokeCol);
                }
                break;
            case REGULAR_POLY:
                renderPolygonShape(g, s, buildRegularPoly(s, s.sides), strokeCol);
                break;
            case STAR:
                renderPolygonShape(g, s, buildStarPoly(s), strokeCol);
                break;
            default:
                break;
        }
    }

    /** Native FreeType TTF text at arbitrary pixel size (12..96px+) with Latin + CJK fallback and full rotation/scale. */
    private static void renderVectorText(DrawScope g, ShapeItem s) {
        String txt = (s.textContent == null || s.textContent.isEmpty()) ? "Vector Text" : s.textContent;
        int col = applyOpacity(s.fillColor, s.opacityPct);
        float[] b = s.bounds();
        int align = Math.max(0, Math.min(2, s.textAlign));
        String[] chain = PaintTheme.canvasFontChain();
        TextStyle style = chain != null
                ? TextStyle.ttf(Math.max(8, s.fontSize), col, chain).align(align)
                : TextStyle.builtin(16, col).align(align);
        g.drawText(txt, b[0], b[1], style);
    }

    private static void renderFreehand(DrawScope g, ShapeItem s) {
        if (s.points == null || s.pointCount <= 0) return;
        int baseCol = s.tool == Tool.MARKER ? ((s.strokeColor & 0x00FFFFFF) | 0x77000000) : s.strokeColor;
        int color = applyOpacity(baseCol, s.opacityPct);
        if (s.pointCount == 1) {
            g.fillCircle(s.points[0], s.points[1], Math.max(1.5f, s.strokeWidth * 0.5f), Brush.solid(color));
            return;
        }
        Stroke stroke = makeStroke(s, color);
        g.drawPath(p -> {
            p.moveTo(s.points[0], s.points[1]);
            for (int i = 1; i < s.pointCount; i++) p.lineTo(s.points[i * 2], s.points[i * 2 + 1]);
        }, null, stroke);
    }

    private static void renderPolyline(DrawScope g, ShapeItem s, int strokeCol) {
        if (s.strokeStyle == StrokeStyle.NONE) return;
        if (s.points != null && s.pointCount >= 2) {
            g.drawPath(p -> {
                p.moveTo(s.points[0], s.points[1]);
                for (int i = 1; i < s.pointCount; i++) p.lineTo(s.points[i * 2], s.points[i * 2 + 1]);
            }, null, makeStroke(s, strokeCol));
        } else if (s.points != null && s.pointCount == 1) {
            g.fillCircle(s.points[0], s.points[1], Math.max(2f, s.strokeWidth * 0.5f), Brush.solid(strokeCol));
        }
    }

    private static void renderBezier(DrawScope g, ShapeItem s, int strokeCol) {
        if (s.strokeStyle == StrokeStyle.NONE || s.points == null || s.pointCount <= 0) return;
        Stroke st = makeStroke(s, strokeCol);
        if (s.pointCount == 1) {
            g.fillCircle(s.points[0], s.points[1], Math.max(2f, s.strokeWidth * 0.5f), Brush.solid(strokeCol));
        } else if (s.pointCount == 2) {
            g.drawLine(s.points[0], s.points[1], s.points[2], s.points[3], st);
        } else if (s.pointCount == 3) {
            g.drawPath(p -> p.moveTo(s.points[0], s.points[1])
                    .quadTo(s.points[2], s.points[3], s.points[4], s.points[5]), null, st);
        } else {
            g.drawPath(p -> p.moveTo(s.points[0], s.points[1])
                    .cubicTo(s.points[2], s.points[3], s.points[4], s.points[5], s.points[6], s.points[7]),
                    null, st);
        }
    }

    private static void renderArc(DrawScope g, ShapeItem s, int strokeCol) {
        if (s.strokeStyle == StrokeStyle.NONE) return;
        float cx = (s.x1 + s.x2) * 0.5f, cy = (s.y1 + s.y2) * 0.5f;
        float r = Math.max(6f, (float) Math.hypot((s.x2 - s.x1) * 0.5f, (s.y2 - s.y1) * 0.5f));
        g.drawArc(cx, cy, r, s.startDeg, s.sweepDeg, makeStroke(s, strokeCol));
    }

    /** Issue #9: Dotted reference circle drawn during 2-step Arc creation. */
    private static void renderArcGuideCircle(DrawScope g, float[] guide, float zoom) {
        float inv = 1f / Math.max(0.25f, zoom);
        float cx = guide[0], cy = guide[1], r = Math.max(6f, guide[2]);
        Stroke dotGuide = new Stroke(1.5f * inv, 0xCC0067C0)
                .cap(Stroke.Cap.ROUND)
                .dash(new float[]{ 1.5f * inv, 6f * inv, 1.5f * inv, 6f * inv });
        g.drawCircle(cx, cy, r, dotGuide);
        // Center dot
        g.fillCircle(cx, cy, 3.5f * inv, Brush.solid(0xFF0067C0));
        // If start angle picked, draw start marker dot + radius guide
        if (!Float.isNaN(guide[3])) {
            double rad = Math.toRadians(guide[3]);
            float sx = cx + (float) (Math.cos(rad) * r);
            float sy = cy + (float) (Math.sin(rad) * r);
            g.drawLine(cx, cy, sx, sy, new Stroke(1f * inv, 0x880067C0));
            g.fillCircle(sx, sy, 5f * inv, Brush.solid(0xFFF97316));
            g.drawCircle(sx, sy, 5f * inv, new Stroke(1.5f * inv, 0xFFFFFFFF));
        }
    }

    private static void renderRect(DrawScope g, ShapeItem s, float radius, int strokeCol) {
        float x = Math.min(s.x1, s.x2), y = Math.min(s.y1, s.y2);
        float w = Math.max(2f, Math.abs(s.x2 - s.x1)), h = Math.max(2f, Math.abs(s.y2 - s.y1));
        float r = Math.min(radius, Math.min(w, h) * 0.4f);

        Brush fill = makeFill(s, x, y, x + w, y + h);
        if (fill != null) g.fillRoundRect(x, y, w, h, r, fill);
        if (s.strokeStyle != StrokeStyle.NONE) {
            g.drawRoundRect(x, y, w, h, r, makeStroke(s, strokeCol));
        }
    }

    private static void renderCircle(DrawScope g, ShapeItem s, int strokeCol) {
        float cx = (s.x1 + s.x2) * 0.5f, cy = (s.y1 + s.y2) * 0.5f;
        float r = Math.max(2f, (float) Math.hypot((s.x2 - s.x1) * 0.5f, (s.y2 - s.y1) * 0.5f));

        if (s.fillStyle == FillStyle.PATTERN) {
            g.fillCircle(cx, cy, r, makePatternBrush(s));
        } else if (s.fillStyle == FillStyle.SOLID) {
            g.fillCircle(cx, cy, r, Brush.solid(applyOpacity(s.fillColor, s.opacityPct)));
        } else if (s.fillStyle == FillStyle.GRADIENT) {
            g.fillCircle(cx, cy, r, Brush.radial(cx - r * 0.25f, cy - r * 0.25f, cx + r, cy + r,
                    Brush.stop(applyOpacity(s.strokeColor, s.opacityPct), 0),
                    Brush.stop(applyOpacity(s.fillColor, s.opacityPct), 255)));
        }
        if (s.strokeStyle != StrokeStyle.NONE) {
            g.drawCircle(cx, cy, r, makeStroke(s, strokeCol));
        }
    }

    /** True elliptical outline via two SVG elliptical arcs — no polygon facets (lesson 136). */
    private static void renderEllipse(DrawScope g, ShapeItem s, int strokeCol) {
        float cx = (s.x1 + s.x2) * 0.5f, cy = (s.y1 + s.y2) * 0.5f;
        float rx = Math.max(4f, Math.abs(s.x2 - s.x1) * 0.5f);
        float ry = Math.max(4f, Math.abs(s.y2 - s.y1) * 0.5f);
        Brush fill = makeFill(s, cx - rx, cy - ry, cx + rx, cy + ry);
        Stroke stroke = s.strokeStyle != StrokeStyle.NONE ? makeStroke(s, strokeCol) : null;
        if (fill == null && stroke == null) return;
        g.drawPath(p -> {
            p.moveTo(cx + rx, cy);
            p.arcTo(rx, ry, 0, false, true, cx - rx, cy);   // lower half
            p.arcTo(rx, ry, 0, false, true, cx + rx, cy);   // upper half
        }, fill, stroke);
    }

    /** True pie sector: center -> arc start -> elliptical arc -> center (lesson 136). */
    private static void renderSector(DrawScope g, ShapeItem s, int strokeCol) {
        float cx = (s.x1 + s.x2) * 0.5f, cy = (s.y1 + s.y2) * 0.5f;
        float rx = Math.max(8f, Math.abs(s.x2 - s.x1) * 0.5f);
        float ry = Math.max(8f, Math.abs(s.y2 - s.y1) * 0.5f);
        double a0 = Math.toRadians(s.startDeg);
        double a1 = Math.toRadians(s.startDeg + s.sweepDeg);
        float sx = cx + (float) (Math.cos(a0) * rx), sy = cy + (float) (Math.sin(a0) * ry);
        float ex = cx + (float) (Math.cos(a1) * rx), ey = cy + (float) (Math.sin(a1) * ry);
        boolean largeArc = s.sweepDeg > 180f;
        Brush fill = makeFill(s, cx - rx, cy - ry, cx + rx, cy + ry);
        Stroke stroke = s.strokeStyle != StrokeStyle.NONE ? makeStroke(s, strokeCol) : null;
        if (fill == null && stroke == null) return;
        g.drawPath(p -> {
            p.moveTo(cx, cy);
            p.lineTo(sx, sy);
            p.arcTo(rx, ry, 0, largeArc, true, ex, ey);
            p.lineTo(cx, cy);
        }, fill, stroke);
    }

    private static void renderPolygonShape(DrawScope g, ShapeItem s, float[] poly, int strokeCol) {
        if (poly.length < 6) return;
        float minX = poly[0], maxX = poly[0], minY = poly[1], maxY = poly[1];
        for (int i = 2; i < poly.length; i += 2) {
            if (poly[i] < minX) minX = poly[i];
            if (poly[i] > maxX) maxX = poly[i];
            if (poly[i + 1] < minY) minY = poly[i + 1];
            if (poly[i + 1] > maxY) maxY = poly[i + 1];
        }

        Brush fill = makeFill(s, minX, minY, maxX, maxY);
        Stroke stroke = s.strokeStyle != StrokeStyle.NONE ? makeStroke(s, strokeCol) : null;
        if (fill == null && stroke == null) return;
        g.drawPath(p -> appendClosedPoly(p, poly), fill, stroke);
    }

    private static void appendClosedPoly(DrawScope.PathBuilder p, float[] poly) {
        p.moveTo(poly[0], poly[1]);
        for (int i = 2; i < poly.length; i += 2) p.lineTo(poly[i], poly[i + 1]);
        p.lineTo(poly[0], poly[1]);
    }

    private static Brush makePatternBrush(ShapeItem s) {
        int fg = applyOpacity((s.fillColor & 0x00FFFFFF) | 0xDD000000, s.opacityPct);
        int bg = applyOpacity((s.fillColor & 0x00FFFFFF) | 0x22000000, s.opacityPct);
        Brush.Pattern pat;
        int scale = 2;
        switch (s.patternType) {
            case DENSITY_75:      pat = Brush.Pattern.DENSE_75;      scale = 2; break;
            case DENSITY_50:      pat = Brush.Pattern.DENSE_50;      scale = 2; break;
            case THIN_VERTICAL:   pat = Brush.Pattern.VERTICAL;      scale = 2; break;
            case THIN_HORIZONTAL: pat = Brush.Pattern.HORIZONTAL;    scale = 2; break;
            case DOWN_DIAGONAL:   pat = Brush.Pattern.DIAG_DOWN;     scale = 2; break;
            case UP_DIAGONAL:     pat = Brush.Pattern.DIAG_UP;       scale = 2; break;
            case SMALL_CHECKER:   pat = Brush.Pattern.CHECKER_SMALL; scale = 2; break;
            case LARGE_CHECKER:   pat = Brush.Pattern.CHECKER_LARGE; scale = 2; break;
            default:              pat = Brush.Pattern.DIAG_DOWN;     scale = 2; break;
        }
        return Brush.pattern(pat, scale, fg, bg);
    }

    // --- Polygon geometry builders ---

    private static float[] buildTrianglePoly(ShapeItem s) {
        float l = Math.min(s.x1, s.x2), r = Math.max(s.x1, s.x2);
        float t = Math.min(s.y1, s.y2), b = Math.max(s.y1, s.y2);
        return new float[]{ (l + r) * 0.5f, t, r, b, l, b };
    }

    private static float[] buildRegularPoly(ShapeItem s, int sides) {
        float cx = (s.x1 + s.x2) * 0.5f, cy = (s.y1 + s.y2) * 0.5f;
        float rx = Math.max(8f, Math.abs(s.x2 - s.x1) * 0.5f);
        float ry = Math.max(8f, Math.abs(s.y2 - s.y1) * 0.5f);
        float[] pts = new float[sides * 2];
        for (int i = 0; i < sides; i++) {
            double a = -Math.PI / 2.0 + i * (Math.PI * 2.0 / sides);
            pts[i * 2] = cx + (float) (Math.cos(a) * rx);
            pts[i * 2 + 1] = cy + (float) (Math.sin(a) * ry);
        }
        return pts;
    }

    private static float[] buildStarPoly(ShapeItem s) {
        float cx = (s.x1 + s.x2) * 0.5f, cy = (s.y1 + s.y2) * 0.5f;
        float rx = Math.max(8f, Math.abs(s.x2 - s.x1) * 0.5f);
        float ry = Math.max(8f, Math.abs(s.y2 - s.y1) * 0.5f);
        float[] pts = new float[20];
        for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2.0 + i * (Math.PI / 5.0);
            float mult = (i % 2 == 0) ? 1f : 0.42f;
            pts[i * 2] = cx + (float) (Math.cos(a) * rx * mult);
            pts[i * 2 + 1] = cy + (float) (Math.sin(a) * ry * mult);
        }
        return pts;
    }

    // --- Interactive Handles: Nodes (Polyline/Polygon/Bezier) & Angles (Sector/Arc) ---

    private static void renderNodeHandles(DrawScope g, ShapeItem s, float zoom) {
        float inv = 1f / Math.max(0.25f, zoom);
        // For Bezier, draw dashed tangent lines P0-C1 and C2-P3
        if (s.tool == Tool.BEZIER && s.pointCount >= 3) {
            Stroke guide = new Stroke(1.1f * inv, 0x99F97316)
                    .dash(new float[]{ 4f * inv, 4f * inv });
            g.drawLine(s.points[0], s.points[1], s.points[2], s.points[3], guide);
            if (s.pointCount >= 4) {
                g.drawLine(s.points[4], s.points[5], s.points[6], s.points[7], guide);
            }
        }
        for (int i = 0; i < s.pointCount; i++) {
            float nx = s.points[i * 2], ny = s.points[i * 2 + 1];
            boolean isCtrl = (s.tool == Tool.BEZIER && (i == 1 || i == 2));
            int fillCol = isCtrl ? 0xFFF97316 : 0xFFFFFFFF;
            int ringCol = isCtrl ? 0xFFFFFFFF : 0xFFF97316;
            g.fillCircle(nx, ny, 5.2f * inv, Brush.solid(fillCol));
            g.drawCircle(nx, ny, 5.2f * inv, new Stroke(1.8f * inv, ringCol));
        }
    }

    private static void renderAngleHandles(DrawScope g, ShapeItem s, float zoom) {
        float inv = 1f / Math.max(0.25f, zoom);
        float[] b = s.bounds();
        float cx = (b[0] + b[2]) * 0.5f, cy = (b[1] + b[3]) * 0.5f;
        float rx = Math.max(8f, (b[2] - b[0]) * 0.5f);
        float ry = Math.max(8f, (b[3] - b[1]) * 0.5f);
        double a0 = Math.toRadians(s.startDeg);
        double a1 = Math.toRadians(s.startDeg + s.sweepDeg);
        float sx = cx + (float) (Math.cos(a0) * rx), sy = cy + (float) (Math.sin(a0) * ry);
        float ex = cx + (float) (Math.cos(a1) * rx), ey = cy + (float) (Math.sin(a1) * ry);

        g.fillCircle(sx, sy, 5.8f * inv, Brush.solid(0xFFF97316));
        g.drawCircle(sx, sy, 5.8f * inv, new Stroke(1.8f * inv, 0xFFFFFFFF));
        g.fillCircle(ex, ey, 5.8f * inv, Brush.solid(0xFF10B981));
        g.drawCircle(ex, ey, 5.8f * inv, new Stroke(1.8f * inv, 0xFFFFFFFF));
    }

    private static void renderMultiSelectOutline(DrawScope g, ShapeItem sel, float zoom) {
        float inv = 1f / Math.max(0.25f, zoom);
        float[] b = sel.bounds();
        g.drawRoundRect(b[0], b[1], Math.max(2f, b[2] - b[0]), Math.max(2f, b[3] - b[1]),
                0, new Stroke(1.6f * inv, 0xFF0067C0));
    }

    private static void renderSelectionBox(DrawScope g, ShapeItem sel, boolean rotatingLive, float zoom) {
        float inv = 1f / Math.max(0.25f, zoom);
        float[] b = sel.bounds();
        float x = b[0], y = b[1];
        float w = Math.max(2f, b[2] - b[0]), h = Math.max(2f, b[3] - b[1]);
        float mx = (b[0] + b[2]) * 0.5f, my = (b[1] + b[3]) * 0.5f;
        float rotY = y - 26f * inv;

        withShapeRotation(g, sel, () -> {
            Stroke boxStroke = new Stroke(1.4f * inv, 0xFF0067C0);
            g.drawRoundRect(x, y, w, h, 0, boxStroke);

            g.drawLine(mx, y, mx, rotY + 5f * inv, boxStroke);
            g.fillCircle(mx, rotY, 5.5f * inv, Brush.solid(0xFFFFFFFF));
            g.drawCircle(mx, rotY, 5.5f * inv, new Stroke(1.6f * inv, 0xFF0067C0));

            float hr = 4.2f * inv;
            float[][] pts = {
                    { b[0], b[1] }, { mx, b[1] }, { b[2], b[1] }, { b[2], my },
                    { b[2], b[3] }, { mx, b[3] }, { b[0], b[3] }, { b[0], my }
            };
            Stroke handleStroke = new Stroke(1.5f * inv, 0xFF0067C0);
            for (float[] c : pts) {
                g.fillRoundRect(c[0] - hr, c[1] - hr, hr * 2f, hr * 2f, 1.5f * inv, Brush.solid(0xFFFFFFFF));
                g.drawRoundRect(c[0] - hr, c[1] - hr, hr * 2f, hr * 2f, 1.5f * inv, handleStroke);
            }
        });

        if (Math.abs(sel.rotationDeg) >= 0.5f || rotatingLive) {
            // Keep angle badge upright next to the rotated top handle
            double rad = Math.toRadians(sel.rotationDeg);
            float dx = 0f, dy = rotY - my;
            float rotWx = mx + (float) (dx * Math.cos(rad) - dy * Math.sin(rad));
            float rotWy = my + (float) (dx * Math.sin(rad) + dy * Math.cos(rad));
            int deg = Math.round(sel.rotationDeg);
            String label = deg + "\u00B0";
            float bw = Math.max(36f, label.length() * 9f + 14f) * inv;
            float bh = 22f * inv;
            float bx = rotWx + 14f * inv, by = rotWy - bh * 0.5f;
            g.fillRoundRect(bx, by, bw, bh, 5f * inv, Brush.solid(0xFF2B4C7E));
            g.drawText(label, bx + 8f * inv, by + 4f * inv,
                    TextStyle.builtin(12, 0xFFFFFFFF));
        }
    }

    /** Conical (sweep) fill: circle uses a pie fan; ellipse scales the fan about its
     *  center; other shapes clip the fan to the bbox (lesson 139). */
    private static void fillSweepForShape(DrawScope g, ShapeItem s) {
        float cx = (s.x1 + s.x2) * 0.5f, cy = (s.y1 + s.y2) * 0.5f;
        float rx = Math.max(2f, Math.abs(s.x2 - s.x1) * 0.5f);
        float ry = Math.max(2f, Math.abs(s.y2 - s.y1) * 0.5f);
        float startDeg = Float.isNaN(s.gradientDeg) ? 0f : s.gradientDeg;
        Brush.Sweep sw = (Brush.Sweep) Brush.sweep(cx, cy, startDeg,
                Brush.stop(applyOpacity(s.strokeColor, s.opacityPct), 0),
                Brush.stop(applyOpacity(s.fillColor, s.opacityPct), 255));
        if (s.tool == Tool.CIRCLE) {
            g.fillSweep(cx, cy, Math.max(rx, ry), sw);
        } else if (s.tool == Tool.ELLIPSE) {
            float r = Math.max(rx, ry);
            g.withTransform(t -> t.scale(rx / r, ry / r, cx, cy), () -> g.fillSweep(cx, cy, r, sw));
        } else {
            float r = (float) Math.hypot(rx, ry);
            g.withClip(cx - rx, cy - ry, rx * 2, ry * 2, 0, () -> g.fillSweep(cx, cy, r, sw));
        }
    }

    private static Brush makeFill(ShapeItem s, float x1, float y1, float x2, float y2) {
        if (s.fillStyle == FillStyle.SOLID) return Brush.solid(applyOpacity(s.fillColor, s.opacityPct));
        if (s.fillStyle == FillStyle.PATTERN) return makePatternBrush(s);
        if (s.fillStyle == FillStyle.GRADIENT) {
            float gx1 = x1, gy1 = y1, gx2 = x2, gy2 = y2;
            if (!Float.isNaN(s.gradientDeg)) {           // explicit direction (lesson 137)
                float cx = (x1 + x2) * 0.5f, cy = (y1 + y2) * 0.5f;
                float half = Math.max(x2 - x1, y2 - y1) * 0.5f;
                double rad = Math.toRadians(s.gradientDeg);
                float dx = (float) (Math.cos(rad) * half), dy = (float) (Math.sin(rad) * half);
                gx1 = cx - dx; gy1 = cy - dy; gx2 = cx + dx; gy2 = cy + dy;
            }
            return Brush.linear(gx1, gy1, gx2, gy2,
                    Brush.stop(applyOpacity(s.strokeColor, s.opacityPct), 0),
                    Brush.stop(applyOpacity(s.fillColor, s.opacityPct), 255));
        }
        return null;
    }

    /** Issue #1: Width-proportional dash & dot patterns so widths > 3px never merge into solid lines! */
    private static Stroke makeStroke(ShapeItem s, int color) {
        float w = Math.max(0.5f, s.strokeWidth);
        Stroke st = new Stroke(w, color).cap(s.cap).join(s.join);
        if (s.strokeStyle == StrokeStyle.DASHED) {
            float dash = Math.max(10f, w * 2.8f);
            float gap = Math.max(6f, w * 2.0f);
            return st.dash(new float[]{ dash, gap, dash, gap });
        }
        if (s.strokeStyle == StrokeStyle.DOTTED) {
            float dot = Math.max(1.0f, w * 0.20f);
            float gap = Math.max(6f, w * 2.1f);
            return st.dash(new float[]{ dot, gap, dot, gap });
        }
        return st;
    }

    private static boolean isDark(int argb) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) < 128_000;
    }
}
