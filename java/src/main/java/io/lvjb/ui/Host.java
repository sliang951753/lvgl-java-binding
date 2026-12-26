package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.NodeSync;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import io.lvjb.runtime.WidgetType;
import io.lvjb.ui.draw.DrawScope;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The declarative Host: reconciles an immutable El tree into the runtime
 * StateStore (docs/plan-declarative.md §5 + contracts §5.1 C1–C5).
 *
 * U1a scope: POSITIONAL reconcile (type match at each index; type change
 * replaces the subtree). Keys are validated by El but consumed in U1b.
 *
 * Frame model: mutations mark the Host dirty; {@link #frame()} runs at
 * most ONE render + ONE collectDiff + ONE submit per call — the frame
 * boundary IS the scheduler (single state thread, no fibers).
 *
 * Contracts implemented here:
 * - C1: value-bearing native records sync into Node.props BEFORE user
 *   callbacks (accept → zero echo; clamp → correcting UPDATE).
 * - C2: props that vanish from an El are reset via the DEFAULTS table;
 *   theme-inherited styles are NOT reset (explicit ternaries required).
 * - C3: one stable forwarding proxy per (node, event bit); reconcile
 *   swaps handler references in place, never off/on churn.
 */
public final class Host {

    /** C2: props with a well-defined zero value. Theme-inherited styles
     *  (BG_COLOR, TEXT_COLOR, FONT, FLEX, …) are deliberately absent —
     *  conditional styles must be explicit ternaries until a wire-level
     *  reset op exists. */
    private static final Map<Integer, Object> DEFAULTS = new HashMap<>();
    static {
        DEFAULTS.put(PropId.HIDDEN, 0);
        DEFAULTS.put(PropId.DISABLED, 0);
        DEFAULTS.put(PropId.CHECKED, 0);
        DEFAULTS.put(PropId.BORDER_WIDTH, 0);
        DEFAULTS.put(PropId.RADIUS, 0);
        DEFAULTS.put(PropId.PAD_ALL, 0);
        DEFAULTS.put(PropId.OPA, 255);
        DEFAULTS.put(PropId.EVENT_MASK, 0);
        DEFAULTS.put(PropId.OVERFLOW_VISIBLE, 0);
        DEFAULTS.put(PropId.CLIP_CORNER, 0);
        DEFAULTS.put(PropId.EXT_DRAW_SIZE, 0);
        DEFAULTS.put(PropId.TRANSITION, Transition.none());
        DEFAULTS.put(PropId.SCROLL_MODE, 15);      // LV_DIR_ALL (theme default)
        DEFAULTS.put(PropId.SCROLLBAR_MODE, 3);    // LV_SCROLLBAR_MODE_AUTO
    }

    /** One mounted element: runtime node + current handlers + last El.
     *  A SCOPE SHELL (perf item 2) has node == null: the placeholder El
     *  never mounts; `child` holds the produced subtree's entry. */
    private static final class Entry {
        final Node node;               // null => scope shell
        El el;
        final Map<Integer, Object> handlers = new LinkedHashMap<>();
        final List<Entry> children = new ArrayList<>();
        /** C3: registered proxy per bit, stable for the entry's lifetime. */
        final Map<Integer, EventDispatcher.Listener> proxies = new LinkedHashMap<>();
        /** U1c: canvas runtime (null for ordinary elements). */
        CanvasState canvas;
        /** Review fix (U1 leftover): internally-enabled event bits
         *  (canvas SIZE_CHANGED, exit ANIM_READY/CANCEL). installHandlers
         *  ORs these into the user mask so a reconcile update can never
         *  silence them; cleared when the owner (canvas/exit) goes away. */
        int internalMask;
        /** U1d: exit-animation deferral — set when reconcile removes this
         *  entry while its TRANSITION policy has a non-zero duration. The
         *  node stays alive (hidden from reconcile) until ANIM_READY /
         *  ANIM_CANCEL arrives, then hard-deletes. */
        boolean exiting;
        /** Perf item 2: scope-shell runtime (non-null iff el.scopeFn set).
         *  Marker object; subscriptions live on the shell itself. */
        Object scope;
        Entry child;                   // produced subtree root
        Node scopeParent;              // runtime parent of the subtree
        final List<State<?>> scopeSubs = new ArrayList<>();
        boolean scopeDirty;
        final Dependent scopeInvalidator;
        /** Review r4: component-local slot table (Remember). Lives as long
         *  as this scope shell; discarded on unmount. */
        final Composition composition = new Composition();
        Entry(Node node, El el, Host host) {
            this.node = node;
            this.el = el;
            // identity-scoped invalidator: a scope re-run re-collects its
            // reads, and removeDependent clears pendingScopes — without
            // this marker a re-run whose reads SHRANK would leave a stale
            // pending entry on a no-longer-subscribed cell, re-dirtying
            // this shell forever (same failure family as review round 3).
            this.scopeInvalidator = () -> { scopeDirty = true; host.scopeDirty.add(this); };
            if (el.scopeFn != null) this.scope = this.scopeInvalidator;
        }
    }

    /** U1d: entries removed from the El tree but kept alive so their exit
     *  animation can play. Lifecycle records drive the final DELETE. */
    private final List<Entry> exiting = new ArrayList<>();

    /** U1c canvas runtime: layers + size + draw-phase subscriptions. */
    private final class CanvasState {
        final Entry owner;
        /** static + dynamic layer nodes; single-layer uses dyn only. */
        Node staticNode;                 // null = single-layer (owner.node draws)
        Node dynNode;                    // == owner.node when single-layer
        float w, h;                      // last known size (0 = unknown)
        boolean sizeFromEvent;
        CanvasEl.Draw staticDraw, dynDraw;
        byte[] staticBytes, dynBytes;    // last sent blobs (dedup)
        int staticSizeW, staticSizeH;    // size the static blob was built for
        final List<State<?>> dynSubs = new ArrayList<>();
        final List<State<?>> staticSubs = new ArrayList<>();
        boolean dynDirty = true, staticDirty = true;
        final Dependent dynInvalidator = () -> { dynDirty = true; drawDirty.add(this); };
        final Dependent staticInvalidator = () -> { staticDirty = true; drawDirty.add(this); };
        CanvasState(Entry owner) { this.owner = owner; }
    }

    /** Canvases needing a draw-only pass this frame (C4b fast path). */
    private final java.util.LinkedHashSet<CanvasState> drawDirty = new java.util.LinkedHashSet<>();
    /** Perf item 2: scope shells needing a local re-render this frame. */
    private final java.util.LinkedHashSet<Entry> scopeDirty = new java.util.LinkedHashSet<>();

    /** Review r4: root-render slot table for Remember (component-local state
     *  declared directly in the root render function). Scope shells carry
     *  their own Composition on the Entry. */
    private final Composition rootComposition = new Composition();

    private final StateStore store;
    private final EventDispatcher dispatcher;
    private final Supplier<El> renderFn;

    private Entry root;
    private boolean renderDirty = true;
    /** render-phase State subscriptions (re-collected every render). */
    private final List<State<?>> renderSubs = new ArrayList<>();
    private final Dependent renderInvalidator = () -> renderDirty = true;

    /** Diagnostics: renders executed / batches submitted (test asserts). */
    private int renderCount, submitCount;
    /** Perf item 2 diagnostics: scope-local re-renders executed. */
    private int scopeRenderCount;

    public Host(StateStore store, EventDispatcher dispatcher, Supplier<El> renderFn) {
        this.store = store;
        this.dispatcher = dispatcher;
        this.renderFn = renderFn;
    }

    public StateStore store() { return store; }
    public int renderCount() { return renderCount; }
    public int submitCount() { return submitCount; }
    /** Perf item 2: scope-local re-render counter (root renders excluded). */
    public int scopeRenderCount() { return scopeRenderCount; }

    /** Escape hatch (§5): runtime node of the current root element. */
    public Node rootNode() { return root == null ? null : topNode(root); }

    /** U1b escape hatch: runtime Node for a keyed element (depth-first
     *  search; keys are unique per sibling list, first match wins across
     *  levels). Null when absent. Use sparingly — imperative prop writes
     *  on the returned Node are overwritten by the next reconcile of
     *  that element (the El tree stays the source of truth). */
    public Node node(String key) {
        return root == null ? null : findKey(root, key);
    }

    private static Node findKey(Entry e, String key) {
        if (e.scope != null) return e.child == null ? null : findKey(e.child, key);
        if (key.equals(e.el.key)) return e.node;
        for (Entry c : e.children) {
            Node n = findKey(c, key);
            if (n != null) return n;
        }
        return null;
    }

    /**
     * One frame: dispatch native records (C1 sync + user callbacks),
     * render if dirty, collect ONE diff. Returns the wire batch (caller
     * submits — keeps the Host testable without the native library), or
     * null when nothing changed. The buffer is the store's reused one:
     * submit or snapshot before the next frame() call.
     */
    public java.nio.ByteBuffer frame(EventRecord[] records) {
        if (records != null) dispatchRecords(records);
        // U1d: finished exit animations hard-delete at the frame boundary
        sweepExiting();
        // deliver deferred plain-cell notifications at the frame boundary
        for (State<?> s : renderSubs) s.flushPending();
        // perf item 2: scope dirt delivered at the same boundary
        flushScopeSubs(root);
        // U1c: draw-phase subscriptions flush into their canvas invalidators
        flushCanvasSubs(root);
        if (renderDirty) render();
        // perf item 2: scope-local re-renders — only the dirty subtrees
        // run, the rest of the tree is untouched (no root render).
        if (!scopeDirty.isEmpty()) {
            List<Entry> todo = new ArrayList<>(scopeDirty);
            scopeDirty.clear();
            for (Entry shell : todo) {
                // review r4: only re-run shells still marked dirty — one
                // already rendered by the root reconcile above was cleared
                // (and removed from scopeDirty) by runScope.
                if (shell.scope != null && shell.scopeDirty) updateScope(shell);
            }
        }
        // C4b draw-only fast path: re-run dirty canvas lambdas WITHOUT a
        // tree reconcile (render() already re-ran canvases it touched).
        if (!drawDirty.isEmpty()) {
            List<CanvasState> todo = new ArrayList<>(drawDirty);
            drawDirty.clear();
            for (CanvasState cs : todo) drawCanvas(cs);
        }
        java.nio.ByteBuffer batch = store.collectDiff();
        if (batch != null) submitCount++;
        return batch;
    }

    /** Convenience: frame with no incoming events. */
    public java.nio.ByteBuffer frame() { return frame(null); }

    // --- event dispatch (C1 + C3) ---------------------------------------

    private Entry findEntry(int nodeId) { return root == null ? null : find(root, nodeId); }

    private static Entry find(Entry e, int nodeId) {
        if (e.scope != null) return e.child == null ? null : find(e.child, nodeId);
        if (e.node.id() == nodeId) return e;
        for (Entry c : e.children) {
            Entry r = find(c, nodeId);
            if (r != null) return r;
        }
        return null;
    }

    private void dispatchRecords(EventRecord[] records) {
        for (EventRecord r : records) {
            Entry e = findEntry(r.nodeId);
            // U1c C5: layout size feedback drives canvas (re)draw
            if (r.recordType == EventRecord.TYPE_SIZE) {
                CanvasState cs = findCanvas(r.nodeId);
                if (cs != null) {
                    cs.w = r.payload0; cs.h = r.payload1;
                    cs.sizeFromEvent = true;
                    cs.dynDirty = true; cs.staticDirty = true;
                    drawDirty.add(cs);
                }
            }
            // C1: adopt native truth BEFORE the callback runs.
            if (e != null && r.recordType == EventRecord.TYPE_VALUE) {
                syncNative(e.node, PropId.VALUE, r.payload0);
            } else if (e != null && r.recordType == EventRecord.TYPE_INPUT) {
                if (r.eventCode == io.lvjb.generated.LvEventCode.CHECKED)
                    syncNative(e.node, PropId.CHECKED, 1);
                else if (r.eventCode == io.lvjb.generated.LvEventCode.UNCHECKED)
                    syncNative(e.node, PropId.CHECKED, 0);
            }
            // Route through the dispatcher: the entry's STABLE proxy (C3)
            // reads the current handler; app-registered listeners also fire.
            dispatcher.dispatch(new EventRecord[]{ r });
        }
    }

    /** C1 seam: package-private bridge into Node's silent-sync (Node is
     *  in io.lvjb.runtime; the accessor lives there, see NodeSync). */
    private static void syncNative(Node n, int propId, Object value) {
        NodeSync.sync(n, propId, value);
    }

    // --- render + reconcile ----------------------------------------------

    private void render() {
        for (State<?> s : renderSubs) s.removeDependent(renderInvalidator);
        renderSubs.clear();
        Remember.enter(rootComposition);
        java.util.Map<CompositionLocal<?>, Object> prevCtx =
                CompositionLocal.swap(new java.util.HashMap<>());
        El newRoot;
        try {
            newRoot = State.track(s -> {
                renderSubs.add(s);
                s.addDependent(renderInvalidator);
            }, renderFn);
        } finally {
            CompositionLocal.swap(prevCtx);
            Remember.exit();
        }
        renderCount++;
        renderDirty = false;
        if (root == null) {
            root = mount(newRoot, null);
        } else if (!slotMatches(root, newRoot)) {
            unmount(root);
            rootComposition.clear();    // new root component -> fresh slots
            root = mount(newRoot, null);
        } else {
            update(root, newRoot);
        }
    }

    // --- perf item 2: scoped sub-rendering -------------------------------

    /** Run a scope supplier in its own tracking scope; returns the El. */
    private El runScope(Entry shell) {
        for (State<?> s : shell.scopeSubs) s.removeDependent(shell.scopeInvalidator);
        shell.scopeSubs.clear();
        Remember.enter(shell.composition);
        java.util.Map<CompositionLocal<?>, Object> prevCtx =
                CompositionLocal.swap(CompositionLocal.copyOf(shell.el.context));
        El produced;
        try {
            produced = State.track(s -> {
                shell.scopeSubs.add(s);
                s.addDependent(shell.scopeInvalidator);
            }, shell.el.scopeFn);
        } finally {
            CompositionLocal.swap(prevCtx);
            Remember.exit();
        }
        shell.scopeDirty = false;
        // review r4: a root reconcile may re-run this scope via update()
        // in the SAME frame; drop it from the pending scope pass so it is
        // not rendered a second time below.
        scopeDirty.remove(shell);
        scopeRenderCount++;
        return produced;
    }

    /** Frame-boundary delivery for scope dirt (mirror of flushCanvasSubs).
     *  Shells hang off Entry.child, NOT Entry.children — walk both. */
    private void flushScopeSubs(Entry e) {
        if (e == null) return;
        if (e.scope != null) {
            for (State<?> s : e.scopeSubs) s.flushPendingTo(e.scopeInvalidator);
            flushScopeSubs(e.child);
            return;
        }
        for (Entry c : e.children) flushScopeSubs(c);
    }

    /** Mount the produced subtree under a scope shell. */
    private void mountScopeChild(Entry shell, Node parent) {
        El produced = runScope(shell);
        shell.child = mount(produced, parent);
    }

    /** Re-run a dirty scope and reconcile ONLY its subtree. The shell's
     *  position among siblings is untouched; type change remounts the
     *  child under the same parent (Node ids below change, as usual). */
    private void updateScope(Entry shell) {
        El produced = runScope(shell);
        Entry c = shell.child;
        if (c == null) {
            shell.child = mount(produced, shell.scopeParent);
        } else if (!slotMatches(c, produced)) {
            // review r4: match by SCOPE-ness + type (slotMatches), and take
            // nodes via topNode — the child may itself be a scope shell
            // (c.node == null), so direct c.node access would NPE.
            Node top = topNode(c);
            int idx = (top == null || top.parent() == null) ? -1
                    : top.parent().children().indexOf(top);
            unmount(c);
            shell.child = mount(produced, shell.scopeParent);
            if (idx >= 0) topNode(shell.child).reorder(idx);
        } else {
            update(c, produced);
        }
    }

    private Entry mount(El el, Node parent) {
        if (el.scopeFn != null) {
            // scope shell: no node of its own; run the supplier in its
            // own tracking scope and mount the produced subtree.
            Entry shell = new Entry(null, el, this);
            shell.scopeParent = parent;
            mountScopeChild(shell, parent);
            return shell;
        }
        Node n = store.create(widgetType(el.type), parent);
        Entry e = new Entry(n, el, this);
        applyProps(e, el, true);
        installHandlers(e, el);
        if (el.canvas != null) mountCanvas(e, el.canvas);
        fireCommands(e, el);
        if (el.ref != null) el.ref.accept(n);
        for (El kid : el.children) e.children.add(mount(kid, n));
        return e;
    }

    private void update(Entry e, El el) {
        if (e.scope != null) {
            // scope shell: parent reconcile swaps the placeholder (the
            // supplier may be a NEW lambda capturing new render locals),
            // then the subtree updates locally — never a root-driven
            // rebuild of the scope's contents.
            e.el = el;
            updateScope(e);
            return;
        }
        applyProps(e, el, false);
        installHandlers(e, el);
        El oldEl = e.el;
        e.el = el;
        // U1c: canvas metadata swap (draw lambdas are rebuilt every render;
        // C4b requires re-running them so captured render-phase locals update)
        if (el.canvas != null) updateCanvas(e, el.canvas);
        else if (e.canvas != null) { unmountCanvas(e); }
        fireCommands(e, el);
        if (el.ref != null) el.ref.accept(e.node);
        else if (oldEl.ref != null) oldEl.ref.accept(null);
        boolean keyed = !el.children.isEmpty() && el.children.get(0).key != null;
        boolean wasKeyed = !oldEl.children.isEmpty() && oldEl.children.get(0).key != null;
        if (keyed && wasKeyed) {
            updateKeyed(e, el);
        } else if (keyed != wasKeyed) {
            // keyed<->unkeyed switch: replace the whole child list (React
            // treats this as a remount boundary; documented, rare)
            for (Entry c : new ArrayList<>(e.children)) unmount(c);
            e.children.clear();
            for (El k : el.children) e.children.add(mount(k, e.node));
        } else {
            updatePositional(e, el);
        }
    }

    /** Reconcile slot i: scope shells match by MARKER (their placeholder
     *  type is meaningless), ordinary elements by wire type. A scope
     *  appearing/disappearing at a slot remounts that slot only. */
    private static boolean slotMatches(Entry c, El k) {
        if ((c.scope != null) != (k.scopeFn != null)) return false;
        return c.scope != null || c.el.type == k.type;
    }

    /** U1b keyed reconcile: match by key (type must also match, else the
     *  entry remounts under the same key), reuse Node ids, emit REORDER
     *  for moved survivors. New keys mount at their target index; gone
     *  keys unmount (children-first DELETE via the store). */
    private void updateKeyed(Entry e, El el) {
        Map<String, Entry> byKey = new LinkedHashMap<>();
        for (Entry c : e.children) byKey.put(c.el.key, c);
        List<Entry> next = new ArrayList<>(el.children.size());
        for (El k : el.children) {
            Entry c = byKey.remove(k.key);
            if (c != null && slotMatches(c, k)) {
                update(c, k);
                next.add(c);
            } else {
                if (c != null) unmount(c);      // same key, different type
                next.add(mount(k, e.node));
            }
        }
        for (Entry gone : byKey.values()) unmount(gone);
        // Move survivors into target order. Review fix: dirty EVERY
        // survivor whose target slot differs from the PRE-reconcile
        // snapshot — a node implicitly shifted by another's live move
        // must still emit its own REORDER, else the C list keeps the old
        // relative order ([k1,k2,k3,k4]->[k1,k2,k4,k3]: k3 needs an
        // explicit move too). Mark first (snapshot-based), then apply the
        // live moves; StateStore emits in ascending target index, which
        // replays correctly under lv_obj_move_to_index semantics.
        // Correct schedule: mark ALL nodes whose snapshot slot differs,
        // then emit moves in ASCENDING target index over the FULL target
        // list (marked or not). Prefix invariant: after processing slot
        // i-1, slots 0..i-1 hold their final nodes and nothing else sits
        // below i, so remove+insert at i is exact. Both shortcuts break
        // it: descending order displaces finished high slots, and
        // skipping "already in place" nodes leaves an unmarked squatter
        // below i (e.g. [1,2,3,4]->[4,1,3,2]: k3 looks unchanged, but
        // without an explicit move it sits at slot 2 when k2 targets 3).
        // lv_obj_move_to_index no-ops when the index already matches, so
        // the extra moves are free on the C side.
        List<Node> before = new ArrayList<>(e.node.children());
        List<Node> toMove = new ArrayList<>();
        for (int i = 0; i < next.size(); i++) {
            Entry c = next.get(i);
            if (before.indexOf(topNode(c)) != i) toMove.add(topNode(c));
        }
        if (!toMove.isEmpty()) {
            for (int i = 0; i < next.size(); i++) topNode(next.get(i)).reorder(i);
        }
        e.children.clear();
        e.children.addAll(next);
    }

    /** The runtime node an entry occupies in its parent's child list —
     *  a scope shell itself has no node; its produced subtree root does.
     *  Recurse: a scope may directly produce another scope (review r4),
     *  so unwrap shells until a real node is reached. */
    private static Node topNode(Entry e) {
        return e.scope != null ? (e.child == null ? null : topNode(e.child)) : e.node;
    }

    private void updatePositional(Entry e, El el) {
        // positional reconcile: min-length pairwise, extras mount/unmount
        int common = Math.min(e.children.size(), el.children.size());
        for (int i = 0; i < common; i++) {
            Entry c = e.children.get(i);
            El k = el.children.get(i);
            if (slotMatches(c, k)) {
                update(c, k);
            } else {
                unmount(c);
                Entry fresh = mount(k, e.node);
                e.children.set(i, fresh);
            }
        }
        while (e.children.size() > common) {
            unmount(e.children.remove(e.children.size() - 1));
        }
        for (int i = common; i < el.children.size(); i++) {
            e.children.add(mount(el.children.get(i), e.node));
        }
    }

    private void unmount(Entry e) {
        if (beginExit(e)) return;   // U1d: exit animation keeps the node alive
        hardUnmount(e);
    }

    /** U1d: a removed entry whose TRANSITION policy has a non-zero
     *  duration defers its DELETE so the exit animation can play.
     *  State-driven: Java declares the exit TARGET (plain prop UPDATEs,
     *  C converges per policy) and waits for the ANIM_READY / ANIM_CANCEL
     *  lifecycle record — no play commands, no upcalls.
     *  Review fix (U1 leftover): only defer when the policy actually
     *  animates OPA or HEIGHT — the exit targets. A policy on some other
     *  prop (X, BG_COLOR…) never emits READY for OPA/HEIGHT, so deferring
     *  on it pinned the node forever. Such removals hard-delete at once.
     *  The exiting node is also made non-clickable so it cannot eat input
     *  while invisible-but-alive. */
    private boolean beginExit(Entry e) {
        if (e.scope != null) return false;   // shells have no node to fade
        Object policy = e.el.props.get(PropId.TRANSITION);
        if (!(policy instanceof byte[]) || !exitAnimates((byte[]) policy)) return false;
        e.exiting = true;
        exiting.add(e);
        // exit targets: fade out + shrink height (both animatable); props
        // without a policy snap immediately, the rest converge in C.
        e.node.set(PropId.OPA, 0);
        e.node.set(PropId.HEIGHT, 0);
        e.node.set(PropId.CLICKABLE, 0);   // no input while exiting
        // lifecycle subscriptions (C3-style stable proxies, exit-only)
        int nodeId = e.node.id();
        EventDispatcher.Listener done = ev -> e.exiting = false; // marked; swept in frame()
        e.proxies.put(EventMask.ANIM_READY, done);
        e.proxies.put(EventMask.ANIM_CANCEL, done);
        dispatcher.on(nodeId, EventMask.ANIM_READY, done);
        dispatcher.on(nodeId, EventMask.ANIM_CANCEL, done);
        e.internalMask |= EventMask.ANIM_READY | EventMask.ANIM_CANCEL;
        e.node.enableEvents(EventMask.ANIM_READY | EventMask.ANIM_CANCEL);
        return true;
    }

    /** True when the policy animates OPA or HEIGHT with duration > 0 —
     *  exactly the props beginExit declares as exit targets. */
    private static boolean exitAnimates(byte[] blob) {
        if (blob == null || blob.length < 4 || blob[0] < 1 || blob[0] > 2) return false;
        int count = blob[1] & 0xFF;
        int elen = blob[0] == 1 ? 12 : 20;
        if (blob.length < 4 + elen * count) return false;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(blob)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            int prop = b.getShort(4 + elen * i) & 0xFFFF;
            if ((prop == PropId.OPA || prop == PropId.HEIGHT)
                    && b.getInt(4 + elen * i + 4) > 0) return true;
        }
        return false;
    }

    /** Sweep finished exits at the frame boundary (after record dispatch,
     *  before render — the DELETE rides this frame's diff). */
    private void sweepExiting() {
        for (int i = exiting.size() - 1; i >= 0; i--) {
            Entry e = exiting.get(i);
            if (!e.exiting) {
                exiting.remove(i);
                hardUnmount(e);
            }
        }
    }

    private void hardUnmount(Entry e) {
        if (e.scope != null) {
            for (State<?> s : e.scopeSubs) s.removeDependent(e.scopeInvalidator);
            scopeDirty.remove(e);
            e.composition.clear();   // review r4: component-local state dies with it
            if (e.child != null) hardUnmount(e.child);
            e.child = null;
            e.scope = null;
            return;
        }
        for (Entry c : e.children) hardUnmount(c);
        if (e.canvas != null) unmountCanvas(e);
        if (e.el.ref != null) e.el.ref.accept(null);
        // proxies die with the node: StateStore.delete → forgetNode (H1)
        store.delete(e.node);
    }

    /** Declarative command triggers: applied AFTER props so a command never
     *  races the state it depends on (e.g. SCROLL_TO after a height change).
     *  Node.command marks dirtyProps only — no persistent-state pollution. */
    private static void fireCommands(Entry e, El el) {
        for (int[] c : el.commands) e.node.command(c[0], c[1]);
        for (Object[] c : el.blobCommands) e.node.command((Integer) c[0], (byte[]) c[1]);
    }

    // --- U1c canvas runtime -------------------------------------------------

    private CanvasState findCanvas(int nodeId) {
        return root == null ? null : findCanvasIn(root, nodeId);
    }

    private void flushCanvasSubs(Entry e) {
        if (e == null) return;
        if (e.scope != null) { flushCanvasSubs(e.child); return; }
        CanvasState cs = e.canvas;
        if (cs != null) {
            for (State<?> s : cs.dynSubs) s.flushPendingTo(cs.dynInvalidator);
            for (State<?> s : cs.staticSubs) s.flushPendingTo(cs.staticInvalidator);
        }
        for (Entry c : e.children) flushCanvasSubs(c);
    }

    private CanvasState findCanvasIn(Entry e, int nodeId) {
        if (e.scope != null) return e.child == null ? null : findCanvasIn(e.child, nodeId);
        CanvasState cs = e.canvas;
        if (cs != null && (cs.owner.node.id() == nodeId
                || (cs.staticNode != null && cs.staticNode.id() == nodeId)
                || (cs.dynNode != null && cs.dynNode.id() == nodeId))) return cs;
        for (Entry c : e.children) {
            CanvasState r = findCanvasIn(c, nodeId);
            if (r != null) return r;
        }
        return null;
    }

    private void mountCanvas(Entry e, CanvasEl c) {
        CanvasState cs = new CanvasState(e);
        e.canvas = cs;
        cs.staticDraw = c.staticDraw;
        cs.dynDraw = c.dynamicDraw;
        if (c.staticDraw != null) {
            // dual-layer: owner is a plain container; two stacked VECTORs
            cs.staticNode = store.create(WidgetType.VECTOR, e.node);
            cs.dynNode = store.create(WidgetType.VECTOR, e.node);
        } else {
            cs.dynNode = e.node;             // single layer draws on the owner
        }
        // explicit size = known immediately; else C5 gates on SIZE_CHANGED.
        // PCT / SIZE_CONTENT encodings are NOT pixels — they resolve in C
        // layout; treating them as px would bake the raw 0x2000xxxx word
        // into the draw size (lesson: gate on plain px only).
        Integer w = e.el.props.get(PropId.WIDTH) instanceof Integer
                ? (Integer) e.el.props.get(PropId.WIDTH) : null;
        Integer h = e.el.props.get(PropId.HEIGHT) instanceof Integer
                ? (Integer) e.el.props.get(PropId.HEIGHT) : null;
        boolean plainPx = w != null && h != null && w > 0 && h > 0
                && (w & 0x20000000) == 0 && (h & 0x20000000) == 0;
        if (plainPx) { cs.w = w; cs.h = h; }
        else {
            e.internalMask |= io.lvjb.runtime.EventMask.SIZE_CHANGED;
            e.node.enableEvents(io.lvjb.runtime.EventMask.SIZE_CHANGED);
        }
        if (c.fontName != null) {
            e.node.set(PropId.FONT,
                    io.lvjb.runtime.FontRegistry.font(c.fontName, c.fontSize));
            if (cs.staticNode != null) {
                cs.staticNode.set(PropId.FONT,
                        io.lvjb.runtime.FontRegistry.font(c.fontName, c.fontSize));
                cs.dynNode.set(PropId.FONT,
                        io.lvjb.runtime.FontRegistry.font(c.fontName, c.fontSize));
            }
        }
        drawDirty.add(cs);
    }

    private void updateCanvas(Entry e, CanvasEl c) {
        CanvasState cs = e.canvas;
        if (cs == null) { mountCanvas(e, c); return; }
        boolean layerShapeChanged = (cs.staticDraw == null) != (c.staticDraw == null);
        if (layerShapeChanged) {           // single<->dual: rebuild layer nodes
            unmountCanvas(e);
            mountCanvas(e, c);
            return;
        }
        cs.staticDraw = c.staticDraw;
        cs.dynDraw = c.dynamicDraw;
        // C4b: render rebuilt the lambdas — captured locals may differ.
        cs.dynDirty = true;
        if (cs.staticDraw != null) cs.staticDirty = true;
        drawDirty.add(cs);
        // explicit size changes flow through props; keep cs in sync
        // (plain px only — PCT/CONTENT resolve in C, see mountCanvas)
        Object w = e.el.props.get(PropId.WIDTH), h = e.el.props.get(PropId.HEIGHT);
        if (w instanceof Integer && h instanceof Integer
                && (Integer) w > 0 && (Integer) h > 0
                && ((Integer) w & 0x20000000) == 0 && ((Integer) h & 0x20000000) == 0
                && !cs.sizeFromEvent) {
            if (cs.w != (Integer) w || cs.h != (Integer) h) {
                cs.w = (Integer) w; cs.h = (Integer) h;
                cs.staticDirty = true;
            }
        }
    }

    private void unmountCanvas(Entry e) {
        CanvasState cs = e.canvas;
        if (cs == null) return;
        for (State<?> s : cs.dynSubs) s.removeDependent(cs.dynInvalidator);
        for (State<?> s : cs.staticSubs) s.removeDependent(cs.staticInvalidator);
        drawDirty.remove(cs);
        if (cs.staticNode != null) {
            store.delete(cs.staticNode);
            store.delete(cs.dynNode);
        }
        // release the internal SIZE_CHANGED bit unless a user handler owns it
        e.internalMask &= ~io.lvjb.runtime.EventMask.SIZE_CHANGED;
        if (!e.handlers.containsKey(io.lvjb.runtime.EventMask.SIZE_CHANGED))
            e.node.setEvents(e.node.eventMask() & ~io.lvjb.runtime.EventMask.SIZE_CHANGED);
        e.canvas = null;
    }

    /** Run dirty draw lambdas, collect their State reads, emit blob UPDATEs
     *  only when bytes changed (C hash cache pays off downstream too). */
    private void drawCanvas(CanvasState cs) {
        if (cs.w <= 0 || cs.h <= 0) return;          // C5 size gate
        DrawScope.Size size = new DrawScope.Size(cs.w, cs.h);
        if (cs.staticDraw != null && cs.staticDirty) {
            cs.staticDirty = false;
            byte[] blob = runDraw(cs.staticDraw, size, cs.staticSubs, cs.staticInvalidator);
            syncLayerSize(cs.staticNode, cs, size);
            if (blob != null && !java.util.Arrays.equals(blob, cs.staticBytes)) {
                cs.staticBytes = blob;
                cs.staticNode.set(PropId.DISPLAY_LIST, blob);
            }
        }
        if (cs.dynDraw != null && cs.dynDirty) {
            cs.dynDirty = false;
            byte[] blob = runDraw(cs.dynDraw, size, cs.dynSubs, cs.dynInvalidator);
            syncLayerSize(cs.dynNode, cs, size);
            if (blob != null && !java.util.Arrays.equals(blob, cs.dynBytes)) {
                cs.dynBytes = blob;
                cs.dynNode.set(PropId.DISPLAY_LIST, blob);
            }
        }
    }

    private void syncLayerSize(Node layer, CanvasState cs, DrawScope.Size size) {
        // dual-layer children need explicit geometry; single layer == owner
        if (layer != cs.owner.node) {
            layer.set(PropId.X, 0).set(PropId.Y, 0)
                 .set(PropId.WIDTH, (int) size.w).set(PropId.HEIGHT, (int) size.h);
        }
    }

    private byte[] runDraw(CanvasEl.Draw fn, DrawScope.Size size,
                           List<State<?>> subs, Dependent invalidator) {
        for (State<?> s : subs) s.removeDependent(invalidator);
        subs.clear();
        io.lvjb.runtime.DisplayList.Builder b = io.lvjb.runtime.DisplayList.builder();
        DrawScope scope = new DrawScope(b, size);
        State.track(s -> { subs.add(s); s.addDependent(invalidator); }, () -> {
            fn.accept(scope, size);
            return null;
        });
        // Empty draw (lambda emitted nothing — e.g. an overlay with no
        // selection / a not-yet-loaded proxy) is a BLANK canvas, not an
        // error. C's compile rejects n==0, so skip the wire send: the node
        // keeps whatever it last drew (nothing on first draw). Subscriptions
        // above are still collected, so a later State change re-runs the
        // lambda and paints when there IS content. SwiftUI/Compose shape.
        if (b.commandCount() == 0) return null;
        return b.build().bytes();
    }

    private void applyProps(Entry e, El el, boolean mounting) {
        for (Map.Entry<Integer, Object> p : el.props.entrySet()) {
            e.node.set(p.getKey(), p.getValue());
        }
        if (!mounting) {
            // C2: vanished props reset to their default (when one exists)
            for (Integer old : e.el.props.keySet()) {
                if (!el.props.containsKey(old)) {
                    Object def = DEFAULTS.get(old);
                    if (def != null) e.node.set(old, def);
                    // else: theme-inherited — documented no-reset (C2)
                }
            }
        }
    }

    /** C3: stable proxies. Register once per bit; swap handler refs in
     *  place; touch node.setEvents only when the subscribed SET changes. */
    private void installHandlers(Entry e, El el) {
        int newMask = 0;
        for (Map.Entry<Integer, Object> h : el.handlers.entrySet()) {
            int bit = h.getKey();
            newMask |= bit;
            e.handlers.put(bit, h.getValue());          // in-place swap
            if (!e.proxies.containsKey(bit)) {
                final int fbit = bit;
                EventDispatcher.Listener proxy = ev -> {
                    Object cur = e.handlers.get(fbit);  // always CURRENT lambda
                    if (cur instanceof El.IntHandler) ((El.IntHandler) cur).onValue(ev.payload0);
                    else if (cur instanceof El.PointHandler) ((El.PointHandler) cur).onPoint(ev.payload0, ev.payload1);
                    else if (cur instanceof El.Handler) ((El.Handler) cur).onEvent();
                };
                e.proxies.put(bit, proxy);
                dispatcher.on(e.node.id(), bit, proxy);
            }
        }
        // bits that disappeared: drop handler + proxy
        for (Integer bit : new ArrayList<>(e.handlers.keySet())) {
            if (!el.handlers.containsKey(bit)) {
                e.handlers.remove(bit);
                EventDispatcher.Listener p = e.proxies.remove(bit);
                if (p != null) dispatcher.off(e.node.id(), bit, p);
            }
        }
        // internal bits (canvas SIZE_CHANGED, exit lifecycle) survive
        // reconcile updates — the user mask alone must never silence them
        e.node.setEvents(newMask | e.internalMask);
    }

    private static WidgetType widgetType(int wire) {
        for (WidgetType t : WidgetType.values()) if (t.wire == wire) return t;
        throw new IllegalArgumentException("unknown widget wire type: " + wire);
    }
}