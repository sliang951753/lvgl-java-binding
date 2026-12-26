package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.StateStore;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review r4 architecture: lifecycle side effects (LaunchedEffect /
 * DisposableEffect). Effects run after commit, re-run on key change,
 * dispose on leave / key change / unmount, and may touch runtime nodes.
 */
class EffectsTest {

    private Host host(java.util.function.Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    @Test
    void disposableRunsSetupThenCleanupOnLeave() {
        int[] setup = {0}, cleanup = {0};
        State<Boolean> show = State.of(true);
        Host h = host(() -> {
            if (show.get())
                Effects.disposableEffect("k", () -> { setup[0]++; return () -> cleanup[0]++; });
            return El.box();
        });
        h.frame();
        assertEquals(1, setup[0]);
        assertEquals(0, cleanup[0]);
        h.frame();                                  // same key: no re-run
        assertEquals(1, setup[0]);
        show.set(false);                            // effect no longer declared
        h.frame();
        assertEquals(1, cleanup[0], "vanished effect must be disposed");
    }

    @Test
    void launchedRunsOnceAcrossRerenders() {
        int[] runs = {0};
        State<Integer> tick = State.of(0);
        Host h = host(() -> {
            tick.get();                             // subscribe so set() re-renders
            Effects.launchedEffect(() -> runs[0]++);
            return El.label().text("x");
        });
        h.frame();
        assertEquals(1, runs[0]);
        tick.set(1);
        h.frame();
        assertEquals(1, runs[0], "constant-key effect must not re-run on re-render");
    }

    @Test
    void keyChangeDisposesOldAndRunsNew() {
        int[] setup = {0}, cleanup = {0};
        State<Integer> key = State.of(1);
        Host h = host(() -> {
            Effects.disposableEffect(key.get(), () -> { setup[0]++; return () -> cleanup[0]++; });
            return El.box();
        });
        h.frame();
        assertEquals(1, setup[0]);
        assertEquals(0, cleanup[0]);
        key.set(2);
        h.frame();
        assertEquals(2, setup[0], "key change runs the new effect");
        assertEquals(1, cleanup[0], "key change disposes the old effect");
    }

    @Test
    void scopeUnmountDisposesEffect() {
        int[] cleanup = {0};
        State<Boolean> show = State.of(true);
        Host h = host(() -> El.box().children(
                show.get()
                        ? El.scope(() -> {
                            Effects.disposableEffect(() -> () -> cleanup[0]++);
                            return El.label().text("s");
                        })
                        : El.box()));
        h.frame();
        assertEquals(0, cleanup[0]);
        show.set(false);                            // scope unmounts
        h.frame();
        assertEquals(1, cleanup[0], "unmounting the scope must dispose its effect");
    }

    @Test
    void effectRunsAfterCommitSoNodesExist() {
        boolean[] nodePresent = {false};
        Host[] holder = new Host[1];
        holder[0] = host(() -> {
            Effects.launchedEffect(() -> nodePresent[0] = holder[0].rootNode() != null);
            return El.box();
        });
        holder[0].frame();
        assertTrue(nodePresent[0], "effect must run after the subtree is mounted");
    }

    @Test
    void scopeKeyChangeDisposesWithinScope() {
        int[] setup = {0}, cleanup = {0};
        State<Integer> key = State.of(1);
        Host h = host(() -> El.box().children(
                El.scope(() -> {
                    Effects.disposableEffect(key.get(),
                            () -> { setup[0]++; return () -> cleanup[0]++; });
                    return El.label().text("v");
                })));
        h.frame();
        assertEquals(1, setup[0]);
        key.set(2);                                 // dirties the scope only
        h.frame();
        assertEquals(2, setup[0]);
        assertEquals(1, cleanup[0]);
    }

    @Test
    void outsideRenderThrows() {
        assertThrows(IllegalStateException.class,
                () -> Effects.launchedEffect(() -> {}));
        assertThrows(IllegalStateException.class,
                () -> Effects.disposableEffect(() -> null));
    }
}
