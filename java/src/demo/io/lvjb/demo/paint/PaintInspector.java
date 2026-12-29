package io.lvjb.demo.paint;

import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.PatternType;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.demo.paint.PaintStore.ActivePopover;
import io.lvjb.demo.paint.PaintStore.UiState;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.PropId;
import io.lvjb.ui.El;
import io.lvjb.ui.Theme;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;

import static io.lvjb.demo.paint.PaintOverlays.INSPECTOR_W;
import static io.lvjb.demo.paint.PaintTheme.*;

/**
 * Right-hand 260px Fluent Design 2 Inspector Panel (V2 spec #9-#13):
 * Transform (X/Y/W/H/Rotation + dynamic Sides/Sweep/Typography),
 * Appearance (Opacity slider + Blend Mode), Fill (Toggle + Color/HEX/Eyedropper
 * + None/Solid/Gradient/Pattern + 5 Pattern thumbnails), and Stroke (Toggle +
 * Color/HEX + Width stepper + Line Style dropdown).
 */
public final class PaintInspector {

    private PaintInspector() {}

    public static El render(UiState s, PaintStore store, Theme t, PaintOverlays.Anchors anchors) {
        if (!s.inspectorOpen) return null;

        El header = El.row(8).fillMaxWidth().height(42)
                .padAll(0).padHorizontal(14).borderWidth(0).bgColor(cardBg(t))
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        boldText("Inspector", 14, t.text),
                        iconBtn(IC_SIDEBAR, false, false, 28, 26, t, store::toggleInspector));

        El scrollBody = El.column(0).flexGrow(1).fillMaxWidth()
                .padAll(0).borderWidth(0).bgColor(cardBg(t))
                .scrollable(true).scrollbarMode(2)
                .children(
                        hDiv(t),
                        transformSection(s, store, t),
                        hDiv(t),
                        appearanceSection(s, store, t, anchors),
                        hDiv(t),
                        fillSection(s, store, t, anchors),
                        hDiv(t),
                        strokeSection(s, store, t, anchors),
                        hDiv(t),
                        layersSection(s, store, t));

        return El.row(0).key("paint-inspector")
                .width(INSPECTOR_W).fillMaxHeight()
                .padAll(0).radius(0).borderWidth(0)
                .bgColor(cardBg(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.box().width(1).fillMaxHeight().padAll(0).borderWidth(0).bgColor(dividerCol(t)),
                        El.column(0).flexGrow(1).fillMaxHeight().padAll(0).borderWidth(0).bgColor(cardBg(t))
                                .scrollable(false).scrollbarMode(0)
                                .children(header, scrollBody));
    }

    // --- #10 Transform Section -----------------------------------------------

