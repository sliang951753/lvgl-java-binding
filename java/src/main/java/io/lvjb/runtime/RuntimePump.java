package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The state-thread pump: poll native events -> dispatch to listeners
 * (which mutate state) -> collect diff -> submit batch. One iteration per
 * tick; app owns the loop cadence (java.base only, no executors imposed).
 *
 * Buffer contract with JNI: applyBatch(buffer, length) reads `length`
 * bytes from the buffer's position, and StateStore reuses one grow-only
 * writer — steady-state frames are allocation-free AND copy-free.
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
        store.setDispatcher(dispatcher);   // H1: delete() drops listeners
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

    /** Submit the batch directly — JNI reads from the buffer's position,
     *  so no staging copy is needed (also used by examples/tests). */
    public static void submit(ByteBuffer batch) {
        int len = batch.remaining();
        int rc = NativeBridge.applyBatch(batch, len);
        if (rc != 0) throw new IllegalStateException("applyBatch failed: " + rc);
    }

    /** Extract exact wire bytes without native calls (unit-test hook). */
    public static byte[] wireBytes(ByteBuffer batch) {
        byte[] out = new byte[batch.remaining()];
        batch.duplicate().get(out);
        return out;
    }
}