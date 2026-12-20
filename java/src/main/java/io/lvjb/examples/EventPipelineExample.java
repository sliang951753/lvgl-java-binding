package io.lvjb.examples;

import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Feature: event pipeline (design-events-and-vector.md §1).
 *
 * Simulates native event records (the exact 32-byte wire format the C
 * ring produces), dispatches them to listeners that ONLY mutate state,
 * and shows a throwing listener being isolated. No native library needed.
 *
 * Run: java -cp build/classes io.lvjb.examples.EventPipelineExample
 */
public final class EventPipelineExample {
    public static void main(String[] args) {
        StateStore store = new StateStore();
        Node label = store.create(WidgetType.LABEL, null);
        label.set(PropId.TEXT, "count: 0");
        Node button = store.create(WidgetType.BUTTON, null);
        button.enableEvents(EventMask.CLICKED);
        store.collectDiff(); // drain initial batch

        EventDispatcher dispatcher = new EventDispatcher();
        int[] count = {0};
        dispatcher.on(button.id(), EventMask.CLICKED, e -> {
            count[0]++;
            label.set(PropId.TEXT, "count: " + count[0]);
        });
        // a bad listener must not break the good one
        dispatcher.on(button.id(), EventMask.CLICKED, e -> {
            throw new RuntimeException("simulated bad listener");
        });

        // fabricate 3 CLICKED records exactly as the C ring encodes them
        ByteBuffer buf = ByteBuffer.allocateDirect(3 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 3; i++) {
            buf.position(i * EventRecord.SIZE);   // records are 32B: 28B data + 4B pad
            buf.putShort((short) EventRecord.TYPE_INPUT)
               .putShort((short) LvEventCode.CLICKED)
               .putInt(button.id())
               .putInt(i + 1)          // seq
               .putInt(0).putInt(0)    // payloads
               .putLong(1000L + i);    // timestamp
        }
        dispatcher.dispatch(EventRecord.decode(buf, 3));

        System.out.println("clicks handled: " + count[0]);
        System.out.println("label state now: " + label.get(PropId.TEXT));
        System.out.println("isolated failures: " + dispatcher.drainFailures().size());
        if (count[0] != 3) throw new AssertionError("expected 3 clicks");
        if (!"count: 3".equals(label.get(PropId.TEXT))) throw new AssertionError("state not updated");

        // the state change flows back down as a diff (one direction of truth)
        ByteBuffer diff = store.collectDiff();
        System.out.println("resulting diff: " + diff.remaining() + " bytes");
        System.out.println("EXAMPLE OK: EventPipelineExample");
    }
}