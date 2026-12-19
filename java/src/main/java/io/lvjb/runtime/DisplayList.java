package io.lvjb.runtime;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import io.lvjb.generated.LvVectorPathOp;

/**
 * Retained vector display list: immutable, content-hashed command buffer.
 * Sent as PropId.DISPLAY_LIST blob; C compiles once per hash and replays
 * into lv_vector_* on the render thread (design-events-and-vector.md §2).
 *
 * Wire format v1 (LE):
 *   u16 version=1 | u16 cmd_count | commands...
 *   PATH_BEGIN: u8=1 | u8 quality
 *   MOVE_TO:    u8=2 | f32 x | f32 y
 *   LINE_TO:    u8=3 | f32 x | f32 y
 *   QUAD_TO:    u8=4 | 4 x f32
 *   CUBIC_TO:   u8=5 | 6 x f32
 *   CLOSE:      u8=6
 *   FILL:       u8=7 | u32 argb
 *   STROKE:     u8=8 | f32 width | u32 argb | u8 cap | u8 join
 *   TRANSFORM:  u8=9 | 6 x f32 (affine a b c d e f)
 */
public final class DisplayList {
    public static final int CMD_PATH_BEGIN = 1;
    public static final int CMD_MOVE_TO = 2;
    public static final int CMD_LINE_TO = 3;
    public static final int CMD_QUAD_TO = 4;
    public static final int CMD_CUBIC_TO = 5;
    public static final int CMD_CLOSE = 6;
    public static final int CMD_FILL = 7;
    public static final int CMD_STROKE = 8;
    public static final int CMD_TRANSFORM = 9;

    private final byte[] bytes;
    private final int hash;

    private DisplayList(byte[] bytes) {
        this.bytes = bytes;
        this.hash = java.util.Arrays.hashCode(bytes);
    }

    public byte[] bytes() { return bytes.clone(); }
    public int contentHash() { return hash; }
    public int size() { return bytes.length; }

    @Override public boolean equals(Object o) {
        return o instanceof DisplayList && java.util.Arrays.equals(((DisplayList) o).bytes, bytes);
    }
    @Override public int hashCode() { return hash; }

    public static Builder builder() { return new Builder(); }

    /** Gradient stop: color + position 0..255 (D1e, ops 21/29). */
    public static final class Stop {
        public final Color color;
        public final int frac;
        public Stop(Color color, int frac) {
            if (frac < 0 || frac > 255) throw new IllegalArgumentException("frac 0..255");
            this.color = color; this.frac = frac;
        }
    }

    public static final class Builder {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final ByteBuffer tmp = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        private int cmdCount;
        private boolean inPath;

        private void cmd(int op) { out.write(op); cmdCount++; }
        private void f32(float v) {
            tmp.clear(); tmp.putFloat(v);
            out.write(tmp.array(), 0, 4);
        }
        private void u32(int v) {
            tmp.clear(); tmp.putInt(v);
            out.write(tmp.array(), 0, 4);
        }

        public Builder beginPath(int quality) {
            if (inPath) throw new IllegalStateException("path already open");
            cmd(CMD_PATH_BEGIN); out.write(quality); inPath = true; return this;
        }
        public Builder moveTo(float x, float y) { needPath(); cmd(CMD_MOVE_TO); f32(x); f32(y); return this; }
        public Builder lineTo(float x, float y) { needPath(); cmd(CMD_LINE_TO); f32(x); f32(y); return this; }
        public Builder quadTo(float x1, float y1, float x2, float y2) {
            needPath(); cmd(CMD_QUAD_TO); f32(x1); f32(y1); f32(x2); f32(y2); return this;
        }
        public Builder cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            needPath(); cmd(CMD_CUBIC_TO); f32(x1); f32(y1); f32(x2); f32(y2); f32(x3); f32(y3); return this;
        }
        public Builder close() { needPath(); cmd(CMD_CLOSE); inPath = false; return this; }
        public Builder fill(Color c) { cmd(CMD_FILL); u32(c.argb); return this; }
        public Builder stroke(float width, Color c, int cap, int join) {
            cmd(CMD_STROKE); f32(width); u32(c.argb); out.write(cap); out.write(join); return this;
        }
        public Builder transform(float a, float b, float c, float d, float e, float f) {
            cmd(CMD_TRANSFORM); f32(a); f32(b); f32(c); f32(d); f32(e); f32(f); return this;
        }

        // ---- D1d: internal clip regions (ops 10/11) -------------------------
        // Everything between clipBegin and clipEnd — BOTH families — renders
        // into an offscreen sub-layer clipped to the rect (object-local),
        // optionally with rounded corners, then blends back. This is how a
        // custom widget does PARTIAL FILLS: draw the full-size gradient bar
        // inside a clip whose width tracks the value. Nesting supported.
        // Not allowed inside an open path; must be balanced.

