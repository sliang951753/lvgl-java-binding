package io.lvjb.examples;

import io.lvjb.generated.LvVectorStrokeCap;
import io.lvjb.generated.LvVectorStrokeJoin;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: vector display-list rendering through JNI (M4b).
 *
 * Sends a retained triangle display list to a VECTOR node; the C side
 * compiles it once (content-hash cache) and replays via ThorVG on every
 * LVGL draw pass. Then animates rotation by updating ONLY the matrix
 * property — geometry is never re-sent. Headless: rendering happens into
 * the port's framebuffer (verified by C tests), no window needed.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.VectorRenderExample
 */
public final class VectorRenderExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-vector");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 64);

        Node vec = store.create(WidgetType.VECTOR, null);
        vec.set(PropId.X, 100).set(PropId.Y, 60)
           .set(PropId.WIDTH, 120).set(PropId.HEIGHT, 120);

        DisplayList triangle = DisplayList.builder()
                .beginPath(0)
                .moveTo(60, 0).lineTo(120, 104).lineTo(0, 104).close()
                .fill(Color.rgb(0x33, 0x66, 0xCC))
                .stroke(2.5f, Color.rgb(0x10, 0x20, 0x40),
                        LvVectorStrokeCap.ROUND, LvVectorStrokeJoin.ROUND)
                .build();
        vec.set(PropId.DISPLAY_LIST, triangle.bytes());
        pump.tick();
        Thread.sleep(80); // render thread compiles + draws

        // rotate 24 frames: matrix-only diffs, no geometry re-send
        for (int i = 1; i <= 24; i++) {
            double a = i * (Math.PI / 24);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            // rotate around the triangle center (60, 52)
            float tx = 60 - cos * 60 + sin * 52;
            float ty = 52 - sin * 60 - cos * 52;
            byte[] m = new byte[24];
            java.nio.ByteBuffer.wrap(m).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .putFloat(cos).putFloat(sin).putFloat(-sin)
                    .putFloat(cos).putFloat(tx).putFloat(ty);
            vec.set(PropId.TRANSFORM, m);
            pump.tick();
            Thread.sleep(10);
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: VectorRenderExample (compile-once + 24 matrix frames)");
    }
}