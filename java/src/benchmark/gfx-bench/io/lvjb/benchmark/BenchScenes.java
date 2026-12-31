package io.lvjb.benchmark;

import io.lvjb.ui.El;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.DrawScope;
import io.lvjb.ui.draw.Stroke;
import io.lvjb.ui.draw.TextStyle;

/** Scene renderers for GfxBench. Vector scenes draw through a canvas DrawScope
 *  (DisplayList -> lv_draw_vector); the shadow scene uses El widgets with the
 *  SHADOW style prop. All scenes animate via the supplied angle so every frame
 *  is a full redraw (no cached-static shortcut). */
final class BenchScenes {
    private BenchScenes() {}

    private static int color(int n, int ka, int kb, int kc) {
        return 0xFF000000 | ((30 + (n * ka) % 220) << 16) | ((30 + (n * kb) % 220) << 8) | (30 + (n * kc) % 220);
    }

    static Brush fillFor(BenchConfig.Scene scene, int n, float x, float y, float w, float h) {
        int a = color(n, 37, 53, 71), b = color(n, 17, 29, 13);
        switch (scene) {
            case GRAD:
                if (n % 2 == 0) return Brush.linear(x, y, x + w, y + h, Brush.stop(a, 0), Brush.stop(b, 255));
                return Brush.radial(x + w / 2, y + h / 2, x + w, y + h, Brush.stop(a, 0), Brush.stop(b, 255));
            case PATTERN:
                return Brush.pattern(Brush.Pattern.values()[n % Brush.Pattern.values().length], 2, a, b);
            default: // TRANSFORM / MIXED
                if (n % 2 == 0) return Brush.linear(x, y, x + w, y + h, Brush.stop(a, 0), Brush.stop(b, 255));
                return Brush.pattern(Brush.Pattern.values()[n % Brush.Pattern.values().length], 2, a, b);
        }
    }

    static void vectorScene(DrawScope g, DrawScope.Size sz, BenchConfig cfg, float ang) {
        int count = cfg.count;
        float cw = sz.w / (float) count, ch = sz.h / (float) count;
        int n = 0;
        for (int r = 0; r < count; r++) {
            for (int c = 0; c < count; c++) {
                final int idx = n;
                float x = c * cw, y = r * ch, pad = cw * 0.1f;
                float rot = ang + idx * 7;
                float sc = 0.7f + 0.3f * (float) Math.sin((ang + idx * 11) * Math.PI / 180);
                g.withTransform(ts -> ts.rotate(rot, x + cw / 2, y + ch / 2).scale(sc, sc, x + cw / 2, y + ch / 2), () -> {
                    Brush fill = fillFor(cfg.scene, idx, x + pad, y + pad, cw - 2 * pad, ch - 2 * pad);
                    Stroke st = new Stroke(1.5f, color(idx, 29, 17, 13));
                    float w = cw - 2 * pad, h = ch - 2 * pad, rad = Math.min(cw, ch) / 2 - pad;
                    switch (idx % 6) {
                        case 0: g.fillRect(x + pad, y + pad, w, h, fill); break;
                        case 1: g.fillRoundRect(x + pad, y + pad, w, h, 8, fill); break;
                        case 2: g.fillCircle(x + cw / 2, y + ch / 2, rad, fill); break;
                        case 3: g.fillOval(x + pad, y + pad, w, h, fill); break;
                        case 4: g.fillArc(x + cw / 2, y + ch / 2, rad, 0, 270, true, fill); break;
                        default: g.drawRoundRect(x + pad, y + pad, w, h, 6, st);
                                 g.fillCircle(x + cw / 2, y + ch / 2, Math.min(cw, ch) / 4, fill); break;
                    }
                });
                n++;
            }
        }
    }

    static void textScene(DrawScope g, DrawScope.Size sz, float ang) {
        int rows = 16;
        float rh = sz.h / rows;
        for (int i = 0; i < rows; i++) {
            int size = 12 + (i % 5) * 8;
            int col = color(i, 13, 29, 7);
            String s = "LVGL NanoVG vs SW 矢量文字测试 " + i + " ABCabc 0123";
            g.drawText(s, 8, i * rh + rh * 0.7f, TextStyle.ttf(size, col, "sans", "cjk"));
        }
        for (int k = 0; k < 6; k++) {
            final int kk = k;
            float cx = sz.w * (0.2f + 0.12f * k), cy = sz.h * 0.5f;
            g.withTransform(ts -> ts.rotate(ang + kk * 30, cx, cy).scale(1.2f, 1.2f, cx, cy),
                    () -> g.drawText("旋转缩放 Rot " + kk, cx - 60, cy, TextStyle.ttf(22, 0xFFFFFFFF, "sans", "cjk")));
        }
    }

    static El shadowGrid(BenchConfig cfg, float ang) {
        El grid = El.rowWrap().fillMaxSize().padAll(6).bgColor(0xFF101010);
        El[] cells = new El[cfg.objects()];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = El.box().size(70, 70).radius(10).bgColor(color(i, 37, 53, 71))
                    .shadow(18, 4, 6, 2, 0xFF000000, 160)
                    .rotate(ang + i * 5).pivot(35, 35);
        }
        return grid.children(cells);
    }
}