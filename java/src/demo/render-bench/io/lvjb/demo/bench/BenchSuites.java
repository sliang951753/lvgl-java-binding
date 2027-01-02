package io.lvjb.demo.bench;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.Media;
import io.lvjb.runtime.Media2;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.El;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.DrawScope;
import io.lvjb.ui.draw.Stroke;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Pure stateless view builders for RenderBenchApp (Rule 2: no direct state
 * mutations, no I/O). Covers every LVGL draw task type, transforms, animations,
 * and label/image caching.
 */
public final class BenchSuites {

    private static final int BG_APP    = 0xFF0E141B;
    private static final int BG_BAR    = 0xFF161F2A;
    private static final int BG_CARD   = 0xFF1B2634;
    private static final int BORDER_HI = 0xFF2E4057;
    private static final int ACCENT    = 0xFF2196F3;
    private static final int ACCENT_OK = 0xFF26A69A;
    private static final int ACCENT_WN = 0xFFFF9800;
    private static final int TEXT_MAIN = 0xFFEAF2FA;
    private static final int TEXT_MUTE = 0xFF8FA3B8;

    private BenchSuites() {}

    public static El render(BenchState s, Consumer<BenchIntent> dispatch) {
        return El.column(0)
                .key("bench-root")
                .fillMaxSize()
                .bgColor(BG_APP)
                .children(
                        topBar(s, dispatch),
                        subBar(s, dispatch),
                        stage(s)
                );
    }

    private static El textBtn(String key, String label, int height, int padH, int radius,
                              int bg, int fg, int fontSize, Runnable onClick) {
        return El.button()
                .key(key)
                .height(height)
                .padHorizontal(padH)
                .radius(radius)
                .bgColor(bg)
                .onClicked(onClick::run)
                .children(
                        El.label()
                                .key(key + "-lbl")
                                .text(label)
                                .textColor(fg)
                                .fontSize(fontSize)
                                .align(LvAlign.CENTER)
                );
    }

    private static El topBar(BenchState s, Consumer<BenchIntent> dispatch) {
        List<El> items = new ArrayList<>();
        items.add(El.label()
                .key("title")
                .text("LVJB RenderBench")
                .textColor(TEXT_MAIN)
                .fontSize(16)
                .padRight(10));

        for (BenchState.Suite suite : BenchState.Suite.values()) {
            boolean active = (suite == s.suite);
            items.add(textBtn("tab-" + suite.name(), suite.label, 30, 10, 6,
                    active ? ACCENT : 0xFF233040,
                    active ? 0xFFFFFFFF : TEXT_MUTE,
                    12,
                    () -> dispatch.accept(new BenchIntent.SelectSuite(suite))));
        }

        items.add(El.spacer().key("top-spacer"));

        String stats = s.samples > 0
                ? String.format(Locale.US, "Frame #%d | avg %.2f ms (%.0f FPS) | min %.2f max %.2f",
                        s.frame, s.avgMs(), s.fps(), s.minMs, s.maxMs)
                : String.format(Locale.US, "Frame #%d | warming up...", s.frame);
        items.add(El.label()
                .key("stats-lbl")
                .text(stats)
                .textColor(ACCENT_OK)
                .fontSize(12));

        return El.row(6)
                .key("top-bar")
                .fillMaxWidth()
                .height(44)
                .padHorizontal(12)
                .bgColor(BG_BAR)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(items.toArray(new El[0]));
    }

