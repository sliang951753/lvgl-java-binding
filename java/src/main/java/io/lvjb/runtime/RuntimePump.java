package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The state-thread pump: poll native events -> dispatch to listeners
 * (which mutate state) -> collect diff -> submit batch. One iteration per
 * tick; app owns the loop cadence (java.base only, no executors imposed).
 *
 * Buffer contract with JNI: direct buffers expose no position/limit to
 * native code, so each batch is size-sliced into an exact-capacity direct
 * buffer before applyBatch. Allocation happens only when a diff exists.
 */
public final class RuntimePump {
    private final StateStore store;
    private final EventDispatcher dispatcher;
    private final ByteBuffer eventBuf;

    public RuntimePump(StateStore store, EventDispatcher dispatcher, int eventBufRecords) {
        this.store = store;
        this.dispatcher = dispatcher;
        this.eventBuf = ByteBuffer.allocateDirect(eventBufRecords * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
    }

    public StateStore store() { return store; }
    public EventDispatcher dispatcher() { return dispatcher; }

    /**
     * One pump iteration. Returns true if a batch was submitted.
     * Requires the native library loaded and started.
     */
    public boolean tick() {
        int n = NativeBridge.pollEvents(eventBuf);
        if (n > 0) {
            dispatcher.dispatch(EventRecord.decode(eventBuf, n));
        }
        ByteBuffer batch = store.collectDiff();
        if (batch == null) return false;
        submit(batch);
        return true;
    }

    /** Size-slice + submit (also used by tests to capture exact wire bytes). */
    public static void submit(ByteBuffer batch) {
        int len = batch.remaining();
        ByteBuffer exact = ByteBuffer.allocateDirect(len).order(ByteOrder.LITTLE_ENDIAN);
        exact.put(batch);
        exact.flip();
        int rc = NativeBridge.applyBatch(exact);
        if (rc != 0) throw new IllegalStateException("applyBatch failed: " + rc);
    }

    /** Extract exact wire bytes without native calls (unit-test hook). */
    public static byte[] wireBytes(ByteBuffer batch) {
        byte[] out = new byte[batch.remaining()];
        batch.duplicate().get(out);
        return out;
    }
}