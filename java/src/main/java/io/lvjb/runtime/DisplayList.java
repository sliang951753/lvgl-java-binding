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
         * zoom 256 = 100%; angle in 0.1-degree units. */
        public Builder imageDraw(float x, float y, int zoom, int angle, String fsPath) {
            if (fsPath == null || fsPath.isEmpty()) throw new IllegalArgumentException("fsPath");
            if (zoom <= 0) throw new IllegalArgumentException("zoom > 0");
            cmd(CMD_IMAGE_DRAW);
            f32(x); f32(y);
            i32(zoom); i32(angle);
            str(fsPath);
            return this;
        }

        public DisplayList build() {
            if (inPath) throw new IllegalStateException("path not closed");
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