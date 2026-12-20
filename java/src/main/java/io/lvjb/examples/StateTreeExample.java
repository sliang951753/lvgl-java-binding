package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

import java.nio.ByteBuffer;

/**
 * Feature: state-driven tree + diff collection (Java state core).
 *
 * Builds a small UI, collects the initial batch, mutates state, collects
 * an incremental diff, deletes a subtree — printing wire sizes at each
 * step. No native library needed: this is the Java half of the contract.
 *
 * Run: java -cp build/classes io.lvjb.examples.StateTreeExample
 */
public final class StateTreeExample {
    public static void main(String[] args) {
        StateStore store = new StateStore();

        Node screenRoot = store.create(WidgetType.OBJ, null);
        Node title = store.create(WidgetType.LABEL, screenRoot);
        title.set(PropId.TEXT, "State-driven demo")
             .set(PropId.X, 10).set(PropId.Y, 10)
             .set(PropId.TEXT_COLOR, Color.rgb(0x20, 0x20, 0x20));
        Node slider = store.create(WidgetType.SLIDER, screenRoot);
        slider.set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 100).set(PropId.VALUE, 30);

        ByteBuffer initialBuf = store.collectDiff();
        // collectDiff() reuses its buffer — snapshot the bytes for later
        // comparison instead of holding the (now-shared) buffer.
        byte[] initial = RuntimePump.wireBytes(initialBuf);
        System.out.println("initial batch: " + initial.length + " bytes, seq=" + initialBuf.getInt(8));

        // equal value -> no diff (echo-suppression aid)
        slider.set(PropId.VALUE, 30);
        if (store.collectDiff() != null) throw new AssertionError("equal set must not dirty");

        // real change -> small incremental diff
        slider.set(PropId.VALUE, 75);
        title.set(PropId.TEXT, "updated");
        ByteBuffer diff = store.collectDiff();
        System.out.println("incremental diff: " + diff.remaining() + " bytes, seq=" + diff.getInt(8));
        if (diff.remaining() >= initial.length) {
            throw new AssertionError("diff should be smaller than full create batch");
        }

        // subtree delete -> children-first DELETE ops
        store.delete(screenRoot);
        ByteBuffer del = store.collectDiff();
        System.out.println("delete batch: " + del.remaining() + " bytes (" + del.getShort(6) + " ops)");
        if (store.nodeCount() != 0) throw new AssertionError("tree must be empty");

        System.out.println("EXAMPLE OK: StateTreeExample");
    }
}