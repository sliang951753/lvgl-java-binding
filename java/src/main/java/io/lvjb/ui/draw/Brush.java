package io.lvjb.ui.draw;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;

/**
 * Paint description for vector fills (U1c, docs/plan-declarative.md §3).
 * Semantic wrapper over the wire's gradDir/stops integers — user code
 * never touches raw direction codes.
 *
 * Solid / LinearGradient / RadialGradient map to the vector-family
 * FILL (op 7) and FILL_GRAD (op 29). ImageBrush maps to FILL_IMAGE
 * (op 35, bbox units).
 */
public abstract class Brush {
    private Brush() {}

    public static Brush solid(int argb) { return new Solid(Color.of(argb)); }
    public static Brush solid(Color c) { return new Solid(c); }

    /** Linear ramp from (x1,y1) to (x2,y2), object-local coords. */
    public static Brush linear(float x1, float y1, float x2, float y2,
                               DisplayList.Stop... stops) {
        return new Linear(x1, y1, x2, y2, stops.clone());
    }

    /** Radial ramp: center (cx,cy), end circle through (ex,ey). */
    public static Brush radial(float cx, float cy, float ex, float ey,
                               DisplayList.Stop... stops) {
        return new Radial(cx, cy, ex, ey, stops.clone());
    }

    /** Conical (sweep) ramp around (cx,cy) starting at startDeg. Rendered via
     *  {@link DrawScope#fillSweep} as a wedge fan — LVGL's vector API has no
     *  native conical gradient (lesson 138). */
    public static Brush sweep(float cx, float cy, float startDeg,
                              DisplayList.Stop... stops) {
        return new Sweep(cx, cy, startDeg, stops.clone());
    }

    /** Picture fill: "A:" file, "J:" jar asset, "C:" exported canvas. */
    public static Brush image(String src) { return new Image(src); }

    /** Built-in tiled vector fill patterns (clipped to any path in C). */
    public enum Pattern {
        DENSE_75(1), DENSE_50(2), VERTICAL(3), HORIZONTAL(4),
        DIAG_DOWN(5), DIAG_UP(6), CHECKER_SMALL(7), CHECKER_LARGE(8);
        public final int wireId;
        Pattern(int wireId) { this.wireId = wireId; }
    }

    /** Procedural tiled pattern fill (clipped to the vector path under any transform). */
    public static Brush pattern(Pattern pattern, int fgArgb, int bgArgb) {
        return new PatternBrush(pattern, 1, Color.of(fgArgb), Color.of(bgArgb));
    }

    /** Procedural tiled pattern fill with explicit pixel scale (1..8). */
    public static Brush pattern(Pattern pattern, int scale, int fgArgb, int bgArgb) {
        return new PatternBrush(pattern, scale, Color.of(fgArgb), Color.of(bgArgb));
    }

    public static DisplayList.Stop stop(int argb, int frac) {
        return new DisplayList.Stop(Color.of(argb), frac);
    }

    public static final class Solid extends Brush {
        public final Color color;
        Solid(Color c) { this.color = c; }
    }

    public static final class Linear extends Brush {
        public final float x1, y1, x2, y2;
        public final DisplayList.Stop[] stops;
        Linear(float x1, float y1, float x2, float y2, DisplayList.Stop[] s) {
            if (s.length < 2) throw new IllegalArgumentException("gradient needs >= 2 stops");
            this.x1 = x1; this.y1 = y1; this.x2 = x2; this.y2 = y2; this.stops = s;
        }
    }

    public static final class Radial extends Brush {
        public final float cx, cy, ex, ey;
        public final DisplayList.Stop[] stops;
        Radial(float cx, float cy, float ex, float ey, DisplayList.Stop[] s) {
            if (s.length < 2) throw new IllegalArgumentException("gradient needs >= 2 stops");
            this.cx = cx; this.cy = cy; this.ex = ex; this.ey = ey; this.stops = s;
        }
    }

    /** Conical gradient descriptor (center + start angle + stops); see Brush.sweep. */
    public static final class Sweep extends Brush {
        public final float cx, cy, startDeg;
        public final DisplayList.Stop[] stops;
        Sweep(float cx, float cy, float startDeg, DisplayList.Stop[] s) {
            if (s.length < 2) throw new IllegalArgumentException("gradient needs >= 2 stops");
            this.cx = cx; this.cy = cy; this.startDeg = startDeg; this.stops = s;
        }
    }

    public static final class Image extends Brush {
        public final String src;
        Image(String src) {
            if (src == null || src.isEmpty()) throw new IllegalArgumentException("src");
            this.src = src;
        }
    }

    public static final class PatternBrush extends Brush {
        public final Pattern pattern;
        public final int scale;
        public final Color fg, bg;
        PatternBrush(Pattern pattern, int scale, Color fg, Color bg) {
            if (pattern == null) throw new IllegalArgumentException("pattern");
            if (scale < 1 || scale > 8) throw new IllegalArgumentException("scale 1..8");
            this.pattern = pattern; this.scale = scale; this.fg = fg; this.bg = bg;
        }
    }
}