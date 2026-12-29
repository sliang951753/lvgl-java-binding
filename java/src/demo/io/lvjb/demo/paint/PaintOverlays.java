package io.lvjb.demo.paint;

import io.lvjb.demo.paint.PaintModel.BlendMode;
import io.lvjb.demo.paint.PaintModel.GalleryPreset;
import io.lvjb.demo.paint.PaintModel.StrokeStyle;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.demo.paint.PaintStore.UiState;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.AnimTimeline;
import io.lvjb.ui.DialogHost;
import io.lvjb.ui.El;
import io.lvjb.ui.KeyCode;
import io.lvjb.ui.Theme;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import static io.lvjb.demo.paint.PaintTheme.*;

/**
 * Fluent Design 2 V2 floating overlays, #6 Shapes &amp; Curves drawer (13 primitives),
 * Inspector-anchored Color Picker Flyout, Blend Mode &amp; Line Style dropdowns,
 * Zoom Preset menu, Resize Canvas Flyout, Gallery Modal, and Clear ContentDialog.
 */
public final class PaintOverlays {

    private static final AnimTimeline FLYOUT_FADE = AnimTimeline.fadeSlideY(-8, 120);

    // Shared V2 3-column layout constants
    public static final int TOP_H = 48;
    public static final int RAIL_W = 64;
    public static final int INSPECTOR_W = 260;
    public static final int ZOOM_PCT_BTN_W = 68;

    private static final Tool[] CURVE_TOOLS = {
            Tool.LINE, Tool.POLYLINE, Tool.BEZIER, Tool.ARC
    };
    private static final Tool[] BASIC_SHAPE_TOOLS = {
            Tool.RECT, Tool.ROUND_RECT, Tool.CIRCLE, Tool.ELLIPSE, Tool.SECTOR
    };
    private static final Tool[] POLYGON_TOOLS = {
            Tool.TRIANGLE, Tool.POLYGON, Tool.REGULAR_POLY, Tool.STAR
    };

    private static final int[][] CANVAS_PRESETS = {
            { 1060, 548 }, { 960, 540 }, { 800, 600 }, { 1280, 720 }, { 640, 480 }
    };

    private static final int[] BG_PRESETS = {
            0xFFFFFFFF, 0xFFF8FAFC, 0xFFFEFCE8, 0xFF1E293B, 0xFF0F172A
    };

    private PaintOverlays() {}

    /** Live runtime {@link Node} refs for every popup/flyout trigger button
     *  so {@link El#alignTo} positions each popup directly against its anchor. */
    public static final class Anchors {
        public Node curvesBtn;
        public Node shapesBtn;
        public Node infoPill;
        public Node zoomPctBtn;
        public Node blendBtn;
        public Node lineStyleBtn;
        public Node fillSwatchBtn;
        public Node strokeSwatchBtn;
    }

    public static El render(UiState s, PaintStore store, Theme t, Anchors anchors) {
        switch (s.popover) {
            case CURVES_DRAWER:
                return lightDismissLayer(store, curvesDrawerFlyout(s, store, t, anchors));
            case SHAPES_DRAWER:
                return lightDismissLayer(store, shapesDrawerFlyout(s, store, t, anchors));
            case COLOR_PICKER:
                return lightDismissLayer(store, colorPickerFlyout(s, store, t, anchors));
            case TEXT_EDITOR:
                return textEditorModal(s, store, t);
            case BLEND_MENU:
                return lightDismissLayer(store, blendMenuFlyout(s, store, t, anchors));
            case LINE_STYLE_MENU:
                return lightDismissLayer(store, lineStyleMenuFlyout(s, store, t, anchors));
            case ZOOM_MENU:
                return lightDismissLayer(store, zoomMenuFlyout(s, store, t, anchors));
            case RESIZE_FLYOUT:
                return lightDismissLayer(store, resizeCanvasFlyout(s, store, t, anchors));
            case GALLERY_MODAL:
                return galleryModal(s, store, t);
            case CONFIRM_CLEAR:
                return confirmClearDialog(store, t);
            case NONE:
            default:
                return null;
        }
    }

