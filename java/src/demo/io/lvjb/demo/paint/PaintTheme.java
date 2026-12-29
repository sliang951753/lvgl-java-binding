package io.lvjb.demo.paint;

import io.lvjb.demo.paint.PaintModel.PatternType;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.ui.El;
import io.lvjb.ui.FontSpec;
import io.lvjb.ui.Theme;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Microsoft Fluent Design 2 (Windows 11) V2 token system, embedded TTF +
 * FontAwesome 6 Solid loader, vector outline icons for all 13 primitives,
 * and 5 vector pattern thumbnails.
 */
public final class PaintTheme {

    // Fluent Design 2 Light & Dark Theme tokens (V2 spec section 2.2)
    public static final Theme LIGHT = new Theme("paint-light", 0xFFEEEEEE, 0xFF1A1A1A, 0xFF0067C0);
    public static final Theme DARK  = new Theme("paint-dark",  0xFF141414, 0xFFFFFFFF, 0xFF60CDFF);

    // FontAwesome 6 Free Solid codepoints (bundled in assets/fonts/fa-solid-900.ttf)
    public static final String IC_PALETTE    = "\uF53F";
    public static final String IC_UNDO       = "\uF2EA";
    public static final String IC_REDO       = "\uF2F9";
    public static final String IC_GALLERY    = "\uF07B";
    public static final String IC_GRID       = "\uF00A";
    public static final String IC_TRASH      = "\uF2ED";
    public static final String IC_SUN        = "\uF185";
    public static final String IC_MOON       = "\uF186";
    public static final String IC_POINTER    = "\uF245";
    public static final String IC_HAND       = "\uF256";
    public static final String IC_BRUSH      = "\uF1FC";
    public static final String IC_MARKER     = "\uF591";
    public static final String IC_ERASER     = "\uF12D";
    public static final String IC_BUCKET     = "\uF576";
    public static final String IC_TEXT       = "\uF031";
    public static final String IC_SHAPES     = "\uF61F";
    public static final String IC_BEZIER     = "\uF55B";
    public static final String IC_EYEDROPPER = "\uF1FB";
    public static final String IC_MINUS      = "\uF068";
    public static final String IC_PLUS       = "\uF067";
    public static final String IC_CHEVRON_DN = "\uF078";
    public static final String IC_CHEVRON_RT = "\uF054";
    public static final String IC_EXPAND     = "\uF424";
    public static final String IC_CHECK      = "\uF00C";
    public static final String IC_CLOSE      = "\uF00D";
    public static final String IC_FILE       = "\uF15B";
    public static final String IC_SIDEBAR    = "\uF0DB";
    public static final String IC_ROTATE     = "\uF2F9";
    public static final String IC_COPY       = "\uF0C5";
    public static final String IC_EYE        = "\uF06E";
    public static final String IC_EYE_OFF    = "\uF070";
    public static final String IC_UP         = "\uF062";
    public static final String IC_DOWN       = "\uF063";
    public static final String IC_LAYERS     = "\uF5FD";

    private static volatile boolean ttfLoaded;
    private static volatile String[] fallbackChain = new String[0];

    private PaintTheme() {}

    public static boolean isDark(Theme t)     { return t == DARK; }
    public static int chromeBg(Theme t)       { return isDark(t) ? 0xFF202020 : 0xFFF3F3F3; }
    public static int backdrop(Theme t)       { return isDark(t) ? 0xFF141414 : 0xFFEEEEEE; }
    public static int cardBg(Theme t)         { return isDark(t) ? 0xFF2C2C2C : 0xFFFFFFFF; }
    public static int activeTint(Theme t)     { return isDark(t) ? 0xFF1F3647 : 0xFFE5F0FA; }
    public static int subtleBg(Theme t)       { return isDark(t) ? 0xFF363636 : 0xFFF5F5F5; }
    public static int borderCol(Theme t)      { return isDark(t) ? 0xFF3D3D3D : 0xFFDFDFDF; }
    public static int dividerCol(Theme t)     { return isDark(t) ? 0xFF333333 : 0xFFE5E5E5; }
    public static int mutedText(Theme t)      { return isDark(t) ? 0xFFA0A0A0 : 0xFF616161; }
    public static int onAccent(Theme t)       { return isDark(t) ? 0xFF141414 : 0xFFFFFFFF; }
    public static int dangerCol(Theme t)      { return isDark(t) ? 0xFFF87171 : 0xFFE81123; }

