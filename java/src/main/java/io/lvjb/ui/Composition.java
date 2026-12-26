package io.lvjb.ui;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Per-component slot table backing {@link Remember} (review r4 architecture:
 * component-local state, the Compose {@code remember} / SwiftUI {@code @State}
 * analog). One Composition lives on the Host root and on each scope shell
 * Entry; it survives re-renders of that boundary and is discarded when the
 * boundary unmounts, so a component's internal state follows its lifecycle
 * automatically — no lifting to the app root.
 *
 * <p>Single-threaded by design, like {@link State} and the runtime core.
 */
final class Composition {
    private final Map<Object, Object> slots = new HashMap<>();
    int cursor;

    /** Return the stored value for key, creating it via init on first use. */
    Object slot(Object key, Supplier<?> init) {
        if (slots.containsKey(key)) return slots.get(key);
        Object v = init.get();
        slots.put(key, v);
        return v;
    }

    void clear() {
        slots.clear();
        cursor = 0;
    }
}
