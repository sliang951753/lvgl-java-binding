package io.lvjb.demo;

import io.lvjb.demo.paint.PaintCanvasView;
import io.lvjb.demo.paint.PaintInspector;
import io.lvjb.demo.paint.PaintModel.BlendMode;
import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.GalleryPreset;
import io.lvjb.demo.paint.PaintModel.PatternType;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.StrokeStyle;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.demo.paint.PaintOverlays;
import io.lvjb.demo.paint.PaintOverlays.Anchors;
import io.lvjb.demo.paint.PaintStore;
import io.lvjb.demo.paint.PaintStore.ActivePopover;
import io.lvjb.demo.paint.PaintStore.UiState;
import io.lvjb.demo.paint.PaintTheme;
import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.Scaffold;
import io.lvjb.ui.SnackbarHost;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import static io.lvjb.demo.paint.PaintOverlays.*;
import static io.lvjb.demo.paint.PaintTheme.*;

/**
 * Paint Vector Studio V2 — Microsoft Fluent Design 2 3-column vector editor
 * built on {@code io.lvjb.ui}.
 *
 * <p>Implements all 13 V2 specification areas:
 * Top Command Bar (#1-#2), Layered Left Tool Rail (#3-#4) + 13-Primitive Shapes &amp;
 * Curves Drawer (#6), Direct Manipulation Canvas with 8 resize handles + top rotation
 * handle &amp; live angle badge (#7), Floating Zoom Capsule (#8), and collapsible
 * 260px Right Inspector (#9-#13) with Transform, Appearance (Opacity/Blend),
 * Fill + 5 Vector Patterns, Stroke, and contextual Typography.
 */
public final class Win11PaintApp {

