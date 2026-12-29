package io.lvjb.demo.paint;

import io.lvjb.demo.paint.PaintModel.BlendMode;
import io.lvjb.demo.paint.PaintModel.DrawingDoc;
import io.lvjb.demo.paint.PaintModel.FillStyle;
import io.lvjb.demo.paint.PaintModel.GalleryPreset;
import io.lvjb.demo.paint.PaintModel.Layer;
import io.lvjb.demo.paint.PaintModel.PatternType;
import io.lvjb.demo.paint.PaintModel.ShapeItem;
import io.lvjb.demo.paint.PaintModel.StrokeStyle;
import io.lvjb.demo.paint.PaintModel.Tool;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.KeyCode;
import io.lvjb.ui.ReadState;
import io.lvjb.ui.SnackbarHost;
import io.lvjb.ui.State;
import io.lvjb.ui.draw.Stroke;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Properties;

/**
 * Reactive V2 state manager for {@code Win11PaintApp}.
 * Supports interactive Polyline/Polygon (long-press to finish/close + vertex editing),
 * 4-point Bezier (control-point editing), 2-step Arc (dotted circle + start/end angle touches),
 * Sector direct angle-handle editing, real Text input, 8 fill patterns, and separated Curves/Shapes popups.
 */
public final class PaintStore {

    public static final int[] ZOOM_STEPS = { 25, 50, 75, 100, 150, 200, 400 };
    public static final int MAX_BEZIER_POINTS = 4;

    public enum ActivePopover {
        NONE,
        CURVES_DRAWER,
        SHAPES_DRAWER,
        COLOR_PICKER,
        TEXT_EDITOR,
        BLEND_MENU,
        LINE_STYLE_MENU,
        ZOOM_MENU,
        RESIZE_FLYOUT,
        GALLERY_MODAL,
        CONFIRM_CLEAR
    }

    private enum DragMode {
        NONE,
        DRAW,
        PAN,
        MARQUEE,
        MOVE_SHAPE,
        RESIZE_HANDLE,
        ROTATE_HANDLE,
        EDIT_NODE,
        EDIT_ANGLE
    }

    private enum ArcPhase {
        IDLE,
        DEFINE_CIRCLE,
        PICK_START,
        PICK_END
    }

    public static final class UiState {
        public final Tool activeTool;
        public final boolean eyedropperActive;
        public final int strokeColor;
        public final int fillColor;
        public final boolean editingStrokeColor;
        public final float pickerHue, pickerSat, pickerVal;
        public final int pickerAlpha;
        public final float strokeWidth;
        public final boolean fillEnabled;
        public final FillStyle fillStyle;
        public final PatternType patternType;
        public final boolean strokeEnabled;
        public final StrokeStyle strokeStyle;
        public final int opacityPct;
        public final BlendMode blendMode;
        public final int polySides;
        public final float sweepDeg;
        public final float cornerRadius;
        public final int textFontSize;
        public final int textAlign;
        public final String textContent;
        public final boolean showGrid;
        public final boolean darkMode;
        public final boolean inspectorOpen;
        public final boolean transformOpen, appearanceOpen, fillOpen, strokeOpen;
        public final int canvasW, canvasH, zoomPct, panX, panY;
        public final int selectedIndex, selX, selY, selW, selH, selRot;
        public final ActivePopover popover;
        public final int shapeCount;
        public final boolean canUndo, canRedo;
        /** Current stroke cap/join + gradient direction (lesson 137). */
        public final Stroke.Cap strokeCap;
        public final Stroke.Join strokeJoin;
        public final float gradientDeg;   // NaN = auto bbox diagonal
        /** Ordered layers + active layer id mirrored from the doc (lesson 141). */
        public final List<Layer> layers;
        public final int activeLayerId;

        public UiState(Tool activeTool, boolean eyedropperActive,
                       int strokeColor, int fillColor, boolean editingStrokeColor,
                       float pickerHue, float pickerSat, float pickerVal, int pickerAlpha,
                       float strokeWidth, boolean fillEnabled, FillStyle fillStyle, PatternType patternType,
                       boolean strokeEnabled, StrokeStyle strokeStyle,
                       int opacityPct, BlendMode blendMode, int polySides, float sweepDeg,
                       float cornerRadius, int textFontSize, int textAlign, String textContent,
                       boolean showGrid, boolean darkMode,
                       boolean inspectorOpen, boolean transformOpen, boolean appearanceOpen,
                       boolean fillOpen, boolean strokeOpen,
                       int canvasW, int canvasH, int zoomPct, int panX, int panY,
                       int selectedIndex, int selX, int selY, int selW, int selH, int selRot,
                       ActivePopover popover, int shapeCount, boolean canUndo, boolean canRedo,
                       Stroke.Cap strokeCap, Stroke.Join strokeJoin, float gradientDeg,
                       List<Layer> layers, int activeLayerId) {
            this.activeTool = activeTool;
            this.eyedropperActive = eyedropperActive;
            this.strokeColor = strokeColor;
            this.fillColor = fillColor;
            this.editingStrokeColor = editingStrokeColor;
            this.pickerHue = pickerHue;
            this.pickerSat = pickerSat;
            this.pickerVal = pickerVal;
            this.pickerAlpha = pickerAlpha;
            this.strokeWidth = strokeWidth;
            this.fillEnabled = fillEnabled;
            this.fillStyle = fillStyle;
            this.patternType = patternType;
            this.strokeEnabled = strokeEnabled;
            this.strokeStyle = strokeStyle;
            this.opacityPct = opacityPct;
            this.blendMode = blendMode;
            this.polySides = polySides;
            this.sweepDeg = sweepDeg;
            this.cornerRadius = cornerRadius;
            this.textFontSize = textFontSize;
            this.textAlign = textAlign;
            this.textContent = textContent;
            this.showGrid = showGrid;
            this.darkMode = darkMode;
            this.inspectorOpen = inspectorOpen;
            this.transformOpen = transformOpen;
            this.appearanceOpen = appearanceOpen;
            this.fillOpen = fillOpen;
            this.strokeOpen = strokeOpen;
            this.canvasW = canvasW;
            this.canvasH = canvasH;
            this.zoomPct = zoomPct;
            this.panX = panX;
            this.panY = panY;
            this.selectedIndex = selectedIndex;
            this.selX = selX;
            this.selY = selY;
            this.selW = selW;
            this.selH = selH;
            this.selRot = selRot;
            this.popover = popover;
            this.shapeCount = shapeCount;
            this.canUndo = canUndo;
            this.canRedo = canRedo;
            this.strokeCap = strokeCap != null ? strokeCap : Stroke.Cap.ROUND;
            this.strokeJoin = strokeJoin != null ? strokeJoin : Stroke.Join.ROUND;
            this.gradientDeg = gradientDeg;
            this.layers = layers != null ? layers : Collections.singletonList(Layer.base());
            this.activeLayerId = activeLayerId;
        }

        public int activePickerColor() { return editingStrokeColor ? strokeColor : fillColor; }
        public FillStyle effectiveFillStyle() { return fillEnabled ? fillStyle : FillStyle.NONE; }
        public StrokeStyle effectiveStrokeStyle() { return strokeEnabled ? strokeStyle : StrokeStyle.NONE; }
        public boolean confirmClearOpen() { return popover == ActivePopover.CONFIRM_CLEAR; }
        Builder toBuilder() { return new Builder(this); }
    }

    private static final class Builder {
        Tool activeTool;
        boolean eyedropperActive;
        int strokeColor, fillColor;
        boolean editingStrokeColor;
        float pickerHue, pickerSat, pickerVal;
        int pickerAlpha;
        float strokeWidth;
        boolean fillEnabled;
        FillStyle fillStyle;
        PatternType patternType;
        boolean strokeEnabled;
        StrokeStyle strokeStyle;
        int opacityPct;
        BlendMode blendMode;
        int polySides;
        float sweepDeg, cornerRadius;
        int textFontSize, textAlign;
        String textContent;
        boolean showGrid, darkMode;
        boolean inspectorOpen, transformOpen, appearanceOpen, fillOpen, strokeOpen;
        int canvasW, canvasH, zoomPct, panX, panY;
        int selectedIndex, selX, selY, selW, selH, selRot;
        ActivePopover popover;
        int shapeCount;
        boolean canUndo, canRedo;
        Stroke.Cap strokeCap;
        Stroke.Join strokeJoin;
        float gradientDeg;
        List<Layer> layers;
        int activeLayerId;

