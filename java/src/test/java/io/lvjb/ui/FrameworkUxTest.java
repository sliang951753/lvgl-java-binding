package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Plan Framework UX Enhancements (Batch F1-F3):
 * KB_TARGET_FOCUSED, first-class TYPE_FONT_METRICS dispatch, hover/cursor props,
 * and draggable VirtualKeyboard.
 */
class FrameworkUxTest {

    @Test void kbTargetFocusedSetsSentinelMinusOne() {
        El kb = El.keyboard().kbTargetFocused();
        assertEquals(PropId.KB_TARGET_FOCUSED, kb.props.get(PropId.KB_TARGET));
        assertEquals(-1, PropId.KB_TARGET_FOCUSED);
        VirtualKeyboard vk = new VirtualKeyboard();
        El rendered = vk.renderFocused(600, 200);
        assertEquals(PropId.KB_TARGET_FOCUSED, rendered.props.get(PropId.KB_TARGET));
    }

    @Test void fontMetricsDispatchesFirstClassThroughHostAndEventDispatcher() {
        StateStore store = new StateStore();
        EventDispatcher disp = new EventDispatcher();
        store.setDispatcher(disp);
        int[] got = {0, 0};
        final io.lvjb.runtime.Node[] reRef = {null};
        Host host = new Host(store, disp, () -> El.richEdit()
                .fontMetrics(18)
                .ref(n -> reRef[0] = n)
                .onFontMetrics((adv, lh) -> { got[0] = adv; got[1] = lh; }));
        host.frame(null);
        assertNotNull(reRef[0]);
        int nid = reRef[0].id();

        // Synthesize TYPE_FONT_METRICS record (recordType=11, code=18, nodeId=nid, payload0=11, payload1=25)
        ByteBuffer b = ByteBuffer.allocateDirect(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_FONT_METRICS).putShort((short) 18)
         .putInt(nid).putInt(0).putInt(11).putInt(25).putLong(100L);
        EventRecord[] recs = EventRecord.decode(b, 1);
        host.frame(recs);
        assertEquals(11, got[0], "advance should be delivered to onFontMetrics");
        assertEquals(25, got[1], "lineHeight should be delivered to onFontMetrics");
        host.dispose();
    }

    @Test void currentLineBgAndCursorShapeAndHoverPropsAppendOnly() {
        assertEquals(182, PropId.CURRENT_LINE_BG);
        assertEquals(183, PropId.CURSOR_SHAPE);
        El re = El.richEdit().currentLineBg(0x16FFFFFF).cursor(CursorShape.TEXT);
        assertEquals(0x16FFFFFF, re.props.get(PropId.CURRENT_LINE_BG));
        assertEquals(CursorShape.TEXT, re.props.get(PropId.CURSOR_SHAPE));
        El btn = El.button().hoveredBgColor(0xFF333333).hoveredTextColor(0xFFFFFFFF)
                .hoveredBorderColor(0xFF60CDFF).cursor(CursorShape.POINTER);
        assertEquals(CursorShape.POINTER, btn.props.get(PropId.CURSOR_SHAPE));
        assertNotNull(btn.props.get(PropId.STYLE_EXT));
    }

    @Test void virtualKeyboardRenderDraggableUsesFocusedTargetAndClampsPos() {
        VirtualKeyboard vk = new VirtualKeyboard();
        vk.posX.set(9999);
        vk.posY.set(-50);
        El card = vk.renderDraggable(1280, 800, 700, 210, 48, 760,
                PropId.KB_TARGET_FOCUSED, 0xFF2B2B2B, 0xFF242424, 0xFF454545, 0xFFA1A1A1, null);
        assertEquals(576, ((Number) card.props.get(PropId.X)).intValue()); // 1280 - 700 - 4
        assertEquals(48, ((Number) card.props.get(PropId.Y)).intValue());  // clamped to minY
        assertEquals(3, card.children.size()); // dragBar, closeBtn, keyboard
        assertEquals(CursorShape.MOVE, card.children.get(0).props.get(PropId.CURSOR_SHAPE));
        assertEquals(PropId.KB_TARGET_FOCUSED, card.children.get(2).props.get(PropId.KB_TARGET));
    }

    @Test void virtualKeyboardCapsMaxWidthAndHeightOnUltrawideScreens() {
        VirtualKeyboard vk = new VirtualKeyboard();
        El kb = vk.renderFocused(2560, 400);
        assertEquals(VirtualKeyboard.MAX_DOCK_W, ((Number) kb.props.get(PropId.WIDTH)).intValue());
        assertEquals(VirtualKeyboard.MAX_DOCK_H, ((Number) kb.props.get(PropId.HEIGHT)).intValue());
        El drag = vk.renderDraggable(2560, 1440, 2000, 400, 48, 1400,
                PropId.KB_TARGET_FOCUSED, 0xFF2B2B2B, 0xFF242424, 0xFF454545, 0xFFA1A1A1, null);
        assertEquals(VirtualKeyboard.MAX_DOCK_W, ((Number) drag.props.get(PropId.WIDTH)).intValue());
        assertEquals(VirtualKeyboard.MAX_DOCK_H, ((Number) drag.children.get(2).props.get(PropId.HEIGHT)).intValue());
    }
}
