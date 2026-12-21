package io.lvjb.ui;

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
 * U1a scope: positional reconcile only. `key` is carried and validated
 * (duplicate/mixed keys within one sibling list throw) but key-based
 * matching lands in U1b.
 *
 * Builder methods return NEW instances (copy-on-write): an El handed to
 * a parent is never mutated afterwards, so render functions stay pure.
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

    public final int type;                 // WidgetType.wire
    public final String key;               // null = positional
    final Map<Integer, Object> props;      // PropId -> value (immutable copy)
    final Map<Integer, Object> handlers;   // EventMask bit -> Handler|IntHandler
    final List<El> children;
    /** U1c: canvas draw metadata (null for ordinary elements). */
    final CanvasEl canvas;
    /** Review follow-up: first-class ref callback — the Host hands the
     *  runtime Node to the app on mount/update (null on unmount). Replaces
     *  the hostRef[] + host.node(key) imperative escape pattern. */
    final java.util.function.Consumer<io.lvjb.runtime.Node> ref;
    /** Review follow-up: one-shot command queue (CAL_PICK, SCROLL_TO…).
     *  Commands are triggers, not state: the Host applies them AFTER props
     *  on mount/update, every render re-fires the declared ones. */
    final List<int[]> commands;            // [propId, intValue]
    final List<Object[]> blobCommands;     // [propId, byte[]]

    private El(int type, String key, Map<Integer, Object> props,
               Map<Integer, Object> handlers, List<El> children, CanvasEl canvas) {
        this(type, key, props, handlers, children, canvas, null,
             Collections.emptyList(), Collections.emptyList());
    }

    private El(int type, String key, Map<Integer, Object> props,
               Map<Integer, Object> handlers, List<El> children, CanvasEl canvas,
               java.util.function.Consumer<io.lvjb.runtime.Node> ref,
               List<int[]> commands, List<Object[]> blobCommands) {
        this.type = type;
        this.key = key;
        this.props = props;
        this.handlers = handlers;
        this.children = children;
        this.canvas = canvas;
        this.ref = ref;
        this.commands = commands;
        this.blobCommands = blobCommands;
    }

    private El(int type) {
        this(type, null, Collections.emptyMap(), Collections.emptyMap(),
             Collections.emptyList(), null);
    }

    // --- factories (the common widgets; extend freely, wire ids are stable) ---
    public static El box()      { return new El(0); }
    public static El label()    { return new El(1); }
    public static El button()   { return new El(2); }
    public static El slider()   { return new El(3); }
    public static El bar()      { return new El(5); }
    public static El checkbox() { return new El(6); }
    public static El vector()   { return new El(10); }
    /** U1c: self-drawn canvas (VECTOR node + draw lambda, see CanvasEl). */
    public static CanvasEl canvas() { return new CanvasEl(new El(10), null, null, null, 0); }
    /** Escape hatch for widget kinds without sugar yet. */
    public static El of(int widgetTypeWire) { return new El(widgetTypeWire); }

    // --- copy-on-write builders ---
    private El withProp(int propId, Object value) {
        Objects.requireNonNull(value, "value");
        Map<Integer, Object> p = new LinkedHashMap<>(props);
        p.put(propId, value);
        return new El(type, key, p, handlers, children, canvas, ref, commands, blobCommands);
    }

    private El withHandler(int bit, Object handler) {
        Map<Integer, Object> h = new LinkedHashMap<>(handlers);
        h.put(bit, handler);
        return new El(type, key, props, h, children, canvas, ref, commands, blobCommands);
    }

    public El key(String k) {
        Objects.requireNonNull(k, "key");
        return new El(type, k, props, handlers, children, canvas, ref, commands, blobCommands);
    }

    public El children(El... kids) {
        List<El> list = Collections.unmodifiableList(new ArrayList<>(Arrays.asList(kids)));
        validateKeys(list);
        return new El(type, key, props, handlers, list, canvas, ref, commands, blobCommands);
    }

    /** U1c: attach canvas draw metadata (CanvasEl.element() path). */
    El withCanvas(CanvasEl c) {
        return new El(type, key, props, handlers, children, c, ref, commands, blobCommands);
    }

    /** First-class node ref: called with the runtime Node after mount and
     *  after every update of this element, and with null on unmount. The
     *  declarative replacement for host.node(key) escapes — store the Node
     *  (or derive ids) in the callback instead of a global Host[] array. */
    public El ref(java.util.function.Consumer<io.lvjb.runtime.Node> cb) {
        return new El(type, key, props, handlers, children, canvas,
                Objects.requireNonNull(cb, "ref"), commands, blobCommands);
    }

    /** Declare a command trigger (CAL_PICK etc.). Commands are NOT state:
     *  they ride dirtyProps only and fire after props on every render that
     *  includes this element. For event-driven one-shots prefer ref +
     *  Node.command inside the handler; use this for state-derived
     *  triggers (e.g. scrollIntoView while a keyboard is open). */
    public El command(int propId, int value) {
        List<int[]> cs = new ArrayList<>(commands);
        cs.add(new int[]{propId, value});
        return new El(type, key, props, handlers, children, canvas, ref,
                Collections.unmodifiableList(cs), blobCommands);
    }

    /** Blob-valued command trigger (SCROLL_TO etc.). */
    public El command(int propId, byte[] value) {
        List<Object[]> cs = new ArrayList<>(blobCommands);
        cs.add(new Object[]{propId, value.clone()});
        return new El(type, key, props, handlers, children, canvas, ref,
                commands, Collections.unmodifiableList(cs));
    }

    /** U1b precondition, enforced NOW: within one sibling list either all
     *  children are keyed or none are; duplicate keys throw. */
    static void validateKeys(List<El> kids) {
        boolean anyKeyed = false, anyUnkeyed = false;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (El e : kids) {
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
    public El text(String s)    { return withProp(io.lvjb.runtime.PropId.TEXT, s); }
    public El value(int v)      { return withProp(io.lvjb.runtime.PropId.VALUE, v); }
    public El minValue(int v)   { return withProp(io.lvjb.runtime.PropId.MIN_VALUE, v); }
    public El maxValue(int v)   { return withProp(io.lvjb.runtime.PropId.MAX_VALUE, v); }
    public El bgColor(int argb) { return withProp(io.lvjb.runtime.PropId.BG_COLOR, io.lvjb.runtime.Color.of(argb)); }
    public El textColor(int argb) { return withProp(io.lvjb.runtime.PropId.TEXT_COLOR, io.lvjb.runtime.Color.of(argb)); }
    public El radius(int v)     { return withProp(io.lvjb.runtime.PropId.RADIUS, v); }
    public El borderWidth(int v){ return withProp(io.lvjb.runtime.PropId.BORDER_WIDTH, v); }
    public El padAll(int v)     { return withProp(io.lvjb.runtime.PropId.PAD_ALL, v); }
    public El opa(int v)        { return withProp(io.lvjb.runtime.PropId.OPA, v); }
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
    public El transition(byte[] policyBlob) { return withProp(io.lvjb.runtime.PropId.TRANSITION, policyBlob); }

    /** Conditional props, Compose Modifier.then-style: apply only when
     *  cond holds. Removal semantics on cond flip follow contract C2
     *  (defaults table for zero-valued props; theme styles need explicit
     *  ternaries). */
    public El applyIf(boolean cond, java.util.function.UnaryOperator<El> fn) {
        return cond ? Objects.requireNonNull(fn.apply(this), "applyIf result") : this;
    }

    // --- events (stable-proxy registration happens in the Host, C3) ---
    public El onClicked(Handler h)        { return withHandler(1 << 0, h); }
    public El onPressed(Handler h)        { return withHandler(1 << 1, h); }
    public El onReleased(Handler h)       { return withHandler(1 << 2, h); }
    public El onValueChanged(IntHandler h){ return withHandler(1 << 3, h); }
    public El onLongPressed(Handler h)    { return withHandler(1 << 4, h); }
    public El onFocused(Handler h)        { return withHandler(1 << 6, h); }
    public El onDefocused(Handler h)      { return withHandler(1 << 7, h); }
    public El onChecked(Handler h)        { return withHandler(1 << 8, h); }
    public El onUnchecked(Handler h)      { return withHandler(1 << 9, h); }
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

    @Override public String toString() {
        return "El(type=" + type + (key != null ? ", key=" + key : "")
                + ", props=" + props.size() + ", children=" + children.size() + ")";
    }
}