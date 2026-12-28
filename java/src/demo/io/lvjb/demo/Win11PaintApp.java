package io.lvjb.demo;

import io.lvjb.demo.paint.PaintCanvasView;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.demo.paint.PaintStore;
import io.lvjb.demo.paint.PaintStore.UiState;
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

/**
 * Touch-friendly Windows 11 Fluent Paint studio showcasing {@code lvjb}'s
 * {@link io.lvjb.ui.CanvasEl} + {@link io.lvjb.ui.draw.DrawScope} vector
 * engine (C4b 60fps draw-phase fast path, freehand curves, translucent marker,
 * geometric shapes, linear &amp; radial gradients, dashed strokes, Undo/Redo)
 * with generous 40–48px touch targets on a top command bar, left tool rail,
 * and thumb-reachable bottom color/style dock.
 */
public final class Win11PaintApp {

    private static final int TOP_H = 54;
    private static final int RAIL_W = 86;
    private static final int DOCK_H = 68;

    private static final Theme PAINT_LIGHT = new Theme("paint-light", 0xFFF3F4F6, 0xFF1A1A1F, 0xFF0078D4);
    private static final Theme PAINT_DARK  = new Theme("paint-dark",  0xFF1E1E22, 0xFFF2F2F7, 0xFF60CDFF);

    /** 12 curated high-contrast touch swatches. */
    private static final int[] TOUCH_PALETTE = {
            0xFF111827, 0xFF6B7280, 0xFFFFFFFF, 0xFFEF4444,
            0xFFF97316, 0xFFFACC15, 0xFF22C55E, 0xFF14B8A6,
            0xFF0078D4, 0xFF6366F1, 0xFFA855F7, 0xFFEC4899
    };

