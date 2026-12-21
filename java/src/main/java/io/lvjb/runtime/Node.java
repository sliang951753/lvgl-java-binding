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
    boolean dirtyStructure;            // reparent/reorder pending
    boolean dirtyReorder;              // U1b: same-parent move -> OP_REORDER
    int pendingIndex = -1;
    /** Review fix: pre-move slot + global move counter — StateStore undoes
     *  live moves in reverse chronological order to rebuild the C-side
     *  child list before scheduling REORDER emissions. */
    int prevIndex = -1;
    int moveSeq;
    private static int nextMoveSeq;

    Node(int id, WidgetType type) {
        this.id = id;
        this.type = type;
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
        return this;
    }

    public Node set(int propId, int value)    { return set(propId, (Object) value); }
    public Node set(int propId, float value)  { return set(propId, (Object) value); }
    public Node set(int propId, String value) { return set(propId, (Object) value); }
    public Node set(int propId, Color value)  { return set(propId, (Object) value); }
    public Node set(int propId, byte[] value) { return set(propId, (Object) value.clone()); }

    /** Command-shaped prop: ALWAYS marks dirty, even when the value equals
     *  the previous one. For pull-style props whose VALUE is a trigger, not
     *  state (CAL_PICK: "read the pressed date NOW"). set() would dedupe the
     *  second identical trigger and silently swallow it.
     *  Review P2: commands are NOT node state — they ride dirtyProps only,
     *  never the persistent props map (a future snapshot/replay must not
     *  re-fire historical triggers, and reconcile diffs must not see them). */
    public Node command(int propId, int value) {
        checkAlive();
        dirtyProps.put(propId, value);
        return this;
    }

    /** Blob-valued command (e.g. SCROLL_TO): same always-dirty semantics. */
    public Node command(int propId, byte[] value) {
        checkAlive();
        dirtyProps.put(propId, value.clone());
        return this;
    }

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
    }

    /** U1b: move within the CURRENT parent (keyed reconcile shuffle).
     *  Emits OP_REORDER (signed i16 index, H1 contract: -1 = append/end). */
    public void reorder(int index) {
        checkAlive();
        List<Node> siblings = parent == null ? null : parent.children;
        if (siblings != null) {
            if (!dirtyReorder) prevIndex = siblings.indexOf(this);
            siblings.remove(this);
            int i = index < 0 || index > siblings.size() ? siblings.size() : index;
            siblings.add(i, this);
            pendingIndex = i;
        } else {
            if (!dirtyReorder) prevIndex = -1;
            pendingIndex = index;
        }
        moveSeq = ++nextMoveSeq;
        dirtyReorder = true;
    }

    void checkAlive() {
        if (deleted) throw new IllegalStateException("node " + id + " is deleted");
    }

    @Override public String toString() {
        return "Node(" + id + ", " + type + ", parent=" + parentId() + ")";
    }
}