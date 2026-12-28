package io.lvjb.demo.paint;

import io.lvjb.demo.paint.PaintModel.DrawingDoc;
import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.CanvasEl;
import io.lvjb.ui.El;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.DrawScope;
import io.lvjb.ui.draw.Stroke;

/**
 * Interactive vector artboard built on {@link CanvasEl} with static/dynamic
 * layer separation (动静分离):
 * <ul>
 *   <li>{@code staticLayer}: paper background + optional 24px grid (sent once).</li>
 *   <li>{@code dynamicLayer}: committed vector shapes, live rubber-band preview,
 *       and brush cursor ring (re-drawn at 60fps via C4b draw-phase fast path
 *       with zero root tree reconciles).</li>
 * </ul>
 */
public final class PaintCanvasView {

    private static final float[] DASH_PATTERN = { 10f, 6f, 2f, 6f }; // odd-safe LVGL SW dash

    private PaintCanvasView() {}

    public static CanvasEl create(PaintStore store, int originX, int originY, int artW, int artH) {
        return El.canvas()
                .key("paint-canvas")
                .width(artW)
                .height(artH)
                .prop(PropId.CLICKABLE, 1)
                .onValue(EventMask.PRESSING, (px, py) ->
                        store.onPointerMove(px - originX, py - originY, artW, artH))
                .onReleased(store::onPointerRelease)
                .staticLayer((g, sz) -> {
                    store.staticKey().get(); // subscribe only to bg/grid changes
                    DrawingDoc d = store.doc().peek();
                    g.fillRect(0, 0, sz.w, sz.h, Brush.solid(d.canvasBg));
                    if (d.showGrid) {
                        int gridCol = isDark(d.canvasBg) ? 0x22FFFFFF : 0x16000000;
                        Stroke gridStroke = new Stroke(1f, gridCol);
                        for (float x = 24f; x < sz.w; x += 24f) {
                            g.drawLine(x, 0, x, sz.h, gridStroke);
                        }
                        for (float y = 24f; y < sz.h; y += 24f) {
                            g.drawLine(0, y, sz.w, y, gridStroke);
                        }
                    }
                })
                .dynamicLayer((g, sz) -> {
                    DrawingDoc d = store.doc().get(); // C4b draw-only tracking!
                    for (ShapeItem item : d.shapes) {
                        renderShape(g, item);
                    }
                    if (d.preview != null) {
                        renderShape(g, d.preview);
                    }
                    if (d.cursorX >= 0 && d.cursorY >= 0) {
                        g.drawCircle(d.cursorX, d.cursorY, d.cursorRadius,
                                new Stroke(1.2f, 0xAA0078D4));
                    }
                });
    }

    private static void renderShape(DrawScope g, ShapeItem s) {
        switch (s.tool) {
            case BRUSH:
            case MARKER:
            case ERASER:
                renderFreehand(g, s);
                break;
            case LINE:
                g.drawLine(s.x1, s.y1, s.x2, s.y2, makeStroke(s, s.primaryColor));
                break;
            case RECT:
                renderRect(g, s, 0f);
                break;
            case ROUND_RECT:
                renderRect(g, s, 14f);
                break;
            case CIRCLE:
                renderCircle(g, s);
                break;
            case TRIANGLE:
                renderTriangle(g, s);
                break;
            case STAR:
                renderStar(g, s);
                break;
            default:
                break;
        }
    }

    private static void renderFreehand(DrawScope g, ShapeItem s) {
        if (s.points == null || s.pointCount <= 0) return;
        int color = s.tool == Tool.MARKER ? ((s.primaryColor & 0x00FFFFFF) | 0x77000000) : s.primaryColor;
        if (s.pointCount == 1) {
            g.fillCircle(s.points[0], s.points[1], Math.max(1.5f, s.strokeWidth * 0.5f), Brush.solid(color));
            return;
        }
        Stroke stroke = makeStroke(s, color);
        g.drawPath(p -> {
            p.moveTo(s.points[0], s.points[1]);
            for (int i = 1; i < s.pointCount; i++) {
                p.lineTo(s.points[i * 2], s.points[i * 2 + 1]);
            }
        }, null, stroke);
    }

