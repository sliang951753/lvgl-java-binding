package io.lvjb.demo.paint;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.ui.El;
import io.lvjb.ui.FontSpec;
import io.lvjb.ui.Theme;
import io.lvjb.ui.draw.Stroke;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Airy Fluent Design 2 token system, JAR-embedded Lato/Ubuntu TTF + FontAwesome 6
 * Solid loader, and razor-sharp vector outline shape icons for {@code Win11PaintApp}.
 */
public final class PaintTheme {

    public static final Theme LIGHT = new Theme("paint-light", 0xFFF1F3F6, 0xFF1E293B, 0xFF0067C0);
    public static final Theme DARK  = new Theme("paint-dark",  0xFF14161A, 0xFFF1F5F9, 0xFF38BDF8);

    // FontAwesome 6 Free Solid codepoints (bundled in assets/fonts/fa-solid-900.ttf)
    public static final String IC_PALETTE  = "\uF53F";
    public static final String IC_UNDO     = "\uF2EA";
    public static final String IC_REDO     = "\uF2F9";
    public static final String IC_GALLERY  = "\uF03E";
    public static final String IC_GRID     = "\uF00A";
    public static final String IC_TRASH    = "\uF2ED";
    public static final String IC_SUN      = "\uF185";
    public static final String IC_MOON     = "\uF186";
    public static final String IC_BRUSH    = "\uF1FC";
    public static final String IC_MARKER   = "\uF591";
    public static final String IC_ERASER   = "\uF12D";
    public static final String IC_BUCKET   = "\uF576";
    public static final String IC_LAYERS   = "\uF5FD";
    public static final String IC_PEN      = "\uF304";
    public static final String IC_CANVAS   = "\uF108";

    private static volatile boolean ttfLoaded;
    private static volatile String[] fallbackChain = new String[0];

    private PaintTheme() {}

    public static boolean isDark(Theme t)     { return t == DARK; }
    public static int chromeBg(Theme t)       { return isDark(t) ? 0xFF1D2026 : 0xFFF8F9FB; }
    public static int cardBg(Theme t)         { return isDark(t) ? 0xFF262A33 : 0xFFFFFFFF; }
    public static int activeTint(Theme t)     { return isDark(t) ? 0xFF1E324A : 0xFFEAF3FC; }
    public static int borderCol(Theme t)      { return isDark(t) ? 0xFF323744 : 0xFFDFE3EA; }
    public static int dividerCol(Theme t)     { return isDark(t) ? 0xFF2D323E : 0xFFE5E8EE; }
    public static int mutedText(Theme t)      { return isDark(t) ? 0xFF94A3B8 : 0xFF64748B; }
    public static int backdrop(Theme t)       { return isDark(t) ? 0xFF13151A : 0xFFF0F2F5; }
    public static int dangerCol(Theme t)      { return isDark(t) ? 0xFFF87171 : 0xFFDC2626; }

