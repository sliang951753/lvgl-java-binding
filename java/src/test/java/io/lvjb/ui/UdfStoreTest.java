package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.StateStore;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies Phase 1 UDF primitives: ReadState<T> and Store<S, I> reactivity with Host. */
class UdfStoreTest {

    interface CounterIntent {
        final class Inc implements CounterIntent {}
        final class Reset implements CounterIntent {}
    }

    static final class CounterStore implements Store<Integer, CounterIntent> {
        private final State<Integer> count = State.of(0);

        @Override public ReadState<Integer> state() { return count; }

        @Override public void dispatch(CounterIntent intent) {
            if (intent instanceof CounterIntent.Inc) {
                count.set(count.peek() + 1);
            } else if (intent instanceof CounterIntent.Reset) {
                count.set(0);
            }
        }
    }

    @Test void readStateSubscribesHostAndStoreDispatchesAtomically() {
        CounterStore store = new CounterStore();
        ReadState<Integer> readOnly = store.state();
        int[] renders = {0};

        Host host = new Host(new StateStore(), new EventDispatcher(), () -> {
            renders[0]++;
            return El.label().key("lbl").text("count=" + readOnly.get());
        });

        host.frame();
        assertEquals(1, renders[0]);
        assertEquals(0, readOnly.peek());

        store.dispatch(new CounterIntent.Inc());
        host.frame();
        assertEquals(2, renders[0]);
        assertEquals(1, readOnly.peek());

        // Consumer<I> adapter works identically
        store.accept(new CounterIntent.Reset());
        host.frame();
        assertEquals(3, renders[0]);
        assertEquals(0, readOnly.peek());

        // Equal state is a no-op (no redundant render)
        store.dispatch(new CounterIntent.Reset());
        host.frame();
        assertEquals(3, renders[0]);
    }
}
