package io.lvjb.demo.explorer;

import io.lvjb.demo.explorer.FileOps.FileEntry;
import io.lvjb.generated.LvAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.ui.CanvasEl;
import io.lvjb.ui.El;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

/**
 * Verified LVGL built-in symbol glyphs (from {@code lv_symbol_def.h}) plus
 * Fluent Design 2 color-coded icon badges and self-drawn {@link El#canvas()}
 * vector hero icons.
 *
 * <p>Lightweight {@link El#box()} + symbol badges are used in scrollable file
 * lists/grids (scaling to hundreds of items with zero canvas cache pressure),
 * while rich vector {@link El#canvas()} icons are used in hero headers and
 * modal dialogs.
 */
public final class ExplorerIcons {

    // Verified LVGL 9.6.1 built-in FontAwesome symbol codepoints
    public static final String DIR      = "\uF07B";
    public static final String FILE     = "\uF15B";
    public static final String CUT      = "\uF0C4";
    public static final String COPY     = "\uF0C5";
    public static final String PASTE    = "\uF0EA";
    public static final String TRASH    = "\uF2ED";
    public static final String EDIT     = "\uF304";
    public static final String PLUS     = "\uF067";
    public static final String CLOSE    = "\uF00D";
    public static final String LEFT     = "\uF053";
    public static final String RIGHT    = "\uF054";
    public static final String UP       = "\uF077";
    public static final String REFRESH  = "\uF021";
    public static final String HOME     = "\uF015";
    public static final String DRIVE    = "\uF01C";
    public static final String SETTINGS = "\uF013";
    public static final String LIST     = "\uF00B";
    public static final String IMAGE    = "\uF03E";
    public static final String AUDIO    = "\uF001";
    public static final String VIDEO    = "\uF008";
    public static final String OK       = "\uF00C";
    public static final String WARNING  = "\uF071";
    public static final String DOWNLOAD = "\uF019";
    public static final String SHUFFLE  = "\uF074";
    public static final String BARS     = "\uF0C9";

    private ExplorerIcons() {}

    /** Pick an LVGL symbol glyph matching a file entry's kind/extension. */
    public static String symbolFor(FileEntry e) {
        if (e.isDirectory) return DIR;
        switch (e.extension) {
            case "png": case "jpg": case "jpeg": case "gif": case "bmp": case "webp": case "svg":
                return IMAGE;
            case "mp3": case "wav": case "flac": case "ogg":
                return AUDIO;
            case "mp4": case "mkv": case "mov": case "webm":
                return VIDEO;
            default:
                return FILE;
        }
    }

    /** Pick a Windows 11 Fluent icon tint color matching a file entry's kind/extension. */
    public static int colorFor(FileEntry e) {
        if (e.isDirectory) return 0xFFE8B339; // Win11 Golden Folder
        switch (e.extension) {
            case "java": case "kt": case "cs": case "c": case "cpp": case "h": case "py": case "js": case "ts":
                return 0xFF0078D4; // Fluent Blue (Code)
            case "md": case "txt": case "json": case "xml": case "yaml": case "yml": case "gradle": case "cmake":
                return 0xFF008272; // Teal (Docs / Config)
            case "png": case "jpg": case "jpeg": case "gif": case "bmp": case "webp": case "svg":
                return 0xFF8764B8; // Iris Purple (Images)
            case "zip": case "jar": case "tar": case "gz": case "7z": case "rar":
                return 0xFFCA5010; // Amber (Archives)
            case "exe": case "dll": case "so": case "dylib": case "bat": case "ps1": case "sh":
                return 0xFF107C10; // Emerald (Executables / Scripts)
            case "ttf": case "otf":
                return 0xFFE3008C; // Rose (Fonts)
            default:
                return 0xFF6B7280; // Neutral Slate
        }
    }

