package io.lvjb.runtime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A node in the Java-owned state tree. Single source of truth: mutating a
 * node marks it dirty; {@link StateStore#collectDiff()} turns dirty nodes
 * into a wire batch. Nodes never talk to native code directly.
 *
 * Not thread-safe by design: only the state thread mutates nodes.
 */
public final class Node {
    /** Screen pseudo-parent id (LVJB_PARENT_SCREEN). */
    public static final int SCREEN = 0;

    final int id;
    final WidgetType type;
    Node parent;                       // null => parent is screen
    final List<Node> children = new ArrayList<>();
    final Map<Integer, Object> props = new LinkedHashMap<>();
    int eventMask;

    // diff bookkeeping (package-private, owned by StateStore)
    boolean created;                   // not yet sent in any batch
    boolean deleted;
    final Map<Integer, Object> dirtyProps = new LinkedHashMap<>();
    /** Ordered one-shot commands ([propId, value]); supports repeated propIds
     *  in one frame (e.g. multiple TABLE CELL / COL_WIDTH commands). */
    final List<Object[]> pendingCommands = new ArrayList<>();
    boolean dirtyStructure;            // reparent/reorder pending
    boolean dirtyReorder;              // U1b: same-parent move -> OP_REORDER
    int pendingIndex = -1;
    /** Perf review item 3: StateStore.dirtyNodes membership. Every path
     *  that sets a dirty flag registers the node; collectDiff drains the
     *  set instead of scanning all nodes. Store-owned, never app-facing. */
    boolean inDirtySet;
    StateStore owner;                  // set by StateStore.create

    Node(int id, WidgetType type) {
        this.id = id;
        this.type = type;
    }

    /** Register with the owning store's incremental dirty set. */
    private void markDirty() {
        if (owner != null && !inDirtySet) {
            inDirtySet = true;
            owner.registerDirty(this);
        }
    }

    public int id() { return id; }
    public WidgetType type() { return type; }
    public Node parent() { return parent; }
    /** Current event subscription mask (read-only view for the Host). */
    public int eventMask() { return eventMask; }
    public List<Node> children() { return java.util.Collections.unmodifiableList(children); }
    public int parentId() { return parent == null ? SCREEN : parent.id; }

    /** Set a property. Equal value => no dirty marking (echo suppression aid).
     * byte[] compares by content (blobs are value data, not identities). */
    public Node set(int propId, Object value) {
        Objects.requireNonNull(value, "value");
        checkAlive();
        Object old = props.get(propId);
        boolean equal = Objects.equals(old, value);
        if (!equal && old instanceof byte[] && value instanceof byte[]) {
            equal = java.util.Arrays.equals((byte[]) old, (byte[]) value);
        }
        if (equal) return this;
        props.put(propId, value);
        dirtyProps.put(propId, value);
        markDirty();
        return this;
    }

    public Node set(int propId, int value)    { return set(propId, (Object) value); }
    public Node set(int propId, float value)  { return set(propId, (Object) value); }
    public Node set(int propId, String value) { return set(propId, (Object) value); }
    public Node set(int propId, Color value)  { return set(propId, (Object) value); }
    public Node set(int propId, byte[] value) { return set(propId, (Object) value.clone()); }

    /** P1.1: unset a previously set property (emits LVJB_VT_UNSET on the wire
     *  so C removes the local style prop and restores theme/shared inheritance).
     *  No-op if the prop was not set. */
    public Node unset(int propId) {
        checkAlive();
        if (props.remove(propId) == null) return this;
        if (created) {
            dirtyProps.remove(propId);
        } else {
            dirtyProps.put(propId, BatchWriter.UNSET);
            markDirty();
        }
        return this;
    }

    /** Command-shaped prop: ALWAYS marks dirty, even when the value equals
     *  the previous one. For pull-style props whose VALUE is a trigger, not
     *  state (CAL_PICK: "read the pressed date NOW"). set() would dedupe the
     *  second identical trigger and silently swallow it.
     *  Review P2: commands are NOT node state — they ride dirtyProps only,
     *  never the persistent props map (a future snapshot/replay must not
     *  re-fire historical triggers, and reconcile diffs must not see them). */
    public Node command(int propId, int value) {
        checkAlive();
        pendingCommands.add(new Object[]{ propId, value });
        markDirty();
        return this;
    }

    /** Blob-valued command (e.g. SCROLL_TO, TABLE CELL): same always-dirty semantics. */
    public Node command(int propId, byte[] value) {
        checkAlive();
        pendingCommands.add(new Object[]{ propId, value.clone() });
        markDirty();
        return this;
    }

    /** Raw property lookup without unchecked generic cast. */
    public Object getObject(int propId) { return props.get(propId); }

    /** Type-checked property lookup; throws {@link ClassCastException} at the lookup site on mismatch. */
    public <T> T get(int propId, Class<T> type) {
        return type.cast(props.get(propId));
    }

    public String getString(int propId, String def) {
        Object v = props.get(propId);
        return v instanceof String ? (String) v : def;
    }

    public byte[] getBytes(int propId) {
        Object v = props.get(propId);
        return v instanceof byte[] ? (byte[]) v : null;
    }

    /** @deprecated Use {@link #getObject(int)}, {@link #get(int, Class)}, {@link #getInt(int, int)},
     *              {@link #getString(int, String)}, or {@link #getBytes(int)} for type safety. */
    @Deprecated
    @SuppressWarnings("unchecked")
    public <T> T get(int propId) { return (T) props.get(propId); }

    /** U1a C1 (controlled inputs): silently adopt a value reported by C
     *  BEFORE user callbacks run. No dirty marking — if the callback
     *  accepts the value, reconcile diffs equal and emits nothing (no
     *  drag jitter); if it clamps/rejects, the normal set() path emits a
     *  correcting UPDATE. Package-private: only the declarative Host may
     *  call this, never app code. */
    void syncFromNative(int propId, Object value) {
        if (deleted) return;
        props.put(propId, value);
        dirtyProps.remove(propId);   // reported truth supersedes a stale pending write
        // membership may stay while dirtyProps is now empty — collectDiff
        // re-checks flags per node, an empty visit is a no-op.
    }

    public int getInt(int propId, int def) {
        Object v = props.get(propId);
        return v instanceof Integer ? (Integer) v : def;
    }

    /** Subscribe to events (declarative; CREATE mask + EVENT_MASK prop on change). */
    public Node enableEvents(int mask) {
        return setEvents(eventMask | mask);
    }

    /** Replace the event subscription set (H1: unsubscribe is now possible;
     *  mask=0 silences everything). Equal mask => no-op. */
    public Node setEvents(int mask) {
        checkAlive();
        if (mask != eventMask) {
            eventMask = mask;
            if (!created) {
                // existing node: re-subscribe via a regular property update
                props.put(PropId.EVENT_MASK, mask);
                dirtyProps.put(PropId.EVENT_MASK, mask);
                markDirty();
            }
        }
        return this;
    }

    /** Move under a new parent at index (-1 = append). */
    public void reparent(Node newParent, int index) {
        checkAlive();
        if (newParent == this) throw new IllegalArgumentException("cannot parent to self");
        for (Node p = newParent; p != null; p = p.parent) {
            if (p == this) throw new IllegalArgumentException("cycle: new parent is a descendant");
        }
        if (parent != null) parent.children.remove(this);
        parent = newParent;
        List<Node> siblings = newParent == null ? null : newParent.children;
        if (siblings != null) {
            int i = index < 0 || index > siblings.size() ? siblings.size() : index;
            siblings.add(i, this);
            pendingIndex = i;
        } else {
            pendingIndex = index;
        }
        dirtyStructure = true;
        markDirty();
    }

    /** U1b: move within the CURRENT parent (keyed reconcile shuffle).
     *  Emits OP_REORDER (signed i16 index, H1 contract: -1 = append/end).
     *  StateStore schedules the FULL dirty list in ascending target order,
     *  so no pre-move snapshot or move counter is needed here. */
    public void reorder(int index) {
        checkAlive();
        List<Node> siblings = parent == null ? null : parent.children;
        if (siblings != null) {
            siblings.remove(this);
            int i = index < 0 || index > siblings.size() ? siblings.size() : index;
            siblings.add(i, this);
            pendingIndex = i;
        } else {
            pendingIndex = index;
        }
        dirtyReorder = true;
        markDirty();
    }

    void checkAlive() {
        if (deleted) throw new IllegalStateException("node " + id + " is deleted");
    }

    @Override public String toString() {
        return "Node(" + id + ", " + type + ", parent=" + parentId() + ")";
    }
}