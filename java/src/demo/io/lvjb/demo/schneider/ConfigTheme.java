package io.lvjb.demo.schneider;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Color;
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
import io.lvjb.ui.ThemeScope;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Modernized Fluent Design 2 + EcoStruxure / Vijeo Designer token system.
 *
 * <p>Uses JAR-embedded TTF fonts ({@code Lato-Regular.ttf}, {@code Ubuntu-Medium.ttf})
 * with automatic FreeType fallback to {@code fa-solid-900.ttf} (Font Awesome 6 Free Solid)
 * for all special UI icons and {@code NotoSansSC-subset.ttf} for CJK glyphs.
 * Covers all 6 landscape HMI resolutions: {@code 1920x1080}, {@code 1366x768},
 * {@code 1280x800}, {@code 1024x600}, {@code 800x480}, and {@code 480x272}.
 */
public final class ConfigTheme {

    public static final int BRAND_GREEN_LIGHT = 0xFF22C55E; // Modern EcoStruxure Emerald
    public static final int BRAND_GREEN_DEEP  = 0xFF00873E; // Deep Schneider Emerald

    public static final Theme LIGHT = new Theme("se-fluent-light", 0xFFEEF2F6, 0xFF0F172A, BRAND_GREEN_DEEP);
    public static final Theme DARK  = new Theme("se-fluent-dark",  0xFF0B0F14, 0xFFF1F5F9, BRAND_GREEN_LIGHT);

    public static final StyleSlot PLAIN_SLOT  = StyleSlot.of("se-plain");
    public static final StyleSlot CARD_SLOT   = StyleSlot.of("se-card");
    public static final StyleSlot BANNER_SLOT = StyleSlot.of("se-banner");

