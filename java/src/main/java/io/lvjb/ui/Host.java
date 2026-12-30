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

    /** P1.1: theme-inherited / layout props that support wire LVJB_VT_UNSET
     *  (lv_obj_remove_local_style_prop / layout reset in C). Vanishing from
     *  an El cleanly restores theme/shared-style inheritance instead of
     *  leaving stale local styles behind. */
    private static final java.util.Set<Integer> UNSETTABLE = new java.util.HashSet<>(
            java.util.Arrays.asList(
                    PropId.X, PropId.Y, PropId.WIDTH, PropId.HEIGHT, PropId.ALIGN,
                    PropId.BG_COLOR, PropId.TEXT_COLOR, PropId.BORDER_COLOR,
                    PropId.BG_GRAD, PropId.SHADOW, PropId.TEXT_STYLE,
                    PropId.FONT, PropId.FLEX, PropId.FLEX_ITEM, PropId.STYLES));

    /** One mounted element: runtime node + current handlers + last El.
     *  A SCOPE SHELL (perf item 2) has node == null: the placeholder El
     *  never mounts; `child` holds the produced subtree's entry. */
    static final class Entry {
        final Node node;               // null => scope shell
        El el;
        final Map<Integer, Object> handlers = new LinkedHashMap<>();
        final List<Entry> children = new ArrayList<>();
        /** C3: registered proxy per bit, stable for the entry's lifetime. */
        final Map<Integer, EventDispatcher.Listener> proxies = new LinkedHashMap<>();
        /** U1c: canvas runtime (null for ordinary elements). */
        CanvasRuntime.CanvasState canvas;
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

    /** Review r4 maintainability: the canvas draw runtime and the exit
     *  animation state machine are package-private collaborators; Host
     *  keeps the reconcile tree and delegates these two subsystems. */
    private final CanvasRuntime canvas;
    private final ExitController exit;

    /** Perf item 2: scope shells needing a local re-render this frame. */
    private final java.util.LinkedHashSet<Entry> scopeDirty = new java.util.LinkedHashSet<>();
    /** P1.3: compositions rendered during this frame whose effects commit
     *  together AFTER the entire tree reconcile completes. */
    private final List<Composition> pendingCommits = new ArrayList<>();
    /** O(1) lookup from runtime node id to mounted Entry (replaces per-event DFS). */
    private final Map<Integer, Entry> byNodeId = new HashMap<>();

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
    /** Plan v2 Batch 1.1: scope re-renders SKIPPED by El.memo / dep-key match. */
    private int scopeSkipCount;

    /** Reactive display/window viewport dimensions (updated on LV_EVENT_RESOLUTION_CHANGED). */
    private final State<Integer> viewportWidth = State.of(0);
    private final State<Integer> viewportHeight = State.of(0);
    /** Phase 2: UTF-8 text pull for TEXTAREA VALUE_CHANGED (overridable in tests). */
    private java.util.function.IntFunction<String> textReader = Host::defaultReadText;

    private static String defaultReadText(int nodeId) {
        try {
            String s = io.lvjb.runtime.NativeBridge.getText(nodeId);
            return s == null ? "" : s;
        } catch (UnsatisfiedLinkError e) {
            return "";
        }
    }

    /** Test hook: inject a custom text reader when native library is not loaded. */
    public void setTextReader(java.util.function.IntFunction<String> reader) {
        this.textReader = reader == null ? Host::defaultReadText : reader;
    }

    public Host(StateStore store, EventDispatcher dispatcher, Supplier<El> renderFn) {
        this.store = store;
        this.dispatcher = dispatcher;
        this.renderFn = renderFn;
        this.canvas = new CanvasRuntime(store);
        this.exit = new ExitController(dispatcher, this::hardUnmount);
    }

    /** Live display/window width in pixels (0 until first resize event). */
    public State<Integer> viewportWidth()  { return viewportWidth; }
    /** Live display/window height in pixels (0 until first resize event). */
    public State<Integer> viewportHeight() { return viewportHeight; }

    public StateStore store() { return store; }
    public int renderCount() { return renderCount; }
    public int submitCount() { return submitCount; }
    /** Perf item 2: scope-local re-render counter (root renders excluded). */
    public int scopeRenderCount() { return scopeRenderCount; }
    /** Plan v2 Batch 1.1: scope re-renders skipped by El.memo / dep-key match. */
    public int scopeSkipCount() { return scopeSkipCount; }

    /** Plan v2 Batch 1.1: declarative-tree inspector. Returns a text dump of
     *  the mounted Entry tree — per node: wire type, key, nodeId, scope/memo
     *  marker, and (for scope shells) the composition's live slot + active
     *  effect counts — prefixed by the global render/scope/skip counters.
     *  Read-only; used to quantify virtualization (mounted node count) and
     *  El.memo skip rate. Pure Java, no native calls. */
    public String dumpTree() {
        StringBuilder sb = new StringBuilder();
        sb.append("renders=").append(renderCount)
          .append(" scopeRenders=").append(scopeRenderCount)
          .append(" scopeSkips=").append(scopeSkipCount)
          .append(" submits=").append(submitCount).append('\n');
        if (root == null) {
            sb.append("(empty)\n");
            return sb.toString();
        }
        dumpEntry(root, 0, sb);
        return sb.toString();
    }

    private void dumpEntry(Entry e, int depth, StringBuilder sb) {
        for (int i = 0; i < depth; i++) sb.append("  ");
        boolean isScope = e.scope != null;
        if (isScope) {
            sb.append("[scope");
            if (e.el.hasScopeDep) sb.append("/memo");
            sb.append("] key=").append(e.el.key == null ? "-" : e.el.key)
              .append(" slots=").append(e.composition.slotCount())
              .append(" effects=").append(e.composition.effectCount());
            if (e.scopeDirty) sb.append(" dirty");
            sb.append('\n');
            if (e.child != null) dumpEntry(e.child, depth + 1, sb);
            return;
        }
        sb.append("type=").append(e.el.type)
          .append(" key=").append(e.el.key == null ? "-" : e.el.key)
          .append(" id=").append(e.node == null ? -1 : e.node.id());
        if (e.exiting) sb.append(" exiting");
        sb.append('\n');
        for (Entry c : e.children) dumpEntry(c, depth + 1, sb);
    }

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
        exit.sweep();
        // deliver deferred plain-cell notifications at the frame boundary
        // P1.3: bounded post-effect loop (max 2 passes) so a LaunchedEffect
        // mutating a State during commit takes effect in the SAME frame
        // without a 1-frame flash of stale UI.
        for (int pass = 0; pass < 2; pass++) {
            for (State<?> s : renderSubs) s.flushPending();
            flushScopeSubs(root);
            canvas.flushSubs(root);
            if (renderDirty) render();
            if (!scopeDirty.isEmpty()) {
                List<Entry> todo = new ArrayList<>(scopeDirty);
                scopeDirty.clear();
                for (Entry shell : todo) {
                    if (shell.scope != null && shell.scopeDirty) updateScope(shell);
                }
            }
            if (!pendingCommits.isEmpty()) {
                List<Composition> toCommit = new ArrayList<>(pendingCommits);
                pendingCommits.clear();
                for (Composition c : toCommit) c.commitEffects();
                // If an effect mutated a State, loop once more to render it now
                continue;
            }
            break;
        }
        // C4b draw-only fast path: re-run dirty canvas lambdas WITHOUT a
        // tree reconcile (render() already re-ran canvases it touched).
        canvas.flush();
        java.nio.ByteBuffer batch = store.collectDiff();
        if (batch != null) submitCount++;
        return batch;
    }

    /** Convenience: frame with no incoming events. */
    public java.nio.ByteBuffer frame() { return frame(null); }

    /** P2.3: Clean shutdown — unmounts the entire tree and runs all
     *  DisposableEffect cleanups in LIFO order. */
    public void dispose() {
        for (State<?> s : renderSubs) s.removeDependent(renderInvalidator);
        renderSubs.clear();
        // review r5: drain the exit queue first — orphaned exiting roots (a
        // root that itself exited on a type switch) are not descendants of the
        // current root, so hardUnmount(root)'s cancelSubtree would miss them.
        exit.cancelAll();
        if (root != null) {
            hardUnmount(root);
            root = null;
        }
        rootComposition.clear();
        pendingCommits.clear();
        scopeDirty.clear();
        byNodeId.clear();
    }

    // --- event dispatch (C1 + C3) ---------------------------------------

    private Entry findEntry(int nodeId) { return byNodeId.get(nodeId); }

    private void dispatchRecords(EventRecord[] records) {
        for (EventRecord r : records) {
            Entry e = findEntry(r.nodeId);
            // U1c C5: layout size feedback drives canvas (re)draw; nodeId=0 is display resize
            if (r.recordType == EventRecord.TYPE_SIZE) {
                if (r.nodeId == Node.SCREEN) {
                    viewportWidth.set(r.payload0);
                    viewportHeight.set(r.payload1);
                } else {
                    CanvasRuntime.CanvasState cs = canvas.find(r.nodeId);
                    if (cs != null) canvas.onSize(cs, r.payload0, r.payload1);
                }
            }
            // C1: adopt native truth BEFORE the callback runs.
            if (e != null && r.recordType == EventRecord.TYPE_VALUE) {
                if (e.el.type == WidgetType.TEXTAREA.wire) {
                    String txt = textReader.apply(r.nodeId);
                    syncNative(e.node, PropId.TEXT, txt == null ? "" : txt);
                } else {
                    syncNative(e.node, PropId.VALUE, r.payload0);
                }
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
        Composition prevComp = Remember.enter(rootComposition);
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
            Remember.exit(prevComp);
        }
        renderCount++;
        renderDirty = false;
        if (root == null) {
            root = mount(newRoot, null);
        } else if (!slotMatches(root, newRoot)) {
            unmount(root);
            // review r5: do NOT clear rootComposition here — it belongs to the
            // top-level renderFn (Remember.enter at render start), not the old
            // root subtree (scopes own separate compositions). Clearing it
            // wiped the renderFn's own Remember/Effect state on a root-type
            // switch. Stale slots are pruned by commitEffects()/touchedSlots
            // once rootComposition is enqueued below.
            root = mount(newRoot, null);
        } else {
            update(root, newRoot);
        }
        pendingCommits.add(rootComposition);   // P1.3: unified post-reconcile commit
    }

    // --- perf item 2: scoped sub-rendering -------------------------------

    /** Run a scope supplier in its own tracking scope; returns the El. */
    private El runScope(Entry shell) {
        for (State<?> s : shell.scopeSubs) s.removeDependent(shell.scopeInvalidator);
        shell.scopeSubs.clear();
        Composition prevComp = Remember.enter(shell.composition);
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
            Remember.exit(prevComp);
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
        pendingCommits.add(shell.composition);   // P1.3: unified post-reconcile commit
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
        pendingCommits.add(shell.composition);   // P1.3: unified post-reconcile commit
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
        byNodeId.put(n.id(), e);
        applyProps(e, el, true);
        installHandlers(e, el);
        if (el.canvas != null) canvas.mount(e, el.canvas);
        fireCommands(e, el);
        if (el.ref != null) el.ref.accept(n);
        for (El kid : el.children) e.children.add(mount(kid, n));
        return e;
    }

    private void update(Entry e, El el) {
        if (e.scope != null) {
            // P1.2: skippable scope (El.memo / El.scope(key, depKey, fn)).
            // If depKey and enclosing CompositionLocal context are unchanged
            // and the scope itself is not dirty, skip re-running its subtree.
            El prev = e.el;
            e.el = el;
            if (el.hasScopeDep && prev.hasScopeDep && !e.scopeDirty
                    && java.util.Objects.equals(prev.scopeDep, el.scopeDep)
                    && java.util.Objects.equals(prev.context, el.context)) {
                scopeSkipCount++;   // Plan v2 Batch 1.1: memo hit, subtree skipped
                return;
            }
            updateScope(e);
            return;
        }
        applyProps(e, el, false);
        installHandlers(e, el);
        El oldEl = e.el;
        e.el = el;
        // U1c: canvas metadata swap (draw lambdas are rebuilt every render;
        // C4b requires re-running them so captured render-phase locals update)
        if (el.canvas != null) canvas.update(e, el.canvas);
        else if (e.canvas != null) { canvas.unmount(e); }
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
                // review r5: mount appends the fresh node at the END of the
                // LVGL child list; reorder it into its Java slot so the native
                // order matches the tree (mirrors updateKeyed's reorder).
                Node nt = topNode(fresh);
                if (nt != null) nt.reorder(i);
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
        if (exit.beginExit(e)) return;   // U1d: exit animation keeps the node alive
        hardUnmount(e);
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
        // Cancel any exiting descendants before deleting this parent node
        exit.cancelSubtree(e.node);
        for (Entry c : e.children) hardUnmount(c);
        byNodeId.remove(e.node.id());
        if (e.canvas != null) canvas.unmount(e);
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

    private void applyProps(Entry e, El el, boolean mounting) {
        for (Map.Entry<Integer, Object> p : el.props.entrySet()) {
            e.node.set(p.getKey(), p.getValue());
        }
        if (!mounting) {
            // C2 + P1.1: vanished props reset to their default (DEFAULTS)
            // or emit LVJB_VT_UNSET (UNSETTABLE) to restore theme inheritance.
            for (Integer old : e.el.props.keySet()) {
                if (!el.props.containsKey(old)) {
                    Object def = DEFAULTS.get(old);
                    if (def != null) e.node.set(old, def);
                    else if (UNSETTABLE.contains(old)) e.node.unset(old);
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
            int chartRec = chartRecordType(bit);        // 0 = a normal LVGL event bit
            boolean isMetrics = (bit == El.FONT_METRICS_BIT);
            if (chartRec == 0 && !isMetrics) newMask |= bit;  // synthetic bits are not LVGL events
            e.handlers.put(bit, h.getValue());          // in-place swap
            if (!e.proxies.containsKey(bit)) {
                final int fbit = bit;
                EventDispatcher.Listener proxy = ev -> {
                    Object cur = e.handlers.get(fbit);  // always CURRENT lambda
                    if (cur instanceof El.StringHandler) {
                        Object synced = NodeSync.get(e.node, PropId.TEXT);
                        String txt = synced instanceof String ? (String) synced : textReader.apply(ev.nodeId);
                        ((El.StringHandler) cur).onText(txt == null ? "" : txt);
                    } else if (cur instanceof El.IntHandler) ((El.IntHandler) cur).onValue(ev.payload0);
                    else if (cur instanceof El.PointHandler) ((El.PointHandler) cur).onPoint(ev.payload0, ev.payload1);
                    else if (cur instanceof El.Handler) ((El.Handler) cur).onEvent();
                };
                e.proxies.put(bit, proxy);
                if (isMetrics) dispatcher.onFontMetrics(e.node.id(), proxy);
                else if (chartRec != 0) dispatcher.onChart(e.node.id(), chartRec, proxy);
                else dispatcher.on(e.node.id(), bit, proxy);
            }
        }
        // bits that disappeared: drop handler + proxy
        for (Integer bit : new ArrayList<>(e.handlers.keySet())) {
            if (!el.handlers.containsKey(bit)) {
                e.handlers.remove(bit);
                EventDispatcher.Listener p = e.proxies.remove(bit);
                if (p != null) {
                    int chartRec = chartRecordType(bit);
                    if (bit == El.FONT_METRICS_BIT) dispatcher.offFontMetrics(e.node.id(), p);
                    else if (chartRec != 0) dispatcher.offChart(e.node.id(), chartRec, p);
                    else dispatcher.off(e.node.id(), bit, p);
                }
            }
        }
        // internal bits (canvas SIZE_CHANGED, exit lifecycle) survive
        // reconcile updates — the user mask alone must never silence them
        e.node.setEvents(newMask | e.internalMask);
    }

    /** Map a synthetic chart handler bit to its EventRecord type (0 = not chart). */
    private static int chartRecordType(int bit) {
        if (bit == El.CHART_PRESSED_BIT) return io.lvjb.runtime.EventRecord.TYPE_CHART_PRESSED;
        if (bit == El.CHART_GESTURE_BIT) return io.lvjb.runtime.EventRecord.TYPE_GESTURE;
        return 0;
    }

    private static WidgetType widgetType(int wire) {
        for (WidgetType t : WidgetType.values()) if (t.wire == wire) return t;
        throw new IllegalArgumentException("unknown widget wire type: " + wire);
    }
}