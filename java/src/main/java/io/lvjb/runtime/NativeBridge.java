package io.lvjb.runtime;

import java.nio.ByteBuffer;

/**
 * Thin JNI surface. Deliberately tiny: state lives in Java, rendering in C.
 * Native implementation lands in M3.
 */
public final class NativeBridge {
    private NativeBridge() {}

    /** Apply one declarative state batch (direct ByteBuffer, LE). */
    public static native int applyBatch(ByteBuffer batch);

    /**
     * Poll pending native events into {@code out} (direct ByteBuffer).
     * Returns number of event records written. Polled-first design avoids
     * cross-thread JNIEnv upcalls.
     */
    public static native int pollEvents(ByteBuffer out);

    /** Start the native render loop (port-owned thread). */
    public static native void start(int width, int height, String title);

    /** Stop and tear down. */
    public static native void stop();

    public static void loadLibrary() {
        System.loadLibrary("lvjb_native");
    }
}