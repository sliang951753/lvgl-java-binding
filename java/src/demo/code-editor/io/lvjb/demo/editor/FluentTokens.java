package io.lvjb.demo.editor;

import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.ui.El;
import io.lvjb.ui.FontSpec;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Fluent UI 2 (Windows 11) Design Tokens for CodeEditorApp — supports both Dark Mode
 * and Light Mode with Mica/Card/Flyout layering, semantic pills, and JAR-embedded TTF fonts.
 */
public final class FluentTokens {

    // Surfaces (Base -> Card -> Flyout)
    public final boolean dark;
    public final int surfaceBase;        // window base (#202020 dark / #F3F3F3 light)
    public final int surfaceCard;        // editor & sidebar cards (#1C1C1C dark / #FFFFFF light)
    public final int surfaceCardAlt;     // tab bar / panel header (#242424 dark / #F7F7F7 light)
    public final int surfaceFlyout;      // acrylic degraded flyout (#2B2B2B dark / #F9F9F9 light)
    public final int surfaceInput;       // command center / search input box
    public final int surfaceStatusBar;   // subtle bottom status bar

    // Fills
    public final int fillHover;          // subtle hover / button rest
    public final int fillSelected;       // selected explorer row / completion row
    public final int fillControl;        // standard button / badge fill
    public final int fillControlHover;   // hover / secondary highlight
    public final int fillScrim;          // modal backdrop dim

    // Strokes
    public final int strokeCard;         // 1px card border
    public final int strokeFlyout;       // 1px flyout border
    public final int strokeInput;        // input border
    public final int strokeFocus;        // 2px bottom focus accent

    // Accent & Semantic
    public final int accentPrimary;      // #60CDFF dark / #0067C0 light (pills, indicators)
    public final int accentBrand;        // #0078D4 (solid brand button / git pill)
    public final int accentOnBrand;      // #FFFFFF text on brand fill
    public final int semanticWarning;    // #F59E0B (Read-only ON, warnings)
    public final int semanticWarningBg;  // translucent amber pill bg
    public final int semanticDanger;     // #E81123 (errors, delete)
    public final int semanticSuccess;    // #10B981 / #4EC9B0 (saved toast)

    // Text
    public final int textPrimary;
    public final int textSecondary;
    public final int textDisabled;

    // Editor-specific
    public final int editorBg;
    public final int editorGutterBg;
    public final int editorText;
    public final int editorGutterText;
    public final int editorGutterActive;
    public final int editorCurrentLineBg;
    public final int editorCurrentLineOpa;
    public final int editorMinimapSlider;

    // Geometry (scaled up for comfortable desktop readability)
    public static final int RADIUS_CARD = 8;
    public static final int RADIUS_CONTROL = 5;
    public static final int RADIUS_PILL = 12;
    public static final int GAP = 6;

    public static final int TITLE_H = 44;
    public static final int ACT_W = 54;
    public static final int TAB_H = 42;
    public static final int STATUS_H = 30;
    public static final int KB_H = 210;

    // FontAwesome 6 Solid glyphs (family "fa")
    public static final String IC_FILES     = "\uF0C5";
    public static final String IC_SEARCH    = "\uF002";
    public static final String IC_GIT       = "\uF126";
    public static final String IC_RUN       = "\uF04B";
    public static final String IC_EXT       = "\uF12E";
    public static final String IC_CLOSE     = "\uF00D";
    public static final String IC_PLUS      = "\uF067";
    public static final String IC_CHEV_D    = "\uF078";
    public static final String IC_CHEV_R    = "\uF054";
    public static final String IC_ELLIPSIS  = "\uF141";
    public static final String IC_FILE      = "\uF1C9";
    public static final String IC_ERR       = "\uF057";
    public static final String IC_WARN      = "\uF071";
    public static final String IC_MIN       = "\uF068";
    public static final String IC_MAX       = "\uF2D0";
    public static final String IC_USER      = "\uF007";
    public static final String IC_GEAR      = "\uF013";
    public static final String IC_SUN       = "\uF185";
    public static final String IC_MOON      = "\uF186";
    public static final String IC_LOCK      = "\uF023";
    public static final String IC_UNLOCK    = "\uF09C";
    public static final String IC_SPLIT     = "\uF0DB";
    public static final String IC_CHECK     = "\uF00C";
    public static final String IC_KEYBOARD  = "\uF11C";
    public static final String IC_TERMINAL  = "\uF120";
    public static final String IC_CODE      = "\uF121";
    public static final String IC_TRASH     = "\uF1F8";
    public static final String IC_PEN       = "\uF304";
    public static final String IC_ARROW_UP  = "\uF062";
    public static final String IC_ARROW_DN  = "\uF063";
    public static final String IC_BOLT      = "\uF0E7";
    public static final String IC_CIRCLE    = "\uF111";
    public static final String IC_FOLDER    = "\uF07B";
    public static final String IC_FOLDER_OP = "\uF07C";
    public static final String IC_LEVEL_UP  = "\uF148";
    public static final String IC_HAND      = "\uF256";
    public static final String IC_IBEAM     = "\uF246";