    /** Register embedded Lato + Ubuntu-Medium + FontAwesome 6 Solid TTFs once after NativeBridge.start(). */
    public static void initFonts() {
        try {
            Path regular = extractAsset("assets/fonts/Lato-Regular.ttf");
            Path bold = extractAsset("assets/fonts/Ubuntu-Medium.ttf");
            Path fa = extractAsset("assets/fonts/fa-solid-900.ttf");

            FontRegistry reg = new FontRegistry();
            if (regular != null) {
                reg.register("paint-ui", regular.toString());
                reg.register("paint-bold", (bold != null ? bold : regular).toString());
                if (fa != null) {
                    reg.register("paint-fa", fa.toString());
                    fallbackChain = new String[]{ "paint-fa" };
                }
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

    /** Crisp white/accent Fluent 2 button with centered icon + label. */
    public static El topPill(String glyph, String label, boolean active, boolean disabled,
                             int height, Theme t, El.Handler onClick) {
        int bg = active ? t.accent : cardBg(t);
        int fg = active ? 0xFFFFFFFF : t.text;
        int bdr = active ? t.accent : borderCol(t);

        El ic = glyph != null ? icon(glyph, 14, fg) : null;
        El txt = (label != null && !label.isEmpty()) ? text(label, 13, fg) : null;

        return El.row(7)
                .wrapContentWidth().height(height)
                .padAll(0).padHorizontal(14)
                .radius(8)
                .bgColor(bg).borderWidth(1).borderColor(bdr)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .disabled(disabled).opa(disabled ? 105 : 255)
                .pressedOpa(190).clickable(!disabled)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(ic, txt);
    }

    /** Clean white rounded icon-only button (Undo / Redo / Theme). */
    public static El iconBtn(String glyph, boolean active, boolean disabled,
                             int w, int h, Theme t, El.Handler onClick) {
        int bg = active ? t.accent : cardBg(t);
        int fg = active ? 0xFFFFFFFF : t.text;
        int bdr = active ? t.accent : borderCol(t);
        return El.box()
                .size(w, h).padAll(0).radius(8)
                .bgColor(bg).borderWidth(1).borderColor(bdr)
                .disabled(disabled).opa(disabled ? 100 : 255)
                .pressedOpa(190).clickable(!disabled)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(icon(glyph, 14, fg).align(LvAlign.CENTER));
    }

    /**
     * Tool icon: FontAwesome 6 icons for Draw tools (Brush/Marker/Eraser/Fill)
     * and crisp 20x20 vector outline CanvasEl icons for Shapes (Line/Rect/Round/Circle/Tri/Star).
     */
    public static El toolGlyph(PaintModel.Tool tool, int color) {
        switch (tool) {
            case BRUSH:  return icon(IC_BRUSH, 16, color);
            case MARKER: return icon(IC_MARKER, 16, color);
            case ERASER: return icon(IC_ERASER, 16, color);
            case BUCKET: return icon(IC_BUCKET, 16, color);
            default:     return shapeOutlineIcon(tool, color);
        }
    }

    private static El shapeOutlineIcon(PaintModel.Tool tool, int color) {
        return El.canvas()
                .width(20).height(20)
                .prop(PropId.CLICKABLE, 0)
                .draw((g, sz) -> {
                    Stroke st = new Stroke(1.6f, color)
                            .cap(Stroke.Cap.ROUND)
                            .join(Stroke.Join.ROUND);
                    switch (tool) {
                        case LINE:
                            g.drawLine(3, 17, 17, 3, st);
                            break;
                        case RECT:
                            g.drawRoundRect(3, 3, 14, 14, 0, st);
                            break;
                        case ROUND_RECT:
                            g.drawRoundRect(3, 4, 14, 12, 4, st);
                            break;
                        case CIRCLE:
                            g.drawCircle(10, 10, 7.2f, st);
                            break;
                        case TRIANGLE:
                            g.drawPath(p -> p.moveTo(10, 3).lineTo(17.5f, 16.5f).lineTo(2.5f, 16.5f).lineTo(10, 3),
                                    null, st);
                            break;
                        case STAR:
                            g.drawPath(p -> {
                                float cx = 10f, cy = 10.5f, outR = 7.8f, inR = 3.3f;
                                for (int i = 0; i < 10; i++) {
                                    double a = -Math.PI / 2.0 + i * (Math.PI / 5.0);
                                    float r = (i % 2 == 0) ? outR : inR;
                                    float x = cx + (float) (Math.cos(a) * r);
                                    float y = cy + (float) (Math.sin(a) * r);
                                    if (i == 0) p.moveTo(x, y);
                                    else p.lineTo(x, y);
                                }
                                p.lineTo(cx, cy - outR);
                            }, null, st);
                            break;
                        default:
                            break;
                    }
                }).element();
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
                Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            }
            return out.toAbsolutePath();
        } catch (IOException e) {
            return null;
        }
    }
}
