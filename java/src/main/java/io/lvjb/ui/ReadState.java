package io.lvjb.ui;

import java.util.Objects;
import java.util.function.Function;

/**
 * Read-only view of an observable {@link State} cell.
 *
 * <p>ViewModels and MVI {@link Store}s should expose {@code ReadState<T>}
 * rather than mutable {@link State}{@code <T>} so View builders cannot
 * mutate application state directly (see {@code docs/ui-architecture-guideline.md}).
 */
public interface ReadState<T> {

    /** Tracked read: subscribes the current render/draw/derived scope. */
    T get();

    /** Untracked read (for reducers, diagnostics, and unit tests). */
    T peek();

    /**
     * Derive a fine-grained slice of this state for O(1) MVI recomposition.
     *
     * <p>Backed by {@link State#derived}: when this state updates, scopes
     * reading the returned slice only re-render if the selected value actually
     * changed according to {@link Objects#equals(Object, Object)}.
     */
    default <R> ReadState<R> select(Function<? super T, ? extends R> selector) {
        Objects.requireNonNull(selector, "selector");
        return State.derived(() -> selector.apply(this.get()));
    }
}