    private static El transformSection(UiState s, PaintStore store, Theme t) {
        ShapeItem sel = (s.selectedIndex >= 0 && s.selectedIndex < store.doc().peek().shapes.size())
                ? store.doc().peek().shapes.get(s.selectedIndex) : null;
        boolean hasSel = sel != null;

        El body = null;
        if (s.transformOpen) {
            El rowXY = El.row(8).fillMaxWidth().wrapContentHeight()
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .children(
                            metricBox("X", hasSel ? s.selX + " px" : "—", hasSel, t,
                                    () -> store.nudgeSelectedTransform(10, 0, 0, 0, 0)),
                            metricBox("Y", hasSel ? s.selY + " px" : "—", hasSel, t,
                                    () -> store.nudgeSelectedTransform(0, 10, 0, 0, 0)));
            El rowWH = El.row(8).fillMaxWidth().wrapContentHeight()
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .children(
                            metricBox("W", hasSel ? s.selW + " px" : "—", hasSel, t,
                                    () -> store.nudgeSelectedTransform(0, 0, 20, 0, 0)),
                            metricBox("H", hasSel ? s.selH + " px" : "—", hasSel, t,
                                    () -> store.nudgeSelectedTransform(0, 0, 0, 20, 0)));
            El rotRow = El.row(6).fillMaxWidth().wrapContentHeight()
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.row(6).flexGrow(1).height(28).padAll(0).padHorizontal(8).radius(4)
                                    .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                    .children(
                                            icon(IC_ROTATE, 11, mutedText(t)),
                                            boldText(hasSel ? s.selRot + "\u00B0" : "0\u00B0", 12, t.text)),
                            iconBtn(IC_MINUS, false, !hasSel, 28, 28, t,
                                    () -> store.nudgeSelectedTransform(0, 0, 0, 0, -15)),
                            iconBtn(IC_PLUS, false, !hasSel, 28, 28, t,
                                    () -> store.nudgeSelectedTransform(0, 0, 0, 0, 15)));

            // Contextual extra parameter (Sides / Sweep / Typography)
            El extraRow = null;
            Tool ctxTool = sel != null ? sel.tool : s.activeTool;
            if (ctxTool == Tool.REGULAR_POLY) {
                extraRow = compactStepper("Sides", String.valueOf(s.polySides), t,
                        () -> store.adjustPolySides(-1), () -> store.adjustPolySides(1));
            } else if (ctxTool == Tool.SECTOR || ctxTool == Tool.ARC) {
                extraRow = compactStepper("Sweep", Math.round(s.sweepDeg) + "\u00B0", t,
                        () -> store.adjustSweepDeg(-15f), () -> store.adjustSweepDeg(15f));
            } else if (ctxTool == Tool.ROUND_RECT) {
                extraRow = compactStepper("Radius", Math.round(s.cornerRadius) + " px", t,
                        () -> store.adjustCornerRadius(-4f), () -> store.adjustCornerRadius(4f));
            } else if (ctxTool == Tool.TEXT) {
                El alignRow = El.row(4).fillMaxWidth().height(26).padAll(0).borderWidth(0).bgColor(0x00000000)
                        .children(
                                alignChip("Left", s.textAlign == 0, t, () -> store.setTextAlign(0)),
                                alignChip("Center", s.textAlign == 1, t, () -> store.setTextAlign(1)),
                                alignChip("Right", s.textAlign == 2, t, () -> store.setTextAlign(2)));
                extraRow = El.column(6).fillMaxWidth().wrapContentHeight()
                        .padAll(0).borderWidth(0).bgColor(0x00000000)
                        .children(
                                compactStepper("Font", s.textFontSize + " px", t,
                                        () -> store.adjustTextFontSize(-4), () -> store.adjustTextFontSize(4)),
                                alignRow,
                                El.row(6).fillMaxWidth().height(28).padAll(0).padHorizontal(8).radius(4)
                                        .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                        .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                                        .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                        .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                                        .onClicked(() -> store.togglePopover(ActivePopover.TEXT_EDITOR))
                                        .onKey(store::onTextKey)
                                        .children(
                                                text(s.textContent.isEmpty() ? "(empty)" : s.textContent, 11, t.text),
                                                boldText("Edit", 11, t.accent)));
            }

            body = El.column(7).fillMaxWidth().wrapContentHeight()
                    .pad(0, 14, 12, 14).borderWidth(0).bgColor(0x00000000)
                    .children(rowXY, rowWH, rotRow, extraRow);
        }

