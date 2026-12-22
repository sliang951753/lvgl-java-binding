package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Java-owned widget tree + diff collection. Only the state thread calls
 * this class. collectDiff() emits CREATE/UPDATE/REPARENT/DELETE ops in a
 * dependency-safe order (parents before children, deletes children-first).
 */
public final class StateStore {
    private final Map<Integer, Node> nodes = new LinkedHashMap<>();
    private final Deque<Node> pendingDeletes = new ArrayDeque<>();
    /** Perf review item 3: incremental dirty registry. Insertion order ==
     *  first-dirty order; ids are monotonic and create() registers at once,
     *  so for created nodes that equals id order (parent-first contract
     *  preserved). collectDiff drains THIS set — O(dirty), not O(nodes). */
    private final java.util.LinkedHashSet<Node> dirtyNodes = new java.util.LinkedHashSet<>();
    private int nextId = 1;
    private int seq;
    /** H1: optional listener cleanup hook (set by RuntimePump). */
    private EventDispatcher dispatcher;
    /** Reused grow-only encoder buffer (state thread only). */
    private final BatchWriter writer = new BatchWriter(64 * 1024);
    /** S2: pending theme re-init, emitted FIRST in the next batch.
     *  null = no change. Compared by value so declaring the same theme
     *  every frame does NOT re-init the theme every frame. */
    private int[] pendingTheme;
    private int[] sentTheme;
    /** S1: shared styles declared into slots, emitted BEFORE any node op so
     *  a PROP_STYLES binding in the same batch can reference them.
     *  Compared by value: re-declaring equal contents costs nothing. */
    private final Map<Integer, Style> sentStyles = new LinkedHashMap<>();
    private final Map<Integer, Style> pendingStyles = new LinkedHashMap<>();
    private final java.util.Set<Integer> pendingStyleDels = new java.util.LinkedHashSet<>();

    /** Wire the dispatcher so delete() also drops the node's listeners. */
    public void setDispatcher(EventDispatcher d) { this.dispatcher = d; }

    public Node create(WidgetType type, Node parent) {
        if (parent != null && parent.deleted) {
            throw new IllegalArgumentException("parent is deleted");
        }
        Node n = new Node(nextId++, type);
        n.created = true;
        n.owner = this;
        n.parent = parent;
        if (parent != null) parent.children.add(n);
        nodes.put(n.id, n);
        registerDirty(n);
        return n;
    }

    /** Node-side hook: register into the incremental dirty set. */
    void registerDirty(Node n) {
        n.inDirtySet = true;
        dirtyNodes.add(n);
    }

    private void clearDirty(Node n) {
        n.inDirtySet = false;
        dirtyNodes.remove(n);
    }

    public Node get(int id) { return nodes.get(id); }
    public int nodeCount() { return nodes.size(); }

    /** Delete node and its subtree (children-first on the wire). */
    public void delete(Node n) {
        if (n.deleted) return;
        markSubtreeDeleted(n);
        if (n.parent != null) n.parent.children.remove(n);
    }

    private void markSubtreeDeleted(Node n) {
        for (Node c : new ArrayList<>(n.children)) markSubtreeDeleted(c);
        n.deleted = true;
        if (dispatcher != null) dispatcher.forgetNode(n.id);
        if (n.created) {
            /* H1: never sent on the wire — elide entirely instead of
             * emitting a DELETE for an id C has never seen. */
            nodes.remove(n.id);
            clearDirty(n);
            return;
        }
        pendingDeletes.add(n); // post-order => children enqueued before parent
    }

    /**
     * S2: declare the app theme (LVGL default theme re-init).
     *
     * Idempotent by VALUE: re-declaring the same palette/font is a no-op,
     * so a declarative frame may call this unconditionally. A real change
     * costs ONE 12-byte op — lv_theme_default_init internally calls
     * lv_obj_report_style_change(NULL), refreshing every existing node
     * without a single per-node UPDATE.
     *
     * @param fontSize built-in montserrat size (12/14/16/18/20/24/28)
     */
    public void setTheme(int primaryArgb, int secondaryArgb, boolean dark, int fontSize) {
        int[] t = { primaryArgb, secondaryArgb, dark ? 1 : 0, fontSize };
        if (sentTheme != null && java.util.Arrays.equals(sentTheme, t)) {
            // Review P1: same-frame revert (A sent, B pending, A re-declared)
            // must WITHDRAW the pending change, not leave B queued.
            pendingTheme = null;
            return;
        }
        if (pendingTheme != null && java.util.Arrays.equals(pendingTheme, t)) return;
        pendingTheme = t;
    }

