package io.lvjb.examples;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Feature: U1b keyed reconcile — ShuffleList + Todo over the real JNI loop.
 *
 * A keyed list of colored rows; shuffle reverses/rotates the key order
 * and the Host reuses every Node id, emitting only REORDER ops (verified
 * by counting CREATE/DELETE in the wire batch: zero). A Todo section
 * adds/removes keyed rows — removals are children-first DELETEs, adds
 * are single CREATEs, survivors never remount.
 */
public final class KeyedShuffleExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 400, "U1b keyed");
        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        State<List<String>> order = State.of(List.of("a", "b", "c", "d"));
        State<List<String>> todos = State.of(new ArrayList<>(List.of("buy milk")));

        Host host = new Host(store, dispatcher, () -> {
            List<El> rows = new ArrayList<>();
            int y = 10;
            for (String k : order.get()) {
                rows.add(El.box().key(k).x(10).y(y).width(140).height(30)
                        .bgColor(colorOf(k)).radius(6)
                        .children(El.label().text("row " + k).textColor(0xFFFFFFFF)));
                y += 36;
            }
            int ty = 170;
            for (String t : todos.get()) {
                rows.add(El.box().key("todo:" + t).x(10).y(ty).width(280).height(30)
                        .bgColor(0xFF305030).radius(6)
                        .children(El.label().text(t).textColor(0xFFFFFFFF)));
                ty += 36;
            }
            return El.box().width(320).height(400).bgColor(0xFF181820)
                    .children(rows.toArray(new El[0]));
        });

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(16 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);

        submit(host.frame(null));
        Node a = host.node("a"), b = host.node("b"), c = host.node("c"), d = host.node("d");
        if (a == null || d == null) throw new AssertionError("escape hatch must find keys");
        pumpFor(host, eventBuf, 15);

        // shuffle: reverse — must reuse ALL node ids, zero CREATE/DELETE
        order.set(List.of("d", "c", "b", "a"));
        ByteBuffer shuffle = host.frame(null);
        if (shuffle == null) throw new AssertionError("shuffle must emit REORDER");
        int[] counts = opCounts(shuffle);
        if (counts[0] != 0 || counts[2] != 0 || counts[4] == 0)
            throw new AssertionError("shuffle: create=" + counts[0] + " delete=" + counts[2]
                    + " reorder=" + counts[4]);
        if (host.node("a") != a || host.node("d") != d)
            throw new AssertionError("keyed nodes must be REUSED");
        RuntimePump.submit(shuffle);
        pumpFor(host, eventBuf, 15);

        // todo add: exactly one CREATE (+ its label), zero DELETE
        todos.set(List.of("buy milk", "walk dog"));
        ByteBuffer add = host.frame(null);
        int[] ac = opCounts(add);
        if (ac[2] != 0 || ac[0] != 2)   // row box + label
            throw new AssertionError("todo add: create=" + ac[0] + " delete=" + ac[2]);
        RuntimePump.submit(add);
        pumpFor(host, eventBuf, 10);

        // todo remove first: children-first DELETE (label then box), zero CREATE
        todos.set(List.of("walk dog"));
        ByteBuffer del = host.frame(null);
        int[] dc = opCounts(del);
        if (dc[0] != 0 || dc[2] != 2)
            throw new AssertionError("todo remove: create=" + dc[0] + " delete=" + dc[2]);
        RuntimePump.submit(del);
        pumpFor(host, eventBuf, 15);

        // random shuffles for visual soak
        Random rnd = new Random(7);
        for (int i = 0; i < 5; i++) {
            List<String> next = new ArrayList<>(order.get());
            Collections.shuffle(next, rnd);
            order.set(next);
            submit(host.frame(null));
            pumpFor(host, eventBuf, 8);
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: KeyedShuffleExample (shuffle=reorder-only, ids reused, todo add/remove exact)");
    }

    private static int colorOf(String k) {
        switch (k) {
            case "a": return 0xFFB04030;
            case "b": return 0xFF30A060;
            case "c": return 0xFF3060B0;
            default:  return 0xFFA08030;
        }
    }

    /** [create, update, delete, reparent, reorder] counts in a wire batch. */
    private static int[] opCounts(ByteBuffer batch) {
        int[] n = new int[5];
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); b.getInt();
            n[op - 1]++;
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int pc = b.getShort();
                for (int i = 0; i < pc; i++) {
                    b.getShort(); int vt = b.get();
                    if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else b.getInt();
                }
            }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
        }
        return n;
    }

    private static void pumpFor(Host host, ByteBuffer eventBuf, int ticks) throws InterruptedException {
        for (int i = 0; i < ticks; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            submit(host.frame(rs));
            Thread.sleep(10);
        }
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }
}