    /** Register embedded Lato + Ubuntu-Medium + NotoSansSC CJK + FontAwesome 6 Solid TTFs once after NativeBridge.start(). */
    public static void initFonts() {
        try {
            Path regular = extractAsset("assets/fonts/Lato-Regular.ttf");
            Path bold = extractAsset("assets/fonts/Ubuntu-Medium.ttf");
            Path cjk = extractAsset("assets/fonts/NotoSansSC-subset.ttf");
            Path fa = extractAsset("assets/fonts/fa-solid-900.ttf");

            FontRegistry reg = new FontRegistry();
            if (regular != null) {
                reg.register("paint-ui", regular.toString());
                reg.register("paint-bold", (bold != null ? bold : regular).toString());
                java.util.List<String> chain = new java.util.ArrayList<>();
                if (cjk != null) {
                    reg.register("paint-cjk", cjk.toString());
                    chain.add("paint-cjk");
                }
                if (fa != null) {
                    reg.register("paint-fa", fa.toString());
                    chain.add("paint-fa");
                }
                fallbackChain = chain.toArray(new String[0]);
                if (reg.hasPendingChanges()) {
                    ByteBuffer batch = reg.collectDiff();
                    if (batch != null) {
                        RuntimePump.submit(batch);
                        ttfLoaded = true;
                    }
                }
            }
        } catch (Throwable ignored) {
            ttfLoaded = false;
        }
    }

    /** Font chain for canvas DrawScope.drawText (Latin + CJK fallback). */
    public static String[] canvasFontChain() {
        if (!ttfLoaded) return null;
        for (String f : fallbackChain) {
            if ("paint-cjk".equals(f)) return new String[]{ "paint-bold", "paint-cjk" };
        }
        return new String[]{ "paint-bold" };
    }

    public static El text(String s, int px, int argb) {
        return makeLabel(s, px, false, argb);
    }

    public static El boldText(String s, int px, int argb) {
        return makeLabel(s, px, true, argb);
    }

    public static El icon(String glyph, int px, int argb) {
        El lbl = El.label().text(glyph).textColor(argb);
        if (ttfLoaded && fallbackChain.length > 0) {
            return lbl.font(FontSpec.of("paint-fa", px, FontRegistry.STYLE_NORMAL));
        }
        return lbl.fontSize(nearestBuiltin(px));
    }

    /** Fluent Design 2 button with centered icon + label. */
    public static El topPill(String glyph, String label, boolean active, boolean disabled,
                             int height, Theme t, El.Handler onClick) {
        int bg = active ? t.accent : cardBg(t);
        int fg = active ? onAccent(t) : t.text;
        int bdr = active ? t.accent : borderCol(t);

        El ic = glyph != null ? icon(glyph, 13, fg) : null;
        El txt = (label != null && !label.isEmpty()) ? text(label, 12, fg) : null;

        return El.row(6)
                .wrapContentWidth().height(height)
                .padAll(0).padHorizontal(11)
                .radius(5)
                .bgColor(bg).borderWidth(1).borderColor(bdr)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .disabled(disabled).opa(disabled ? 90 : 255)
                .pressedOpa(190).clickable(!disabled)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(ic, txt);
    }

    /** Fluent Design 2 rounded icon-only button. */
    public static El iconBtn(String glyph, boolean active, boolean disabled,
                             int w, int h, Theme t, El.Handler onClick) {
        int bg = active ? t.accent : cardBg(t);
        int fg = active ? onAccent(t) : t.text;
        int bdr = active ? t.accent : borderCol(t);
        return El.box()
                .size(w, h).padAll(0).radius(5)
                .bgColor(bg).borderWidth(1).borderColor(bdr)
                .disabled(disabled).opa(disabled ? 90 : 255)
                .pressedOpa(190).clickable(!disabled)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(icon(glyph, 13, fg).align(LvAlign.CENTER));
    }

