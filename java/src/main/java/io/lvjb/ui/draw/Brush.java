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

    /** Picture fill: "A:" file, "J:" jar asset, "C:" exported canvas. */
    public static Brush image(String src) { return new Image(src); }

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

    public static final class Image extends Brush {
        public final String src;
        Image(String src) {
            if (src == null || src.isEmpty()) throw new IllegalArgumentException("src");
            this.src = src;
        }
    }
}