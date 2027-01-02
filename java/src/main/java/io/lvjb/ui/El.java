package io.lvjb.ui;

import io.lvjb.runtime.PropId;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable element description — the Elm/React "what the UI should look
 * like" value. Elements never hold native handles or Nodes; the Host
 * reconciles them into the runtime StateStore tree (docs/plan-declarative.md
 * §5, contracts §5.1).
 *
 * Builder methods are copy-on-SHARE (perf review item 1): while an El is
 * exclusively owned by the current builder chain (fresh factory result,
 * or a private intermediate nobody else has seen) the builder mutates it
 * in place — zero Map copies. The moment an El becomes observable (handed
 * to children(), applyIf, or a scope supplier) it is frozen; any builder
 * call on a frozen El copies first. Public semantics are unchanged: an El
 * handed to a parent is never mutated afterwards, render functions stay
 * pure. A 10-prop chain used to allocate 10 maps + 10 Els; now it is 1.
 *
 * Keyed reconcile (U1b) and scoped sub-rendering ({@link #scope}, perf
 * review item 2) are both supported; see Host.
 */
public final class El {
    /** Functional handler for value-less events (CLICKED, PRESSED, …). */
    @FunctionalInterface
    public interface Handler { void onEvent(); }
    /** Functional handler for value-bearing events (VALUE_CHANGED). */
    @FunctionalInterface
    public interface IntHandler { void onValue(int value); }
    /** Functional handler for two-payload events (PRESSING pointer x/y,
     *  SIZE_CHANGED w/h — payload0/payload1 of the wire record). */
    @FunctionalInterface
    public interface PointHandler { void onPoint(int x, int y); }
    /** Functional handler for text-bearing events (TEXTAREA VALUE_CHANGED). */
    @FunctionalInterface
    public interface StringHandler { void onText(String text); }

    public final int type;                 // WidgetType.wire
    public String key;                     // null = positional (builder-set;
                                           // treat as read-only outside El)
    Map<Integer, Object> props;            // PropId -> value
    Map<Integer, Object> handlers;         // EventMask bit -> Handler|IntHandler
    List<El> children;
    /** U1c: canvas draw metadata (null for ordinary elements). */
    CanvasEl canvas;
    /** First-class ref callback — the Host hands the runtime Node to the
     *  app on mount/update (null on unmount). */
    java.util.function.Consumer<io.lvjb.runtime.Node> ref;
    /** One-shot command queue (CAL_PICK, SCROLL_TO…). Commands are
     *  triggers, not state: applied AFTER props, re-fired every render
     *  that includes this element. */
    List<int[]> commands;                  // [propId, intValue]
    List<Object[]> blobCommands;           // [propId, byte[]]
    /** Perf review item 2: scoped sub-rendering boundary. Non-null =>
     *  this element is a PLACEHOLDER whose subtree (type included) is
     *  produced by the supplier in its OWN tracking scope; the parent
     *  render does not read the states the supplier reads. The placeholder
     *  itself never mounts a node — Host keeps its Entry as a scope shell.
     *  Children/canvas on the placeholder are ignored (supplier is the
     *  single source of the subtree). */
    java.util.function.Supplier<El> scopeFn;
    /** P1.2: optional dependency key for downward scope skipping (El.memo /
     *  El.scope(key, depKey, fn)). Null = always re-run on parent update. */
    boolean hasScopeDep;
    Object scopeDep;
    /** Review r4: implicit context snapshot (CompositionLocal) captured
     *  when this scope El was constructed inside a provider. */
    Map<CompositionLocal<?>, Object> context;
    /** Copy-on-share bookkeeping: true while this instance is still the
     *  exclusive tip of a builder chain (no external reference exists).
     *  Freezing happens in children()/applyIf()/scope() capture. */
    private boolean owned = true;
    /** True when clickable(false) was applied only as a layout-container default
     *  (row/column/stack/grid/spacer); attaching a pointer handler auto-enables
     *  clickability unless the caller explicitly called clickable(false). */
    private boolean defaultNonClickable;

    private El(int type) {
        this.type = type;
        this.key = null;
        this.props = Collections.emptyMap();
        this.handlers = Collections.emptyMap();
        this.children = Collections.emptyList();
        this.commands = Collections.emptyList();
        this.blobCommands = Collections.emptyList();
    }

    /** Private full copy (only taken when mutating a FROZEN instance). */
    private El(El src) {
        this.type = src.type;
        this.key = src.key;
        this.props = src.props;
        this.handlers = src.handlers;
        this.children = src.children;
        this.canvas = src.canvas;
        this.ref = src.ref;
        this.commands = src.commands;
        this.blobCommands = src.blobCommands;
        this.scopeFn = src.scopeFn;
        this.hasScopeDep = src.hasScopeDep;
        this.scopeDep = src.scopeDep;
        this.context = src.context;
        this.defaultNonClickable = src.defaultNonClickable;
    }

    /** Return a mutable target: this when still exclusively owned,
     *  otherwise a fresh copy. Maps/lists are lazily upgraded from the
     *  shared empty singletons on first write (a read-only El allocates
     *  nothing beyond the El itself). */
    private El mut() {
        if (owned) return this;
        El c = new El(this);
        c.props = props.isEmpty() ? Collections.emptyMap() : new LinkedHashMap<>(props);
        c.handlers = handlers.isEmpty() ? Collections.emptyMap() : new LinkedHashMap<>(handlers);
        c.commands = commands.isEmpty() ? Collections.emptyList() : new ArrayList<>(commands);
        c.blobCommands = blobCommands.isEmpty() ? Collections.emptyList() : new ArrayList<>(blobCommands);
        return c;
    }

    // --- factories (typed sugar over WidgetType.wire — no bare magic ints) ---
    public static El box()          { return new El(io.lvjb.runtime.WidgetType.OBJ.wire); }
    public static El label()        { return new El(io.lvjb.runtime.WidgetType.LABEL.wire); }
    public static El button()       { return new El(io.lvjb.runtime.WidgetType.BUTTON.wire); }
    public static El slider()       { return new El(io.lvjb.runtime.WidgetType.SLIDER.wire); }
    public static El arc()          { return new El(io.lvjb.runtime.WidgetType.ARC.wire); }
    public static El bar()          { return new El(io.lvjb.runtime.WidgetType.BAR.wire); }
    public static El switchBox()    { return new El(io.lvjb.runtime.WidgetType.SWITCH.wire); }
    public static El checkbox()     { return new El(io.lvjb.runtime.WidgetType.CHECKBOX.wire); }
    public static El image()        { return new El(io.lvjb.runtime.WidgetType.IMAGE.wire); }
    public static El gif()          { return new El(io.lvjb.runtime.WidgetType.GIF.wire); }
    public static El animImg()      { return new El(io.lvjb.runtime.WidgetType.ANIMIMAGE.wire); }
    public static El lottie()       { return new El(io.lvjb.runtime.WidgetType.LOTTIE.wire); }
    public static El line()         { return new El(io.lvjb.runtime.WidgetType.LINE.wire); }
    public static El vector()       { return new El(io.lvjb.runtime.WidgetType.VECTOR.wire); }
    public static El dropdown()     { return new El(io.lvjb.runtime.WidgetType.DROPDOWN.wire); }
    public static El textArea()     { return new El(io.lvjb.runtime.WidgetType.TEXTAREA.wire); }
    public static El keyboard()     { return new El(io.lvjb.runtime.WidgetType.KEYBOARD.wire); }
    public static El roller()       { return new El(io.lvjb.runtime.WidgetType.ROLLER.wire); }
    public static El spinbox()      { return new El(io.lvjb.runtime.WidgetType.SPINBOX.wire); }
    public static El buttonMatrix() { return new El(io.lvjb.runtime.WidgetType.BUTTONMATRIX.wire); }
    public static El tabView()      { return new El(io.lvjb.runtime.WidgetType.TABVIEW.wire); }
    public static El tabPage()      { return new El(io.lvjb.runtime.WidgetType.TAB_PAGE.wire); }
    public static El tileView()     { return new El(io.lvjb.runtime.WidgetType.TILEVIEW.wire); }
    public static El calendar()     { return new El(io.lvjb.runtime.WidgetType.CALENDAR.wire); }
    public static El chart()        { return new El(io.lvjb.runtime.WidgetType.CHART.wire); }
    public static El table()        { return new El(io.lvjb.runtime.WidgetType.TABLE.wire); }
    public static El scale()        { return new El(io.lvjb.runtime.WidgetType.SCALE.wire); }
    public static El led()          { return new El(io.lvjb.runtime.WidgetType.LED.wire); }
    public static El spinner()      { return new El(io.lvjb.runtime.WidgetType.SPINNER.wire); }
    /** B1 (lesson 142): editable rich-text extending native spangroup (the SPAN
     *  widget, refactored in place). Drive content with {@link #spans(byte[])}
     *  (Display.spans) + {@link #fontFamily(String)}. */
    public static El richEdit()     { return new El(io.lvjb.runtime.WidgetType.SPAN.wire); }

    // --- two-way controlled-input State bindings (P2.2 — SwiftUI $binding /
    // Compose state-hoisting sugar; C1 sync prevents drag echo) ---
    public static El slider(State<Integer> value) {
        Objects.requireNonNull(value, "value");
        return slider().value(value.get()).onValueChanged(value::set);
    }
    public static El arc(State<Integer> value) {
        Objects.requireNonNull(value, "value");
        return arc().value(value.get()).onValueChanged(value::set);
    }
    public static El checkbox(State<Boolean> checked) {
        Objects.requireNonNull(checked, "checked");
        return checkbox().checked(checked.get())
                .onChecked(() -> checked.set(true))
                .onUnchecked(() -> checked.set(false));
    }
    public static El switchBox(State<Boolean> checked) {
        Objects.requireNonNull(checked, "checked");
        return switchBox().checked(checked.get())
                .onChecked(() -> checked.set(true))
                .onUnchecked(() -> checked.set(false));
    }
    public static El dropdown(State<Integer> selected) {
        Objects.requireNonNull(selected, "selected");
        return dropdown().prop(io.lvjb.runtime.PropId.SELECTED, selected.get())
                .onValueChanged(selected::set);
    }
    /** Controlled single-line text field bound to {@code State<String>}
     *  (Compose {@code TextField} / SwiftUI {@code TextField} analog).
     *  Joins the active focus group for OS keyboard + IME input; C1 sync
     *  prevents cursor-clobbering echo while typing. */
    public static El textField(State<String> text) {
        Objects.requireNonNull(text, "text");
        String v = text.get();
        El tf = textArea().oneLine(true).text(v == null ? "" : v)
                .focusable().onTextChanged(text::set);
        if (FocusGroupScope.activeGroup() <= 0) tf = tf.focusDefault();
        return tf;
    }

    /** Conditional child helper (P2.1): returns {@code fn.get()} when
     *  {@code cond} is true, else {@code null} (ignored by {@link #children}). */
    public static El when(boolean cond, java.util.function.Supplier<El> fn) {
        Objects.requireNonNull(fn, "fn");
        return cond ? fn.get() : null;
    }

    private static final AnimTimeline DEFAULT_AV_ENTER = AnimTimeline.fadeIn(180);
    private static final TransitionSpec DEFAULT_AV_EXIT = TransitionSpec.opacity(160);

    /**
     * Compose {@code AnimatedVisibility} analog: mounts {@code content} with
     * an entrance timeline when {@code visible} is true, and attaches an exit
     * {@link TransitionSpec} so {@link ExitController} fades/shrinks the node
     * smoothly on removal instead of snapping it away.
     */
    public static El animatedVisibility(boolean visible,
                                        AnimTimeline enter,
                                        TransitionSpec exit,
                                        java.util.function.Supplier<El> content) {
        Objects.requireNonNull(content, "content");
        if (!visible) return null;
        El child = content.get();
        if (child == null) return null;
        if (enter != null) child = child.enterAnimation(enter);
        if (exit != null) child = child.transition(exit);
        return child;
    }

    /** {@link #animatedVisibility} with default 180ms fade-in and 160ms fade-out. */
    public static El animatedVisibility(boolean visible, java.util.function.Supplier<El> content) {
        return animatedVisibility(visible, DEFAULT_AV_ENTER, DEFAULT_AV_EXIT, content);
    }

    /**
     * Compose {@code Crossfade} analog: switches between keyed subtrees inside
     * an overlay {@link #stack()} so the outgoing view fades out via
     * {@link ExitController} while the incoming view fades in.
     */
    public static <T> El crossfade(T targetState,
                                   int durationMs,
                                   java.util.function.Function<T, El> content) {
        Objects.requireNonNull(content, "content");
        int ms = Math.max(1, durationMs);
        El child = content.apply(targetState);
        El wrapped = child == null ? null : child
                .key("cf:" + String.valueOf(targetState))
                .enterAnimation(AnimTimeline.fadeIn(ms))
                .transition(TransitionSpec.opacity(ms));
        return stack()
                .fillMaxSize()
                .padAll(0)
                .borderWidth(0)
                .bgColor(0x00000000)
                .scrollable(false)
                .scrollbarMode(0)
                .children(wrapped);
    }

    /** {@link #crossfade} with a default 180ms fade duration. */
    public static <T> El crossfade(T targetState, java.util.function.Function<T, El> content) {
        return crossfade(targetState, 180, content);
    }

    // --- first-class layout containers (review r4 DSL thickening) ----------
    // These are the high-frequency Compose/SwiftUI-style containers; El.of /
    // El.prop remain the escape hatch for anything without sugar yet.
    private static El layoutBox() {
        El e = box().withProp(io.lvjb.runtime.PropId.CLICKABLE, 0);
        e.defaultNonClickable = true;
        return e;
    }

    /** Horizontal flex container (LV_FLEX_FLOW_ROW). Non-clickable by default
     *  (Compose Row / SwiftUI HStack semantics) unless a pointer handler or
     *  {@link #clickable(boolean)} is attached. */
    public static El row() {
        return layoutBox().withProp(io.lvjb.runtime.PropId.FLEX, io.lvjb.runtime.Layout.flexContainer(
                io.lvjb.generated.LvFlexFlow.FLOW_ROW,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, io.lvjb.generated.LvFlexAlign.ALIGN_START,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, 0, 0));
    }
    /** Horizontal flex container with a uniform gap (row + column). */
    public static El row(int gap) {
        return layoutBox().withProp(io.lvjb.runtime.PropId.FLEX, io.lvjb.runtime.Layout.flexContainer(
                io.lvjb.generated.LvFlexFlow.FLOW_ROW,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, io.lvjb.generated.LvFlexAlign.ALIGN_START,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, gap, gap));
    }
    /** Vertical flex container (LV_FLEX_FLOW_COLUMN). */
    public static El column() {
        return layoutBox().withProp(io.lvjb.runtime.PropId.FLEX, io.lvjb.runtime.Layout.flexContainer(
                io.lvjb.generated.LvFlexFlow.FLOW_COLUMN,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, io.lvjb.generated.LvFlexAlign.ALIGN_START,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, 0, 0));
    }
    /** Vertical flex container with a uniform gap. */
    public static El column(int gap) {
        return layoutBox().withProp(io.lvjb.runtime.PropId.FLEX, io.lvjb.runtime.Layout.flexContainer(
                io.lvjb.generated.LvFlexFlow.FLOW_COLUMN,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, io.lvjb.generated.LvFlexAlign.ALIGN_START,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, gap, gap));
    }
    /** Horizontal flex that wraps to new tracks (LV_FLEX_FLOW_ROW_WRAP). */
    public static El rowWrap() {
        return layoutBox().withProp(io.lvjb.runtime.PropId.FLEX, io.lvjb.runtime.Layout.flexContainer(
                io.lvjb.generated.LvFlexFlow.FLOW_ROW_WRAP,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, io.lvjb.generated.LvFlexAlign.ALIGN_START,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, 0, 0));
    }
    /** Vertical flex that wraps to new tracks (LV_FLEX_FLOW_COLUMN_WRAP). */
    public static El columnWrap() {
        return layoutBox().withProp(io.lvjb.runtime.PropId.FLEX, io.lvjb.runtime.Layout.flexContainer(
                io.lvjb.generated.LvFlexFlow.FLOW_COLUMN_WRAP,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, io.lvjb.generated.LvFlexAlign.ALIGN_START,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, 0, 0));
    }
    /** Overlay container (LV_LAYOUT_NONE): children stack in declaration
     *  order and are positioned with {@link #align(int)} — the Compose
     *  Box / SwiftUI ZStack analog. */
    public static El stack() { return layoutBox(); }

    /** Plan v2 Phase 2: fixed-height virtualized scrolling list (LazyColumn).
     *  Only the visible window + overscan rows mount; see {@link LazyList}. */
    public static El lazyColumn(int count, int itemHeightPx, int overscan,
                                java.util.function.IntFunction<Object> keyFn,
                                java.util.function.IntFunction<El> itemBuilder) {
        // The controller MUST survive re-renders of the enclosing page (e.g. a
        // keepAlive Navigator page hidden on push and shown on pop). A fresh
        // controller per render would reset the window to empty and change the
        // window-scope identity; since the viewport size does not change on
        // hide/show, SIZE_CHANGED never re-fires and the list stays blank.
        LazyListController ctl = Remember.remember(
                "lazyColumn:" + count + ":" + itemHeightPx + ":" + overscan,
                LazyListController::new);
        return LazyList.column(ctl, count, itemHeightPx,
                overscan, keyFn, itemBuilder);
    }

    /** Plan v2 Batch 4.1: variable-height virtualized list. {@code model} supplies
     *  each row's height ({@link HeightModel#fixed} or {@link HeightModel#of});
     *  a {@link HeightIndex} prefix-sum keeps scroll mapping + scrollbar exact.
     *  The controller is remembered across re-renders (keepAlive-safe). */
    public static El lazyColumn(int count, HeightModel model, int overscan,
                                java.util.function.IntFunction<Object> keyFn,
                                java.util.function.IntFunction<El> itemBuilder) {
        LazyListController ctl = Remember.remember(
                "lazyColumn:" + count + ":var:" + overscan,
                LazyListController::new);
        return LazyList.column(ctl, count, model, overscan, keyFn, itemBuilder);
    }

    /** Virtualized horizontal scrolling list (Compose {@code LazyRow} analog). */
    public static El lazyRow(int count, int itemWidthPx, int overscan,
                             java.util.function.IntFunction<Object> keyFn,
                             java.util.function.IntFunction<El> itemBuilder) {
        LazyListController ctl = Remember.remember(
                "lazyRow:" + count + ":" + itemWidthPx + ":" + overscan,
                LazyListController::new);
        return LazyList.row(ctl, count, itemWidthPx, overscan, keyFn, itemBuilder);
    }

    /** Virtualized multi-column vertical grid (Compose {@code LazyVerticalGrid} analog). */
    public static El lazyGrid(int count, int columns, int rowHeightPx, int gapPx, int overscan,
                              java.util.function.IntFunction<Object> keyFn,
                              java.util.function.IntFunction<El> itemBuilder) {
        LazyListController ctl = Remember.remember(
                "lazyGrid:" + count + ":" + columns + ":" + rowHeightPx + ":" + gapPx + ":" + overscan,
                LazyListController::new);
        return LazyList.grid(ctl, count, columns, rowHeightPx, gapPx, overscan, keyFn, itemBuilder);
    }

    /** Grid track helper: fractional unit ({@code LV_GRID_FR(n)}). */
    public static int gridFr(int n) { return io.lvjb.runtime.Layout.gridFr(n); }
    /** Grid track helper: content-sized track ({@code LV_GRID_CONTENT}). */
    public static final int GRID_CONTENT = io.lvjb.runtime.Layout.GRID_CONTENT;

    /** Typed CSS-Grid-like container ({@link PropId#GRID}) without raw blobs. */
    public static El grid(int[] cols, int[] rows) {
        return layoutBox().withProp(PropId.GRID, io.lvjb.runtime.Layout.gridContainer(cols, rows));
    }

    /** Place this element in a parent {@link #grid} cell. */
    public El gridCell(int colPos, int colSpan, int rowPos, int rowSpan, int colAlign, int rowAlign) {
        return withProp(PropId.GRID_CELL,
                io.lvjb.runtime.Layout.gridCell(colPos, colSpan, rowPos, rowSpan, colAlign, rowAlign));
    }

    /** Shorthand: single-cell placement stretched to fill the grid cell. */
    public El gridCell(int colPos, int rowPos) {
        return gridCell(colPos, 1, rowPos, 1,
                io.lvjb.generated.LvGridAlign.ALIGN_STRETCH,
                io.lvjb.generated.LvGridAlign.ALIGN_STRETCH);
    }

    /** Typed fluent builder for an LVGL {@link #table()} widget. */
    public static TableBuilder tableBuilder(int rows, int cols) {
        return new TableBuilder(rows, cols);
    }

    /** Typed fluent builder for an LVGL {@link #chart()} widget. */
    public static ChartBuilder chartBuilder() {
        return new ChartBuilder();
    }

    /** Plan v2 Phase 3: join the ambient {@link FocusGroupScope} group (default
     *  group 1 when no scope) and become clickable. Carries FOCUS_DEFAULT
     *  reactively: 1 while this group is the active input group, else 0 — so a
     *  modal scope taking over unbinds the page, and dismissing it rebinds. */
    public El focusable() {
        int gid = FocusGroupScope.current();
        if (gid <= 0) gid = 1;
        return prop(PropId.FOCUS_GROUP, gid)
                .prop(PropId.CLICKABLE, 1)
                .prop(PropId.FOCUS_DEFAULT, FocusGroupScope.activeGroup() == gid ? 1 : 0);
    }

    /** Plan v2 Phase 3: request initial focus (modal / page). {@code trigger}
     *  is an incrementing single-shot value — bump it to re-request focus.
     *  A hint: LVGL owns the actual focus and reports FOCUSED / DEFOCUSED. */
    public El autoFocus(int trigger) {
        return prop(PropId.FOCUS_REQUEST, trigger);
    }

    /** Plan v2 Phase 3: explicitly make this node's group the active input
     *  group (bind keypad / encoder indevs). Prefer {@link #focusable} inside a
     *  {@link FocusGroupScope} for automatic modal isolation. */
    public El focusDefault() {
        return prop(PropId.FOCUS_DEFAULT, 1);
    }
    /** A flex child that grows to fill leftover main-axis space (grow=1) —
     *  the Compose Spacer / SwiftUI Spacer analog. */
    public static El spacer() {
        return layoutBox().withProp(io.lvjb.runtime.PropId.FLEX_ITEM, io.lvjb.runtime.Layout.flexItem(1));
    }

    /** U1c: self-drawn canvas (VECTOR node + draw lambda, see CanvasEl). */
    public static CanvasEl canvas() { return new CanvasEl(new El(10), null, null, null, 0); }
    /** Escape hatch for widget kinds without sugar yet. */
    public static El of(int widgetTypeWire) { return new El(widgetTypeWire); }

    // --- copy-on-share builders ---
    private El withProp(int propId, Object value) {
        Objects.requireNonNull(value, "value");
        El t = mut();
        if (t.props.isEmpty()) t.props = new LinkedHashMap<>();
        t.props.put(propId, value);
        return t;
    }

    private static final int POINTER_EVENT_BITS =
            (1 << 0) | (1 << 1) | (1 << 2) | (1 << 4) | (1 << 15);

    private El withHandler(int bit, Object handler) {
        El t = mut();
        if (t.handlers.isEmpty()) t.handlers = new LinkedHashMap<>();
        t.handlers.put(bit, handler);
        if (t.defaultNonClickable && (bit & POINTER_EVENT_BITS) != 0) {
            t.defaultNonClickable = false;
            if (t.props.isEmpty()) t.props = new LinkedHashMap<>();
            t.props.put(io.lvjb.runtime.PropId.CLICKABLE, 1);
        }
        return t;
    }

    public El key(String k) {
        Objects.requireNonNull(k, "key");
        El t = mut();
        t.key = k;
        return t;
    }

    /** Children list (P2.1: {@code null} entries are silently skipped so
     *  conditional UI can use {@link #when} or ternaries without dummy boxes). */
    public El children(El... kids) {
        El t = mut();
        // The kids escape into the parent's observable state: freeze them
        // (and their whole subtrees — an unfrozen grandchild could still
        // be mutated through a stale chain tip) so any later builder call
        // copies instead.
        List<El> filtered = new ArrayList<>(kids.length);
        for (El k : kids) {
            if (k == null) continue;
            k.freezeTree();
            filtered.add(k);
        }
        List<El> list = Collections.unmodifiableList(filtered);
        validateKeys(list);
        t.children = list;
        return t;
    }

    /** Children variant for CanvasEl kids (null entries ignored). */
    public El children(CanvasEl... kids) {
        El[] els = new El[kids.length];
        for (int i = 0; i < kids.length; i++) els[i] = kids[i] == null ? null : kids[i].element();
        return children(els);
    }

    /** Mixed El / CanvasEl sibling list (null entries ignored). */
    public El children(Object... kids) {
        El[] els = new El[kids.length];
        for (int i = 0; i < kids.length; i++) {
            Object k = kids[i];
            if (k == null) els[i] = null;
            else if (k instanceof El) els[i] = (El) k;
            else if (k instanceof CanvasEl) els[i] = ((CanvasEl) k).element();
            else throw new IllegalArgumentException("child must be El or CanvasEl: " + k);
        }
        return children(els);
    }

    /** P2.1: explicitly freeze this element as a reusable immutable template.
     *  Subsequent builder calls on it always copy instead of mutating in place,
     *  even when reused across different parents. */
    public El freeze() {
        freezeTree();
        return this;
    }

    /** Freeze this element and its subtree: builder calls after this
     *  point copy instead of mutating in place. */
    private void freezeTree() {
        owned = false;
        for (El c : children) c.freezeTree();
    }

    /** U1c: attach canvas draw metadata (CanvasEl.element() path). */
    El withCanvas(CanvasEl c) {
        El t = mut();
        t.canvas = c;
        return t;
    }

    /** First-class node ref: called with the runtime Node after mount and
     *  after every update of this element, and with null on unmount. */
    public El ref(java.util.function.Consumer<io.lvjb.runtime.Node> cb) {
        El t = mut();
        t.ref = Objects.requireNonNull(cb, "ref");
        return t;
    }

    /** Declare a command trigger (CAL_PICK etc.). Commands are NOT state:
     *  they ride dirtyProps only and fire after props on every render that
     *  includes this element. mut() guarantees the lists are private and
     *  mutable, so append in place. */
    public El command(int propId, int value) {
        El t = mut();
        if (t.commands.isEmpty()) t.commands = new ArrayList<>();
        t.commands.add(new int[]{propId, value});
        return t;
    }

    /** Blob-valued command trigger (SCROLL_TO etc.). */
    public El command(int propId, byte[] value) {
        El t = mut();
        if (t.blobCommands.isEmpty()) t.blobCommands = new ArrayList<>();
        t.blobCommands.add(new Object[]{propId, value.clone()});
        return t;
    }

    /**
     * Scoped sub-rendering boundary (perf review item 2). The subtree is
     * produced by {@code fn} in its OWN tracking scope: States read inside
     * fn dirty ONLY this boundary, not the root render. A 20Hz gauge
     * reading re-runs its own supplier + reconcile while the other 95% of
     * the tree is skipped entirely.
     *
     * <p>Static factory (review r4): a scope is a PLACEHOLDER with no node
     * of its own — type, props, handlers and children attached to it would
     * be silently ignored by the Host, so the API deliberately offers no
     * way to set them. Use {@code El.scope(fn)} / {@code El.scope(key, fn)}
     * directly rather than {@code El.box().width(...).scope(fn)}.
     *
     * <p>Semantics (Compose RecompositionScope shape, simplified):
     * <ul>
     * <li>fn runs on mount, then again whenever a State it read changes
     *     (delivered at the frame boundary, same as render-phase dirt).</li>
     * <li>fn supplies the ENTIRE subtree (type included); the placeholder
     *     carries nothing but the optional key and the supplier.</li>
     * <li>fn must not mutate state (it is a render function). Reads of
     *     cells the parent also reads subscribe BOTH scopes — correct,
     *     just less isolated.</li>
     * <li>Nesting is allowed, including a scope directly returning another
     *     scope; an inner scope isolates from the outer one.</li>
     * </ul>
     */
    public static El scope(java.util.function.Supplier<El> fn) {
        Objects.requireNonNull(fn, "scope supplier");
        El t = new El(0);
        t.scopeFn = fn;
        t.context = CompositionLocal.snapshotActive();
        return t;
    }

    /** Keyed scope boundary — the key participates in keyed reconcile. */
    public static El scope(String key, java.util.function.Supplier<El> fn) {
        return scope(fn).key(key);
    }

    /** Skippable scope boundary (P1.2 — Compose skippable RecompositionScope):
     *  when the parent re-renders, this subtree is SKIPPED if {@code depKey}
     *  and the enclosing {@link CompositionLocal} context are equal to the
     *  previous render (and no State read inside {@code fn} changed). */
    public static El memo(Object depKey, java.util.function.Supplier<El> fn) {
        El t = scope(fn);
        t.hasScopeDep = true;
        t.scopeDep = depKey;
        return t;
    }

    /** Keyed + skippable scope boundary. */
    public static El scope(String key, Object depKey, java.util.function.Supplier<El> fn) {
        return memo(depKey, fn).key(key);
    }

    /**
     * Explicit independent copy for template reuse (review r4). Builder
     * methods mutate an OWNED El in place (copy-on-SHARE), so reusing a
     * named template directly — {@code children(base.text("A"),
     * base.text("B"))} — corrupts it silently (Java evaluates the args
     * before children() freezes them). Call {@code base.copy()} per use to
     * get a fresh owned instance; the source is left untouched.
     */
    public El copy() {
        El c = new El(this);
        c.props = props.isEmpty() ? Collections.emptyMap() : new LinkedHashMap<>(props);
        c.handlers = handlers.isEmpty() ? Collections.emptyMap() : new LinkedHashMap<>(handlers);
        c.children = children.isEmpty() ? Collections.emptyList() : new ArrayList<>(children);
        c.commands = commands.isEmpty() ? Collections.emptyList() : new ArrayList<>(commands);
        c.blobCommands = blobCommands.isEmpty() ? Collections.emptyList() : new ArrayList<>(blobCommands);
        return c;
    }

    /** U1b precondition, enforced NOW: within one sibling list either all
     *  children are keyed or none are; duplicate keys throw. */
    static void validateKeys(List<El> kids) {
        // review r4: copy-on-share mutates an OWNED El in place, and Java
        // evaluates arguments before children() freezes them — so
        // children(base.text("A"), base.text("B")) hands the SAME instance
        // twice (both show "B"). Detect reference-identity duplicates and
        // fail fast instead of corrupting silently; reuse needs El.copy().
        java.util.Set<El> seenIdentity =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        boolean anyKeyed = false, anyUnkeyed = false;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (El e : kids) {
            if (!seenIdentity.add(e))
                throw new IllegalArgumentException(
                        "same El instance reused among siblings; use El.copy() for template reuse");
            if (e.key != null) {
                anyKeyed = true;
                if (!seen.add(e.key))
                    throw new IllegalArgumentException("duplicate key: " + e.key);
            } else {
                anyUnkeyed = true;
            }
        }
        if (anyKeyed && anyUnkeyed)
            throw new IllegalArgumentException("mixed keyed/unkeyed siblings");
    }

    // --- generic prop access (any PropId; typed sugar below) ---
    public El prop(int propId, Object value) { return withProp(propId, value); }
    public El prop(int propId, int value)    { return withProp(propId, value); }
    public El prop(int propId, float value)  { return withProp(propId, value); }

    /**
     * Bind SHARED styles (S1). One {@code lv_style_t} per slot is referenced
     * by pointer from every node that binds it, so N widgets sharing a look
     * cost one style object, and re-skinning a slot refreshes all of them
     * with a single op — no per-node UPDATE.
     *
     * <p>The slots' CONTENTS are declared separately via
     * {@code StateStore.setStyle(slot, style)} — the slot itself is a pure
     * ID handle (single source of truth); this call only declares the binding.
     *
     * <p>Shared styles sit BELOW local props in LVGL's cascade, so a local
     * {@code bgColor()} on the same node still wins.
     */
    public El style(io.lvjb.runtime.StyleSlot... slots) {
        io.lvjb.runtime.StyleBinding.Builder b = io.lvjb.runtime.StyleBinding.builder();
        for (io.lvjb.runtime.StyleSlot s : slots) b.add(s);
        return withProp(io.lvjb.runtime.PropId.STYLES, b.build());
    }

    /** Bind shared styles with explicit part/state selectors. */
    public El style(io.lvjb.runtime.StyleBinding.Builder binding) {
        return withProp(io.lvjb.runtime.PropId.STYLES, binding.build());
    }

    // --- geometry / common props (ids via PropId — no bare numbers) ---
    public El x(int v)          { return withProp(io.lvjb.runtime.PropId.X, v); }
    public El y(int v)          { return withProp(io.lvjb.runtime.PropId.Y, v); }
    public El width(int v)      { return withProp(io.lvjb.runtime.PropId.WIDTH, v); }
    public El height(int v)     { return withProp(io.lvjb.runtime.PropId.HEIGHT, v); }
    public El size(int w, int h){ return width(w).height(h); }
    public El size(int square)  { return width(square).height(square); }
    public El widthPct(int pct) { return width(io.lvjb.runtime.Layout.pct(pct)); }
    public El heightPct(int pct){ return height(io.lvjb.runtime.Layout.pct(pct)); }
    public El fillMaxWidth()    { return width(io.lvjb.runtime.Layout.pct(100)); }
    public El fillMaxHeight()   { return height(io.lvjb.runtime.Layout.pct(100)); }
    public El fillMaxSize()     { return fillMaxWidth().fillMaxHeight(); }
    public El wrapContentWidth()  { return width(io.lvjb.runtime.Layout.contentSize()); }
    public El wrapContentHeight() { return height(io.lvjb.runtime.Layout.contentSize()); }
    public El wrapContentSize()   { return wrapContentWidth().wrapContentHeight(); }
    public El text(String s)    { return withProp(io.lvjb.runtime.PropId.TEXT, s); }
    public El oneLine(boolean b){ return withProp(io.lvjb.runtime.PropId.ONE_LINE, b ? 1 : 0); }
    public El password(boolean b){ return withProp(io.lvjb.runtime.PropId.PASSWORD, b ? 1 : 0); }
    public El placeholder(String s){ return withProp(io.lvjb.runtime.PropId.PLACEHOLDER, s); }
    public El maxLength(int n)  { return withProp(io.lvjb.runtime.PropId.MAX_LENGTH, n); }
    public El acceptedChars(String s){ return withProp(io.lvjb.runtime.PropId.ACCEPTED_CHARS, s); }
    public El value(int v)      { return withProp(io.lvjb.runtime.PropId.VALUE, v); }
    public El minValue(int v)   { return withProp(io.lvjb.runtime.PropId.MIN_VALUE, v); }
    public El maxValue(int v)   { return withProp(io.lvjb.runtime.PropId.MAX_VALUE, v); }
    public El bgColor(int argb) { return withProp(io.lvjb.runtime.PropId.BG_COLOR, io.lvjb.runtime.Color.of(argb)); }
    public El textColor(int argb) { return withProp(io.lvjb.runtime.PropId.TEXT_COLOR, io.lvjb.runtime.Color.of(argb)); }
    public El radius(int v)     { return withProp(io.lvjb.runtime.PropId.RADIUS, v); }
    public El borderWidth(int v){ return withProp(io.lvjb.runtime.PropId.BORDER_WIDTH, v); }
    public El borderColor(int argb) { return withProp(io.lvjb.runtime.PropId.BORDER_COLOR, io.lvjb.runtime.Color.of(argb)); }
    public El padAll(int v)     { return withProp(io.lvjb.runtime.PropId.PAD_ALL, v); }
    public El padTop(int v)     { return withStyleExt(0, io.lvjb.runtime.StyleDescriptor.STYLE_PAD_TOP, 1, v); }
    public El padBottom(int v)  { return withStyleExt(0, io.lvjb.runtime.StyleDescriptor.STYLE_PAD_BOTTOM, 1, v); }
    public El padLeft(int v)    { return withStyleExt(0, io.lvjb.runtime.StyleDescriptor.STYLE_PAD_LEFT, 1, v); }
    public El padRight(int v)   { return withStyleExt(0, io.lvjb.runtime.StyleDescriptor.STYLE_PAD_RIGHT, 1, v); }
    public El padHorizontal(int v) { return padLeft(v).padRight(v); }
    public El padVertical(int v)   { return padTop(v).padBottom(v); }
    public El pad(int vertical, int horizontal) { return padVertical(vertical).padHorizontal(horizontal); }
    public El pad(int top, int right, int bottom, int left) {
        return padTop(top).padRight(right).padBottom(bottom).padLeft(left);
    }

    // --- Interactive state styles (merged cleanly into STYLE_EXT) ---
    public El pressedBgColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_PRESSED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BG_COLOR, 2, argb);
    }
    public El pressedTextColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_PRESSED),
                io.lvjb.runtime.StyleDescriptor.STYLE_TEXT_COLOR, 2, argb);
    }
    public El pressedBorderColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_PRESSED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BORDER_COLOR, 2, argb);
    }
    public El pressedOpa(int opa) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_PRESSED),
                io.lvjb.runtime.StyleDescriptor.STYLE_OPA, 1, opa);
    }
    /** Plan Item 5: hover text color (LV_STATE_HOVERED). */
    public El hoveredTextColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_HOVERED),
                io.lvjb.runtime.StyleDescriptor.STYLE_TEXT_COLOR, 2, argb);
    }
    /** Plan Item 5: hover border color (LV_STATE_HOVERED). */
    public El hoveredBorderColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_HOVERED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BORDER_COLOR, 2, argb);
    }
    /** Plan Item 5: OS pointer cursor shape when hovering over this widget ({@link CursorShape}). */
    public El cursor(int cursorShape) {
        return withProp(io.lvjb.runtime.PropId.CURSOR_SHAPE, cursorShape);
    }
    public El focusedBgColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_FOCUSED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BG_COLOR, 2, argb);
    }
    public El focusedBorderColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_FOCUSED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BORDER_COLOR, 2, argb);
    }
    public El focusedBorderWidth(int px) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_FOCUSED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BORDER_WIDTH, 1, px);
    }
    public El hoveredBgColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_HOVERED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BG_COLOR, 2, argb);
    }
    public El checkedBgColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_CHECKED),
                io.lvjb.runtime.StyleDescriptor.STYLE_BG_COLOR, 2, argb);
    }
    public El checkedTextColor(int argb) {
        return withStyleExt(io.lvjb.runtime.StyleDescriptor.selector(0, io.lvjb.runtime.StyleDescriptor.STATE_CHECKED),
                io.lvjb.runtime.StyleDescriptor.STYLE_TEXT_COLOR, 2, argb);
    }
    /** Apply a composable {@link Modifier} chain to this element. */
    public El modifier(Modifier m) { return m == null ? this : m.apply(this); }

    /** Merge a single entry into PropId.STYLE_EXT without clobbering existing entries. */
    private El withStyleExt(int selector, int styleProp, int valueType, int value) {
        Object cur = props.get(io.lvjb.runtime.PropId.STYLE_EXT);
        byte[] existing = cur instanceof byte[] ? (byte[]) cur : null;
        byte[] next = mergeStyleExt(existing, selector, styleProp, valueType, value);
        return withProp(io.lvjb.runtime.PropId.STYLE_EXT, next);
    }

    private static byte[] mergeStyleExt(byte[] existing, int selector, int styleProp,
                                        int valueType, int value) {
        if (existing != null && existing.length >= 3 && existing[0] == 1) {
            java.nio.ByteBuffer in = java.nio.ByteBuffer.wrap(existing)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int count = in.getShort(1) & 0xFFFF;
            if (existing.length == 3 + count * 10) {
                for (int i = 0; i < count; i++) {
                    int off = 3 + i * 10;
                    if (in.getInt(off) == selector && (existing[off + 4] & 0xFF) == styleProp) {
                        byte[] copy = existing.clone();
                        java.nio.ByteBuffer out = java.nio.ByteBuffer.wrap(copy)
                                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
                        copy[off + 5] = (byte) valueType;
                        out.putInt(off + 6, value);
                        return copy;
                    }
                }
                if (count >= 0xFFFF) throw new IllegalStateException("too many STYLE_EXT entries");
                byte[] grown = new byte[existing.length + 10];
                System.arraycopy(existing, 0, grown, 0, existing.length);
                java.nio.ByteBuffer out = java.nio.ByteBuffer.wrap(grown)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN);
                out.putShort(1, (short) (count + 1));
                int off = existing.length;
                out.putInt(off, selector);
                grown[off + 4] = (byte) styleProp;
                grown[off + 5] = (byte) valueType;
                out.putInt(off + 6, value);
                return grown;
            }
        }
        byte[] fresh = new byte[13];
        java.nio.ByteBuffer out = java.nio.ByteBuffer.wrap(fresh)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        fresh[0] = 1;
        out.putShort(1, (short) 1);
        out.putInt(3, selector);
        fresh[7] = (byte) styleProp;
        fresh[8] = (byte) valueType;
        out.putInt(9, value);
        return fresh;
    }
    public El opa(int v)        { return withProp(io.lvjb.runtime.PropId.OPA, v); }
    public El translate(int dx, int dy) {
        return withProp(io.lvjb.runtime.PropId.TRANSLATE_X, dx)
                .withProp(io.lvjb.runtime.PropId.TRANSLATE_Y, dy);
    }
    public El translateX(int dx) { return withProp(io.lvjb.runtime.PropId.TRANSLATE_X, dx); }
    public El translateY(int dy) { return withProp(io.lvjb.runtime.PropId.TRANSLATE_Y, dy); }
    public El rotate(float deg) {
        return withProp(io.lvjb.runtime.PropId.TRANSFORM_ROTATION, Math.round(deg * 10f));
    }
    public El scale(float sx, float sy) {
        return withProp(io.lvjb.runtime.PropId.TRANSFORM_SCALE_X, Math.round(sx * 256f))
                .withProp(io.lvjb.runtime.PropId.TRANSFORM_SCALE_Y, Math.round(sy * 256f));
    }
    public El scale(float s) { return scale(s, s); }
    public El pivot(int x, int y) {
        return withProp(io.lvjb.runtime.PropId.TRANSFORM_PIVOT_X, x)
                .withProp(io.lvjb.runtime.PropId.TRANSFORM_PIVOT_Y, y);
    }
    public El clickable(boolean b) {
        El t = withProp(io.lvjb.runtime.PropId.CLICKABLE, b ? 1 : 0);
        t.defaultNonClickable = false;
        return t;
    }
    public El floating(boolean b)  { return withProp(io.lvjb.runtime.PropId.FLOATING, b ? 1 : 0); }
    /** Built-in Montserrat font size shortcut (12, 14, 16, 18, 20, 24, 28). */
    public El fontSize(int px) { return withProp(io.lvjb.runtime.PropId.TEXT_STYLE, io.lvjb.runtime.StyleDescriptor.text(px, 0, 0, 0)); }
    public El textStyle(byte[] blob) { return withProp(io.lvjb.runtime.PropId.TEXT_STYLE, blob); }
    /** Custom TTF font descriptor from {@link FontSpec} (strongly typed). */
    public El font(FontSpec spec) { return withProp(io.lvjb.runtime.PropId.FONT, spec.wire()); }
    /** Custom TTF font descriptor from {@link io.lvjb.runtime.FontRegistry#font}. */
    public El font(byte[] fontBlob) { return withProp(io.lvjb.runtime.PropId.FONT, fontBlob); }
    /** B1 (lesson 142): RichEdit per-span styled content (Display.spans blob). */
    public El spans(byte[] spansBlob) { return withProp(io.lvjb.runtime.PropId.SPANS, spansBlob); }
    /** B2 (lesson 143): replace/append one span at index (Display.spanAt blob). */
    public El spanAt(byte[] spanBlob) { return withProp(io.lvjb.runtime.PropId.SPAN_SET_AT, spanBlob); }
    /** B2 (lesson 143): delete the span at index (shifts others). */
    public El spanDeleteAt(int index) { return withProp(io.lvjb.runtime.PropId.SPAN_DELETE_AT, index); }
    /** B4 (lesson 145): caret position (Display.cursorPos blob). */
    public El cursorPos(byte[] cursorBlob) { return withProp(io.lvjb.runtime.PropId.CURSOR_POS, cursorBlob); }
    /** B4 (lesson 145): selection highlights (Display.selectionRects blob). */
    public El selectionRects(byte[] selBlob) { return withProp(io.lvjb.runtime.PropId.SELECTION_RECTS, selBlob); }
    /** Plan Item 4: native C current-line highlight band on RichEdit (packed ARGB; alpha 0 disables). */
    public El currentLineBg(int argb) { return withProp(io.lvjb.runtime.PropId.CURRENT_LINE_BG, argb); }
    /** B5 (lesson 146): pull font metrics (advance/lineHeight) at fontSize via TYPE_FONT_METRICS. */
    public El fontMetrics(int fontSize) { return withProp(io.lvjb.runtime.PropId.FONT_METRICS, fontSize); }
    /** B1 (lesson 142): RichEdit font family (FontRegistry name/chain; default "mono"). */
    public El fontFamily(String family) { return withProp(io.lvjb.runtime.PropId.FONT_FAMILY, family); }
    /** B6 (lesson 155): native keyboard routes KEY events to this editor node id. */
    public El kbTarget(int nodeId) { return withProp(io.lvjb.runtime.PropId.KB_TARGET, nodeId); }
    /** Plan Item 1: native keyboard auto-routes to whichever widget currently holds focus. */
    public El kbTargetFocused() { return kbTarget(io.lvjb.runtime.PropId.KB_TARGET_FOCUSED); }
    /** B6: native keyboard layout mode ({@link io.lvjb.generated.LvKeyboardMode}). */
    public El kbMode(int mode) { return withProp(io.lvjb.runtime.PropId.KB_MODE, mode); }
    public El shadow(int width, int ofsX, int ofsY, int spread, int argb, int opa) {
        return withProp(io.lvjb.runtime.PropId.SHADOW,
                io.lvjb.runtime.StyleDescriptor.shadow(width, ofsX, ofsY, spread, io.lvjb.runtime.Color.of(argb), opa));
    }
    public El shadow(byte[] shadowBlob) { return withProp(io.lvjb.runtime.PropId.SHADOW, shadowBlob); }
    /** Attach a typed keyframe timeline and playback state. */
    public El animTimeline(AnimTimeline timeline, AnimPlay play) {
        return withProp(io.lvjb.runtime.PropId.ANIM_TIMELINE, timeline.wire())
                .withProp(io.lvjb.runtime.PropId.ANIM_PLAY, play.wireValue);
    }
    /** Shorthand for a playing entrance animation timeline. */
    public El enterAnimation(AnimTimeline timeline) {
        return animTimeline(timeline, AnimPlay.PLAYING);
    }
    /** Attach a raw keyframe timeline blob and playback state ({@link io.lvjb.runtime.Transition#PLAYING}, etc.). */
    public El animTimeline(byte[] timelineBlob, int playState) {
        return withProp(io.lvjb.runtime.PropId.ANIM_TIMELINE, timelineBlob)
                .withProp(io.lvjb.runtime.PropId.ANIM_PLAY, playState);
    }

    // --- first-class flex modifiers (review r4 DSL thickening) -------------
    /** Current FLEX blob (copy), or a default ROW container when absent.
     *  Lets the align/gap modifiers re-encode without losing flow or gap. */
    private byte[] flexBase() {
        Object cur = props.get(io.lvjb.runtime.PropId.FLEX);
        if (cur instanceof byte[] && ((byte[]) cur).length >= 14 && ((byte[]) cur)[0] == 1)
            return ((byte[]) cur).clone();
        return io.lvjb.runtime.Layout.flexContainer(io.lvjb.generated.LvFlexFlow.FLOW_ROW,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, io.lvjb.generated.LvFlexAlign.ALIGN_START,
                io.lvjb.generated.LvFlexAlign.ALIGN_START, 0, 0);
    }
    /** Main-axis alignment (LvFlexAlign value). */
    public El mainAlign(int align)  { byte[] b = flexBase(); b[2] = (byte) align; return withProp(io.lvjb.runtime.PropId.FLEX, b); }
    /** Cross-axis alignment (LvFlexAlign value). */
    public El crossAlign(int align) { byte[] b = flexBase(); b[3] = (byte) align; return withProp(io.lvjb.runtime.PropId.FLEX, b); }
    /** Track alignment for wrapped flows (LvFlexAlign value). */
    public El trackAlign(int align) { byte[] b = flexBase(); b[4] = (byte) align; return withProp(io.lvjb.runtime.PropId.FLEX, b); }
    /** Row/column gap between flex children (pixels). */
    public El gap(int row, int column) {
        byte[] b = flexBase();
        java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(6, row).putInt(10, column);
        return withProp(io.lvjb.runtime.PropId.FLEX, b);
    }
    /** This child grows to fill leftover main-axis space (FLEX_ITEM grow). */
    public El flexGrow(int grow) { return withProp(io.lvjb.runtime.PropId.FLEX_ITEM, io.lvjb.runtime.Layout.flexItem(grow)); }
    /** grow + force a fresh track in a wrapped parent. */
    public El flexGrow(int grow, boolean newTrack) { return withProp(io.lvjb.runtime.PropId.FLEX_ITEM, io.lvjb.runtime.Layout.flexItem(grow, newTrack)); }
    /** Absolute alignment within the parent (LvAlign value); for stack()
     *  children this is how you position overlays. */
    public El align(int lvAlign) { return withProp(io.lvjb.runtime.PropId.ALIGN, lvAlign); }
    /** Phase 3: anchor this element relative to another mounted {@link io.lvjb.runtime.Node}
     *  (e.g. a toolbar button), optionally clamping inside the viewport. */
    public El alignTo(io.lvjb.runtime.Node anchor, int lvAlign, int ofsX, int ofsY, boolean clamp) {
        if (anchor == null) return this;
        return withProp(io.lvjb.runtime.PropId.ALIGN_TO,
                io.lvjb.runtime.PropId.alignTo(anchor.id(), lvAlign, ofsX, ofsY, clamp));
    }
    /** Phase 3: report pointer events (PRESSED/PRESSING/RELEASED/CLICKED) in
     *  widget-local coordinates instead of global screen coordinates. */
    public El pointerLocal(boolean local) {
        return withProp(io.lvjb.runtime.PropId.POINTER_LOCAL, local ? 1 : 0);
    }

    /** Phase 3: declarative anchored popover (Compose {@code Popup} / SwiftUI
     *  {@code .popover} analog). Returns {@code null} when closed; when open,
     *  mounts a full-screen dismiss scrim + the content anchored to {@code anchor}
     *  and clamped within the viewport. */
    public static El popover(boolean open, io.lvjb.runtime.Node anchor, int lvAlign,
                             int ofsX, int ofsY, Handler onDismiss,
                             java.util.function.Supplier<El> content) {
        if (!open) return null;
        El card = content.get();
        if (card == null) return null;
        card = card.floating(true);
        if (anchor != null) card = card.alignTo(anchor, lvAlign, ofsX, ofsY, true);
        El scrim = box().fillMaxSize().bgColor(0x00000000).borderWidth(0).padAll(0)
                .scrollable(false).scrollbarMode(0).floating(true);
        if (onDismiss != null) scrim = scrim.onClicked(onDismiss);
        return scrim.children(card);
    }
    /** lv_dir_t mask: 0 NONE, 1 TOP, 2 BOTTOM, 4 LEFT, 8 RIGHT, 15 ALL.
     *  Direction mask ONLY — to disable scrolling use {@link #scrollable}. */
    public El scrollMode(int dirMask) { return withProp(io.lvjb.runtime.PropId.SCROLL_MODE, dirMask); }

    /** W5d: master scroll switch. To make a container non-scrolling use
     *  this — NOT scrollMode(0) (that only masks directions and breaks
     *  indev scroll-chain direction tests). */
    public El scrollable(boolean b) { return withProp(io.lvjb.runtime.PropId.SCROLLABLE, b ? 1 : 0); }

    /** W5d: auto-scroll this widget into view when focused (default on). */
    public El scrollOnFocus(boolean b) { return withProp(io.lvjb.runtime.PropId.SCROLL_ON_FOCUS, b ? 1 : 0); }
    /** lv_scrollbar_mode_t: 0 OFF, 1 ON, 2 ACTIVE, 3 AUTO. */
    public El scrollbarMode(int mode) { return withProp(io.lvjb.runtime.PropId.SCROLLBAR_MODE, mode); }
    public El hidden(boolean b) { return withProp(io.lvjb.runtime.PropId.HIDDEN, b ? 1 : 0); }
    public El disabled(boolean b) { return withProp(io.lvjb.runtime.PropId.DISABLED, b ? 1 : 0); }
    public El checked(boolean b){ return withProp(io.lvjb.runtime.PropId.CHECKED, b ? 1 : 0); }
    public El transition(TransitionSpec spec) { return withProp(io.lvjb.runtime.PropId.TRANSITION, spec.wire()); }
    public El transition(byte[] policyBlob) { return withProp(io.lvjb.runtime.PropId.TRANSITION, policyBlob); }

    /** Conditional props, Compose Modifier.then-style: apply only when
     *  cond holds. Removal semantics on cond flip follow contract C2.
     *  The receiver may escape into fn, so freeze it before applying. */
    public El applyIf(boolean cond, java.util.function.UnaryOperator<El> fn) {
        if (!cond) return this;
        owned = false;                     // fn can capture and reuse `this`
        return Objects.requireNonNull(fn.apply(this), "applyIf result");
    }

    // --- events (stable-proxy registration happens in the Host, C3) ---
    public El onClicked(Handler h)        { return withHandler(1 << 0, h); }
    public El onPressed(Handler h)        { return withHandler(1 << 1, h); }
    public El onReleased(Handler h)       { return withHandler(1 << 2, h); }
    public El onValueChanged(IntHandler h){ return withHandler(1 << 3, h); }
    /** Subscribe to UTF-8 text edits on a {@link #textArea()} / {@link #textField(State)}. */
    public El onTextChanged(StringHandler h){ return withHandler(1 << 3, h); }
    public El onLongPressed(Handler h)    { return withHandler(1 << 4, h); }
    public El onKey(IntHandler h)         { return withHandler(1 << 5, h); }
    public El onEscape(Handler h)         { return onKey(k -> { if (k == KeyCode.ESC) h.onEvent(); }); }
    public El onEnter(Handler h)          { return onKey(k -> { if (k == KeyCode.ENTER) h.onEvent(); }); }
    public El onFocused(Handler h)        { return withHandler(1 << 6, h); }
    public El onDefocused(Handler h)      { return withHandler(1 << 7, h); }
    public El onChecked(Handler h)        { return withHandler(1 << 8, h); }
    public El onUnchecked(Handler h)      { return withHandler(1 << 9, h); }
    public El onReady(Handler h)          { return withHandler(1 << 10, h); }
    public El onCancel(Handler h)         { return withHandler(1 << 11, h); }
    /** Generic single-bit subscription (SIZE_CHANGED, PRESSING, …). */
    public El on(int singleBitMask, Handler h) {
        if (Integer.bitCount(singleBitMask) != 1)
            throw new IllegalArgumentException("not a single-bit mask");
        return withHandler(singleBitMask, h);
    }

    /** Value-bearing single-bit subscription: the proxy forwards
     *  payload0/payload1 (PRESSING pointer coords, SIZE_CHANGED w/h, …). */
    public El onValue(int singleBitMask, PointHandler h) {
        if (Integer.bitCount(singleBitMask) != 1)
            throw new IllegalArgumentException("not a single-bit mask");
        return withHandler(singleBitMask, h);
    }

    /** Chart pressed-point feedback (cursor value reading). Sets CHART_PRESSED
     *  (151) so C emits TYPE_CHART_PRESSED, and routes it to {@code h}:
     *  x = data-domain point index (-1 = released/none), y = first-series value
     *  at that index. Synthetic chart record space — not an LVGL event bit. */
    public El onChartPressed(PointHandler h) {
        prop(PropId.CHART_PRESSED, 1);
        return withHandler(CHART_PRESSED_BIT, h);
    }

    /** Sentinel handler bit routing to EventDispatcher.onChart (TYPE_CHART_PRESSED),
     *  kept out of the LVGL event mask. */
    public static final int CHART_PRESSED_BIT = 1 << 20;

    /** Chart cursor (Batch 4.3): lazily create a crosshair cursor with this ARGB
     *  color + direction (LV_DIR_VER=12 for a vertical line). Idempotent. */
    public El chartCursor(int argb, int dir) {
        return prop(PropId.CHART_CURSOR, PropId.chartCursor(argb, dir));
    }
    /** Stick the chart cursor to a data point (series index + point id); a line +
     *  marker is drawn at that point. pointId = -1 detaches the cursor. */
    public El chartCursorPoint(int series, int pointId) {
        return prop(PropId.CHART_CURSOR_POINT, PropId.chartCursorPoint(series, pointId));
    }
    /** Free-position the chart cursor at x/y relative to the plot. */
    public El chartCursorPos(int x, int y) {
        return prop(PropId.CHART_CURSOR_POS, PropId.chartCursorPos(x, y));
    }
    /** Customize the chart cursor style (LV_PART_CURSOR): line width/opacity/dash
     *  + point marker size/radius/opacity. Color stays from {@link #chartCursor}.
     *  dashWidth 0 = solid line. */
    public El chartCursorStyle(int lineWidth, int lineOpa, int dashWidth, int dashGap,
                               int pointSize, int pointRadius, int pointOpa) {
        return prop(PropId.CHART_CURSOR_STYLE, PropId.chartCursorStyle(
                lineWidth, lineOpa, dashWidth, dashGap, pointSize, pointRadius, pointOpa));
    }
    /** Chart swipe-gesture feedback (swipe-to-pan). Sets CHART_GESTURE(160) and
     *  routes TYPE_GESTURE to {@code h}: value = lv_dir_t direction (LV_DIR_LEFT=1,
     *  RIGHT=2, TOP=4, BOTTOM=8). A fast flick fires this; a slow drag still moves
     *  the cursor via {@link #onChartPressed}. */
    public El onChartGesture(IntHandler h) {
        prop(PropId.CHART_GESTURE, 1);
        return withHandler(CHART_GESTURE_BIT, h);
    }
    /** Sentinel handler bit routing to EventDispatcher.onChart (TYPE_GESTURE). */
    public static final int CHART_GESTURE_BIT = 1 << 21;

    /** Plan Item 6: first-class TYPE_FONT_METRICS callback (x = advance, y = lineHeight). */
    public El onFontMetrics(PointHandler h) {
        return withHandler(FONT_METRICS_BIT, h);
    }

    /** Sentinel handler bit routing to EventDispatcher.onFontMetrics (TYPE_FONT_METRICS). */
    public static final int FONT_METRICS_BIT = 1 << 22;

    @Override public String toString() {
        return "El(type=" + type + (key != null ? ", key=" + key : "")
                + ", props=" + props.size() + ", children=" + children.size() + ")";
    }
}