    private static El subBar(BenchState s, Consumer<BenchIntent> dispatch) {
        List<El> items = new ArrayList<>();
        items.add(El.label()
                .key("suite-summary")
                .text(s.suite.summary)
                .textColor(TEXT_MUTE)
                .fontSize(12));

        items.add(El.spacer().key("sub-spacer"));

        items.add(El.label().key("dens-lbl").text("Density:").textColor(TEXT_MUTE).fontSize(12));
        for (BenchState.Density d : BenchState.Density.values()) {
            boolean active = (d == s.density);
            items.add(textBtn("dens-" + d.name(), d.label, 24, 8, 4,
                    active ? ACCENT_OK : 0xFF233040, 0xFFFFFFFF, 12,
                    () -> dispatch.accept(new BenchIntent.SetDensity(d))));
        }

        items.add(toggleBtn("anim-btn", s.animating ? "Anim: ON" : "Anim: PAUSED",
                s.animating, () -> dispatch.accept(new BenchIntent.ToggleAnimate())));
        items.add(toggleBtn("cache-btn", s.cacheStatic ? "Cache: STATIC" : "Cache: DYNAMIC",
                s.cacheStatic, () -> dispatch.accept(new BenchIntent.ToggleCacheMode())));
        items.add(toggleBtn("cycle-btn", s.autoCycle ? "Cycle: ON" : "Cycle: OFF",
                s.autoCycle, () -> dispatch.accept(new BenchIntent.ToggleAutoCycle())));
        items.add(textBtn("reset-btn", "Reset", 24, 8, 4, 0xFF324357, TEXT_MAIN, 12,
                () -> dispatch.accept(new BenchIntent.ResetStats())));

        return El.row(6)
                .key("sub-bar")
                .fillMaxWidth()
                .height(34)
                .padHorizontal(12)
                .bgColor(0xFF131B24)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(items.toArray(new El[0]));
    }

    private static El toggleBtn(String key, String text, boolean on, Runnable onClick) {
        return textBtn(key, text, 24, 8, 4,
                on ? ACCENT_WN : 0xFF233040,
                on ? 0xFF101820 : TEXT_MUTE,
                12, onClick);
    }

    private static El stage(BenchState s) {
        El content;
        switch (s.suite) {
            case PRIMITIVES: content = suitePrimitives(s); break;
            case VECTOR:     content = suiteVector(s);     break;
            case TYPOGRAPHY: content = suiteTypography(s); break;
            case TRANSFORMS: content = suiteTransforms(s); break;
            case CANVAS_IMG: content = suiteCanvasChart(s); break;
            case IMAGES:     content = suiteImages(s);     break;
            case BLUR_GLASS: content = suiteBlurGlass(s);  break;
            default:         content = suiteAllStress(s);  break;
        }
        return El.box()
                .key("stage-" + s.suite.name())
                .fillMaxWidth()
                .flexGrow(1)
                .padAll(10)
                .children(content);
    }

