package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Encodes PROP_STYLES (149): the FULL ordered list of shared styles bound to
 * one node.
 *
 * <p>Wire: {@code ver u8 | count u8 | pad u16 | entries: style_id u32 | selector u32}.
 *
 * <p>Although the declaration is a full list, C applies it as a minimal DIFF
 * against the previous list. That matters: {@code lv_obj_add_style} calls
 * {@code remove_trans_styles} first, so blindly re-adding an already-attached
 * style would silently kill any running transition on that node.
 *
 * <p>Ordering rule: a STYLE_CLEAR for the same node must be applied BEFORE
 * this prop, otherwise the clear wipes the bindings just added.
 */
public final class StyleBinding {

    private StyleBinding() {}

    /** One binding: a slot attached at a part/state selector. */
    public static final class Entry {
        public final StyleSlot slot;
        public final int selector;
        Entry(StyleSlot slot, int selector) { this.slot = slot; this.selector = selector; }
    }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private final List<Entry> list = new ArrayList<>();

        /** Attach at MAIN, default state. */
        public Builder add(StyleSlot slot) {
            return add(slot, StyleDescriptor.selector(StyleDescriptor.PART_MAIN, 0));
        }

        /** Attach at an explicit part/state selector. Duplicate
         *  (slot, selector) pairs are rejected: LVGL dedups on add but the
         *  C binding table would keep the duplicate, and a later shrink
         *  could remove a style still live in the kept prefix. */
        public Builder add(StyleSlot slot, int selector) {
            if (slot == null) throw new IllegalArgumentException("slot");
            for (Entry e : list) {
                if (e.slot == slot && e.selector == selector)
                    throw new IllegalArgumentException(
                            "duplicate binding: " + slot + " @ selector " + selector);
            }
            list.add(new Entry(slot, selector));
            return this;
        }

        /** Attach at a part with a state mask (e.g. MAIN + PRESSED). */
        public Builder add(StyleSlot slot, int part, int stateMask) {
            return add(slot, StyleDescriptor.selector(part, stateMask));
        }

        public int size() { return list.size(); }

        public byte[] build() {
            if (list.size() > 63) {
                /* lv_obj_add_style's style_cnt is a 6-bit field; theme and
                 * local styles also consume slots. Fail loudly here rather
                 * than let LVGL drop styles silently. */
                throw new IllegalStateException("too many shared styles: " + list.size());
            }
            ByteBuffer b = ByteBuffer.allocate(4 + list.size() * 8)
                                     .order(ByteOrder.LITTLE_ENDIAN);
            b.put((byte) 1).put((byte) list.size()).putShort((short) 0);
            for (Entry e : list) b.putInt(e.slot.id()).putInt(e.selector);
            return b.array();
        }
    }
}