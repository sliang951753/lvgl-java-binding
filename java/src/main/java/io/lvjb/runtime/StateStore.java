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
    private int nextId = 1;
    private int seq;
    /** H1: optional listener cleanup hook (set by RuntimePump). */
    private EventDispatcher dispatcher;
    /** Reused grow-only encoder buffer (state thread only). */
    private final BatchWriter writer = new BatchWriter(64 * 1024);

    /** Wire the dispatcher so delete() also drops the node's listeners. */
    public void setDispatcher(EventDispatcher d) { this.dispatcher = d; }

    public Node create(WidgetType type, Node parent) {
        if (parent != null && parent.deleted) {
            throw new IllegalArgumentException("parent is deleted");
        }
        Node n = new Node(nextId++, type);
        n.created = true;
        n.parent = parent;
        if (parent != null) parent.children.add(n);
        nodes.put(n.id, n);
        return n;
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
            return;
        }
        pendingDeletes.add(n); // post-order => children enqueued before parent
    }

    public boolean hasPendingChanges() {
        if (!pendingDeletes.isEmpty()) return true;
        for (Node n : nodes.values()) {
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

        // 1) creates in id order (creation order guarantees parent-first)
        for (Node n : nodes.values()) {
            if (n.created && !n.deleted) {
                w.create(n.id, n.parentId(), n.type, n.eventMask);
                if (!n.props.isEmpty()) w.update(n.id, n.props);
                n.created = false;
                n.dirtyProps.clear();
                n.dirtyStructure = false;
                n.pendingIndex = -1;
            }
        }
        // 2) structural changes on existing nodes
        for (Node n : nodes.values()) {
            if (!n.created && !n.deleted && n.dirtyStructure) {
                int idx = n.pendingIndex >= 0 ? n.pendingIndex : n.parent == null
                        ? -1 : n.parent.children.indexOf(n);
                w.reparent(n.id, n.parentId(), idx);
                n.dirtyStructure = false;
                n.dirtyReorder = false;      // reparent subsumes the move
                n.pendingIndex = -1;
            } else if (!n.created && !n.deleted && n.dirtyReorder) {
                int idx = n.pendingIndex >= 0 ? n.pendingIndex
                        : n.parent == null ? -1 : n.parent.children.indexOf(n);
                w.reorder(n.id, idx);
                n.dirtyReorder = false;
                n.pendingIndex = -1;
            }
        }
        // 3) property updates on existing nodes
        for (Node n : nodes.values()) {
            if (!n.created && !n.deleted && !n.dirtyProps.isEmpty()) {
                w.update(n.id, n.dirtyProps);
                n.dirtyProps.clear();
            }
        }
        // 4) deletes, children-first
        while (!pendingDeletes.isEmpty()) {
            Node n = pendingDeletes.poll();
            w.delete(n.id);
            nodes.remove(n.id);
        }
        return w.finish(++seq);
    }

}