        public static final int CMD_CLIP_BEGIN = 10, CMD_CLIP_END = 11;
        private int clipDepth;

        /** Open a clip region. radius 0 = sharp corners. */
        public Builder clipBegin(float x, float y, float w, float h, int radius) {
            if (inPath) throw new IllegalStateException("clip inside open path");
            if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
            if (radius < 0) throw new IllegalArgumentException("radius >= 0");
            if (clipDepth >= 8) throw new IllegalStateException("clip nesting > 8");
            cmd(CMD_CLIP_BEGIN);
            f32(x); f32(y); f32(w); f32(h); i32(radius);
            clipDepth++;
            return this;
        }

        /** Close the innermost clip region. */
        public Builder clipEnd() {
            if (inPath) throw new IllegalStateException("clip inside open path");
            if (clipDepth == 0) throw new IllegalStateException("no open clip");
            cmd(CMD_CLIP_END);
            clipDepth--;
            return this;
        }

        private void needPath() {
            if (!inPath) throw new IllegalStateException("no open path");
        }

        // ---- D1: LVGL-native draw family (ops 16+) --------------------------
        // Independent of path state: these dispatch to LVGL's own rasterizers
        // (lv_draw_rect/arc/line/label/image). Object-local coordinates; the
        // vector transform() does NOT apply to them.

        public static final int CMD_RECT = 16, CMD_ARC_DRAW = 17,
                CMD_LINE_DRAW = 18, CMD_TEXT = 19, CMD_IMAGE_DRAW = 20;

        private void i32(int v) {
            tmp.clear(); tmp.putInt(v);
            out.write(tmp.array(), 0, 4);
        }
        private void str(String s) {
            byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (b.length > 0xFFFF) throw new IllegalArgumentException("string too long");
            tmp.clear(); tmp.putShort((short) b.length);
            out.write(tmp.array(), 0, 2);
            out.write(b, 0, b.length);
        }

        /** Rounded rect: bg color + optional 2-stop gradient + border.
         * gradDir: 0 none, 1 VER, 2 HOR (LvGradDir order). borderWidth 0
         * disables the border; fullSide draws all four sides. */
        public Builder rect(float x, float y, float w, float h, int radius,
                            Color bg, int gradDir, Color grad,
                            Color border, int borderWidth, boolean fullSide) {
            if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
            if (gradDir < 0 || gradDir > 2) throw new IllegalArgumentException("gradDir");
            cmd(CMD_RECT);
            f32(x); f32(y); f32(w); f32(h);
            i32(radius); u32(bg.argb);
            out.write(gradDir);
            u32(grad != null ? grad.argb : 0);
            u32(border != null ? border.argb : 0);
            i32(borderWidth);
            out.write(fullSide ? 1 : 0);
            return this;
        }

        /** Arc stroke: center, radius, start/end degrees, thickness. */
        public Builder arcDraw(float cx, float cy, int radius,
                               float startDeg, float endDeg, int width,
                               Color color, boolean rounded) {
            if (radius < 0 || radius > 0xFFFF) throw new IllegalArgumentException("radius");
            if (width <= 0) throw new IllegalArgumentException("width > 0");
            cmd(CMD_ARC_DRAW);
            f32(cx); f32(cy); i32(radius);
            f32(startDeg); f32(endDeg);
            i32(width); u32(color.argb);
            out.write(rounded ? 1 : 0);
            return this;
        }

        /** Straight line between two points (polyline: use path ops). */
        public Builder lineDraw(float x1, float y1, float x2, float y2,
                                int width, Color color, boolean rounded) {
            if (width <= 0) throw new IllegalArgumentException("width > 0");
            cmd(CMD_LINE_DRAW);
            f32(x1); f32(y1); f32(x2); f32(y2);
            i32(width); u32(color.argb);
            out.write(rounded ? 1 : 0);
            return this;
        }

        /** Text with a built-in montserrat font (size id 12/14/16/18/20/24/28).
         * align: LvTextAlign value. UTF-8; heap-owned on the C side. */
        public Builder text(float x, float y, int fontSizeId, int align,
                            Color color, String text) {
            switch (fontSizeId) {
                case 12: case 14: case 16: case 18: case 20: case 24: case 28: break;
                default: throw new IllegalArgumentException("font size " + fontSizeId);
            }
            if (text == null || text.isEmpty()) throw new IllegalArgumentException("text");
            cmd(CMD_TEXT);
            f32(x); f32(y);
            out.write(fontSizeId); out.write(align);
            u32(color.argb);
            str(text);
            return this;
        }

