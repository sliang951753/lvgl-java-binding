package io.lvjb.ui.draw;

import io.lvjb.runtime.DisplayList;

import java.util.function.Consumer;

/**
 * Compose/SwiftUI-shaped drawing surface over DisplayList.Builder (U1c,
 * docs/plan-declarative.md §3 + contract C6).
 *
 * The idiom is SCOPED LAMBDAS: withTransform / withClip wrap user code
 * in try/finally so an early return or a thrown exception can never
 * unbalance the SAVE/RESTORE or CLIP stack. Raw save()/restore() remain
 * available for advanced cases but are the exception, not the rule.
 *
 * All shapes here are VECTOR-family (path ops) — they honor the scope
 * matrix. Native ops (rect/text rasterizers) stay absolute in wire v1;
 * drawText therefore renders untransformed (documented R3: rotating
 * text is not silently mis-rendered, it is simply not transformed).
 *
 * State reads inside the draw lambda are tracked by the Host (C4b):
 * draw-only invalidation re-runs this lambda and re-collects its reads.
 */
public final class DrawScope {

    /** Layout-fed size (SIZE_CHANGED) or explicit fallback; w/h > 0 when
     *  the Host invokes user code (contract C5 gates the first frame). */
    public static final class Size {
        public final float w, h;
        public Size(float w, float h) { this.w = w; this.h = h; }
    }

    /** Transform configuration handed to withTransform's first lambda. */
    public static final class TransformScope {
        private final DrawScope s;
        TransformScope(DrawScope s) { this.s = s; }
        public TransformScope translate(float dx, float dy) { s.b.translate(dx, dy); return this; }
        public TransformScope rotate(float deg) { s.b.rotate(deg); return this; }
        public TransformScope rotate(float deg, float px, float py) {
            s.b.translate(px, py); s.b.rotate(deg); s.b.translate(-px, -py); return this;
        }
        public TransformScope scale(float sx, float sy) { s.b.scale(sx, sy); return this; }
        public TransformScope scale(float sx, float sy, float px, float py) {
            s.b.translate(px, py); s.b.scale(sx, sy); s.b.translate(-px, -py); return this;
        }
    }

    private final DisplayList.Builder b;
    private final Size size;
    private final TransformScope ts = new TransformScope(this);
    private boolean strokeExtDirty;

    /** Host-owned construction (io.lvjb.ui); app code receives instances. */
    public DrawScope(DisplayList.Builder b, Size size) { this.b = b; this.size = size; }

    public Size size() { return size; }

    // --- scoped lambdas (C6: try/finally, exception-safe) ------------------

    /** withTransform({ translate/rotate/scale }, { drawing }): the scope
     *  matrix is pushed, configured, and ALWAYS restored. */
    public void withTransform(Consumer<TransformScope> transform, Runnable body) {
        b.save();
        try {
            transform.accept(ts);
            body.run();
        } finally {
            b.restore();
        }
    }

    /** withClip(x,y,w,h,radius, { drawing }): everything inside renders
     *  clipped to the rect; ALWAYS closed, even on throw. */
    public void withClip(float x, float y, float w, float h, int radius, Runnable body) {
        b.clipBegin(x, y, w, h, radius);
        try {
            body.run();
        } finally {
            b.clipEnd();
        }
    }

    /** Blurs the existing backdrop inside (x,y,w,h) with blurRadius and cornerRadius. */
    public void blur(float x, float y, float w, float h, int blurRadius, int cornerRadius) {
        b.blur(x, y, w, h, blurRadius, cornerRadius, 0);
    }

    /** withBlendMode(lvVectorBlend, { drawing }): applies a vector blend mode
     *  (e.g. {@code LvVectorBlend.BLEND_MULTIPLY}) for the scope and ALWAYS
     *  restores {@code SRC_OVER} (0), even on throw. */
    public void withBlendMode(int lvVectorBlend, Runnable body) {
        b.blendMode(lvVectorBlend);
        try {
            body.run();
        } finally {
            b.blendMode(0);
        }
    }

    /** withLayer(alpha, x,y,w,h, { drawing }): renders the body into a group
     *  bounded by the rect (pass the content bbox, NOT the whole canvas, to keep
     *  the offscreen buffer small), then composites it back at {@code alpha}
     *  (0..255). alpha &lt; 255 flattens the group to ONE image before applying
     *  opacity (correct group-opacity); alpha 255 keeps the zero-copy fast path.
     *  ALWAYS closed, even on throw (lesson 140). */
    public void withLayer(int alpha, float x, float y, float w, float h, Runnable body) {
        b.clipBegin(x, y, w, h, 0, alpha);
        try {
            body.run();
        } finally {
            b.clipEnd();
        }
    }

