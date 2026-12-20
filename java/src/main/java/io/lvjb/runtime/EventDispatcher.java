package io.lvjb.runtime;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Java-side event pump: dispatches decoded records to per-node listeners.
 * Listeners mutate state only. A throwing listener is isolated (logged to
 * an in-memory sink) and never kills the pump.
 *
 * java.base only; no java.util.logging, no AWT.
 */
public final class EventDispatcher {
    /** Minimal event facade handed to listeners. */
    public static final class Event {
        public final int nodeId;
        public final int eventCode;   // LvEventCode, or EventRecord.ANIM_* for TYPE_ANIM
        public final int recordType;  // EventRecord.TYPE_* (A1': disambiguates codes)
        public final int payload0;
        public final int payload1;
        public final long timestampMs;

        Event(EventRecord r) {
            nodeId = r.nodeId;
            eventCode = r.eventCode;
            recordType = r.recordType;
            payload0 = r.payload0;
            payload1 = r.payload1;
            timestampMs = r.timestampMs;
        }
    }

    public interface Listener { void onEvent(Event e); }

    /** Listener failure sink (app may drain for diagnostics). */
    public static final class Failure {
        public final int nodeId;
        public final int eventCode;
        public final Throwable error;
        Failure(int nodeId, int eventCode, Throwable error) {
            this.nodeId = nodeId; this.eventCode = eventCode; this.error = error;
        }
    }

    private final Map<Integer, Map<Integer, List<Listener>>> byNode = new java.util.HashMap<>();
    /** A1': TYPE_ANIM routing table (synthetic codes 1/2 collide with
     *  LvEventCode.PRESSED/PRESS_LOST numerically — separate space). */
    private final Map<Integer, Map<Integer, List<Listener>>> byNodeAnim = new java.util.HashMap<>();
    private final Deque<Failure> failures = new ArrayDeque<>();
    private static final int MAX_FAILURES = 256;

    /** Register by single-bit EventMask constant. */
    public void on(int nodeId, int singleBitMask, Listener l) {
        int code = EventMask.toLvEventCode(singleBitMask);
        if (code < 0) throw new IllegalArgumentException("not a single-bit mask: " + singleBitMask);
        Map<Integer, Map<Integer, List<Listener>>> table =
                (singleBitMask == EventMask.ANIM_READY || singleBitMask == EventMask.ANIM_CANCEL)
                        ? byNodeAnim : byNode;
        table.computeIfAbsent(nodeId, k -> new java.util.HashMap<>())
             .computeIfAbsent(code, k -> new ArrayList<>())
             .add(l);
    }

    public void dispatch(EventRecord[] records) {
        for (EventRecord r : records) {
            Map<Integer, Map<Integer, List<Listener>>> table =
                    r.recordType == EventRecord.TYPE_ANIM ? byNodeAnim : byNode;
            Map<Integer, List<Listener>> m = table.get(r.nodeId);
            if (m == null) continue;
            List<Listener> ls = m.get(r.eventCode);
            if (ls == null) continue;
            Event e = new Event(r);
            for (Listener l : ls) {
                try {
                    l.onEvent(e);
                } catch (Throwable t) {
                    if (failures.size() == MAX_FAILURES) failures.poll();
                    failures.add(new Failure(r.nodeId, r.eventCode, t));
                }
            }
        }
    }

    public List<Failure> drainFailures() {
        List<Failure> out = new ArrayList<>(failures);
        failures.clear();
        return out;
    }
}