package io.lvjb.demo.explorer;

import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Style;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.StyleSlot;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Windows 11 File Explorer Fluent Design 2 theme tokens, shared {@link StyleSlot}s,
 * motion policies, and cross-platform TTF {@link FontRegistry} bootstrap.
 */
public final class ExplorerTheme {

    public static final Theme LIGHT = new Theme("exp-light", 0xFFF3F3F3, 0xFF1A1A1A, 0xFF0067C0);
    public static final Theme DARK  = new Theme("exp-dark",  0xFF202020, 0xFFFFFFFF, 0xFF60CDFF);

    public static final StyleSlot PLAIN_SLOT        = StyleSlot.of("exp-plain");
    public static final StyleSlot SURFACE_SLOT      = StyleSlot.of("exp-surface");
    public static final StyleSlot CHROME_BAR_SLOT   = StyleSlot.of("exp-chrome-bar");
    public static final StyleSlot ROW_SLOT          = StyleSlot.of("exp-row");
    public static final StyleSlot ROW_SELECTED_SLOT = StyleSlot.of("exp-row-sel");
    public static final StyleSlot TILE_SLOT         = StyleSlot.of("exp-tile");
    public static final StyleSlot TILE_SELECTED_SLOT= StyleSlot.of("exp-tile-sel");