    /** withLayer(alpha, lvVectorBlend, x,y,w,h, { drawing }): as above, with a
     *  vector blend mode applied to the enclosed ops and ALWAYS restored. */
    public void withLayer(int alpha, int lvVectorBlend, float x, float y, float w, float h,
                          Runnable body) {
        b.clipBegin(x, y, w, h, 0, alpha);
        b.blendMode(lvVectorBlend);
        try {
            body.run();
        } finally {
            b.blendMode(0);
            b.clipEnd();
        }
    }

    // --- shapes (vector family: honor the scope matrix) ---------------------

    public void fillRect(float x, float y, float w, float h, Brush brush) {
        fillRoundRect(x, y, w, h, 0, brush);
    }

    public void fillRoundRect(float x, float y, float w, float h, float radius, Brush brush) {
        shape(() -> b.appendRect(x, y, w, h, radius, radius), brush);
    }

    public void fillCircle(float cx, float cy, float radius, Brush brush) {
        shape(() -> b.appendCircle(cx, cy, radius, radius), brush);
    }

    /** Filled pie/arc slice (pie=true) or arc segment. */
    public void fillArc(float cx, float cy, float radius,
                        float startDeg, float sweepDeg, boolean pie, Brush brush) {
        shape(() -> b.appendArc(cx, cy, radius, startDeg, sweepDeg, pie), brush);
    }

    public void drawLine(float x1, float y1, float x2, float y2, Stroke stroke) {
        b.beginPath(0);
        b.moveTo(x1, y1);
        b.lineTo(x2, y2);
        strokeOpenWith(stroke);          // op 44: no close chord
        b.close();
    }

    /** Open gauge arc: center/radius/start/sweep degrees, stroked end-to-end
     *  with NO chord between the endpoints (op 44 STROKE_OPEN). */
    public void drawArc(float cx, float cy, float radius,
                        float startDeg, float sweepDeg, Stroke stroke) {
        b.beginPath(0);
        b.appendArc(cx, cy, radius, startDeg, sweepDeg, false);
        strokeOpenWith(stroke);
        b.close();
    }

    /** Stroke a rounded-rect outline. */
    public void drawRoundRect(float x, float y, float w, float h, float radius, Stroke stroke) {
        b.beginPath(0);
        b.appendRect(x, y, w, h, radius, radius);
        b.close();
        strokeWith(stroke);
    }

    public void drawCircle(float cx, float cy, float radius, Stroke stroke) {
        b.beginPath(0);
        b.appendCircle(cx, cy, radius, radius);
        b.close();
        strokeWith(stroke);
    }

    /** True ellipse (oval) fill via two SVG elliptical arcs — no polygon facets
     *  (lesson 138). Bounds (x,y,w,h). */
    public void fillOval(float x, float y, float w, float h, Brush brush) {
        drawPath(p -> ovalPath(p, x, y, w, h), brush, null);
    }

    /** True ellipse (oval) outline (lesson 138). */
    public void drawOval(float x, float y, float w, float h, Stroke stroke) {
        drawPath(p -> ovalPath(p, x, y, w, h), null, stroke);
    }

    private static void ovalPath(PathBuilder p, float x, float y, float w, float h) {
        float cx = x + w * 0.5f, cy = y + h * 0.5f, rx = w * 0.5f, ry = h * 0.5f;
        p.moveTo(cx + rx, cy);
        p.arcTo(rx, ry, 0, false, true, cx - rx, cy);
        p.arcTo(rx, ry, 0, false, true, cx + rx, cy);
    }

    /** Draw `count` points from interleaved [x0,y0,...] as filled dots (lesson 138). */
    public void drawPoints(float[] xy, int count, float radius, Brush brush) {
        for (int i = 0; i < count; i++) {
            fillCircle(xy[i * 2], xy[i * 2 + 1], radius, brush);
        }
    }

