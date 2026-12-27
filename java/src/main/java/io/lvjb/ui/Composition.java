package io.lvjb.ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    /** Keys touched during the current render pass; untouched slots are
     *  pruned at commit so conditional remember() calls never leak. */
    private final Set<Object> touchedSlots = new HashSet<>();
    int cursor;

    /** Committed effects: slot key -> (change key, cleanup). Insertion-ordered
     *  so clear() can dispose in reverse (LIFO) order. */
    private final Map<Object, Effect> effects = new LinkedHashMap<>();
    /** This render's effect declarations, drained by commitEffects(). */
    private final Map<Object, Pending> pending = new LinkedHashMap<>();
    int effectCursor;

    private static final class MemoSlot {
        Object depKey;
        Object value;
        MemoSlot(Object depKey, Object value) { this.depKey = depKey; this.value = value; }
    }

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

    /** Reset per-render tracking cursors before entering this boundary. */
    void beginRender() {
        cursor = 0;
        effectCursor = 0;
        touchedSlots.clear();
        pending.clear();
    }

    /** Return the stored value for key, creating it via init on first use. */
    Object slot(Object key, Supplier<?> init) {
        touchedSlots.add(key);
        if (slots.containsKey(key)) return slots.get(key);
        Object v = init.get();
        slots.put(key, v);
        return v;
    }

    /** Key-invalidated memoization (Compose remember(key) { ... }):
     *  recomputes init whenever depKey changes by Objects.equals. */
    Object memoSlot(Object slotKey, Object depKey, Supplier<?> init) {
        touchedSlots.add(slotKey);
        Object existing = slots.get(slotKey);
        if (existing instanceof MemoSlot) {
            MemoSlot ms = (MemoSlot) existing;
            if (Objects.equals(ms.depKey, depKey)) return ms.value;
            ms.depKey = depKey;
            ms.value = init.get();
            return ms.value;
        }
        Object v = init.get();
        slots.put(slotKey, new MemoSlot(depKey, v));
        return v;
    }

    /** Record an effect declaration (runs later, at commit). */
    void declareEffect(Object slotKey, Object key, Supplier<Runnable> body) {
        pending.put(slotKey, new Pending(key, body));
    }

    /** Run after the frame's subtree is reconciled: prune untouched slots,
     *  dispose vanished/changed effects, run new/changed bodies, store cleanups. */
    void commitEffects() {
        // prune slots no longer referenced by conditional branches
        if (touchedSlots.size() < slots.size()) {
            slots.keySet().retainAll(touchedSlots);
        }
        // dispose committed effects no longer declared this render (LIFO)
        List<Object> vanished = new ArrayList<>();
        for (Object k : effects.keySet()) {
            if (!pending.containsKey(k)) vanished.add(k);
        }
        for (int i = vanished.size() - 1; i >= 0; i--) {
            Effect removed = effects.remove(vanished.get(i));
            if (removed != null && removed.cleanup != null) removed.cleanup.run();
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
        // unmount: dispose every committed effect in reverse (LIFO) order
        List<Effect> list = new ArrayList<>(effects.values());
        for (int i = list.size() - 1; i >= 0; i--) {
            Effect e = list.get(i);
            if (e.cleanup != null) e.cleanup.run();
        }
        effects.clear();
        pending.clear();
        slots.clear();
        touchedSlots.clear();
        cursor = 0;
        effectCursor = 0;
    }

    /** Diagnostic (Plan v2 dumpTree): live slot count and committed effect
     *  count for this composition boundary. */
    int slotCount() { return slots.size(); }
    int effectCount() { return effects.size(); }
}
