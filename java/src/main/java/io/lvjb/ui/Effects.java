package io.lvjb.ui;

import java.util.function.Supplier;

/**
 * Lifecycle side effects (review r4 architecture) — the Compose
 * {@code LaunchedEffect} / {@code DisposableEffect} analogs for the
 * declarative layer, built on the same per-boundary {@link Composition}
 * that backs {@link Remember}.
 *
 * <p>An effect is tied to the CURRENT render boundary (Host root render or
 * an {@link El#scope} supplier). It runs when the component ENTERS, and
 * re-runs when its key changes; its cleanup runs when the key changes, when
 * the effect is no longer declared, or when the component UNMOUNTS. Like
 * Compose, effects run AFTER the subtree is reconciled (commit phase), so an
 * effect body may touch runtime nodes (e.g. {@code host.node(key)}).
 *
 * <pre>{@code
 * El.scope(() -> {
 *     Effects.disposableEffect(nodeId, () -> {
 *         Listener l = ev -> ...;            // setup (runs after commit)
 *         dispatcher.on(nodeId, MASK, l);
 *         return () -> dispatcher.off(nodeId, MASK, l);   // cleanup
 *     });
 *     Effects.launchedEffect(userId, () -> loadUser(userId));
 *     return El.label().text(...);
 * });
 * }</pre>
 *
 * <p>Rules (same shape as Compose / Remember):
 * <ul>
 * <li>Only call inside a render function; elsewhere it throws.</li>
 * <li>Positional slot keyed by call order — keep calls in a STABLE order.
 *     The {@code key} argument is the change-detection key: a different key
 *     disposes the previous effect and runs the new one.</li>
 * <li>{@code disposableEffect} returns a cleanup via the supplier;
 *     {@code launchedEffect} is a fire-and-forget block (no cleanup). This
 *     binding is single-threaded — launchedEffect runs the block synchronously
 *     at commit; for long work, hand off to your own executor.</li>
 * </ul>
 */
public final class Effects {
    private Effects() {}

    /** Keyed disposable effect: setup runs at commit on enter / key change;
     *  the returned Runnable is the cleanup (dispose on key change / leave). */
    public static void disposableEffect(Object key, Supplier<Runnable> effect) {
        Composition c = require();
        c.declareEffect(c.effectCursor++, key, effect);
    }

    /** Disposable effect that runs once on enter (constant key). */
    public static void disposableEffect(Supplier<Runnable> effect) {
        disposableEffect(Boolean.TRUE, effect);
    }

    /** Keyed launched effect: run the block at commit on enter / key change.
     *  No cleanup (fire-and-forget); use disposableEffect for cleanup. */
    public static void launchedEffect(Object key, Runnable block) {
        disposableEffect(key, () -> { block.run(); return null; });
    }

    /** Launched effect that runs once on enter. */
    public static void launchedEffect(Runnable block) {
        launchedEffect(Boolean.TRUE, block);
    }

    private static Composition require() {
        Composition c = Remember.currentComposition();
        if (c == null)
            throw new IllegalStateException(
                    "effects must be declared inside a render function "
                    + "(Host root render or El.scope supplier)");
        return c;
    }
}
