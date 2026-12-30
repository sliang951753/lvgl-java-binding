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
        /** The underlying wire record (chart pulls accumulate these for
         *  ChartProxy.fromRecords; null-safe for synthetic events). */
        public final EventRecord record;

        Event(EventRecord r) {
            nodeId = r.nodeId;
            eventCode = r.eventCode;
            recordType = r.recordType;
            payload0 = r.payload0;
            payload1 = r.payload1;
            timestampMs = r.timestampMs;
            record = r;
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
    /** Chart primitives: TYPE_CHART_POINTS / TYPE_CHART_PRESSED routing
     *  (synthetic codes 0/1/2+ collide with the LvEventCode space). */
    private final Map<Integer, Map<Integer, List<Listener>>> byNodeChart = new java.util.HashMap<>();
    /** Plan Item 6: first-class TYPE_FONT_METRICS routing (so HostPump never drops metrics). */
    private final Map<Integer, List<Listener>> byNodeFontMetrics = new java.util.HashMap<>();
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

    /** H1: unsubscribe one listener (no-op when absent). Empty maps are
     *  pruned so deleted nodes don't pin listeners/closures forever. */
    public void off(int nodeId, int singleBitMask, Listener l) {
        int code = EventMask.toLvEventCode(singleBitMask);
        if (code < 0) throw new IllegalArgumentException("not a single-bit mask: " + singleBitMask);
        Map<Integer, Map<Integer, List<Listener>>> table =
                (singleBitMask == EventMask.ANIM_READY || singleBitMask == EventMask.ANIM_CANCEL)
                        ? byNodeAnim : byNode;
        Map<Integer, List<Listener>> m = table.get(nodeId);
        if (m == null) return;
        List<Listener> ls = m.get(code);
        if (ls == null) return;
        ls.remove(l);
        if (ls.isEmpty()) m.remove(code);
        if (m.isEmpty()) table.remove(nodeId);
    }

    /** H1: drop ALL listeners for a deleted node (all routing tables).
     *  Call from the delete path (StateStore.delete does it automatically
     *  when wired via setDispatcher; reconcilers must call it too). */
    public void forgetNode(int nodeId) {
        byNode.remove(nodeId);
        byNodeAnim.remove(nodeId);
        byNodeChart.remove(nodeId);
        byNodeFontMetrics.remove(nodeId);
    }

    /** Plan Item 6: subscribe to TYPE_FONT_METRICS responses for a node
     *  (payload0 = advance, payload1 = lineHeight, eventCode = fontSize). */
    public void onFontMetrics(int nodeId, Listener l) {
        byNodeFontMetrics.computeIfAbsent(nodeId, k -> new ArrayList<>()).add(l);
    }

    public void offFontMetrics(int nodeId, Listener l) {
        List<Listener> ls = byNodeFontMetrics.get(nodeId);
        if (ls == null) return;
        ls.remove(l);
        if (ls.isEmpty()) byNodeFontMetrics.remove(nodeId);
    }

    /** Chart primitives: subscribe to TYPE_CHART_POINTS / TYPE_CHART_PRESSED
     *  records for a node (synthetic code space, separate from LvEventCode).
     *  The listener sees EVERY chart record of that type for the node;
     *  filter on eventCode/payload as needed. */
    public void onChart(int nodeId, int recordType, Listener l) {
        if (recordType != EventRecord.TYPE_CHART_POINTS
                && recordType != EventRecord.TYPE_CHART_PRESSED
                && recordType != EventRecord.TYPE_GESTURE)
            throw new IllegalArgumentException("not a chart record type: " + recordType);
        byNodeChart.computeIfAbsent(nodeId, k -> new java.util.HashMap<>())
                   .computeIfAbsent(recordType, k -> new ArrayList<>())
                   .add(l);
    }

    public void offChart(int nodeId, int recordType, Listener l) {
        Map<Integer, List<Listener>> m = byNodeChart.get(nodeId);
        if (m == null) return;
        List<Listener> ls = m.get(recordType);
        if (ls == null) return;
        ls.remove(l);
        if (ls.isEmpty()) m.remove(recordType);
        if (m.isEmpty()) byNodeChart.remove(nodeId);
    }

    public void dispatch(EventRecord[] records) {
        for (EventRecord r : records) {
            if (r.recordType == EventRecord.TYPE_FONT_METRICS) {
                List<Listener> fls = byNodeFontMetrics.get(r.nodeId);
                if (fls != null) {
                    Event fe = new Event(r);
                    for (Listener l : fls) {
                        try {
                            l.onEvent(fe);
                        } catch (Throwable t) {
                            if (failures.size() == MAX_FAILURES) failures.poll();
                            failures.add(new Failure(r.nodeId, r.eventCode, t));
                        }
                    }
                }
                continue;
            }
            if (r.recordType == EventRecord.TYPE_CHART_POINTS
                    || r.recordType == EventRecord.TYPE_CHART_PRESSED
                    || r.recordType == EventRecord.TYPE_GESTURE) {
                Map<Integer, List<Listener>> cm = byNodeChart.get(r.nodeId);
                if (cm != null) {
                    List<Listener> cls = cm.get(r.recordType);
                    if (cls != null) {
                        Event ce = new Event(r);
                        for (Listener l : cls) {
                            try {
                                l.onEvent(ce);
                            } catch (Throwable t) {
                                if (failures.size() == MAX_FAILURES) failures.poll();
                                failures.add(new Failure(r.nodeId, r.eventCode, t));
                            }
                        }
                    }
                }
                continue;
            }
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