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
 * Production-grade touch-friendly Paint Studio built on {@code io.lvjb.ui}:
 * airy Fluent Design 2 top bar, borderless left tool rail with vertical accent
 * pill &amp; crisp vector shape icons, elevated center artboard, and floating
 * rounded bottom dock for brush sizes, fill/stroke styles, and 12 touch swatches.
 */
public final class Win11PaintApp {

    private static final int TOP_H = 56;
    private static final int RAIL_W = 76;
    private static final int DOCK_ZONE_H = 78;

    private static final int[] TOUCH_PALETTE = {
            0xFF0F172A, 0xFF64748B, 0xFFFFFFFF, 0xFFEF4444,
            0xFFF97316, 0xFFFACC15, 0xFF22C55E, 0xFF14B8A6,
            0xFF0067C0, 0xFF6366F1, 0xFFA855F7, 0xFFEC4899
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
        NativeBridge.start(vw, vh, "Paint — Vector Studio");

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
                int workH = Math.max(180, curH - TOP_H - DOCK_ZONE_H);
                int artW = Math.max(220, Math.min(1060, workW - 44));
                int artH = Math.max(160, Math.min(548, workH - 28));
                int localX = (workW - artW) / 2;
                int localY = (workH - artH) / 2;
                int originX = RAIL_W + localX;
                int originY = TOP_H + localY;

                El rightStudio = El.column(0)
                        .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                        .bgColor(backdrop(t))
                        .scrollable(false).scrollbarMode(0)
                        .children(
                                workspace(paint, t, originX, originY, localX, localY, artW, artH).flexGrow(1),
                                floatingDockZone(s, paint, t));

                return ThemeScope.provide(t, () ->
                        Scaffold.builder()
                                .background(backdrop(t))
                                .topBar(topBar(s, paint, t, artW, artH))
                                .sideBar(toolRail(s, paint, t))
                                .body(rightStudio)
                                .snackbar(SnackbarHost.host(paint.snackbar, LvAlign.TOP_MID, TOP_H + 14))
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
                                                                topPill(null, "Cancel", false, false, 38, t, paint::dismissClear),
                                                                topPill(IC_TRASH, "Clear", true, false, 38, t, paint::confirmClear)))))
                                .build());
            }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
                hostRef[0] = pump.host();
                paint.attachPump(pump);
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
        System.out.println("EXAMPLE OK: Win11PaintApp (Fluent 2 Touch Studio, Floating Dock, Vector Icons & Canvas)");
    }

    // --- Top Bar (56px, airy off-white chrome with crisp white pills) --------

    private static El topBar(UiState s, PaintStore store, Theme t, int artW, int artH) {
        El brandIcon = El.box().size(32).padAll(0).borderWidth(0).bgColor(0x00000000).clickable(false)
                .children(icon(IC_PALETTE, 22, t.accent).align(LvAlign.CENTER));

        El titleStack = El.column(1).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_START)
                .trackAlign(LvFlexAlign.ALIGN_START)
                .children(
                        boldText("Paint", 15, t.text),
                        text("Vector Studio", 11, mutedText(t)));

        El telemetryPill = El.row(10).wrapContentWidth().height(34)
                .padAll(0).padHorizontal(14).radius(17)
                .bgColor(cardBg(t)).borderWidth(1).borderColor(borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        icon(IC_CANVAS, 12, mutedText(t)),
                        El.scope(() -> {
                            int[] pt = store.cursorPos().get();
                            String coord = pt[0] >= 0 ? (pt[0] + ", " + pt[1] + " px") : (artW + " x " + artH);
                            return text(coord, 12, mutedText(t));
                        }),
                        vSep(dividerCol(t), 14),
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
                                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .scrollable(false).scrollbarMode(0)
                                .children(
                                        brandIcon,
                                        titleStack,
                                        vSep(dividerCol(t), 24),
                                        iconBtn(IC_UNDO, false, !s.canUndo, 38, 36, t, store::undo),
                                        iconBtn(IC_REDO, false, !s.canRedo, 38, 36, t, store::redo),
                                        vSep(dividerCol(t), 24),
                                        topPill(IC_GALLERY, "Gallery", false, false, 36, t, () -> store.loadSampleArtwork(artW, artH)),
                                        topPill(IC_GRID, "Grid", s.showGrid, false, 36, t, store::toggleGrid),
                                        topPill(IC_TRASH, "Clear", false, false, 36, t, store::requestClear),
                                        El.spacer().height(1).bgColor(0x00000000).borderWidth(0).padAll(0).clickable(false),
                                        telemetryPill,
                                        iconBtn(s.darkMode ? IC_SUN : IC_MOON, false, false, 36, 36, t, store::toggleDarkMode)),
                        El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(dividerCol(t)));
    }

    // --- Left Borderless Tool Rail (76px wide, active tint + left pill) ------

    private static El toolRail(UiState s, PaintStore store, Theme t) {
        El[] drawTiles = new El[DRAW_TOOLS.length];
        for (int i = 0; i < DRAW_TOOLS.length; i++) {
            drawTiles[i] = toolTile(DRAW_TOOLS[i], s.activeTool == DRAW_TOOLS[i], store, t);
        }
        El[] shapeTiles = new El[SHAPE_TOOLS.length];
        for (int i = 0; i < SHAPE_TOOLS.length; i++) {
            shapeTiles[i] = toolTile(SHAPE_TOOLS[i], s.activeTool == SHAPE_TOOLS[i], store, t);
        }

        El railContent = El.column(4)
                .flexGrow(1).fillMaxHeight()
                .padAll(0).pad(10, 6).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(true).scrollbarMode(0)
                .children(
                        El.column(2).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(drawTiles),
                        El.box().width(42).height(1).padAll(0).borderWidth(0).bgColor(dividerCol(t)),
                        El.column(2).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(shapeTiles));

        return El.row(0).key("paint-rail")
                .width(RAIL_W).fillMaxHeight().padAll(0).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        railContent,
                        El.box().width(1).fillMaxHeight().padAll(0).borderWidth(0).bgColor(dividerCol(t)));
    }

    private static El toolTile(Tool tool, boolean selected, PaintStore store, Theme t) {
        int bg = selected ? activeTint(t) : 0x00000000;
        int iconCol = selected ? t.accent : t.text;
        int lblCol = selected ? t.accent : mutedText(t);

        El indicator = El.box()
                .size(selected ? 3 : 0, 20).padAll(0).radius(2).borderWidth(0)
                .bgColor(t.accent)
                .align(LvAlign.LEFT_MID).x(2)
                .clickable(false);

        El inner = El.column(4)
                .fillMaxSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .clickable(false)
                .scrollable(false).scrollbarMode(0)
                .children(
                        toolGlyph(tool, iconCol),
                        text(tool.label, 11, lblCol));

        return El.stack().key("tool-" + tool.name())
                .fillMaxWidth().height(50).padAll(0).radius(8)
                .bgColor(bg).borderWidth(0)
                .pressedOpa(185).clickable(true)
                .scrollable(false).scrollbarMode(0)
                .onClicked(() -> store.selectTool(tool))
                .children(inner, indicator);
    }

    // --- Center Studio Artboard Workspace ------------------------------------

    private static El workspace(PaintStore store, Theme t,
                                int originX, int originY, int localX, int localY,
                                int artW, int artH) {
        El artboardFrame = El.box().key("paint-artboard")
                .x(localX).y(localY).size(artW, artH)
                .padAll(0).radius(2).borderWidth(0)
                .bgColor(0xFFFFFFFF)
                .shadow(22, 0, 6, 0, 0xFF000000, isDark(t) ? 130 : 38)
                .scrollable(false).scrollbarMode(0)
                .children(PaintCanvasView.create(store, originX, originY, artW, artH).element());

        return El.stack().key("paint-workspace")
                .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                .bgColor(backdrop(t))
                .scrollable(false).scrollbarMode(0)
                .children(artboardFrame);
    }

    // --- Floating Centered Bottom Dock (78px zone hosting 56px white card) ---

    private static El floatingDockZone(UiState s, PaintStore store, Theme t) {
        El[] sizeBtns = new El[PaintStore.BRUSH_SIZES.length];
        for (int i = 0; i < PaintStore.BRUSH_SIZES.length; i++) {
            float px = PaintStore.BRUSH_SIZES[i];
            boolean sel = Math.abs(s.brushSize - px) < 0.1f;
            int dot = Math.max(4, Math.min(15, Math.round(px * 0.65f) + 2));
            sizeBtns[i] = El.box().key("sz-" + (int) px)
                    .size(36, 36).padAll(0).radius(8)
                    .bgColor(sel ? t.accent : cardBg(t))
                    .borderWidth(1).borderColor(sel ? t.accent : borderCol(t))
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
                    .size(32).padAll(0).radius(16)
                    .bgColor(0x00000000)
                    .borderWidth(sel ? 2 : 0)
                    .borderColor(t.accent)
                    .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.pickColor(argb))
                    .children(El.box().size(sel ? 24 : 28).radius(14).padAll(0)
                            .bgColor(argb)
                            .borderWidth(argb == 0xFFFFFFFF ? 1 : 0)
                            .borderColor(borderCol(t))
                            .align(LvAlign.CENTER).clickable(false));
        }

        El dockCard = El.row(10)
                .wrapContentWidth().height(54)
                .padAll(0).padHorizontal(12).radius(12)
                .bgColor(cardBg(t))
                .borderWidth(1).borderColor(borderCol(t))
                .shadow(20, 0, 4, 0, 0xFF000000, isDark(t) ? 110 : 32)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(6).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(sizeBtns),
                        vSep(dividerCol(t), 26),
                        topPill(IC_LAYERS, s.fillStyle.label, false, false, 36, t, store::cycleFillStyle),
                        topPill(IC_PEN, s.dashed ? "Dashed" : "Solid", s.dashed, false, 36, t, store::toggleDashed),
                        vSep(dividerCol(t), 26),
                        colorSlot("1", s.primaryColor, !s.editingSecondary, t, () -> store.selectColorSlot(false)),
                        colorSlot("2", s.secondaryColor, s.editingSecondary, t, () -> store.selectColorSlot(true)),
                        El.row(6).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .children(swatches));

        return El.row(0).key("paint-dock")
                .fillMaxWidth().height(DOCK_ZONE_H)
                .padAll(0).padBottom(6).radius(0).borderWidth(0)
                .bgColor(backdrop(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(dockCard);
    }

    private static El colorSlot(String num, int argb, boolean active, Theme t, El.Handler onClick) {
        return El.row(6).size(52, 36).padAll(0).radius(8)
                .bgColor(active ? activeTint(t) : cardBg(t))
                .borderWidth(active ? 2 : 1)
                .borderColor(active ? t.accent : borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().size(18).radius(9).padAll(0).bgColor(argb)
                                .borderWidth(argb == 0xFFFFFFFF ? 1 : 0).borderColor(borderCol(t)).clickable(false),
                        text(num, 12, active ? t.accent : mutedText(t)));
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

        store.requestClear();
        pump.tick();
        store.confirmClear();
        pump.tick();
        if (store.ui().peek().shapeCount != 0) throw new AssertionError("Confirm clear must empty canvas");
    }
}