    /** Conical (sweep) gradient fill approximated as a fan of solid-color pie
     *  wedges around (cx,cy). LVGL's vector API exposes only linear/radial, so we
     *  sample the stops into N wedges (lesson 138). Forms a filled circle of the
     *  given radius; clip/scale the scope for other shapes. */
    public void fillSweep(float cx, float cy, float radius, Brush.Sweep sweep) {
        final int n = 72;
        float step = 360f / n;
        for (int i = 0; i < n; i++) {
            int col = sampleStops(sweep.stops, i / (float) n);
            fillArc(cx, cy, radius, sweep.startDeg + i * step, step + 0.6f, true, Brush.solid(col));
        }
    }

    /** Sample a gradient stop list at t in [0,1] (stops carry frac 0..255). */
    static int sampleStops(DisplayList.Stop[] stops, float t) {
        int target = Math.round(t * 255f);
        if (target <= stops[0].frac) return stops[0].color.argb;
        int last = stops.length - 1;
        if (target >= stops[last].frac) return stops[last].color.argb;
        for (int i = 1; i <= last; i++) {
            if (target <= stops[i].frac) {
                DisplayList.Stop a = stops[i - 1], b = stops[i];
                float f = (target - a.frac) / (float) (b.frac - a.frac);
                return lerpArgb(a.color.argb, b.color.argb, f);
            }
        }
        return stops[last].color.argb;
    }

