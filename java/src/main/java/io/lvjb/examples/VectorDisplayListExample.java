package io.lvjb.examples;

import io.lvjb.generated.LvVectorStrokeCap;
import io.lvjb.generated.LvVectorStrokeJoin;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

import java.nio.ByteBuffer;

/**
 * Feature: retained vector display lists (design-events-and-vector.md §2).
 *
 * Builds a triangle + stroke as an immutable, content-hashed command
 * buffer, attaches it to a VECTOR node as a property, and shows that an
 * unchanged list produces no diff while a matrix-only animation does.
 * Native replay lands in M4; this example is the Java contract half.
 *
 * Run: java -cp build/classes io.lvjb.examples.VectorDisplayListExample
 */
public final class VectorDisplayListExample {
    public static void main(String[] args) {
        DisplayList triangle = DisplayList.builder()
                .beginPath(0)
                .moveTo(50, 0).lineTo(100, 86.6f).lineTo(0, 86.6f).close()
                .fill(Color.rgb(0x33, 0x66, 0xCC))
                .stroke(2.0f, Color.rgb(0x10, 0x20, 0x40),
                        LvVectorStrokeCap.ROUND, LvVectorStrokeJoin.ROUND)
                .build();
        System.out.println("display list: " + triangle.size() + " bytes, hash="
                + Integer.toHexString(triangle.contentHash()));

        StateStore store = new StateStore();
        Node vec = store.create(WidgetType.VECTOR, null);
        vec.set(PropId.WIDTH, 120).set(PropId.HEIGHT, 100);
        vec.set(PropId.DISPLAY_LIST, triangle.bytes());
        ByteBuffer initial = store.collectDiff();
        System.out.println("initial batch with blob: " + initial.remaining() + " bytes");

        // same geometry -> equal bytes -> no diff (hash cache pays off)
        DisplayList same = DisplayList.builder()
                .beginPath(0)
                .moveTo(50, 0).lineTo(100, 86.6f).lineTo(0, 86.6f).close()
                .fill(Color.rgb(0x33, 0x66, 0xCC))
                .stroke(2.0f, Color.rgb(0x10, 0x20, 0x40),
                        LvVectorStrokeCap.ROUND, LvVectorStrokeJoin.ROUND)
                .build();
        if (!triangle.equals(same)) throw new AssertionError("content equality broken");
        vec.set(PropId.DISPLAY_LIST, same.bytes());
        if (store.collectDiff() != null) throw new AssertionError("identical list must not dirty");

        // animate = matrix property change only, geometry untouched
        float angle = 0.3f;
        float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
        byte[] matrix = new byte[24];
        ByteBuffer.wrap(matrix).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putFloat(cos).putFloat(sin).putFloat(-sin)
                .putFloat(cos).putFloat(0).putFloat(0);
        vec.set(PropId.TRANSFORM, matrix);
        ByteBuffer anim = store.collectDiff();
        System.out.println("matrix-only diff: " + anim.remaining() + " bytes (no geometry re-send)");

        System.out.println("EXAMPLE OK: VectorDisplayListExample");
    }
}