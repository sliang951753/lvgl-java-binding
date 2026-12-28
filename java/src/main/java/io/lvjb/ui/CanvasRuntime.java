package io.lvjb.ui;

import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;
import io.lvjb.ui.draw.DrawScope;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * U1c canvas draw runtime — extracted from Host (review r4 maintainability).
 * Owns the per-canvas layer nodes, size gating (C5), draw-phase State
 * subscriptions and the draw-only fast path (C4b). Host delegates mount /
 * update / unmount / size-feedback / flush here; the reconcile tree itself
 * stays in Host. Behavior is identical to the former inline implementation.
 *
 * <p>Package-private collaborator; not part of the public API.
 */
final class CanvasRuntime {
    private final StateStore store;

    /** Canvases needing a draw-only pass this frame (C4b fast path). */
    private final LinkedHashSet<CanvasState> drawDirty = new LinkedHashSet<>();
    /** O(1) lookup from any owned node id (owner/static/dyn) to its CanvasState. */
    private final java.util.Map<Integer, CanvasState> byNodeId = new java.util.HashMap<>();

    CanvasRuntime(StateStore store) {
        this.store = store;
    }

    /** Layers + size + draw-phase subscriptions for one mounted canvas. */
    final class CanvasState {
        final Host.Entry owner;
        /** static + dynamic layer nodes; single-layer uses dyn only. */
        Node staticNode;                 // null = single-layer (owner.node draws)
        Node dynNode;                    // == owner.node when single-layer
        float w, h;                      // last known size (0 = unknown)
        boolean sizeFromEvent;
        CanvasEl.Draw staticDraw, dynDraw;
        byte[] staticBytes, dynBytes;    // last sent blobs (dedup)
        int staticSizeW, staticSizeH;    // size the static blob was built for
        final List<State<?>> dynSubs = new ArrayList<>();
        final List<State<?>> staticSubs = new ArrayList<>();
        boolean dynDirty = true, staticDirty = true;
        final Dependent dynInvalidator = () -> { dynDirty = true; drawDirty.add(this); };
        final Dependent staticInvalidator = () -> { staticDirty = true; drawDirty.add(this); };
        CanvasState(Host.Entry owner) { this.owner = owner; }
    }

    /** O(1) lookup for the canvas owning a node id (null if none). */
    CanvasState find(int nodeId) {
        return byNodeId.get(nodeId);
    }

    /** C5: layout size feedback marks both layers dirty for a redraw. */
    void onSize(CanvasState cs, int w, int h) {
        cs.w = w; cs.h = h;
        cs.sizeFromEvent = true;
        cs.dynDirty = true; cs.staticDirty = true;
        drawDirty.add(cs);
    }

    /** Frame-boundary delivery of draw-phase subscriptions into invalidators. */
    void flushSubs(Host.Entry e) {
        if (e == null) return;
        if (e.scope != null) { flushSubs(e.child); return; }
        CanvasState cs = e.canvas;
        if (cs != null) {
            for (State<?> s : cs.dynSubs) s.flushPendingTo(cs.dynInvalidator);
            for (State<?> s : cs.staticSubs) s.flushPendingTo(cs.staticInvalidator);
        }
        for (Host.Entry c : e.children) flushSubs(c);
    }

    void mount(Host.Entry e, CanvasEl c) {
        CanvasState cs = new CanvasState(e);
        e.canvas = cs;
        cs.staticDraw = c.staticDraw;
        cs.dynDraw = c.dynamicDraw;
        if (c.staticDraw != null) {
            // dual-layer: owner is a plain container; two stacked VECTORs.
            // Disable CLICKABLE on child layers so pointer events (PRESSING,
            // CLICKED, RELEASED) on the owner CanvasEl are never eaten.
            cs.staticNode = store.create(WidgetType.VECTOR, e.node);
            cs.staticNode.set(PropId.CLICKABLE, 0);
            cs.dynNode = store.create(WidgetType.VECTOR, e.node);
            cs.dynNode.set(PropId.CLICKABLE, 0);
            byNodeId.put(cs.staticNode.id(), cs);
            byNodeId.put(cs.dynNode.id(), cs);
        } else {
            cs.dynNode = e.node;             // single layer draws on the owner
        }
        byNodeId.put(e.node.id(), cs);
        // explicit size = known immediately; else C5 gates on SIZE_CHANGED.
        // PCT / SIZE_CONTENT encodings are NOT pixels — they resolve in C
        // layout; treating them as px would bake the raw 0x2000xxxx word
        // into the draw size (lesson: gate on plain px only).
        Integer w = e.el.props.get(PropId.WIDTH) instanceof Integer
                ? (Integer) e.el.props.get(PropId.WIDTH) : null;
        Integer h = e.el.props.get(PropId.HEIGHT) instanceof Integer
                ? (Integer) e.el.props.get(PropId.HEIGHT) : null;
        boolean plainPx = w != null && h != null && w > 0 && h > 0
                && (w & 0x20000000) == 0 && (h & 0x20000000) == 0;
        if (plainPx) { cs.w = w; cs.h = h; }
        else {
            e.internalMask |= EventMask.SIZE_CHANGED;
            e.node.enableEvents(EventMask.SIZE_CHANGED);
        }
        if (c.fontName != null) {
            e.node.set(PropId.FONT, FontRegistry.font(c.fontName, c.fontSize));
            if (cs.staticNode != null) {
                cs.staticNode.set(PropId.FONT, FontRegistry.font(c.fontName, c.fontSize));
                cs.dynNode.set(PropId.FONT, FontRegistry.font(c.fontName, c.fontSize));
            }
        }
        drawDirty.add(cs);
    }

