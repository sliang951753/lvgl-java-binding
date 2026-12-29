package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Phase 3 Batch 3.2: FocusGroupScope contract — ambient group encoding,
 * reactive FOCUS_DEFAULT activation, modal isolation + restore on unmount, and
 * autoFocus request encoding. Pure Java (Host + Node prop readback).
 */
class FocusGroupTest {

    private Host last;

    private Host host(Supplier<El> fn) {
        last = new Host(new StateStore(), new EventDispatcher(), fn);
        return last;
    }

    @AfterEach
    void tearDown() {
        // FocusGroupScope.ACTIVE/STACK are global static state. Dispose the host so
        // its DisposableEffect cleanups pop the group stack and restore ACTIVE —
        // otherwise a mounted scope leaks into later tests (order-dependent failure).
        if (last != null) { last.dispose(); last = null; }
    }

    @Test
    void focusableJoinsAmbientGroupAndActivates() {
        Host h = host(() -> FocusGroupScope.provide(7,
                () -> El.button().key("b").focusable()));
        h.frame();
        assertEquals(7, h.node("b").getInt(PropId.FOCUS_GROUP, -1));
        assertEquals(1, h.node("b").getInt(PropId.CLICKABLE, -1));
        assertEquals(1, h.node("b").getInt(PropId.FOCUS_DEFAULT, -1));
        assertEquals(7, FocusGroupScope.activeGroup());
    }

    @Test
    void focusableWithoutScopeUsesGroup1ButDoesNotActivate() {
        Host h = host(() -> El.button().key("b").focusable());
        h.frame();
        assertEquals(1, h.node("b").getInt(PropId.FOCUS_GROUP, -1));
        assertEquals(0, FocusGroupScope.activeGroup());
        assertEquals(0, h.node("b").getInt(PropId.FOCUS_DEFAULT, -1));
    }

    @Test
    void autoFocusEncodesRequestTrigger() {
        Host h = host(() -> FocusGroupScope.provide(1,
                () -> El.button().key("b").focusable().autoFocus(42)));
        h.frame();
        assertEquals(42, h.node("b").getInt(PropId.FOCUS_REQUEST, -1));
    }

    @Test
    void modalIsolatesInputThenRestoresPageOnUnmount() {
        State<Boolean> modal = State.of(false);
        Host h = host(() -> El.column(0).key("root").children(
                El.scope("page-slot", () -> FocusGroupScope.provide(1,
                        () -> El.button().key("page").focusable())),
                El.scope("modal-slot", () -> modal.get()
                        ? FocusGroupScope.provide(2,
                                () -> El.button().key("dlg").focusable().autoFocus(1))
                        : El.box().key("empty"))));
        h.frame();
        assertEquals(1, FocusGroupScope.activeGroup());
        assertEquals(1, h.node("page").getInt(PropId.FOCUS_DEFAULT, -1));

        modal.set(true);
        h.frame();
        assertEquals(2, FocusGroupScope.activeGroup());
        assertEquals(2, h.node("dlg").getInt(PropId.FOCUS_GROUP, -1));
        assertEquals(1, h.node("dlg").getInt(PropId.FOCUS_DEFAULT, -1));
        // page group unbound while the modal owns input
        assertEquals(0, h.node("page").getInt(PropId.FOCUS_DEFAULT, -1));

        modal.set(false);
        h.frame();
        assertNull(h.node("dlg"));
        assertEquals(1, FocusGroupScope.activeGroup());
        // page reclaims input after the modal unmounts
        assertEquals(1, h.node("page").getInt(PropId.FOCUS_DEFAULT, -1));
    }
}