    /** Fluent 2 pill toggle switch (used for Fill/Stroke enable & Theme switch). */
    public static El togglePill(boolean on, Theme t, El.Handler onToggle) {
        int bg = on ? t.accent : borderCol(t);
        int knobCol = on ? onAccent(t) : cardBg(t);
        return El.box().size(34, 18).padAll(0).radius(9)
                .bgColor(bg).borderWidth(0)
                .pressedOpa(200).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onToggle)
                .children(El.box().size(14).radius(7).padAll(0).borderWidth(0)
                        .bgColor(knobCol)
                        .align(on ? LvAlign.RIGHT_MID : LvAlign.LEFT_MID)
                        .x(on ? -2 : 2)
                        .clickable(false));
    }

    /** Icon for any tool (rail tools or 13 vector primitives in Shapes & Curves drawer). */
    public static El toolGlyph(Tool tool, int color) {
        switch (tool) {
            case SELECT: return icon(IC_POINTER, 15, color);
            case HAND:   return icon(IC_HAND, 15, color);
            case BRUSH:  return icon(IC_BRUSH, 15, color);
            case MARKER: return icon(IC_MARKER, 15, color);
            case ERASER: return icon(IC_ERASER, 15, color);
            case BUCKET: return icon(IC_BUCKET, 15, color);
            case TEXT:   return icon(IC_TEXT, 15, color);
            default:     return primitiveIcon(tool, color, 20);
        }
    }

    /** Crisp vector outline icon for all 13 V2 primitives (Lines & Curves, Basic Shapes, Polygons). */
    public static El primitiveIcon(Tool tool, int color, int size) {
        return El.canvas()
                .width(size).height(size)
                .prop(PropId.CLICKABLE, 0)
                .draw((g, sz) -> {
                    float s = sz.w;
                    Stroke st = new Stroke(1.5f, color)
                            .cap(Stroke.Cap.ROUND)
                            .join(Stroke.Join.ROUND);
                    switch (tool) {
                        case LINE:
                            g.drawLine(s * 0.18f, s * 0.82f, s * 0.82f, s * 0.18f, st);
                            break;
                        case POLYLINE:
                            g.drawPath(p -> p.moveTo(s * 0.15f, s * 0.78f)
                                    .lineTo(s * 0.38f, s * 0.32f)
                                    .lineTo(s * 0.64f, s * 0.65f)
                                    .lineTo(s * 0.85f, s * 0.22f), null, st);
                            g.fillCircle(s * 0.38f, s * 0.32f, 1.8f, Brush.solid(color));
                            g.fillCircle(s * 0.64f, s * 0.65f, 1.8f, Brush.solid(color));
                            break;
                        case BEZIER:
                            g.drawPath(p -> p.moveTo(s * 0.16f, s * 0.78f)
                                    .cubicTo(s * 0.16f, s * 0.22f, s * 0.84f, s * 0.22f, s * 0.84f, s * 0.78f),
                                    null, st);
                            g.fillCircle(s * 0.16f, s * 0.78f, 1.8f, Brush.solid(color));
                            g.fillCircle(s * 0.84f, s * 0.78f, 1.8f, Brush.solid(color));
                            break;
                        case ARC:
                            g.drawArc(s * 0.78f, s * 0.78f, s * 0.58f, 180f, 90f, st);
                            break;
                        case RECT:
                            g.drawRoundRect(s * 0.16f, s * 0.20f, s * 0.68f, s * 0.60f, 0, st);
                            break;
                        case ROUND_RECT:
                            g.drawRoundRect(s * 0.16f, s * 0.20f, s * 0.68f, s * 0.60f, 4f, st);
                            break;
                        case CIRCLE:
                            g.drawCircle(s * 0.5f, s * 0.5f, s * 0.34f, st);
                            break;
                        case ELLIPSE:
                            g.drawPath(p -> {
                                float cx = s * 0.5f, cy = s * 0.5f, rx = s * 0.38f, ry = s * 0.24f;
                                for (int i = 0; i <= 20; i++) {
                                    double a = i * Math.PI * 2.0 / 20.0;
                                    float px = cx + (float) (Math.cos(a) * rx);
                                    float py = cy + (float) (Math.sin(a) * ry);
                                    if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
                                }
                            }, null, st);
                            break;
                        case SECTOR:
                            g.drawPath(p -> {
                                float cx = s * 0.5f, cy = s * 0.52f, r = s * 0.34f;
                                p.moveTo(cx, cy);
                                for (int i = 0; i <= 14; i++) {
                                    double a = Math.toRadians(-90 + i * (270.0 / 14.0));
                                    p.lineTo(cx + (float) (Math.cos(a) * r), cy + (float) (Math.sin(a) * r));
                                }
                                p.lineTo(cx, cy);
                            }, null, st);
                            break;
                        case TRIANGLE:
                            g.drawPath(p -> p.moveTo(s * 0.5f, s * 0.16f)
                                    .lineTo(s * 0.85f, s * 0.82f)
                                    .lineTo(s * 0.15f, s * 0.82f)
                                    .lineTo(s * 0.5f, s * 0.16f), null, st);
                            break;
                        case POLYGON:
                            drawRegPolyPath(g, s * 0.5f, s * 0.52f, s * 0.35f, 5, st);
                            break;
                        case REGULAR_POLY:
                            drawRegPolyPath(g, s * 0.5f, s * 0.5f, s * 0.35f, 6, st);
                            break;
                        case STAR:
                            g.drawPath(p -> {
                                float cx = s * 0.5f, cy = s * 0.52f, outR = s * 0.37f, inR = s * 0.16f;
                                for (int i = 0; i < 10; i++) {
                                    double a = -Math.PI / 2.0 + i * (Math.PI / 5.0);
                                    float r = (i % 2 == 0) ? outR : inR;
                                    float x = cx + (float) (Math.cos(a) * r);
                                    float y = cy + (float) (Math.sin(a) * r);
                                    if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                                }
                                p.lineTo(cx, cy - outR);
                            }, null, st);
                            break;
                        default:
                            break;
                    }
                }).element();
    }

    private static void drawRegPolyPath(io.lvjb.ui.draw.DrawScope g, float cx, float cy,
                                        float r, int sides, Stroke st) {
        g.drawPath(p -> {
            for (int i = 0; i <= sides; i++) {
                double a = -Math.PI / 2.0 + i * (Math.PI * 2.0 / sides);
                float x = cx + (float) (Math.cos(a) * r);
                float y = cy + (float) (Math.sin(a) * r);
                if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
            }
        }, null, st);
    }

    /** Crisp vector thumbnail for all 8 Fill Patterns (2: 75% .. 9: Large Checker). */
    public static El patternThumbnail(PatternType pat, int fgColor, boolean selected, Theme t, El.Handler onClick) {
        int lineCol = selected ? t.accent : t.text;
        int tint = selected ? activeTint(t) : subtleBg(t);
        return El.box()
                .size(50, 28).padAll(0).radius(4)
                .bgColor(tint)
                .borderWidth(selected ? 2 : 1)
                .borderColor(selected ? t.accent : borderCol(t))
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.canvas().width(42).height(22)
                        .prop(PropId.CLICKABLE, 0)
                        .draw((g, sz) -> {
                            Stroke st = new Stroke(1.1f, lineCol);
                            switch (pat) {
                                case DENSITY_75:
                                    g.fillRect(0, 0, sz.w, sz.h, Brush.solid(lineCol));
                                    for (float y = 3; y < sz.h; y += 5) {
                                        for (float x = 3; x < sz.w; x += 5) {
                                            g.fillRect(x, y, 1.5f, 1.5f, Brush.solid(cardBg(t)));
                                        }
                                    }
                                    break;
                                case DENSITY_50:
                                    for (int r = 0; r < 7; r++) {
                                        for (int c = 0; c < 14; c++) {
                                            if (((r + c) & 1) == 0) {
                                                g.fillRect(c * 3f, r * 3f, 2.5f, 2.5f, Brush.solid(lineCol));
                                            }
                                        }
                                    }
                                    break;
                                case THIN_VERTICAL:
                                    for (float x = 3; x < sz.w; x += 4) g.drawLine(x, 1, x, sz.h - 1, st);
                                    break;
                                case THIN_HORIZONTAL:
                                    for (float y = 3; y < sz.h; y += 4) g.drawLine(1, y, sz.w - 1, y, st);
                                    break;
                                case DOWN_DIAGONAL:
                                    for (float d = -sz.h; d < sz.w + sz.h; d += 5) {
                                        float x1 = Math.max(1, d);
                                        float y1 = x1 == 1 ? (1 - d) : 1;
                                        float x2 = Math.min(sz.w - 1, d + sz.h);
                                        float y2 = y1 + (x2 - x1);
                                        if (y2 > sz.h - 1) { x2 -= (y2 - (sz.h - 1)); y2 = sz.h - 1; }
                                        if (x2 > x1 && y2 > y1) g.drawLine(x1, y1, x2, y2, st);
                                    }
                                    break;
                                case UP_DIAGONAL:
                                    for (float d = -sz.h; d < sz.w + sz.h; d += 5) {
                                        float x1 = Math.max(1, d);
                                        float y1 = x1 == 1 ? (1 - d) : 1;
                                        float x2 = Math.min(sz.w - 1, d + sz.h);
                                        float y2 = y1 + (x2 - x1);
                                        if (y2 > sz.h - 1) { x2 -= (y2 - (sz.h - 1)); y2 = sz.h - 1; }
                                        if (x2 > x1 && y2 > y1) g.drawLine(x1, sz.h - y1, x2, sz.h - y2, st);
                                    }
                                    break;
                                case SMALL_CHECKER:
                                    for (int r = 0; r < 5; r++) {
                                        for (int c = 0; c < 10; c++) {
                                            if (((r + c) & 1) == 0) {
                                                g.fillRect(c * 4.2f, r * 4.2f, 4.2f, 4.2f, Brush.solid(lineCol));
                                            }
                                        }
                                    }
                                    break;
                                case LARGE_CHECKER:
                                    for (int r = 0; r < 3; r++) {
                                        for (int c = 0; c < 6; c++) {
                                            if (((r + c) & 1) == 0) {
                                                g.fillRect(c * 7f, r * 7f, 7f, 7f, Brush.solid(lineCol));
                                            }
                                        }
                                    }
                                    break;
                            }
                        }).element().align(LvAlign.CENTER));
    }

    // --- Color space helpers (HSV <-> ARGB) ---

    public static int applyOpacity(int argb, int opacityPct) {
        int baseA = (argb >>> 24) & 0xFF;
        int scaled = Math.max(0, Math.min(255, Math.round(baseA * (opacityPct / 100f))));
        return (scaled << 24) | (argb & 0x00FFFFFF);
    }

    public static int hsvToArgb(float hDeg, float s, float v, int alpha) {
        float h = ((hDeg % 360f) + 360f) % 360f;
        float c = v * s;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float m = v - c;
        float r, g, b;
        if (h < 60f)       { r = c; g = x; b = 0; }
        else if (h < 120f) { r = x; g = c; b = 0; }
        else if (h < 180f) { r = 0; g = c; b = x; }
        else if (h < 240f) { r = 0; g = x; b = c; }
        else if (h < 300f) { r = x; g = 0; b = c; }
        else               { r = c; g = 0; b = x; }
        int ri = Math.max(0, Math.min(255, Math.round((r + m) * 255f)));
        int gi = Math.max(0, Math.min(255, Math.round((g + m) * 255f)));
        int bi = Math.max(0, Math.min(255, Math.round((b + m) * 255f)));
        int ai = Math.max(0, Math.min(255, alpha));
        return (ai << 24) | (ri << 16) | (gi << 8) | bi;
    }

    public static float[] argbToHsva(int argb) {
        float a = ((argb >>> 24) & 0xFF) / 255f;
        float r = ((argb >>> 16) & 0xFF) / 255f;
        float g = ((argb >>> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float d = max - min;
        float h = 0f;
        if (d > 1e-5f) {
            if (max == r) h = 60f * (((g - b) / d) % 6f);
            else if (max == g) h = 60f * (((b - r) / d) + 2f);
            else h = 60f * (((r - g) / d) + 4f);
            if (h < 0f) h += 360f;
        }
        float s = max > 1e-5f ? d / max : 0f;
        return new float[]{ h, s, max, a };
    }

    public static String formatHex(int argb) {
        return String.format("#%06X", argb & 0xFFFFFF);
    }

    private static El makeLabel(String s, int px, boolean bold, int argb) {
        El lbl = El.label().text(s).textColor(argb);
        if (ttfLoaded) {
            int style = bold ? FontRegistry.STYLE_BOLD : FontRegistry.STYLE_NORMAL;
            return lbl.font(FontSpec.of(bold ? "paint-bold" : "paint-ui", px, style, fallbackChain));
        }
        return lbl.fontSize(nearestBuiltin(px));
    }

    private static int nearestBuiltin(int px) {
        if (px <= 12) return 12;
        if (px <= 14) return 14;
        if (px <= 16) return 16;
        if (px <= 18) return 18;
        if (px <= 20) return 20;
        if (px <= 24) return 24;
        return 28;
    }

    private static Path extractAsset(String resourcePath) {
        Path dev = Paths.get(resourcePath);
        if (Files.isRegularFile(dev)) return dev.toAbsolutePath();
        try (InputStream in = PaintTheme.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (in == null) return null;
            String fileName = resourcePath.substring(resourcePath.lastIndexOf('/') + 1);
            Path tmpDir = Paths.get(System.getProperty("java.io.tmpdir"), "lvjb-paint-fonts");
            Files.createDirectories(tmpDir);
            Path out = tmpDir.resolve(fileName);
            if (!Files.isRegularFile(out) || Files.size(out) == 0) {
                Files.copy(in, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return out.toAbsolutePath();
        } catch (IOException e) {
            return null;
        }
    }
}
