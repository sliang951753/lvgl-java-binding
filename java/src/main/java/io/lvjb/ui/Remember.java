package io.lvjb.ui;

import java.util.function.Supplier;

/**
 * Component-local state and values (review r4 architecture) — the Compose
 * {@code remember} / SwiftUI {@code @State} analog for the declarative layer.
 *
 * <p>A value returned by {@code remember} is stored in the slot table of the
 * CURRENT render boundary (the Host root render, or an {@link El#scope}
 * supplier). It is created once via {@code init}, survives every re-render
 * of that boundary, and is discarded automatically when the boundary
 * unmounts. This lets a reusable component own internal state (expand /
 * collapse, a draft input, a local animation phase) without lifting it to
 * the application root.
 *
 * <pre>{@code
 * El.scope(() -> {
 *     State<Boolean> open = Remember.remember(() -> State.of(false));
 *     return El.column().children(
 *         El.button().text(open.get() ? "Hide" : "Show")
 *             .onClicked(() -> open.set(!open.get())),
 *         open.get() ? El.label().text("details") : El.box());
 * });
 * }</pre>
 *
 * <p>Rules (same shape as Compose):
 * <ul>
 * <li>Only call inside a render function (Host render or scope supplier);
 *     elsewhere it throws.</li>
 * <li>The positional form keys by call order — keep calls in a STABLE
 *     order across re-renders. For conditional state use the keyed form
 *     {@code remember("name", init)}.</li>
 * <li>Remembered {@link State} cells read in the boundary subscribe it
 *     through the normal tracking path, so they dirty exactly that
 *     boundary — a scope-local cell re-renders only its component.</li>
 * </ul>
 *
 * <p>Single-threaded by design, like {@link State}.
 */
public final class Remember {
    private static Composition current;

    private Remember() {}

    /** Host enters a boundary's composition before running its render fn.
     *  Returns the previous composition so nested/re-entrant entries restore
     *  it cleanly (matching State.track and CompositionLocal.swap). */
    static Composition enter(Composition c) {
        Composition prev = current;
        current = c;
        c.beginRender();
        return prev;
    }

    static void exit(Composition prev) {
        current = prev;
    }

    /** The current boundary's composition (shared with {@link Effects}). */
    static Composition currentComposition() {
        return current;
    }

    /** Positional remember: keyed by call order within the render fn. */
    @SuppressWarnings("unchecked")
    public static <T> T remember(Supplier<T> init) {
        Composition c = require();
        return (T) c.slot(c.cursor++, init);
    }

    /** Keyed remember: stable across conditional / reordered calls. */
    @SuppressWarnings("unchecked")
    public static <T> T remember(String key, Supplier<T> init) {
        return (T) require().slot(key, init);
    }

    /** Key-invalidated memoization (Compose {@code remember(depKey) { ... }}):
     *  computes {@code init} once and recomputes whenever {@code depKey}
     *  changes by {@link java.util.Objects#equals}. Positional slot. */
    @SuppressWarnings("unchecked")
    public static <T> T rememberValue(Object depKey, Supplier<T> init) {
        Composition c = require();
        return (T) c.memoSlot(c.cursor++, depKey, init);
    }

    private static Composition require() {
        Composition c = current;
        if (c == null)
            throw new IllegalStateException(
                    "remember() must be called inside a render function "
                    + "(Host root render or El.scope supplier)");
        return c;
    }
}
