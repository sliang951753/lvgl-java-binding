package io.lvjb.demo;

import io.lvjb.demo.paint.PaintCanvasView;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.demo.paint.PaintStore;
import io.lvjb.demo.paint.PaintStore.UiState;
import io.lvjb.demo.paint.PaintTheme;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.DialogHost;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Scaffold;
import io.lvjb.ui.SnackbarHost;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.paint.PaintTheme.*;

/**
 * Production-grade touch-friendly Paint Studio built on {@code io.lvjb.ui}
 * showcasing {@link io.lvjb.ui.CanvasEl} + {@link io.lvjb.ui.draw.DrawScope}
 * (C4b 60fps draw-phase fast path, freehand curves, translucent marker,
 * geometric shapes, linear &amp; radial gradients, dashed strokes, Undo/Redo)
 * with embedded Lato/Ubuntu TTF typography and FontAwesome 6 Solid icons.
 */
public final class Win11PaintApp {

    private static final int TOP_H = 58;
    private static final int RAIL_W = 82;
    private static final int DOCK_H = 74;

    private static final int[] TOUCH_PALETTE = {
            0xFF0F172A, 0xFF64748B, 0xFFFFFFFF, 0xFFEF4444,
            0xFFF97316, 0xFFFACC15, 0xFF22C55E, 0xFF14B8A6,
            0xFF0078D4, 0xFF6366F1, 0xFFA855F7, 0xFFEC4899
    };