    private static final Tool[] NAV_TOOLS = { Tool.SELECT, Tool.HAND };
    private static final Tool[] DRAW_TOOLS = {
            Tool.BRUSH, Tool.MARKER, Tool.ERASER, Tool.BUCKET, Tool.TEXT
    };

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1280);
        int vh = Integer.getInteger("lvjb.demo.height", 720);

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "Paint Vector Studio");

        try {
            PaintTheme.initFonts();

            PaintStore paint = new PaintStore();
            Anchors anchors = new Anchors();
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

                int workRight = s.inspectorOpen ? (curW - INSPECTOR_W) : curW;
                int workW = Math.max(240, workRight - RAIL_W);
                int workH = Math.max(200, curH - TOP_H);

                float zoom = s.zoomPct / 100f;
                int visW = Math.max(80, Math.round(s.canvasW * zoom));
                int visH = Math.max(60, Math.round(s.canvasH * zoom));
                int localX = (workW - visW) / 2 + s.panX;
                int localY = (workH - visH) / 2 + s.panY;
                int originX = RAIL_W + localX;
                int originY = TOP_H + localY;

                El centerAndInspector = El.row(0)
                        .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                        .bgColor(backdrop(t))
                        .scrollable(false).scrollbarMode(0)
                        .children(
                                workspace(s, paint, t, anchors, originX, originY, localX, localY,
                                        visW, visH, zoom, workW, workH).flexGrow(1),
                                PaintInspector.render(s, paint, t, anchors));

                return ThemeScope.provide(t, () ->
                        Scaffold.builder()
                                .background(backdrop(t))
                                .topBar(topBar(s, paint, t, anchors))
                                .sideBar(toolRail(s, paint, t, anchors))
                                .body(centerAndInspector)
                                .snackbar(SnackbarHost.host(paint.snackbar, LvAlign.TOP_MID, TOP_H + 10))
                                .dialog(PaintOverlays.render(s, paint, t, anchors))
                                .build());
            }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
                hostRef[0] = pump.host();
                paint.attachPump(pump);
                pump.tick();

                if (selftest) {
                    runSelfTest(pump, paint);
                }

                System.out.println("WIN11 PAINT V2 RUNNING (" + vw + "x" + vh + ")");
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
        System.out.println("EXAMPLE OK: Win11PaintApp (Fluent 2 Vector Studio V2)");
    }

    // --- #1-#2 Top Command Bar (48px) ----------------------------------------

    private static El topBar(UiState s, PaintStore store, Theme t, Anchors anchors) {
        El brand = El.row(8).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .children(
                        icon(IC_PALETTE, 20, t.accent),
                        boldText("Paint Vector Studio", 14, t.text));

        // Contextual Duplicate / Delete when an element is selected
        El dupBtn = s.selectedIndex >= 0
                ? iconBtn(IC_COPY, false, false, 32, 32, t, store::duplicateSelectedShape) : null;
        El delBtn = s.selectedIndex >= 0
                ? El.row(5).wrapContentWidth().height(32).padAll(0).padHorizontal(10).radius(5)
                        .bgColor(dangerCol(t)).borderWidth(1).borderColor(dangerCol(t))
                        .mainAlign(LvFlexAlign.ALIGN_CENTER)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                        .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                        .onClicked(store::deleteSelectedShape)
                        .children(icon(IC_TRASH, 12, 0xFFFFFFFF), text("Delete", 12, 0xFFFFFFFF))
                : null;

        // #2 Clickable Canvas Info Pill -> Resize Canvas Flyout
        boolean resizeOpen = s.popover == ActivePopover.RESIZE_FLYOUT;
        El infoPill = El.row(8)
                .wrapContentWidth().height(30)
                .padAll(0).padHorizontal(12).radius(15)
                .bgColor(resizeOpen ? activeTint(t) : cardBg(t))
                .borderWidth(1).borderColor(resizeOpen ? t.accent : borderCol(t))
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                .ref(n -> anchors.infoPill = n)
                .onClicked(() -> store.togglePopover(ActivePopover.RESIZE_FLYOUT))
                .children(
                        El.scope(() -> {
                            int[] pt = store.cursorPos().get();
                            String coord = pt[0] >= 0
                                    ? (pt[0] + ", " + pt[1] + " px")
                                    : (s.canvasW + " \u00D7 " + s.canvasH);
                            return text(coord, 12, mutedText(t));
                        }),
                        vSep(dividerCol(t), 12),
                        boldText(s.shapeCount + " obj", 12, t.text));

        // #2 Theme toggle switch (pill style matching clean_design_v2.png)
        El themeSwitch = El.box().size(42, 24).padAll(0).radius(12)
                .bgColor(s.darkMode ? t.accent : subtleBg(t))
                .borderWidth(1).borderColor(s.darkMode ? t.accent : borderCol(t))
                .pressedOpa(190).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(store::toggleDarkMode)
                .children(El.box().size(18).radius(9).padAll(0).borderWidth(0)
                        .bgColor(s.darkMode ? onAccent(t) : cardBg(t))
                        .align(s.darkMode ? LvAlign.LEFT_MID : LvAlign.RIGHT_MID)
                        .x(s.darkMode ? 3 : -3)
                        .clickable(false)
                        .children(icon(s.darkMode ? IC_SUN : IC_MOON, 11, s.darkMode ? t.accent : t.text)
                                .align(LvAlign.CENTER)));

        return El.column(0).key("paint-topbar")
                .fillMaxWidth().height(TOP_H).padAll(0).radius(0).borderWidth(0)
                .bgColor(chromeBg(t)).scrollable(false).scrollbarMode(0)
                .children(
                        El.row(8).fillMaxWidth().height(TOP_H - 1)
                                .padAll(0).padHorizontal(12).radius(0).borderWidth(0)
                                .bgColor(chromeBg(t))
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .scrollable(false).scrollbarMode(0)
                                .children(
                                        brand,
                                        vSep(dividerCol(t), 22),
                                        iconBtn(IC_UNDO, false, !s.canUndo, 32, 32, t, store::undo),
                                        iconBtn(IC_REDO, false, !s.canRedo, 32, 32, t, store::redo),
                                        vSep(dividerCol(t), 22),
                                        topPill(IC_GALLERY, "Gallery", s.popover == ActivePopover.GALLERY_MODAL,
                                                false, 32, t, () -> store.togglePopover(ActivePopover.GALLERY_MODAL)),
                                        topPill(IC_GRID, "Grid", s.showGrid, false, 32, t, store::toggleGrid),
                                        topPill(IC_TRASH, "Clear", false, false, 32, t, store::requestClear),
                                        dupBtn,
                                        delBtn,
                                        El.spacer().height(1).bgColor(0x00000000).borderWidth(0).padAll(0).clickable(false),
                                        infoPill,
                                        themeSwitch),
                        El.box().fillMaxWidth().height(1).padAll(0).borderWidth(0).bgColor(dividerCol(t)));
    }

    // --- #3-#4 Left Layered Tool Rail (64px) + Curves/Shapes Drawer Triggers -

    private static El toolRail(UiState s, PaintStore store, Theme t, Anchors anchors) {
        El[] navTiles = new El[NAV_TOOLS.length];
        for (int i = 0; i < NAV_TOOLS.length; i++) {
            navTiles[i] = toolTile(NAV_TOOLS[i], !s.eyedropperActive && s.activeTool == NAV_TOOLS[i], store, t);
        }
        El[] drawTiles = new El[DRAW_TOOLS.length];
        for (int i = 0; i < DRAW_TOOLS.length; i++) {
            drawTiles[i] = toolTile(DRAW_TOOLS[i], !s.eyedropperActive && s.activeTool == DRAW_TOOLS[i], store, t);
        }

        boolean curvesOpen = s.popover == ActivePopover.CURVES_DRAWER;
        boolean shapesOpen = s.popover == ActivePopover.SHAPES_DRAWER;
        boolean curveActive = !s.eyedropperActive && s.activeTool.isCurve();
        boolean shapeActive = !s.eyedropperActive && s.activeTool.isShape();

        El curvesTrigger = drawerTriggerTile("Curves", IC_BEZIER, curveActive || curvesOpen,
                s.activeTool.isCurve() ? s.activeTool : null, ActivePopover.CURVES_DRAWER, store, t)
                .ref(n -> anchors.curvesBtn = n);
        El shapesTrigger = drawerTriggerTile("Shapes", IC_SHAPES, shapeActive || shapesOpen,
                s.activeTool.isShape() ? s.activeTool : null, ActivePopover.SHAPES_DRAWER, store, t)
                .ref(n -> anchors.shapesBtn = n);

        El railContent = El.column(4)
                .flexGrow(1).fillMaxHeight()
                .padAll(0).pad(6, 5).radius(0).borderWidth(0)
                .bgColor(chromeBg(t))
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(true).scrollbarMode(0)
                .children(
                        El.column(2).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).children(navTiles),
                        El.box().width(36).height(1).padAll(0).borderWidth(0).bgColor(dividerCol(t)),
                        El.column(2).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).children(drawTiles),
                        El.box().width(36).height(1).padAll(0).borderWidth(0).bgColor(dividerCol(t)),
                        El.column(2).fillMaxWidth().wrapContentHeight().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).children(curvesTrigger, shapesTrigger));

        return El.row(0).key("paint-rail")
                .width(RAIL_W).fillMaxHeight().padAll(0).radius(0).borderWidth(0)
                .bgColor(chromeBg(t)).scrollable(false).scrollbarMode(0)
                .children(
                        railContent,
                        El.box().width(1).fillMaxHeight().padAll(0).borderWidth(0).bgColor(dividerCol(t)));
    }

    private static El toolTile(Tool tool, boolean selected, PaintStore store, Theme t) {
        int bg = selected ? activeTint(t) : 0x00000000;
        int iconCol = selected ? t.accent : t.text;
        int lblCol = selected ? t.accent : mutedText(t);

        El indicator = El.box()
                .size(selected ? 3 : 0, 16).padAll(0).radius(2).borderWidth(0)
                .bgColor(t.accent).align(LvAlign.LEFT_MID).x(2).clickable(false);

        El inner = El.column(3)
                .fillMaxSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .clickable(false).scrollable(false).scrollbarMode(0)
                .children(toolGlyph(tool, iconCol), text(tool.label, 10, lblCol));

        return El.stack().key("tool-" + tool.name())
                .fillMaxWidth().height(48).padAll(0).radius(6)
                .bgColor(bg).borderWidth(0)
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(() -> store.selectTool(tool))
                .children(inner, indicator);
    }

    private static El drawerTriggerTile(String label, String fallbackGlyph, boolean active,
                                        Tool activePrimitive, ActivePopover targetPopover, PaintStore store, Theme t) {
        int bg = active ? activeTint(t) : 0x00000000;
        int iconCol = active ? t.accent : t.text;
        int lblCol = active ? t.accent : mutedText(t);

        El glyph = activePrimitive != null
                ? primitiveIcon(activePrimitive, iconCol, 18)
                : icon(fallbackGlyph, 15, iconCol);

        El indicator = El.box()
                .size(active ? 3 : 0, 16).padAll(0).radius(2).borderWidth(0)
                .bgColor(t.accent).align(LvAlign.LEFT_MID).x(2).clickable(false);

        El inner = El.column(3)
                .fillMaxSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .clickable(false).scrollable(false).scrollbarMode(0)
                .children(
                        glyph,
                        El.row(2).wrapContentSize().padAll(0).borderWidth(0).bgColor(0x00000000)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).clickable(false)
                                .children(text(label, 10, lblCol), icon(IC_CHEVRON_DN, 7, lblCol)));

        return El.stack().key("drawer-" + label)
                .fillMaxWidth().height(48).padAll(0).radius(6)
                .bgColor(bg).borderWidth(0)
                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                .onClicked(() -> store.togglePopover(targetPopover))
                .children(inner, indicator);
    }

    // --- #7-#8 Center Workspace + Zoom Capsule + Collapsed Inspector Reopen --

    private static El workspace(UiState s, PaintStore store, Theme t, Anchors anchors,
                                int originX, int originY, int localX, int localY,
                                int visW, int visH, float zoom, int workW, int workH) {
        El artboardFrame = El.box().key("paint-artboard")
                .x(localX).y(localY).size(visW, visH)
                .padAll(0).radius(4).borderWidth(0)
                .bgColor(0xFFFFFFFF)
                .shadow(18, 0, 4, 0, 0xFF000000, isDark(t) ? 130 : 28)
                .scrollable(false).scrollbarMode(0)
                .children(PaintCanvasView.create(store, originX, originY,
                        s.canvasW, s.canvasH, visW, visH, zoom).element());

        // #8 Floating Zoom Capsule (bottom-right of workspace, matching clean_design_v2.png)
        boolean atMin = s.zoomPct <= PaintStore.ZOOM_STEPS[0];
        boolean atMax = s.zoomPct >= PaintStore.ZOOM_STEPS[PaintStore.ZOOM_STEPS.length - 1];
        boolean zoomMenuOpen = s.popover == ActivePopover.ZOOM_MENU;

        El zoomCapsule = El.row(2).key("paint-zoom-capsule")
                .wrapContentWidth().height(36)
                .align(LvAlign.BOTTOM_RIGHT).x(-16).y(-16)
                .padAll(0).padHorizontal(6).radius(8)
                .bgColor(cardBg(t))
                .borderWidth(1).borderColor(borderCol(t))
                .shadow(16, 0, 4, 0, 0xFF000000, isDark(t) ? 120 : 32)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                .scrollable(false).scrollbarMode(0)
                .children(
                        capsuleIconBtn(IC_MINUS, atMin, t, store::zoomOut),
                        El.row(4).size(ZOOM_PCT_BTN_W, 26).padAll(0).radius(4)
                                .bgColor(zoomMenuOpen ? activeTint(t) : 0x00000000).borderWidth(0)
                                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                                .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                                .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                                .ref(n -> anchors.zoomPctBtn = n)
                                .onClicked(() -> store.togglePopover(ActivePopover.ZOOM_MENU))
                                .children(
                                        text(s.zoomPct + "%", 12, zoomMenuOpen ? t.accent : t.text),
                                        icon(IC_CHEVRON_DN, 9, mutedText(t))),
                        capsuleIconBtn(IC_PLUS, atMax, t, store::zoomIn),
                        vSep(dividerCol(t), 18),
                        El.box().size(36, 26).padAll(0).radius(4)
                                .bgColor(0x00000000).borderWidth(0)
                                .pressedOpa(170).clickable(true).scrollable(false).scrollbarMode(0)
                                .onClicked(() -> store.fitToScreen(workW, workH))
                                .children(text("Fit", 12, t.text).align(LvAlign.CENTER)));

        // Floating reopen-inspector pill when Inspector is collapsed
        El reopenInspector = !s.inspectorOpen
                ? El.row(5).key("paint-reopen-inspector")
                        .wrapContentWidth().height(32)
                        .align(LvAlign.TOP_RIGHT).x(-12).y(12)
                        .padAll(0).padHorizontal(10).radius(6)
                        .bgColor(cardBg(t)).borderWidth(1).borderColor(borderCol(t))
                        .shadow(14, 0, 3, 0, 0xFF000000, isDark(t) ? 110 : 28)
                        .crossAlign(LvFlexAlign.ALIGN_CENTER).trackAlign(LvFlexAlign.ALIGN_CENTER)
                        .pressedOpa(185).clickable(true).scrollable(false).scrollbarMode(0)
                        .onClicked(store::toggleInspector)
                        .children(icon(IC_SIDEBAR, 12, t.accent), text("Inspector", 11, t.text))
                : null;

        return El.stack().key("paint-workspace")
                .fillMaxSize().padAll(0).radius(0).borderWidth(0)
                .bgColor(backdrop(t))
                .clickable(true).scrollable(false).scrollbarMode(0)
                .onValue(EventMask.PRESSING, store::onBackdropPressing)
                .onReleased(store::onBackdropRelease)
                .children(artboardFrame, zoomCapsule, reopenInspector);
    }

    private static El capsuleIconBtn(String glyph, boolean disabled, Theme t, El.Handler onClick) {
        return El.box().size(28, 26).padAll(0).radius(4)
                .bgColor(0x00000000).borderWidth(0)
                .disabled(disabled).opa(disabled ? 85 : 255)
                .pressedOpa(170).clickable(!disabled).scrollable(false).scrollbarMode(0)
                .onClicked(onClick)
                .children(icon(glyph, 11, t.text).align(LvAlign.CENTER));
    }

    private static El vSep(int color, int h) {
        return El.box().size(1, h).padAll(0).borderWidth(0).bgColor(color).clickable(false);
    }

    // --- Opt-in CI selftest (DEMO_SELFTEST=1) --------------------------------

    private static void runSelfTest(HostPump pump, PaintStore store) {
        if (pump.host().node("paint-canvas") == null
                || pump.host().node("paint-topbar") == null
                || pump.host().node("paint-rail") == null
                || pump.host().node("paint-inspector") == null
                || pump.host().node("paint-zoom-capsule") == null) {
            throw new AssertionError("V2 canvas, topbar, rail, inspector, and zoom capsule must mount");
        }

        // 1. TC-01 & TC-09: Undo/Redo initially disabled, live Brush drawing stays in C4b (0 root renders)
        if (store.ui().peek().canUndo || store.ui().peek().canRedo) {
            throw new AssertionError("TC-01: Undo and Redo must start disabled");
        }
        store.selectTool(Tool.BRUSH);
        pump.tick();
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
            throw new AssertionError("TC-09: Live canvas drawing must stay in C4b draw-phase (0 root renders)");
        }
        ev.putShort(2, (short) io.lvjb.generated.LvEventCode.RELEASED);
        java.nio.ByteBuffer rb = pump.host().frame(io.lvjb.runtime.EventRecord.decode(ev, 1));
        if (rb != null) io.lvjb.runtime.RuntimePump.submit(rb);
        if (store.ui().peek().shapeCount != 1 || !store.ui().peek().canUndo) {
            throw new AssertionError("TC-01: Releasing stroke must commit 1 shape and enable Undo");
        }

        // 2. TC-10: Vector Eraser deletes touched stroke (-1 obj) & Fill Bg changes canvasBg
        store.selectTool(Tool.ERASER);
        store.onPointerMove(250, 200, 120, 140, 1060, 548, 1f);
        store.onPointerRelease();
        pump.tick();
        store.selectTool(Tool.RECT);
        store.onPointerMove(300, 250, 96, 96, 1060, 548, 1f);
        store.onPointerMove(420, 350, 216, 192, 1060, 548, 1f);
        store.onPointerRelease();
        int beforeErase = store.ui().peek().shapeCount;
        store.selectTool(Tool.ERASER);
        store.onPointerMove(340, 290, 140, 140, 1060, 548, 1f);
        store.onPointerRelease();
        pump.tick();
        if (store.ui().peek().shapeCount != beforeErase - 1) {
            throw new AssertionError("TC-10: Vector Eraser must delete touched shape (-1 obj)");
        }
        store.undo(); // restore erased rect for subsequent tests
        pump.tick();

        // 3. TC-03: Grid snap (24px) when Grid is ON
        if (!store.ui().peek().showGrid) store.toggleGrid();
        store.selectTool(Tool.RECT);
        store.onPointerMove(300, 300, 305, 101, 1060, 548, 1f);
        store.onPointerMove(400, 400, 403, 197, 1060, 548, 1f);
        store.onPointerRelease();
        float[] snapped = store.doc().peek().shapes.get(store.doc().peek().shapes.size() - 1).bounds();
        if (Math.round(snapped[0]) % 24 != 0 || Math.round(snapped[1]) % 24 != 0) {
            throw new AssertionError("TC-03: Drawing with Grid ON must snap to 24px grid");
        }

        // 4. TC-07: Marquee box-select + multi-move in Select mode
        store.selectTool(Tool.SELECT);
        store.onPointerMove(50, 50, 10, 10, 1060, 548, 1f);
        store.onPointerMove(600, 500, 500, 300, 1060, 548, 1f);
        store.onPointerRelease();
        if (store.doc().peek().multiSelected == null || store.doc().peek().multiSelected.length < 2) {
            throw new AssertionError("TC-07: Marquee drag must multi-select >= 2 shapes");
        }

        // 5. TC-02, TC-15, TC-17, TC-22, TC-24, TC-25: Fluent V2 Showcase, Export SVG, Pattern/Opacity/Blend/Stroke/Rotation
        store.loadGalleryPreset(GalleryPreset.FLUENT_HEX, 1060, 548);
        pump.tick();
        if (store.ui().peek().selectedIndex != 0 || store.ui().peek().selRot != 15) {
            throw new AssertionError("TC-15/17: Fluent V2 Showcase must select rotated 15-deg hexagon");
        }
        java.nio.file.Path svgPath = store.exportSvg();
        if (svgPath == null || !java.nio.file.Files.isRegularFile(svgPath)) {
            throw new AssertionError("TC-02: Export SVG must write a valid .svg file");
        }
        store.selectPatternType(PatternType.SMALL_CHECKER);
        store.setOpacityPct(75);
        store.selectBlendMode(BlendMode.MULTIPLY);
        store.adjustStrokeWidth(8f); // Issue #1: stroke > 3px
        store.selectStrokeStyle(StrokeStyle.DASHED);
        store.nudgeSelectedTransform(0, 0, 0, 0, 15);
        pump.tick();
        ShapeItem hex = store.doc().peek().shapes.get(0);
        if (hex.patternType != PatternType.SMALL_CHECKER || hex.opacityPct != 75
                || hex.blendMode != BlendMode.MULTIPLY || Math.round(hex.rotationDeg) != 30) {
            throw new AssertionError("TC-22/24/25: Inspector pattern, opacity, blend, and rotation must update selected shape");
        }

        // 6. Issue #6 & TC-27: Both separated CURVES_DRAWER and SHAPES_DRAWER + other popovers mount
        ActivePopover[] popovers = {
                ActivePopover.CURVES_DRAWER,
                ActivePopover.SHAPES_DRAWER,
                ActivePopover.COLOR_PICKER,
                ActivePopover.BLEND_MENU,
                ActivePopover.LINE_STYLE_MENU,
                ActivePopover.ZOOM_MENU,
                ActivePopover.RESIZE_FLYOUT
        };
        String[] keys = {
                "paint-curves-drawer",
                "paint-shapes-drawer",
                "paint-color-picker",
                "paint-blend-menu",
                "paint-linestyle-menu",
                "paint-zoom-menu",
                "paint-resize-flyout"
        };
        for (int i = 0; i < popovers.length; i++) {
            store.togglePopover(popovers[i]);
            pump.tick();
            if (pump.host().node(keys[i]) == null) {
                throw new AssertionError("TC-27: V2 popover must mount: " + keys[i]);
            }
        }
        store.dismissPopover();

        // 7. Issues #5, #7, #8, #9, #12: Curves auto-enable stroke, Polyline/Polygon long-press, Bezier 4-pt, 2-step Arc
        store.toggleStrokeEnabled(); // disable stroke
        store.selectTool(Tool.POLYLINE);
        if (!store.ui().peek().strokeEnabled) {
            throw new AssertionError("Issue #5: Selecting curve tool must auto-enable stroke");
        }
        store.onPointerMove(200, 200, 100, 100, 1060, 548, 1f); store.onPointerRelease();
        store.onPointerMove(300, 260, 200, 160, 1060, 548, 1f); store.onPointerRelease();
        store.onPointerMove(400, 220, 300, 120, 1060, 548, 1f);
        store.onPointerLongPress(); store.onPointerRelease();
        pump.tick();
        ShapeItem pl = store.doc().peek().shapes.get(store.doc().peek().shapes.size() - 1);
        if (pl.tool != Tool.POLYLINE || pl.pointCount != 3) {
            throw new AssertionError("Issue #7: Polyline long-press must commit 3-node polyline");
        }

        store.selectTool(Tool.BEZIER);
        store.onPointerMove(200, 300, 100, 200, 1060, 548, 1f); store.onPointerRelease();
        store.onPointerMove(260, 200, 160, 100, 1060, 548, 1f); store.onPointerRelease();
        store.onPointerMove(340, 400, 240, 300, 1060, 548, 1f); store.onPointerRelease();
        store.onPointerMove(400, 300, 300, 200, 1060, 548, 1f); store.onPointerRelease();
        pump.tick();
        ShapeItem bz = store.doc().peek().shapes.get(store.doc().peek().shapes.size() - 1);
        if (bz.tool != Tool.BEZIER || bz.pointCount != 4) {
            throw new AssertionError("Issue #8: Bezier must auto-commit at 4 control points");
        }

        store.selectTool(Tool.ARC);
        // Step 1: define circle (center 500,250 radius 80)
        store.onPointerMove(600, 350, 500, 250, 1060, 548, 1f);
        store.onPointerMove(680, 350, 580, 250, 1060, 548, 1f);
        store.onPointerRelease();
        // Step 2: touch start angle (0 deg)
        store.onPointerMove(680, 350, 580, 250, 1060, 548, 1f); store.onPointerRelease();
        // Step 3: touch end angle (180 deg)
        store.onPointerMove(520, 350, 420, 250, 1060, 548, 1f); store.onPointerRelease();
        pump.tick();
        ShapeItem arc = store.doc().peek().shapes.get(store.doc().peek().shapes.size() - 1);
        if (arc.tool != Tool.ARC || Math.abs(arc.sweepDeg - 180f) > 5f) {
            throw new AssertionError("Issue #9: 2-step Arc must commit ~180 deg arc");
        }

        // 8. Issues #2, #3, #4: Text custom input, font size > 28 (48px), rotation (30 deg)
        store.selectTool(Tool.TEXT);
        store.onPointerMove(300, 300, 120, 120, 1060, 548, 1f);
        store.onPointerRelease();
        store.setTextContent("HELLO V2");
        store.adjustTextFontSize(24); // 24 + 24 = 48px (> 28!)
        store.nudgeSelectedTransform(0, 0, 0, 0, 30);
        store.dismissPopover();
        pump.tick();
        ShapeItem txt = store.doc().peek().shapes.get(store.doc().peek().shapes.size() - 1);
        if (!"HELLO V2".equals(txt.textContent) || txt.fontSize != 48 || Math.round(txt.rotationDeg) != 30) {
            throw new AssertionError("Issues #2/#3/#4: Text input, 48px font size, and 30-deg rotation must apply");
        }

        // 9. Clear + Undo
        store.requestClear();
        pump.tick();
        store.confirmClear();
        pump.tick();
        if (store.ui().peek().shapeCount != 0) {
            throw new AssertionError("TC-04: Confirm clear must empty canvas");
        }
        store.undo();
        pump.tick();
        if (store.ui().peek().shapeCount == 0) {
            throw new AssertionError("TC-04: Undo after Clear must restore objects");
        }
    }
}