        Builder(UiState s) {
            this.activeTool = s.activeTool; this.eyedropperActive = s.eyedropperActive;
            this.strokeColor = s.strokeColor; this.fillColor = s.fillColor;
            this.editingStrokeColor = s.editingStrokeColor;
            this.pickerHue = s.pickerHue; this.pickerSat = s.pickerSat;
            this.pickerVal = s.pickerVal; this.pickerAlpha = s.pickerAlpha;
            this.strokeWidth = s.strokeWidth; this.fillEnabled = s.fillEnabled;
            this.fillStyle = s.fillStyle; this.patternType = s.patternType;
            this.strokeEnabled = s.strokeEnabled; this.strokeStyle = s.strokeStyle;
            this.opacityPct = s.opacityPct; this.blendMode = s.blendMode;
            this.polySides = s.polySides; this.sweepDeg = s.sweepDeg;
            this.cornerRadius = s.cornerRadius; this.textFontSize = s.textFontSize;
            this.textAlign = s.textAlign; this.textContent = s.textContent;
            this.showGrid = s.showGrid; this.darkMode = s.darkMode;
            this.inspectorOpen = s.inspectorOpen; this.transformOpen = s.transformOpen;
            this.appearanceOpen = s.appearanceOpen; this.fillOpen = s.fillOpen; this.strokeOpen = s.strokeOpen;
            this.canvasW = s.canvasW; this.canvasH = s.canvasH; this.zoomPct = s.zoomPct;
            this.panX = s.panX; this.panY = s.panY; this.selectedIndex = s.selectedIndex;
            this.selX = s.selX; this.selY = s.selY; this.selW = s.selW; this.selH = s.selH; this.selRot = s.selRot;
            this.popover = s.popover; this.shapeCount = s.shapeCount;
            this.canUndo = s.canUndo; this.canRedo = s.canRedo;
            this.strokeCap = s.strokeCap; this.strokeJoin = s.strokeJoin; this.gradientDeg = s.gradientDeg;
            this.layers = s.layers; this.activeLayerId = s.activeLayerId;
        }

        UiState build() {
            return new UiState(activeTool, eyedropperActive, strokeColor, fillColor, editingStrokeColor,
                    pickerHue, pickerSat, pickerVal, pickerAlpha, strokeWidth, fillEnabled, fillStyle, patternType,
                    strokeEnabled, strokeStyle, opacityPct, blendMode, polySides, sweepDeg, cornerRadius,
                    textFontSize, textAlign, textContent, showGrid, darkMode,
                    inspectorOpen, transformOpen, appearanceOpen, fillOpen, strokeOpen,
                    canvasW, canvasH, zoomPct, panX, panY, selectedIndex, selX, selY, selW, selH, selRot,
                    popover, shapeCount, canUndo, canRedo, strokeCap, strokeJoin, gradientDeg,
                    layers, activeLayerId);
        }
    }

    private final State<UiState> uiState;
    private final State<DrawingDoc> doc = State.of(DrawingDoc.empty());
    private final State<int[]> cursorPos = State.of(new int[]{ -1, -1 });

    public final SnackbarHost.Controller snackbar = new SnackbarHost.Controller();
    private HostPump pump;

    private final Deque<DrawingDoc> undoStack = new ArrayDeque<>();
    private final Deque<DrawingDoc> redoStack = new ArrayDeque<>();

    // Drag & multi-step drawing state
    private DragMode dragMode = DragMode.NONE;
    private float startX, startY;
    private float[] strokeBuf = new float[256];
    private int strokePts;

    // Multi-point Polyline / Polygon / Bezier builder state
    private float[] polyBuf = new float[128];
    private int polyCount;
    private boolean polyPressed;
    private boolean polyJustCommittedByLongPress;

    // 2-step Arc state
    private ArcPhase arcPhase = ArcPhase.IDLE;
    private float arcCx, arcCy, arcR, arcStartDeg, arcSweepDeg;

    private boolean panningBackdrop;
    private float panStartScreenX, panStartScreenY;
    private int panBaseX, panBaseY;

    private DrawingDoc dragStartDoc;
    private ShapeItem dragOrigShape;
    private List<ShapeItem> dragOrigShapes;
    private int[] dragMultiIndices;
    private float[] dragOrigBounds;
    private int dragShapeIndex = -1;
    private int resizeHandle = -1;
    private int editNodeIndex = -1;
    private int editAngleHandle = -1; // 0 = startDeg, 1 = endDeg
    private boolean shapeMutatedDuringDrag;
    private boolean pickerUndoCaptured;
    private boolean eraserUndoCaptured;

    public PaintStore() {
        int accent = 0xFF0067C0;
        float[] hsva = PaintTheme.argbToHsva(accent);
        boolean savedDark = false;
        if (System.getenv("DEMO_SELFTEST") == null && !Boolean.getBoolean("lvjb.paint.resetPrefs")) {
            savedDark = loadDarkModePref();
        }
        this.uiState = State.of(new UiState(
                Tool.SELECT, false,
                accent, accent, false,
                hsva[0], hsva[1], hsva[2], Math.round(hsva[3] * 255f),
                2f, true, FillStyle.PATTERN, PatternType.UP_DIAGONAL,
                true, StrokeStyle.SOLID,
                85, BlendMode.NORMAL, 6, 270f,
                14f, 24, 0, "Vector Text",
                true, savedDark,
                true, true, true, true, true,
                PaintModel.DEFAULT_CANVAS_W, PaintModel.DEFAULT_CANVAS_H, 100, 0, 0,
                -1, 0, 0, 0, 0, 0,
                ActivePopover.NONE, 0, false, false,
                Stroke.Cap.ROUND, Stroke.Join.ROUND, Float.NaN,
                Collections.singletonList(Layer.base()), 0));
    }

    public void attachPump(HostPump pump) { this.pump = pump; }

    public void showToast(String message) {
        if (pump != null) snackbar.show(pump, message, 2200L);
        else snackbar.show(message);
    }

    public ReadState<UiState> ui() { return uiState; }
    public ReadState<DrawingDoc> doc() { return doc; }
    public ReadState<int[]> cursorPos() { return cursorPos; }

    // --- Popovers & Inspector toggles ---

    public void togglePopover(ActivePopover target) {
        pickerUndoCaptured = false;
        Builder b = uiState.peek().toBuilder();
        b.popover = (b.popover == target) ? ActivePopover.NONE : target;
        uiState.set(b.build());
    }

    public void openColorPicker(boolean forStroke) {
        pickerUndoCaptured = false;
        UiState s = uiState.peek();
        int col = forStroke ? s.strokeColor : s.fillColor;
        float[] hsva = PaintTheme.argbToHsva(col);
        Builder b = s.toBuilder();
        boolean closing = (s.popover == ActivePopover.COLOR_PICKER && s.editingStrokeColor == forStroke);
        b.editingStrokeColor = forStroke;
        b.pickerHue = hsva[0]; b.pickerSat = hsva[1]; b.pickerVal = hsva[2];
        b.pickerAlpha = Math.round(hsva[3] * 255f);
        b.popover = closing ? ActivePopover.NONE : ActivePopover.COLOR_PICKER;
        uiState.set(b.build());
    }

    public void dismissPopover() {
        pickerUndoCaptured = false;
        UiState s = uiState.peek();
        if (s.popover == ActivePopover.NONE) return;
        Builder b = s.toBuilder();
        b.popover = ActivePopover.NONE;
        uiState.set(b.build());
    }

    public void toggleInspector() {
        Builder b = uiState.peek().toBuilder();
        b.inspectorOpen = !b.inspectorOpen;
        b.popover = ActivePopover.NONE;
        uiState.set(b.build());
    }

    public void toggleSection(int sec) {
        Builder b = uiState.peek().toBuilder();
        if (sec == 0) b.transformOpen = !b.transformOpen;
        else if (sec == 1) b.appearanceOpen = !b.appearanceOpen;
        else if (sec == 2) b.fillOpen = !b.fillOpen;
        else if (sec == 3) b.strokeOpen = !b.strokeOpen;
        uiState.set(b.build());
    }

    // --- Tool Selection (Issue #5: auto-enable stroke for curves!) ---

