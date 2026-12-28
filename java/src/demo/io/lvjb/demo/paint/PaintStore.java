package io.lvjb.demo.paint;

import io.lvjb.demo.paint.PaintModel.DrawingDoc;
import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.ReadState;
import io.lvjb.ui.SnackbarHost;
import io.lvjb.ui.State;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * Reactive state manager for {@code Win11PaintApp}.
 *
 * <p>Deliberately splits UI chrome state ({@link #uiState}) from the vector
 * drawing document ({@link #doc}) and pointer telemetry ({@link #cursorPos})
 * so dragging a brush/shape at 60fps invalidates ONLY {@code CanvasEl.dynamicLayer}
 * and the status-bar cursor scope (0 root tree reconciles while drawing!).
 */
public final class PaintStore {

    /** Windows 11 Paint 20-color palette (2 rows x 10). */
    public static final int[] PALETTE = {
            // Row 1: neutrals + primaries
            0xFF000000, 0xFF7F7F7F, 0xFF880015, 0xFFED1C24, 0xFFFF7F27,
            0xFFFFF200, 0xFF22B14C, 0xFF00A2E8, 0xFF3F48CC, 0xFFA349A4,
            // Row 2: tints + Fluent accents
            0xFFFFFFFF, 0xFFC3C3C3, 0xFFB97A57, 0xFFFFAEC9, 0xFFFFC90E,
            0xFFEFE4B0, 0xFFB5E61D, 0xFF99D9EA, 0xFF7092BE, 0xFFC8BFE7
    };

    public static final float[] BRUSH_SIZES = { 2f, 4f, 8f, 14f, 22f };

    /** Immutable UI chrome state (toolbar selection, undo/redo availability, modal). */
    public static final class UiState {
        public final Tool activeTool;
        public final int primaryColor;
        public final int secondaryColor;
        public final boolean editingSecondary;
        public final float brushSize;
        public final FillStyle fillStyle;
        public final boolean dashed;
        public final boolean showGrid;
        public final boolean darkMode;
        public final boolean confirmClearOpen;
        public final int shapeCount;
        public final boolean canUndo;
        public final boolean canRedo;

        public UiState(Tool activeTool, int primaryColor, int secondaryColor, boolean editingSecondary,
                       float brushSize, FillStyle fillStyle, boolean dashed, boolean showGrid,
                       boolean darkMode, boolean confirmClearOpen,
                       int shapeCount, boolean canUndo, boolean canRedo) {
            this.activeTool = activeTool;
            this.primaryColor = primaryColor;
            this.secondaryColor = secondaryColor;
            this.editingSecondary = editingSecondary;
            this.brushSize = brushSize;
            this.fillStyle = fillStyle;
            this.dashed = dashed;
            this.showGrid = showGrid;
            this.darkMode = darkMode;
            this.confirmClearOpen = confirmClearOpen;
            this.shapeCount = shapeCount;
            this.canUndo = canUndo;
            this.canRedo = canRedo;
        }
    }

    private final State<UiState> uiState = State.of(new UiState(
            Tool.BRUSH, 0xFF0067C0, 0xFFF97316, false,
            4f, FillStyle.SOLID, false, true, false, false, 0, false, false));

    /** Draw-phase isolated State read ONLY inside CanvasEl.dynamicLayer (C4b fast path). */
    private final State<DrawingDoc> doc = State.of(DrawingDoc.empty());

    /** Static-layer isolated State (bg + grid) read ONLY inside CanvasEl.staticLayer. */
    private final State<Integer> staticKey = State.of(0);

    /** Live pointer coordinates [x, y] (-1 when idle), read ONLY in the status bar scope. */
    private final State<int[]> cursorPos = State.of(new int[]{ -1, -1 });

    public final SnackbarHost.Controller snackbar = new SnackbarHost.Controller();
    private HostPump pump;

    public void attachPump(HostPump pump) {
        this.pump = pump;
    }

    private void showToast(String message) {
        if (pump != null) {
            snackbar.show(pump, message, 2200L);
        } else {
            snackbar.show(message);
        }
    }

    private final Deque<DrawingDoc> undoStack = new ArrayDeque<>();
    private final Deque<DrawingDoc> redoStack = new ArrayDeque<>();

    // Active drag gesture scratch buffer (mutated on state thread only)
    private boolean dragging;
    private float startX, startY;
    private float[] strokeBuf = new float[256];
    private int strokePts;

    public ReadState<UiState> ui() { return uiState; }
    public ReadState<DrawingDoc> doc() { return doc; }
    public ReadState<Integer> staticKey() { return staticKey; }
    public ReadState<int[]> cursorPos() { return cursorPos; }

    // --- Toolbar actions ---

    public void selectTool(Tool tool) {
        UiState s = uiState.peek();
        if (s.activeTool == tool) return;
        uiState.set(new UiState(tool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, s.fillStyle, s.dashed, s.showGrid, s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void selectColorSlot(boolean secondary) {
        UiState s = uiState.peek();
        if (s.editingSecondary == secondary) return;
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, secondary,
                s.brushSize, s.fillStyle, s.dashed, s.showGrid, s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void pickColor(int argb) {
        UiState s = uiState.peek();
        int p = s.editingSecondary ? s.primaryColor : argb;
        int sec = s.editingSecondary ? argb : s.secondaryColor;
        uiState.set(new UiState(s.activeTool, p, sec, s.editingSecondary,
                s.brushSize, s.fillStyle, s.dashed, s.showGrid, s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void selectBrushSize(float px) {
        UiState s = uiState.peek();
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                px, s.fillStyle, s.dashed, s.showGrid, s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void cycleFillStyle() {
        UiState s = uiState.peek();
        FillStyle[] vals = FillStyle.values();
        FillStyle next = vals[(s.fillStyle.ordinal() + 1) % vals.length];
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, next, s.dashed, s.showGrid, s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void toggleDashed() {
        UiState s = uiState.peek();
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, s.fillStyle, !s.dashed, s.showGrid, s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void toggleGrid() {
        UiState s = uiState.peek();
        boolean nextGrid = !s.showGrid;
        doc.set(doc.peek().withShowGrid(nextGrid));
        staticKey.set(staticKey.peek() + 1);
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, s.fillStyle, s.dashed, nextGrid, s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void toggleDarkMode() {
        UiState s = uiState.peek();
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, s.fillStyle, s.dashed, s.showGrid, !s.darkMode, s.confirmClearOpen,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void requestClear() {
        UiState s = uiState.peek();
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, s.fillStyle, s.dashed, s.showGrid, s.darkMode, true,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void dismissClear() {
        UiState s = uiState.peek();
        if (!s.confirmClearOpen) return;
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, s.fillStyle, s.dashed, s.showGrid, s.darkMode, false,
                s.shapeCount, s.canUndo, s.canRedo));
    }

    public void confirmClear() {
        DrawingDoc cur = doc.peek();
        if (!cur.shapes.isEmpty() || cur.canvasBg != 0xFFFFFFFF) {
            pushUndo(cur);
            doc.set(new DrawingDoc(Collections.emptyList(), null, 0xFFFFFFFF, cur.showGrid, -1, -1, 4, cur.revision + 1));
            staticKey.set(staticKey.peek() + 1);
        }
        syncCounts(false);
        showToast("Canvas cleared");
    }

    public void loadSampleArtwork(float canvasW, float canvasH) {
        DrawingDoc cur = doc.peek();
        pushUndo(cur);
        List<ShapeItem> art = PaintModel.sampleArtwork(canvasW, canvasH);
        doc.set(cur.withShapes(art));
        syncCounts(false);
        showToast("Loaded vector sample (" + art.size() + " shapes)");
    }

    public void undo() {
        if (undoStack.isEmpty()) return;
        DrawingDoc cur = doc.peek();
        redoStack.push(cur);
        DrawingDoc prev = undoStack.pop();
        boolean bgChanged = prev.canvasBg != cur.canvasBg || prev.showGrid != cur.showGrid;
        doc.set(prev.withShowGrid(uiState.peek().showGrid));
        if (bgChanged) staticKey.set(staticKey.peek() + 1);
        syncCounts(uiState.peek().confirmClearOpen);
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        DrawingDoc cur = doc.peek();
        undoStack.push(cur);
        DrawingDoc next = redoStack.pop();
        boolean bgChanged = next.canvasBg != cur.canvasBg || next.showGrid != cur.showGrid;
        doc.set(next.withShowGrid(uiState.peek().showGrid));
        if (bgChanged) staticKey.set(staticKey.peek() + 1);
        syncCounts(uiState.peek().confirmClearOpen);
    }

    // --- Pointer drawing pipeline (60fps draw-phase isolated!) ---

    public void onPointerMove(float localX, float localY, float canvasW, float canvasH) {
        float x = clamp(localX, 0, canvasW);
        float y = clamp(localY, 0, canvasH);
        cursorPos.set(new int[]{ Math.round(x), Math.round(y) });

        UiState s = uiState.peek();
        if (s.activeTool == Tool.BUCKET) {
            if (!dragging) {
                dragging = true;
                DrawingDoc cur = doc.peek();
                if (cur.canvasBg != s.primaryColor) {
                    pushUndo(cur);
                    doc.set(cur.withCanvasBg(s.primaryColor));
                    staticKey.set(staticKey.peek() + 1);
                    syncCounts(s.confirmClearOpen);
                    showToast("Canvas background filled");
                }
            }
            return;
        }

        if (!dragging) {
            dragging = true;
            startX = x;
            startY = y;
            strokePts = 0;
            appendPoint(x, y);
        } else if (isFreehand(s.activeTool)) {
            float lx = strokeBuf[(strokePts - 1) * 2];
            float ly = strokeBuf[(strokePts - 1) * 2 + 1];
            float dx = x - lx, dy = y - ly;
            if (dx * dx + dy * dy >= 4f) { // >= 2px point thinning for smooth 60fps paths
                appendPoint(x, y);
            }
        }

        ShapeItem preview = buildShape(s, x, y);
        float radius = s.activeTool == Tool.ERASER ? s.brushSize : Math.max(3f, s.brushSize * 0.5f);
        doc.set(doc.peek().withPreview(preview, x, y, radius));
    }

    public void onPointerRelease() {
        cursorPos.set(new int[]{ -1, -1 });
        if (!dragging) return;
        dragging = false;
        DrawingDoc cur = doc.peek();
        if (cur.preview != null) {
            pushUndo(cur.withPreview(null, -1, -1, cur.cursorRadius));
            doc.set(cur.commitShape(cur.preview));
            syncCounts(uiState.peek().confirmClearOpen);
        }
        strokePts = 0;
    }

    private ShapeItem buildShape(UiState s, float curX, float curY) {
        if (isFreehand(s.activeTool)) {
            int col = s.activeTool == Tool.ERASER ? doc.peek().canvasBg : s.primaryColor;
            float w = s.activeTool == Tool.ERASER ? s.brushSize * 2f
                    : (s.activeTool == Tool.MARKER ? s.brushSize * 2.5f : s.brushSize);
            float[] copy = Arrays.copyOf(strokeBuf, strokePts * 2);
            return ShapeItem.freehand(s.activeTool, col, w, s.dashed && s.activeTool == Tool.BRUSH, copy, strokePts);
        }
        return ShapeItem.geometry(s.activeTool, s.primaryColor, s.secondaryColor,
                s.brushSize, s.fillStyle, s.dashed, startX, startY, curX, curY);
    }

    private void appendPoint(float x, float y) {
        int needed = (strokePts + 1) * 2;
        if (needed > strokeBuf.length) {
            strokeBuf = Arrays.copyOf(strokeBuf, strokeBuf.length * 2);
        }
        strokeBuf[strokePts * 2] = x;
        strokeBuf[strokePts * 2 + 1] = y;
        strokePts++;
    }

    private void pushUndo(DrawingDoc snapshot) {
        undoStack.push(snapshot);
        if (undoStack.size() > 64) undoStack.removeLast();
        redoStack.clear();
    }

    private void syncCounts(boolean clearOpen) {
        UiState s = uiState.peek();
        uiState.set(new UiState(s.activeTool, s.primaryColor, s.secondaryColor, s.editingSecondary,
                s.brushSize, s.fillStyle, s.dashed, s.showGrid, s.darkMode, clearOpen,
                doc.peek().shapes.size(), !undoStack.isEmpty(), !redoStack.isEmpty()));
    }

    private static boolean isFreehand(Tool t) {
        return t == Tool.BRUSH || t == Tool.MARKER || t == Tool.ERASER;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
