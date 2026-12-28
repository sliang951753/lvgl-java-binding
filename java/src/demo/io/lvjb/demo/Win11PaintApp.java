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
 * Windows 11 Fluent Paint — interactive vector drawing application showcasing
 * {@code lvjb}'s {@link io.lvjb.ui.CanvasEl} ({@code staticLayer} +
 * {@code dynamicLayer} 动静分离, C4b draw-phase 60fps fast path with zero root
 * reconciles while drawing), {@link io.lvjb.ui.draw.DrawScope} (freehand paths,
 * translucent marker, lines, rects, circles, triangles, 5-point stars, linear &amp;
 * radial gradients, dashed strokes), plus {@link Scaffold}, {@link DialogHost},
 * and {@link SnackbarHost}.
 */
public final class Win11PaintApp {

    private static final int RIBBON_H = 104;
    private static final int STATUS_H = 28;

    private static final Theme PAINT_LIGHT = new Theme("paint-light", 0xFFF3F3F3, 0xFF1A1A1F, 0xFF0078D4);
    private static final Theme PAINT_DARK  = new Theme("paint-dark",  0xFF202024, 0xFFF2F2F7, 0xFF60CDFF);

    private static final Tool[] DRAW_TOOLS = { Tool.BRUSH, Tool.MARKER, Tool.ERASER, Tool.BUCKET };
    private static final Tool[] SHAPE_TOOLS = { Tool.LINE, Tool.RECT, Tool.ROUND_RECT, Tool.CIRCLE, Tool.TRIANGLE, Tool.STAR };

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

                int workH = Math.max(200, curH - RIBBON_H - STATUS_H);
                int artW = Math.max(320, Math.min(980, curW - 48));
                int artH = Math.max(180, Math.min(540, workH - 32));
                int originX = (curW - artW) / 2;
                int localY = (workH - artH) / 2;
                int originY = RIBBON_H + localY;

                return ThemeScope.provide(t, () ->
                        Scaffold.builder()
                                .background(canvasBackdrop(t))
                                .topBar(ribbon(s, paint, t, artW, artH))
                                .body(workspace(paint, t, originX, originY, localY, artW, artH))
                                .bottomBar(statusBar(s, paint, t, artW, artH))
                                .snackbar(SnackbarHost.host(paint.snackbar))
                                .dialog(DialogHost.show(s.confirmClearOpen,
                                        DialogHost.DEFAULT_SCRIM_ARGB, 0,
                                        paint::dismissClear, paint::confirmClear,
                                        () -> DialogHost.card(360,
                                                El.label().text("Clear Canvas?").textColor(t.text).fontSize(18),
                                                El.label().text("Remove all vector strokes and reset background to white? (You can still Undo.)")
                                                        .textColor(muted(t)).fillMaxWidth(),
                                                El.row(8).fillMaxWidth().wrapContentHeight()
                                                        .mainAlign(LvFlexAlign.ALIGN_END)
                                                        .bgColor(0x00000000).borderWidth(0).padAll(0)
                                                        .children(
                                                                actionBtn("Cancel", false, t, paint::dismissClear),
                                                                actionBtn("Clear", true, t, paint::confirmClear)))))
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
        System.out.println("EXAMPLE OK: Win11PaintApp (Vector CanvasEl, static/dynamic layers, Gradients, Shapes, Undo/Redo)");
    }

    // --- Fluent 2 Top Ribbon (104px) -----------------------------------------

    private static El ribbon(UiState s, PaintStore store, Theme t, int artW, int artH) {
        int barBg = surface(t);
        int divCol = border(t);

        // Row 1 (36px): Title + Quick Actions
        El topRow = El.row(8)
                .fillMaxWidth().height(36).pad(4, 12).radius(0).borderWidth(0)
                .bgColor(barBg)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.box().size(18, 18).radius(4).borderWidth(0).bgColor(t.accent).clickable(false),
                        El.label().text("Paint").textColor(t.text).fontSize(16),
                        El.spacer().height(1),
                        pillBtn("Undo", false, !s.canUndo, t, store::undo),
                        pillBtn("Redo", false, !s.canRedo, t, store::redo),
                        vSep(divCol, 18),
                        pillBtn("Gallery", false, false, t, () -> store.loadSampleArtwork(artW, artH)),
                        pillBtn("Grid", s.showGrid, false, t, store::toggleGrid),
                        pillBtn(s.darkMode ? "Light" : "Dark", false, false, t, store::toggleDarkMode),
                        pillBtn("Clear", false, false, t, store::requestClear));

        // Row 2 (67px): Tools | Shapes | Style | Colors
        El toolsGroup = toolGrid("Tools", DRAW_TOOLS, 2, s, store, t);
        El shapesGroup = toolGrid("Shapes", SHAPE_TOOLS, 3, s, store, t);
        El styleGroup = styleControls(s, store, t);
        El colorGroup = colorPalette(s, store, t);

