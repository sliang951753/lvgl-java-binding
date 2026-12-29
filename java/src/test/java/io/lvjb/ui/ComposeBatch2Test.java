package io.lvjb.ui;

import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.Transition;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies P0 Batch 2 Jetpack Compose parity additions:
 * - El.animatedVisibility & El.crossfade (ExitController lifecycle)
 * - DialogHost (scrim dismiss + FocusGroupScope isolation)
 * - SnackbarHost (banner + Controller timed auto-dismiss)
 * - Scaffold layout composition
 */
class ComposeBatch2Test {

    private static EventRecord[] wireEvent(int recordType, int eventCode, int nodeId) {
        ByteBuffer buf = ByteBuffer.allocate(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort(0, (short) recordType);
        buf.putShort(2, (short) eventCode);
        buf.putInt(4, nodeId);
        return EventRecord.decode(buf, 1);
    }

    @Test
    void animatedVisibilityEntersAndDefersExitUntilAnimReady() {
        State<Boolean> visible = State.of(true);
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        Host host = new Host(store, disp, () -> El.box().children(
                El.animatedVisibility(visible.get(), () -> El.box().key("panel").size(100, 40))
        ));

        host.frame();
        Node panel = host.node("panel");
        assertNotNull(panel);
        assertEquals(Transition.PLAYING, panel.getInt(PropId.ANIM_PLAY, -1));
        assertNotNull(panel.getBytes(PropId.ANIM_TIMELINE));
        assertNotNull(panel.getBytes(PropId.TRANSITION));

        // Flip hidden -> ExitController keeps node alive until ANIM_READY
        visible.set(false);
        host.frame();
        assertNull(host.node("panel"), "removed from active reconcile tree");
        assertEquals(0, panel.getInt(PropId.OPA, -1), "exit target OPA=0");
        assertEquals(0, panel.getInt(PropId.CLICKABLE, -1), "non-clickable while exiting");
        assertNotNull(store.get(panel.id()), "node stays alive during exit animation");

        // Native ANIM_READY completes exit and sweeps node
        host.frame(wireEvent(EventRecord.TYPE_ANIM, EventRecord.ANIM_READY, panel.id()));
        assertNull(store.get(panel.id()), "node deleted after ANIM_READY");
    }

    @Test
    void crossfadeOverlapsOutgoingAndIncomingViews() {
        State<String> tab = State.of("A");
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.crossfade(tab.get(), 150, t -> El.label().text("Tab " + t)));

        host.frame();
        Node nodeA = host.node("cf:A");
        assertNotNull(nodeA);
        assertEquals("Tab A", nodeA.getString(PropId.TEXT, ""));

        tab.set("B");
        host.frame();
        Node nodeB = host.node("cf:B");
        assertNotNull(nodeB);
        assertEquals("Tab B", nodeB.getString(PropId.TEXT, ""));
        assertNotNull(store.get(nodeA.id()), "outgoing tab A stays alive to fade out");

        host.frame(wireEvent(EventRecord.TYPE_ANIM, EventRecord.ANIM_READY, nodeA.id()));
        assertNull(store.get(nodeA.id()), "outgoing tab A deleted after ANIM_READY");
        assertNotNull(store.get(nodeB.id()), "incoming tab B remains mounted");
    }

    @Test
    void dialogHostDismissesOnScrimTapAndIsolatesFocusGroup() {
        State<Boolean> open = State.of(false);
        AtomicBoolean dismissed = new AtomicBoolean(false);
        EventDispatcher disp = new EventDispatcher();

        Host host = new Host(new StateStore(), disp, () ->
                FocusGroupScope.provide(1, () -> El.stack().fillMaxSize().children(
                        El.button().focusable(),
                        DialogHost.show(open.get(), DialogHost.DEFAULT_SCRIM_ARGB, 2,
                                () -> dismissed.set(true),
                                () -> DialogHost.card(360, El.label().key("dlg-title").text("Confirm")))
                )));

        host.frame();
        assertEquals(1, FocusGroupScope.activeGroup());
        assertNull(host.node("dlg-title"));

        open.set(true);
        host.frame();
        assertEquals(2, FocusGroupScope.activeGroup(), "modal focus group takes over");
        Node title = host.node("dlg-title");
        assertNotNull(title);

        // Tap scrim (parent of card -> parent of title)
        Node scrim = title.parent().parent();
        disp.dispatch(wireEvent(EventRecord.TYPE_INPUT, LvEventCode.CLICKED, scrim.id()));
        assertTrue(dismissed.get());

        open.set(false);
        host.frame();
        assertEquals(1, FocusGroupScope.activeGroup(), "base focus group restored");
        // Tear down so the base group's DisposableEffect cleanup restores ACTIVE=0;
        // otherwise the still-mounted group 1 leaks into later test classes.
        host.dispose();
    }

    @Test
    void snackbarControllerAutoDismissesAndRespectsNewerMessages() {
        SnackbarHost.Controller ctl = new SnackbarHost.Controller();
        HostPump pump = new HostPump(() -> El.stack().fillMaxSize().children(SnackbarHost.host(ctl)));
        pump.host().frame();
        assertNull(ctl.state().peek());

        long t0 = System.nanoTime();
        ctl.show(pump, "First", 50);
        assertEquals("First", ctl.state().peek().text);

        // Newer message supersedes first before its timer fires
        ctl.show(pump, "Second", 200);
        assertEquals("Second", ctl.state().peek().text);

        // First timer fires at +60ms -> must NOT dismiss "Second"
        pump.drainPostedAt(t0 + 60_000_000L);
        assertNotNull(ctl.state().peek());
        assertEquals("Second", ctl.state().peek().text);

        // Second timer fires at +250ms -> dismisses
        pump.drainPostedAt(t0 + 250_000_000L);
        assertNull(ctl.state().peek());
    }

    @Test
    void scaffoldComposesAllSlotsWithThemeBackground() {
        Host host = new Host(new StateStore(), new EventDispatcher(), () ->
                ThemeScope.provide(Theme.DARK, () -> El.scope(() ->
                        Scaffold.builder()
                                .key("scaf")
                                .topBar(El.box().key("top").height(48))
                                .sideBar(El.box().key("side").width(200))
                                .body(El.label().key("body").text("Main"))
                                .bottomBar(El.box().key("bot").height(32))
                                .snackbar(SnackbarHost.banner("Saved"))
                                .dialog(DialogHost.show(true, () -> {}, () -> DialogHost.card(300,
                                        El.label().key("modal").text("Hi"))))
                                .build()
                )));
        host.frame();

        Node root = host.node("scaf");
        assertNotNull(root);
        assertEquals(Color.of(Theme.DARK.bg), root.get(PropId.BG_COLOR, Color.class));
        assertNotNull(host.node("top"));
        assertNotNull(host.node("side"));
        assertNotNull(host.node("body"));
        assertNotNull(host.node("bot"));
        assertNotNull(host.node("modal"));
    }
}