    void update(Host.Entry e, CanvasEl c) {
        CanvasState cs = e.canvas;
        if (cs == null) { mount(e, c); return; }
        boolean layerShapeChanged = (cs.staticDraw == null) != (c.staticDraw == null);
        if (layerShapeChanged) {           // single<->dual: rebuild layer nodes
            unmount(e);
            mount(e, c);
            return;
        }
        cs.staticDraw = c.staticDraw;
        cs.dynDraw = c.dynamicDraw;
        // C4b: render rebuilt the lambdas — captured locals may differ.
        cs.dynDirty = true;
        if (cs.staticDraw != null) cs.staticDirty = true;
        drawDirty.add(cs);
        // explicit size changes flow through props; keep cs in sync
        // (plain px only — PCT/CONTENT resolve in C, see mount)
        Object w = e.el.props.get(PropId.WIDTH), h = e.el.props.get(PropId.HEIGHT);
        if (w instanceof Integer && h instanceof Integer
                && (Integer) w > 0 && (Integer) h > 0
                && ((Integer) w & 0x20000000) == 0 && ((Integer) h & 0x20000000) == 0
                && !cs.sizeFromEvent) {
            if (cs.w != (Integer) w || cs.h != (Integer) h) {
                cs.w = (Integer) w; cs.h = (Integer) h;
                cs.staticDirty = true;
            }
        }
    }

    void unmount(Host.Entry e) {
        CanvasState cs = e.canvas;
        if (cs == null) return;
        for (State<?> s : cs.dynSubs) s.removeDependent(cs.dynInvalidator);
        for (State<?> s : cs.staticSubs) s.removeDependent(cs.staticInvalidator);
        drawDirty.remove(cs);
        byNodeId.remove(e.node.id());
        if (cs.staticNode != null) {
            byNodeId.remove(cs.staticNode.id());
            byNodeId.remove(cs.dynNode.id());
            store.delete(cs.staticNode);
            store.delete(cs.dynNode);
        }
        // release the internal SIZE_CHANGED bit unless a user handler owns it
        e.internalMask &= ~EventMask.SIZE_CHANGED;
        if (!e.handlers.containsKey(EventMask.SIZE_CHANGED))
            e.node.setEvents(e.node.eventMask() & ~EventMask.SIZE_CHANGED);
        e.canvas = null;
    }

    /** C4b draw-only fast path: re-run dirty canvas lambdas WITHOUT a tree
     *  reconcile (render() already re-ran canvases it touched). */
    void flush() {
        if (drawDirty.isEmpty()) return;
        List<CanvasState> todo = new ArrayList<>(drawDirty);
        drawDirty.clear();
        for (CanvasState cs : todo) drawCanvas(cs);
    }

    /** Run dirty draw lambdas, collect their State reads, emit blob UPDATEs
     *  only when bytes changed (C hash cache pays off downstream too). */
    private void drawCanvas(CanvasState cs) {
        if (cs.w <= 0 || cs.h <= 0) return;          // C5 size gate
        DrawScope.Size size = new DrawScope.Size(cs.w, cs.h);
        if (cs.staticDraw != null && cs.staticDirty) {
            cs.staticDirty = false;
            byte[] blob = runDraw(cs.staticDraw, size, cs.staticSubs, cs.staticInvalidator);
            syncLayerSize(cs.staticNode, cs, size);
            if (blob != null && !java.util.Arrays.equals(blob, cs.staticBytes)) {
                cs.staticBytes = blob;
                cs.staticNode.set(PropId.DISPLAY_LIST, blob);
            }
        }
        if (cs.dynDraw != null && cs.dynDirty) {
            cs.dynDirty = false;
            byte[] blob = runDraw(cs.dynDraw, size, cs.dynSubs, cs.dynInvalidator);
            syncLayerSize(cs.dynNode, cs, size);
            if (blob != null && !java.util.Arrays.equals(blob, cs.dynBytes)) {
                cs.dynBytes = blob;
                cs.dynNode.set(PropId.DISPLAY_LIST, blob);
            }
        }
    }

    private void syncLayerSize(Node layer, CanvasState cs, DrawScope.Size size) {
        // dual-layer children need explicit geometry; single layer == owner
        if (layer != cs.owner.node) {
            layer.set(PropId.X, 0).set(PropId.Y, 0)
                 .set(PropId.WIDTH, (int) size.w).set(PropId.HEIGHT, (int) size.h);
        }
    }

    private byte[] runDraw(CanvasEl.Draw fn, DrawScope.Size size,
                           List<State<?>> subs, Dependent invalidator) {
        for (State<?> s : subs) s.removeDependent(invalidator);
        subs.clear();
        io.lvjb.runtime.DisplayList.Builder b = io.lvjb.runtime.DisplayList.builder();
        DrawScope scope = new DrawScope(b, size);
        State.track(s -> { subs.add(s); s.addDependent(invalidator); }, () -> {
            fn.accept(scope, size);
            return null;
        });
        // Empty draw (lambda emitted nothing — e.g. an overlay with no
        // selection / a not-yet-loaded proxy) is a BLANK canvas, not an
        // error. C's compile rejects n==0, so skip the wire send: the node
        // keeps whatever it last drew (nothing on first draw). Subscriptions
        // above are still collected, so a later State change re-runs the
        // lambda and paints when there IS content. SwiftUI/Compose shape.
        if (b.commandCount() == 0) return null;
        return b.build().bytes();
    }
}
