package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/**
 * S1 shared styles: encoding, slot identity, value-idempotence and the
 * emission ORDER that keeps the C side safe (defs before nodes, frees last).
 */
class SharedStyleTest {

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void styleEncodesVerCountAndEntries() {
        Style s = Style.builder().bgColor(0xFF204060).radius(7).padAll(9).build();
        byte[] b = s.encode();
        assertEquals(4 + 3 * 8, b.length);
        ByteBuffer p = le(b);
        assertEquals(1, p.get());          // ver
        assertEquals(0, p.get());          // pad
        assertEquals(3, p.getShort());     // prop_count
        assertEquals(StyleDescriptor.STYLE_BG_COLOR, p.get());
        assertEquals(2, p.get());          // vt = argb
        assertEquals(0, p.getShort());
        assertEquals(0xFF204060, p.getInt());
        assertEquals(StyleDescriptor.STYLE_RADIUS, p.get());
        assertEquals(1, p.get());          // vt = i32
        assertEquals(0, p.getShort());
        assertEquals(7, p.getInt());
        assertEquals(StyleDescriptor.STYLE_PAD_ALL, p.get());
        assertEquals(1, p.get());
        assertEquals(0, p.getShort());
        assertEquals(9, p.getInt());
    }

    @Test
    void styleValueEqualityAndImmutability() {
        Style a = Style.builder().bgColor(0xFF112233).radius(4).build();
        Style b = Style.builder().bgColor(0xFF112233).radius(4).build();
        Style c = Style.builder().bgColor(0xFF112234).radius(4).build();
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
        assertArrayEquals(a.encode(), b.encode());
    }

    @Test
    void slotIdIsStableAcrossContentChanges() {
        StateStore s = new StateStore();
        StyleSlot slot = StyleSlot.of("card");
        int id = slot.id();
        // Review fix: slot is a PURE ID handle — contents live ONLY in the
        // StateStore (single source of truth). Re-declaring new contents
        // into the same slot must not allocate a new id.
        s.setStyle(slot, Style.builder().bgColor(0xFF000000).build());
        s.setStyle(slot, Style.builder().bgColor(0xFFFFFFFF).build());
        assertEquals(id, slot.id(), "re-skinning must NOT allocate a new id");
        // distinct slots are distinct styles even with equal contents
        StyleSlot other = StyleSlot.of("card");
        assertNotEquals(slot.id(), other.id());
        assertNotEquals(slot, other);
    }

    @Test
    void bindingEncodesIdAndSelector() {
        StyleSlot slot = StyleSlot.of("knob");
        byte[] b = StyleBinding.builder()
                .add(slot)
                .add(slot, StyleDescriptor.PART_KNOB, StyleDescriptor.STATE_PRESSED)
                .build();
        assertEquals(4 + 2 * 8, b.length);
        ByteBuffer p = le(b);
        assertEquals(1, p.get());
        assertEquals(2, p.get());
        assertEquals(0, p.getShort());
        assertEquals(slot.id(), p.getInt());
        assertEquals(StyleDescriptor.selector(StyleDescriptor.PART_MAIN, 0), p.getInt());
        assertEquals(slot.id(), p.getInt());
        assertEquals(StyleDescriptor.selector(StyleDescriptor.PART_KNOB,
                StyleDescriptor.STATE_PRESSED), p.getInt());
    }

    @Test
    void bindingRejectsMoreThan63Styles() {
        StyleBinding.Builder b = StyleBinding.builder();
        for (int i = 0; i < 63; i++) b.add(StyleSlot.of("s" + i));
        assertDoesNotThrow(b::build);
        b.add(StyleSlot.of("overflow"));
        // lv_obj_add_style's style_cnt is a 6-bit field: fail loudly in Java.
        assertThrows(IllegalStateException.class, b::build);
    }

