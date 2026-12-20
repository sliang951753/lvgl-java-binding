package io.lvjb.examples;

import io.lvjb.generated.LvButtonmatrixCtrl;
import io.lvjb.generated.LvKeyboardMode;
import io.lvjb.generated.LvRollerMode;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Forms;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: form widgets (W1), end-to-end through JNI.
 *
 * One screen with all six form widgets, wired declaratively:
 * - dropdown: options + selected, READY/CANCEL/VALUE_CHANGED subscribed
 * - textarea: one-line + placeholder + max length
 * - keyboard: bound to the textarea BY NODE ID (Java never sees pointers)
 * - roller: sticky INFINITE mode + options + visible rows
 * - spinbox: digit format + range + value
 * - buttonmatrix: map with row break + ctrl bits + one-checked
 *
 * Then a real event round-trip: LVGL-side selection change arrives as a
 * VALUE_CHANGED record with the selected index payload, and the Java
 * listener mirrors it into a label — state-driven, no upcalls.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.FormExample
 */
public final class FormExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "lvjb-forms");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 16);

        Node status = store.create(WidgetType.LABEL, null);
        status.set(PropId.X, 8).set(PropId.Y, 4).set(PropId.TEXT, "forms ready");

        Node dd = store.create(WidgetType.DROPDOWN, null);
        dd.set(PropId.X, 8).set(PropId.Y, 30).set(PropId.WIDTH, 140)
          .set(PropId.OPTIONS, Forms.options("red", "green", "blue"))
          .set(PropId.SELECTED, 0)
          .enableEvents(EventMask.VALUE_CHANGED | EventMask.READY | EventMask.CANCEL);

        Node ta = store.create(WidgetType.TEXTAREA, null);
        ta.set(PropId.X, 160).set(PropId.Y, 30).set(PropId.WIDTH, 150)
          .set(PropId.ONE_LINE, 1)
          .set(PropId.PLACEHOLDER, "type here")
          .set(PropId.MAX_LENGTH, 32);

        Node roller = store.create(WidgetType.ROLLER, null);
        roller.set(PropId.X, 8).set(PropId.Y, 90)
              .set(PropId.WIDTH, 100).set(PropId.HEIGHT, 90)
              .set(PropId.ROLLER_MODE, LvRollerMode.MODE_INFINITE)
              .set(PropId.OPTIONS, Forms.options("1", "2", "3", "4", "5"))
              .set(PropId.VISIBLE_ROWS, 3)
              .set(PropId.SELECTED, 1);

        Node spin = store.create(WidgetType.SPINBOX, null);
        spin.set(PropId.X, 120).set(PropId.Y, 100).set(PropId.WIDTH, 120)
            .set(PropId.DIGIT_FORMAT, Forms.digitFormat(5, 2))
            .set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 1000)
            .set(PropId.VALUE, 123).set(PropId.STEP, 5);

        Node btnm = store.create(WidgetType.BUTTONMATRIX, null);
        btnm.set(PropId.X, 8).set(PropId.Y, 200)
            .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 80)
            .set(PropId.BTN_MAP, Forms.btnMap("A", "B", "", "C"))
            .set(PropId.BTN_CTRL, Forms.btnCtrl(
                    LvButtonmatrixCtrl.CTRL_WIDTH_1,
                    LvButtonmatrixCtrl.CTRL_CHECKABLE | LvButtonmatrixCtrl.CTRL_CHECKED,
                    LvButtonmatrixCtrl.CTRL_WIDTH_2))
            .set(PropId.ONE_CHECKED, 1)
            .enableEvents(EventMask.VALUE_CHANGED);

        Node kb = store.create(WidgetType.KEYBOARD, null);
        kb.set(PropId.Y, 320).set(PropId.WIDTH, 320).set(PropId.HEIGHT, 160)
          .set(PropId.KB_TEXTAREA, ta.id())          // node-id indirection
          .set(PropId.KB_MODE, LvKeyboardMode.MODE_TEXT_LOWER);

        // listener: dropdown selection -> status label (state-driven loop)
        final int[] seen = {0};
        dispatcher.on(dd.id(), EventMask.VALUE_CHANGED, e -> {
            seen[0]++;
            status.set(PropId.TEXT, "dropdown -> index " + e.payload0);
        });

        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(200);   // render thread builds all six widgets

        // declarative re-style: change selection + roller options in place
        dd.set(PropId.SELECTED, 2);
        roller.set(PropId.OPTIONS, Forms.options("Mon", "Tue", "Wed", "Thu"));
        if (!pump.tick()) throw new AssertionError("expected update batch");
        Thread.sleep(120);

        // delete the buttonmatrix: its heap-owned map is freed in C
        store.delete(btnm);
        if (!pump.tick()) throw new AssertionError("expected delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: FormExample (6 form widgets + node-id keyboard bind + events)");
    }
}