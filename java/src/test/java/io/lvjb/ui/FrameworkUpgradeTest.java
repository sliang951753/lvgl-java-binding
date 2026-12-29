package io.lvjb.ui;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.DrawScope;
import io.lvjb.ui.draw.Stroke;
import io.lvjb.ui.draw.TextStyle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class FrameworkUpgradeTest {

    private final List<Host> hosts = new ArrayList<>();

    private Host host(StateStore s, EventDispatcher d, Supplier<El> fn) {
        Host h = new Host(s, d, fn);
        hosts.add(h);
        return h;
    }

    @AfterEach
    void tearDown() {
        // Dispose every host so focus-group DisposableEffect cleanups run; a
        // standalone textField is focusable and would otherwise leak ACTIVE.
        for (Host h : hosts) h.dispose();
        hosts.clear();
    }

    @Test
    void layoutContainersDefaultNonClickableUnlessPointerHandlerAdded() {
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        Host host = host(store, disp, () -> El.column().key("root").children(
                El.row().key("plainRow"),
                El.row().key("clickRow").onClicked(() -> {}),
                El.column().key("explicitRow").clickable(true)
        ));
        host.frame();
        assertEquals(Integer.valueOf(0), host.node("plainRow").get(PropId.CLICKABLE));
        assertEquals(Integer.valueOf(1), host.node("clickRow").get(PropId.CLICKABLE));
        assertEquals(Integer.valueOf(1), host.node("explicitRow").get(PropId.CLICKABLE));
    }

    @Test
    void widgetTransformsAndNonClobberingSlideTimeline() {
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        Host host = host(store, disp, () -> El.box().key("card")
                .x(100).y(200)
                .translate(10, -20)
                .rotate(45.5f)
                .scale(1.5f, 2.0f)
                .pivot(50, 50)
                .enterAnimation(AnimTimeline.fadeSlideY(-12, 160)));
        host.frame();
        Node n = host.node("card");
        assertEquals(Integer.valueOf(100), n.get(PropId.X));
        assertEquals(Integer.valueOf(200), n.get(PropId.Y));
        assertEquals(Integer.valueOf(10), n.get(PropId.TRANSLATE_X));
        assertEquals(Integer.valueOf(-20), n.get(PropId.TRANSLATE_Y));
        assertEquals(Integer.valueOf(455), n.get(PropId.TRANSFORM_ROTATION));
        assertEquals(Integer.valueOf(384), n.get(PropId.TRANSFORM_SCALE_X));
        assertEquals(Integer.valueOf(512), n.get(PropId.TRANSFORM_SCALE_Y));
        assertEquals(Integer.valueOf(50), n.get(PropId.TRANSFORM_PIVOT_X));
        assertEquals(Integer.valueOf(50), n.get(PropId.TRANSFORM_PIVOT_Y));
        // AnimTimeline.fadeSlideY should target PropId.TRANSLATE_Y (162), not PropId.Y (2)
        byte[] tl = (byte[]) n.get(PropId.ANIM_TIMELINE);
        assertNotNull(tl);
        ByteBuffer bb = ByteBuffer.wrap(tl).order(ByteOrder.LITTLE_ENDIAN);
        // Header is 12B (ver u8, flags u8, repeat u16, delay u32, count u16, pad u16), each entry is 20B
        int prop2 = bb.getShort(12 + 20 + 4) & 0xFFFF;
        assertEquals(PropId.TRANSLATE_Y, prop2);
    }

    @Test
    void textFieldTwoWayBindingWithC1SyncZeroEcho() {
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        State<String> text = State.of("Hello");
        Host host = host(store, disp, () -> El.textField(text).key("tf"));
        host.setTextReader(id -> "Hello 世界");
        host.frame();
        Node tf = host.node("tf");
        assertEquals("Hello", tf.get(PropId.TEXT));
        assertEquals(Integer.valueOf(1), tf.get(PropId.ONE_LINE));

        // Simulate native TEXTAREA VALUE_CHANGED: C1 sync adopts "Hello 世界",
        // State updates to "Hello 世界", and re-render produces ZERO echo batch.
        EventRecord ev = new EventRecord(EventRecord.TYPE_VALUE, LvEventCode.VALUE_CHANGED,
                tf.id(), 0, 0, 10);
        ByteBuffer batch = host.frame(new EventRecord[]{ ev });
        assertEquals("Hello 世界", text.get());
        assertEquals("Hello 世界", tf.get(PropId.TEXT));
        assertNull(batch, "Accepted text edit should not echo a redundant UPDATE batch");
    }

    @Test
    void drawScopeStatelessDashPatternBlendAndTtfText() {
        DisplayList.Builder b = DisplayList.builder();
        DrawScope g = new DrawScope(b, new DrawScope.Size(400, 300));
        g.drawLine(0, 0, 100, 0, new Stroke(2, 0xFF000000).dash(6, 4));
        // Second solid stroke must automatically emit strokeExt(0) to clear dash
        g.drawLine(0, 10, 100, 10, new Stroke(2, 0xFF000000));
        g.withBlendMode(5, () -> g.fillRect(10, 20, 40, 40,
                Brush.pattern(Brush.Pattern.DIAG_DOWN, 2, 0xFF000000, 0x00000000)));
        g.withTransform(t -> t.rotate(30, 50, 50),
                () -> g.drawText("测试 Text", 50, 50, TextStyle.ttf(48, 0xFF112233, "sans", "cjk").bold()));
        DisplayList dl = b.build();
        assertTrue(dl.bytes().length > 20);
        assertTrue(b.commandCount() >= 10);
    }

    @Test
    void popoverAnchoringAndLocalPointerProp() {
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        final Node[] anchorRef = new Node[1];
        State<Boolean> open = State.of(false);
        Host host = host(store, disp, () -> El.stack().key("root").children(
                El.button().key("btn").ref(n -> anchorRef[0] = n).pointerLocal(true),
                open.get() ? El.popover(true, anchorRef[0], LvAlign.OUT_BOTTOM_LEFT, 0, 4,
                        () -> open.set(false),
                        () -> El.column().key("pop").size(160, 120)).key("popScrim") : null
        ));
        host.frame();
        assertNotNull(anchorRef[0]);
        assertEquals(Integer.valueOf(1), host.node("btn").get(PropId.POINTER_LOCAL));
        assertNull(host.node("pop"));

        open.set(true);
        host.frame();
        Node pop = host.node("pop");
        assertNotNull(pop);
        assertEquals(Integer.valueOf(1), pop.get(PropId.FLOATING));
        byte[] alignBlob = (byte[]) pop.get(PropId.ALIGN_TO);
        assertNotNull(alignBlob);
        assertEquals(16, alignBlob.length);
        ByteBuffer bb = ByteBuffer.wrap(alignBlob).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(anchorRef[0].id(), bb.getInt(0));
        assertEquals(LvAlign.OUT_BOTTOM_LEFT, bb.get(4) & 0xFF);
        assertEquals(1, bb.get(5) & 0xFF);
        assertEquals(4, bb.getInt(12));
    }
}