    /** Scan ops, returning their byte offsets and kinds (op 7/8 are not
     *  node-scoped, so they cannot go through an id-based parser). */
    private static int[][] scanOps(ByteBuffer batch) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int at = b.position();
            int op = b.get();
            if (op == 7) {
                int sid = b.getInt();
                b.get(); b.get();
                int n = b.getShort();
                b.position(b.position() + n * 8);
                out.add(new int[]{op, at, sid});
            } else if (op == 8) {
                out.add(new int[]{op, at, b.getInt()});
            } else if (op == 6) {
                b.position(b.position() + 12);
                out.add(new int[]{op, at, 0});
            } else if (op == 1) {
                int id = b.getInt(); b.getInt(); b.getShort(); b.getInt();
                out.add(new int[]{op, at, id});
            } else if (op == 2) {
                int id = b.getInt();
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    b.getShort(); int vt = b.get();
                    if (vt == 1 || vt == 2 || vt == 3) b.getInt();
                    else if (vt == 4) { int l = b.getShort(); b.position(b.position() + l); }
                    else if (vt == 5) { int l = b.getInt(); b.position(b.position() + l); }
                    else fail("bad vt " + vt);
                }
                out.add(new int[]{op, at, id});
            } else if (op == 3) {
                out.add(new int[]{op, at, b.getInt()});
            } else fail("unexpected op " + op);
        }
        return out.toArray(new int[0][]);
    }

    @Test
    void styleDefEmittedBeforeNodeOpsAndIdempotentByValue() {
        StateStore s = new StateStore();
        StyleSlot slot = StyleSlot.of("card");
        Style v1 = Style.builder().bgColor(0xFF204060).radius(7).build();
        s.setStyle(slot, v1);
        Node n = s.create(WidgetType.OBJ, null);
        n.set(PropId.STYLES, StyleBinding.builder().add(slot).build());

        int[][] ops = scanOps(s.collectDiff());
        assertEquals(7, ops[0][0], "STYLE_DEF must be the FIRST op");
        assertEquals(16, ops[0][1]);
        assertEquals(slot.id(), ops[0][2]);
        assertEquals(1, ops[1][0], "then CREATE");

        // same value again => nothing at all
        s.setStyle(slot, v1);
        assertFalse(s.hasPendingChanges());
        assertNull(s.collectDiff());

        // real re-skin => exactly ONE op, no per-node ops
        s.setStyle(slot, Style.builder().bgColor(0xFF903010).radius(7).build());
        int[][] reskin = scanOps(s.collectDiff());
        assertEquals(1, reskin.length, "re-skin must cost one op");
        assertEquals(7, reskin[0][0]);
        assertEquals(slot.id(), reskin[0][2], "same slot id");
    }

    @Test
    void styleDelEmittedAfterNodeDeletes() {
        StateStore s = new StateStore();
        StyleSlot slot = StyleSlot.of("temp");
        s.setStyle(slot, Style.builder().radius(3).build());
        Node n = s.create(WidgetType.OBJ, null);
        n.set(PropId.STYLES, StyleBinding.builder().add(slot).build());
        s.collectDiff();

        // delete the node AND the style in one frame: the node DELETE must
        // precede STYLE_DEL, else C would unbind a freed object.
        s.delete(n);
        s.deleteStyle(slot);
        int[][] ops = scanOps(s.collectDiff());
        assertEquals(2, ops.length);
        assertEquals(3, ops[0][0], "node DELETE first");
        assertEquals(8, ops[1][0], "STYLE_DEL last");
        assertEquals(slot.id(), ops[1][2]);

        // deleting an unknown/already-deleted style emits nothing
        s.deleteStyle(slot);
        assertFalse(s.hasPendingChanges());
    }

    @Test
    void themeStillPrecedesStyleDefs() {
        StateStore s = new StateStore();
        StyleSlot slot = StyleSlot.of("card");
        s.setStyle(slot, Style.builder().radius(2).build());
        s.setTheme(0xFF2196F3, 0xFFFF5722, false, 16);
        s.create(WidgetType.OBJ, null);
        int[][] ops = scanOps(s.collectDiff());
        assertEquals(6, ops[0][0], "THEME_SET first (styles may use theme values)");
        assertEquals(7, ops[1][0], "STYLE_DEF second");
        assertEquals(1, ops[2][0], "CREATE last");
    }

    @Test
    void sameFrameStyleRevertWithdrawsPending() {
        // Review P1: A sent, then B queued, then A re-declared in the SAME
        // frame — nothing may be emitted (the old code left B queued).
        StateStore s = new StateStore();
        StyleSlot slot = StyleSlot.of("card");
        Style a = Style.builder().radius(3).build();
        Style b = Style.builder().radius(9).build();
        s.setStyle(slot, a);
        assertNotNull(s.collectDiff());          // A now sent
        s.setStyle(slot, b);
        assertTrue(s.hasPendingChanges());
        s.setStyle(slot, a);                     // revert before collect
        assertFalse(s.hasPendingChanges(), "reverted re-skin must be withdrawn");
        assertNull(s.collectDiff());
    }

    @Test
    void sameFrameDeleteThenRedeclareWithdrawsDelete() {
        // Review P1: A sent, deleteStyle queued, A re-declared same frame —
        // the pending OP_STYLE_DEL must be withdrawn too.
        StateStore s = new StateStore();
        StyleSlot slot = StyleSlot.of("card");
        Style a = Style.builder().radius(3).build();
        s.setStyle(slot, a);
        assertNotNull(s.collectDiff());
        s.deleteStyle(slot);
        assertTrue(s.hasPendingChanges());
        s.setStyle(slot, a);                     // resurrect before collect
        assertFalse(s.hasPendingChanges(), "withdrawn delete must emit nothing");
        assertNull(s.collectDiff());
    }

    @Test
    void sameFrameThemeRevertWithdrawsPending() {
        StateStore s = new StateStore();
        s.setTheme(0xFF2196F3, 0xFFFF5722, false, 16);
        assertNotNull(s.collectDiff());          // theme A sent
        s.setTheme(0xFF4CAF50, 0xFFFF5722, true, 14);
        assertTrue(s.hasPendingChanges());
        s.setTheme(0xFF2196F3, 0xFFFF5722, false, 16);   // revert
        assertFalse(s.hasPendingChanges(), "reverted theme must be withdrawn");
        assertNull(s.collectDiff());
    }

    @Test
    void duplicateSlotSelectorRejected() {
        // Review round 3: [A,B,A] dedups inside LVGL but the C table keeps
        // 3 entries; shrinking to [A,B] would remove A from the live prefix.
        StyleSlot a = StyleSlot.of("dup-a");
        StyleSlot b = StyleSlot.of("dup-b");
        assertThrows(IllegalArgumentException.class, () ->
                StyleBinding.builder().add(a).add(b).add(a).build());
        // same slot at a DIFFERENT selector is fine
        byte[] ok = StyleBinding.builder().add(a)
                .add(a, StyleDescriptor.selector(StyleDescriptor.PART_MAIN, 1)).build();
        assertEquals(4 + 2 * 8, ok.length);
    }
}