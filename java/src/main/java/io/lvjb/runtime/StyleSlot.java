package io.lvjb.runtime;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stable wire identity for a shared {@link Style}.
 *
 * <p>The point of a slot is that its ID NEVER CHANGES. Re-skinning writes a
 * new {@code Style} into the SAME slot, which emits one {@code OP_STYLE_DEF};
 * C overwrites the existing {@code lv_style_t} in place and calls
 * {@code lv_obj_report_style_change}, refreshing every attached node.
 *
 * <p>Cost of a theme switch is therefore O(number of slots) — typically
 * 10–25 — and completely independent of how many widgets are on screen.
 * Allocating fresh ids per frame would instead leak styles and force
 * re-binding every node.
 *
 * <pre>{@code
 * static final StyleSlot CARD = StyleSlot.of("card");
 * CARD.set(Style.builder().bgColor(surface).radius(10).build());
 * El.of(OBJ).style(CARD);            // binding: MAIN by default
 * }</pre>
 *
 * java.base only; no native calls.
 */
public final class StyleSlot {

    private static final AtomicInteger NEXT = new AtomicInteger(1);

    private final int id;
    private final String name;
    private Style current;

    private StyleSlot(String name) {
        this.id = NEXT.getAndIncrement();
        this.name = Objects.requireNonNull(name, "name");
    }

    public static StyleSlot of(String name) { return new StyleSlot(name); }

    /** Stable wire id (never reused within a process). */
    public int id() { return id; }

    public String name() { return name; }

    /** The style currently declared into this slot, or null if never set. */
    public Style get() { return current; }

    /** Declare new contents. Value-equal to the current contents is a no-op
     *  at the StateStore level, so calling this every frame is free. */
    public StyleSlot set(Style s) {
        this.current = Objects.requireNonNull(s, "style");
        return this;
    }

    @Override public String toString() { return "StyleSlot(" + name + "#" + id + ")"; }

    /** Identity semantics: two slots are distinct styles even with equal
     *  contents, because they can be re-skinned independently. */
    @Override public boolean equals(Object o) { return this == o; }
    @Override public int hashCode() { return id; }
}