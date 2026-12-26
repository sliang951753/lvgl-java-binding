package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review r4 architecture: component-local state via Remember (Compose
 * remember / SwiftUI @State analog). Values persist across re-renders of
 * their boundary, are independent per component, and reset on unmount.
 */
class RememberTest {

    private Host host(java.util.function.Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    @Test
    @SuppressWarnings("unchecked")
    void positionalRememberSurvivesRerender() {
        State<Integer> tick = State.of(0);
        State<Integer>[] captured = new State[1];
        Host h = host(() -> El.scope(() -> {
            State<Integer> count = Remember.remember(() -> State.of(0));
            captured[0] = count;
            tick.get();                          // force scope re-render
            return El.label().text("c=" + count.get());
        }));
        h.frame();
        assertEquals(0, captured[0].get());
        captured[0].set(5);
        tick.set(1);
        h.frame();
        assertEquals(5, captured[0].get(), "remembered state must survive re-render");
        assertEquals("c=5", h.rootNode().get(PropId.TEXT));
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoComponentsHaveIndependentState() {
        State<Integer>[] a = new State[1], b = new State[1];
        Host h = host(() -> El.box().children(
                El.scope(() -> {
                    State<Integer> c = Remember.remember(() -> State.of(0));
                    a[0] = c;
                    return El.label().text("a=" + c.get());
                }),
                El.scope(() -> {
                    State<Integer> c = Remember.remember(() -> State.of(0));
                    b[0] = c;
                    return El.label().text("b=" + c.get());
                })));
        h.frame();
        a[0].set(7);
        h.frame();
        assertEquals(7, a[0].get());
        assertEquals(0, b[0].get(), "sibling component state must be independent");
        assertNotSame(a[0], b[0]);
    }

    @Test
    @SuppressWarnings("unchecked")
    void unmountDiscardsRememberedState() {
        State<Boolean> show = State.of(true);
        State<Integer>[] captured = new State[1];
        Host h = host(() -> El.box().children(
                show.get()
                        ? El.scope(() -> {
                            State<Integer> c = Remember.remember(() -> State.of(0));
                            captured[0] = c;
                            return El.label().text("c=" + c.get());
                        })
                        : El.label().text("gone")));
        h.frame();
        captured[0].set(9);
        h.frame();
        assertEquals(9, captured[0].get());
        show.set(false);                         // unmount the component
        h.frame();
        show.set(true);                          // remount -> fresh state
        h.frame();
        assertEquals(0, captured[0].get(), "remounted component must start fresh");
    }

    @Test
    @SuppressWarnings("unchecked")
    void keyedRememberIsStableAcrossConditionalCalls() {
        State<Boolean> flag = State.of(false);
        State<Integer>[] captured = new State[1];
        Host h = host(() -> El.scope(() -> {
            if (flag.get()) Remember.remember("unused", () -> State.of(99));
            State<Integer> c = Remember.remember("count", () -> State.of(0));
            captured[0] = c;
            return El.label().text("c=" + c.get());
        }));
        h.frame();
        captured[0].set(3);
        flag.set(true);                          // a NEW positional slot appears first
        h.frame();
        assertEquals(3, captured[0].get(), "keyed slot must not shift with call order");
    }

    @Test
    @SuppressWarnings("unchecked")
    void rootRenderCanRemember() {
        State<Integer> tick = State.of(0);
        State<Integer>[] captured = new State[1];
        Host h = host(() -> {
            State<Integer> c = Remember.remember(() -> State.of(0));
            captured[0] = c;
            return El.label().text("c=" + c.get() + " t=" + tick.get());
        });
        h.frame();
        captured[0].set(4);
        tick.set(1);
        h.frame();
        assertEquals(4, captured[0].get());
        assertEquals("c=4 t=1", h.rootNode().get(PropId.TEXT));
    }

    @Test
    void rememberOutsideRenderThrows() {
        assertThrows(IllegalStateException.class,
                () -> Remember.remember(() -> State.of(0)));
    }
}