    /** Lightweight touch-friendly icon badge for file rows and grid tiles. */
    public static El fileBadge(FileEntry e, int boxSize) {
        int tint = colorFor(e);
        int bg = (tint & 0x00FFFFFF) | 0x26000000;
        String sym = symbolFor(e);
        return El.box().width(boxSize).height(boxSize).radius(boxSize >= 44 ? 10 : 6)
                .padAll(0).borderWidth(0)
                .bgColor(bg)
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0)
                .children(El.label().text(sym).textColor(tint).align(LvAlign.CENTER)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(boxSize >= 44 ? 24 : 14, 0, 0, 0)));
    }

    /** Self-drawn vector Windows 11 Golden Folder icon (for headers & Properties dialog). */
    public static CanvasEl folderHeroCanvas(int size) {
        return El.canvas().width(size).height(size).draw((g, sz) -> {
            float w = sz.w, h = sz.h;
            // Back folder plate with top-left tab
            g.fillRoundRect(w * 0.08f, h * 0.16f, w * 0.42f, h * 0.24f, 4, Brush.solid(0xFFD99B1E));
            g.fillRoundRect(w * 0.08f, h * 0.24f, w * 0.84f, h * 0.62f, 5, Brush.solid(0xFFE0A423));
            // Front folder flap with warm golden gradient
            g.fillRoundRect(w * 0.08f, h * 0.34f, w * 0.84f, h * 0.54f, 5,
                    Brush.linear(0, h * 0.34f, 0, h * 0.88f,
                            Brush.stop(0xFFFFD86F, 0), Brush.stop(0xFFF2B632, 255)));
            // Subtle top highlight line on flap
            g.drawLine(w * 0.14f, h * 0.36f, w * 0.86f, h * 0.36f, new Stroke(1.5f, 0x99FFFFFF));
        });
    }

    /** Self-drawn vector File icon with folded corner and type color bar (for Properties dialog). */
    public static CanvasEl fileHeroCanvas(FileEntry entry, int size) {
        if (entry.isDirectory) return folderHeroCanvas(size);
        int tint = colorFor(entry);
        return El.canvas().width(size).height(size).draw((g, sz) -> {
            float w = sz.w, h = sz.h;
            // Document body
            g.fillRoundRect(w * 0.16f, h * 0.08f, w * 0.68f, h * 0.84f, 5, Brush.solid(0xFFFFFFFF));
            g.drawRoundRect(w * 0.16f, h * 0.08f, w * 0.68f, h * 0.84f, 5, new Stroke(1.5f, 0xFFD0D5DD));
            // Colored type banner
            g.fillRoundRect(w * 0.24f, h * 0.20f, w * 0.52f, h * 0.22f, 3, Brush.solid(tint));
            // Text placeholder lines
            g.fillRoundRect(w * 0.24f, h * 0.52f, w * 0.52f, h * 0.08f, 2, Brush.solid(0xFFCBD5E1));
            g.fillRoundRect(w * 0.24f, h * 0.66f, w * 0.38f, h * 0.08f, 2, Brush.solid(0xFFE2E8F0));
        });
    }

    /** Self-drawn vector dark-mode toggle icon: a crescent moon in light mode
     *  (tap to go dark) or a rayed sun in dark mode (tap to go light). No font
     *  dependency — LVGL's built-in symbol set has no moon/sun glyph. {@code bg}
     *  is the button background, used to carve the crescent. */
    public static CanvasEl themeIconCanvas(int size, boolean dark, int bg) {
        return El.canvas().width(size).height(size).draw((g, sz) -> {
            float w = sz.w, h = sz.h;
            float cx = w * 0.5f, cy = h * 0.5f, r = Math.min(w, h) * 0.5f;
            if (dark) {
                // Sun: core disc + 8 rays.
                g.fillCircle(cx, cy, r * 0.42f, Brush.solid(0xFFFFC83D));
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4.0;
                    float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                    g.drawLine(cx + ca * r * 0.62f, cy + sa * r * 0.62f,
                            cx + ca * r * 0.88f, cy + sa * r * 0.88f,
                            new Stroke(1.6f, 0xFFFFC83D));
                }
            } else {
                // Crescent moon: disc minus an offset bg-colored disc.
                g.fillCircle(cx, cy, r * 0.72f, Brush.solid(0xFF5B6472));
                g.fillCircle(cx + r * 0.34f, cy - r * 0.22f, r * 0.62f, Brush.solid(bg));
            }
        });
    }

    /** Small drive indicator bar for the left navigation pane. */
    public static El driveBadge(int accent) {
        return El.box().width(24).height(24).radius(5).padAll(0).borderWidth(0)
                .bgColor((accent & 0x00FFFFFF) | 0x22000000)
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0)
                .children(El.label().text(DRIVE).textColor(accent).align(LvAlign.CENTER));
    }

    /** Small color swatch helper for status/attribute tags. */
    public static El tagPill(String text, int bg, int fg) {
        return El.box().width(Layout.contentSize()).height(24).padAll(4).radius(4).borderWidth(0)
                .bgColor(bg).prop(PropId.CLICKABLE, 0).scrollable(false).scrollbarMode(0)
                .children(El.label().text(text).textColor(fg).align(LvAlign.CENTER)
                        .prop(PropId.TEXT_STYLE, StyleDescriptor.text(12, 0, 0, 0)));
    }

    /** Horizontal divider helper. */
    public static El hDivider(int argb) {
        return El.box().width(io.lvjb.runtime.Layout.pct(100)).height(1)
                .padAll(0).radius(0).borderWidth(0).bgColor(argb).prop(PropId.CLICKABLE, 0);
    }

    /** Vertical divider helper for grouped toolbars. */
    public static El vDivider(int argb, int height) {
        return El.box().width(1).height(height)
                .padAll(0).radius(0).borderWidth(0).bgColor(argb).prop(PropId.CLICKABLE, 0);
    }
}
