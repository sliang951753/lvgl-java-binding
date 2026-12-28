package io.lvjb.ui;

import java.util.function.Consumer;

/**
 * Unidirectional Data Flow (MVI) Store contract for {@code io.lvjb.ui} apps.
 *
 * <p>State flows down via {@link #state()} (read-only) and user intents flow
 * up via {@link #dispatch(Object)}. Implements {@link Consumer} so a store can
 * be passed directly to pure View functions taking {@code Consumer<I>}.
 *
 * @param <S> immutable UI state snapshot type
 * @param <I> typed user/system intent hierarchy
 */
public interface Store<S, I> extends Consumer<I> {

    /** Read-only observable handle to the current UI state snapshot. */
    ReadState<S> state();

    /** Process one user or system intent and update state atomically. */
    void dispatch(I intent);

    @Override
    default void accept(I intent) {
        dispatch(intent);
    }
}
