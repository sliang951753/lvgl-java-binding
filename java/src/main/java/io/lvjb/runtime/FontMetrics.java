package io.lvjb.runtime;

/** B5 (lesson 146): monospace font metrics from a FONT_METRICS pull.
 *  Java virtualization needs the advance/line-height grid; C returns it via a
 *  TYPE_FONT_METRICS record (payload0=advance, payload1=lineHeight, code=size). */
public final class FontMetrics {
    public final int advance;
    public final int lineHeight;
    public final int fontSize;

    private FontMetrics(int advance, int lineHeight, int fontSize) {
        this.advance = advance; this.lineHeight = lineHeight; this.fontSize = fontSize;
    }

    /** Extract the metrics for nodeId from polled records, or null if absent. */
    public static FontMetrics fromRecords(EventRecord[] records, int nodeId) {
        if (records != null)
            for (EventRecord r : records)
                if (r.recordType == EventRecord.TYPE_FONT_METRICS && r.nodeId == nodeId)
                    return new FontMetrics(r.payload0, r.payload1, r.eventCode);
        return null;
    }
}