package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Effects;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: review r4 architecture — lifecycle side effects (Effects /
 * the Compose LaunchedEffect + DisposableEffect analogs).
 *
 * A reusable scope component declares a disposableEffect (setup at commit,
 * cleanup on leave) and a launchedEffect (runs once on enter). Toggling the
 * component out disposes its effect; toggling back re-runs setup. The
 * counters prove the lifecycle is automatic — no manual cleanup code.
 *
 * Run headless: needs build/cm/liblvjb_native.so.
 */
public final class EffectsExample {
    private static final int[] setup = {0};
    private static final int[] cleanup = {0};
    private static final int[] launched = {0};

    private static El widget() {
        return El.scope(() -> {
            Effects.launchedEffect(() -> launched[0]++);
            Effects.disposableEffect("listener", () -> {
                setup[0]++;                          // e.g. register a listener
                return () -> cleanup[0]++;           // e.g. unregister it
            });
            return El.label().text("component");
        });
    }

    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "effects");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<Boolean> show = State.of(true);
        Host host = new Host(store, dispatcher, () ->
                El.box().width(320).height(240).bgColor(0xFFF2F2F7).padAll(8)
                        .children(show.get() ? widget() : El.box()));

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        submit(host.frame(null));
        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        submit(host.frame(null));
        check(setup[0] == 1 && cleanup[0] == 0 && launched[0] == 1, "enter: setup + launched");

        // a re-render with the same keys must NOT re-run the effects
        submit(host.frame(null));
        check(setup[0] == 1 && launched[0] == 1, "stable re-render: no re-run");

        // unmount the component -> cleanup runs
        show.set(false);
        submit(host.frame(null));
        check(cleanup[0] == 1, "leave: cleanup");

        // remount -> setup + launched run again (fresh component)
        show.set(true);
        submit(host.frame(null));
        check(setup[0] == 2 && launched[0] == 2 && cleanup[0] == 1, "remount: fresh effects");

        for (int i = 0; i < 10; i++) { pump(host, eventBuf); Thread.sleep(5); }
        NativeBridge.stop();
        System.out.println("EXAMPLE OK: EffectsExample (disposable + launched, "
                + "setup/cleanup on enter/leave, no re-run on stable re-render)");
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg + " (setup=" + setup[0]
                + " cleanup=" + cleanup[0] + " launched=" + launched[0] + ")");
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