    private FluentTokens(boolean dark,
                         int surfaceBase, int surfaceCard, int surfaceCardAlt, int surfaceFlyout,
                         int surfaceInput, int surfaceStatusBar,
                         int fillHover, int fillSelected, int fillControl, int fillControlHover, int fillScrim,
                         int strokeCard, int strokeFlyout, int strokeInput, int strokeFocus,
                         int accentPrimary, int accentBrand, int accentOnBrand,
                         int semanticWarning, int semanticWarningBg, int semanticDanger, int semanticSuccess,
                         int textPrimary, int textSecondary, int textDisabled,
                         int editorBg, int editorGutterBg, int editorText, int editorGutterText,
                         int editorGutterActive, int editorCurrentLineBg, int editorCurrentLineOpa,
                         int editorMinimapSlider) {
        this.dark = dark;
        this.surfaceBase = surfaceBase; this.surfaceCard = surfaceCard;
        this.surfaceCardAlt = surfaceCardAlt; this.surfaceFlyout = surfaceFlyout;
        this.surfaceInput = surfaceInput; this.surfaceStatusBar = surfaceStatusBar;
        this.fillHover = fillHover; this.fillSelected = fillSelected;
        this.fillControl = fillControl; this.fillControlHover = fillControlHover;
        this.fillScrim = fillScrim;
        this.strokeCard = strokeCard; this.strokeFlyout = strokeFlyout;
        this.strokeInput = strokeInput; this.strokeFocus = strokeFocus;
        this.accentPrimary = accentPrimary; this.accentBrand = accentBrand; this.accentOnBrand = accentOnBrand;
        this.semanticWarning = semanticWarning; this.semanticWarningBg = semanticWarningBg;
        this.semanticDanger = semanticDanger; this.semanticSuccess = semanticSuccess;
        this.textPrimary = textPrimary; this.textSecondary = textSecondary; this.textDisabled = textDisabled;
        this.editorBg = editorBg; this.editorGutterBg = editorGutterBg;
        this.editorText = editorText; this.editorGutterText = editorGutterText;
        this.editorGutterActive = editorGutterActive;
        this.editorCurrentLineBg = editorCurrentLineBg; this.editorCurrentLineOpa = editorCurrentLineOpa;
        this.editorMinimapSlider = editorMinimapSlider;
    }

    /** Fluent UI 2 — Windows 11 Dark Mode. */
    public static final FluentTokens DARK = new FluentTokens(
            true,
            0xFF202020, 0xFF1C1C1C, 0xFF252526, 0xFA2B2B2B,
            0xFF2D2D2D, 0xFF1E1E1E,
            0xFF2A2A2A, 0xFF1E3242, 0xFF323232, 0xFF3D3D3D, 0x88000000,
            0xFF333333, 0xFF454545, 0xFF3E3E3E, 0xFF60CDFF,
            0xFF60CDFF, 0xFF0078D4, 0xFFFFFFFF,
            0xFFF59E0B, 0xFF3A2E14, 0xFFE81123, 0xFF4EC9B0,
            0xFFF2F2F2, 0xFFA1A1A1, 0xFF6E6E6E,
            0xFF1C1C1C, 0xFF1C1C1C, 0xFFD4D4D4, 0xFF7A7A7A,
            0xFFFFFFFF, 0xFFFFFFFF, 18, 0xFFFFFFFF);

    /** Fluent UI 2 — Windows 11 Light Mode. */
    public static final FluentTokens LIGHT = new FluentTokens(
            false,
            0xFFF3F3F3, 0xFFFFFFFF, 0xFFF7F7F7, 0xFFFFFFFF,
            0xFFFFFFFF, 0xFFECECEC,
            0xFFE8E8E8, 0xFFE0F0FC, 0xFFEBEBEB, 0xFFE0E0E0, 0x44000000,
            0xFFE2E2E2, 0xFFD6D6D6, 0xFFD1D1D1, 0xFF0067C0,
            0xFF0067C0, 0xFF0078D4, 0xFFFFFFFF,
            0xFFD97706, 0xFFFEF3C7, 0xFFD13438, 0xFF0F7B0F,
            0xFF1B1B1B, 0xFF5D5D5D, 0xFF8A8A8A,
            0xFFFFFFFF, 0xFFFAFAFA, 0xFF1F1F1F, 0xFF8A8A8A,
            0xFF1B1B1B, 0xFF0067C0, 18, 0xFF000000);