    private static int lerpArgb(int c0, int c1, float f) {
        int a0 = (c0 >>> 24) & 0xFF, a1 = (c1 >>> 24) & 0xFF;
        int r0 = (c0 >> 16) & 0xFF, r1 = (c1 >> 16) & 0xFF;
        int g0 = (c0 >> 8) & 0xFF, g1 = (c1 >> 8) & 0xFF;
        int b0 = c0 & 0xFF, b1 = c1 & 0xFF;
        int a = Math.round(a0 + (a1 - a0) * f);
        int r = Math.round(r0 + (r1 - r0) * f);
        int g = Math.round(g0 + (g1 - g0) * f);
        int b = Math.round(b0 + (b1 - b0) * f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Arbitrary path: path ops via the lambda, then fill and/or stroke.
     *  Stroke-only paths stay OPEN (op 44): no chord between the endpoints
     *  (gauge arcs, polylines). With a fill the path closes as before. */
    public void drawPath(Consumer<PathBuilder> path, Brush fill, Stroke stroke) {
        b.beginPath(0);
        path.accept(new PathBuilder(b));
        if (fill instanceof Brush.Image) {
            paint(fill);                 // open-path flush
            b.close();
            if (stroke != null) strokeWith(stroke);
        } else if (fill == null && stroke != null) {
            strokeOpenWith(stroke);      // op 44: stroke without close chord
            b.close();
        } else {
            b.close();                   // fillGrad requires a closed path
            if (fill != null) paint(fill);
            if (stroke != null) strokeWith(stroke);
        }
    }

    /** Text — honors {@link #withTransform} (translate, rotate, scale) for
     *  built-in, node-bound, and arbitrary-size {@link TextStyle#ttf} fonts. */
    public void drawText(String text, float x, float y, TextStyle style) {
        if (style.fontFamily != null) {
            b.textTtf(x, y, style.fontSize, style.align, style.fontStyle,
                    style.color, style.fontFamily, text);
        } else {
            int fontId = style.montserratSize != 0
                    ? style.montserratSize : DisplayList.FONT_BOUND;
            b.text(x, y, fontId, style.align, style.color, text);
        }
    }

    // --- native draw family (absolute coords, no scope matrix) ------------

    /** Filled triangle with a vertical/horizontal gradient whose stops
     *  carry PER-STOP opacity (SwiftUI LinearGradient shape). Native op:
     *  object-local absolute coords, NOT transformed by withTransform.
     *  gradDir: DisplayList.Builder.TRI_GRAD_VER_STOPS / HOR_STOPS. */
    public void fillTriangle(float x1, float y1, float x2, float y2, float x3, float y3,
                             int gradDir, DisplayList.Stop... stops) {
        b.triangleStops(x1, y1, x2, y2, x3, y3, io.lvjb.runtime.Color.of(0xFF000000),
                gradDir, stops);
    }

    /** Solid triangle (native op, absolute coords). */
    public void fillTriangle(float x1, float y1, float x2, float y2, float x3, float y3,
                             io.lvjb.runtime.Color color) {
        b.triangle(x1, y1, x2, y2, x3, y3, color, 0, null);
    }

    /** Gradient rect fill (native lv_draw_fill): per-stop opa honored for
     *  LINEAR/RADIAL (dir 3/4); VER/HOR use the simple 2-stop form. */
    public void fillRectNative(float x, float y, float w, float h, int radius,
                               io.lvjb.runtime.Color bg, int gradDir,
                               io.lvjb.runtime.Color grad,
                               float gx1, float gy1, float gx2, float gy2,
                               int gradRadius, DisplayList.Stop... stops) {
        b.fillRect(x, y, w, h, radius, bg, gradDir, grad,
                gx1, gy1, gx2, gy2, gradRadius, stops);
    }

    // --- raw escape hatches --------------------------------------------------

    public void save() { b.save(); }
    public void restore() { b.restore(); }
    /** Direct builder access for ops DrawScope doesn't wrap yet. */
    public DisplayList.Builder raw() { return b; }

    // --- internals -----------------------------------------------------------

    /** Canonical wire order: begin, shape, CLOSE, paint. fillGrad requires
     *  a closed path; fillImage requires an OPEN one (flush before close);
     *  C replay keeps the path pointer across CLOSE so both flush. */
    private void shape(Runnable append, Brush brush) {
        b.beginPath(0);
        append.run();
        if (brush instanceof Brush.Image) {
            paint(brush);                // open-path flush
            b.close();
        } else {
            b.close();
            paint(brush);
        }
    }

    private void paint(Brush brush) {
        if (brush instanceof Brush.Solid) {
            b.fill(((Brush.Solid) brush).color);
        } else if (brush instanceof Brush.Linear) {
            Brush.Linear g = (Brush.Linear) brush;
            b.fillGrad(3, 0, g.x1, g.y1, g.x2, g.y2, g.stops);
        } else if (brush instanceof Brush.Radial) {
            Brush.Radial g = (Brush.Radial) brush;
            b.fillGrad(4, 0, g.cx, g.cy, g.ex, g.ey, g.stops);
        } else if (brush instanceof Brush.Image) {
            // fillImage needs an OPEN path: re-open the same shape is not
            // possible generically — image brushes go through drawPath.
            b.fillImage(0, 0, ((Brush.Image) brush).src);
        } else if (brush instanceof Brush.PatternBrush) {
            Brush.PatternBrush p = (Brush.PatternBrush) brush;
            b.fillPattern(p.pattern.wireId, p.scale, p.fg, p.bg);
        } else if (brush instanceof Brush.Sweep) {
            throw new IllegalArgumentException("Sweep brush: use DrawScope.fillSweep (conical wedge fan)");
        } else {
            throw new IllegalArgumentException("unknown brush");
        }
    }

    private void applyStrokeExt(Stroke s) {
        if (s.dash != null || s.miterLimit != 0) {
            b.strokeExt(s.miterLimit, s.dash);
            strokeExtDirty = true;
        } else if (strokeExtDirty) {
            b.strokeExt(0);
            strokeExtDirty = false;
        }
    }

    private void strokeWith(Stroke s) {
        applyStrokeExt(s);
        b.stroke(s.width, s.color, s.capWire(), s.joinWire());
    }

    /** Op 44: same stroke state, but the path is flushed OPEN (no chord). */
    private void strokeOpenWith(Stroke s) {
        applyStrokeExt(s);
        b.strokeOpen(s.width, s.color, s.capWire(), s.joinWire());
    }

    /** Path commands inside drawPath (vector family). */
    public static final class PathBuilder {
        private final DisplayList.Builder b;
        PathBuilder(DisplayList.Builder b) { this.b = b; }
        public PathBuilder moveTo(float x, float y) { b.moveTo(x, y); return this; }
        public PathBuilder lineTo(float x, float y) { b.lineTo(x, y); return this; }
        public PathBuilder quadTo(float x1, float y1, float x2, float y2) {
            b.quadTo(x1, y1, x2, y2); return this;
        }
        public PathBuilder cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            b.cubicTo(x1, y1, x2, y2, x3, y3); return this;
        }
        public PathBuilder arcTo(float rx, float ry, float rotDeg,
                                 boolean largeArc, boolean clockwise, float x, float y) {
            b.arcTo(rx, ry, rotDeg, largeArc, clockwise, x, y); return this;
        }
        public PathBuilder appendRect(float x, float y, float w, float h, float r) {
            b.appendRect(x, y, w, h, r, r); return this;
        }
        public PathBuilder appendCircle(float cx, float cy, float r) {
            b.appendCircle(cx, cy, r, r); return this;
        }
    }
}