    private static El lightDismissLayer(PaintStore store, El flyoutCard) {
        return El.stack().key("paint-flyout-scrim")
                .fillMaxSize().floating(true).align(LvAlign.TOP_LEFT)
                .padAll(0).radius(0).borderWidth(0)
                .bgColor(0x01000000)
                .clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(store::dismissPopover)
                .onCancel(store::dismissPopover)
                .onKey(k -> { if (k == KeyCode.ESC) store.dismissPopover(); })
                .children(flyoutCard);
    }

    // --- Issue #6: Separated Curves Popup & Shapes Popup ---------------------

    private static El curvesDrawerFlyout(UiState s, PaintStore store, Theme t, Anchors anchors) {
        return El.column(10).key("paint-curves-drawer")
                .width(252).wrapContentHeight()
                .alignTo(anchors.curvesBtn, LvAlign.OUT_RIGHT_TOP, 8, -4, true)
                .padAll(14).radius(8)
                .bgColor(cardBg(t))
                .borderWidth(1).borderColor(borderCol(t))
                .shadow(28, 0, 8, 0, 0xFF000000, isDark(t) ? 145 : 52)
                .clickable(true).scrollable(false).scrollbarMode(0)
                .enterAnimation(FLYOUT_FADE)
                .children(
                        El.row(8).fillMaxWidth().wrapContentHeight()
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        boldText("Lines & Curves", 14, t.text),
                                        iconBtn(IC_CLOSE, false, false, 24, 24, t, store::dismissPopover)),
                        drawerCategory("Curves (stroke auto-enabled)", CURVE_TOOLS, s, store, t));
    }

    private static El shapesDrawerFlyout(UiState s, PaintStore store, Theme t, Anchors anchors) {
        return El.column(10).key("paint-shapes-drawer")
                .width(308).wrapContentHeight()
                .alignTo(anchors.shapesBtn, LvAlign.OUT_RIGHT_TOP, 8, -4, true)
                .padAll(14).radius(8)
                .bgColor(cardBg(t))
                .borderWidth(1).borderColor(borderCol(t))
                .shadow(28, 0, 8, 0, 0xFF000000, isDark(t) ? 145 : 52)
                .clickable(true).scrollable(false).scrollbarMode(0)
                .enterAnimation(FLYOUT_FADE)
                .children(
                        El.row(8).fillMaxWidth().wrapContentHeight()
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        boldText("Shapes & Polygons", 14, t.text),
                                        iconBtn(IC_CLOSE, false, false, 24, 24, t, store::dismissPopover)),
                        drawerCategory("Basic Shapes", BASIC_SHAPE_TOOLS, s, store, t),
                        drawerCategory("Polygons", POLYGON_TOOLS, s, store, t));
    }

    // --- Issue #2: Interactive Text Editor Modal (native two-way TextField + OS/IME) ---

    private static El textEditorModal(UiState s, PaintStore store, Theme t) {
        return DialogHost.show(true, DialogHost.DEFAULT_SCRIM_ARGB, 0,
                store::dismissPopover, store::dismissPopover,
                () -> {
                    El textField = El.textArea()
                            .fillMaxWidth().height(42)
                            .oneLine(true)
                            .placeholder("Type ASCII or CJK text...")
                            .text(s.textContent == null ? "" : s.textContent)
                            .padAll(0).padHorizontal(10).radius(6)
                            .bgColor(subtleBg(t)).textColor(t.text)
                            .borderWidth(2).borderColor(t.accent)
                            .fontSize(16)
                            .focusable().focusDefault().autoFocus(1)
                            .onTextChanged(store::setTextContent)
                            .onReady(store::dismissPopover);

                    El actionRow = El.row(6).fillMaxWidth().wrapContentHeight()
                            .padAll(0).borderWidth(0).bgColor(0x00000000)
                            .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                            .children(
                                    topPill(null, "CJK Sample", false, false, 32, t,
                                            () -> store.setTextContent("\u77E2\u91CF\u7ED8\u56FE V2")),
                                    topPill(null, "Clear", false, false, 32, t, () -> store.setTextContent("")),
                                    topPill(IC_CHECK, "Done", true, false, 32, t, store::dismissPopover));

                    return DialogHost.card(400,
                            El.row(8).fillMaxWidth().wrapContentHeight()
                                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                                    .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                    .children(
                                            El.row(8).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                    .children(icon(IC_TEXT, 15, t.accent), boldText("Edit Vector Text", 15, t.text)),
                                            iconBtn(IC_CLOSE, false, false, 28, 28, t, store::dismissPopover)),
                            textField,
                            text("Supports OS keyboard & IME input (Press Enter or Done)", 11, mutedText(t)),
                            actionRow);
                });
    }

    private static El drawerCategory(String title, Tool[] tools, UiState s, PaintStore store, Theme t) {
        El[] tiles = new El[tools.length];
        for (int i = 0; i < tools.length; i++) {
            Tool tool = tools[i];
            boolean sel = s.activeTool == tool;
            tiles[i] = El.column(4)
                    .width(50).height(54).padAll(0).radius(6)
                    .bgColor(sel ? activeTint(t) : subtleBg(t))
                    .borderWidth(1).borderColor(sel ? t.accent : borderCol(t))
                    .mainAlign(LvFlexAlign.ALIGN_CENTER)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER)
                    .trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.selectTool(tool))
                    .children(
                            primitiveIcon(tool, sel ? t.accent : t.text, 20),
                            text(shortLabel(tool), 9, sel ? t.accent : mutedText(t)));
        }
        return El.column(6).fillMaxWidth().wrapContentHeight()
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .children(
                        boldText(title, 11, mutedText(t)),
                        El.row(5).fillMaxWidth().wrapContentHeight()
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .scrollable(false).scrollbarMode(0)
                                .children(tiles));
    }

    private static String shortLabel(Tool tool) {
        if (tool == Tool.REGULAR_POLY) return "Reg Poly";
        if (tool == Tool.TRIANGLE) return "Tri";
        return tool.label;
    }

    // --- Color Picker Flyout (anchored left of Right Inspector) --------------

    private static El colorPickerFlyout(UiState s, PaintStore store, Theme t, Anchors anchors) {
        final int cardW = 248;
        final int cardH = 316;
        final int pad = 14;
        final int svW = cardW - pad * 2;
        final int svH = 140;
        final int barH = 14;

        Node swatchAnchor = s.editingStrokeColor ? anchors.strokeSwatchBtn : anchors.fillSwatchBtn;
        int alignEdge = s.editingStrokeColor ? LvAlign.OUT_LEFT_BOTTOM : LvAlign.OUT_LEFT_MID;
        int ofsY = 0;

        int pureHueArgb = hsvToArgb(s.pickerHue, 1f, 1f, 255);
        int activeArgb = s.activePickerColor();
        int r = (activeArgb >>> 16) & 0xFF;
        int g = (activeArgb >>> 8) & 0xFF;
        int b = activeArgb & 0xFF;

        El svField = El.canvas()
                .width(svW).height(svH)
                .prop(PropId.CLICKABLE, 1).prop(PropId.SCROLLABLE, 0)
                .pointerLocal(true)
                .onValue(EventMask.PRESSING, (lx, ly) -> {
                    float sat = clamp01(lx / (float) svW);
                    float val = clamp01(1f - ly / (float) svH);
                    store.setPickerHsva(s.pickerHue, sat, val, s.pickerAlpha);
                })
                .draw((ds, sz) -> {
                    ds.fillRoundRect(0, 0, sz.w, sz.h, 6, Brush.solid(pureHueArgb));
                    ds.fillRoundRect(0, 0, sz.w, sz.h, 6, Brush.linear(0, 0, sz.w, 0,
                            Brush.stop(0xFFFFFFFF, 0), Brush.stop(0x00FFFFFF, 255)));
                    ds.fillRoundRect(0, 0, sz.w, sz.h, 6, Brush.linear(0, 0, 0, sz.h,
                            Brush.stop(0x00000000, 0), Brush.stop(0xFF000000, 255)));
                    float tx = Math.max(6, Math.min(sz.w - 6, s.pickerSat * sz.w));
                    float ty = Math.max(6, Math.min(sz.h - 6, (1f - s.pickerVal) * sz.h));
                    ds.drawCircle(tx, ty, 6.5f, new Stroke(2.2f, 0xFFFFFFFF));
                    ds.drawCircle(tx, ty, 8.0f, new Stroke(1.0f, 0x66000000));
                }).element();

        El hueBar = El.canvas()
                .width(svW).height(barH)
                .prop(PropId.CLICKABLE, 1).prop(PropId.SCROLLABLE, 0)
                .pointerLocal(true)
                .onValue(EventMask.PRESSING, (lx, ly) -> {
                    float hue = clamp01(lx / (float) svW) * 359.5f;
                    store.setPickerHsva(hue, s.pickerSat, s.pickerVal, s.pickerAlpha);
                })
                .draw((ds, sz) -> {
                    float half = sz.w * 0.5f;
                    ds.withClip(0, 1, sz.w, sz.h - 2, 6, () -> {
                        ds.fillRect(0, 1, half + 1f, sz.h - 2, Brush.linear(0, 0, half, 0,
                                Brush.stop(0xFFFF0000, 0), Brush.stop(0xFFFFFF00, 85),
                                Brush.stop(0xFF00FF00, 170), Brush.stop(0xFF00FFFF, 255)));
                        ds.fillRect(half, 1, sz.w - half, sz.h - 2, Brush.linear(half, 0, sz.w, 0,
                                Brush.stop(0xFF00FFFF, 0), Brush.stop(0xFF0000FF, 85),
                                Brush.stop(0xFFFF00FF, 170), Brush.stop(0xFFFF0000, 255)));
                    });
                    float hx = Math.max(6, Math.min(sz.w - 6, (s.pickerHue / 360f) * sz.w));
                    ds.fillCircle(hx, sz.h * 0.5f, 6f, Brush.solid(pureHueArgb));
                    ds.drawCircle(hx, sz.h * 0.5f, 6f, new Stroke(2f, 0xFFFFFFFF));
                    ds.drawCircle(hx, sz.h * 0.5f, 7.2f, new Stroke(1f, 0x55000000));
                }).element();

        int opaqueRgb = (activeArgb & 0x00FFFFFF) | 0xFF000000;
        int transpRgb = (activeArgb & 0x00FFFFFF);
        El alphaBar = El.canvas()
                .width(svW).height(barH)
                .prop(PropId.CLICKABLE, 1).prop(PropId.SCROLLABLE, 0)
                .pointerLocal(true)
                .onValue(EventMask.PRESSING, (lx, ly) -> {
                    int alpha = Math.round(clamp01(lx / (float) svW) * 255f);
                    store.setPickerHsva(s.pickerHue, s.pickerSat, s.pickerVal, alpha);
                })
                .draw((ds, sz) -> {
                    drawCheckerboard(ds, sz.w, sz.h, 5f);
                    ds.fillRoundRect(0, 1, sz.w, sz.h - 2, 6, Brush.linear(0, 0, sz.w, 0,
                            Brush.stop(transpRgb, 0), Brush.stop(opaqueRgb, 255)));
                    float ax = Math.max(6, Math.min(sz.w - 6, (s.pickerAlpha / 255f) * sz.w));
                    ds.fillCircle(ax, sz.h * 0.5f, 6f, Brush.solid(opaqueRgb));
                    ds.drawCircle(ax, sz.h * 0.5f, 6f, new Stroke(2f, 0xFFFFFFFF));
                    ds.drawCircle(ax, sz.h * 0.5f, 7.2f, new Stroke(1f, 0x55000000));
                }).element();

        El previewSwatch = El.canvas().width(34).height(34).prop(PropId.CLICKABLE, 0)
                .draw((ds, sz) -> {
                    drawCheckerboard(ds, sz.w, sz.h, 6f);
                    ds.fillRoundRect(0, 0, sz.w, sz.h, 6, Brush.solid(activeArgb));
                    ds.drawRoundRect(0.5f, 0.5f, sz.w - 1, sz.h - 1, 6, new Stroke(1f, borderCol(t)));
                }).element();

        El hexBox = El.row(6).flexGrow(1).height(34)
                .padAll(0).padHorizontal(10).radius(4)
                .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        text(s.editingStrokeColor ? "STROKE" : "FILL", 10, mutedText(t)),
                        boldText(formatHex(activeArgb), 12, t.text),
                        El.spacer().height(1).bgColor(0x00000000).borderWidth(0).padAll(0).clickable(false),
                        text(Math.round(s.pickerAlpha * 100f / 255f) + "%", 11, mutedText(t)));

        El rgbRow = El.row(6).fillMaxWidth().wrapContentHeight()
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .children(
                        rgbCell("R", r, 0, store, t),
                        rgbCell("G", g, 1, store, t),
                        rgbCell("B", b, 2, store, t));

        return El.column(10).key("paint-color-picker")
                .size(cardW, cardH)
                .alignTo(swatchAnchor, alignEdge, -22, ofsY, true)
                .padAll(pad).radius(8)
                .bgColor(cardBg(t))
                .borderWidth(1).borderColor(borderCol(t))
                .shadow(28, 0, 8, 0, 0xFF000000, isDark(t) ? 140 : 52)
                .clickable(true).scrollable(false).scrollbarMode(0)
                .enterAnimation(FLYOUT_FADE)
                .children(svField, hueBar, alphaBar,
                        El.row(8).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).children(previewSwatch, hexBox),
                        rgbRow);
    }

    private static El rgbCell(String label, int val, int channel, PaintStore store, Theme t) {
        return El.row(2).flexGrow(1).height(30)
                .padAll(0).padHorizontal(6).radius(4)
                .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(() -> store.adjustRgbChannel(channel, val >= 240 ? -val : 16))
                .children(text(label + ":", 11, mutedText(t)), boldText(String.valueOf(val), 11, t.text));
    }

    private static void drawCheckerboard(io.lvjb.ui.draw.DrawScope ds, float w, float h, float cell) {
        ds.fillRoundRect(0, 0, w, h, 4, Brush.solid(0xFFE5E7EB));
        int cols = (int) Math.ceil(w / cell), rows = (int) Math.ceil(h / cell);
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (((r + c) & 1) == 0) {
                    float x = c * cell, y = r * cell;
                    float cw = Math.min(cell, w - x), ch = Math.min(cell, h - y);
                    if (cw > 0 && ch > 0) ds.fillRect(x, y, cw, ch, Brush.solid(0xFFFFFFFF));
                }
            }
        }
    }

    // --- #11 Blend Mode & #13 Line Style Dropdowns ---------------------------

    private static El blendMenuFlyout(UiState s, PaintStore store, Theme t, Anchors anchors) {
        BlendMode[] modes = BlendMode.values();
        El[] opts = new El[modes.length];
        for (int i = 0; i < modes.length; i++) {
            BlendMode m = modes[i];
            opts[i] = menuOption(m.label, s.blendMode == m, t, () -> store.selectBlendMode(m));
        }
        return flyoutMenuCard("paint-blend-menu", anchors.blendBtn, LvAlign.OUT_BOTTOM_RIGHT, 0, 4, 146, t, opts);
    }

    private static El lineStyleMenuFlyout(UiState s, PaintStore store, Theme t, Anchors anchors) {
        return flyoutMenuCard("paint-linestyle-menu", anchors.lineStyleBtn, LvAlign.OUT_TOP_RIGHT, 0, -4, 146, t,
                menuOption("Solid", s.strokeStyle == StrokeStyle.SOLID, t, () -> store.selectStrokeStyle(StrokeStyle.SOLID)),
                menuOption("Dashed", s.strokeStyle == StrokeStyle.DASHED, t, () -> store.selectStrokeStyle(StrokeStyle.DASHED)),
                menuOption("Dotted", s.strokeStyle == StrokeStyle.DOTTED, t, () -> store.selectStrokeStyle(StrokeStyle.DOTTED)));
    }

    // --- #8 Zoom Preset Menu -------------------------------------------------

    private static El zoomMenuFlyout(UiState s, PaintStore store, Theme t, Anchors anchors) {
        int count = PaintStore.ZOOM_STEPS.length;
        El[] items = new El[count];
        for (int i = 0; i < count; i++) {
            int pct = PaintStore.ZOOM_STEPS[i];
            items[i] = menuOption(pct + "%", s.zoomPct == pct, t, () -> store.setZoomPct(pct));
        }
        return flyoutMenuCard("paint-zoom-menu", anchors.zoomPctBtn, LvAlign.OUT_TOP_MID, 0, -8, 104, t, items);
    }

    private static El flyoutMenuCard(String key, Node anchor, int alignEdge, int ofsX, int ofsY, int w, Theme t, El... items) {
        return El.column(2).key(key)
                .width(w).wrapContentHeight()
                .alignTo(anchor, alignEdge, ofsX, ofsY, true)
                .padAll(6).radius(8)
                .bgColor(cardBg(t))
                .borderWidth(1).borderColor(borderCol(t))
                .shadow(22, 0, 6, 0, 0xFF000000, isDark(t) ? 130 : 45)
                .clickable(true).scrollable(false).scrollbarMode(0)
                .enterAnimation(FLYOUT_FADE)
                .children(items);
    }

    private static El menuOption(String label, boolean selected, Theme t, El.Handler onClick) {
        return El.row(8).fillMaxWidth().height(30)
                .padAll(0).padHorizontal(10).radius(4)
                .bgColor(selected ? activeTint(t) : 0x00000000).borderWidth(0)
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        text(label, 12, selected ? t.accent : t.text),
                        selected ? icon(IC_CHECK, 11, t.accent) : null);
    }

    // --- #2 Resize Canvas Flyout ---------------------------------------------

    private static El resizeCanvasFlyout(UiState s, PaintStore store, Theme t, Anchors anchors) {
        int cardW = 280;

        El[] presetChips = new El[CANVAS_PRESETS.length];
        for (int i = 0; i < CANVAS_PRESETS.length; i++) {
            int pw = CANVAS_PRESETS[i][0], ph = CANVAS_PRESETS[i][1];
            boolean sel = s.canvasW == pw && s.canvasH == ph;
            presetChips[i] = topPill(null, pw + " x " + ph, sel, false, 28, t,
                    () -> store.resizeCanvas(pw, ph));
        }

        El[] bgSwatches = new El[BG_PRESETS.length];
        int curBg = store.doc().peek().canvasBg;
        for (int i = 0; i < BG_PRESETS.length; i++) {
            int col = BG_PRESETS[i];
            boolean sel = curBg == col;
            bgSwatches[i] = El.box().size(28).radius(14).padAll(0)
                    .bgColor(col)
                    .borderWidth(sel ? 2 : 1)
                    .borderColor(sel ? t.accent : borderCol(t))
                    .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.setCanvasBackground(col));
        }

        return El.column(10).key("paint-resize-flyout")
                .width(cardW).wrapContentHeight()
                .alignTo(anchors.infoPill, LvAlign.OUT_BOTTOM_RIGHT, 0, 8, true)
                .padAll(14).radius(8)
                .bgColor(cardBg(t))
                .borderWidth(1).borderColor(borderCol(t))
                .shadow(24, 0, 8, 0, 0xFF000000, isDark(t) ? 135 : 48)
                .clickable(true).scrollable(false).scrollbarMode(0)
                .enterAnimation(FLYOUT_FADE)
                .children(
                        boldText("Canvas Size & Paper", 13, t.text),
                        stepperRow("Width", s.canvasW + " px", t,
                                () -> store.resizeCanvas(s.canvasW - 40, s.canvasH),
                                () -> store.resizeCanvas(s.canvasW + 40, s.canvasH)),
                        stepperRow("Height", s.canvasH + " px", t,
                                () -> store.resizeCanvas(s.canvasW, s.canvasH - 40),
                                () -> store.resizeCanvas(s.canvasW, s.canvasH + 40)),
                        text("Presets", 11, mutedText(t)),
                        El.rowWrap().fillMaxWidth().wrapContentHeight().gap(6, 6)
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(presetChips),
                        text("Background", 11, mutedText(t)),
                        El.row(8).fillMaxWidth().wrapContentHeight()
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(bgSwatches));
    }

    private static El stepperRow(String label, String value, Theme t, El.Handler onMinus, El.Handler onPlus) {
        return El.row(8).fillMaxWidth().height(30)
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        text(label, 12, mutedText(t)),
                        El.row(6).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        iconBtn(IC_MINUS, false, false, 28, 26, t, onMinus),
                                        El.box().width(64).height(26).padAll(0).radius(4)
                                                .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                                .children(boldText(value, 11, t.text).align(LvAlign.CENTER)),
                                        iconBtn(IC_PLUS, false, false, 28, 26, t, onPlus)));
    }

    // --- #1 Gallery Modal ----------------------------------------------------

    private static El galleryModal(UiState s, PaintStore store, Theme t) {
        GalleryPreset[] presets = GalleryPreset.values();
        El[] cards = new El[presets.length];
        for (int i = 0; i < presets.length; i++) {
            GalleryPreset p = presets[i];
            cards[i] = El.row(12).fillMaxWidth().height(54)
                    .padAll(10).radius(6)
                    .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.loadGalleryPreset(p, s.canvasW, s.canvasH))
                    .children(
                            El.canvas().width(42).height(32).prop(PropId.CLICKABLE, 0)
                                    .draw((ds, sz) -> ds.fillRoundRect(0, 0, sz.w, sz.h, 5,
                                            Brush.linear(0, 0, sz.w, sz.h,
                                                    Brush.stop(p.accentA, 0), Brush.stop(p.accentB, 255))))
                                    .element(),
                            El.column(2).flexGrow(1).wrapContentHeight()
                                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                                    .clickable(false)
                                    .children(
                                            boldText(p.title, 13, t.text),
                                            text(p.subtitle, 11, mutedText(t))),
                            text("Load", 12, t.accent));
        }

        return DialogHost.show(true, DialogHost.DEFAULT_SCRIM_ARGB, 0,
                store::dismissPopover, null,
                () -> DialogHost.card(450,
                        El.row(10).fillMaxWidth().wrapContentHeight()
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        El.row(8).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                .children(icon(IC_GALLERY, 16, t.accent), boldText("Vector Gallery", 16, t.text)),
                                        iconBtn(IC_CLOSE, false, false, 30, 30, t, store::dismissPopover)),
                        text("Load a built-in V2 vector showcase onto the canvas or start fresh. Undo is preserved.",
                                12, mutedText(t)).fillMaxWidth(),
                        El.column(7).fillMaxWidth().wrapContentHeight()
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(cards),
                        El.row(8).fillMaxWidth().wrapContentHeight()
                                .mainAlign(LvFlexAlign.ALIGN_END)
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(
                                        topPill(IC_FILE, "Export SVG", false, false, 34, t, store::exportSvg),
                                        topPill(IC_FILE, "New Blank", false, false, 34, t, store::newBlankCanvas),
                                        topPill(null, "Close", false, false, 34, t, store::dismissPopover))));
    }

    // --- #1 Clear Confirmation Dialog ----------------------------------------

    private static El confirmClearDialog(PaintStore store, Theme t) {
        return DialogHost.show(true, DialogHost.DEFAULT_SCRIM_ARGB, 0,
                store::dismissClear, store::confirmClear,
                () -> DialogHost.card(380,
                        El.row(10).fillMaxWidth().wrapContentHeight()
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        El.box().size(32).radius(16).padAll(0).borderWidth(0)
                                                .bgColor(dangerCol(t)).clickable(false)
                                                .children(icon(IC_TRASH, 14, 0xFFFFFFFF).align(LvAlign.CENTER)),
                                        boldText("Clear Canvas?", 16, t.text)),
                        text("Remove all vector objects and reset background to white? You can still Undo.",
                                12, mutedText(t)).fillMaxWidth(),
                        El.row(8).fillMaxWidth().wrapContentHeight()
                                .mainAlign(LvFlexAlign.ALIGN_END)
                                .padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(
                                        topPill(null, "Cancel", false, false, 34, t, store::dismissClear),
                                        El.row(6).wrapContentWidth().height(34)
                                                .padAll(0).padHorizontal(12).radius(5)
                                                .bgColor(dangerCol(t)).borderWidth(1).borderColor(dangerCol(t))
                                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                                                .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                                                .onClicked(store::confirmClear)
                                                .children(icon(IC_TRASH, 13, 0xFFFFFFFF), text("Clear", 12, 0xFFFFFFFF)))));
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
    private static int clampInt(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
