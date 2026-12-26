package io.lvjb.ui;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Per-component slot table backing {@link Remember} and {@link Effects}
 * (review r4 architecture: component-local state + lifecycle side effects,
 * the Compose {@code remember} / {@code DisposableEffect} analogs). One
 * Composition lives on the Host root and on each scope shell Entry; it
 * survives re-renders of that boundary and is discarded when the boundary
 * unmounts, so a component's state AND effects follow its lifecycle
 * automatically — no lifting to the app root.
 *
 * <p>Effects use a two-phase model like Compose: declarations are collected
 * during render ({@link #declareEffect}), then {@link #commitEffects()} runs
 * AFTER the subtree is reconciled (nodes exist), so an effect body can touch
 * runtime nodes. Key changes dispose the old effect before running the new
 * one; an effect no longer declared is disposed; unmount disposes all.
 *
 * <p>Single-threaded by design, like {@link State} and the runtime core.
 */
final class Composition {
    private final Map<Object, Object> slots = new LinkedHashMap<>();
    int cursor;

    /** Committed effects: slot key -> (change key, cleanup). Insertion-ordered
     *  for deterministic dispose order. */
    private final Map<Object, Effect> effects = new LinkedHashMap<>();
    /** This render's effect declarations, drained by commitEffects(). */
    private final Map<Object, Pending> pending = new LinkedHashMap<>();
    int effectCursor;

    private static final class Effect {
        final Object key;
        final Runnable cleanup;
        Effect(Object key, Runnable cleanup) { this.key = key; this.cleanup = cleanup; }
    }

    private static final class Pending {
        final Object key;
        final Supplier<Runnable> body;
        Pending(Object key, Supplier<Runnable> body) { this.key = key; this.body = body; }
    }

    /** Return the stored value for key, creating it via init on first use. */
    Object slot(Object key, Supplier<?> init) {
        if (slots.containsKey(key)) return slots.get(key);
        Object v = init.get();
        slots.put(key, v);
        return v;
    }

    /** Record an effect declaration (runs later, at commit). */
    void declareEffect(Object slotKey, Object key, Supplier<Runnable> body) {
        pending.put(slotKey, new Pending(key, body));
    }

    /** Run after the boundary's subtree is reconciled: dispose effects that
     *  vanished or whose key changed, run new/changed bodies, store cleanups. */
    void commitEffects() {
        // dispose committed effects no longer declared this render
        for (Iterator<Map.Entry<Object, Effect>> it = effects.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Object, Effect> en = it.next();
            if (!pending.containsKey(en.getKey())) {
                if (en.getValue().cleanup != null) en.getValue().cleanup.run();
                it.remove();
            }
        }
        // run new or key-changed effects (dispose the previous one first)
        for (Map.Entry<Object, Pending> en : pending.entrySet()) {
            Object slotKey = en.getKey();
            Pending p = en.getValue();
            Effect old = effects.get(slotKey);
            if (old != null && Objects.equals(old.key, p.key)) continue;   // unchanged
            if (old != null && old.cleanup != null) old.cleanup.run();
            Runnable cleanup = p.body.get();
            effects.put(slotKey, new Effect(p.key, cleanup));
        }
        pending.clear();
    }

    void clear() {
        // unmount: dispose every committed effect (declaration order)
        for (Effect e : effects.values())
            if (e.cleanup != null) e.cleanup.run();
        effects.clear();
        pending.clear();
        slots.clear();
        cursor = 0;
        effectCursor = 0;
    }
}