        return El.column(0).fillMaxWidth().wrapContentHeight()
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .children(sectionHeader("Transform", s.transformOpen, null, t, () -> store.toggleSection(0)), body);
    }

    // --- #11 Appearance Section (Opacity slider + Blend Mode) ----------------

    private static El appearanceSection(UiState s, PaintStore store, Theme t, PaintOverlays.Anchors anchors) {
        El body = null;
        if (s.appearanceOpen) {
            final int sliderW = 114;

            El opacitySlider = El.canvas()
                    .width(sliderW).height(20)
                    .prop(PropId.CLICKABLE, 1).prop(PropId.SCROLLABLE, 0)
                    .pointerLocal(true)
                    .onValue(EventMask.PRESSING, (lx, ly) -> {
                        float frac = Math.max(0f, Math.min(1f, lx / (float) sliderW));
                        store.setOpacityPct(Math.round(frac * 100f));
                    })
                    .onReleased(store::releaseOpacityDrag)
                    .draw((g, sz) -> {
                        float cy = sz.h * 0.5f;
                        float fillW = Math.max(4f, (s.opacityPct / 100f) * (sz.w - 12f) + 6f);
                        g.fillRoundRect(4, cy - 2f, sz.w - 8, 4f, 2f, Brush.solid(borderCol(t)));
                        g.fillRoundRect(4, cy - 2f, fillW - 4f, 4f, 2f, Brush.solid(t.accent));
                        float kx = Math.max(7f, Math.min(sz.w - 7f, 6f + (s.opacityPct / 100f) * (sz.w - 12f)));
                        g.fillCircle(kx, cy, 6f, Brush.solid(t.accent));
                        g.drawCircle(kx, cy, 6f, new Stroke(2f, cardBg(t)));
                    }).element();

            El opacityRow = El.row(8).fillMaxWidth().height(28)
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.box().width(52).wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                    .children(text("Opacity", 11, mutedText(t))),
                            opacitySlider,
                            El.box().width(44).height(26).padAll(0).radius(4)
                                    .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                    .children(boldText(s.opacityPct + "%", 11, t.text).align(LvAlign.CENTER)));

            boolean blendOpen = s.popover == ActivePopover.BLEND_MENU;
            El blendRow = El.row(8).fillMaxWidth().height(28)
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.box().width(76).wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                    .children(text("Blend Mode", 11, mutedText(t))),
                            dropdownField(s.blendMode.label, blendOpen, t,
                                    () -> store.togglePopover(ActivePopover.BLEND_MENU))
                                    .ref(n -> anchors.blendBtn = n));

            body = El.column(8).fillMaxWidth().wrapContentHeight()
                    .pad(0, 14, 12, 14).borderWidth(0).bgColor(0x00000000)
                    .children(opacityRow, blendRow);
        }

        return El.column(0).fillMaxWidth().wrapContentHeight()
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .children(sectionHeader("Appearance", s.appearanceOpen, null, t, () -> store.toggleSection(1)), body);
    }

    // --- #12 Fill Section (Toggle, Color/HEX/Eyedropper, 4-way Fill, 5 Patterns)

    private static El fillSection(UiState s, PaintStore store, Theme t, PaintOverlays.Anchors anchors) {
        El toggle = togglePill(s.fillEnabled, t, store::toggleFillEnabled);

        El body = null;
        if (s.fillOpen) {
            boolean pickerForFill = s.popover == ActivePopover.COLOR_PICKER && !s.editingStrokeColor;
            El colorRow = El.row(6).fillMaxWidth().height(28)
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            colorSwatchBtn(s.fillColor, pickerForFill, t, () -> store.openColorPicker(false))
                                    .ref(n -> anchors.fillSwatchBtn = n),
                            El.box().flexGrow(1).height(28).padAll(0).padHorizontal(8).radius(4)
                                    .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                    .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                                    .onClicked(() -> store.openColorPicker(false))
                                    .children(boldText(formatHex(s.fillColor), 12, t.text).align(LvAlign.LEFT_MID)),
                            iconBtn(IC_EYEDROPPER, s.eyedropperActive, false, 28, 28, t, store::toggleEyedropper));

            // 4-way segmented selector: None | Solid | Gradient | Pattern
            FillStyle[] styles = FillStyle.values();
            El[] segs = new El[styles.length];
            for (int i = 0; i < styles.length; i++) {
                FillStyle fs = styles[i];
                boolean sel = s.effectiveFillStyle() == fs;
                segs[i] = El.box().flexGrow(1).height(26).padAll(0).radius(4)
                        .bgColor(sel ? t.accent : 0x00000000)
                        .borderWidth(0)
                        .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                        .onClicked(() -> store.selectFillStyle(fs))
                        .children(text(fs.label, 11, sel ? onAccent(t) : t.text).align(LvAlign.CENTER));
            }
            El segBar = El.row(2).fillMaxWidth().height(30).padAll(2).radius(6)
                    .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(segs);

            // Issue #10: 8 Industrial Fill Pattern thumbnails (2 rows x 4 cols: 2:75% .. 9:Large Checker)
            El patternBlock = null;
            if (s.fillEnabled && s.fillStyle == FillStyle.PATTERN) {
                PatternType[] pats = PatternType.values();
                El[] row1 = new El[4];
                El[] row2 = new El[4];
                for (int i = 0; i < 4; i++) {
                    PatternType p1 = pats[i];
                    PatternType p2 = pats[i + 4];
                    row1[i] = patternThumbnail(p1, s.fillColor, s.patternType == p1, t, () -> store.selectPatternType(p1));
                    row2[i] = patternThumbnail(p2, s.fillColor, s.patternType == p2, t, () -> store.selectPatternType(p2));
                }
                patternBlock = El.column(5).fillMaxWidth().wrapContentHeight()
                        .padAll(0).borderWidth(0).bgColor(0x00000000)
                        .children(
                                El.row(6).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                        .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN).children(row1),
                                El.row(6).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                        .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN).children(row2),
                                text("Pattern: " + s.patternType.label, 10, mutedText(t)));
            }

            // Gradient / Sweep angle stepper (lesson 137/139): rotate the gradient
            // direction (GRADIENT) or the conical start angle (SWEEP).
            El gradientBlock = null;
            if (s.fillEnabled && (s.fillStyle == FillStyle.GRADIENT || s.fillStyle == FillStyle.SWEEP)) {
                String degStr = Float.isNaN(s.gradientDeg) ? "Auto" : (Math.round(s.gradientDeg) + "°");
                String angleLabel = s.fillStyle == FillStyle.SWEEP ? "Sweep Angle" : "Gradient Angle";
                gradientBlock = El.row(8).fillMaxWidth().height(28)
                        .padAll(0).borderWidth(0).bgColor(0x00000000)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                        .children(
                                El.box().flexGrow(1).wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                        .children(text(angleLabel, 11, mutedText(t))),
                                iconBtn(IC_MINUS, false, false, 24, 28, t, () -> store.adjustGradientDeg(-15f)),
                                El.box().width(56).height(28).padAll(0).radius(4)
                                        .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                        .children(boldText(degStr, 11, t.text).align(LvAlign.CENTER)),
                                iconBtn(IC_PLUS, false, false, 24, 28, t, () -> store.adjustGradientDeg(15f)));
            }

            body = El.column(8).fillMaxWidth().wrapContentHeight()
                    .pad(0, 14, 12, 14).borderWidth(0).bgColor(0x00000000)
                    .opa(s.fillEnabled ? 255 : 130)
                    .children(colorRow, segBar, patternBlock, gradientBlock);
        }

        return El.column(0).fillMaxWidth().wrapContentHeight()
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .children(sectionHeader("Fill", s.fillOpen, toggle, t, () -> store.toggleSection(2)), body);
    }

    // --- #13 Stroke Section (Toggle, Color/HEX, Width Stepper, Line Style) ---

    private static El strokeSection(UiState s, PaintStore store, Theme t, PaintOverlays.Anchors anchors) {
        El toggle = togglePill(s.strokeEnabled, t, store::toggleStrokeEnabled);

        El body = null;
        if (s.strokeOpen) {
            boolean pickerForStroke = s.popover == ActivePopover.COLOR_PICKER && s.editingStrokeColor;
            String widthStr = (s.strokeWidth == Math.floor(s.strokeWidth))
                    ? ((int) s.strokeWidth + " px") : (s.strokeWidth + " px");

            El colorAndWidth = El.row(6).fillMaxWidth().height(28)
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            colorSwatchBtn(s.strokeColor, pickerForStroke, t, () -> store.openColorPicker(true))
                                    .ref(n -> anchors.strokeSwatchBtn = n),
                            El.box().flexGrow(1).height(28).padAll(0).padHorizontal(6).radius(4)
                                    .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                    .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                                    .onClicked(() -> store.openColorPicker(true))
                                    .children(boldText(formatHex(s.strokeColor), 11, t.text).align(LvAlign.LEFT_MID)),
                            iconBtn(IC_MINUS, false, s.strokeWidth <= 0.5f, 24, 28, t, () -> store.adjustStrokeWidth(-1f)),
                            El.box().width(42).height(28).padAll(0).radius(4)
                                    .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                    .children(boldText(widthStr, 11, t.text).align(LvAlign.CENTER)),
                            iconBtn(IC_PLUS, false, s.strokeWidth >= 100f, 24, 28, t, () -> store.adjustStrokeWidth(1f)));

            boolean styleOpen = s.popover == ActivePopover.LINE_STYLE_MENU;
            El lineStyleRow = El.row(8).fillMaxWidth().height(28)
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.box().width(70).wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                    .children(text("Line Style", 11, mutedText(t))),
                            dropdownField(s.strokeStyle.label, styleOpen, t,
                                    () -> store.togglePopover(ActivePopover.LINE_STYLE_MENU))
                                    .ref(n -> anchors.lineStyleBtn = n));

            // Cap / Join cycling fields (lesson 137): click cycles through enum values.
            El capJoinRow = El.row(8).fillMaxWidth().height(28)
                    .padAll(0).borderWidth(0).bgColor(0x00000000)
                    .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                    .children(
                            El.box().width(70).wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                    .children(text("Cap / Join", 11, mutedText(t))),
                            dropdownField(s.strokeCap.name(), false, t,
                                    () -> store.selectStrokeCap(nextCap(s.strokeCap))),
                            dropdownField(s.strokeJoin.name(), false, t,
                                    () -> store.selectStrokeJoin(nextJoin(s.strokeJoin))));

            body = El.column(8).fillMaxWidth().wrapContentHeight()
                    .pad(0, 14, 14, 14).borderWidth(0).bgColor(0x00000000)
                    .opa(s.strokeEnabled ? 255 : 130)
                    .children(colorAndWidth, lineStyleRow, capJoinRow);
        }

        return El.column(0).fillMaxWidth().wrapContentHeight()
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .children(sectionHeader("Stroke", s.strokeOpen, toggle, t, () -> store.toggleSection(3)), body);
    }

    // --- Shared Inspector Helpers ---

    private static El sectionHeader(String title, boolean open, El rightWidget, Theme t, El.Handler onToggle) {
        El left = El.row(6).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onToggle)
                .children(
                        icon(open ? IC_CHEVRON_DN : IC_CHEVRON_RT, 10, mutedText(t)),
                        boldText(title, 12, t.text));
        return El.row(6).fillMaxWidth().height(34)
                .padAll(0).padHorizontal(14).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(left, rightWidget);
    }

    private static El metricBox(String label, String val, boolean enabled, Theme t, El.Handler onTap) {
        return El.row(4).flexGrow(1).height(28)
                .padAll(0).padHorizontal(8).radius(4)
                .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .opa(enabled ? 255 : 140)
                .pressedOpa(185).clickable(enabled).scrollable(false).scrollbarMode(0)
                .onClicked(onTap)
                .children(
                        text(label, 11, mutedText(t)),
                        boldText(val, 11, t.text));
    }

    private static El compactStepper(String label, String val, Theme t, El.Handler onMinus, El.Handler onPlus) {
        return El.row(6).fillMaxWidth().height(28)
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        text(label, 11, mutedText(t)),
                        El.row(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(
                                        iconBtn(IC_MINUS, false, false, 24, 26, t, onMinus),
                                        El.box().width(48).height(26).padAll(0).radius(4)
                                                .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                                                .children(boldText(val, 11, t.text).align(LvAlign.CENTER)),
                                        iconBtn(IC_PLUS, false, false, 24, 26, t, onPlus)));
    }

    private static El colorSwatchBtn(int argb, boolean active, Theme t, El.Handler onClick) {
        return El.box().size(30, 28).padAll(0).radius(5)
                .bgColor(argb)
                .borderWidth(active ? 2 : 1)
                .borderColor(active ? t.accent : borderCol(t))
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick);
    }

    private static El dropdownField(String value, boolean open, Theme t, El.Handler onClick) {
        return El.row(6).flexGrow(1).height(28)
                .padAll(0).padHorizontal(10).radius(4)
                .bgColor(open ? activeTint(t) : subtleBg(t))
                .borderWidth(1).borderColor(open ? t.accent : borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_SPACE_BETWEEN)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        text(value, 12, open ? t.accent : t.text),
                        icon(IC_CHEVRON_DN, 9, mutedText(t)));
    }

    private static Stroke.Cap nextCap(Stroke.Cap c) {
        Stroke.Cap[] v = Stroke.Cap.values();
        return v[(c.ordinal() + 1) % v.length];
    }

    private static Stroke.Join nextJoin(Stroke.Join j) {
        Stroke.Join[] v = Stroke.Join.values();
        return v[(j.ordinal() + 1) % v.length];
    }

    private static El alignChip(String label, boolean active, Theme t, El.Handler onClick) {
        return El.box().flexGrow(1).height(24).padAll(0).radius(4)
                .bgColor(active ? t.accent : subtleBg(t))
                .borderWidth(1).borderColor(active ? t.accent : borderCol(t))
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(text(label, 10, active ? onAccent(t) : t.text).align(LvAlign.CENTER));
    }

    // --- Layers Section (lesson 141): Fluent layer stack ---------------------

    private static El layersSection(UiState s, PaintStore store, Theme t) {
        El addBtn = iconBtn(IC_PLUS, false, false, 26, 26, t, store::addLayer);
        java.util.List<PaintModel.Layer> layers = s.layers;
        El[] cards = new El[layers.size()];
        for (int i = 0; i < layers.size(); i++) {
            PaintModel.Layer l = layers.get(layers.size() - 1 - i);   // display top-first
            cards[i] = layerCard(l, l.id == s.activeLayerId, layers.size() > 1, s, store, t);
        }
        El body = El.column(6).fillMaxWidth().wrapContentHeight()
                .pad(0, 12, 12, 12).borderWidth(0).bgColor(0x00000000)
                .children(cards);
        return El.column(0).fillMaxWidth().wrapContentHeight()
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .children(sectionHeader("Layers", true, addBtn, t, () -> {}), body);
    }

    private static El layerCard(PaintModel.Layer l, boolean active, boolean canDelete,
                                UiState s, PaintStore store, Theme t) {
        El eye = iconBtn(l.visible ? IC_EYE : IC_EYE_OFF, false, false, 26, 26, t,
                () -> store.toggleLayerVisible(l.id));
        El name = boldText(l.name, 12, active ? t.accent : t.text);
        El topRow = El.row(6).fillMaxWidth().height(28)
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .children(eye, name,
                        El.box().flexGrow(1).height(1).padAll(0).borderWidth(0).bgColor(0x00000000),
                        active ? icon(IC_CHECK, 11, t.accent) : null);

        El moveSel = El.box().height(24).wrapContentWidth().padAll(0).padHorizontal(8).radius(4)
                .bgColor(subtleBg(t)).borderWidth(1).borderColor(borderCol(t))
                .opa(s.selectedIndex >= 0 ? 255 : 120)
                .pressedOpa(185).clickable(s.selectedIndex >= 0).scrollable(false).scrollbarMode(0)
                .onClicked(() -> store.moveSelectedToLayer(l.id))
                .children(text("Move here", 10, mutedText(t)));
        El controls = El.row(4).fillMaxWidth().height(26)
                .padAll(0).borderWidth(0).bgColor(0x00000000)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        iconBtn(IC_UP, false, false, 24, 24, t, () -> store.moveLayer(l.id, +1)),
                        iconBtn(IC_DOWN, false, false, 24, 24, t, () -> store.moveLayer(l.id, -1)),
                        iconBtn(IC_TRASH, false, !canDelete, 24, 24, t, () -> store.deleteLayer(l.id)),
                        El.box().flexGrow(1).height(1).padAll(0).borderWidth(0).bgColor(0x00000000),
                        moveSel);

        El opacity = compactStepper("Opacity", l.opacityPct + "%", t,
                () -> store.setLayerOpacity(l.id, l.opacityPct - 5),
                () -> store.setLayerOpacity(l.id, l.opacityPct + 5));

        return El.column(5).fillMaxWidth().wrapContentHeight()
                .padAll(8).radius(6)
                .bgColor(active ? activeTint(t) : subtleBg(t))
                .borderWidth(1).borderColor(active ? t.accent : borderCol(t))
                .pressedOpa(200).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(() -> store.selectLayer(l.id))
                .children(topRow, controls, opacity);
    }

    private static El hDiv(Theme t) {
        return El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(dividerCol(t)).clickable(false);
    }
}
