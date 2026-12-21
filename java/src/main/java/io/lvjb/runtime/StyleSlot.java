package io.lvjb.runtime;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stable wire identity for a shared {@link Style} — a PURE ID HANDLE.
 *
 * <p>The point of a slot is that its ID NEVER CHANGES. Re-skinning declares
 * a new {@code Style} into the SAME slot via
 * {@link StateStore#setStyle(StyleSlot, Style)}, which emits one
 * {@code OP_STYLE_DEF}; C overwrites the existing {@code lv_style_t} in
 * place and calls {@code lv_obj_report_style_change}, refreshing every
 * attached node.
 *
 * <p>Cost of a theme switch is therefore O(number of slots) — typically
 * 10–25 — and completely independent of how many widgets are on screen.
 * Allocating fresh ids per frame would instead leak styles and force
 * re-binding every node.
 *
 * <p>Review fix: the slot deliberately holds NO contents. An earlier
 * version cached {@code current} here while StateStore tracked sent/pending
 * independently — two sources of truth that silently diverged (set here
 * but never declared → no update; declared in the store → get() stale).
 * The single source of truth is {@code StateStore.setStyle(slot, style)}.
 *
 * <pre>{@code
 * static final StyleSlot CARD = StyleSlot.of("card");
 * store.setStyle(CARD, Style.builder().bgColor(surface).radius(10).build());
 * El.of(OBJ).style(CARD);            // binding: MAIN by default
 * }</pre>
 *
 * java.base only; no native calls.
 */
public final class StyleSlot {

    private static final AtomicInteger NEXT = new AtomicInteger(1);

    private final int id;
    private final String name;

    private StyleSlot(String name) {
        this.id = NEXT.getAndIncrement();
        this.name = Objects.requireNonNull(name, "name");
    }

    public static StyleSlot of(String name) { return new StyleSlot(name); }

    /** Stable wire id (never reused within a process). */
    public int id() { return id; }

    public String name() { return name; }

    @Override public String toString() { return "StyleSlot(" + name + "#" + id + ")"; }

    /** Identity semantics: two slots are distinct styles even with equal
     *  contents, because they can be re-skinned independently. */
    @Override public boolean equals(Object o) { return this == o; }
    @Override public int hashCode() { return id; }
}