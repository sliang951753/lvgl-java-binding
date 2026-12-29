package io.lvjb.runtime;

/**
 * Cross-package seam for the declarative Host (io.lvjb.ui): controlled
 * inputs must adopt native-reported values BEFORE user callbacks run
 * (docs/plan-declarative.md §5.1 C1). Node.syncFromNative is deliberately
 * package-private; this is the ONLY sanctioned bridge, not app API.
 */
public final class NodeSync {
    private NodeSync() {}

    /** Silently adopt a native-reported value (no dirty marking). */
    public static void sync(Node node, int propId, Object value) {
        node.syncFromNative(propId, value);
    }

    /** Read the current synced prop value from a runtime node. */
    public static Object get(Node node, int propId) {
        return node.props.get(propId);
    }
}