package io.lvjb.examples;

import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Style;
import io.lvjb.runtime.StyleBinding;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.StyleSlot;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: S1 shared styles, end-to-end through JNI.
 *
 * <p>The point being demonstrated is COST. Twenty cards share one card style
 * and one label style. Re-skinning the whole screen writes new contents into
 * the SAME two slots, which emits exactly TWO ops — not twenty UPDATEs — and
 * LVGL refreshes every card via {@code lv_obj_report_style_change}.
 *
 * <p>The example asserts the op counts, so it fails if a future change
 * accidentally reverts to per-node styling.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes \
 *          io.lvjb.examples.SharedStyleExample
 */
public final class SharedStyleExample {

    /** Count ops in a collected batch without decoding payloads. */
    private static int opCount(java.nio.ByteBuffer b) {
        return b.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN).getShort(6);
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-shared-style");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new io.lvjb.runtime.EventDispatcher(), 16);

        // Two slots for the whole screen, regardless of widget count.
        StyleSlot cardSlot = StyleSlot.of("card");
        StyleSlot textSlot = StyleSlot.of("card-text");

        store.setTheme(0xFF2196F3, 0xFFFF5722, false, 14);
        store.setStyle(cardSlot, Style.builder()
                .bgColor(0xFF263238).radius(8).padAll(6).borderWidth(0).build());
        store.setStyle(textSlot, Style.builder()
                .textColor(0xFFECEFF1).build());

        final int cards = 20;
        Node[] labels = new Node[cards];
        for (int i = 0; i < cards; i++) {
            Node card = store.create(WidgetType.OBJ, null);
            card.set(PropId.X, 4 + (i % 5) * 62)
                .set(PropId.Y, 4 + (i / 5) * 56)
                .set(PropId.WIDTH, 58).set(PropId.HEIGHT, 50);
            // shared binding: ONE lv_style_t serves all 20 cards
            card.set(PropId.STYLES, StyleBinding.builder().add(cardSlot).build());

            Node label = store.create(WidgetType.LABEL, card);
            label.set(PropId.TEXT, "card " + i);
            label.set(PropId.STYLES, StyleBinding.builder().add(textSlot).build());
            labels[i] = label;
        }

        java.nio.ByteBuffer first = store.collectDiff();
        if (first == null) throw new AssertionError("expected mount batch");
        // 2 STYLE_DEF + 1 THEME_SET + 20 CREATE + 40 UPDATE (props ride creates)
        System.out.println("mount ops = " + opCount(first));
        RuntimePump.submit(first);
        Thread.sleep(150);

        // --- re-skin: dark -> light. Same slot ids, new contents. ---
        store.setStyle(cardSlot, Style.builder()
                .bgColor(0xFFFFF8E1).radius(8).padAll(6).borderWidth(0).build());
        store.setStyle(textSlot, Style.builder()
                .textColor(0xFF37474F).build());

        java.nio.ByteBuffer reskin = store.collectDiff();
        if (reskin == null) throw new AssertionError("expected re-skin batch");
        int n = opCount(reskin);
        if (n != 2) {
            throw new AssertionError("re-skin of " + cards + " cards cost " + n
                    + " ops; expected exactly 2 (one per slot)");
        }
        RuntimePump.submit(reskin);
        Thread.sleep(150);

        // Declaring the SAME values again must emit nothing at all.
        store.setStyle(cardSlot, Style.builder()
                .bgColor(0xFFFFF8E1).radius(8).padAll(6).borderWidth(0).build());
        store.setStyle(textSlot, Style.builder().textColor(0xFF37474F).build());
        if (store.collectDiff() != null) {
            throw new AssertionError("value-equal style declaration emitted a batch");
        }

        // A per-node local prop still wins over the shared style (cascade),
        // and costs one op for that node only.
        labels[0].set(PropId.TEXT_COLOR, io.lvjb.runtime.Color.of(0xFFD32F2F));
        java.nio.ByteBuffer local = store.collectDiff();
        if (local == null || opCount(local) != 1) {
            throw new AssertionError("local override should cost exactly 1 op");
        }
        RuntimePump.submit(local);
        Thread.sleep(120);

        // Deleting a slot unbinds it from every user before freeing.
        store.deleteStyle(textSlot);
        java.nio.ByteBuffer del = store.collectDiff();
        if (del == null || opCount(del) != 1) {
            throw new AssertionError("STYLE_DEL should cost exactly 1 op");
        }
        RuntimePump.submit(del);
        Thread.sleep(120);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: SharedStyleExample (" + cards
                + " cards share 2 styles; re-skin = 2 ops, local override = 1 op)");
    }
}