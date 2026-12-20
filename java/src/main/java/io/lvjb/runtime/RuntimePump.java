package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The state-thread pump: poll native events -> dispatch to listeners
 * (which mutate state) -> collect diff -> submit batch. One iteration per
 * tick; app owns the loop cadence (java.base only, no executors imposed).
 *
 * Buffer contract with JNI (H1): applyBatch(buffer, length) takes an
 * explicit byte count, so ONE grow-only direct buffer is reused for all
 * submissions — no per-frame allocation, one copy from the writer.
 */
public final class RuntimePump {
    private final StateStore store;
    private final EventDispatcher dispatcher;
    private final ByteBuffer eventBuf;
    /** H1: reusable submission buffer (state thread only, grow-only). */
    private static ByteBuffer submitBuf = ByteBuffer.allocateDirect(64 * 1024)
            .order(ByteOrder.LITTLE_ENDIAN);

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

    /** Copy into the reusable buffer + submit (also used by examples/tests). */
    public static void submit(ByteBuffer batch) {
        int len = batch.remaining();
        if (submitBuf.capacity() < len) {
            int cap = submitBuf.capacity();
            while (cap < len) cap *= 2;
            submitBuf = ByteBuffer.allocateDirect(cap).order(ByteOrder.LITTLE_ENDIAN);
        }
        submitBuf.clear();
        submitBuf.put(batch);
        int rc = NativeBridge.applyBatch(submitBuf, len);
        if (rc != 0) throw new IllegalStateException("applyBatch failed: " + rc);
    }

    /** Extract exact wire bytes without native calls (unit-test hook). */
    public static byte[] wireBytes(ByteBuffer batch) {
        byte[] out = new byte[batch.remaining()];
        batch.duplicate().get(out);
        return out;
    }
}