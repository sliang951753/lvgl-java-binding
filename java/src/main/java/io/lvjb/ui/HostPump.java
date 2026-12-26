package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Declarative state-thread frame pump (P2.3): ties {@link Host},
 * {@link StateStore}, {@link EventDispatcher}, and {@link NativeBridge}
 * into a single minimal loop driver so apps don't hand-roll the direct
 * event buffer, {@code EventRecord.decode}, and {@code RuntimePump.submit}
 * boilerplate.
 *
 * <pre>{@code
 * NativeBridge.loadLibrary();
 * NativeBridge.start(800, 480, "My App");
 * try (HostPump pump = new HostPump(() -> myApp())) {
 *     while (running) {
 *         pump.tick();
 *     }
 * } finally {
 *     NativeBridge.stop();
 * }
 * }</pre>
 */
public final class HostPump implements AutoCloseable {
    public static final int DEFAULT_EVENT_BUF_RECORDS = 64;

    private final Host host;
    private final StateStore store;
    private final EventDispatcher dispatcher;
    private final ByteBuffer eventBuf;
    private boolean closed;

    public HostPump(Supplier<El> rootFn) {
        this(rootFn, DEFAULT_EVENT_BUF_RECORDS);
    }

    public HostPump(Supplier<El> rootFn, int eventBufRecords) {
        this(new StateStore(), new EventDispatcher(), rootFn, eventBufRecords);
    }

    public HostPump(StateStore store, EventDispatcher dispatcher,
                    Supplier<El> rootFn, int eventBufRecords) {
        this.store = Objects.requireNonNull(store, "store");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.store.setDispatcher(this.dispatcher);
        this.host = new Host(this.store, this.dispatcher, Objects.requireNonNull(rootFn, "rootFn"));
        this.eventBuf = ByteBuffer.allocateDirect(eventBufRecords * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
    }

    public Host host() { return host; }
    public StateStore store() { return store; }
    public EventDispatcher dispatcher() { return dispatcher; }

    /**
     * One declarative frame: poll native events (blocking up to 16ms when
     * idle via JNI), reconcile the {@link Host}, and submit the diff batch
     * if anything changed. Returns true when a batch was submitted.
     */
    public boolean tick() {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] records = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        ByteBuffer batch = host.frame(records);
        if (batch == null) return false;
        RuntimePump.submit(batch);
        return true;
    }

    /** Clean teardown: disposes the {@link Host} (running all
     *  {@link Effects#disposableEffect} cleanups in LIFO order) and flushes
     *  the final DELETE batch if the native bridge is still running. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        host.dispose();
        ByteBuffer teardown = store.collectDiff();
        if (teardown != null) {
            try {
                RuntimePump.submit(teardown);
            } catch (IllegalStateException ignored) {
                // bridge may already be stopped
            }
        }
    }
}
