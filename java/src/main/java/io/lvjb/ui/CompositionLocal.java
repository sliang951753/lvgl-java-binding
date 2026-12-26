package io.lvjb.ui;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Implicit tree context — the Compose {@code CompositionLocal} / SwiftUI
 * {@code @Environment} analog (review r4 architecture). A value provided
 * by an ancestor is readable by any descendant during render, without
 * threading it through every function signature. This is what lets a
 * subtree declare "dark sidebar here, light content there" locally.
 *
 * <pre>{@code
 * CompositionLocal<Theme> LocalTheme = new CompositionLocal<>(() -> Theme.LIGHT);
 *
 * // provider (runs its subtree inline; reads stay in the parent scope):
 * LocalTheme.provide(Theme.DARK, () ->
 *     El.box().children(sidebar()));   // sidebar() reads LocalTheme.current()
 *
 * // consumer, anywhere below:
 * Theme t = LocalTheme.current();
 * }</pre>
 *
 * <p>Semantics:
 * <ul>
 * <li>{@link #provide} runs the subtree supplier INLINE (push value, run,
 *     pop), so State reads inside it subscribe the enclosing render scope
 *     exactly as if written there — a provider does not isolate.</li>
 * <li>The active context is snapshotted onto the produced El, so descendant
 *     {@link El#scope} boundaries (which run later, during reconcile)
 *     inherit the values that were in effect when they were built.</li>
 * <li>Nested providers shadow outer ones for the same key; the outer value
 *     is restored on exit.</li>
 * <li>{@link #current()} outside any provider returns the default.</li>
 * </ul>
 *
 * <p>Single-threaded by design, like {@link State} and {@link Remember}.
 */
public final class CompositionLocal<T> {
    /** Active context for the render currently executing (Host swaps this
     *  around the root render and each scope run). */
    static Map<CompositionLocal<?>, Object> active = new HashMap<>();

    private final Supplier<T> defaultFn;
    private T defaultValue;
    private boolean defaultComputed;

    public CompositionLocal(Supplier<T> defaultFn) {
        this.defaultFn = Objects.requireNonNull(defaultFn, "default");
    }

    /** The nearest provided value, or the default when none is in effect. */
    @SuppressWarnings("unchecked")
    public T current() {
        if (active.containsKey(this)) return (T) active.get(this);
        if (!defaultComputed) {
            defaultValue = defaultFn.get();
            defaultComputed = true;
        }
        return defaultValue;
    }

    /** Provide a value to a subtree. The supplier runs inline; descendant
     *  {@link El#scope} boundaries capture the active context directly at
     *  construction time (zero-copy — no tree walk or El cloning). */
    public El provide(T value, Supplier<El> subtree) {
        Objects.requireNonNull(subtree, "subtree");
        boolean had = active.containsKey(this);
        Object prev = active.get(this);
        active.put(this, value);
        try {
            return subtree.get();
        } finally {
            if (had) active.put(this, prev);
            else active.remove(this);
        }
    }

    /** Snapshot the current active context for a scope boundary (null when
     *  empty so unscoped/default trees allocate nothing). */
    static Map<CompositionLocal<?>, Object> snapshotActive() {
        return active.isEmpty() ? null : new HashMap<>(active);
    }

    // --- Host hooks (package-private) ------------------------------------

    /** Replace the active context; returns the previous map for restore. */
    static Map<CompositionLocal<?>, Object> swap(Map<CompositionLocal<?>, Object> next) {
        Map<CompositionLocal<?>, Object> prev = active;
        active = next;
        return prev;
    }

    static Map<CompositionLocal<?>, Object> copyOf(Map<CompositionLocal<?>, Object> ctx) {
        return ctx == null ? new HashMap<>() : new HashMap<>(ctx);
    }
}
