package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;
import io.lvjb.ui.Theme;
import io.lvjb.ui.ThemeScope;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: review r4 architecture — implicit theme context (ThemeScope /
 * CompositionLocal, the MaterialTheme / @Environment analog).
 *
 * One tree expresses "dark sidebar, light main content": the sidebar is
 * wrapped in ThemeScope.provide(Theme.DARK, ...), the main panel keeps the
 * default LIGHT. Each panel is a scope component that reads
 * ThemeScope.current() — descendant scopes inherit the provided value.
 * A toggle re-themes the main panel dynamically without touching the
 * sidebar.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class ThemeScopeExample {

    /** A panel component styled by the implicit theme of its subtree. */
    private static El panel(String title) {
        return El.scope(() -> {
            Theme t = ThemeScope.current();
            return El.box().width(140).height(200).bgColor(t.bg).padAll(8)
                    .children(El.label().text(title).textColor(t.text));
        });
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "themescope");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<Boolean> darkMain = State.of(false);
        Host host = new Host(store, dispatcher, () ->
                El.box().width(320).height(240).bgColor(0xFFF2F2F7).padAll(8)
                        .children(
                                ThemeScope.provide(Theme.DARK, () -> panel("Side")),
                                ThemeScope.provide(darkMain.get() ? Theme.DARK : Theme.LIGHT,
                                        () -> panel("Main"))));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        submit(host.frame(null));

        Node side = host.rootNode().children().get(0);
        Node main = host.rootNode().children().get(1);
        expectBg(side, Theme.DARK.bg, "sidebar must be dark");
        expectBg(main, Theme.LIGHT.bg, "main must default to light");
        expectText(side, Theme.DARK.text, "sidebar label inherits dark text");
        expectText(main, Theme.LIGHT.text, "main label inherits light text");

        // re-theme ONLY the main panel; sidebar stays dark
        darkMain.set(true);
        submit(host.frame(null));
        expectBg(side, Theme.DARK.bg, "sidebar unaffected by main re-theme");
        expectBg(main, Theme.DARK.bg, "main re-themed to dark");

        darkMain.set(false);
        submit(host.frame(null));
        expectBg(main, Theme.LIGHT.bg, "main back to light");

        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: ThemeScopeExample (local dark sidebar + light main, "
                + "scope inheritance, dynamic re-theme)");
    }

    private static void expectBg(Node n, int argb, String msg) {
        Object v = n.get(PropId.BG_COLOR);
        int got = v instanceof Color ? ((Color) v).argb : -1;
        if (got != argb) throw new AssertionError(msg + ": expected "
                + Integer.toHexString(argb) + ", got " + Integer.toHexString(got));
    }

    private static void expectText(Node panel, int argb, String msg) {
        Node label = panel.children().get(0);
        Object v = label.get(PropId.TEXT_COLOR);
        int got = v instanceof Color ? ((Color) v).argb : -1;
        if (got != argb) throw new AssertionError(msg + ": expected "
                + Integer.toHexString(argb) + ", got " + Integer.toHexString(got));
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
