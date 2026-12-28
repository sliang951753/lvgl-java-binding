package io.lvjb.ui;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies P2 Jetpack Compose parity additions:
 * - LvjbTestHost declarative test DSL (ComposeTestRule equivalent)
 * - KeyCode + El.onKey / onEscape / onEnter + DialogHost Esc/Enter shortcuts
 */
class ComposeP2Test {

    @Test
    void lvjbTestHostDrivesDeclarativeUiAndAssertions() {
        State<Integer> count = State.of(0);
        State<Integer> sliderVal = State.of(25);
        State<Boolean> checked = State.of(false);

        try (LvjbTestHost ui = LvjbTestHost.create(() -> El.column(8).children(
                El.label().key("lbl").text("Count: " + count.get()),
                El.button().key("inc").onClicked(() -> count.set(count.peek() + 1))
                        .children(El.label().text("+1")),
                El.slider(sliderVal).key("sld"),
                El.checkbox(checked).key("chk")
        ))) {
            ui.onNodeWithKey("lbl").assertExists().assertTextEquals("Count: 0").assertTextContains("0");
            ui.onNodeWithText("+1").assertExists();
            ui.onNodeWithKey("missing").assertDoesNotExist();

            ui.onNodeWithKey("inc").performClick().performClick();
            ui.onNodeWithKey("lbl").assertTextEquals("Count: 2");

            ui.onNodeWithKey("sld").assertValueEquals(25).performValueChange(80).assertValueEquals(80);
            assertEquals(80, sliderVal.peek());

            ui.onNodeWithKey("chk").assertChecked(false).performCheck(true).assertChecked(true);
            assertTrue(checked.peek());

            ui.resize(1280, 720);
            assertEquals(1280, ui.host().viewportWidth().peek());
            assertEquals(720, ui.host().viewportHeight().peek());
        }
    }

    @Test
    void dialogHostHandlesEscDismissAndEnterConfirm() {
        State<Boolean> open = State.of(true);
        AtomicInteger confirms = new AtomicInteger();

        try (LvjbTestHost ui = LvjbTestHost.create(() -> El.stack().fillMaxSize().children(
                DialogHost.show(open.get(), DialogHost.DEFAULT_SCRIM_ARGB, 2,
                        () -> open.set(false),
                        confirms::incrementAndGet,
                        () -> DialogHost.card(320, El.label().key("dlg-msg").text("Save changes?")))
        ))) {
            ui.onNodeWithKey("dlg-msg").assertExists();
            // Scrim is parent of card -> parent of dlg-msg
            io.lvjb.runtime.Node scrim = ui.onNodeWithKey("dlg-msg").node().parent().parent();
            // Send ENTER to confirm
            ui.onNodeWithKey("dlg-msg").node(); // verify still mounted
            ui.host().frame(io.lvjb.runtime.EventRecord.decode(
                    java.nio.ByteBuffer.allocate(io.lvjb.runtime.EventRecord.SIZE)
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            .putShort(0, (short) io.lvjb.runtime.EventRecord.TYPE_INPUT)
                            .putShort(2, (short) io.lvjb.generated.LvEventCode.KEY)
                            .putInt(4, scrim.id())
                            .putInt(12, KeyCode.ENTER), 1));
            assertEquals(1, confirms.get());
            assertTrue(open.peek());

            // Send ESC to dismiss
            ui.host().frame(io.lvjb.runtime.EventRecord.decode(
                    java.nio.ByteBuffer.allocate(io.lvjb.runtime.EventRecord.SIZE)
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            .putShort(0, (short) io.lvjb.runtime.EventRecord.TYPE_INPUT)
                            .putShort(2, (short) io.lvjb.generated.LvEventCode.KEY)
                            .putInt(4, scrim.id())
                            .putInt(12, KeyCode.ESC), 1));
            assertFalse(open.peek());
            ui.onNodeWithKey("dlg-msg").assertDoesNotExist();
        }
    }
}