    public void selectTool(Tool tool) {
        // Commit any in-progress multi-point Polyline/Polygon/Bezier before switching
        commitActiveMultiPointIfReady();
        cancelArcGuide();

        UiState s = uiState.peek();
        int nextSel = (tool == Tool.SELECT) ? s.selectedIndex : -1;
        if (nextSel != doc.peek().selectedIndex) {
            doc.set(doc.peek().withSelected(nextSel));
        }
        Builder b = s.toBuilder();
        b.activeTool = tool;
        b.eyedropperActive = false;
        b.selectedIndex = nextSel;
        b.popover = ActivePopover.NONE;

        // Issue #5: Enable stroke by default whenever selecting a curve / brush / marker
        if (tool.isCurve() || tool == Tool.BRUSH || tool == Tool.MARKER) {
            b.strokeEnabled = true;
            if (b.strokeStyle == StrokeStyle.NONE) b.strokeStyle = StrokeStyle.SOLID;
        }
        uiState.set(b.build());

        if (tool == Tool.POLYLINE) showToast("Polyline: tap points, long-press to finish");
        else if (tool == Tool.POLYGON) showToast("Polygon: tap vertices, long-press to close");
        else if (tool == Tool.BEZIER) showToast("Bezier: tap 4 control points (P0, C1, C2, P3)");
        else if (tool == Tool.ARC) showToast("Arc: drag to define dotted circle, then tap start & end");
    }

    public void toggleEyedropper() {
        Builder b = uiState.peek().toBuilder();
        b.eyedropperActive = !b.eyedropperActive;
        b.popover = ActivePopover.NONE;
        uiState.set(b.build());
        if (b.eyedropperActive) showToast("Eyedropper active — click canvas to pick color");
    }

    // --- Real Text Input (Issue #2) ---

