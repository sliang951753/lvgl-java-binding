package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * An immutable SHARED style: one real {@code lv_style_t} on the C side,
 * referenced by pointer from any number of nodes.
 *
 * <p>Why not just local props? Every {@code bgColor()}/{@code radius()} call
 * becomes a per-node local style. N widgets with the same look cost N style
 * objects, and re-skinning them costs O(nodes) UPDATE ops. A shared style is
 * attached with {@code lv_obj_add_style}, so N nodes cost ONE object and a
 * re-skin is a single {@code OP_STYLE_DEF} — LVGL's
 * {@code lv_obj_report_style_change} refreshes every user in one call.
 *
 * <p>Precedence: a shared style sits BELOW local styles in LVGL's cascade
 * ({@code lv_obj_style.c:1033}). Use shared styles for the common base look
 * and local props only for per-node dynamic exceptions (x/y, live opacity).
 *
 * <p>Value semantics: two {@code Style}s with the same entries are equal, so
 * a declarative frame may rebuild them every tick without emitting anything.
 *
 * <p>java.base only; pure data, no native calls.
 */
public final class Style {

    /** One (binding style-prop id, value) pair. Selector lives on the BINDING,
     *  not here: the same Style can be attached to MAIN and to KNOB. */
    private static final class Entry {
        final int prop;      // StyleDescriptor.STYLE_* id
        final int valueType; // 1 i32, 2 argb
        final int value;
        Entry(int prop, int valueType, int value) {
            this.prop = prop; this.valueType = valueType; this.value = value;
        }
    }

    private final List<Entry> entries;
    private final int hash;

    private Style(List<Entry> entries) {
        this.entries = Collections.unmodifiableList(entries);
        int h = 1;
        for (Entry e : entries) h = 31 * h + (e.prop * 31 + e.valueType) * 31 + e.value;
        this.hash = h;
    }

    public static Builder builder() { return new Builder(); }

    /** Number of declared properties (wire prop_count). */
    public int size() { return entries.size(); }

    /**
     * Encode the OP_STYLE_DEF payload (everything after style_id):
     * {@code ver u8 | pad u8 | prop_count u16 | entries: prop u8 | vt u8 | pad u16 | value u32}.
     */
    public byte[] encode() {
        ByteBuffer b = ByteBuffer.allocate(4 + entries.size() * 8)
                                 .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) entries.size());
        for (Entry e : entries) {
            b.put((byte) e.prop).put((byte) e.valueType).putShort((short) 0).putInt(e.value);
        }
        return b.array();
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Style)) return false;
        Style s = (Style) o;
        if (s.hash != hash || s.entries.size() != entries.size()) return false;
        for (int i = 0; i < entries.size(); i++) {
            Entry a = entries.get(i), c = s.entries.get(i);
            if (a.prop != c.prop || a.valueType != c.valueType || a.value != c.value) return false;
        }
        return true;
    }

    @Override public int hashCode() { return hash; }

    @Override public String toString() { return "Style(" + entries.size() + " props)"; }

    /** Fluent builder. Later declarations of the same prop win (last-write). */
    public static final class Builder {
        private final List<Entry> list = new ArrayList<>();

        private Builder num(int prop, int v) {
            list.add(new Entry(prop, 1, v)); return this;
        }
        private Builder color(int prop, int argb) {
            list.add(new Entry(prop, 2, argb)); return this;
        }

        public Builder bgColor(int argb)     { return color(StyleDescriptor.STYLE_BG_COLOR, argb); }
        public Builder bgOpa(int opa)        { return num(StyleDescriptor.STYLE_BG_OPA, opa); }
        public Builder textColor(int argb)   { return color(StyleDescriptor.STYLE_TEXT_COLOR, argb); }
        public Builder textOpa(int opa)      { return num(StyleDescriptor.STYLE_TEXT_OPA, opa); }
        public Builder radius(int v)         { return num(StyleDescriptor.STYLE_RADIUS, v); }
        public Builder borderWidth(int v)    { return num(StyleDescriptor.STYLE_BORDER_WIDTH, v); }
        public Builder borderColor(int argb) { return color(StyleDescriptor.STYLE_BORDER_COLOR, argb); }
        public Builder borderOpa(int v)      { return num(StyleDescriptor.STYLE_BORDER_OPA, v); }
        public Builder opa(int v)            { return num(StyleDescriptor.STYLE_OPA, v); }
        public Builder padAll(int v)         { return num(StyleDescriptor.STYLE_PAD_ALL, v); }
        public Builder padTop(int v)         { return num(StyleDescriptor.STYLE_PAD_TOP, v); }
        public Builder padBottom(int v)      { return num(StyleDescriptor.STYLE_PAD_BOTTOM, v); }
        public Builder padLeft(int v)        { return num(StyleDescriptor.STYLE_PAD_LEFT, v); }
        public Builder padRight(int v)       { return num(StyleDescriptor.STYLE_PAD_RIGHT, v); }
        public Builder padRow(int v)         { return num(StyleDescriptor.STYLE_PAD_ROW, v); }
        public Builder padColumn(int v)      { return num(StyleDescriptor.STYLE_PAD_COLUMN, v); }
        public Builder marginAll(int v)      { return num(StyleDescriptor.STYLE_MARGIN_ALL, v); }
        public Builder arcWidth(int v)       { return num(StyleDescriptor.STYLE_ARC_WIDTH, v); }
        public Builder arcColor(int argb)    { return color(StyleDescriptor.STYLE_ARC_COLOR, argb); }
        public Builder arcOpa(int v)         { return num(StyleDescriptor.STYLE_ARC_OPA, v); }
        public Builder arcRounded(boolean b) { return num(StyleDescriptor.STYLE_ARC_ROUNDED, b ? 1 : 0); }
        public Builder lineWidth(int v)      { return num(StyleDescriptor.STYLE_LINE_WIDTH, v); }
        public Builder lineColor(int argb)   { return color(StyleDescriptor.STYLE_LINE_COLOR, argb); }
        public Builder bgGradColor(int argb) { return color(StyleDescriptor.STYLE_BG_GRAD_COLOR, argb); }
        public Builder bgGradDir(int dir)    { return num(StyleDescriptor.STYLE_BG_GRAD_DIR, dir); }
        public Builder bgMainStop(int v)     { return num(StyleDescriptor.STYLE_BG_MAIN_STOP, v); }
        public Builder bgGradStop(int v)     { return num(StyleDescriptor.STYLE_BG_GRAD_STOP, v); }
        public Style build() {
            if (list.size() > 128) throw new IllegalStateException("too many style props");
            return new Style(new ArrayList<>(list));
        }
    }
}