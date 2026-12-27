package io.lvjb.ui;

import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/** P2 ergonomics tests: conditional null/El.when children, El.freeze templates,
 *  typed widget factories, and two-way State bindings. */
class FrameworkReviewP2Test {

    private static EventRecord rec(int type, int code, int nodeId, int p0) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) type).putShort((short) code)
         .putInt(nodeId).putInt(1).putInt(p0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    @Test void nullAndWhenChildrenOmitDummyNodes() {
        State<Boolean> show = State.of(false);
        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () ->
                El.column().children(
                        El.label().text("header"),
                        El.when(show.get(), () -> El.label().text("details")),
                        null));

        host.frame();
        assertEquals(2, store.nodeCount(), "column + header only (no dummy box)");

        show.set(true);
        host.frame();
        assertEquals(3, store.nodeCount(), "column + header + details");

        show.set(false);
        host.frame();
        assertEquals(2, store.nodeCount(), "details unmounted cleanly");
    }

    @Test void freezeAllowsSafeTemplateReuseAcrossParents() {
        El badge = El.label().textColor(0xFFFFFFFF).freeze();
        El tree = El.column().children(
                El.row().children(badge.text("A")),
                El.row().children(badge.text("B")));

        StateStore store = new StateStore();
        Host host = new Host(store, new EventDispatcher(), () -> tree);
        host.frame();
        assertEquals("A", host.rootNode().children().get(0).children().get(0).get(PropId.TEXT));
        assertEquals("B", host.rootNode().children().get(1).children().get(0).get(PropId.TEXT));
    }

    @Test void typedFactoriesAndStateBindings() {
        assertEquals(WidgetType.CHECKBOX.wire, El.checkbox().type);
        assertEquals(WidgetType.SWITCH.wire, El.switchBox().type);
        assertEquals(WidgetType.TABVIEW.wire, El.tabView().type);
        assertEquals(WidgetType.CHART.wire, El.chart().type);
        assertEquals(WidgetType.DROPDOWN.wire, El.dropdown().type);
        assertEquals(WidgetType.TEXTAREA.wire, El.textArea().type);

        State<Integer> vol = State.of(25);
        State<Boolean> mute = State.of(false);
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        Host host = new Host(store, disp, () ->
                El.column().children(
                        El.slider(vol).key("s"),
                        El.checkbox(mute).key("c")));

        host.frame();
        int sliderId = host.node("s").id();
        int cbId = host.node("c").id();
        assertEquals(25, (int) host.node("s").get(PropId.VALUE));
        assertEquals(0, (int) host.node("c").get(PropId.CHECKED));

        // Simulate native slider drag -> C1 sync + State updated -> zero echo batch
        EventRecord drag = rec(EventRecord.TYPE_VALUE, LvEventCode.VALUE_CHANGED, sliderId, 70);
        assertNull(host.frame(new EventRecord[]{ drag }));
        assertEquals(70, vol.get());

        // Simulate native checkbox check -> C1 sync + State updated -> zero echo batch
        EventRecord chk = rec(EventRecord.TYPE_INPUT, LvEventCode.CHECKED, cbId, 0);
        assertNull(host.frame(new EventRecord[]{ chk }));
        assertTrue(mute.get());
    }

    @Test
    void viewportResizeUpdatesHostStateAndRecomposes() {
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        final Host[] ref = new Host[1];
        Host host = new Host(store, disp, () -> {
            int w = ref[0] != null ? ref[0].viewportWidth().get() : 0;
            int h = ref[0] != null ? ref[0].viewportHeight().get() : 0;
            return El.label().key("sz").text(w + "x" + h);
        });
        ref[0] = host;
        host.frame();
        assertEquals("0x0", host.node("sz").get(PropId.TEXT));

        // Simulate display LV_EVENT_RESOLUTION_CHANGED (TYPE_SIZE on nodeId=0)
        EventRecord resize = new EventRecord(EventRecord.TYPE_SIZE, LvEventCode.SIZE_CHANGED,
                io.lvjb.runtime.Node.SCREEN, 1280, 720, 0);
        assertNotNull(host.frame(new EventRecord[]{ resize }));
        assertEquals(1280, host.viewportWidth().get());
        assertEquals(720, host.viewportHeight().get());
        assertEquals("1280x720", host.node("sz").get(PropId.TEXT));
    }
}
