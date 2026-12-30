package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.KeyCode;
import io.lvjb.ui.State;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: RichEdit B3 (lesson 144) — physical-keyboard input surface.
 *
 * Plan A: Java owns the edit buffer (a State&lt;String&gt;); the RichEdit (SPAN
 * widget) is a focusable input target. El.onKey receives LV_EVENT_KEY codes
 * (payload0) from a keypad indev — printable chars append, BACKSPACE deletes,
 * ENTER adds a newline. Navigation keys are delivered too (cursor handling is
 * B4). Modifiers (ctrl/alt) + IME are out of scope for B3.
 *
 * The edit loop is exercised headlessly with synthetic KEY records through the
 * Host; with -Drichedit.input.hold=1 on the SDL port a real physical keyboard
 * drives the same onKey path.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes:build/example-classes \
 *      io.lvjb.examples.RichEditInputExample
 */
public final class RichEditInputExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(480, 240, "lvjb-richedit-input");

        String dir = System.getProperty("lvjb.maple.dir", "assets/fonts");
        FontRegistry fonts = new FontRegistry();
        fonts.register("mono", dir + "/MapleMono-Regular.ttf")
             .register("mono-bold", dir + "/MapleMono-Bold.ttf")
             .register("mono-italic", dir + "/MapleMono-Italic.ttf")
             .register("mono-bolditalic", dir + "/MapleMono-BoldItalic.ttf");
        ByteBuffer cfg = fonts.collectDiff();
        if (cfg != null) RuntimePump.submit(cfg);

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        State<String> text = State.of("");

        Host host = new Host(store, dispatcher, () ->
                El.box().width(480).height(240).bgColor(0xFF1E1E2E).padAll(12)
                        .children(
                                El.label().x(0).y(0).text("RichEdit input - type to edit (KEY events)")
                                        .textColor(0xFFCDD6F4),
                                El.richEdit().x(0).y(30).width(440).height(170)
                                        .fontFamily("mono")
                                        .spans(io.lvjb.runtime.Display.spans(
                                                new String[]{ text.get().isEmpty() ? " " : text.get() },
                                                new int[]{ 0xFFA6E3A1 }, new int[]{ 18 }, new int[]{ 0 }))
                                        .focusable()
                                        .onKey(k -> {
                                            String t = text.get();
                                            if (k == KeyCode.BACKSPACE) {
                                                if (!t.isEmpty()) text.set(t.substring(0, t.length() - 1));
                                            } else if (k == KeyCode.ENTER) {
                                                text.set(t + "\n");
                                            } else if (k >= 32 && k < 127) {
                                                text.set(t + (char) k);
                                            }
                                        })));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);

        submit(host.frame(null));                       // frame 0: mount
        Node re = host.rootNode().children().get(1);
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(10); }
        submit(host.frame(null));                       // drain layout/echo

        // type "Hi" via synthetic KEY records through the Host (submit each diff!)
        ByteBuffer d1 = host.frame(new EventRecord[]{ keyRecord(re.id(), 'H') });
        if (d1 == null) throw new AssertionError("edit must emit a SPANS update diff (submit it!)");
        submit(d1);
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), 'i') }));
        if (!text.get().equals("Hi")) throw new AssertionError("expected 'Hi', got '" + text.get() + "'");
        // BACKSPACE deletes the last char
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.BACKSPACE) }));
        if (!text.get().equals("H")) throw new AssertionError("expected 'H', got '" + text.get() + "'");
        // ENTER adds a newline
        submit(host.frame(new EventRecord[]{ keyRecord(re.id(), KeyCode.ENTER) }));
        if (!text.get().equals("H\n")) throw new AssertionError("expected 'H\\n', got '" + text.get() + "'");
        submit(host.frame(null));
        for (int i = 0; i < 20; i++) { pump(host, eventBuf); Thread.sleep(10); }

        if (System.getProperty("richedit.input.hold") != null) {
            // SDL: a real physical keyboard drives the same onKey path
            for (int i = 0; i < 100000; i++) { pump(host, eventBuf); Thread.sleep(16); }
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: RichEditInputExample (KEY-driven edit: type/backspace/enter via onKey)");
    }

    private static void pump(Host host, ByteBuffer eventBuf) {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        submit(host.frame(rs));
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }

    private static EventRecord keyRecord(int nodeId, int key) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.KEY)
         .putInt(nodeId).putInt(1).putInt(key).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }
}