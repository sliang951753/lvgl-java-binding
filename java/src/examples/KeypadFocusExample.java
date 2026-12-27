package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.FocusGroupScope;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: Plan v2 Phase 3 Batch 3.2 — keypad/encoder-ready declarative focus.
 *
 * A form whose fields join focus group 1 via FocusGroupScope + El.focusable();
 * the first field takes initial focus with El.autoFocus (a FOCUS_REQUEST hint).
 * Opening a modal mounts it in its OWN group 2, which becomes the active input
 * group (keypad/encoder indevs bind to it) so keys cannot reach the page;
 * dismissing the modal unmounts group 2 and the page reclaims input. Focus is
 * state-driven — LVGL owns the actual focused object and reports FOCUSED /
 * DEFOCUSED back through events (asserted here). Real key routing through a
 * keypad indev is covered by the C-side ctest focus_group.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class KeypadFocusExample {

    private static boolean nameFocused, okFocused;

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "keypad-focus");
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        State<Boolean> modal = State.of(false);
        State<Integer> trig = State.of(1);

        Host host = new Host(store, disp, () ->
                El.column(0).key("root").width(320).height(240).bgColor(0xFFF2F2F7)
                        .children(
                                El.scope("form", () -> FocusGroupScope.provide(1, () ->
                                        El.column(0).padAll(10).children(
                                                El.button().key("name").width(200).height(34)
                                                        .focusable().autoFocus(trig.get())
                                                        .on(EventMask.FOCUSED, () -> nameFocused = true)
                                                        .on(EventMask.DEFOCUSED, () -> nameFocused = false),
                                                El.button().key("email").width(200).height(34)
                                                        .focusable()))),
                                El.scope("modal-slot", () -> modal.get()
                                        ? FocusGroupScope.provide(2, () ->
                                                El.button().key("ok").width(120).height(34)
                                                        .focusable().autoFocus(1)
                                                        .on(EventMask.FOCUSED, () -> okFocused = true)
                                                        .on(EventMask.DEFOCUSED, () -> okFocused = false))
                                        : El.box().key("empty"))));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(3); }

        // 1) form mounted: group 1 active, first field auto-focused
        check(FocusGroupScope.activeGroup() == 1, "group 1 active on mount");
        check(nameFocused, "name field must receive initial autoFocus");
        check(host.node("name").getInt(PropId.FOCUS_GROUP, -1) == 1, "name joins group 1");
        check(host.node("name").getInt(PropId.FOCUS_DEFAULT, -1) == 1, "group 1 bound as input");

        // 2) open modal: group 2 takes over input, page unbound, ok focused
        modal.set(true);
        submit(host.frame(null));
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(3); }
        check(FocusGroupScope.activeGroup() == 2, "modal group 2 active");
        check(okFocused, "modal ok must receive autoFocus");
        check(host.node("ok").getInt(PropId.FOCUS_GROUP, -1) == 2, "ok joins group 2");
        check(host.node("name").getInt(PropId.FOCUS_DEFAULT, -1) == 0,
                "page group unbound while modal owns input (no key bleed)");

        // 3) dismiss modal: group 2 recycled, page reclaims input + focus
        modal.set(false);
        trig.set(2);                       // re-request focus on the page field
        submit(host.frame(null));
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(3); }
        check(host.node("ok") == null, "modal unmounted");
        check(FocusGroupScope.activeGroup() == 1, "page group 1 reclaims input");
        check(host.node("name").getInt(PropId.FOCUS_DEFAULT, -1) == 1, "group 1 rebound");
        check(nameFocused, "page field focused again after modal dismiss");

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: KeypadFocusExample (autoFocus form, modal group "
                + "isolation + page focus restore, FOCUSED/DEFOCUSED feedback)");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void pump(Host host, ByteBuffer eventBuf) {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        submit(host.frame(rs));
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }
}