        /** Image from an LVGL fs path ("A:/..." file or "J:name" jar asset).
         * zoom 256 = 100%; angle in 0.1-degree units.
         * (x,y) is the VISIBLE top-left of the transformed image: the C side
         * passes the unscaled source box to lv_draw_image (which scales around
         * the src-center pivot itself) and offsets it so the bbox lands here. */
        public Builder imageDraw(float x, float y, int zoom, int angle, String fsPath) {
            if (fsPath == null || fsPath.isEmpty()) throw new IllegalArgumentException("fsPath");
            if (zoom <= 0) throw new IllegalArgumentException("zoom > 0");
            cmd(CMD_IMAGE_DRAW);
            f32(x); f32(y);
            i32(zoom); i32(angle);
            str(fsPath);
            return this;
        }

        // ---- D1e: complete the native draw family (ops 21..29) --------------
        // One wire op per public lv_draw_* entry point. All object-local coords.

        public static final int CMD_FILL_RECT = 21, CMD_BORDER = 22,
                CMD_BOX_SHADOW = 23, CMD_TRIANGLE = 24, CMD_BLUR = 25,
                CMD_MASK_RECT = 26, CMD_TEXT_EXT = 27, CMD_LINE_EXT = 28,
                CMD_FILL_GRAD = 29;

        private void stops(Stop[] stops) {
            if (stops == null || stops.length < 2 || stops.length > 4)
                throw new IllegalArgumentException("2..4 stops");
            out.write(stops.length);
            for (Stop s : stops) { u32(s.color.argb); out.write(s.frac); }
        }

        /** lv_draw_fill: solid or gradient rounded rect, no border.
         * gradDir: 0 none, 1 VER, 2 HOR (2-stop from bg/grad),
         * 3 LINEAR (from/to points, rect-local), 4 RADIAL (center + radius).
         * Complex dirs require stops (2..4). */
        public Builder fillRect(float x, float y, float w, float h, int radius,
                                Color bg, int gradDir, Color grad,
                                float gx1, float gy1, float gx2, float gy2,
                                int gradRadius, Stop[] stops) {
            if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
            if (gradDir < 0 || gradDir > 4) throw new IllegalArgumentException("gradDir");
            if (gradDir >= 3 && (stops == null || stops.length < 2))
                throw new IllegalArgumentException("complex gradient needs stops");
            cmd(CMD_FILL_RECT);
            f32(x); f32(y); f32(w); f32(h);
            i32(radius); u32(bg.argb);
            out.write(gradDir);
            u32(grad != null ? grad.argb : 0);
            if (gradDir >= 3) {
                f32(gx1); f32(gy1); f32(gx2); f32(gy2);
                i32(gradRadius);
                stops(stops);
            }
            return this;
        }

        /** Convenience: solid fill. */
        public Builder fillRect(float x, float y, float w, float h, int radius, Color bg) {
            return fillRect(x, y, w, h, radius, bg, 0, null, 0, 0, 0, 0, 0, null);
        }

        /** lv_draw_border: side-selective border. sides = OR of
         * BOTTOM=1, TOP=2, LEFT=4, RIGHT=8 (FULL=15). */
        public Builder border(float x, float y, float w, float h, int radius,
                              int width, Color color, int sides) {
            if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
            if (width <= 0) throw new IllegalArgumentException("width > 0");
            if ((sides & ~0x0F) != 0) throw new IllegalArgumentException("sides bits");
            cmd(CMD_BORDER);
            f32(x); f32(y); f32(w); f32(h);
            i32(radius); i32(width); u32(color.argb);
            out.write(sides);
            return this;
        }

        /** lv_draw_box_shadow: drop shadow for a rect (draw BEFORE the rect).
         * width = blur radius; spread grows the shadow rect; ofs shifts it.
         * bgCover=true hints the renderer the rect covers the shadow center. */
        public Builder boxShadow(float x, float y, float w, float h, int radius,
                                 int width, int spread, int ofsX, int ofsY,
                                 Color color, boolean bgCover) {
            if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
            if (width <= 0) throw new IllegalArgumentException("width > 0");
            cmd(CMD_BOX_SHADOW);
            f32(x); f32(y); f32(w); f32(h);
            i32(radius); i32(width); i32(spread); i32(ofsX); i32(ofsY);
            u32(color.argb);
            out.write(bgCover ? 1 : 0);
            return this;
        }

        /** lv_draw_triangle: 3 points + solid color or VER/HOR 2-stop gradient.
         * NOTE: LVGL 9.6 SW triangle renderer supports VER/HOR gradients only;
         * LINEAR/RADIAL fall back to solid (use fillRect for complex grads). */
        public Builder triangle(float x1, float y1, float x2, float y2, float x3, float y3,
                                Color color, int gradDir, Color grad) {
            if (gradDir < 0 || gradDir > 2) throw new IllegalArgumentException("gradDir 0..2");
            cmd(CMD_TRIANGLE);
            f32(x1); f32(y1); f32(x2); f32(y2); f32(x3); f32(y3);
            u32(color.argb);
            out.write(gradDir);
            u32(grad != null ? grad.argb : 0);
            return this;
        }

