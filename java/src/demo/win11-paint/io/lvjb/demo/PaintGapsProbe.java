package io.lvjb.demo;

import io.lvjb.demo.paint.PaintCanvasView;
import io.lvjb.demo.paint.PaintModel.BlendMode;
import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.PatternType;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.StrokeStyle;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.demo.paint.PaintStore;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.CanvasEl;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/**
 * Pixel probe for the fill/transform gaps reported against the GL draw unit.
 *
 * Renders the REAL Paint draw lambda (not a hand-written approximation) for four
 * large, well-separated items so the SW and GL headless ports can be diffed:
 *   A. regular polygon + GRADIENT fill
 *   B. star + PATTERN fill
 *   C. text rotated 30 degrees
 *   D. regular polygon + GRADIENT fill, itself rotated 30 degrees
 *
 * Run on both ports with LVJB_HEADLESS_DUMP=<path> LVJB_HEADLESS_DUMP_AT=20.
 */
public final class PaintGapsProbe {

    private static final int W = 640, H = 360;

    private static void submit(ByteBuffer b) {
        if (b != null) RuntimePump.submit(b);
    }

    public static void main(String[] args) throws Exception {
        PaintStore store = new PaintStore();
        if (store.doc().get().showGrid) store.toggleGrid();

        ShapeItem polyGrad = ShapeItem.geometry(Tool.REGULAR_POLY,
                0xFF0067C0, 0xFFEF4444, 2f, FillStyle.GRADIENT, PatternType.UP_DIAGONAL,
                StrokeStyle.SOLID, 100, BlendMode.NORMAL, 0f, 6, -90f, 270f, 10f,
                20f, 20f, 150f, 150f);

        ShapeItem starPattern = ShapeItem.geometry(Tool.STAR,
                0xFF0067C0, 0xFFEF4444, 2f, FillStyle.PATTERN, PatternType.UP_DIAGONAL,
                StrokeStyle.SOLID, 100, BlendMode.NORMAL, 0f, 5, -90f, 270f, 10f,
                180f, 20f, 310f, 150f);

        ShapeItem textRot = ShapeItem.textBox("Rotate", 28, 0, 0xFF202020, 100,
                340f, 40f).withRotation(30f);

        ShapeItem polyGradRot = ShapeItem.geometry(Tool.REGULAR_POLY,
                0xFF0067C0, 0xFFEF4444, 2f, FillStyle.GRADIENT, PatternType.UP_DIAGONAL,
                StrokeStyle.SOLID, 100, BlendMode.NORMAL, 30f, 6, -90f, 270f, 10f,
                20f, 190f, 150f, 320f);

        store.loadShapes(List.of(polyGrad, starPattern, textRot, polyGradRot));

        NativeBridge.loadLibrary();
        NativeBridge.start(W, H, "paint-gaps-probe");

        StateStore renderStore = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        final CanvasEl canvas = PaintCanvasView.create(store, 0, 0, W, H, W, H, 1f);
        Host host = new Host(renderStore, dispatcher, () ->
                El.box().width(W).height(H).children(canvas.element()));
        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 40; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            submit(host.frame(rs));
            Thread.sleep(4);
        }
        System.out.println("PROBE OK shapes=" + store.ui().get().shapeCount);
        NativeBridge.stop();
    }
}