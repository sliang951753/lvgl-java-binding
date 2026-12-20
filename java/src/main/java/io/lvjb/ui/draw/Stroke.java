package io.lvjb.ui.draw;

import io.lvjb.runtime.Color;

/**
 * Stroke style (U1c): width + cap + join + optional dash. Strong types,
 * no raw cap/join integers in user code. Dash note: LVGL 9.6 SW renders
 * even-count patterns solid — prefer odd counts like {10,6,2,6}.
 */
public final class Stroke {
    public enum Cap { BUTT, ROUND, SQUARE }
    public enum Join { MITER, ROUND, BEVEL }

    public final float width;
    public final Color color;
    public final Cap cap;
    public final Join join;
    public final float[] dash;          // null = solid
    public final int miterLimit;        // 0 = renderer default

    public Stroke(float width, int argb) {
        this(width, Color.of(argb), Cap.BUTT, Join.MITER, null, 0);
    }

    public Stroke(float width, Color color, Cap cap, Join join,
                  float[] dash, int miterLimit) {
        if (width <= 0) throw new IllegalArgumentException("width > 0");
        if (dash != null && dash.length > 16) throw new IllegalArgumentException("dash <= 16");
        this.width = width;
        this.color = color;
        this.cap = cap;
        this.join = join;
        this.dash = dash == null ? null : dash.clone();
        this.miterLimit = miterLimit;
    }

    public Stroke cap(Cap c) { return new Stroke(width, color, c, join, dash, miterLimit); }
    public Stroke join(Join j) { return new Stroke(width, color, cap, j, dash, miterLimit); }
    public Stroke dash(float... pattern) { return new Stroke(width, color, cap, join, pattern, miterLimit); }

    /** Wire codes: LvVectorStrokeCap BUTT=0 SQUARE=1 ROUND=2;
     *  LvVectorStrokeJoin MITER=0 BEVEL=1 ROUND=2 (NOT enum ordinal). */
    public int capWire() {
        switch (cap) {
            case BUTT: return io.lvjb.generated.LvVectorStrokeCap.BUTT;
            case SQUARE: return io.lvjb.generated.LvVectorStrokeCap.SQUARE;
            default: return io.lvjb.generated.LvVectorStrokeCap.ROUND;
        }
    }
    public int joinWire() {
        switch (join) {
            case MITER: return io.lvjb.generated.LvVectorStrokeJoin.MITER;
            case BEVEL: return io.lvjb.generated.LvVectorStrokeJoin.BEVEL;
            default: return io.lvjb.generated.LvVectorStrokeJoin.ROUND;
        }
    }
}