    /**
     * S1: declare the contents of a shared style slot. Idempotent BY VALUE.
     * A real change costs ONE OP_STYLE_DEF and refreshes every attached node
     * on the C side via lv_obj_report_style_change — no per-node ops.
     */
    public void setStyle(StyleSlot slot, Style style) {
        java.util.Objects.requireNonNull(style, "style");
        Style sent = sentStyles.get(slot.id());
        if (sent != null && sent.equals(style)) {
            // Review P1: same-frame revert — withdraw any pending re-skin
            // AND any pending delete of this slot (A sent, B/delete queued,
            // A re-declared must emit NOTHING for this slot).
            pendingStyles.remove(slot.id());
            pendingStyleDels.remove(slot.id());
            return;
        }
        Style pend = pendingStyles.get(slot.id());
        if (pend != null && pend.equals(style)) return;
        pendingStyles.put(slot.id(), style);
        pendingStyleDels.remove(slot.id());
    }

    /** S1: free a shared style. C unbinds it from every node first. */
    public void deleteStyle(StyleSlot slot) {
        pendingStyles.remove(slot.id());
        if (sentStyles.containsKey(slot.id())) pendingStyleDels.add(slot.id());
    }

    public boolean hasPendingChanges() {
        if (pendingTheme != null) return true;
        if (!pendingStyles.isEmpty() || !pendingStyleDels.isEmpty()) return true;
        if (!pendingDeletes.isEmpty()) return true;
        // O(dirty): membership means a flag WAS set; it may have been
        // withdrawn since (syncFromNative), so re-check flags per node.
        for (Node n : dirtyNodes) {
            if (n.created || n.dirtyStructure || n.dirtyReorder || !n.dirtyProps.isEmpty()) return true;
        }
        return false;
    }