    private static void renderRect(DrawScope g, ShapeItem s, float radius) {
        float x = Math.min(s.x1, s.x2);
        float y = Math.min(s.y1, s.y2);
        float w = Math.max(2f, Math.abs(s.x2 - s.x1));
        float h = Math.max(2f, Math.abs(s.y2 - s.y1));
        float r = Math.min(radius, Math.min(w, h) * 0.4f);

        if (s.fillStyle == FillStyle.SOLID) {
            g.fillRoundRect(x, y, w, h, r, Brush.solid(s.primaryColor));
        } else if (s.fillStyle == FillStyle.GRADIENT) {
            g.fillRoundRect(x, y, w, h, r, Brush.linear(x, y, x + w, y + h,
                    Brush.stop(s.primaryColor, 0), Brush.stop(s.secondaryColor, 255)));
        }
        if (s.fillStyle == FillStyle.OUTLINE || s.dashed) {
            g.drawRoundRect(x, y, w, h, r, makeStroke(s, s.fillStyle == FillStyle.OUTLINE ? s.primaryColor : s.secondaryColor));
        }
    }

    private static void renderCircle(DrawScope g, ShapeItem s) {
        float cx = (s.x1 + s.x2) * 0.5f;
        float cy = (s.y1 + s.y2) * 0.5f;
        float dx = (s.x2 - s.x1) * 0.5f;
        float dy = (s.y2 - s.y1) * 0.5f;
        float r = Math.max(2f, (float) Math.hypot(dx, dy));

        if (s.fillStyle == FillStyle.SOLID) {
            g.fillCircle(cx, cy, r, Brush.solid(s.primaryColor));
        } else if (s.fillStyle == FillStyle.GRADIENT) {
            g.fillCircle(cx, cy, r, Brush.radial(cx - r * 0.25f, cy - r * 0.25f, cx + r, cy + r,
                    Brush.stop(s.primaryColor, 0), Brush.stop(s.secondaryColor, 255)));
        }
        if (s.fillStyle == FillStyle.OUTLINE || s.dashed) {
            g.drawCircle(cx, cy, r, makeStroke(s, s.fillStyle == FillStyle.OUTLINE ? s.primaryColor : s.secondaryColor));
        }
    }

    private static void renderTriangle(DrawScope g, ShapeItem s) {
        float left = Math.min(s.x1, s.x2);
        float right = Math.max(s.x1, s.x2);
        float top = Math.min(s.y1, s.y2);
        float bottom = Math.max(s.y1, s.y2);
        float midX = (left + right) * 0.5f;

        Brush fill = makeFill(s, left, top, right, bottom);
        Stroke stroke = (s.fillStyle == FillStyle.OUTLINE || s.dashed)
                ? makeStroke(s, s.fillStyle == FillStyle.OUTLINE ? s.primaryColor : s.secondaryColor)
                : null;
        g.drawPath(p -> p.moveTo(midX, top).lineTo(right, bottom).lineTo(left, bottom).lineTo(midX, top),
                fill, stroke);
    }

    private static void renderStar(DrawScope g, ShapeItem s) {
        float cx = (s.x1 + s.x2) * 0.5f;
        float cy = (s.y1 + s.y2) * 0.5f;
        float outerR = Math.max(4f, Math.max(Math.abs(s.x2 - s.x1), Math.abs(s.y2 - s.y1)) * 0.5f);
        float innerR = outerR * 0.42f;

        Brush fill = makeFill(s, cx - outerR, cy - outerR, cx + outerR, cy + outerR);
        Stroke stroke = (s.fillStyle == FillStyle.OUTLINE || s.dashed)
                ? makeStroke(s, s.fillStyle == FillStyle.OUTLINE ? s.primaryColor : s.secondaryColor)
                : null;
        g.drawPath(p -> {
            for (int i = 0; i < 10; i++) {
                double angle = -Math.PI / 2.0 + i * (Math.PI / 5.0);
                float r = (i % 2 == 0) ? outerR : innerR;
                float px = cx + (float) (Math.cos(angle) * r);
                float py = cy + (float) (Math.sin(angle) * r);
                if (i == 0) p.moveTo(px, py);
                else p.lineTo(px, py);
            }
            p.lineTo(cx, cy - outerR);
        }, fill, stroke);
    }

    private static Brush makeFill(ShapeItem s, float x1, float y1, float x2, float y2) {
        if (s.fillStyle == FillStyle.SOLID) return Brush.solid(s.primaryColor);
        if (s.fillStyle == FillStyle.GRADIENT) {
            return Brush.linear(x1, y1, x2, y2,
                    Brush.stop(s.primaryColor, 0), Brush.stop(s.secondaryColor, 255));
        }
        return null;
    }

    private static Stroke makeStroke(ShapeItem s, int color) {
        Stroke st = new Stroke(Math.max(1f, s.strokeWidth), color)
                .cap(Stroke.Cap.ROUND)
                .join(Stroke.Join.ROUND);
        return s.dashed ? st.dash(DASH_PATTERN) : st;
    }

    private static boolean isDark(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) < 128_000;
    }
}