    private static final Tool[] RAIL_TOOLS = {
            Tool.BRUSH, Tool.MARKER, Tool.ERASER, Tool.BUCKET,
            Tool.LINE, Tool.RECT, Tool.ROUND_RECT, Tool.CIRCLE, Tool.TRIANGLE, Tool.STAR
    };

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1280);
        int vh = Integer.getInteger("lvjb.demo.height", 720);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "Paint — lvjb Vector Canvas");

        try {
            PaintStore paint = new PaintStore();
            StateStore renderStore = new StateStore();
            EventDispatcher dispatcher = new EventDispatcher();
            final Host[] hostRef = new Host[1];

            try (HostPump pump = new HostPump(renderStore, dispatcher, () -> {
                UiState s = paint.ui().get();
                Theme t = s.darkMode ? PAINT_DARK : PAINT_LIGHT;

                int liveW = hostRef[0] != null ? hostRef[0].viewportWidth().get() : 0;
                int liveH = hostRef[0] != null ? hostRef[0].viewportHeight().get() : 0;
                int curW = liveW > 0 ? liveW : vw;
                int curH = liveH > 0 ? liveH : vh;

                int workW = Math.max(240, curW - RAIL_W);
                int workH = Math.max(180, curH - TOP_H - DOCK_H);
                int artW = Math.max(220, Math.min(1040, workW - 36));
                int artH = Math.max(160, Math.min(560, workH - 28));
                int localX = (workW - artW) / 2;
                int localY = (workH - artH) / 2;
                int originX = RAIL_W + localX;
                int originY = TOP_H + localY;

                return ThemeScope.provide(t, () ->
                        Scaffold.builder()
                                .background(canvasBackdrop(t))
                                .topBar(topBar(s, paint, t, artW, artH))
                                .sideBar(toolRail(s, paint, t))
                                .body(workspace(paint, t, originX, originY, localX, localY, artW, artH))
                                .bottomBar(bottomDock(s, paint, t))
                                .snackbar(SnackbarHost.host(paint.snackbar))
                                .dialog(DialogHost.show(s.confirmClearOpen,
                                        DialogHost.DEFAULT_SCRIM_ARGB, 0,
                                        paint::dismissClear, paint::confirmClear,
                                        () -> DialogHost.card(380,
                                                El.label().text("Clear Canvas?").textColor(t.text).fontSize(18),
                                                El.label().text("Remove all vector strokes and reset background to white? You can still Undo.")
                                                        .textColor(muted(t)).fillMaxWidth(),
                                                El.row(10).fillMaxWidth().wrapContentHeight()
                                                        .mainAlign(LvFlexAlign.ALIGN_END)
                                                        .bgColor(0x00000000).borderWidth(0).padAll(0)
                                                        .children(
                                                                touchBtn("Cancel", false, false, 40, t, paint::dismissClear),
                                                                touchBtn("Clear", true, false, 40, t, paint::confirmClear)))))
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
        System.out.println("EXAMPLE OK: Win11PaintApp (Touch Fluent UI, Vector CanvasEl, Gradients, Shapes, Undo/Redo)");
    }

    // --- Top Touch Command Bar (54px) ----------------------------------------

    private static El topBar(UiState s, PaintStore store, Theme t, int artW, int artH) {
        return El.column(0).key("paint-topbar")
                .fillMaxWidth().height(TOP_H).padAll(0).radius(0).borderWidth(0)
                .bgColor(surface(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(10).fillMaxWidth().height(TOP_H - 1).pad(0, 14).radius(0).borderWidth(0)
                                .bgColor(surface(t))
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .scrollable(false).scrollbarMode(0)
                                .children(
                                        El.box().size(28).radius(7).borderWidth(0).bgColor(t.accent).clickable(false)
                                                .children(El.label().text("P").fontSize(14).textColor(0xFFFFFFFF).align(LvAlign.CENTER)),
                                        El.label().text("Paint").textColor(t.text).fontSize(18),
                                        vSep(border(t), 24),
                                        touchBtn("Undo", false, !s.canUndo, 38, t, store::undo),
                                        touchBtn("Redo", false, !s.canRedo, 38, t, store::redo),
                                        vSep(border(t), 24),
                                        touchBtn("Gallery", false, false, 38, t, () -> store.loadSampleArtwork(artW, artH)),
                                        touchBtn("Grid", s.showGrid, false, 38, t, store::toggleGrid),
                                        touchBtn(s.darkMode ? "Light" : "Dark", false, false, 38, t, store::toggleDarkMode),
                                        touchBtn("Clear", false, false, 38, t, store::requestClear),
                                        El.spacer().height(1),
                                        El.scope(() -> {
                                            int[] pt = store.cursorPos().get();
                                            String txt = pt[0] >= 0 ? (pt[0] + ", " + pt[1] + " px") : (artW + " x " + artH);
                                            return El.label().text(txt).fontSize(12).textColor(muted(t)).width(104);
                                        }),
                                        El.label().text(s.shapeCount + " vec").fontSize(12).textColor(muted(t))),
                        El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(border(t)));
    }

    // --- Left Touch Tool Rail (86px wide, 46px tall touch buttons) -----------

    private static El toolRail(UiState s, PaintStore store, Theme t) {
        El[] btns = new El[RAIL_TOOLS.length];
        for (int i = 0; i < RAIL_TOOLS.length; i++) {
            Tool tool = RAIL_TOOLS[i];
            boolean sel = s.activeTool == tool;
            btns[i] = El.box().key("tool-" + tool.name())
                    .fillMaxWidth().height(46).padAll(0).radius(8)
                    .bgColor(sel ? t.accent : subtle(t))
                    .borderWidth(sel ? 0 : 1).borderColor(border(t))
                    .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.selectTool(tool))
                    .children(El.label().text(tool.label).fontSize(14)
                            .textColor(sel ? 0xFFFFFFFF : t.text).align(LvAlign.CENTER));
        }

        return El.row(0).key("paint-rail")
                .width(RAIL_W).fillMaxHeight().padAll(0).radius(0).borderWidth(0)
                .bgColor(surface(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.column(6).flexGrow(1).fillMaxHeight().pad(10, 8).radius(0).borderWidth(0)
                                .bgColor(surface(t))
                                .scrollable(true)
                                .children(btns),
                        El.box().width(1).fillMaxHeight().padAll(0).borderWidth(0).bgColor(border(t)));
    }

    // --- Center Artboard Workspace -------------------------------------------

    private static El workspace(PaintStore store, Theme t,
                                int originX, int originY, int localX, int localY,
                                int artW, int artH) {
        El artboardFrame = El.box().key("paint-artboard")
                .x(localX).y(localY).size(artW, artH)
                .padAll(0).radius(0)
                .bgColor(0xFFFFFFFF)
                .borderWidth(0)
                .shadow(24, 0, 6, 0, 0xFF000000, 75)
                .scrollable(false).scrollbarMode(0)
                .children(PaintCanvasView.create(store, originX, originY, artW, artH).element());

        return El.stack().key("paint-workspace")
                .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                .bgColor(canvasBackdrop(t))
                .scrollable(false).scrollbarMode(0)
                .children(artboardFrame);
    }

    // --- Bottom Touch Style & Color Dock (68px) ------------------------------

    private static El bottomDock(UiState s, PaintStore store, Theme t) {
        // Touch-sized brush width circles (38x42px hitboxes)
        El[] sizeBtns = new El[PaintStore.BRUSH_SIZES.length];
        for (int i = 0; i < PaintStore.BRUSH_SIZES.length; i++) {
            float px = PaintStore.BRUSH_SIZES[i];
            boolean sel = Math.abs(s.brushSize - px) < 0.1f;
            int dot = Math.max(6, Math.min(20, Math.round(px * 0.85f)));
            sizeBtns[i] = El.box().key("sz-" + (int) px)
                    .size(38, 42).padAll(0).radius(8)
                    .bgColor(sel ? t.accent : subtle(t))
                    .borderWidth(1).borderColor(sel ? t.accent : border(t))
                    .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.selectBrushSize(px))
                    .children(El.box().size(dot).radius(dot / 2).borderWidth(0)
                            .bgColor(sel ? 0xFFFFFFFF : t.text).align(LvAlign.CENTER).clickable(false));
        }

        // Large 34px touch color swatches
        El[] swatches = new El[TOUCH_PALETTE.length];
        for (int i = 0; i < TOUCH_PALETTE.length; i++) {
            int argb = TOUCH_PALETTE[i];
            boolean sel = (s.editingSecondary ? s.secondaryColor : s.primaryColor) == argb;
            swatches[i] = El.box().key("col-" + i)
                    .size(34, 34).padAll(0).radius(17)
                    .bgColor(argb)
                    .borderWidth(sel ? 3 : 1)
                    .borderColor(sel ? t.accent : border(t))
                    .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.pickColor(argb));
        }

        return El.column(0).key("paint-dock")
                .fillMaxWidth().height(DOCK_H).padAll(0).radius(0).borderWidth(0)
                .bgColor(surface(t))
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(border(t)),
                        El.row(10).fillMaxWidth().height(DOCK_H - 1).pad(0, 14).radius(0).borderWidth(0)
                                .bgColor(surface(t))
                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                .scrollable(true).scrollMode(3).scrollbarMode(0)
                                .children(
                                        El.row(6).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                                .children(sizeBtns),
                                        vSep(border(t), 34),
                                        touchBtn(s.fillStyle.label, true, false, 42, t, store::cycleFillStyle),
                                        touchBtn(s.dashed ? "Dashed" : "Solid", s.dashed, false, 42, t, store::toggleDashed),
                                        vSep(border(t), 34),
                                        colorSlot("C1", s.primaryColor, !s.editingSecondary, t, () -> store.selectColorSlot(false)),
                                        colorSlot("C2", s.secondaryColor, s.editingSecondary, t, () -> store.selectColorSlot(true)),
                                        El.row(6).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                                                .children(swatches)));
    }

    private static El colorSlot(String label, int argb, boolean active, Theme t, El.Handler onClick) {
        return El.row(6).size(62, 42).pad(0, 8).radius(8)
                .bgColor(active ? subtle(t) : 0x00000000)
                .borderWidth(active ? 2 : 1)
                .borderColor(active ? t.accent : border(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().size(22).radius(11).bgColor(argb).borderWidth(1).borderColor(border(t)).clickable(false),
                        El.label().text(label).fontSize(12).textColor(t.text));
    }

    private static El touchBtn(String label, boolean active, boolean disabled, int h, Theme t, El.Handler onClick) {
        return El.row(0).wrapContentWidth().height(h).pad(0, 14).radius(8)
                .bgColor(active ? t.accent : subtle(t))
                .borderWidth(1).borderColor(active ? t.accent : border(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .disabled(disabled).opa(disabled ? 110 : 255)
                .pressedOpa(190).clickable(!disabled).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(label).fontSize(14)
                        .textColor(active ? 0xFFFFFFFF : t.text));
    }

    private static El vSep(int color, int h) {
        return El.box().size(1, h).padAll(0).borderWidth(0).bgColor(color).clickable(false);
    }

    private static boolean isDark(Theme t) { return t == PAINT_DARK; }
    private static int surface(Theme t) { return isDark(t) ? 0xFF2B2B30 : 0xFFFFFFFF; }
    private static int subtle(Theme t) { return isDark(t) ? 0xFF383840 : 0xFFF2F2F5; }
    private static int border(Theme t) { return isDark(t) ? 0xFF44444E : 0xFFDCDCE2; }
    private static int muted(Theme t) { return isDark(t) ? 0xFFA8A8B4 : 0xFF60606A; }
    private static int canvasBackdrop(Theme t) { return isDark(t) ? 0xFF141418 : 0xFFE2E5EA; }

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