        /** lv_draw_blur: backdrop blur over a region (frosted-glass effect).
         * quality: 0 AUTO, 1 SPEED, 2 PRECISION. */
        public Builder blur(float x, float y, float w, float h,
                            int blurRadius, int cornerRadius, int quality) {
            if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
            if (blurRadius <= 0) throw new IllegalArgumentException("blurRadius > 0");
            if (quality < 0 || quality > 2) throw new IllegalArgumentException("quality");
            cmd(CMD_BLUR);
            f32(x); f32(y); f32(w); f32(h);
            i32(blurRadius); i32(cornerRadius);
            out.write(quality);
            return this;
        }

        /** lv_draw_mask_rect: mask the CURRENT layer. keepOutside=true rounds
         * the corners of the region; false clears everything outside it.
         * Most useful inside a clipBegin region or on a canvas. */
        public Builder maskRect(float x, float y, float w, float h,
                                int radius, boolean keepOutside) {
            if (w <= 0 || h <= 0) throw new IllegalArgumentException("w/h > 0");
            cmd(CMD_MASK_RECT);
            f32(x); f32(y); f32(w); f32(h);
            i32(radius);
            out.write(keepOutside ? 1 : 0);
            return this;
        }

        /** lv_draw_label with full options. Box w/h <= 0 = auto-size.
         * decor: 0 none, 1 underline, 2 strikethrough (OR-able).
         * flags: LvTextFlag bits (EXPAND=1, FIT=2, BREAK_ALL=4, RECOLOR=8). */
        public Builder textExt(float x, float y, float w, float h,
                               int fontSizeId, int align, Color color,
                               int letterSpace, int lineSpace, int decor, int flags,
                               String text) {
            switch (fontSizeId) {
                case 12: case 14: case 16: case 18: case 20: case 24: case 28: break;
                default: throw new IllegalArgumentException("font size " + fontSizeId);
            }
            if (text == null || text.isEmpty()) throw new IllegalArgumentException("text");
            cmd(CMD_TEXT_EXT);
            f32(x); f32(y); f32(w); f32(h);
            out.write(fontSizeId); out.write(align);
            u32(color.argb);
            i32(letterSpace); i32(lineSpace);
            out.write(decor); out.write(flags);
            str(text);
            return this;
        }

        /** lv_draw_line with dash pattern (dashWidth/dashGap 0 = solid).
         * Dash phase is absolute: x % (dash+gap) < dashWidth. */
        public Builder lineExt(float x1, float y1, float x2, float y2,
                               int width, Color color, boolean rounded,
                               int dashWidth, int dashGap) {
            if (width <= 0) throw new IllegalArgumentException("width > 0");
            if (dashWidth < 0 || dashGap < 0) throw new IllegalArgumentException("dash >= 0");
            cmd(CMD_LINE_EXT);
            f32(x1); f32(y1); f32(x2); f32(y2);
            i32(width); u32(color.argb);
            out.write(rounded ? 1 : 0);
            i32(dashWidth); i32(dashGap);
            return this;
        }

        /** Vector-family gradient fill for the CURRENT path (op 29).
         * dir: 3 LINEAR (p1->p2), 4 RADIAL (p1 center, p2 on end circle).
         * spread: 0 PAD, 1 REPEAT, 2 REFLECT. Emits after close(), like
         * fill()/stroke() — the C replay flushes the closed path with the
         * gradient active. */
        public Builder fillGrad(int dir, int spread,
                                float p1x, float p1y, float p2x, float p2y,
                                Stop[] stops) {
            if (inPath) throw new IllegalStateException("close the path before fillGrad");
            if (dir != 3 && dir != 4) throw new IllegalArgumentException("dir 3|4");
            if (spread < 0 || spread > 2) throw new IllegalArgumentException("spread");
            cmd(CMD_FILL_GRAD);
            out.write(dir); out.write(spread);
            f32(p1x); f32(p1y); f32(p2x); f32(p2y);
            stops(stops);
            return this;
        }

        public DisplayList build() {
            if (inPath) throw new IllegalStateException("path not closed");
            if (clipDepth != 0) throw new IllegalStateException("clip not closed");
            if (cmdCount > 0xFFFF) throw new IllegalStateException("too many commands");
            ByteBuffer hdr = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            hdr.putShort((short) 1).putShort((short) cmdCount);
            byte[] body = out.toByteArray();
            byte[] all = new byte[4 + body.length];
            System.arraycopy(hdr.array(), 0, all, 0, 4);
            System.arraycopy(body, 0, all, 4, body.length);
            return new DisplayList(all);
        }
    }
}