    public static final byte[] ANIM_PAGE_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 160)
            .add(0, PropId.Y, Transition.Curve.EASE_OUT, 10, 0, 180)
            .build();
    public static final byte[] ANIM_MODAL_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 150)
            .build();
    public static final byte[] ANIM_KB_ENTER = Transition.timeline()
            .add(0, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, 150)
            .add(0, PropId.Y, Transition.Curve.EASE_OUT, 28, 0, 170)
            .build();

    // Embedded TTF font registration state
    private static volatile boolean ttfLoaded;
    private static volatile String[] fallbackChain = new String[0];
    private static volatile String loadedFontSummary = "Built-in Montserrat";

    /**
     * Landscape-optimized responsive metrics across all 6 HMI resolutions.
     * Uses a single unified command header ({@code headerH}) instead of two stacked bars.
     */
    public static final class LayoutMetrics {
        public final String tier;
        public final int vw, vh;
        public final int headerH;
        public final int sidebarW;
        public final int navItemH;
        public final int subNavH;
        public final int tabH;
        public final int contentPad;
        public final int cardPad;
        public final int cardGap;
        public final int inputH;
        public final int bannerH;
        public final int btnH;
        public final int tileH;
        public final int brandPx;
        public final int titlePx;
        public final int bodyPx;
        public final int subPx;
        public final boolean twoCol;
        public final boolean stackControlRow;
        public final boolean iconOnlyRail;
        public final boolean showSubNavTree;
        public final boolean showTopPills;
        public final int kbKeyH;
        public final int kbPad;
        public final int kbGap;
        public final int kbFontPx;
        public final int numKbW;
        public final int modalW;
        public final boolean compactModal;

        private LayoutMetrics(String tier, int vw, int vh,
                              int headerH, int sidebarW, int navItemH, int subNavH,
                              int tabH, int contentPad, int cardPad, int cardGap,
                              int inputH, int bannerH, int btnH, int tileH,
                              int brandPx, int titlePx, int bodyPx, int subPx,
                              boolean twoCol, boolean stackControlRow, boolean iconOnlyRail,
                              boolean showSubNavTree, boolean showTopPills,
                              int kbKeyH, int kbPad, int kbGap, int kbFontPx, int numKbW,
                              int modalW, boolean compactModal) {
            this.tier = tier;
            this.vw = vw;
            this.vh = vh;
            this.headerH = headerH;
            this.sidebarW = sidebarW;
            this.navItemH = navItemH;
            this.subNavH = subNavH;
            this.tabH = tabH;
            this.contentPad = contentPad;
            this.cardPad = cardPad;
            this.cardGap = cardGap;
            this.inputH = inputH;
            this.bannerH = bannerH;
            this.btnH = btnH;
            this.tileH = tileH;
            this.brandPx = brandPx;
            this.titlePx = titlePx;
            this.bodyPx = bodyPx;
            this.subPx = subPx;
            this.twoCol = twoCol;
            this.stackControlRow = stackControlRow;
            this.iconOnlyRail = iconOnlyRail;
            this.showSubNavTree = showSubNavTree;
            this.showTopPills = showTopPills;
            this.kbKeyH = kbKeyH;
            this.kbPad = kbPad;
            this.kbGap = kbGap;
            this.kbFontPx = kbFontPx;
            this.numKbW = numKbW;
            this.modalW = modalW;
            this.compactModal = compactModal;
        }

        public static LayoutMetrics of(int vw, int vh) {
            if (vw >= 1600 && vh >= 900) {
                // 1920x1080 (XL) — single 52px header
                return new LayoutMetrics("1920x1080", vw, vh,
                        52, 248, 44, 36, 44, 24, 18, 14,
                        42, 36, 36, 84, 18, 18, 15, 13,
                        true, false, false, true, true,
                        46, 12, 7, 17, 500, 460, false);
            }
            if (vw >= 1150 && vh >= 680) {
                // 1366x768 & 1280x800 (LG) — single 46px header
                return new LayoutMetrics(vw >= 1340 ? "1366x768" : "1280x800", vw, vh,
                        46, 220, 40, 32, 40, 18, 14, 12,
                        36, 32, 32, 74, 16, 16, 14, 12,
                        true, false, false, true, true,
                        40, 10, 6, 15, 440, 420, false);
            }
            if (vw >= 900 && vh >= 520) {
                // 1024x600 (MD) — single 42px header
                return new LayoutMetrics("1024x600", vw, vh,
                        42, 188, 38, 30, 36, 14, 12, 10,
                        34, 30, 30, 66, 15, 15, 13, 12,
                        true, false, false, true, false,
                        34, 8, 5, 14, 380, 380, false);
            }
            if (vw >= 640 && vh >= 380) {
                // 800x480 (SM) — single 38px header
                return new LayoutMetrics("800x480", vw, vh,
                        38, 148, 36, 28, 34, 10, 10, 8,
                        32, 28, 28, 60, 14, 14, 13, 11,
                        true, true, false, true, false,
                        30, 8, 4, 13, 340, 350, false);
            }
            // 480x272 (XS) — single 34px header + 46px icon-only rail
            return new LayoutMetrics("480x272", vw, vh,
                    34, 46, 38, 0, 30, 8, 8, 6,
                    28, 26, 26, 48, 13, 13, 12, 11,
                    false, true, true, false, false,
                    25, 5, 4, 12, Math.min(300, Math.max(240, vw - 16)),
                    Math.min(330, Math.max(260, vw - 20)), true);
        }
    }

    private ConfigTheme() {}

    /**
     * Register JAR-embedded TTF fonts ({@code Lato-Regular.ttf}, {@code Ubuntu-Medium.ttf})
     * with FreeType fallback chain ({@code fa-solid-900.ttf} for icons, {@code NotoSansSC-subset.ttf}
     * for CJK). Works offline and cross-platform from the standalone demo JAR.
     */
    public static void initFonts() {
        FontRegistry reg = new FontRegistry();
        String regular = resolveFont(
                "classpath:/assets/fonts/Lato-Regular.ttf",
                "assets/fonts/Lato-Regular.ttf",
                "C:/Windows/Fonts/segoeui.ttf");
        String bold = resolveFont(
                "classpath:/assets/fonts/Ubuntu-Medium.ttf",
                "assets/fonts/Ubuntu-Medium.ttf",
                "C:/Windows/Fonts/segoeuib.ttf");
        String icons = resolveFont(
                "classpath:/assets/fonts/fa-solid-900.ttf",
                "assets/fonts/fa-solid-900.ttf");
        String cjk = resolveFont(
                "classpath:/assets/fonts/NotoSansSC-subset.ttf",
                "assets/fonts/NotoSansSC-subset.ttf");

        List<String> fb = new ArrayList<>();
        if (regular != null) {
            reg.register("ui", regular);
            reg.register("ui-bold", bold != null ? bold : regular);
            ttfLoaded = true;
        }
        if (icons != null) {
            reg.register("icons", icons);
            fb.add("icons");
        }
        if (cjk != null) {
            reg.register("cjk", cjk);
            fb.add("cjk");
        }
        fallbackChain = fb.toArray(new String[0]);

        if (ttfLoaded) {
            String base = Paths.get(regular).getFileName().toString();
            loadedFontSummary = fb.isEmpty() ? base : (base + " + fallback(" + String.join(",", fb) + ")");
        }
        if (reg.hasPendingChanges()) {
            ByteBuffer cfg = reg.collectDiff();
            if (cfg != null) RuntimePump.submit(cfg);
        }
    }

    public static String loadedFontSummary() {
        return loadedFontSummary;
    }

    private static String resolveFont(String... candidates) {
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

    private static String extractClasspathFont(String resourcePath) {
        try (InputStream in = ConfigTheme.class.getResourceAsStream(resourcePath)) {
            if (in == null) return null;
            String fileName = Paths.get(resourcePath).getFileName().toString();
            Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"), "lvjb-schneider-fonts");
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

    public static boolean isDark(Theme t) {
        return t == DARK || "se-fluent-dark".equals(t.name);
    }

    // EcoStruxure Glass / Fluent 2 Studio surface tokens
    public static int canvasBg(Theme t)     { return isDark(t) ? 0xFF0B0F14 : 0xFFEEF2F6; }
    public static int topBarBg(Theme t)     { return isDark(t) ? 0xFF111720 : 0xFFFFFFFF; }
    public static int sidebarBg(Theme t)    { return isDark(t) ? 0xFF10161E : 0xFFF8FAFC; }
    public static int cardBg(Theme t)       { return isDark(t) ? 0xFF161E29 : 0xFFFFFFFF; }
    public static int subtleBg(Theme t)     { return isDark(t) ? 0xFF1E2836 : 0xFFF1F5F9; }
    public static int inputBg(Theme t)      { return isDark(t) ? 0xFF0F141B : 0xFFFFFFFF; }
    public static int borderCol(Theme t)    { return isDark(t) ? 0xFF253242 : 0xFFDCE3EC; }
    public static int inputBorder(Theme t)  { return isDark(t) ? 0xFF334357 : 0xFFCBD5E1; }
    public static int mutedText(Theme t)    { return isDark(t) ? 0xFF8B9BB0 : 0xFF64748B; }
    public static int brandBarBg(Theme t)   { return isDark(t) ? BRAND_GREEN_DEEP : BRAND_GREEN_LIGHT; }
    public static int primaryBtnBg(Theme t) { return isDark(t) ? BRAND_GREEN_LIGHT : BRAND_GREEN_DEEP; }
    public static int primaryBtnFg(Theme t) { return isDark(t) ? 0xFF05190D : 0xFFFFFFFF; }
    public static int dangerCol(Theme t)    { return isDark(t) ? 0xFFFB7185 : 0xFFDC2626; }
    public static int dangerTint(Theme t)   { return isDark(t) ? 0xFF2D1218 : 0xFFFEE2E2; }
    public static int warnCol(Theme t)      { return isDark(t) ? 0xFFFBBF24 : 0xFFD97706; }
    public static int warnTint(Theme t)     { return isDark(t) ? 0xFF2E220C : 0xFFFEF3C7; }
    public static int infoBlue(Theme t)     { return isDark(t) ? 0xFF38BDF8 : 0xFF0284C7; }
    public static int infoTint(Theme t)     { return isDark(t) ? 0xFF0D2434 : 0xFFE0F2FE; }
    public static int greenTint(Theme t)    { return isDark(t) ? 0xFF0C2818 : 0xFFDCFCE7; }

    public static void apply(StateStore store, boolean dark, LayoutMetrics m) {
        Theme t = dark ? DARK : LIGHT;
        int builtinPx = m.bodyPx <= 12 ? 12 : (m.bodyPx <= 14 ? 14 : 16);
        store.setTheme(t.accent, dangerCol(t), dark, builtinPx);
        store.setStyle(PLAIN_SLOT, Style.builder()
                .bgOpa(0).borderWidth(0).padAll(0).radius(0).build());
        store.setStyle(CARD_SLOT, Style.builder()
                .bgColor(cardBg(t)).bgOpa(255)
                .borderWidth(1).borderColor(borderCol(t))
                .radius(8).padAll(m.cardPad).build());
        store.setStyle(BANNER_SLOT, Style.builder()
                .bgColor(subtleBg(t)).bgOpa(255)
                .borderWidth(1).borderColor(borderCol(t))
                .radius(6).padAll(0).build());
    }

    /** TTF text with automatic Font Awesome icon + CJK fallback chain. */
    public static El text(String s, int px, int color) {
        return styledText(s, px, false, color);
    }

    /** Bold/Medium TTF heading text with icon + CJK fallback chain. */
    public static El boldText(String s, int px, int color) {
        return styledText(s, px, true, color);
    }

    /** Special icon glyph rendered via embedded Font Awesome TTF fallback chain. */
    public static El icon(String glyph, int px, int color) {
        return styledText(glyph, px, false, color);
    }

    private static El styledText(String s, int px, boolean bold, int color) {
        El lbl = El.label().text(s).textColor(color);
        if (ttfLoaded) {
            String family = bold ? "ui-bold" : "ui";
            int style = bold ? FontRegistry.STYLE_BOLD : FontRegistry.STYLE_NORMAL;
            byte[] blob = FontRegistry.font(family, px, style, FontRegistry.KERNING_NORMAL, fallbackChain);
            return lbl.prop(PropId.FONT, blob);
        }
        int builtinPx = px <= 12 ? 12 : (px <= 14 ? 14 : (px <= 16 ? 16 : (px <= 18 ? 18 : 20)));
        return lbl.prop(PropId.TEXT_STYLE, StyleDescriptor.text(builtinPx, 0, 0, 0));
    }

    public static El hDivider(Theme t) {
        return El.box().width(Layout.pct(100)).height(1).padAll(0).radius(0).borderWidth(0)
                .bgColor(borderCol(t)).prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0);
    }

    public static El vDivider(Theme t) {
        return El.box().width(1).height(Layout.pct(100)).padAll(0).radius(0).borderWidth(0)
                .bgColor(borderCol(t)).prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0);
    }

    public static El card(LayoutMetrics m, El... children) {
        return El.column(m.cardGap).style(CARD_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0)
                .children(children);
    }

    public static El cardHeader(String title, String badgeText, int badgeBg, int badgeFg,
                                LayoutMetrics m, Theme t) {
        if (badgeText == null || badgeText.isEmpty()) {
            return boldText(title, m.titlePx, t.text);
        }
        return El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        boldText(title, m.titlePx, t.text).flexGrow(1),
                        statusPill(badgeText, badgeBg, badgeFg, m));
    }

    public static El statusPill(String label, int bg, int fg, LayoutMetrics m) {
        int h = m.iconOnlyRail ? 20 : 22;
        int w = Math.max(52, label.length() * (m.iconOnlyRail ? 7 : 8) + 16);
        return El.box().width(w).height(h).padAll(0).radius(h / 2)
                .bgColor(bg).borderWidth(0)
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0)
                .children(text(label, 11, fg).align(LvAlign.CENTER));
    }

    public static El pairRow(LayoutMetrics m, El first, El second) {
        if (!m.twoCol) {
            if (second == null) return first;
            return El.column(m.cardGap).style(PLAIN_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .scrollable(false).scrollbarMode(0)
                    .children(first, second);
        }
        El right = second != null ? second : El.spacer().style(PLAIN_SLOT).flexGrow(1).height(1);
        return El.row(m.cardGap).style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0)
                .children(first, right);
    }

    public static El toggleSwitch(boolean checked, El.Handler onToggle, LayoutMetrics m, Theme t) {
        int swW = m.iconOnlyRail ? 38 : 44;
        int swH = m.iconOnlyRail ? 20 : 22;
        int knob = swH - 6;
        int trackBg = checked ? primaryBtnBg(t) : (isDark(t) ? 0xFF39424B : 0xFF94A0AD);
        return El.box().width(swW).height(swH).padAll(3).radius(swH / 2)
                .bgColor(trackBg).borderWidth(0)
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onToggle)
                .children(
                        El.box().width(knob).height(knob).padAll(0).radius(knob / 2)
                                .bgColor(0xFFFFFFFF).borderWidth(0)
                                .align(checked ? LvAlign.RIGHT_MID : LvAlign.LEFT_MID)
                                .prop(PropId.CLICKABLE, 0)
                                .scrollable(false).scrollbarMode(0));
    }

    public static El toggleRow(String title, String subtitle, boolean checked,
                               El.Handler onToggle, LayoutMetrics m, Theme t) {
        El left = (subtitle == null || m.iconOnlyRail)
                ? text(title, m.bodyPx, t.text).flexGrow(1)
                : El.column(2).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                        .prop(PropId.CLICKABLE, 0)
                        .children(text(title, m.bodyPx, t.text), text(subtitle, m.subPx, mutedText(t)));
        return El.row(10).style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(left, toggleSwitch(checked, onToggle, m, t));
    }

    public static El inputField(String label, String value, boolean disabled,
                                El.Handler onTap, LayoutMetrics m, Theme t) {
        int fg = disabled ? mutedText(t) : t.text;
        int bg = disabled ? subtleBg(t) : inputBg(t);
        String shown = (value == null || value.isEmpty()) ? "Tap to enter..." : value;
        El box = El.box().width(Layout.pct(100)).height(m.inputH)
                .padAll(0).radius(6)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(inputBorder(t)))
                .prop(PropId.CLICKABLE, disabled ? 0 : 1)
                .scrollable(false).scrollbarMode(0)
                .children(
                        text(shown, m.bodyPx, fg).align(LvAlign.LEFT_MID).x(10),
                        icon(disabled ? "" : "\uF11C", m.bodyPx, mutedText(t))
                                .align(LvAlign.RIGHT_MID).x(-10));
        if (!disabled && onTap != null) {
            box.onClicked(onTap);
        }
        El col = El.column(4).style(PLAIN_SLOT).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0)
                .children(text(label, m.subPx, mutedText(t)), box);
        return m.twoCol ? col.flexGrow(1) : col.width(Layout.pct(100));
    }

    public static El infoBanner(String msg, LayoutMetrics m, Theme t) {
        return alertBanner("info", msg, m, t);
    }

    /** Semantic tinted alert banner: "info", "success", "error", or "warn". */
    public static El alertBanner(String kind, String msg, LayoutMetrics m, Theme t) {
        int bg, fg;
        String glyph;
        switch (kind) {
            case "success": bg = greenTint(t);  fg = t.accent;     glyph = "\uF00C"; break;
            case "error":   bg = dangerTint(t); fg = dangerCol(t); glyph = "\uF06A"; break;
            case "warn":    bg = warnTint(t);   fg = warnCol(t);   glyph = "\uF071"; break;
            default:        bg = infoTint(t);   fg = infoBlue(t);  glyph = "\uF05A"; break;
        }
        return El.box()
                .width(Layout.pct(100)).height(m.bannerH).padAll(0).radius(6)
                .bgColor(bg).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(fg))
                .prop(PropId.CLICKABLE, 0)
                .scrollable(false).scrollbarMode(0)
                .children(
                        icon(glyph, m.bodyPx, fg).align(LvAlign.LEFT_MID).x(10),
                        text(msg, m.subPx, fg).align(LvAlign.LEFT_MID).x(32));
    }

    /** Responsive 3-column row on wide screens, stacked cleanly on 480x272. */
    public static El tripleRow(LayoutMetrics m, El a, El b, El c) {
        if (!m.twoCol) {
            return El.column(m.cardGap).style(PLAIN_SLOT)
                    .width(Layout.pct(100)).height(Layout.contentSize())
                    .children(a, b, c);
        }
        return El.row(m.cardGap).style(PLAIN_SLOT)
                .width(Layout.pct(100)).height(Layout.contentSize())
                .children(a, b, c);
    }

    public static El segmentedTabs(String[] labels, int activeIdx, java.util.function.IntConsumer onSelect,
                                   LayoutMetrics m, Theme t) {
        El[] tabs = new El[labels.length];
        int innerH = m.tabH - 8;
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean active = (i == activeIdx);
            tabs[i] = El.box().flexGrow(1).height(innerH).padAll(0).radius(6)
                    .bgColor(active ? cardBg(t) : subtleBg(t))
                    .borderWidth(active ? 1 : 0)
                    .prop(PropId.BORDER_COLOR, Color.of(active ? t.accent : borderCol(t)))
                    .prop(PropId.CLICKABLE, 1)
                    .scrollable(false).scrollbarMode(0)
                    .onClicked(() -> onSelect.accept(idx))
                    .children(
                            (active ? boldText(labels[i], m.bodyPx, t.accent) : text(labels[i], m.bodyPx, mutedText(t)))
                                    .align(LvAlign.CENTER),
                            El.box().width(active ? 26 : 0).height(active ? 3 : 0).padAll(0).radius(2)
                                    .borderWidth(0).bgColor(t.accent).align(LvAlign.BOTTOM_MID)
                                    .prop(PropId.CLICKABLE, 0));
        }
        return El.row(4)
                .width(Layout.pct(100)).height(m.tabH).padAll(4).radius(8)
                .bgColor(subtleBg(t)).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(borderCol(t)))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(tabs);
    }

    public static El button(String label, int width, int height, boolean primary, El.Handler onClick,
                            LayoutMetrics m, Theme t) {
        int bg = primary ? primaryBtnBg(t) : cardBg(t);
        int fg = primary ? primaryBtnFg(t) : t.text;
        return El.box().width(width).height(height).padAll(0).radius(6)
                .bgColor(bg)
                .borderWidth(primary ? 0 : 1)
                .prop(PropId.BORDER_COLOR, Color.of(borderCol(t)))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children((primary ? boldText(label, m.subPx, fg) : text(label, m.subPx, fg)).align(LvAlign.CENTER));
    }

    public static El choicePill(String label, boolean active, El.Handler onClick,
                                LayoutMetrics m, Theme t) {
        int h = m.iconOnlyRail ? 26 : 30;
        return El.box().flexGrow(1).height(h).padAll(0).radius(6)
                .bgColor(active ? greenTint(t) : subtleBg(t))
                .borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(active ? t.accent : borderCol(t)))
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, m.subPx, active ? t.accent : t.text).align(LvAlign.CENTER));
    }

    public static El choiceRow(String label, LayoutMetrics m, Theme t, El... pills) {
        El pillBar = El.row(6).style(PLAIN_SLOT).height(Layout.contentSize())
                .scrollable(false).scrollbarMode(0)
                .children(pills);
        if (m.stackControlRow) {
            return El.column(6).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                    .children(text(label, m.bodyPx, t.text), pillBar.width(Layout.pct(100)));
        }
        return El.row(12).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(text(label, m.bodyPx, t.text).width(172), pillBar.flexGrow(1));
    }

    public static El kpiCard(String label, String value, String sub, int accentCol,
                             El.Handler onClick, LayoutMetrics m, Theme t) {
        El col = El.column(2).flexGrow(1).height(m.iconOnlyRail ? 58 : 72)
                .padAll(m.iconOnlyRail ? 8 : 11).radius(8)
                .bgColor(cardBg(t)).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(borderCol(t)))
                .prop(PropId.CLICKABLE, onClick != null ? 1 : 0)
                .scrollable(false).scrollbarMode(0)
                .children(
                        text(label, m.subPx, mutedText(t)),
                        boldText(value, m.titlePx, accentCol),
                        text(sub, 11, mutedText(t)));
        if (onClick != null) col.onClicked(onClick);
        return m.twoCol ? col : col.width(Layout.pct(100));
    }

    public static El menuTile(String glyph, String title, String desc, String badge,
                              El.Handler onClick, LayoutMetrics m, Theme t) {
        int iconBox = m.iconOnlyRail ? 32 : 38;
        int pad = m.iconOnlyRail ? 8 : 12;
        El textCol = m.iconOnlyRail
                ? boldText(title, m.bodyPx, t.text).flexGrow(1)
                : El.column(2).style(PLAIN_SLOT).flexGrow(1).height(Layout.contentSize())
                        .prop(PropId.CLICKABLE, 0)
                        .children(boldText(title, m.bodyPx, t.text), text(desc, m.subPx, mutedText(t)));
        El right = (badge != null && !badge.isEmpty() && !m.iconOnlyRail)
                ? statusPill(badge, subtleBg(t), mutedText(t), m)
                : icon("\uF054", m.subPx, mutedText(t));
        El tile = El.row(10).height(m.tileH).padAll(pad).radius(8)
                .bgColor(cardBg(t)).borderWidth(1).prop(PropId.BORDER_COLOR, Color.of(borderCol(t)))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .prop(PropId.CLICKABLE, 1)
                .scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().width(iconBox).height(iconBox).padAll(0).radius(8)
                                .bgColor(greenTint(t)).borderWidth(0)
                                .prop(PropId.CLICKABLE, 0)
                                .scrollable(false).scrollbarMode(0)
                                .children(icon(glyph, m.iconOnlyRail ? 14 : 16, t.accent).align(LvAlign.CENTER)),
                        textCol,
                        right);
        return m.twoCol ? tile.flexGrow(1) : tile.width(Layout.pct(100));
    }

    public static El progressRow(String label, String detail, int percent, LayoutMetrics m, Theme t) {
        int clamped = Math.max(0, Math.min(100, percent));
        int fillCol = clamped >= 85 ? dangerCol(t) : (clamped >= 70 ? warnCol(t) : t.accent);
        return El.column(5).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                .children(
                        El.row(8).style(PLAIN_SLOT).width(Layout.pct(100)).height(Layout.contentSize())
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        text(label, m.bodyPx, t.text).flexGrow(1),
                                        text(detail, m.subPx, mutedText(t))),
                        El.box().width(Layout.pct(100)).height(m.iconOnlyRail ? 8 : 10).padAll(0).radius(5)
                                .bgColor(subtleBg(t)).borderWidth(0)
                                .prop(PropId.CLICKABLE, 0)
                                .scrollable(false).scrollbarMode(0)
                                .children(
                                        El.box().width(Layout.pct(clamped)).height(m.iconOnlyRail ? 8 : 10)
                                                .padAll(0).radius(5)
                                                .bgColor(fillCol).borderWidth(0)
                                                .prop(PropId.CLICKABLE, 0)
                                                .scrollable(false).scrollbarMode(0)));
    }

    public static Theme currentTheme() {
        return ThemeScope.current();
    }
}