    public void setTextContent(String text) {
        String safe = text == null ? "" : text;
        Builder b = uiState.peek().toBuilder();
        b.textContent = safe;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void appendTextChar(char ch) {
        UiState s = uiState.peek();
        String cur = s.textContent != null ? s.textContent : "";
        if (cur.length() >= 48) return;
        setTextContent(cur + ch);
    }

    public void backspaceTextChar() {
        UiState s = uiState.peek();
        String cur = s.textContent != null ? s.textContent : "";
        if (cur.isEmpty()) return;
        setTextContent(cur.substring(0, cur.length() - 1));
    }

    public void onTextKey(int key) {
        if (key == KeyCode.BACKSPACE || key == KeyCode.DEL) {
            backspaceTextChar();
        } else if (key == KeyCode.ENTER || key == KeyCode.ESC) {
            dismissPopover();
        } else if (key >= 32 && key <= 126) {
            appendTextChar((char) key);
        }
    }

    // --- Color, Fill, Pattern, Stroke, Opacity, Blend, Transform setters ---

    public void setPickerHsva(float h, float sat, float val, int alpha) {
        UiState s = uiState.peek();
        float ch = ((h % 360f) + 360f) % 360f;
        float cs = clamp(sat, 0f, 1f);
        float cv = clamp(val, 0f, 1f);
        int ca = Math.max(0, Math.min(255, alpha));
        int argb = PaintTheme.hsvToArgb(ch, cs, cv, ca);

        Builder b = s.toBuilder();
        b.pickerHue = ch; b.pickerSat = cs; b.pickerVal = cv; b.pickerAlpha = ca;
        if (s.editingStrokeColor) b.strokeColor = argb;
        else b.fillColor = argb;
        applyBuilderStyleToSelected(b, !pickerUndoCaptured);
        pickerUndoCaptured = true;
        uiState.set(b.build());
    }

    public void adjustRgbChannel(int channel, int delta) {
        UiState s = uiState.peek();
        int argb = s.activePickerColor();
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF, g = (argb >>> 8) & 0xFF, bCol = argb & 0xFF;
        if (channel == 0) r = Math.max(0, Math.min(255, r + delta));
        else if (channel == 1) g = Math.max(0, Math.min(255, g + delta));
        else bCol = Math.max(0, Math.min(255, bCol + delta));
        int next = (a << 24) | (r << 16) | (g << 8) | bCol;
        float[] hsva = PaintTheme.argbToHsva(next);
        setPickerHsva(hsva[0], hsva[1], hsva[2], a);
    }

    public void toggleFillEnabled() {
        Builder b = uiState.peek().toBuilder();
        b.fillEnabled = !b.fillEnabled;
        if (b.fillEnabled && b.fillStyle == FillStyle.NONE) b.fillStyle = FillStyle.SOLID;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void selectFillStyle(FillStyle style) {
        Builder b = uiState.peek().toBuilder();
        b.fillStyle = style;
        b.fillEnabled = (style != FillStyle.NONE);
        b.popover = ActivePopover.NONE;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void selectPatternType(PatternType pat) {
        Builder b = uiState.peek().toBuilder();
        b.patternType = pat;
        b.fillStyle = FillStyle.PATTERN;
        b.fillEnabled = true;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void toggleStrokeEnabled() {
        Builder b = uiState.peek().toBuilder();
        b.strokeEnabled = !b.strokeEnabled;
        if (b.strokeEnabled && b.strokeStyle == StrokeStyle.NONE) b.strokeStyle = StrokeStyle.SOLID;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void selectStrokeStyle(StrokeStyle style) {
        Builder b = uiState.peek().toBuilder();
        b.strokeStyle = style;
        b.strokeEnabled = (style != StrokeStyle.NONE);
        b.popover = ActivePopover.NONE;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void adjustStrokeWidth(float delta) {
        Builder b = uiState.peek().toBuilder();
        b.strokeWidth = clamp(Math.round((b.strokeWidth + delta) * 2f) / 2f, 0.5f, 100f);
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void setOpacityPct(int pct) {
        Builder b = uiState.peek().toBuilder();
        b.opacityPct = Math.max(0, Math.min(100, pct));
        applyBuilderStyleToSelected(b, !pickerUndoCaptured);
        pickerUndoCaptured = true;
        uiState.set(b.build());
    }

    public void releaseOpacityDrag() { pickerUndoCaptured = false; }

    public void selectBlendMode(BlendMode mode) {
        Builder b = uiState.peek().toBuilder();
        b.blendMode = mode;
        b.popover = ActivePopover.NONE;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    /** Stroke end-cap (lesson 137). */
    public void selectStrokeCap(Stroke.Cap cap) {
        Builder b = uiState.peek().toBuilder();
        b.strokeCap = cap;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    /** Stroke corner-join (lesson 137). */
    public void selectStrokeJoin(Stroke.Join join) {
        Builder b = uiState.peek().toBuilder();
        b.strokeJoin = join;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    /** Rotate the linear-gradient direction; NaN starts at 45deg (lesson 137). */
    public void adjustGradientDeg(float delta) {
        Builder b = uiState.peek().toBuilder();
        float cur = Float.isNaN(b.gradientDeg) ? 45f : b.gradientDeg;
        b.gradientDeg = ((cur + delta) % 360f + 360f) % 360f;
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void adjustPolySides(int delta) {
        Builder b = uiState.peek().toBuilder();
        b.polySides = Math.max(3, Math.min(12, b.polySides + delta));
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void adjustSweepDeg(float delta) {
        Builder b = uiState.peek().toBuilder();
        b.sweepDeg = clamp(b.sweepDeg + delta, 15f, 350f);
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void adjustCornerRadius(float delta) {
        Builder b = uiState.peek().toBuilder();
        b.cornerRadius = clamp(b.cornerRadius + delta, 0f, 64f);
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    /** Issue #3: Font size up to 96px (rendered as true vector glyphs). */
    public void adjustTextFontSize(int delta) {
        Builder b = uiState.peek().toBuilder();
        b.textFontSize = Math.max(12, Math.min(96, b.textFontSize + delta));
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public void setTextAlign(int align) {
        Builder b = uiState.peek().toBuilder();
        b.textAlign = Math.max(0, Math.min(2, align));
        applyBuilderStyleToSelected(b, true);
        uiState.set(b.build());
    }

    public Path exportSvg() {
        UiState s = uiState.peek();
        String svg = doc.peek().toSvg(s.canvasW, s.canvasH);
        try {
            // Termux /tmp (java.io.tmpdir) is not writable; export under user.home like prefFile().
            Path out = Paths.get(System.getProperty("user.home", "."), "paint-vector-studio-export.svg");
            Files.write(out, svg.getBytes(StandardCharsets.UTF_8));
            dismissPopover();
            showToast("Exported SVG: " + out.getFileName());
            return out;
        } catch (Exception e) {
            showToast("SVG export failed");
            return null;
        }
    }

    public void nudgeSelectedTransform(int dx, int dy, int dw, int dh, int dRot) {
        DrawingDoc cur = doc.peek();
        if (cur.selectedIndex < 0 || cur.selectedIndex >= cur.shapes.size()) return;
        ShapeItem orig = cur.shapes.get(cur.selectedIndex);
        ShapeItem next = orig;
        if (dx != 0 || dy != 0) next = next.translated(dx, dy);
        if (dw != 0 || dh != 0) {
            float[] bounds = next.bounds();
            next = next.resized(bounds[0], bounds[1], bounds[2], bounds[3],
                    bounds[0], bounds[1], Math.max(bounds[0] + 16, bounds[2] + dw),
                    Math.max(bounds[1] + 16, bounds[3] + dh));
        }
        if (dRot != 0) next = next.withRotation(next.rotationDeg + dRot);
        pushUndo(cur);
        doc.set(cur.replaceShape(cur.selectedIndex, next, false));
        syncFromDoc(uiState.peek().popover);
    }

    public void deleteSelectedShape() {
        DrawingDoc cur = doc.peek();
        if (cur.selectedIndex < 0 || cur.selectedIndex >= cur.shapes.size()) return;
        pushUndo(cur);
        doc.set(cur.removeShape(cur.selectedIndex));
        syncFromDoc(ActivePopover.NONE);
        showToast("Deleted element");
    }

    public void duplicateSelectedShape() {
        DrawingDoc cur = doc.peek();
        if (cur.selectedIndex < 0 || cur.selectedIndex >= cur.shapes.size()) return;
        pushUndo(cur);
        ShapeItem copy = cur.shapes.get(cur.selectedIndex).translated(24f, 24f);
        doc.set(cur.commitShape(copy).withSelected(cur.shapes.size()));
        syncFromDoc(ActivePopover.NONE);
        showToast("Duplicated element");
    }

    private void applyBuilderStyleToSelected(Builder b, boolean pushHistory) {
        DrawingDoc cur = doc.peek();
        if (cur.selectedIndex < 0 || cur.selectedIndex >= cur.shapes.size()) return;
        ShapeItem orig = cur.shapes.get(cur.selectedIndex);
        FillStyle effFill = b.fillEnabled ? b.fillStyle : FillStyle.NONE;
        StrokeStyle effStroke = b.strokeEnabled ? b.strokeStyle : StrokeStyle.NONE;
        ShapeItem updated = orig.withStyle(b.strokeColor, b.fillColor, b.strokeWidth,
                effFill, b.patternType, effStroke, b.opacityPct, b.blendMode,
                b.polySides, b.sweepDeg, b.cornerRadius, b.textContent, b.textFontSize, b.textAlign)
                .withCapJoin(b.strokeCap, b.strokeJoin).withGradientDeg(b.gradientDeg);
        if (pushHistory) pushUndo(cur);
        doc.set(cur.replaceShape(cur.selectedIndex, updated, false));
        b.shapeCount = doc.peek().shapes.size();
        b.canUndo = !undoStack.isEmpty();
        b.canRedo = !redoStack.isEmpty();
    }

    // --- Grid, Dark Mode, Zoom, Pan, Resize ---

    public void toggleGrid() {
        Builder b = uiState.peek().toBuilder();
        b.showGrid = !b.showGrid;
        doc.set(doc.peek().withShowGrid(b.showGrid));
        uiState.set(b.build());
    }

    public void toggleDarkMode() {
        Builder b = uiState.peek().toBuilder();
        b.darkMode = !b.darkMode;
        if (System.getenv("DEMO_SELFTEST") == null) {
            saveDarkModePref(b.darkMode);
        }
        uiState.set(b.build());
    }

    private static Path prefFile() {
        return Paths.get(System.getProperty("user.home", "."), ".lvjb-paint-studio.properties");
    }

    private static boolean loadDarkModePref() {
        Path p = prefFile();
        if (!Files.isRegularFile(p)) return false;
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(p)) {
            props.load(in);
            return Boolean.parseBoolean(props.getProperty("darkMode", "false"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void saveDarkModePref(boolean dark) {
        Properties props = new Properties();
        props.setProperty("darkMode", Boolean.toString(dark));
        try (OutputStream out = Files.newOutputStream(prefFile())) {
            props.store(out, "Paint Vector Studio V2 preferences");
        } catch (Throwable ignored) {}
    }

    public void zoomIn() {
        int cur = uiState.peek().zoomPct;
        for (int z : ZOOM_STEPS) { if (z > cur) { setZoomPct(z); return; } }
    }

    public void zoomOut() {
        int cur = uiState.peek().zoomPct;
        for (int i = ZOOM_STEPS.length - 1; i >= 0; i--) {
            if (ZOOM_STEPS[i] < cur) { setZoomPct(ZOOM_STEPS[i]); return; }
        }
    }

    public void setZoomPct(int pct) {
        Builder b = uiState.peek().toBuilder();
        b.zoomPct = Math.max(25, Math.min(400, pct));
        b.popover = ActivePopover.NONE;
        uiState.set(b.build());
    }

    public void fitToScreen(int workW, int workH) {
        UiState s = uiState.peek();
        float availW = Math.max(200, workW - 44);
        float availH = Math.max(160, workH - 36);
        float scale = Math.min(availW / s.canvasW, availH / s.canvasH);
        int pct = Math.max(25, Math.min(400, Math.round(scale * 100f)));
        if (Math.abs(pct - 100) <= 4) pct = 100;
        Builder b = s.toBuilder();
        b.zoomPct = pct; b.panX = 0; b.panY = 0; b.popover = ActivePopover.NONE;
        uiState.set(b.build());
    }

    public void setPan(int panX, int panY) {
        UiState s = uiState.peek();
        int cx = Math.max(-1600, Math.min(1600, panX));
        int cy = Math.max(-1200, Math.min(1200, panY));
        if (cx == s.panX && cy == s.panY) return;
        Builder b = s.toBuilder();
        b.panX = cx; b.panY = cy;
        uiState.set(b.build());
    }

    public void onBackdropPressing(int screenX, int screenY) {
        UiState s = uiState.peek();
        if (!panningBackdrop) {
            panningBackdrop = true;
            panStartScreenX = screenX; panStartScreenY = screenY;
            panBaseX = s.panX; panBaseY = s.panY;
        }
        setPan(panBaseX + Math.round(screenX - panStartScreenX),
               panBaseY + Math.round(screenY - panStartScreenY));
    }

    public void onBackdropRelease() { panningBackdrop = false; }

    public void resizeCanvas(int newW, int newH) {
        Builder b = uiState.peek().toBuilder();
        b.canvasW = Math.max(320, Math.min(1920, newW));
        b.canvasH = Math.max(200, Math.min(1080, newH));
        b.panX = 0; b.panY = 0; b.popover = ActivePopover.NONE;
        uiState.set(b.build());
        showToast("Canvas resized to " + b.canvasW + " x " + b.canvasH);
    }

    public void setCanvasBackground(int argb) {
        DrawingDoc cur = doc.peek();
        if (cur.canvasBg == argb) return;
        pushUndo(cur);
        doc.set(cur.withCanvasBg(argb));
        syncFromDoc(uiState.peek().popover);
    }

    // --- Clear / Gallery / Undo / Redo ---

    public void requestClear() {
        DrawingDoc cur = doc.peek();
        if (cur.shapes.isEmpty() && cur.canvasBg == 0xFFFFFFFF) {
            showToast("Canvas is already empty");
            return;
        }
        Builder b = uiState.peek().toBuilder();
        b.popover = ActivePopover.CONFIRM_CLEAR;
        uiState.set(b.build());
    }

    public void dismissClear() { dismissPopover(); }

    public void confirmClear() {
        polyCount = 0;
        arcPhase = ArcPhase.IDLE;
        DrawingDoc cur = doc.peek();
        if (!cur.shapes.isEmpty() || cur.canvasBg != 0xFFFFFFFF) {
            pushUndo(cur);
            doc.set(new DrawingDoc(Collections.emptyList(), null, -1, null, null, null,
                    0xFFFFFFFF, cur.showGrid, -1, -1, 4, false, cur.layers, cur.activeLayerId, cur.revision + 1));
        }
        syncFromDoc(ActivePopover.NONE);
        showToast("Canvas cleared");
    }

    public void loadGalleryPreset(GalleryPreset preset, float canvasW, float canvasH) {
        polyCount = 0;
        arcPhase = ArcPhase.IDLE;
        DrawingDoc cur = doc.peek();
        pushUndo(cur);
        List<ShapeItem> art = PaintModel.presetArtwork(preset, canvasW, canvasH);
        int selIdx = (preset == GalleryPreset.FLUENT_HEX && !art.isEmpty()) ? 0 : -1;
        doc.set(cur.withShapes(art, selIdx));
        if (selIdx >= 0) {
            Builder b = uiState.peek().toBuilder();
            b.activeTool = Tool.SELECT;
            uiState.set(b.build());
        }
        syncFromDoc(ActivePopover.NONE);
        showToast("Loaded \"" + preset.title + "\" (" + art.size() + " obj)");
    }

    /** Load an arbitrary committed document (comprehensive-test / gallery helper).
     *  Mirrors {@link #loadGalleryPreset} but takes caller-built shapes. */
    public void loadShapes(List<ShapeItem> shapes) {
        polyCount = 0;
        arcPhase = ArcPhase.IDLE;
        DrawingDoc cur = doc.peek();
        pushUndo(cur);
        doc.set(cur.withShapes(new ArrayList<>(shapes), -1));
        syncFromDoc(ActivePopover.NONE);
    }

    /** Load a full document snapshot (layer-regression / test helper, lesson 141). */
    public void loadDoc(DrawingDoc d) {
        polyCount = 0;
        arcPhase = ArcPhase.IDLE;
        pushUndo(doc.peek());
        doc.set(d);
        syncFromDoc(ActivePopover.NONE);
    }

    public void newBlankCanvas() {
        polyCount = 0;
        arcPhase = ArcPhase.IDLE;
        DrawingDoc cur = doc.peek();
        if (!cur.shapes.isEmpty() || cur.canvasBg != 0xFFFFFFFF) {
            pushUndo(cur);
            doc.set(new DrawingDoc(Collections.emptyList(), null, -1, null, null, null,
                    0xFFFFFFFF, cur.showGrid, -1, -1, 4, false, cur.layers, cur.activeLayerId, cur.revision + 1));
        }
        syncFromDoc(ActivePopover.NONE);
        showToast("Created new blank canvas");
    }

    // ---- layer commands (lesson 141) ----
    public void addLayer() {
        pushUndo(doc.peek());
        doc.set(doc.peek().addLayer());
        syncFromDoc(uiState.peek().popover);
        showToast("Layer added");
    }
    public void selectLayer(int id) {
        doc.set(doc.peek().selectLayer(id));
        syncFromDoc(uiState.peek().popover);
    }
    public void deleteLayer(int id) {
        DrawingDoc cur = doc.peek();
        if (cur.layers.size() <= 1) { showToast("Cannot delete the only layer"); return; }
        pushUndo(cur);
        doc.set(cur.removeLayer(id));
        syncFromDoc(ActivePopover.NONE);
        showToast("Layer deleted");
    }
    public void toggleLayerVisible(int id) {
        DrawingDoc cur = doc.peek();
        Layer l = cur.layerById(id);
        pushUndo(cur);
        doc.set(cur.updateLayer(l.withVisible(!l.visible)));
        syncFromDoc(uiState.peek().popover);
    }
    public void setLayerOpacity(int id, int pct) {
        DrawingDoc cur = doc.peek();
        doc.set(cur.updateLayer(cur.layerById(id).withOpacity(pct)));
        syncFromDoc(uiState.peek().popover);
    }
    public void moveLayer(int id, int delta) {
        pushUndo(doc.peek());
        doc.set(doc.peek().moveLayer(id, delta));
        syncFromDoc(uiState.peek().popover);
    }
    public void moveSelectedToLayer(int layerId) {
        DrawingDoc cur = doc.peek();
        if (cur.selectedIndex < 0) { showToast("Select a shape first"); return; }
        pushUndo(cur);
        doc.set(cur.moveShapeToLayer(cur.selectedIndex, layerId));
        syncFromDoc(uiState.peek().popover);
    }
    public void renameLayer(int id, String name) {
        DrawingDoc cur = doc.peek();
        doc.set(cur.updateLayer(cur.layerById(id).withName(name)));
        syncFromDoc(uiState.peek().popover);
    }

    public void undo() {
        if (undoStack.isEmpty()) return;
        DrawingDoc cur = doc.peek();
        redoStack.push(cur);
        doc.set(undoStack.pop().withShowGrid(uiState.peek().showGrid));
        syncFromDoc(uiState.peek().popover);
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        DrawingDoc cur = doc.peek();
        undoStack.push(cur);
        doc.set(redoStack.pop().withShowGrid(uiState.peek().showGrid));
        syncFromDoc(uiState.peek().popover);
    }

    // --- Pointer pipeline ---

    public void onPointerMove(float screenX, float screenY, float localX, float localY,
                              float canvasW, float canvasH, float zoom) {
        float x = clamp(localX, 0, canvasW);
        float y = clamp(localY, 0, canvasH);
        cursorPos.set(new int[]{ Math.round(x), Math.round(y) });

        UiState s = uiState.peek();
        if (s.eyedropperActive) {
            if (dragMode == DragMode.NONE) {
                dragMode = DragMode.DRAW;
                int picked = doc.peek().sampleColorAt(x, y);
                float[] hsva = PaintTheme.argbToHsva(picked);
                Builder b = s.toBuilder();
                b.eyedropperActive = false;
                if (s.editingStrokeColor) b.strokeColor = picked;
                else b.fillColor = picked;
                b.pickerHue = hsva[0]; b.pickerSat = hsva[1]; b.pickerVal = hsva[2];
                b.pickerAlpha = Math.round(hsva[3] * 255f);
                applyBuilderStyleToSelected(b, true);
                uiState.set(b.build());
                showToast("Picked " + PaintTheme.formatHex(picked));
            }
            return;
        }

        if (s.activeTool == Tool.HAND) {
            if (dragMode == DragMode.NONE) {
                dragMode = DragMode.PAN;
                panStartScreenX = screenX; panStartScreenY = screenY;
                panBaseX = s.panX; panBaseY = s.panY;
            }
            setPan(panBaseX + Math.round(screenX - panStartScreenX),
                   panBaseY + Math.round(screenY - panStartScreenY));
            return;
        }

        if (s.activeTool == Tool.SELECT) {
            handleSelectMoveResizeRotate(s, screenX, screenY, localX, localY, zoom);
            return;
        }

        if (s.activeTool == Tool.ERASER) {
            DrawingDoc cur = doc.peek();
            int hit = cur.hitTestShape(x, y);
            if (hit >= 0) {
                if (!eraserUndoCaptured) { pushUndo(cur); eraserUndoCaptured = true; }
                doc.set(cur.removeShape(hit));
                syncFromDoc(ActivePopover.NONE);
            }
            return;
        }

        if (s.activeTool == Tool.TEXT) {
            if (dragMode == DragMode.NONE) {
                dragMode = DragMode.DRAW;
                DrawingDoc cur = doc.peek();
                pushUndo(cur);
                ShapeItem tb = ShapeItem.textBox(s.textContent, s.textFontSize, s.textAlign, s.fillColor, s.opacityPct, x, y);
                doc.set(cur.commitShape(tb).withSelected(cur.shapes.size()));
                Builder b = s.toBuilder();
                b.activeTool = Tool.SELECT;
                b.popover = ActivePopover.TEXT_EDITOR; // Issue #2: open Text Editor immediately on creation!
                uiState.set(b.build());
                syncFromDoc(ActivePopover.TEXT_EDITOR);
            }
            return;
        }

        if (s.activeTool == Tool.BUCKET) {
            if (dragMode == DragMode.NONE) {
                dragMode = DragMode.DRAW;
                DrawingDoc cur = doc.peek();
                if (cur.canvasBg != s.fillColor) {
                    pushUndo(cur);
                    doc.set(cur.withCanvasBg(s.fillColor));
                    syncFromDoc(s.popover);
                    showToast("Canvas background filled");
                }
            }
            return;
        }

        // Issues #7, #8, #12: Interactive multi-point Polyline / Polygon / Bezier
        if (s.activeTool.isNodeEditable()) {
            handleMultiPointMove(s, x, y);
            return;
        }

        // Issue #9: 2-step Arc (dotted circle -> start angle -> end angle)
        if (s.activeTool == Tool.ARC) {
            handleArcMove(s, x, y);
            return;
        }

        // Standard drag-to-draw (Brush, Marker, Line, Rect, Round, Circle, Ellipse, Sector, Tri, RegPoly, Star)
        float gx = (!isFreehand(s.activeTool) && s.showGrid) ? snap24(x, canvasW) : x;
        float gy = (!isFreehand(s.activeTool) && s.showGrid) ? snap24(y, canvasH) : y;

        if (dragMode == DragMode.NONE) {
            dragMode = DragMode.DRAW;
            startX = gx; startY = gy;
            strokePts = 0;
            appendPoint(x, y);
        } else if (isFreehand(s.activeTool)) {
            float lx = strokeBuf[(strokePts - 1) * 2], ly = strokeBuf[(strokePts - 1) * 2 + 1];
            float dx = x - lx, dy = y - ly;
            if (dx * dx + dy * dy >= 4f) appendPoint(x, y);
        }

        ShapeItem preview = buildShape(s, gx, gy);
        float radius = Math.max(3f, s.strokeWidth * 0.5f);
        doc.set(doc.peek().withPreview(preview, gx, gy, radius));
    }

    /** Long press finishes Polyline or closes Polygon (Issues #7 & #12). */
    public void onPointerLongPress() {
        UiState s = uiState.peek();
        if (s.activeTool.isNodeEditable() && polyCount >= 2) {
            polyJustCommittedByLongPress = true;
            commitActiveMultiPointIfReady();
        }
    }

    private void handleMultiPointMove(UiState s, float x, float y) {
        if (polyJustCommittedByLongPress) return;
        if (!polyPressed) {
            polyPressed = true;
            ensurePolyBuf(polyCount + 1);
            polyBuf[polyCount * 2] = x;
            polyBuf[polyCount * 2 + 1] = y;
            polyCount++;
        } else if (polyCount > 0) {
            // Follow touch / mouse smoothly for the active node
            polyBuf[(polyCount - 1) * 2] = x;
            polyBuf[(polyCount - 1) * 2 + 1] = y;
        }
        ShapeItem preview = buildMultiPointShape(s);
        doc.set(doc.peek().withPreview(preview, x, y, 4f));
    }

    private void handleArcMove(UiState s, float x, float y) {
        if (arcPhase == ArcPhase.IDLE) {
            arcPhase = ArcPhase.DEFINE_CIRCLE;
            arcCx = x; arcCy = y; arcR = 12f;
            doc.set(doc.peek().withArcGuide(new float[]{ arcCx, arcCy, arcR, Float.NaN }, null));
        } else if (arcPhase == ArcPhase.DEFINE_CIRCLE) {
            arcR = Math.max(12f, (float) Math.hypot(x - arcCx, y - arcCy));
            doc.set(doc.peek().withArcGuide(new float[]{ arcCx, arcCy, arcR, Float.NaN }, null));
        } else if (arcPhase == ArcPhase.PICK_START) {
            arcStartDeg = (float) Math.toDegrees(Math.atan2(y - arcCy, x - arcCx));
            doc.set(doc.peek().withArcGuide(new float[]{ arcCx, arcCy, arcR, arcStartDeg }, null));
        } else if (arcPhase == ArcPhase.PICK_END) {
            float endDeg = (float) Math.toDegrees(Math.atan2(y - arcCy, x - arcCx));
            arcSweepDeg = ((endDeg - arcStartDeg) % 360f + 360f) % 360f;
            if (arcSweepDeg < 12f) arcSweepDeg = 12f;
            ShapeItem arcPreview = ShapeItem.geometry(Tool.ARC, s.strokeColor, s.fillColor,
                    s.strokeWidth, FillStyle.NONE, s.patternType, s.effectiveStrokeStyle(),
                    s.opacityPct, s.blendMode, 0f, 6, arcStartDeg, arcSweepDeg, 0f,
                    arcCx - arcR, arcCy, arcCx + arcR, arcCy);
            doc.set(doc.peek().withArcGuide(new float[]{ arcCx, arcCy, arcR, arcStartDeg }, arcPreview));
        }
    }

    private void commitActiveMultiPointIfReady() {
        UiState s = uiState.peek();
        if (!s.activeTool.isNodeEditable() || polyCount == 0) {
            polyCount = 0; polyPressed = false;
            return;
        }
        int minPts = (s.activeTool == Tool.POLYGON) ? 3 : 2;
        if (polyCount >= minPts) {
            ShapeItem committed = buildMultiPointShape(s);
            DrawingDoc cur = doc.peek();
            pushUndo(cur.withPreview(null, -1, -1, cur.cursorRadius));
            doc.set(cur.commitShape(committed));
            syncFromDoc(ActivePopover.NONE);
            showToast(s.activeTool.label + " created (" + polyCount + " nodes)");
        } else {
            doc.set(doc.peek().withPreview(null, -1, -1, 4f));
        }
        polyCount = 0;
        polyPressed = false;
    }

    private void cancelArcGuide() {
        arcPhase = ArcPhase.IDLE;
        if (doc.peek().arcGuide != null) {
            doc.set(doc.peek().withArcGuide(null, null));
        }
    }

    private ShapeItem buildMultiPointShape(UiState s) {
        float[] pts = Arrays.copyOf(polyBuf, polyCount * 2);
        FillStyle fs = (s.activeTool == Tool.POLYGON) ? s.effectiveFillStyle() : FillStyle.NONE;
        StrokeStyle st = s.effectiveStrokeStyle();
        if (s.activeTool != Tool.POLYGON && st == StrokeStyle.NONE) st = StrokeStyle.SOLID;
        return ShapeItem.nodePath(s.activeTool, s.strokeColor, s.fillColor, s.strokeWidth,
                fs, s.patternType, st, s.opacityPct, s.blendMode, pts, polyCount)
                .withCapJoin(s.strokeCap, s.strokeJoin).withGradientDeg(s.gradientDeg);
    }

    private void handleSelectMoveResizeRotate(UiState s, float screenX, float screenY,
                                              float x, float y, float zoom) {
        if (dragMode == DragMode.NONE) {
            DrawingDoc cur = doc.peek();
            if (cur.selectedIndex >= 0 && cur.selectedIndex < cur.shapes.size()) {
                ShapeItem sel = cur.shapes.get(cur.selectedIndex);
                float[] b = sel.bounds();
                float tol = 14f / Math.max(0.25f, zoom);
                float[] loc = toShapeLocal(x, y, sel.rotationDeg, b);
                float lx = loc[0], ly = loc[1];

                // 1a. Node/control-point handle hit-test for Polyline / Polygon / Bezier (Issues #7, #8, #12)
                if (sel.tool.isNodeEditable() && sel.points != null) {
                    int nodeIdx = hitTestNodeHandle(lx, ly, sel, tol);
                    if (nodeIdx >= 0) {
                        dragMode = DragMode.EDIT_NODE;
                        dragStartDoc = cur;
                        dragOrigShape = sel;
                        dragOrigBounds = b;
                        dragShapeIndex = cur.selectedIndex;
                        editNodeIndex = nodeIdx;
                        shapeMutatedDuringDrag = false;
                        return;
                    }
                }

                // 1b. Start/End angle handle hit-test for Sector & Arc (Issues #9, #11)
                if (sel.tool == Tool.SECTOR || sel.tool == Tool.ARC) {
                    int angleH = hitTestAngleHandles(lx, ly, sel, b, tol);
                    if (angleH >= 0) {
                        dragMode = DragMode.EDIT_ANGLE;
                        dragStartDoc = cur;
                        dragOrigShape = sel;
                        dragOrigBounds = b;
                        dragShapeIndex = cur.selectedIndex;
                        editAngleHandle = angleH;
                        shapeMutatedDuringDrag = false;
                        return;
                    }
                }

                // 1c. Top rotation handle (in shape's rotated local space)
                float rotX = (b[0] + b[2]) * 0.5f;
                float rotY = b[1] - 26f / Math.max(0.25f, zoom);
                if (Math.hypot(lx - rotX, ly - rotY) <= tol) {
                    dragMode = DragMode.ROTATE_HANDLE;
                    dragStartDoc = cur;
                    dragOrigShape = sel;
                    dragOrigBounds = b;
                    dragShapeIndex = cur.selectedIndex;
                    shapeMutatedDuringDrag = false;
                    return;
                }

                // 1d. 8 resize handles (in shape's rotated local space)
                int handle = hitTest8Handles(lx, ly, b, tol);
                if (handle >= 0) {
                    dragMode = DragMode.RESIZE_HANDLE;
                    dragStartDoc = cur;
                    dragOrigShape = sel;
                    dragOrigBounds = b;
                    dragShapeIndex = cur.selectedIndex;
                    resizeHandle = handle;
                    shapeMutatedDuringDrag = false;
                    return;
                }
            }

            // 2. Hit-test shapes
            int hit = cur.hitTestShape(x, y);
            if (hit >= 0) {
                boolean partOfMulti = false;
                if (cur.multiSelected != null && cur.multiSelected.length > 1) {
                    for (int m : cur.multiSelected) if (m == hit) { partOfMulti = true; break; }
                }
                ShapeItem target = cur.shapes.get(hit);
                DrawingDoc selectedDoc = partOfMulti ? cur : cur.withSelected(hit);
                doc.set(selectedDoc);
                dragMode = DragMode.MOVE_SHAPE;
                dragStartDoc = selectedDoc;
                dragOrigShape = target;
                dragOrigShapes = partOfMulti ? new ArrayList<>(cur.shapes) : null;
                dragMultiIndices = partOfMulti ? cur.multiSelected : null;
                dragOrigBounds = target.bounds();
                dragShapeIndex = hit;
                startX = x; startY = y;
                shapeMutatedDuringDrag = false;
                syncFromDoc(ActivePopover.NONE);
                return;
            }

            // 3. Empty canvas -> deselect and start marquee box-select
            if (cur.selectedIndex >= 0 || cur.multiSelected != null) {
                doc.set(cur.withMarquee(null, null));
                syncFromDoc(ActivePopover.NONE);
            }
            dragMode = DragMode.MARQUEE;
            startX = x; startY = y;
            return;
        }

        if (dragMode == DragMode.EDIT_NODE && dragOrigShape != null) {
            float[] loc = dragOrigBounds != null
                    ? toShapeLocal(x, y, dragOrigShape.rotationDeg, dragOrigBounds)
                    : new float[]{ x, y };
            shapeMutatedDuringDrag = true;
            doc.set(doc.peek().replaceShape(dragShapeIndex, dragOrigShape.withNodeMoved(editNodeIndex, loc[0], loc[1]), false));
            return;
        }

        if (dragMode == DragMode.EDIT_ANGLE && dragOrigShape != null && dragOrigBounds != null) {
            float[] loc = toShapeLocal(x, y, dragOrigShape.rotationDeg, dragOrigBounds);
            float cx = (dragOrigBounds[0] + dragOrigBounds[2]) * 0.5f;
            float cy = (dragOrigBounds[1] + dragOrigBounds[3]) * 0.5f;
            float ang = (float) Math.toDegrees(Math.atan2(loc[1] - cy, loc[0] - cx));
            float newStart = dragOrigShape.startDeg;
            float newSweep = dragOrigShape.sweepDeg;
            if (editAngleHandle == 0) {
                float endDeg = dragOrigShape.startDeg + dragOrigShape.sweepDeg;
                newStart = ang;
                newSweep = ((endDeg - newStart) % 360f + 360f) % 360f;
            } else {
                newSweep = ((ang - dragOrigShape.startDeg) % 360f + 360f) % 360f;
            }
            newSweep = clamp(newSweep, 15f, 350f);
            shapeMutatedDuringDrag = true;
            doc.set(doc.peek().replaceShape(dragShapeIndex, dragOrigShape.withArcAngles(newStart, newSweep), false));
            return;
        }

        if (dragMode == DragMode.MARQUEE) {
            float[] rect = { startX, startY, x, y };
            DrawingDoc cur = doc.peek();
            List<Integer> hits = new ArrayList<>();
            for (int i = 0; i < cur.shapes.size(); i++) {
                if (cur.shapes.get(i).intersectsRect(startX, startY, x, y)) hits.add(i);
            }
            int[] multi = hits.isEmpty() ? null : new int[hits.size()];
            for (int i = 0; i < hits.size(); i++) multi[i] = hits.get(i);
            doc.set(cur.withMarquee(rect, multi));
            return;
        }

        if (dragMode == DragMode.ROTATE_HANDLE && dragOrigShape != null && dragOrigBounds != null) {
            float cx = (dragOrigBounds[0] + dragOrigBounds[2]) * 0.5f;
            float cy = (dragOrigBounds[1] + dragOrigBounds[3]) * 0.5f;
            float deg = (float) Math.toDegrees(Math.atan2(y - cy, x - cx)) + 90f;
            shapeMutatedDuringDrag = true;
            doc.set(doc.peek().replaceShape(dragShapeIndex, dragOrigShape.withRotation(deg), true));
            return;
        }

        if (dragMode == DragMode.MOVE_SHAPE && dragOrigShape != null) {
            float dx = x - startX, dy = y - startY;
            if (s.showGrid) { dx = Math.round(dx / 24f) * 24f; dy = Math.round(dy / 24f) * 24f; }
            if (Math.abs(dx) >= 0.5f || Math.abs(dy) >= 0.5f) {
                shapeMutatedDuringDrag = true;
                if (dragMultiIndices != null && dragOrigShapes != null) {
                    List<ShapeItem> movedAll = new ArrayList<>(dragOrigShapes);
                    for (int idx : dragMultiIndices) {
                        if (idx >= 0 && idx < movedAll.size()) {
                            movedAll.set(idx, dragOrigShapes.get(idx).translated(dx, dy));
                        }
                    }
                    doc.set(doc.peek().replaceShapes(movedAll, dragShapeIndex, dragMultiIndices));
                } else {
                    doc.set(doc.peek().replaceShape(dragShapeIndex, dragOrigShape.translated(dx, dy), false));
                }
            }
            return;
        }

        if (dragMode == DragMode.RESIZE_HANDLE && dragOrigShape != null && dragOrigBounds != null) {
            float[] loc = toShapeLocal(x, y, dragOrigShape.rotationDeg, dragOrigBounds);
            float lx = loc[0], ly = loc[1];
            float minX = dragOrigBounds[0], minY = dragOrigBounds[1];
            float maxX = dragOrigBounds[2], maxY = dragOrigBounds[3];
            float minDim = 16f;
            if (resizeHandle == 0 || resizeHandle == 6 || resizeHandle == 7) minX = Math.min(lx, maxX - minDim);
            if (resizeHandle == 2 || resizeHandle == 3 || resizeHandle == 4) maxX = Math.max(lx, minX + minDim);
            if (resizeHandle == 0 || resizeHandle == 1 || resizeHandle == 2) minY = Math.min(ly, maxY - minDim);
            if (resizeHandle == 4 || resizeHandle == 5 || resizeHandle == 6) maxY = Math.max(ly, minY + minDim);
            shapeMutatedDuringDrag = true;
            ShapeItem resized = dragOrigShape.resized(
                    dragOrigBounds[0], dragOrigBounds[1], dragOrigBounds[2], dragOrigBounds[3],
                    minX, minY, maxX, maxY);
            doc.set(doc.peek().replaceShape(dragShapeIndex, resized, false));
        }
    }

    public void onPointerRelease() {
        cursorPos.set(new int[]{ -1, -1 });
        eraserUndoCaptured = false;

        UiState s = uiState.peek();
        // Multi-point Polyline / Polygon / Bezier release handling
        if (s.activeTool.isNodeEditable() && (polyPressed || polyJustCommittedByLongPress)) {
            polyPressed = false;
            if (polyJustCommittedByLongPress) {
                polyJustCommittedByLongPress = false;
                return;
            }
            // Issue #8: Bezier auto-commits when reaching MAX_BEZIER_POINTS (4)
            if (s.activeTool == Tool.BEZIER && polyCount >= MAX_BEZIER_POINTS) {
                commitActiveMultiPointIfReady();
            }
            return;
        }

        // Issue #9: 2-step Arc phase transitions on release
        if (s.activeTool == Tool.ARC && arcPhase != ArcPhase.IDLE) {
            if (arcPhase == ArcPhase.DEFINE_CIRCLE) {
                arcPhase = ArcPhase.PICK_START;
                showToast("Arc step 2/3: tap start angle on circle");
            } else if (arcPhase == ArcPhase.PICK_START) {
                arcPhase = ArcPhase.PICK_END;
                showToast("Arc step 3/3: tap end angle on circle");
            } else if (arcPhase == ArcPhase.PICK_END) {
                DrawingDoc cur = doc.peek();
                if (cur.preview != null) {
                    pushUndo(cur.withArcGuide(null, null));
                    doc.set(cur.commitShape(cur.preview));
                    syncFromDoc(ActivePopover.NONE);
                    showToast("Arc created (" + Math.round(arcSweepDeg) + "\u00B0)");
                }
                arcPhase = ArcPhase.IDLE;
            }
            return;
        }

        if (dragMode == DragMode.NONE) return;
        DragMode ended = dragMode;
        dragMode = DragMode.NONE;

        if (ended == DragMode.MARQUEE) {
            DrawingDoc cur = doc.peek();
            doc.set(cur.withMarquee(null, cur.multiSelected));
            syncFromDoc(ActivePopover.NONE);
        } else if (ended == DragMode.DRAW) {
            DrawingDoc cur = doc.peek();
            if (cur.preview != null) {
                pushUndo(cur.withPreview(null, -1, -1, cur.cursorRadius));
                doc.set(cur.commitShape(cur.preview));
                syncFromDoc(uiState.peek().popover);
            }
            strokePts = 0;
        } else if ((ended == DragMode.MOVE_SHAPE || ended == DragMode.RESIZE_HANDLE
                || ended == DragMode.ROTATE_HANDLE || ended == DragMode.EDIT_NODE
                || ended == DragMode.EDIT_ANGLE)
                && shapeMutatedDuringDrag && dragStartDoc != null) {
            pushUndo(dragStartDoc);
            DrawingDoc cur = doc.peek();
            if (cur.rotatingLive && cur.selectedIndex >= 0) {
                doc.set(cur.replaceShape(cur.selectedIndex, cur.shapes.get(cur.selectedIndex), false));
            }
            syncFromDoc(uiState.peek().popover);
        }
        dragStartDoc = null; dragOrigShape = null; dragOrigShapes = null;
        dragMultiIndices = null; dragOrigBounds = null;
        dragShapeIndex = -1; resizeHandle = -1; editNodeIndex = -1; editAngleHandle = -1;
        shapeMutatedDuringDrag = false;
    }

    private static float[] toShapeLocal(float px, float py, float rotationDeg, float[] b) {
        if (Math.abs(rotationDeg) <= 0.1f) return new float[]{ px, py };
        float cx = (b[0] + b[2]) * 0.5f, cy = (b[1] + b[3]) * 0.5f;
        double rad = Math.toRadians(-rotationDeg);
        float dx = px - cx, dy = py - cy;
        float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
        return new float[]{ cx + dx * cos - dy * sin, cy + dx * sin + dy * cos };
    }

    private static int hitTestNodeHandle(float px, float py, ShapeItem s, float tol) {
        float tol2 = tol * tol;
        for (int i = 0; i < s.pointCount; i++) {
            float dx = px - s.points[i * 2], dy = py - s.points[i * 2 + 1];
            if (dx * dx + dy * dy <= tol2) return i;
        }
        return -1;
    }

    private static int hitTestAngleHandles(float px, float py, ShapeItem s, float[] b, float tol) {
        float cx = (b[0] + b[2]) * 0.5f, cy = (b[1] + b[3]) * 0.5f;
        float rx = Math.max(8f, (b[2] - b[0]) * 0.5f), ry = Math.max(8f, (b[3] - b[1]) * 0.5f);
        double a0 = Math.toRadians(s.startDeg), a1 = Math.toRadians(s.startDeg + s.sweepDeg);
        float sx = cx + (float) (Math.cos(a0) * rx), sy = cy + (float) (Math.sin(a0) * ry);
        float ex = cx + (float) (Math.cos(a1) * rx), ey = cy + (float) (Math.sin(a1) * ry);
        if (Math.hypot(px - sx, py - sy) <= tol) return 0;
        if (Math.hypot(px - ex, py - ey) <= tol) return 1;
        return -1;
    }

    private static int hitTest8Handles(float px, float py, float[] b, float tol) {
        float mx = (b[0] + b[2]) * 0.5f, my = (b[1] + b[3]) * 0.5f;
        float[][] pts = {
                { b[0], b[1] }, { mx, b[1] }, { b[2], b[1] }, { b[2], my },
                { b[2], b[3] }, { mx, b[3] }, { b[0], b[3] }, { b[0], my }
        };
        float tol2 = tol * tol;
        for (int i = 0; i < pts.length; i++) {
            float dx = px - pts[i][0], dy = py - pts[i][1];
            if (dx * dx + dy * dy <= tol2) return i;
        }
        return -1;
    }

    private ShapeItem buildShape(UiState s, float curX, float curY) {
        ShapeItem item;
        if (isFreehand(s.activeTool)) {
            int col = s.strokeColor;
            float w = s.activeTool == Tool.MARKER ? s.strokeWidth * 3.5f : s.strokeWidth;
            StrokeStyle st = (s.activeTool == Tool.BRUSH && s.effectiveStrokeStyle() != StrokeStyle.NONE)
                    ? s.effectiveStrokeStyle() : StrokeStyle.SOLID;
            float[] copy = Arrays.copyOf(strokeBuf, strokePts * 2);
            item = ShapeItem.freehand(s.activeTool, col, w, st, s.opacityPct, copy, strokePts);
        } else {
            item = ShapeItem.geometry(s.activeTool, s.strokeColor, s.fillColor,
                    s.strokeWidth, s.effectiveFillStyle(), s.patternType, s.effectiveStrokeStyle(),
                    s.opacityPct, s.blendMode, 0f, s.polySides, -90f, s.sweepDeg, s.cornerRadius,
                    startX, startY, curX, curY);
        }
        return item.withCapJoin(s.strokeCap, s.strokeJoin).withGradientDeg(s.gradientDeg)
                .withLayer(doc.peek().activeLayerId);
    }

    private void ensurePolyBuf(int neededPts) {
        int needed = neededPts * 2;
        if (needed > polyBuf.length) polyBuf = Arrays.copyOf(polyBuf, polyBuf.length * 2);
    }

    private void appendPoint(float x, float y) {
        int needed = (strokePts + 1) * 2;
        if (needed > strokeBuf.length) strokeBuf = Arrays.copyOf(strokeBuf, strokeBuf.length * 2);
        strokeBuf[strokePts * 2] = x; strokeBuf[strokePts * 2 + 1] = y;
        strokePts++;
    }

    private void pushUndo(DrawingDoc snapshot) {
        undoStack.push(snapshot);
        if (undoStack.size() > 64) undoStack.removeLast();
        redoStack.clear();
    }

    private void syncFromDoc(ActivePopover popover) {
        UiState s = uiState.peek();
        DrawingDoc cur = doc.peek();
        Builder b = s.toBuilder();
        b.selectedIndex = cur.selectedIndex;
        b.popover = popover;
        b.shapeCount = cur.shapes.size();
        b.canUndo = !undoStack.isEmpty();
        b.canRedo = !redoStack.isEmpty();
        b.layers = cur.layers; b.activeLayerId = cur.activeLayerId;
        if (cur.selectedIndex >= 0 && cur.selectedIndex < cur.shapes.size()) {
            ShapeItem sel = cur.shapes.get(cur.selectedIndex);
            float[] bounds = sel.bounds();
            b.selX = Math.round(bounds[0]); b.selY = Math.round(bounds[1]);
            b.selW = Math.round(bounds[2] - bounds[0]); b.selH = Math.round(bounds[3] - bounds[1]);
            b.selRot = Math.round(sel.rotationDeg);
            b.strokeColor = sel.strokeColor; b.fillColor = sel.fillColor;
            b.strokeWidth = sel.strokeWidth; b.fillStyle = sel.fillStyle;
            b.fillEnabled = sel.fillStyle != FillStyle.NONE;
            b.patternType = sel.patternType; b.strokeStyle = sel.strokeStyle;
            b.strokeEnabled = sel.strokeStyle != StrokeStyle.NONE;
            b.opacityPct = sel.opacityPct; b.blendMode = sel.blendMode;
            b.polySides = sel.sides; b.sweepDeg = sel.sweepDeg; b.cornerRadius = sel.cornerRadius;
            b.strokeCap = sel.cap; b.strokeJoin = sel.join; b.gradientDeg = sel.gradientDeg;
            b.textFontSize = sel.fontSize; b.textAlign = sel.textAlign; b.textContent = sel.textContent;
            int activeCol = b.editingStrokeColor ? b.strokeColor : b.fillColor;
            float[] hsva = PaintTheme.argbToHsva(activeCol);
            b.pickerHue = hsva[0]; b.pickerSat = hsva[1]; b.pickerVal = hsva[2];
            b.pickerAlpha = Math.round(hsva[3] * 255f);
        } else {
            b.selX = 0; b.selY = 0; b.selW = 0; b.selH = 0; b.selRot = 0;
        }
        uiState.set(b.build());
    }

    private static float snap24(float v, float max) { return clamp(Math.round(v / 24f) * 24f, 0f, max); }
    private static boolean isFreehand(Tool t) { return t == Tool.BRUSH || t == Tool.MARKER; }
    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