    /**
     * Collect dirty state into a batch; null when nothing changed.
     * Clears dirty flags (the batch is now the pending truth).
     * The returned buffer is REUSED: valid only until the next
     * collectDiff() call — submit or copy it before collecting again.
     */
    public ByteBuffer collectDiff() {
        if (!hasPendingChanges()) return null;
        BatchWriter w = writer;
        w.reset();

        // 0) theme re-init FIRST: every CREATE below must be themed with
        // the new palette/font, and existing nodes refresh via
        // lv_obj_report_style_change inside lv_theme_default_init.
        if (pendingTheme != null) {
            int[] t = pendingTheme;
            w.themeSet(t[0], t[1], t[2] != 0, t[3]);
            sentTheme = t;
            pendingTheme = null;
        }

        // 0b) shared style definitions BEFORE any node op: a PROP_STYLES
        // binding later in this same batch must find the style already
        // defined. Definitions are idempotent create-or-update on the C side.
        if (!pendingStyles.isEmpty()) {
            for (Map.Entry<Integer, Style> e : pendingStyles.entrySet()) {
                w.styleDef(e.getKey(), e.getValue().encode());
                sentStyles.put(e.getKey(), e.getValue());
            }
            pendingStyles.clear();
        }

        // 1) creates in id order (creation order guarantees parent-first).
        // Perf item 3: iterate the dirty registry. create() registers at
        // once and ids are monotonic, so first-dirty order == id order for
        // created nodes — the parent-first contract holds without a sort.
        for (Node n : dirtyNodes) {
            if (n.created && !n.deleted) {
                w.create(n.id, n.parentId(), n.type, n.eventMask);
                if (!n.props.isEmpty()) w.update(n.id, n.props);
                // Review P1: first-frame COMMANDS must not be swallowed.
                // Node.command rides dirtyProps only (command != state), so
                // the create pass used to clear them unsent. Emit any
                // command not already covered by props, AFTER props.
                if (!n.dirtyProps.isEmpty()) {
                    Map<Integer, Object> cmds = new LinkedHashMap<>();
                    for (Map.Entry<Integer, Object> e : n.dirtyProps.entrySet()) {
                        if (!n.props.containsKey(e.getKey())) cmds.put(e.getKey(), e.getValue());
                    }
                    if (!cmds.isEmpty()) w.update(n.id, cmds);
                }
                n.created = false;
                n.dirtyProps.clear();
                n.dirtyStructure = false;
                n.pendingIndex = -1;
            }
        }
        // 2) structural changes on existing nodes.
        // Review fix (U1 leftover): REORDER ops must replay to the target
        // order under lv_obj_move_to_index semantics (remove+insert).
        // Creation-id order broke permutations where a node moves DOWN.
        // Correct schedule: ASCENDING target index over ALL dirty nodes
        // (Host marks the FULL target list whenever any node moved).
        // Prefix invariant: after slot i-1, slots 0..i-1 hold their final
        // nodes and nothing else sits below i, so remove+insert at i is
        // exact. Descending order displaces finished high slots; skipping
        // "already in place" nodes leaves unmarked squatters below i.
        // lv_obj_move_to_index no-ops when the index already matches.
        // Perf item 3: the registry iterates in FIRST-DIRTY order, not id
        // order — sort structural nodes by id to keep the wire byte-exact
        // with the old full-scan schedule (only O(structural) nodes).
        List<Node> structural = new ArrayList<>();
        List<Node> reorders = new ArrayList<>();
        for (Node n : dirtyNodes) {
            if (!n.created && !n.deleted && n.dirtyStructure) structural.add(n);
            else if (!n.created && !n.deleted && n.dirtyReorder) reorders.add(n);
        }
        structural.sort((x, y) -> Integer.compare(x.id, y.id));
        for (Node n : structural) {
            int idx = n.pendingIndex >= 0 ? n.pendingIndex : n.parent == null
                    ? -1 : n.parent.children.indexOf(n);
            w.reparent(n.id, n.parentId(), idx);
            n.dirtyStructure = false;
            n.dirtyReorder = false;      // reparent subsumes the move
            n.pendingIndex = -1;
        }
        reorders.sort((x, y) -> Integer.compare(
                x.pendingIndex >= 0 ? x.pendingIndex : Integer.MAX_VALUE,
                y.pendingIndex >= 0 ? y.pendingIndex : Integer.MAX_VALUE));
        for (Node n : reorders) {
            int idx = n.pendingIndex >= 0 ? n.pendingIndex
                    : n.parent == null ? -1 : n.parent.children.indexOf(n);
            w.reorder(n.id, idx);
            n.dirtyReorder = false;
            n.pendingIndex = -1;
        }
        // 3) property updates on existing nodes. Same byte-exactness rule
        // as pass 2: sort by id (old schedule scanned nodes in id order).
        List<Node> updates = new ArrayList<>();
        for (Node n : dirtyNodes) {
            if (!n.created && !n.deleted && !n.dirtyProps.isEmpty()) updates.add(n);
        }
        updates.sort((x, y) -> Integer.compare(x.id, y.id));
        for (Node n : updates) {
            w.update(n.id, n.dirtyProps);
            n.dirtyProps.clear();
        }
        // drain the registry: all dirty flags consumed by the passes above
        for (Node n : dirtyNodes) n.inDirtySet = false;
        dirtyNodes.clear();
        // 4) deletes, children-first
        while (!pendingDeletes.isEmpty()) {
            Node n = pendingDeletes.poll();
            w.delete(n.id);
            nodes.remove(n.id);
            clearDirty(n);
        }
        // 5) shared-style frees LAST: C unbinds the style from every node
        // before resetting it, so node deletes above must land first (a
        // deleted node's obj is already gone; unbinding it would be a UAF).
        if (!pendingStyleDels.isEmpty()) {
            for (Integer sid : pendingStyleDels) {
                w.styleDel(sid);
                sentStyles.remove(sid);
            }
            pendingStyleDels.clear();
        }
        return w.finish(++seq);
    }

}