    /* ---- Suite 1: FILL, BORDER, BOX_SHADOW, LINE, ARC, TRIANGLE ----------- */
    private static El suitePrimitives(BenchState s) {
        int count = 6 * s.density.factor;
        int phase = s.frame;
        List<El> cards = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int col = palette(i);
            int val = (phase * 3 + i * 17) % 101;
            int radius = (i % 3 == 0) ? 14 : (i % 3 == 1 ? 4 : 999);
            cards.add(El.column(6)
                    .key("prim-card-" + i)
                    .size(185, 118)
                    .padAll(10)
                    .radius(10)
                    .bgColor(BG_CARD)
                    .borderWidth(1).borderColor(BORDER_HI)
                    .shadow(16, 0, 5, 1, 0xFF000000, 140)
                    .children(
                            El.label()
                                    .key("prim-lbl-" + i)
                                    .text(s.cacheStatic ? ("Card #" + i) : ("Card #" + i + " [" + val + "]"))
                                    .textColor(TEXT_MAIN)
                                    .fontSize(12),
                            El.row(8).key("prim-row-" + i).crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                    El.arc()
                                            .key("prim-arc-" + i)
                                            .size(46, 46)
                                            .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100)
                                            .value(val),
                                    El.box()
                                            .key("prim-swatch-" + i)
                                            .size(96, 36)
                                            .radius(radius)
                                            .bgColor(col)
                                            .borderWidth(2).borderColor(0xFFFFFFFF)
                            ),
                            El.bar()
                                    .key("prim-bar-" + i)
                                    .fillMaxWidth()
                                    .height(10)
                                    .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100)
                                    .value(val)
                    ));
        }

        El primCanvas = El.canvas()
                .key("prim-overlay-canvas")
                .width(1240)
                .height(130)
                .draw((g, sz) -> drawPrimitiveOverlay(g, sz, phase, s.density.factor))
                .element()
                .radius(10)
                .bgColor(BG_CARD)
                .borderWidth(1).borderColor(BORDER_HI);

        return El.column(10)
                .key("prim-col")
                .fillMaxSize()
                .children(
                        primCanvas,
                        El.rowWrap()
                                .key("prim-grid")
                                .fillMaxWidth()
                                .flexGrow(1)
                                .gap(10, 10)
                                .children(cards.toArray(new El[0]))
                );
    }

    private static void drawPrimitiveOverlay(DrawScope g, DrawScope.Size sz, int phase, int factor) {
        int segs = 12 * factor;
        float dx = sz.w / (float) segs;
        for (int i = 0; i < segs; i++) {
            float x0 = i * dx;
            float y0 = sz.h * (0.5f + 0.35f * (float) Math.sin((phase * 0.08) + i * 0.45));
            float y1 = sz.h * (0.5f + 0.35f * (float) Math.sin((phase * 0.08) + (i + 1) * 0.45));
            int c1 = palette(i);
            Brush grad = Brush.linear(x0, Math.min(y0, y1), x0, sz.h,
                    Brush.stop((c1 & 0x00FFFFFF) | 0xA0000000, 0),
                    Brush.stop((c1 & 0x00FFFFFF) | 0x10000000, 255));
            g.fillRect(x0 + 1, Math.min(y0, y1), Math.max(2, dx - 2), sz.h - Math.min(y0, y1), grad);
            g.drawLine(x0, y0, x0 + dx, y1, new Stroke(2.0f, 0xFFEAF2FA));
        }
        // Rounded-corner MASK_RECTANGLE clip windows sliding across the waveform
        int maskCount = 2 * factor;
        float mw = 110f, mh = 44f;
        for (int m = 0; m < maskCount; m++) {
            float mx = ((phase * 4 + m * 180) % Math.max(1, (int) (sz.w - mw)));
            float my = 12f + (m % 2) * 56f;
            int col = palette(m + 2);
            g.withClip(mx, my, mw, mh, 14, () -> {
                g.fillRect(mx - 10, my - 10, mw + 20, mh + 20, Brush.solid((col & 0x00FFFFFF) | 0xCC000000));
                g.drawLine(mx, my, mx + mw, my + mh, new Stroke(2.5f, 0xFFFFFFFF));
            });
        }
    }

    /* ---- Suite 2: VECTOR paths, Beziers, gradients, patterns, blend ------- */
    private static El suiteVector(BenchState s) {
        final int frame = s.frame;
        final int gridN = 4 + s.density.factor * 2; // 6x6, 8x8, 10x10
        return El.canvas()
                .key("vec-canvas")
                .width(1240)
                .height(610)
                .draw((g, sz) -> drawVectorStress(g, sz, gridN, frame))
                .element()
                .radius(10)
                .bgColor(0xFF101822)
                .borderWidth(1).borderColor(BORDER_HI);
    }

    private static void drawVectorStress(DrawScope g, DrawScope.Size sz, int n, int frame) {
        float cw = sz.w / (float) n;
        float ch = sz.h / (float) n;
        float ang = frame * 2.5f;
        int idx = 0;
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                final int k = idx++;
                float x = c * cw, y = r * ch;
                float cx = x + cw * 0.5f, cy = y + ch * 0.5f;
                float pad = Math.min(cw, ch) * 0.12f;
                float w = cw - 2 * pad, h = ch - 2 * pad;
                float rad = Math.min(w, h) * 0.45f;
                float rot = ang + k * 11.0f;
                float sc = 0.78f + 0.22f * (float) Math.sin((ang + k * 9.0f) * Math.PI / 180.0);

                g.withTransform(t -> t.rotate(rot, cx, cy).scale(sc, sc, cx, cy), () -> {
                    int ca = palette(k);
                    int cb = palette(k + 3);
                    Brush fill;
                    if (k % 3 == 0) {
                        fill = Brush.linear(x + pad, y + pad, x + pad + w, y + pad + h,
                                Brush.stop(ca, 0), Brush.stop(cb, 255));
                    } else if (k % 3 == 1) {
                        fill = Brush.radial(cx, cy, cx + rad, cy + rad,
                                Brush.stop(0xFFFFFFFF, 0), Brush.stop(ca, 160), Brush.stop(cb, 255));
                    } else {
                        Brush.Pattern pat = Brush.Pattern.values()[k % Brush.Pattern.values().length];
                        fill = Brush.pattern(pat, 2, ca, 0xFF142030);
                    }
                    Stroke st = new Stroke(1.5f, 0xFFD0E4F8);
                    switch (k % 5) {
                        case 0:
                            g.fillRoundRect(x + pad, y + pad, w, h, 8, fill);
                            g.drawRoundRect(x + pad, y + pad, w, h, 8, st);
                            break;
                        case 1:
                            g.fillCircle(cx, cy, rad, fill);
                            break;
                        case 2:
                            g.fillArc(cx, cy, rad, (ang + k * 15) % 360, 260, true, fill);
                            break;
                        case 3:
                            g.fillOval(x + pad, y + pad, w, h, fill);
                            break;
                        default:
                            drawStar(g, cx, cy, rad, rad * 0.45f, 5, fill, st);
                            break;
                    }
                });
            }
        }
    }

    private static void drawStar(DrawScope g, float cx, float cy, float ro, float ri,
                                 int pts, Brush fill, Stroke st) {
        g.drawPath(p -> {
            float x0 = 0, y0 = 0;
            for (int i = 0; i < pts * 2; i++) {
                double a = (i * Math.PI / pts) - Math.PI * 0.5;
                float r = (i % 2 == 0) ? ro : ri;
                float px = cx + (float) (Math.cos(a) * r);
                float py = cy + (float) (Math.sin(a) * r);
                if (i == 0) { x0 = px; y0 = py; p.moveTo(px, py); } else p.lineTo(px, py);
            }
            p.lineTo(x0, y0);
        }, fill, st);
    }

    /* ---- Suite 3: Typography & GPU Label LRU Cache ------------------------ */
    private static El suiteTypography(BenchState s) {
        int rows = 10 * s.density.factor;
        int[] sizes = {12, 14, 16, 18, 20, 24};
        List<El> items = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            int sz = sizes[i % sizes.length];
            String txt = s.cacheStatic
                    ? ("Cached Label #" + i + " — The quick brown fox jumps over the lazy dog 0123456789")
                    : ("Dynamic #" + i + " f=" + s.frame + " — Live telemetry " + ((s.frame * 7 + i * 13) % 9999) + " rpm");
            items.add(El.row(8)
                    .key("typo-row-" + i)
                    .fillMaxWidth()
                    .padHorizontal(10)
                    .padVertical(4)
                    .radius(6)
                    .bgColor((i % 2 == 0) ? BG_CARD : 0xFF15202C)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.label()
                                    .key("typo-sz-" + i)
                                    .text(sz + "px")
                                    .width(42)
                                    .textColor(ACCENT_WN)
                                    .fontSize(12),
                            El.label()
                                    .key("typo-txt-" + i)
                                    .text(txt)
                                    .textColor(palette(i))
                                    .fontSize(sz)
                    ));
        }
        return El.column(4)
                .key("typo-list")
                .fillMaxSize()
                .padAll(6)
                .children(items.toArray(new El[0]));
    }

    /* ---- Suite 4: Rotated / Scaled / Alpha Tvg_Scene Sub-layers ----------- */
    private static El suiteTransforms(BenchState s) {
        int count = 12 * s.density.factor;
        float baseAng = s.frame * 3.0f;
        List<El> cards = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            float rot = baseAng + i * 15.0f;
            int opa = 170 + (i * 19) % 86;
            cards.add(El.column(4)
                    .key("xf-card-" + i)
                    .size(110, 74)
                    .padAll(8)
                    .radius(10)
                    .bgColor(palette(i))
                    .opa(opa)
                    .borderWidth(2).borderColor(0xFFFFFFFF)
                    .rotate(rot)
                    .pivot(55, 37)
                    .children(
                            El.label()
                                    .key("xf-lbl-" + i)
                                    .text("Rot " + ((int) rot % 360) + "°")
                                    .textColor(0xFFFFFFFF)
                                    .fontSize(14),
                            El.label()
                                    .key("xf-sub-" + i)
                                    .text("Tvg_Scene")
                                    .textColor(0xFFE0F0FF)
                                    .fontSize(12)
                    ));
        }
        return El.rowWrap()
                .key("xf-grid")
                .fillMaxSize()
                .padAll(18)
                .gap(18, 18)
                .children(cards.toArray(new El[0]));
    }

    /* ---- Suite 5: Multi-series Area-Fill Chart + Interactive Widgets ------ */
    private static El areaChart(String key, int height, int pts, int[] s1, int[] s2, int c1, int c2) {
        int[] axes = {LvChartAxis.AXIS_PRIMARY_Y, LvChartAxis.AXIS_PRIMARY_Y};
        int[] cols = {c1, c2};
        return El.chart()
                .key(key)
                .fillMaxWidth()
                .height(height)
                .radius(10)
                .bgColor(BG_CARD)
                .borderWidth(1).borderColor(BORDER_HI)
                .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
                .prop(PropId.POINT_COUNT, pts)
                .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, 0, 100))
                .prop(PropId.DIV_LINES, Display.divLines(5, 8))
                .prop(PropId.SERIES, Display.seriesMulti(axes, cols, new int[][]{s1, s2}))
                .prop(PropId.CHART_AREA_FILL, 0b11);
    }

    private static El suiteCanvasChart(BenchState s) {
        int pts = 30 * s.density.factor;
        int[] s1 = new int[pts];
        int[] s2 = new int[pts];
        for (int i = 0; i < pts; i++) {
            double t = (s.frame * 0.12) + i * 0.22;
            s1[i] = 55 + (int) (32.0 * Math.sin(t));
            s2[i] = 40 + (int) (24.0 * Math.cos(t * 0.75 + 1.1));
        }

        El chart = areaChart("bench-chart", 310, pts, s1, s2, 0xFF38BDF8, 0xFFFB923C);

        int gaugeVal = (s.frame * 2) % 101;
        El controls = El.row(12)
                .key("bench-widgets-row")
                .fillMaxWidth()
                .flexGrow(1)
                .padAll(10)
                .radius(10)
                .bgColor(BG_CARD)
                .borderWidth(1).borderColor(BORDER_HI)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        El.arc().key("c-arc-1").size(96, 96)
                                .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100).value(gaugeVal),
                        El.arc().key("c-arc-2").size(96, 96)
                                .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100).value(100 - gaugeVal),
                        El.column(10).key("c-bars").flexGrow(1).children(
                                El.bar().key("c-bar-1").fillMaxWidth().height(14)
                                        .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100).value(gaugeVal),
                                El.bar().key("c-bar-2").fillMaxWidth().height(14)
                                        .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100).value((gaugeVal + 35) % 101),
                                El.slider().key("c-sl-1").fillMaxWidth().height(14)
                                        .prop(PropId.MIN_VALUE, 0).prop(PropId.MAX_VALUE, 100).value(gaugeVal),
                                El.row(12).key("c-toggles").crossAlign(LvFlexAlign.ALIGN_CENTER).children(
                                        El.switchBox().key("c-sw-1").checked((s.frame / 30) % 2 == 0),
                                        El.checkbox().key("c-cb-1").text("GPU Cache").checked(s.cacheStatic).textColor(TEXT_MAIN),
                                        El.spinner().key("c-spin-1").size(36, 36)
                                )
                        )
                );

        return El.column(10)
                .key("chart-col")
                .fillMaxSize()
                .children(chart, controls);
    }

    /* ---- Suite 6: Frequent Image Draws (GIFs, Transforms, Batch Swaps) ---- */
    private static El suiteImages(BenchState s) {
        int f = s.frame;
        int factor = s.density.factor;

        // 1) Live animated GIFs + AnimImg cycling frames
        int gifCount = 3 * factor; // 3, 6, 9
        List<El> gifs = new ArrayList<>();
        for (int i = 0; i < gifCount; i++) {
            gifs.add(El.column(2)
                    .key("gif-slot-" + i)
                    .size(76, 86)
                    .padAll(4)
                    .radius(8)
                    .bgColor(0xFF141E2A)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.gif()
                                    .key("gif-w-" + i)
                                    .size(64, 64)
                                    .prop(PropId.GIF_SRC, BenchAssets.gifPath(i))
                                    .prop(PropId.GIF_PAUSE, s.animating ? 0 : 1),
                            El.label()
                                    .key("gif-l-" + i)
                                    .text("GIF #" + i)
                                    .textColor(TEXT_MUTE)
                                    .fontSize(12)
                    ));
        }
        // Add an AnimImg cycling 6 sprites at 600ms
        String[] animPaths = new String[6];
        for (int k = 0; k < animPaths.length; k++) animPaths[k] = BenchAssets.spritePath(k * 3);
        gifs.add(El.column(2)
                .key("animimg-slot")
                .size(76, 86)
                .padAll(4)
                .radius(8)
                .bgColor(0xFF141E2A)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        El.animImg()
                                .key("animimg-w")
                                .size(64, 64)
                                .prop(PropId.ANIM_FRAMES, Media2.animFrames(animPaths))
                                .prop(PropId.ANIM_DURATION, 600)
                                .prop(PropId.ANIM_REPEAT, 0xFFFF)
                                .prop(PropId.ANIM_START, 1),
                        El.label()
                                .key("animimg-l")
                                .text("AnimImg")
                                .textColor(ACCENT_WN)
                                .fontSize(12)
                ));
        // Add live Lottie vector animations (external ThorVG 1.1.4 on GL, internal ThorVG on SW)
        int lottieCount = factor; // 1, 2, 3
        byte[] lottieSz = Media2.lottieSize(BenchAssets.LOTTIE_SIZE, BenchAssets.LOTTIE_SIZE);
        for (int i = 0; i < lottieCount; i++) {
            gifs.add(El.column(2)
                    .key("lottie-slot-" + i)
                    .size(76, 86)
                    .padAll(4)
                    .radius(8)
                    .bgColor(0xFF141E2A)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.lottie()
                                    .key("lottie-w-" + i)
                                    .prop(PropId.LOTTIE_SIZE, lottieSz)
                                    .prop(PropId.LOTTIE_SRC, BenchAssets.lottiePath(i)),
                            El.label()
                                    .key("lottie-l-" + i)
                                    .text("Lottie #" + i)
                                    .textColor(ACCENT_OK)
                                    .fontSize(12)
                    ));
        }

        El gifRow = El.column(4)
                .key("img-gif-card")
                .fillMaxWidth()
                .padAll(8)
                .radius(10)
                .bgColor(BG_CARD)
                .borderWidth(1).borderColor(BORDER_HI)
                .children(
                        El.label().key("img-gif-hdr")
                                .text("Animated GIFs (" + gifCount + ") + AnimImg + Lottie (" + lottieCount + ")")
                                .textColor(TEXT_MAIN).fontSize(12),
                        El.rowWrap().key("img-gif-wrap").fillMaxWidth().gap(8, 8)
                                .children(gifs.toArray(new El[0]))
                );

        // 2) Transformed Images (per-frame rotation + zoom + pivot + opacity)
        int xfCount = 8 * factor; // 8, 16, 24
        byte[] pivotCenter = Media.pivot(BenchAssets.SPRITE_SIZE / 2, BenchAssets.SPRITE_SIZE / 2);
        List<El> xfImgs = new ArrayList<>();
        for (int i = 0; i < xfCount; i++) {
            int angle = ((f * 45) + i * 225) % 3600; // 0.1 deg units
            int zoom = 192 + (int) (76.0 * Math.sin((f * 0.14) + i * 0.55)); // 0.75x .. 1.05x
            int opa = 175 + ((i * 23) % 81);
            xfImgs.add(El.box()
                    .key("ixf-box-" + i)
                    .size(72, 72)
                    .bgColor(0xFF141E2A)
                    .radius(8)
                    .children(
                            El.image()
                                    .key("ixf-img-" + i)
                                    .align(LvAlign.CENTER)
                                    .prop(PropId.IMG_SRC, BenchAssets.spritePath(i))
                                    .prop(PropId.IMG_PIVOT, pivotCenter)
                                    .prop(PropId.IMG_ANGLE, angle)
                                    .prop(PropId.IMG_ZOOM, zoom)
                                    .opa(opa)
                    ));
        }

        El xfCard = El.column(4)
                .key("img-xf-card")
                .flexGrow(1)
                .fillMaxHeight()
                .padAll(8)
                .radius(10)
                .bgColor(BG_CARD)
                .borderWidth(1).borderColor(BORDER_HI)
                .children(
                        El.label().key("img-xf-hdr")
                                .text("Image Transforms (" + xfCount + " rot+zoom+opa)")
                                .textColor(TEXT_MAIN).fontSize(12),
                        El.rowWrap().key("img-xf-wrap").fillMaxWidth().flexGrow(1).gap(8, 8)
                                .children(xfImgs.toArray(new El[0]))
                );

        // 3) Batch Image Swapping (rapidly changing IMG_SRC across 24 sprites)
        int swapCount = 12 * factor; // 12, 24, 36
        int shift = s.cacheStatic ? (f / 2) : f;
        List<El> swapImgs = new ArrayList<>();
        for (int i = 0; i < swapCount; i++) {
            int sprIdx = (i + shift) % BenchAssets.SPRITE_COUNT;
            swapImgs.add(El.image()
                    .key("iswap-img-" + i)
                    .size(64, 64)
                    .prop(PropId.IMG_SRC, BenchAssets.spritePath(sprIdx)));
        }

        El swapCard = El.column(4)
                .key("img-swap-card")
                .flexGrow(1)
                .fillMaxHeight()
                .padAll(8)
                .radius(10)
                .bgColor(BG_CARD)
                .borderWidth(1).borderColor(BORDER_HI)
                .children(
                        El.label().key("img-swap-hdr")
                                .text("Batch IMG_SRC Swaps (" + swapCount + " tiles, "
                                        + (s.cacheStatic ? "2F CADENCE" : "EVERY FRAME") + ")")
                                .textColor(TEXT_MAIN).fontSize(12),
                        El.rowWrap().key("img-swap-wrap").fillMaxWidth().flexGrow(1).gap(6, 6)
                                .children(swapImgs.toArray(new El[0]))
                );

        return El.column(8)
                .key("img-suite-col")
                .fillMaxSize()
                .children(
                        gifRow,
                        El.row(8)
                                .key("img-bottom-row")
                                .fillMaxWidth()
                                .flexGrow(1)
                                .children(xfCard, swapCard)
                );
    }

    /* ---- Suite 7: Frosted-Glass GPU BLUR + Rounded MASK_RECTANGLE --------- */
    private static El suiteBlurGlass(BenchState s) {
        final int frame = s.frame;
        final int factor = s.density.factor;
        return El.canvas()
                .key("blur-glass-canvas")
                .width(1240)
                .height(610)
                .draw((g, sz) -> drawBlurGlass(g, sz, frame, factor))
                .element()
                .radius(10)
                .bgColor(0xFF0C121A)
                .borderWidth(1).borderColor(BORDER_HI);
    }

    private static void drawBlurGlass(DrawScope g, DrawScope.Size sz, int frame, int factor) {
        // 1) Vibrant animated geometric backdrop (circles + diagonal stripes)
        int orbs = 10 + 4 * factor;
        for (int i = 0; i < orbs; i++) {
            float cx = sz.w * (0.1f + 0.8f * (float) (0.5 + 0.5 * Math.sin(frame * 0.03 + i * 1.1)));
            float cy = sz.h * (0.12f + 0.76f * (float) (0.5 + 0.5 * Math.cos(frame * 0.025 + i * 0.85)));
            float r = 46f + (i % 4) * 18f;
            int col = palette(i);
            Brush rad = Brush.radial(cx, cy, cx + r, cy + r,
                    Brush.stop(col, 0),
                    Brush.stop((col & 0x00FFFFFF) | 0x30000000, 255));
            g.fillCircle(cx, cy, r, rad);
        }

        // 2) Frosted-glass panels: GPU 2-pass separable BLUR + translucent tint + rounded clip badge
        int panels = 2 * factor; // 2, 4, 6
        int cols = Math.min(3, panels);
        int rows = (panels + cols - 1) / cols;
        float pad = 24f;
        float pw = (sz.w - pad * (cols + 1)) / cols;
        float ph = (sz.h - pad * (rows + 1)) / rows;
        for (int i = 0; i < panels; i++) {
            int r = i / cols, c = i % cols;
            float dx = 14f * (float) Math.sin(frame * 0.05 + i * 1.3);
            float dy = 10f * (float) Math.cos(frame * 0.04 + i * 0.9);
            float px = pad + c * (pw + pad) + dx;
            float py = pad + r * (ph + pad) + dy;
            g.blur(px, py, pw, ph, 14, 16);
            g.fillRoundRect(px, py, pw, ph, 16, Brush.solid(0x38FFFFFF));
            g.drawRoundRect(px, py, pw, ph, 16, new Stroke(1.5f, 0x80FFFFFF));
            final int badgeCol = palette(i);
            g.withClip(px + 16, py + 16, 120, 36, 18, () -> {
                g.fillRect(px + 10, py + 10, 140, 50, Brush.solid(badgeCol));
                g.drawLine(px + 16, py + 34, px + 136, py + 34, new Stroke(2.0f, 0xFFFFFFFF));
            });
        }
    }

    /* ---- Suite 6: Full All-In-One Stress Mix ------------------------------ */
    private static El suiteAllStress(BenchState s) {
        final int frame = s.frame;
        final int vecN = 3 + s.density.factor;
        int pts = 24 * s.density.factor;
        int[] s1 = new int[pts];
        int[] s2 = new int[pts];
        for (int i = 0; i < pts; i++) {
            double t = (frame * 0.14) + i * 0.28;
            s1[i] = 52 + (int) (34.0 * Math.sin(t));
            s2[i] = 38 + (int) (26.0 * Math.cos(t * 0.8 + 0.9));
        }

        El leftPane = El.column(8)
                .key("stress-left")
                .flexGrow(1)
                .fillMaxHeight()
                .children(
                        El.canvas()
                                .key("stress-vec")
                                .width(810)
                                .height(390)
                                .draw((g, sz) -> drawVectorStress(g, sz, vecN, frame))
                                .element()
                                .radius(10)
                                .bgColor(0xFF101822)
                                .borderWidth(1).borderColor(BORDER_HI),
                        areaChart("stress-chart", 210, pts, s1, s2, 0xFF38BDF8, 0xFF34D399)
                );

        int rotCount = 4 * s.density.factor;
        List<El> rotCards = new ArrayList<>();
        for (int i = 0; i < rotCount; i++) {
            float rot = frame * 2.5f + i * 24.0f;
            rotCards.add(El.box()
                    .key("stress-rot-" + i)
                    .size(72, 46)
                    .radius(8)
                    .bgColor(palette(i))
                    .borderWidth(1).borderColor(0xFFFFFFFF)
                    .shadow(12, 0, 3, 0, 0xFF000000, 120)
                    .rotate(rot)
                    .pivot(36, 23)
                    .children(
                            El.label()
                                    .key("stress-rlbl-" + i)
                                    .text("L" + i)
                                    .textColor(0xFFFFFFFF)
                                    .fontSize(12)
                                    .align(LvAlign.CENTER)
                    ));
        }

        int lblRows = 6 * s.density.factor;
        List<El> lbls = new ArrayList<>();
        for (int i = 0; i < lblRows; i++) {
            String t = s.cacheStatic
                    ? ("Metric #" + i + " — GPU cached label sample")
                    : ("Metric #" + i + " — val=" + ((frame * 11 + i * 19) % 1000));
            lbls.add(El.label()
                    .key("stress-lbl-" + i)
                    .text(t)
                    .textColor((i % 2 == 0) ? TEXT_MAIN : TEXT_MUTE)
                    .fontSize(12));
        }

        El rightPane = El.column(8)
                .key("stress-right")
                .width(420)
                .fillMaxHeight()
                .children(
                        El.rowWrap()
                                .key("stress-rots")
                                .fillMaxWidth()
                                .height(220)
                                .padAll(12)
                                .gap(12, 12)
                                .radius(10)
                                .bgColor(BG_CARD)
                                .borderWidth(1).borderColor(BORDER_HI)
                                .children(rotCards.toArray(new El[0])),
                        El.column(4)
                                .key("stress-labels")
                                .fillMaxWidth()
                                .flexGrow(1)
                                .padAll(10)
                                .radius(10)
                                .bgColor(BG_CARD)
                                .borderWidth(1).borderColor(BORDER_HI)
                                .children(lbls.toArray(new El[0]))
                );

        return El.row(10)
                .key("stress-row")
                .fillMaxSize()
                .children(leftPane, rightPane);
    }

    private static int palette(int idx) {
        int[] cols = {
                0xFF2196F3, 0xFF26A69A, 0xFFFF9800, 0xFFAB47BC,
                0xFFEF5350, 0xFF42A5F5, 0xFF66BB6A, 0xFFEC407A
        };
        return cols[Math.floorMod(idx, cols.length)];
    }
}
