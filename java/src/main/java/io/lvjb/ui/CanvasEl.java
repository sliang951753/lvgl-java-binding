package io.lvjb.ui;

import io.lvjb.ui.draw.DrawScope;

import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Canvas element (U1c): a VECTOR node whose DISPLAY_LIST is produced by
 * a draw lambda instead of explicit props. Compose/SwiftUI shape:
 *
 *   El.canvas("dial").draw((scope, size) -> {
 *       scope.withTransform(t -> t.rotate(angle.get(), size.w/2, size.h/2),
 *           () -> scope.fillRect(...));
 *   })
 *
 * Contracts (docs/plan-declarative.md §5.1):
 * - C5: with no explicit width/height, the first draw waits for
 *   SIZE_CHANGED (no zero-size geometry, no NaN coordinates).
 * - C4b: States read inside draw() dirty ONLY this canvas (draw-phase
 *   fast path); render-phase changes re-run the (possibly new) lambda
 *   and re-collect its internal reads.
 * - staticLayer/dynamicLayer (§3): two stacked VECTOR nodes; the static
 *   blob is sent once (C compile-once cache), the dynamic one re-sends.
 *
 * The canvas is opaque to positional/keyed reconcile: it is an El with
 * type VECTOR plus draw metadata the Host consumes.
 */
public final class CanvasEl {
    /** Draw lambda: (scope, size). Runs on the state thread only. */
    public interface Draw extends BiConsumer<DrawScope, DrawScope.Size> {}

    final El base;
    final Draw staticDraw;      // nullable
    final Draw dynamicDraw;     // nullable (plain draw() sets this)
    final String fontName;      // nullable: FontRegistry resource
    final int fontSize;         // px, with fontName

    CanvasEl(El base, Draw staticDraw, Draw dynamicDraw, String fontName, int fontSize) {
        this.base = base;
        this.staticDraw = staticDraw;
        this.dynamicDraw = dynamicDraw;
        this.fontName = fontName;
        this.fontSize = fontSize;
    }

    /** Single-layer canvas. */
    public CanvasEl draw(Draw fn) {
        Objects.requireNonNull(fn, "draw");
        return new CanvasEl(base, staticDraw, fn, fontName, fontSize);
    }

    /** Cached background layer: blob sent once per size change. */
    public CanvasEl staticLayer(Draw fn) {
        Objects.requireNonNull(fn, "staticLayer");
        return new CanvasEl(base, fn, dynamicDraw, fontName, fontSize);
    }

    /** Foreground layer re-drawn on its own State reads (动静分离). */
    public CanvasEl dynamicLayer(Draw fn) {
        Objects.requireNonNull(fn, "dynamicLayer");
        return new CanvasEl(base, staticDraw, fn, fontName, fontSize);
    }

    /** Bind a registered TTF for TextStyle.bound() text (D0 FONT_BOUND). */
    public CanvasEl font(String registryName, int sizePx) {
        Objects.requireNonNull(registryName, "fontName");
        if (sizePx <= 0) throw new IllegalArgumentException("sizePx > 0");
        return new CanvasEl(base, staticDraw, dynamicDraw, registryName, sizePx);
    }

    // --- geometry / identity passthrough (returns CanvasEl, keeps draw) ----

    public CanvasEl key(String k) { return wrap(base.key(k)); }
    public CanvasEl x(int v) { return wrap(base.x(v)); }
    public CanvasEl y(int v) { return wrap(base.y(v)); }
    public CanvasEl width(int v) { return wrap(base.width(v)); }
    public CanvasEl height(int v) { return wrap(base.height(v)); }
    public CanvasEl prop(int id, Object v) { return wrap(base.prop(id, v)); }
    public CanvasEl prop(int id, int v) { return wrap(base.prop(id, v)); }
    public CanvasEl on(int singleBitMask, El.Handler h) { return wrap(base.on(singleBitMask, h)); }
    public CanvasEl onValue(int singleBitMask, El.PointHandler h) { return wrap(base.onValue(singleBitMask, h)); }
    public CanvasEl onPressed(El.Handler h) { return wrap(base.onPressed(h)); }
    public CanvasEl onReleased(El.Handler h) { return wrap(base.onReleased(h)); }
    public CanvasEl onClicked(El.Handler h) { return wrap(base.onClicked(h)); }
    public CanvasEl pointerLocal(boolean local) { return wrap(base.pointerLocal(local)); }

    private CanvasEl wrap(El e) {
        return new CanvasEl(e, staticDraw, dynamicDraw, fontName, fontSize);
    }

    /** The underlying VECTOR element (Host consumes; children stay empty). */
    public El element() { return base.withCanvas(this); }

    /** The active draw lambda (dynamic preferred, else static). Exposed for
     *  draw-list inspection/tests: invoke with a {@link DrawScope} over a
     *  {@link io.lvjb.runtime.DisplayList.Builder} to capture the vector ops. */
    public Draw drawFunction() { return dynamicDraw != null ? dynamicDraw : staticDraw; }
}