    private static final Tool[] DRAW_TOOLS = {
            Tool.BRUSH, Tool.MARKER, Tool.ERASER, Tool.BUCKET
    };
    private static final Tool[] SHAPE_TOOLS = {
            Tool.LINE, Tool.RECT, Tool.ROUND_RECT, Tool.CIRCLE, Tool.TRIANGLE, Tool.STAR
    };

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1280);
        int vh = Integer.getInteger("lvjb.demo.height", 720);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "Paint Studio — lvjb Vector Canvas");

        try {
            PaintTheme.initFonts();

            PaintStore paint = new PaintStore();
            StateStore renderStore = new StateStore();
            EventDispatcher dispatcher = new EventDispatcher();
            final Host[] hostRef = new Host[1];

            try (HostPump pump = new HostPump(renderStore, dispatcher, () -> {
                UiState s = paint.ui().get();
                Theme t = s.darkMode ? DARK : LIGHT;

                int liveW = hostRef[0] != null ? hostRef[0].viewportWidth().get() : 0;
                int liveH = hostRef[0] != null ? hostRef[0].viewportHeight().get() : 0;
                int curW = liveW > 0 ? liveW : vw;
                int curH = liveH > 0 ? liveH : vh;

                int workW = Math.max(240, curW - RAIL_W);
                int workH = Math.max(180, curH - TOP_H - DOCK_H);
                int artW = Math.max(220, Math.min(1060, workW - 40));
                int artH = Math.max(160, Math.min(548, workH - 32));
                int localX = (workW - artW) / 2;
                int localY = (workH - artH) / 2;
                int originX = RAIL_W + localX;
                int originY = TOP_H + localY;

                return ThemeScope.provide(t, () ->
                        Scaffold.builder()
                                .background(backdrop(t))
                                .topBar(topBar(s, paint, t, artW, artH))
                                .sideBar(toolRail(s, paint, t))
                                .body(workspace(paint, t, originX, originY, localX, localY, artW, artH))
                                .bottomBar(bottomDock(s, paint, t))
                                .snackbar(SnackbarHost.host(paint.snackbar))
                                .dialog(DialogHost.show(s.confirmClearOpen,
                                        DialogHost.DEFAULT_SCRIM_ARGB, 0,
                                        paint::dismissClear, paint::confirmClear,
                                        () -> DialogHost.card(380,
                                                El.row(10).fillMaxWidth().wrapContentHeight()
                                                        .padAll(0).borderWidth(0).bgColor(0x00000000)
                                                        .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                        .children(
                                                                El.box().size(34).radius(17).padAll(0).borderWidth(0)
                                                                        .bgColor(dangerCol(t)).clickable(false)
                                                                        .children(icon(IC_TRASH, 15, 0xFFFFFFFF).align(LvAlign.CENTER)),
                                                                boldText("Clear Canvas?", 17, t.text)),
                                                text("Remove all vector strokes and reset background to white? You can still Undo.",
                                                        13, mutedText(t)).fillMaxWidth(),
                                                El.row(10).fillMaxWidth().wrapContentHeight()
                                                        .mainAlign(LvFlexAlign.ALIGN_END)
                                                        .padAll(0).borderWidth(0).bgColor(0x00000000)
                                                        .children(
                                                                touchPill(null, "Cancel", false, false, 40, t, paint::dismissClear),
                                                                touchPill(IC_TRASH, "Clear", true, false, 40, t, paint::confirmClear)))))
                                .build());
            }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
                hostRef[0] = pump.host();
                pump.tick();

                if (selftest) {
                    runSelfTest(pump, paint);
                }

                System.out.println("WIN11 PAINT RUNNING (" + vw + "x" + vh + ")");
                int frame = 0;
                while (maxFrames <= 0 || frame < maxFrames) {
                    frame++;
                    pump.tick();
                    Thread.sleep(16);
                }
            }
        } finally {
            NativeBridge.stop();
        }
        System.out.println("EXAMPLE OK: Win11PaintApp (Touch Fluent Studio, Embedded TTF+FA6, Vector CanvasEl)");
    }

    // --- Top Studio Header (58px, pixel-aligned) -----------------------------

    private static El topBar(UiState s, PaintStore store, Theme t, int artW, int artH) {
        El brandBadge = El.box().size(34).radius(9).padAll(0).borderWidth(0)
                .bgColor(t.accent).clickable(false)
                .children(icon(IC_PALETTE, 16, 0xFFFFFFFF).align(LvAlign.CENTER));

        El titleStack = El.column(0).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        boldText("Paint", 16, t.text),
                        text("Vector Studio", 11, mutedText(t)));

        El telemetryPill = El.row(10).wrapContentWidth().height(34)
                .padAll(0).padHorizontal(12).radius(17)
                .bgColor(pillBg(t)).borderWidth(1).borderColor(borderCol(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.scope(() -> {
                            int[] pt = store.cursorPos().get();
                            String coord = pt[0] >= 0 ? (pt[0] + ", " + pt[1] + " px") : (artW + " x " + artH);
                            return text(coord, 12, mutedText(t));
                        }),
                        vSep(borderCol(t), 14),
                        boldText(s.shapeCount + " obj", 12, t.text));

        return El.column(0).key("paint-topbar")
                .fillMaxWidth().height(TOP_H).padAll(0).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(10).fillMaxWidth().height(TOP_H - 1)
                                .padAll(0).padHorizontal(16).radius(0).borderWidth(0)
                                .bgColor(chromeBg(t))
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .scrollable(false).scrollbarMode(0)
                                .children(
                                        brandBadge,
                                        titleStack,
                                        vSep(borderCol(t), 26),
                                        iconBtn(IC_UNDO, false, !s.canUndo, 40, t, store::undo),
                                        iconBtn(IC_REDO, false, !s.canRedo, 40, t, store::redo),
                                        vSep(borderCol(t), 26),
                                        touchPill(IC_GALLERY, "Gallery", false, false, 40, t, () -> store.loadSampleArtwork(artW, artH)),
                                        touchPill(IC_GRID, "Grid", s.showGrid, false, 40, t, store::toggleGrid),
                                        touchPill(IC_TRASH, "Clear", false, false, 40, t, store::requestClear),
                                        El.spacer().height(1),
                                        telemetryPill,
                                        iconBtn(s.darkMode ? IC_SUN : IC_MOON, false, false, 40, t, store::toggleDarkMode)),
                        El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(borderCol(t)));
    }

    // --- Left Touch Tool Rail (82px wide, icon + label 62x50 tiles) ----------

    private static El toolRail(UiState s, PaintStore store, Theme t) {
        El[] drawTiles = new El[DRAW_TOOLS.length];
        for (int i = 0; i < DRAW_TOOLS.length; i++) {
            drawTiles[i] = toolTile(DRAW_TOOLS[i], s.activeTool == DRAW_TOOLS[i], store, t);
        }
        El[] shapeTiles = new El[SHAPE_TOOLS.length];
        for (int i = 0; i < SHAPE_TOOLS.length; i++) {
            shapeTiles[i] = toolTile(SHAPE_TOOLS[i], s.activeTool == SHAPE_TOOLS[i], store, t);
        }

        El railContent = El.column(6)
                .flexGrow(1).fillMaxHeight()
                .padAll(0).pad(10, 9).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(true).scrollbarMode(0)
                .children(
                        El.column(6).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(drawTiles),
                        El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(borderCol(t)),
                        El.column(6).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(shapeTiles));

        return El.row(0).key("paint-rail")
                .width(RAIL_W).fillMaxHeight().padAll(0).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        railContent,
                        El.box().width(1).fillMaxHeight().padAll(0).borderWidth(0).bgColor(borderCol(t)));
    }

    private static El toolTile(Tool tool, boolean selected, PaintStore store, Theme t) {
        int bg = selected ? t.accent : pillBg(t);
        int fg = selected ? 0xFFFFFFFF : t.text;
        int subFg = selected ? 0xFFE2F1FF : mutedText(t);
        return El.column(3).key("tool-" + tool.name())
                .fillMaxWidth().height(50).padAll(0).radius(10)
                .bgColor(bg)
                .borderWidth(selected ? 0 : 1).borderColor(borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(185).clickable(true)
                .scrollable(false).scrollbarMode(0)
                .onClicked(() -> store.selectTool(tool))
                .children(
                        icon(toolIcon(tool), 16, fg),
                        text(tool.label, 10, subFg));
    }

    // --- Center Studio Artboard Workspace ------------------------------------

    private static El workspace(PaintStore store, Theme t,
                                int originX, int originY, int localX, int localY,
                                int artW, int artH) {
        El artboardFrame = El.box().key("paint-artboard")
                .x(localX).y(localY).size(artW, artH)
                .padAll(0).radius(0).borderWidth(0)
                .bgColor(0xFFFFFFFF)
                .shadow(28, 0, 8, 0, 0xFF000000, isDark(t) ? 140 : 65)
                .scrollable(false).scrollbarMode(0)
                .children(PaintCanvasView.create(store, originX, originY, artW, artH).element());

        return El.stack().key("paint-workspace")
                .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                .bgColor(backdrop(t))
                .scrollable(false).scrollbarMode(0)
                .children(artboardFrame);
    }

    // --- Bottom Thumb-Reachable Style & Color Dock (74px) --------------------

    private static El bottomDock(UiState s, PaintStore store, Theme t) {
        El[] sizeBtns = new El[PaintStore.BRUSH_SIZES.length];
        for (int i = 0; i < PaintStore.BRUSH_SIZES.length; i++) {
            float px = PaintStore.BRUSH_SIZES[i];
            boolean sel = Math.abs(s.brushSize - px) < 0.1f;
            int dot = Math.max(5, Math.min(18, Math.round(px * 0.8f)));
            sizeBtns[i] = El.box().key("sz-" + (int) px)
                    .size(40, 42).padAll(0).radius(10)
                    .bgColor(sel ? t.accent : pillBg(t))
                    .borderWidth(sel ? 0 : 1).borderColor(borderCol(t))
                    .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.selectBrushSize(px))
                    .children(El.box().size(dot).radius(dot / 2).padAll(0).borderWidth(0)
                            .bgColor(sel ? 0xFFFFFFFF : t.text).align(LvAlign.CENTER).clickable(false));
        }

        El[] swatches = new El[TOUCH_PALETTE.length];
        for (int i = 0; i < TOUCH_PALETTE.length; i++) {
            int argb = TOUCH_PALETTE[i];
            boolean sel = (s.editingSecondary ? s.secondaryColor : s.primaryColor) == argb;
            swatches[i] = El.box().key("col-" + i)
                    .size(36).padAll(0).radius(18)
                    .bgColor(sel ? t.accent : 0x00000000)
                    .borderWidth(0)
                    .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.pickColor(argb))
                    .children(El.box().size(sel ? 28 : 30).radius(15).padAll(0)
                            .bgColor(argb)
                            .borderWidth(sel ? 2 : 1)
                            .borderColor(sel ? 0xFFFFFFFF : borderCol(t))
                            .align(LvAlign.CENTER).clickable(false));
        }

        return El.column(0).key("paint-dock")
                .fillMaxWidth().height(DOCK_H).padAll(0).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(borderCol(t)),
                        El.row(12).fillMaxWidth().height(DOCK_H - 1)
                                .padAll(0).padHorizontal(16).radius(0).borderWidth(0)
                                .bgColor(chromeBg(t))
                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .scrollable(true).scrollMode(3).scrollbarMode(0)
                                .children(
                                        El.row(6).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                .children(sizeBtns),
                                        vSep(borderCol(t), 34),
                                        touchPill(IC_LAYERS, s.fillStyle.label, true, false, 42, t, store::cycleFillStyle),
                                        touchPill(IC_DASH, s.dashed ? "Dashed" : "Solid", s.dashed, false, 42, t, store::toggleDashed),
                                        vSep(borderCol(t), 34),
                                        colorSlot("1", s.primaryColor, !s.editingSecondary, t, () -> store.selectColorSlot(false)),
                                        colorSlot("2", s.secondaryColor, s.editingSecondary, t, () -> store.selectColorSlot(true)),
                                        El.row(5).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                .children(swatches)));
    }

    private static El colorSlot(String num, int argb, boolean active, Theme t, El.Handler onClick) {
        return El.row(6).size(56, 42).padAll(0).radius(10)
                .bgColor(active ? pillBg(t) : 0x00000000)
                .borderWidth(active ? 2 : 1)
                .borderColor(active ? t.accent : borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().size(22).radius(11).padAll(0).bgColor(argb)
                                .borderWidth(1).borderColor(borderCol(t)).clickable(false),
                        boldText(num, 12, active ? t.accent : mutedText(t)));
    }

    private static El vSep(int color, int h) {
        return El.box().size(1, h).padAll(0).borderWidth(0).bgColor(color).clickable(false);
    }

    // --- Opt-in CI selftest (DEMO_SELFTEST=1) --------------------------------

    private static void runSelfTest(HostPump pump, PaintStore store) {
        if (pump.host().node("paint-canvas") == null
                || pump.host().node("paint-topbar") == null
                || pump.host().node("paint-rail") == null
                || pump.host().node("paint-dock") == null) {
            throw new AssertionError("Paint canvas, topbar, rail, and dock must mount");
        }

        // 1) Wire PRESSING + RELEASED events on paint-canvas (verifies pointer hit-testing + 0 root renders!)
        int canvasId = pump.host().node("paint-canvas").id();
        int rootsBefore = pump.host().renderCount();
        java.nio.ByteBuffer ev = java.nio.ByteBuffer.allocate(io.lvjb.runtime.EventRecord.SIZE)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int[][] pts = { { 250, 200 }, { 290, 230 }, { 330, 220 } };
        for (int[] p : pts) {
            ev.putShort(0, (short) io.lvjb.runtime.EventRecord.TYPE_INPUT);
            ev.putShort(2, (short) io.lvjb.generated.LvEventCode.PRESSING);
            ev.putInt(4, canvasId);
            ev.putInt(12, p[0]);
            ev.putInt(16, p[1]);
            java.nio.ByteBuffer b = pump.host().frame(io.lvjb.runtime.EventRecord.decode(ev, 1));
            if (b != null) io.lvjb.runtime.RuntimePump.submit(b);
        }
        if (pump.host().renderCount() != rootsBefore) {
            throw new AssertionError("Live canvas drawing must stay in C4b draw-phase (0 root renders)");
        }
        ev.putShort(2, (short) io.lvjb.generated.LvEventCode.RELEASED);
        java.nio.ByteBuffer rb = pump.host().frame(io.lvjb.runtime.EventRecord.decode(ev, 1));
        if (rb != null) io.lvjb.runtime.RuntimePump.submit(rb);
        if (store.ui().peek().shapeCount != 1 || !store.ui().peek().canUndo) {
            throw new AssertionError("Releasing stroke must commit 1 shape and enable Undo");
        }

        // 2) Gallery sample artwork + Undo + Redo
        store.loadSampleArtwork(960, 540);
        pump.tick();
        int artCount = store.ui().peek().shapeCount;
        if (artCount < 6) throw new AssertionError("Sample artwork must populate multiple shapes");
        store.undo();
        pump.tick();
        if (store.ui().peek().shapeCount != 1) throw new AssertionError("Undo must restore previous doc");
        store.redo();
        pump.tick();
        if (store.ui().peek().shapeCount != artCount) throw new AssertionError("Redo must restore artwork");

        // 3) Clear dialog confirm
        store.requestClear();
        pump.tick();
        store.confirmClear();
        pump.tick();
        if (store.ui().peek().shapeCount != 0) throw new AssertionError("Confirm clear must empty canvas");
    }
}