    public static final byte[] ANIM_BG = Transition.of(PropId.BG_COLOR, 110, Transition.Curve.EASE_OUT);
    public static final byte[] ANIM_MODAL_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 150)
            .build();
    public static final byte[] ANIM_MODAL_EXIT = Transition.of(PropId.OPA, 110, Transition.Curve.EASE_OUT);
    public static final byte[] ANIM_KB_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 160)
            .add(0, PropId.Y, Transition.Curve.EASE_OUT, 42, 0, 180)
            .build();
    /** Edge-style vertical-tab panel slide-out: width grows from the collapsed
     *  rail (40) to the named panel (180) while fading in, overlaying content. */
    public static final byte[] ANIM_RAIL_ENTER = Transition.timeline()
            .add(0, PropId.WIDTH, Transition.Curve.EASE_OUT, 40, 180, 180)
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 150)
            .build();

    // TTF font registration state (set once at startup)
    private static volatile boolean ttfLoaded;
    private static volatile String[] fallbackChain = new String[0];
    private static volatile String loadedFontName = "Built-in Montserrat";

    private ExplorerTheme() {}

    /**
     * Auto-discover and register cross-platform TTF/TTC fonts with a full
     * multi-language fallback chain via {@link FontRegistry}:
     * primary Latin/Cyrillic/Greek/Arabic/Hebrew (Segoe UI / Lato / DejaVu / Arial)
     * -> CJK Chinese (Microsoft YaHei / SimHei / PingFang / NotoSansCJK / bundled NotoSansSC)
     * -> Japanese (Yu Gothic / Hiragino)
     * -> Korean (Malgun Gothic / AppleSDGothicNeo)
     * -> Indic (Nirmala UI)
     * -> LVGL built-in default (symbol fallback).
     */
    public static void initFonts() {
        FontRegistry reg = new FontRegistry();
        String regular = firstExisting(
                System.getProperty("lvjb.explorer.font", ""),
                "C:/Windows/Fonts/segoeui.ttf",
                "build/lvgl-961/examples/libs/freetype/Lato-Regular.ttf",
                "build/lvgl-src/examples/libs/freetype/Lato-Regular.ttf",
                "/System/Library/Fonts/Supplemental/Arial.ttf",
                "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
                "classpath:/assets/fonts/Lato-Regular.ttf"
        );
        String bold = firstExisting(
                "C:/Windows/Fonts/segoeuib.ttf",
                "build/lvgl-961/examples/libs/tiny_ttf/Ubuntu-Medium.ttf",
                "build/lvgl-src/examples/libs/tiny_ttf/Ubuntu-Medium.ttf",
                "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
                "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
                "classpath:/assets/fonts/Ubuntu-Medium.ttf"
        );
        String cjk = firstExisting(
                System.getProperty("lvjb.explorer.font.cjk", ""),
                "C:/Windows/Fonts/msyh.ttc",
                "C:/Windows/Fonts/simhei.ttf",
                "C:/Windows/Fonts/simsun.ttc",
                "/System/Library/Fonts/PingFang.ttc",
                "/System/Library/Fonts/STHeiti Medium.ttc",
                "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
                "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc",
                "assets/fonts/NotoSansSC-subset.ttf",
                "classpath:/assets/fonts/NotoSansSC-subset.ttf"
        );
        String jp = firstExisting(
                "C:/Windows/Fonts/YuGothR.ttc",
                "C:/Windows/Fonts/meiryo.ttc",
                "/System/Library/Fonts/Hiragino Sans GB.ttc"
        );
        String kr = firstExisting(
                "C:/Windows/Fonts/malgun.ttf",
                "/System/Library/Fonts/AppleSDGothicNeo.ttc"
        );
        String indic = firstExisting(
                "C:/Windows/Fonts/Nirmala.ttc",
                "C:/Windows/Fonts/Nirmala.ttf"
        );

        java.util.List<String> fallbacks = new java.util.ArrayList<>();
        if (regular != null) {
            reg.register("ui", regular);
            reg.register("ui-bold", bold != null ? bold : regular);
            ttfLoaded = true;
        }
        if (cjk != null) {
            reg.register("cjk", cjk);
            fallbacks.add("cjk");
        }
        if (jp != null) {
            reg.register("jp", jp);
            fallbacks.add("jp");
        }
        if (kr != null) {
            reg.register("kr", kr);
            fallbacks.add("kr");
        }
        if (indic != null) {
            reg.register("indic", indic);
            fallbacks.add("indic");
        }
        fallbackChain = fallbacks.toArray(new String[0]);
        if (regular != null) {
            String base = Paths.get(regular).getFileName().toString();
            loadedFontName = fallbacks.isEmpty() ? base : (base + " (+" + fallbacks.size() + " lang)");
        }
        if (reg.hasPendingChanges()) {
            ByteBuffer cfg = reg.collectDiff();
            if (cfg != null) RuntimePump.submit(cfg);
        }
    }

    public static boolean isTtfLoaded()     { return ttfLoaded; }
    public static String loadedFontName()   { return loadedFontName; }

    /** Apply TTF font with multi-language fallback chain, or built-in size fallback. */
    public static El styledText(String text, int sizePx, boolean bold, int color) {
        El lbl = El.label().text(text).textColor(color);
        if (ttfLoaded) {
            String family = bold ? "ui-bold" : "ui";
            int style = bold ? FontRegistry.STYLE_BOLD : FontRegistry.STYLE_NORMAL;
            byte[] blob = FontRegistry.font(family, sizePx, style, FontRegistry.KERNING_NORMAL, fallbackChain);
            return lbl.prop(PropId.FONT, blob);
        }
        int builtinPx = sizePx <= 12 ? 12 : (sizePx <= 14 ? 14 : (sizePx <= 16 ? 16 : (sizePx <= 18 ? 18 : 20)));
        return lbl.prop(PropId.TEXT_STYLE, StyleDescriptor.text(builtinPx, 0, 0, 0));
    }

    private static String firstExisting(String... candidates) {
        for (String c : candidates) {
            if (c == null || c.isEmpty()) continue;
            if (c.startsWith("classpath:")) {
                String extracted = extractClasspathFont(c.substring("classpath:".length()));
                if (extracted != null) return extracted;
                continue;
            }
            Path p = Paths.get(c);
            if (Files.isRegularFile(p)) return p.toAbsolutePath().toString();
        }
        return null;
    }

    /** Extract a JAR-embedded font resource once to a temp cache dir for FreeType. */
    private static String extractClasspathFont(String resourcePath) {
        try (InputStream in = ExplorerTheme.class.getResourceAsStream(resourcePath)) {
            if (in == null) return null;
            String fileName = resourcePath.substring(resourcePath.lastIndexOf('/') + 1);
            Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"), "lvjb-fonts");
            Files.createDirectories(cacheDir);
            Path out = cacheDir.resolve(fileName);
            if (!Files.isRegularFile(out) || Files.size(out) == 0) {
                Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            }
            return out.toAbsolutePath().toString();
        } catch (IOException ignored) {
            return null;
        }
    }

    public static boolean isDark(Theme t) { return t == DARK; }

    public static int chromeBg(Theme t)      { return isDark(t) ? 0xFF202020 : 0xFFEFEFEF; }
    public static int toolbarBg(Theme t)     { return isDark(t) ? 0xFF2B2B2B : 0xFFF9F9F9; }
    public static int surfaceBg(Theme t)     { return isDark(t) ? 0xFF191919 : 0xFFFFFFFF; }
    public static int tabActiveBg(Theme t)   { return isDark(t) ? 0xFF2B2B2B : 0xFFF9F9F9; }
    public static int tabInactiveBg(Theme t) { return isDark(t) ? 0xFF1A1A1A : 0xFFE5E5E5; }
    public static int hoverBg(Theme t)       { return isDark(t) ? 0xFF333333 : 0xFFE9E9E9; }
    public static int selectedBg(Theme t)    { return isDark(t) ? 0xFF1F3A52 : 0xFFE1EFFA; }
    public static int dividerColor(Theme t)  { return isDark(t) ? 0xFF363636 : 0xFFE2E2E2; }
    public static int secondaryText(Theme t) { return isDark(t) ? 0xFFA6A6A6 : 0xFF5F5F5F; }
    public static int disabledText(Theme t)  { return isDark(t) ? 0xFF606060 : 0xFFA0A0A0; }

    /** O(1) theme + shared style slot updates. */
    public static void apply(StateStore store, boolean dark) {
        int accent = dark ? DARK.accent : LIGHT.accent;
        Theme t = dark ? DARK : LIGHT;
        store.setTheme(accent, 0xFFC42B1C, dark, 14);
        store.setStyle(PLAIN_SLOT, Style.builder()
                .bgOpa(0).borderWidth(0).padAll(0).radius(0).build());
        store.setStyle(SURFACE_SLOT, Style.builder()
                .bgColor(surfaceBg(t)).borderWidth(0).padAll(0).radius(0).build());
        store.setStyle(CHROME_BAR_SLOT, Style.builder()
                .bgColor(toolbarBg(t)).borderWidth(0).radius(0)
                .padLeft(10).padRight(10).padTop(6).padBottom(6).build());
        store.setStyle(ROW_SLOT, Style.builder()
                .bgOpa(0).borderWidth(0).radius(6)
                .padLeft(10).padRight(10).padTop(6).padBottom(6).build());
        store.setStyle(ROW_SELECTED_SLOT, Style.builder()
                .bgColor(selectedBg(t)).borderWidth(1).borderColor(accent).radius(6)
                .padLeft(10).padRight(10).padTop(6).padBottom(6).build());
        store.setStyle(TILE_SLOT, Style.builder()
                .bgColor(toolbarBg(t)).borderWidth(1).borderColor(dividerColor(t)).radius(8)
                .padAll(10).build());
        store.setStyle(TILE_SELECTED_SLOT, Style.builder()
                .bgColor(selectedBg(t)).borderWidth(2).borderColor(accent).radius(8)
                .padAll(10).build());
    }

    public static El vstack(int gap) {
        return El.column(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0);
    }

    public static El hstack(int gap) {
        return El.row(gap).style(PLAIN_SLOT)
                .height(Layout.contentSize())
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0);
    }
}
