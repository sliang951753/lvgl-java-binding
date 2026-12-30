package io.lvjb.ui;

import io.lvjb.generated.LvKeyboardMode;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.WidgetType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** B6 (lesson 155): native-keyboard wrapper — visibility/mode State + KEY routing props. */
class VirtualKeyboardTest {
    @Test void renderIsNativeKeyboardRoutedToTarget() {
        VirtualKeyboard kb = new VirtualKeyboard();
        El tree = kb.render(800, 200, 42);
        assertEquals(WidgetType.KEYBOARD.wire, tree.type);          // native lv_keyboard
        assertEquals(42, tree.props.get(PropId.KB_TARGET));          // routes KEY to editor node 42
        assertEquals(LvKeyboardMode.MODE_TEXT_LOWER, tree.props.get(PropId.KB_MODE));
    }

    @Test void modeStateDrivesKbMode() {
        VirtualKeyboard kb = new VirtualKeyboard();
        kb.mode.set(VirtualKeyboard.NUMBER);
        El tree = kb.render(800, 200, 7);
        assertEquals(LvKeyboardMode.MODE_NUMBER, tree.props.get(PropId.KB_MODE));
        kb.mode.set(VirtualKeyboard.SYMBOL);
        assertEquals(LvKeyboardMode.MODE_SPECIAL, kb.render(800, 200, 7).props.get(PropId.KB_MODE));
    }

    @Test void visibilityIsOptionalAndReactive() {
        VirtualKeyboard kb = new VirtualKeyboard();
        assertFalse(kb.visible.get());                 // optional: hidden by default
        kb.visible.set(true);
        assertTrue(kb.visible.get());
        kb.visible.set(false);
        assertFalse(kb.visible.get());
    }

    @Test void layerConstantsMirrorLvgl() {
        assertEquals(LvKeyboardMode.MODE_TEXT_LOWER, VirtualKeyboard.LETTERS);
        assertEquals(LvKeyboardMode.MODE_TEXT_UPPER, VirtualKeyboard.UPPER);
        assertEquals(LvKeyboardMode.MODE_SPECIAL, VirtualKeyboard.SYMBOL);
        assertEquals(LvKeyboardMode.MODE_NUMBER, VirtualKeyboard.NUMBER);
    }
}