        El toolsRow = El.row(10)
                .fillMaxWidth().height(67).pad(4, 12).radius(0).borderWidth(0)
                .bgColor(barBg)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        toolsGroup, vSep(divCol, 48),
                        shapesGroup, vSep(divCol, 48),
                        styleGroup, vSep(divCol, 48),
                        colorGroup);

        return El.column(0).key("paint-ribbon")
                .fillMaxWidth().height(RIBBON_H).padAll(0).radius(0).borderWidth(0)
                .bgColor(barBg)
                .scrollable(false).scrollbarMode(0)
                .children(
                        topRow,
                        El.box().fillMaxWidth().height(1).bgColor(divCol).borderWidth(0).padAll(0),
                        toolsRow,
                        El.box().fillMaxWidth().height(1).bgColor(divCol).borderWidth(0).padAll(0));
    }

    private static El toolGrid(String title, Tool[] tools, int perRow,
                               UiState s, PaintStore store, Theme t) {
        El[] r1 = new El[perRow];
        El[] r2 = new El[tools.length - perRow];
        for (int i = 0; i < tools.length; i++) {
            Tool tool = tools[i];
            boolean sel = s.activeTool == tool;
            El btn = El.box().key("tool-" + tool.name())
                    .size(58, 24).padAll(0).radius(5)
                    .bgColor(sel ? t.accent : subtle(t))
                    .borderWidth(1).borderColor(sel ? t.accent : border(t))
                    .pressedOpa(200).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.selectTool(tool))
                    .children(El.label().text(tool.label).fontSize(12)
                            .textColor(sel ? 0xFFFFFFFF : t.text).align(LvAlign.CENTER));
            if (i < perRow) r1[i] = btn;
            else r2[i - perRow] = btn;
        }
        return El.column(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000).children(r1),
                        El.row(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000).children(r2));
    }

    private static El styleControls(UiState s, PaintStore store, Theme t) {
        El[] sizeBtns = new El[PaintStore.BRUSH_SIZES.length];
        for (int i = 0; i < PaintStore.BRUSH_SIZES.length; i++) {
            float px = PaintStore.BRUSH_SIZES[i];
            boolean sel = Math.abs(s.brushSize - px) < 0.1f;
            int dot = Math.max(4, Math.min(16, Math.round(px * 0.75f)));
            sizeBtns[i] = El.box().key("sz-" + (int) px)
                    .size(26, 24).padAll(0).radius(5)
                    .bgColor(sel ? t.accent : subtle(t))
                    .borderWidth(1).borderColor(sel ? t.accent : border(t))
                    .pressedOpa(200).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.selectBrushSize(px))
                    .children(El.box().size(dot).radius(dot / 2).borderWidth(0)
                            .bgColor(sel ? 0xFFFFFFFF : t.text).align(LvAlign.CENTER).clickable(false));
        }

        return El.column(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(sizeBtns),
                        El.row(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .children(
                                        pillBtn(s.fillStyle.label, true, false, t, store::cycleFillStyle).key("btn-fill"),
                                        pillBtn(s.dashed ? "Dashed" : "Solid", s.dashed, false, t, store::toggleDashed).key("btn-dash")));
    }

    private static El colorPalette(UiState s, PaintStore store, Theme t) {
        // Active Color 1 & Color 2 preview chips
        El slot1 = colorSlot("C1", s.primaryColor, !s.editingSecondary, t, () -> store.selectColorSlot(false));
        El slot2 = colorSlot("C2", s.secondaryColor, s.editingSecondary, t, () -> store.selectColorSlot(true));

        El[] row1 = new El[10];
        El[] row2 = new El[10];
        for (int i = 0; i < 20; i++) {
            int argb = PaintStore.PALETTE[i];
            boolean sel = (s.editingSecondary ? s.secondaryColor : s.primaryColor) == argb;
            El sw = El.box().key("col-" + i)
                    .size(22, 22).padAll(0).radius(11)
                    .bgColor(argb)
                    .borderWidth(sel ? 2 : 1)
                    .borderColor(sel ? t.accent : border(t))
                    .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                    .onClicked(() -> store.pickColor(argb));
            if (i < 10) row1[i] = sw;
            else row2[i - 10] = sw;
        }

        El grid = El.column(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.row(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000).children(row1),
                        El.row(4).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000).children(row2));

        return El.row(8).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(slot1, slot2, grid);
    }

    private static El colorSlot(String label, int argb, boolean active, Theme t, El.Handler onClick) {
        return El.column(2).size(36, 52).padAll(4).radius(6)
                .bgColor(active ? subtle(t) : 0x00000000)
                .borderWidth(active ? 2 : 1)
                .borderColor(active ? t.accent : border(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(200).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(
                        El.box().size(22).radius(11).bgColor(argb).borderWidth(1).borderColor(border(t)).clickable(false),
                        El.label().text(label).fontSize(12).textColor(t.text));
    }

    // --- Center Artboard Workspace -------------------------------------------

    private static El workspace(PaintStore store, Theme t,
                                int originX, int originY, int localY, int artW, int artH) {
        El artboardFrame = El.box().key("paint-artboard")
                .x(originX).y(localY).size(artW, artH)
                .padAll(0).radius(4)
                .bgColor(0xFFFFFFFF)
                .borderWidth(1).borderColor(border(t))
                .shadow(24, 0, 6, 0, 0xFF000000, 70)
                .scrollable(false).scrollbarMode(0)
                .children(PaintCanvasView.create(store, originX, originY, artW, artH).element());

        return El.stack().key("paint-workspace")
                .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                .bgColor(canvasBackdrop(t))
                .scrollable(false).scrollbarMode(0)
                .children(artboardFrame);
    }

    // --- Bottom Status Bar (28px, isolated cursor scope) ---------------------

    private static El statusBar(UiState s, PaintStore store, Theme t, int artW, int artH) {
        return El.row(16).key("paint-status")
                .fillMaxWidth().height(STATUS_H).pad(4, 14).radius(0).borderWidth(0)
                .bgColor(surface(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        El.scope(() -> {
                            int[] pt = store.cursorPos().get();
                            String txt = pt[0] >= 0 ? (pt[0] + ", " + pt[1] + " px") : "Ready";
                            return El.label().text(txt).fontSize(12).textColor(muted(t)).width(110);
                        }),
                        El.label().text("Canvas: " + artW + " x " + artH + " px").fontSize(12).textColor(muted(t)),
                        El.label().text("Tool: " + s.activeTool.label + " (" + (int) s.brushSize + "px)").fontSize(12).textColor(muted(t)),
                        El.spacer().height(1),
                        El.label().text("Vectors: " + s.shapeCount).fontSize(12).textColor(muted(t)));
    }

    // --- Small UI helpers ----------------------------------------------------

    private static El pillBtn(String label, boolean active, boolean disabled, Theme t, El.Handler onClick) {
        return El.box().wrapContentWidth().height(24).pad(0, 10).radius(5)
                .bgColor(active ? t.accent : subtle(t))
                .borderWidth(1).borderColor(active ? t.accent : border(t))
                .disabled(disabled).opa(disabled ? 110 : 255)
                .pressedOpa(200).clickable(!disabled).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(label).fontSize(12)
                        .textColor(active ? 0xFFFFFFFF : t.text).align(LvAlign.CENTER));
    }

    private static El actionBtn(String label, boolean primary, Theme t, El.Handler onClick) {
        return El.box().wrapContentWidth().height(32).pad(0, 16).radius(6)
                .bgColor(primary ? t.accent : subtle(t))
                .borderWidth(1).borderColor(primary ? t.accent : border(t))
                .pressedOpa(200).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(El.label().text(label).fontSize(14)
                        .textColor(primary ? 0xFFFFFFFF : t.text).align(LvAlign.CENTER));
    }

    private static El vSep(int color, int h) {
        return El.box().size(1, h).padAll(0).borderWidth(0).bgColor(color).clickable(false);
    }

    private static boolean isDark(Theme t) { return t == PAINT_DARK; }
    private static int surface(Theme t) { return isDark(t) ? 0xFF2B2B30 : 0xFFFFFFFF; }
    private static int subtle(Theme t) { return isDark(t) ? 0xFF383840 : 0xFFF2F2F5; }
    private static int border(Theme t) { return isDark(t) ? 0xFF44444E : 0xFFDCDCE2; }
    private static int muted(Theme t) { return isDark(t) ? 0xFFA8A8B4 : 0xFF60606A; }
    private static int canvasBackdrop(Theme t) { return isDark(t) ? 0xFF1A1A1E : 0xFFE6E8EC; }

    // --- Opt-in CI selftest (DEMO_SELFTEST=1) --------------------------------

    private static void runSelfTest(HostPump pump, PaintStore store) {
        if (pump.host().node("paint-canvas") == null
                || pump.host().node("paint-ribbon") == null
                || pump.host().node("paint-status") == null) {
            throw new AssertionError("Paint canvas, ribbon, and status bar must mount");
        }

        // 1) Draw-phase fast path: live brush drag must trigger 0 root reconciles!
        int rootsBefore = pump.host().renderCount();
        store.onPointerMove(100, 100, 960, 540);
        pump.tick();
        store.onPointerMove(140, 130, 960, 540);
        pump.tick();
        store.onPointerMove(180, 120, 960, 540);
        pump.tick();
        if (pump.host().renderCount() != rootsBefore) {
            throw new AssertionError("Live canvas drawing must stay in C4b draw-phase (0 root renders)");
        }
        store.onPointerRelease();
        pump.tick();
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
