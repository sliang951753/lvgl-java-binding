package io.lvjb.demo.paint;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.ui.El;
import io.lvjb.ui.FontSpec;
import io.lvjb.ui.Theme;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Fluent Design 2 token system + JAR-embedded TTF / FontAwesome 6 Solid icon
 * loader for {@code Win11PaintApp}.
 */
public final class PaintTheme {

    public static final Theme LIGHT = new Theme("paint-light", 0xFFE8ECF2, 0xFF0F172A, 0xFF0078D4);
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
    public static final String IC_LINE     = "\uF715";
    public static final String IC_RECT     = "\uF0C8";
    public static final String IC_ROUND    = "\uF24D";
    public static final String IC_CIRCLE   = "\uF111";
    public static final String IC_TRIANGLE = "\uF0D8";
    public static final String IC_STAR     = "\uF005";
    public static final String IC_LAYERS   = "\uF5FD";
    public static final String IC_DASH     = "\uF547";

    private static volatile boolean ttfLoaded;
    private static volatile String[] fallbackChain = new String[0];

    private PaintTheme() {}

    public static boolean isDark(Theme t) { return t == DARK; }
    public static int chromeBg(Theme t)   { return isDark(t) ? 0xFF1F2229 : 0xFFFFFFFF; }
    public static int pillBg(Theme t)     { return isDark(t) ? 0xFF2A2E38 : 0xFFF3F5F9; }
    public static int borderCol(Theme t)  { return isDark(t) ? 0xFF343946 : 0xFFDCE1EA; }
    public static int mutedText(Theme t)  { return isDark(t) ? 0xFF94A3B8 : 0xFF64748B; }
    public static int backdrop(Theme t)   { return isDark(t) ? 0xFF14161A : 0xFFE6EAF0; }
    public static int dangerCol(Theme t)  { return isDark(t) ? 0xFFF87171 : 0xFFDC2626; }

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

    /** Pixel-perfect centered touch button with optional icon + label. */
    public static El touchPill(String glyph, String label, boolean active, boolean disabled,
                               int height, Theme t, El.Handler onClick) {
        int bg = active ? t.accent : pillBg(t);
        int fg = active ? 0xFFFFFFFF : t.text;
        int bdr = active ? t.accent : borderCol(t);

        El ic = glyph != null ? icon(glyph, 14, fg) : null;
        El txt = (label != null && !label.isEmpty()) ? boldText(label, 13, fg) : null;

        return El.row(6)
                .wrapContentWidth().height(height)
                .padAll(0).padHorizontal(label != null && !label.isEmpty() ? 14 : 12)
                .radius(8)
                .bgColor(bg).borderWidth(1).borderColor(bdr)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .disabled(disabled).opa(disabled ? 105 : 255)
                .pressedOpa(185).clickable(!disabled)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(ic, txt);
    }

    /** Square icon-only touch button (e.g. Undo / Redo). */
    public static El iconBtn(String glyph, boolean active, boolean disabled,
                             int size, Theme t, El.Handler onClick) {
        int bg = active ? t.accent : pillBg(t);
        int fg = active ? 0xFFFFFFFF : t.text;
        int bdr = active ? t.accent : borderCol(t);
        return El.box()
                .size(size).padAll(0).radius(8)
                .bgColor(bg).borderWidth(1).borderColor(bdr)
                .disabled(disabled).opa(disabled ? 105 : 255)
                .pressedOpa(185).clickable(!disabled)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(icon(glyph, 15, fg).align(LvAlign.CENTER));
    }

    public static String toolIcon(PaintModel.Tool tool) {
        switch (tool) {
            case BRUSH:      return IC_BRUSH;
            case MARKER:     return IC_MARKER;
            case ERASER:     return IC_ERASER;
            case BUCKET:     return IC_BUCKET;
            case LINE:       return IC_LINE;
            case RECT:       return IC_RECT;
            case ROUND_RECT: return IC_ROUND;
            case CIRCLE:     return IC_CIRCLE;
            case TRIANGLE:   return IC_TRIANGLE;
            case STAR:       return IC_STAR;
            default:         return IC_BRUSH;
        }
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
