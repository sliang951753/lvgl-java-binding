package io.lvjb.demo;

import io.lvjb.demo.paint.PaintCanvasView;
import io.lvjb.demo.paint.PaintModel.BlendMode;
import io.lvjb.demo.paint.PaintModel.DrawingDoc;
import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.PatternType;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.StrokeStyle;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.demo.paint.PaintStore;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.CanvasEl;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.draw.DrawScope;
import io.lvjb.ui.draw.Stroke;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Comprehensive functional test of the Paint vector engine: EVERY shape primitive,
 * every fill style + all 8 patterns, every stroke style + widths, rotation sweep,
 * zoom sweep, blend modes and opacity — each rendered through the REAL
 * {@link PaintCanvasView} draw path and verified two ways:
 *
 *  (1) Draw-list precision (pure Java): capture the {@link DisplayList} the draw lambda
 *      produces and assert command counts / content hashes differ per parameter, proving
 *      each shape/fill/stroke/rotation/zoom actually changes the rendered vector output.
 *  (2) Native end-to-end: load a full matrix document, mount the canvas in a Host and
 *      render through headless LVGL, asserting shape count + canvas mounted + no error.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class PaintComprehensiveExample {

    private static final int CW = 400, CH = 400;
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError(msg);
    }

    /** Capture the DisplayList the real Paint draw lambda produces for the current doc. */
    private static DisplayList render(PaintStore store, float zoom) {
        int visW = Math.max(1, Math.round(CW * zoom));
        int visH = Math.max(1, Math.round(CH * zoom));
        CanvasEl cv = PaintCanvasView.create(store, 0, 0, CW, CH, visW, visH, zoom);
        DisplayList.Builder b = DisplayList.builder();
        DrawScope g = new DrawScope(b, new DrawScope.Size(visW, visH));
        cv.drawFunction().accept(g, new DrawScope.Size(visW, visH));
        return b.build();
    }

    private static int cmdCount(DisplayList dl) {
        byte[] b = dl.bytes();
        return (b[2] & 0xFF) | ((b[3] & 0xFF) << 8);
    }

    private static ShapeItem geo(Tool tool, FillStyle fill, PatternType pat, StrokeStyle stroke,
                                 float rot, int opacity, BlendMode blend) {
        return ShapeItem.geometry(tool, 0xFF0067C0, 0xFFEF4444, 3f, fill, pat, stroke,
                opacity, blend, rot, 6, -90f, 270f, 14f, 100f, 100f, 220f, 220f);
    }

    private static ShapeItem curve(Tool tool, StrokeStyle stroke) {
        float[] pts = {110f, 110f, 160f, 200f, 210f, 130f, 260f, 220f};
        if (tool == Tool.BRUSH || tool == Tool.MARKER)
            return ShapeItem.freehand(tool, 0xFF0067C0, 4f, stroke, 100, pts, 4);
        if (tool == Tool.LINE)
            return ShapeItem.geometry(tool, 0xFF0067C0, 0xFF0067C0, 3f, FillStyle.NONE,
                    PatternType.UP_DIAGONAL, stroke, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                    110f, 110f, 260f, 220f);
        if (tool == Tool.ARC)
            return ShapeItem.geometry(tool, 0xFF0067C0, 0xFFEF4444, 3f, FillStyle.SOLID,
                    PatternType.UP_DIAGONAL, stroke, 100, BlendMode.NORMAL, 0, 6, -90f, 270f, 14,
                    110f, 110f, 260f, 260f);
        return ShapeItem.nodePath(tool, 0xFF0067C0, 0xFFEF4444, 3f, FillStyle.SOLID,
                PatternType.UP_DIAGONAL, stroke, 100, BlendMode.NORMAL, pts, 4);
    }

    public static void main(String[] args) throws Exception {
        PaintStore store = new PaintStore();
        if (store.doc().get().showGrid) store.toggleGrid();   // clean counts (no grid lines)
        DisplayList empty = render(store, 1f);
        int base = cmdCount(empty);

        // ---- Phase 1: every shape primitive renders (solid fill + solid stroke) ----
        Tool[] shapes = {Tool.RECT, Tool.ROUND_RECT, Tool.CIRCLE, Tool.ELLIPSE, Tool.SECTOR,
                Tool.TRIANGLE, Tool.REGULAR_POLY, Tool.STAR};
        for (Tool t : shapes) {
            store.loadShapes(List.of(geo(t, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)));
            DisplayList dl = render(store, 1f);
            check(cmdCount(dl) > base, "shape " + t + " must add draw commands");
        }
        // curves + freehand + text
        Tool[] curves = {Tool.LINE, Tool.POLYLINE, Tool.BEZIER, Tool.ARC, Tool.BRUSH, Tool.MARKER};
        for (Tool t : curves) {
            store.loadShapes(List.of(curve(t, StrokeStyle.SOLID)));
            check(cmdCount(render(store, 1f)) > base, "curve/freehand " + t + " must add commands");
        }
        store.loadShapes(List.of(ShapeItem.textBox("Vector Text 测试", 32, 0, 0xFF0067C0, 100, 110f, 110f)));
        check(cmdCount(render(store, 1f)) > base, "TEXT must add commands");
        int toolsTested = shapes.length + curves.length + 1;

        // ---- Phase 2: fill styles (NONE/SOLID/GRADIENT/PATTERN) differ ----
        Set<Integer> fillHashes = new HashSet<>();
        for (FillStyle f : FillStyle.values()) {
            store.loadShapes(List.of(geo(Tool.RECT, f, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)));
            DisplayList dl = render(store, 1f);
            check(cmdCount(dl) > base, "fill " + f + " must render");
            fillHashes.add(dl.contentHash());
        }
        check(fillHashes.size() == FillStyle.values().length, "each fill style must produce distinct output");
        // all 8 patterns differ
        Set<Integer> patHashes = new HashSet<>();
        for (PatternType p : PatternType.values()) {
            store.loadShapes(List.of(geo(Tool.RECT, FillStyle.PATTERN, p, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)));
            patHashes.add(render(store, 1f).contentHash());
        }
        check(patHashes.size() == PatternType.values().length, "all 8 patterns must produce distinct output");

        // ---- Phase 3: stroke styles + widths differ ----
        Set<Integer> strokeHashes = new HashSet<>();
        for (StrokeStyle s : StrokeStyle.values()) {
            store.loadShapes(List.of(geo(Tool.RECT, FillStyle.SOLID, PatternType.UP_DIAGONAL, s, 0, 100, BlendMode.NORMAL)));
            strokeHashes.add(render(store, 1f).contentHash());
        }
        check(strokeHashes.size() == StrokeStyle.values().length, "each stroke style must differ");
        Set<Integer> widthHashes = new HashSet<>();
        for (float w : new float[]{1f, 3f, 8f}) {
            ShapeItem it = ShapeItem.geometry(Tool.RECT, 0xFF0067C0, 0xFFEF4444, w, FillStyle.SOLID,
                    PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 100, BlendMode.NORMAL, 0, 6, -90, 270, 14,
                    100f, 100f, 220f, 220f);
            store.loadShapes(List.of(it));
            widthHashes.add(render(store, 1f).contentHash());
        }
        check(widthHashes.size() == 3, "stroke widths 1/3/8 must differ");

        // ---- Phase 4: rotation sweep adds transform + changes output ----
        store.loadShapes(List.of(geo(Tool.RECT, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)));
        DisplayList unrot = render(store, 1f);
        Set<Integer> rotHashes = new HashSet<>();
        float[] angles = {0f, 30f, 45f, 90f, 135f, 180f, -45f};
        for (Tool t : new Tool[]{Tool.RECT, Tool.STAR}) {
            for (float a : angles) {
                store.loadShapes(List.of(geo(t, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, a, 100, BlendMode.NORMAL)));
                DisplayList dl = render(store, 1f);
                rotHashes.add(dl.contentHash());
                if (Math.abs(a) > 0.1f)
                    check(cmdCount(dl) > cmdCount(unrot), t + " rotated " + a + " must add transform commands");
            }
        }
        check(rotHashes.size() >= angles.length, "rotation angles must produce distinct output");

        // ---- Phase 5: zoom sweep scales the canvas + changes transform ----
        Set<Integer> zoomHashes = new HashSet<>();
        store.loadShapes(List.of(geo(Tool.STAR, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)));
        for (int pct : PaintStore.ZOOM_STEPS) {
            float z = pct / 100f;
            int visW = Math.round(CW * z);
            check(visW == Math.round(CW * pct / 100f), "zoom " + pct + " canvas width must scale");
            zoomHashes.add(render(store, z).contentHash());
        }
        check(zoomHashes.size() == PaintStore.ZOOM_STEPS.length, "each zoom level must produce distinct transform");

        // ---- Phase 6: blend modes + opacity differ ----
        Set<Integer> blendHashes = new HashSet<>();
        for (BlendMode bm : BlendMode.values()) {
            store.loadShapes(List.of(geo(Tool.RECT, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, bm)));
            blendHashes.add(render(store, 1f).contentHash());
        }
        check(blendHashes.size() == BlendMode.values().length, "blend modes must differ");
        Set<Integer> opHashes = new HashSet<>();
        for (int op : new int[]{25, 50, 100}) {
            store.loadShapes(List.of(geo(Tool.RECT, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, op, BlendMode.NORMAL)));
            opHashes.add(render(store, 1f).contentHash());
        }
        check(opHashes.size() == 3, "opacity 25/50/100 must differ");

        // ---- Phase 8: true-curve ellipse/sector (arcTo, NOT polygon facets) ----
        // A 36/32-gon approximation emits ~36/32 lineTo ops; a true arc path emits only
        // a handful of commands. Assert the command count stays well below a polygon's.
        store.loadShapes(List.of(geo(Tool.ELLIPSE, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)));
        int ellCmds = cmdCount(render(store, 1f));
        check(ellCmds < 25, "ellipse must use true arcs, not a 36-gon (cmds=" + ellCmds + ")");
        store.loadShapes(List.of(geo(Tool.SECTOR, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)));
        int secCmds = cmdCount(render(store, 1f));
        check(secCmds < 25, "sector must use a true arc, not a 32-gon (cmds=" + secCmds + ")");

        // ---- Phase 9: stroke cap/join selectable (lesson 137) ----
        Set<Integer> capHashes = new HashSet<>();
        for (Stroke.Cap c : Stroke.Cap.values()) {
            store.loadShapes(List.of(geo(Tool.RECT, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)
                    .withCapJoin(c, Stroke.Join.ROUND)));
            capHashes.add(render(store, 1f).contentHash());
        }
        check(capHashes.size() == Stroke.Cap.values().length, "stroke caps must produce distinct output");
        Set<Integer> joinHashes = new HashSet<>();
        for (Stroke.Join j : Stroke.Join.values()) {
            store.loadShapes(List.of(geo(Tool.RECT, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)
                    .withCapJoin(Stroke.Cap.ROUND, j)));
            joinHashes.add(render(store, 1f).contentHash());
        }
        check(joinHashes.size() == Stroke.Join.values().length, "stroke joins must produce distinct output");

        // ---- Phase 10: gradient direction (lesson 137) ----
        Set<Integer> gradHashes = new HashSet<>();
        for (float deg : new float[]{0f, 45f, 90f, 135f}) {
            store.loadShapes(List.of(geo(Tool.RECT, FillStyle.GRADIENT, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 0, 100, BlendMode.NORMAL)
                    .withGradientDeg(deg)));
            gradHashes.add(render(store, 1f).contentHash());
        }
        check(gradHashes.size() == 4, "gradient directions 0/45/90/135 must differ");

        // ---- Phase 11: cap/join/gradient survive transform copies (lesson 137) ----
        ShapeItem styled = geo(Tool.RECT, FillStyle.GRADIENT, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL)
                .withCapJoin(Stroke.Cap.SQUARE, Stroke.Join.BEVEL).withGradientDeg(60f);
        check(styled.translated(10, 10).cap == Stroke.Cap.SQUARE, "translated must preserve cap");
        check(styled.withRotation(30).join == Stroke.Join.BEVEL, "rotated must preserve join");
        check(styled.resized(0, 0, 100, 100, 0, 0, 200, 200).gradientDeg == 60f, "resized must preserve gradientDeg");

        // ---- Phase 12: sweep (conical) fill (lesson 139) ----
        store.loadShapes(List.of(geo(Tool.CIRCLE, FillStyle.SWEEP, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 0, 100, BlendMode.NORMAL)));
        DisplayList sweepDl = render(store, 1f);
        check(cmdCount(sweepDl) > 100, "sweep fill must emit a wedge fan (cmds=" + cmdCount(sweepDl) + ")");
        store.loadShapes(List.of(geo(Tool.CIRCLE, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 0, 100, BlendMode.NORMAL)));
        check(render(store, 1f).contentHash() != sweepDl.contentHash(), "sweep vs solid fill must differ");
        Set<Integer> sweepAngles = new HashSet<>();
        for (float deg : new float[]{0f, 90f, 180f}) {
            store.loadShapes(List.of(geo(Tool.CIRCLE, FillStyle.SWEEP, PatternType.UP_DIAGONAL, StrokeStyle.NONE, 0, 100, BlendMode.NORMAL)
                    .withGradientDeg(deg)));
            sweepAngles.add(render(store, 1f).contentHash());
        }
        check(sweepAngles.size() == 3, "sweep start angles 0/90/180 must differ");

        // ---- Phase 13: layers (lesson 141) ----
        ShapeItem ra = geo(Tool.RECT, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL);
        ShapeItem ca = geo(Tool.CIRCLE, FillStyle.SOLID, PatternType.UP_DIAGONAL, StrokeStyle.SOLID, 0, 100, BlendMode.NORMAL);
        store.loadShapes(List.of(ra, ca));
        check(store.doc().get().layers.size() == 1, "doc starts with one base layer");
        DisplayList single = render(store, 1f);

        ShapeItem l7 = ra.withLayer(7);
        check(l7.translated(5, 5).layerId == 7 && l7.withRotation(20).layerId == 7
                && l7.resized(0, 0, 100, 100, 0, 0, 200, 200).layerId == 7,
                "translate/rotate/resize must preserve layerId");

        DrawingDoc d2 = store.doc().get().addLayer();
        int top = d2.activeLayerId;
        check(top != 0 && d2.layers.size() == 2, "addLayer creates an active top layer");
        d2 = d2.moveShapeToLayer(1, top);
        d2 = d2.updateLayer(d2.layerById(top).withOpacity(50));
        store.loadDoc(d2);
        DisplayList twoLayer = render(store, 1f);
        check(twoLayer.contentHash() != single.contentHash(), "translucent 2-layer doc differs from single layer");
        check(cmdCount(twoLayer) > cmdCount(single), "translucent layer adds clip-region commands");

        store.loadDoc(d2.updateLayer(d2.layerById(top).withVisible(false)));
        check(render(store, 1f).contentHash() != twoLayer.contentHash(), "hiding a layer changes output");

        Set<Integer> layerOp = new HashSet<>();
        for (int op : new int[]{30, 60, 100}) {
            store.loadDoc(d2.updateLayer(d2.layerById(top).withOpacity(op)));
            layerOp.add(render(store, 1f).contentHash());
        }
        check(layerOp.size() == 3, "layer opacity 30/60/100 must differ");

        store.loadDoc(d2.moveLayer(top, -1));
        check(render(store, 1f).contentHash() != twoLayer.contentHash(), "reordering layers changes output");

        DrawingDoc d3 = d2.removeLayer(top);
        check(d3.layers.size() == 1, "removeLayer leaves a single layer");
        check(d3.shapes.get(1).layerId == d3.layers.get(0).id, "orphan shape reassigned to base layer");

        // ---- Phase 7: native end-to-end render of a full matrix document ----
        NativeBridge.loadLibrary();
        NativeBridge.start(CW, CH, "paint-comprehensive");
        List<ShapeItem> matrix = new ArrayList<>();
        int gx = 0;
        for (Tool t : shapes) {
            float x = 20 + (gx % 4) * 95f, y = 20 + (gx / 4) * 95f;
            matrix.add(ShapeItem.geometry(t, 0xFF0067C0, 0xFFEF4444, 2f,
                    FillStyle.values()[gx % 4], PatternType.values()[gx % 8],
                    StrokeStyle.values()[gx % 3], 100, BlendMode.NORMAL, (gx * 15) % 360,
                    3 + (gx % 8), -90f, 270f, 10f, x, y, x + 80f, y + 80f));
            gx++;
        }
        store.loadShapes(matrix);
        check(store.ui().get().shapeCount == matrix.size(), "shapeCount must equal matrix size");

        StateStore renderStore = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        final CanvasEl canvas = PaintCanvasView.create(store, 0, 0, CW, CH, CW, CH, 1f);
        Host host = new Host(renderStore, dispatcher, () ->
                El.box().width(CW).height(CH).children(canvas.element()));
        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 30; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            submit(host.frame(rs));
            Thread.sleep(2);
        }
        check(host.dumpTree().contains("paint-canvas"), "native render must mount the paint canvas");
        check(store.ui().get().shapeCount == matrix.size(), "shapeCount stable after native render");

        System.out.println("EXAMPLE OK: PaintComprehensiveExample (" + toolsTested + " tools, "
                + FillStyle.values().length + " fills, " + PatternType.values().length + " patterns, "
                + StrokeStyle.values().length + " strokes, " + angles.length + " rotations x2, "
                + PaintStore.ZOOM_STEPS.length + " zooms, " + BlendMode.values().length + " blends, "
                + matrix.size() + "-shape native matrix; " + checks + " checks)");

        if (System.getProperty("paint.visual.hold") != null) {
            // SDL visual mode: keep the matrix window open for screenshot inspection.
            for (int i = 0; i < 1000000; i++) {
                int n = NativeBridge.pollEvents(eventBuf);
                EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
                submit(host.frame(rs));
                Thread.sleep(16);
            }
        }
        NativeBridge.stop();
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }
}