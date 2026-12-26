package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review r4 architecture: implicit tree context (CompositionLocal /
 * @Environment analog). provide runs inline (no isolation), descendants
 * inherit through scopes, nested providers shadow, defaults apply outside.
 */
class CompositionLocalTest {

    private static final CompositionLocal<String> THEME =
            new CompositionLocal<>(() -> "light");

    private Host host(java.util.function.Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    @Test
    void provideIsReadableInline() {
        Host h = host(() -> THEME.provide("dark", () ->
                El.label().text(THEME.current())));
        h.frame();
        assertEquals("dark", h.rootNode().get(PropId.TEXT));
    }

    @Test
    void defaultAppliesOutsideProvider() {
        assertEquals("light", THEME.current());
        Host h = host(() -> El.label().text(THEME.current()));
        h.frame();
        assertEquals("light", h.rootNode().get(PropId.TEXT));
    }

    @Test
    void nestedProvidersShadowAndRestore() {
        Host h = host(() -> THEME.provide("dark", () ->
                El.box().children(
                        El.label().text(THEME.current()),                 // dark
                        THEME.provide("sepia", () ->
                                El.label().text(THEME.current())),        // sepia
                        El.label().text(THEME.current()))));              // dark again
        h.frame();
        assertEquals("dark", h.rootNode().children().get(0).get(PropId.TEXT));
        assertEquals("sepia", h.rootNode().children().get(1).get(PropId.TEXT));
        assertEquals("dark", h.rootNode().children().get(2).get(PropId.TEXT));
        assertEquals("light", THEME.current(), "outer context restored after render");
    }

    @Test
    void descendantScopeInheritsProvidedContext() {
        Host h = host(() -> THEME.provide("dark", () ->
                El.box().children(
                        El.scope(() -> El.label().text(THEME.current())))));
        h.frame();
        // the scope runs during reconcile (after the provider returned);
        // it must still see the value captured when it was built.
        assertEquals("dark", h.rootNode().children().get(0).get(PropId.TEXT));
    }

    @Test
    void scopeOutsideProviderSeesDefault() {
        Host h = host(() -> El.box().children(
                El.scope(() -> El.label().text(THEME.current()))));
        h.frame();
        assertEquals("light", h.rootNode().children().get(0).get(PropId.TEXT));
    }

    @Test
    void providerDoesNotIsolateStateReads() {
        State<Integer> inner = State.of(0);
        int[] rootRuns = {0};
        Host h = host(() -> {
            rootRuns[0]++;
            return THEME.provide("dark", () ->
                    El.label().text(THEME.current() + ":" + inner.get()));
        });
        h.frame();
        assertEquals(1, rootRuns[0]);
        inner.set(1);                       // read inside provider -> ROOT dirt
        assertNotNull(h.frame());
        assertEquals(2, rootRuns[0], "provider must not isolate reads from the root scope");
        assertEquals("dark:1", h.rootNode().get(PropId.TEXT));
    }

    @Test
    void providedContextUpdatesOnRerender() {
        State<String> mode = State.of("dark");
        Host h = host(() -> THEME.provide(mode.get(), () ->
                El.scope(() -> El.label().text(THEME.current()))));
        h.frame();
        assertEquals("dark", h.rootNode().get(PropId.TEXT));
        mode.set("sepia");
        h.frame();
        assertEquals("sepia", h.rootNode().get(PropId.TEXT));
    }
}
