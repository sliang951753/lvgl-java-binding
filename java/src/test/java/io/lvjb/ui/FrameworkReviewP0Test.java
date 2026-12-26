package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** P0 regression tests: derived leak prevention, derived equality short-circuit,
 *  Remember re-entrancy, and ExitController parent-unmount / proxy cleanup. */
class FrameworkReviewP0Test {

    @Test void derivedUnsubscribesWhenOwningScopeUnmounts() {
        State<Integer> rootCount = State.of(1);
        State<Boolean> mounted = State.of(true);

        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        Host host = new Host(store, disp, () ->
                mounted.get()
                        ? El.scope(() -> {
                            State<Integer> doubled = Remember.remember(
                                    () -> State.derived(() -> rootCount.get() * 2));
                            return El.label().text("v=" + doubled.get());
                        })
                        : El.box());

        host.frame();
        assertEquals(1, rootCount.dependentCount(), "derived subscribed while mounted");

        mounted.set(false);
        host.frame();
        assertEquals(0, rootCount.dependentCount(), "orphaned derived detached on unmount");
    }

    @Test void derivedEqualResultDoesNotRerenderScope() {
        State<Integer> count = State.of(11);
        State<Boolean> isBig = State.derived(() -> count.get() > 10);

        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        Host host = new Host(store, disp, () ->
                El.label().text(isBig.get() ? "BIG" : "SMALL"));

        host.frame();
        int renders = host.renderCount();
        assertEquals(1, renders);

        // 11 -> 12 -> 13: boolean result stays true -> zero extra renders
        count.set(12);
        assertNull(host.frame());
        assertEquals(renders, host.renderCount());

        count.set(13);
        assertNull(host.frame());
        assertEquals(renders, host.renderCount());

        // 13 -> 5: boolean result flips to false -> re-renders once
        count.set(5);
        assertNotNull(host.frame());
        assertEquals(renders + 1, host.renderCount());
    }

    @Test void parentUnmountCancelsExitingChildCleanly() {
        State<Boolean> showParent = State.of(true);
        State<Boolean> showChild = State.of(true);
        AtomicInteger userAnimReady = new AtomicInteger();

        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        byte[] fade = Transition.of(PropId.OPA, 200, Transition.Curve.EASE_OUT);

        Host host = new Host(store, disp, () ->
                El.box().children(
                        showParent.get()
                                ? El.box().key("parent").children(
                                        showChild.get()
                                                ? El.label().key("child").text("hi")
                                                        .transition(fade)
                                                        .on(EventMask.ANIM_READY, userAnimReady::incrementAndGet)
                                                : El.box().key("placeholder"))
                                : El.label().key("empty").text("gone")));

        host.frame();
        assertEquals(3, store.nodeCount()); // root + parent + child

        // Start exit animation on child
        showChild.set(false);
        host.frame();
        // root + parent + placeholder + exiting child = 4 nodes
        assertEquals(4, store.nodeCount());

        // Unmount parent while child is still exiting: child must be hard-unmounted too
        showParent.set(false);
        host.frame();
        assertEquals(2, store.nodeCount()); // root + empty (exiting child gone)
        assertEquals(0, userAnimReady.get());
    }
}