    public static FluentTokens of(boolean dark) { return dark ? DARK : LIGHT; }

    private static volatile boolean uiFontLoaded = false;

    private static final byte[] NO_SHADOW = io.lvjb.runtime.StyleDescriptor.shadow(
            0, 0, 0, 0, io.lvjb.runtime.Color.of(0), 0);

    /** Flat Fluent UI 2 button (clears LVGL's default theme 3D drop shadow + pointer cursor). */
    public static El flatButton() {
        return El.button().shadow(NO_SHADOW).cursor(io.lvjb.ui.CursorShape.POINTER);
    }

    /**
     * Register all JAR-embedded TTF fonts (MapleMono 4 variants, Lato UI, Ubuntu Bold,
     * FontAwesome 6 Solid, NotoSansSC CJK fallback). Works from any working directory.
     */
    public static void initFonts() {
        FontRegistry reg = new FontRegistry();
        registerFont(reg, "mono", "MapleMono-Regular.ttf");
        registerFont(reg, "mono-bold", "MapleMono-Bold.ttf");
        registerFont(reg, "mono-italic", "MapleMono-Italic.ttf");
        registerFont(reg, "mono-bolditalic", "MapleMono-BoldItalic.ttf");
        registerFont(reg, "fa", "fa-solid-900.ttf");
        if (registerFont(reg, "ui", "Lato-Regular.ttf")) {
            uiFontLoaded = true;
            if (!registerFont(reg, "ui-bold", "Ubuntu-Medium.ttf")) {
                registerFont(reg, "ui-bold", "Lato-Regular.ttf");
            }
        }
        registerFont(reg, "cjk", "NotoSansSC-subset.ttf");
        ByteBuffer cfg = reg.collectDiff();
        if (cfg != null) RuntimePump.submit(cfg);
    }

    /** UI regular font spec (falls back to built-in Montserrat if TTF unavailable in unit tests). */
    public static El uiLabel(String text, int px, int color) {
        El l = El.label().text(text).textColor(color);
        if (uiFontLoaded) return l.font(FontSpec.of("ui", px, FontSpec.NORMAL));
        return l.fontSize(safeBuiltinSize(px));
    }

    /** UI SemiBold/Bold font spec. */
    public static El uiBoldLabel(String text, int px, int color) {
        El l = El.label().text(text).textColor(color);
        if (uiFontLoaded) return l.font(FontSpec.of("ui-bold", px, FontSpec.NORMAL));
        return l.fontSize(safeBuiltinSize(px));
    }

    /** Monospace code/terminal label. */
    public static El monoLabel(String text, int px, int color) {
        return El.label().text(text).textColor(color).font(FontSpec.of("mono", px, FontSpec.NORMAL));
    }

    /** FontAwesome icon label. */
    public static El icon(String glyph, int px, int color) {
        return El.label().text(glyph).textColor(color).font(FontSpec.of("fa", px, FontSpec.NORMAL));
    }

    private static int safeBuiltinSize(int px) {
        if (px <= 13) return 12;
        if (px <= 16) return 16;
        if (px <= 18) return 18;
        if (px <= 20) return 20;
        if (px <= 24) return 24;
        return 28;
    }

    private static boolean registerFont(FontRegistry fonts, String name, String fileName) {
        String path = resolveFont(fileName);
        if (path != null) {
            fonts.register(name, path);
            return true;
        }
        return false;
    }

    private static String resolveFont(String fileName) {
        String customDir = System.getProperty("lvjb.maple.dir");
        if (customDir != null && !customDir.isEmpty()) {
            Path p = Paths.get(customDir, fileName);
            if (Files.isRegularFile(p)) return p.toAbsolutePath().toString();
        }
        String extracted = extractClasspathFont("/assets/fonts/" + fileName);
        if (extracted != null) return extracted;
        Path local = Paths.get("assets/fonts", fileName);
        if (Files.isRegularFile(local)) return local.toAbsolutePath().toString();
        return null;
    }

    private static String extractClasspathFont(String resourcePath) {
        try (InputStream in = FluentTokens.class.getResourceAsStream(resourcePath)) {
            if (in == null) return null;
            String fileName = Paths.get(resourcePath).getFileName().toString();
            Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"), "lvjb-editor-fonts");
            Files.createDirectories(cacheDir);
            Path target = cacheDir.resolve(fileName);
            if (!Files.isRegularFile(target) || Files.size(target) == 0) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return target.toAbsolutePath().toString();
        } catch (IOException ignored) {
            return null;
        }
    }
}
