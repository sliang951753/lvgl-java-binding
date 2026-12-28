package io.lvjb.ui;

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
}
