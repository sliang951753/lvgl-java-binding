package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Effects;
import io.lvjb.ui.Host;
import io.lvjb.ui.Navigator;
import io.lvjb.ui.Remember;
import io.lvjb.ui.State;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Feature: Plan v2 Phase 1 Batch 1.2 — declarative Navigator stack.
 *
 * A keepAlive "home" page owns a Remember counter; its "Open detail" button
 * calls Navigator.current().push(...) (CompositionLocal transmission — no
 * callback threading). The detail page's "Back" button calls
 * Navigator.current().pop(). Popping unmounts the detail scope and runs its
 * DisposableEffect cleanup (LIFO); the keepAlive home stays mounted (HIDDEN)
 * so its counter survives the round trip.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class NavigatorExample {

    private static final List<String> lifecycle = new ArrayList<>();

    private static El homePage() {
        Navigator nav = Navigator.current();   // captured during render (provide active)
        State<Integer> count = Remember.remember(() -> State.of(0));
        Effects.disposableEffect(() -> { lifecycle.add("home+"); return () -> lifecycle.add("home-"); });
        return El.box().key("homePage").width(320).height(240).bgColor(0xFFF2F2F7).padAll(10)
                .children(
                        El.label().key("homeTitle").text("Home count=" + count.get()),
                        El.button().key("incBtn").width(80).height(30)
                                .onClicked(() -> count.set(count.get() + 1))
                                .children(El.label().text("+1")),
                        El.button().key("openDetail").width(120).height(30)
                                .onClicked(() -> nav.push(
                                        Navigator.route("detail", NavigatorExample::detailPage)))
                                .children(El.label().text("Open detail")));
    }

    private static El detailPage() {
        Navigator nav = Navigator.current();
        Effects.disposableEffect(() -> { lifecycle.add("detail+"); return () -> lifecycle.add("detail-"); });
        return El.box().key("detailPage").width(320).height(240).bgColor(0xFFFFFFFF).padAll(10)
                .children(
                        El.label().key("detailTitle").text("Detail page"),
                        El.button().key("backBtn").width(80).height(30)
                                .onClicked(() -> nav.pop())
                                .children(El.label().text("Back")));
    }

    private static El settingsPage() {
        Effects.disposableEffect(() -> { lifecycle.add("settings+"); return () -> lifecycle.add("settings-"); });
        return El.box().key("settingsPage").width(320).height(240).bgColor(0xFFFFFFFF).padAll(10)
                .children(El.label().key("settingsTitle").text("Settings page"));
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "navigator");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        Navigator nav = new Navigator(Navigator.route("home", NavigatorExample::homePage, true));
        Host host = new Host(store, dispatcher, nav::render);
        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));                       // mount home
        for (int i = 0; i < 8; i++) { pump(host, eventBuf); Thread.sleep(3); }

        present(host, "homeTitle", true);
        present(host, "detailTitle", false);
        if (!lifecycle.contains("home+")) throw new AssertionError("home effect must run");

        // increment the keepAlive home counter twice
        click(host, host.node("incBtn"));
        click(host, host.node("incBtn"));
        submit(host.frame(null));
        text(host, "homeTitle", "Home count=2");

        // navigate via Navigator.current() from a button handler
        click(host, host.node("openDetail"));
        submit(host.frame(null));
        present(host, "detailTitle", true);
        present(host, "homeTitle", true);               // keepAlive home stays mounted
        if (nav.size() != 2 || !nav.canPop()) throw new AssertionError("push must deepen stack");
        if (!lifecycle.contains("detail+")) throw new AssertionError("detail effect must run");

        // pop via Navigator.current(); detail scope unmounts + cleanup runs
        click(host, host.node("backBtn"));
        submit(host.frame(null));
        present(host, "detailTitle", false);
        present(host, "homeTitle", true);
        if (!lifecycle.contains("detail-")) throw new AssertionError("pop must run detail cleanup");
        text(host, "homeTitle", "Home count=2", "keepAlive Remember must survive the round trip");
        if (nav.size() != 1 || nav.canPop()) throw new AssertionError("pop must restore root");

        // replace: push detail again, then replace the top (stack depth unchanged)
        click(host, host.node("openDetail"));
        submit(host.frame(null));
        nav.replace(Navigator.route("settings", NavigatorExample::settingsPage));
        submit(host.frame(null));
        present(host, "settingsTitle", true);
        present(host, "detailTitle", false);
        if (nav.size() != 2) throw new AssertionError("replace must not grow the stack");
        if (!lifecycle.contains("settings+")) throw new AssertionError("replace must mount new top");

        // popToRoot: clear back to the keepAlive home in one step
        nav.popToRoot();
        submit(host.frame(null));
        present(host, "settingsTitle", false);
        present(host, "homeTitle", true);
        if (nav.size() != 1 || nav.canPop()) throw new AssertionError("popToRoot must restore root");
        if (!lifecycle.contains("settings-")) throw new AssertionError("popToRoot must clean up");
        text(host, "homeTitle", "Home count=2", "keepAlive must survive popToRoot");

        for (int i = 0; i < 8; i++) { pump(host, eventBuf); Thread.sleep(3); }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: NavigatorExample (push/pop/replace/popToRoot via "
                + "current(), keepAlive state preserved, DisposableEffect cleanup on leave)");
    }

    private static void present(Host host, String key, boolean want) {
        Node n = host.node(key);
        if ((n != null) != want)
            throw new AssertionError(key + " presence: want " + want + ", got " + (n != null));
    }

    private static void text(Host host, String key, String want) {
        text(host, key, want, "label text");
    }

    private static void text(Host host, String key, String want, String msg) {
        Object got = host.node(key).get(PropId.TEXT);
        if (!want.equals(got)) throw new AssertionError(msg + ": want " + want + ", got " + got);
    }

    private static void click(Host host, Node button) {
        submit(host.frame(new EventRecord[]{ clickRecord(button.id()) }));
    }

    private static void pump(Host host, ByteBuffer eventBuf) {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        submit(host.frame(rs));
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }

    private static EventRecord clickRecord(int nodeId) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.CLICKED)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }
}
