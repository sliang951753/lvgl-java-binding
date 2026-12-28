package io.lvjb.ui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Observable state cell — the declarative layer's single mutation point
 * (docs/plan-declarative.md §5, contract C4).
 *
 * Semantics (Preact-Signals shape, pinned by the U1a review):
 * - get() inside a tracking scope (Host render / draw) subscribes that
 *   scope to this cell. Outside any scope it is a plain read.
 * - set() with an equal value is a no-op. Otherwise: derived dependents
 *   are push-dirtied SYNCHRONOUSLY (they must know to re-pull); scope
 *   dependents (render/draw) are notified at the frame boundary — so a
 *   controlled input's accept path (native sync + equal set) never even
 *   triggers a render.
 * - derived(fn): lazy pull-on-read recomputation. The dependency set is
 *   re-collected on every evaluation, so conditional deps stay correct.
 *   Diamond-safe: dirt pushes, values pull — no intermediate glitches.
 *
 * Single-threaded by design (state thread only), like the runtime core.
 */
public final class State<T> implements Dependent, ReadState<T> {

    /** A scope that reads states (Host render pass, draw pass, derived). */
    interface Reader {
        void onRead(State<?> s);
    }

    /** Active tracking scope; null = untracked plain reads. */
    private static Reader currentReader;

    /** Run fn with reads tracked into `reader`; returns fn's result. */
    static <R> R track(Reader reader, Supplier<R> fn) {
        Reader prev = currentReader;
        currentReader = reader;
        try {
            return fn.get();
        } finally {
            currentReader = prev;
        }
    }

    private T value;
    private final Set<Dependent> dependents = new LinkedHashSet<>();
    /** Review round 3: scope dirt awaiting the frame boundary, PER SCOPE.
     *  The old single boolean was cleared by flushPendingTo only when no
     *  OTHER scope dependent remained — two canvases sharing a draw-phase
     *  cell each saw "someone else still pending", the flag never cleared,
     *  and every subsequent frame redrew both canvases forever. A set
     *  makes each flush remove exactly its own target. */
    private final Set<Dependent> pendingScopes = new LinkedHashSet<>();

    // derived machinery (null for plain cells)
    private final Supplier<T> compute;
    private boolean dirty;                 // derived: needs recompute
    private final Set<State<?>> sources = new LinkedHashSet<>();
    private boolean computing;             // cycle guard

    private State(T initial, Supplier<T> compute) {
        this.value = initial;
        this.compute = compute;
        this.dirty = compute != null;
    }

    public static <T> State<T> of(T initial) {
        return new State<>(initial, null);
    }

    /** Lazy derived cell: recomputes on read after any source changes. */
    public static <T> State<T> derived(Supplier<T> fn) {
        Objects.requireNonNull(fn, "fn");
        return new State<>(null, fn);
    }

    public T get() {
        if (compute != null && dirty) recompute();
        if (currentReader != null) currentReader.onRead(this);
        return value;
    }

    /** Untracked peek (diagnostics/tests). */
    public T peek() {
        if (compute != null && dirty) recompute();
        return value;
    }

    public void set(T newValue) {
        if (compute != null)
            throw new IllegalStateException("derived state is read-only");
        if (Objects.equals(value, newValue)) return;
        value = newValue;
        notifyDependents();
    }

    /** Derived dirt pushes synchronously; scope dirt waits for the frame
     *  boundary (flushPending) — keeps the C1 accept path render-free. */
    private void notifyDependents() {
        for (Dependent d : new ArrayList<>(dependents)) {
            if (d instanceof State<?>) d.invalidate();
            else pendingScopes.add(d);
        }
    }

    /** Host frame boundary: deliver deferred scope notifications.
     *  For derived cells, recompute first and suppress scope invalidation
     *  when the derived output is equal to the previously observed value. */
    void flushPending() {
        if (pendingScopes.isEmpty()) return;
        if (compute != null && dirty && !recompute()) {
            pendingScopes.clear();
            return;
        }
        List<Dependent> todo = new ArrayList<>(pendingScopes);
        pendingScopes.clear();
        for (Dependent d : todo) d.invalidate();
    }

    /** U1c: flush deferred dirt into ONE specific scope dependent (the
     *  canvas draw invalidator or a scoped sub-render). Removes exactly
     *  this target's pending mark — other scopes keep theirs until their
     *  own flush. Derived cells short-circuit when output is unchanged. */
    void flushPendingTo(Dependent target) {
        if (!pendingScopes.contains(target)) return;
        if (compute != null && dirty && !recompute()) {
            pendingScopes.clear();
            return;
        }
        if (pendingScopes.remove(target)) target.invalidate();
    }

    /** Recompute a derived cell; returns true iff the value changed. */
    private boolean recompute() {
        if (computing) throw new IllegalStateException("derived cycle");
        computing = true;
        try {
            // re-collect sources: conditional deps must not pin stale cells
            for (State<?> s : sources) s.dependents.remove(this);
            sources.clear();
            T nv = track(this::onRead, compute);
            dirty = false;
            if (!Objects.equals(value, nv)) {
                value = nv;
                notifyDependents();
                return true;
            }
            // output unchanged: drop any pending scope notifications armed
            // by upstream invalidate() so scopes don't re-render spuriously
            pendingScopes.clear();
            return false;
        } finally {
            computing = false;
        }
    }

    private void onRead(State<?> s) {
        if (s != this && sources.add(s)) {
            s.dependents.add(this);
        }
    }

    // --- subscription (Host render/draw scopes register here) ---
    void addDependent(Dependent d) {
        dependents.add(d);
    }

    void removeDependent(Dependent d) {
        dependents.remove(d);
        pendingScopes.remove(d);   // an unsubscribed scope must not stay dirty
        // P0 leak fix: when a derived cell has no remaining dependents
        // (e.g. its owning component unmounted), detach from all upstream
        // sources so long-lived root cells do not pin orphaned derived cells.
        if (compute != null && dependents.isEmpty() && !sources.isEmpty()) {
            for (State<?> s : new ArrayList<>(sources)) {
                s.removeDependent(this);
            }
            sources.clear();
            dirty = true;
        }
    }

    /** Package-private diagnostic: active dependent count (for leak tests). */
    int dependentCount() { return dependents.size(); }

    @Override public void invalidate() {   // derived cells: push dirt onward
        if (compute != null && !dirty) {
            dirty = true;
            for (Dependent d : new ArrayList<>(dependents)) {
                if (d instanceof State<?>) d.invalidate();
                else pendingScopes.add(d);
            }
        }
    }

    @Override public String toString() {
        return "State(" + (compute != null ? "derived" : String.valueOf(value)) + ")";
    }
}