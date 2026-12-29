package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A1': declarative animation descriptors (docs/plan-animation.md).
 *
 * STATE-DRIVEN contract — there are no "play animation" commands:
 *
 * 1. TRANSITION (prop 121) is a persistent convergence POLICY per node.
 *    Once installed, any later UPDATE of a whitelisted prop animates from
 *    the CURRENT rendered value to the new target. The Java state store
 *    keeps the TARGET (single source of truth); the screen is eventually
 *    consistent. Re-sending the same target is a no-op (Node.set dedup) —
 *    semantically correct: nothing left to converge. Retargeting mid-
 *    flight continues from the current value automatically.
 *
 *    <pre>
 *      node.set(PropId.TRANSITION, Transition.of(PropId.X, 300, Curve.EASE_OUT));
 *      node.set(PropId.X, 100);   // plain state declaration; C converges
 *    </pre>
 *
 * 2. ANIM_TIMELINE (prop 122) is CONTENT: keyframe entries (CSS-@keyframes
 *    style) translated to lv_anim_timeline. Playback is STATE:
 *    ANIM_PLAY (123) = 0 stopped/reset | 1 playing | 2 paused;
 *    ANIM_SEEK (124) = scrub position 0..65535 (does not change play state).
 *
 * Lifecycle notifications arrive through the EXISTING event ring as
 * TYPE_ANIM records (EventMask.ANIM_READY / ANIM_CANCEL bits):
 * READY payload0 = PropId (transition) or 0 (timeline); CANCEL on retarget,
 * policy removal, or node deletion. Zero C->Java upcalls.
 *
 * Blob formats v1 (LE), mirrored in lvjb_anim.c:
 *
 * TRANSITION:  ver u8=1 | count u8 | pad u16 |
 *              count * (prop u16 | curve u8 | pad u8 | dur u32 | delay u32)
 *              count 0 = clear all policies (cancels in-flight anims).
 *              Max 8 entries, duplicate props rejected.
 *
 * ANIM_TIMELINE: ver u8=1 | flags u8 (bit0 loop) | repeat u16 |
 *              delay u32 | count u16 | pad u16 |
 *              count * (start u32 | prop u16 | curve u8 | pad u8 |
 *                       from i32 | to i32 | dur u32)
 *              repeat: extra cycles when looping; 0xFFFF = infinite.
 *              1..32 entries; dur must be > 0. Colors interpolate per
 *              channel INCLUDING alpha (ARGB endpoints).
 */
public final class Transition {
    private Transition() {}

    /** Easing curves (binding ids, stable across LVGL upgrades). */
    public static final class Curve {
        private Curve() {}
        public static final int LINEAR      = 0;
        public static final int EASE_IN     = 1;
        public static final int EASE_OUT    = 2;
        public static final int EASE_IN_OUT = 3;
        public static final int OVERSHOOT   = 4;
        public static final int BOUNCE      = 5;
        public static final int STEP        = 6;
        public static final int MAX         = 6;
    }

    /** Playback states for PropId.ANIM_PLAY. */
    public static final int STOPPED = 0, PLAYING = 1, PAUSED = 2;

    /** Animatable prop whitelist (mirrors g_anim_props in lvjb_anim.c).
     *  W5d adds the gauge props: arc angles + scale needle value. */
    public static boolean animatable(int propId) {
        switch (propId) {
            case PropId.X: case PropId.Y: case PropId.WIDTH: case PropId.HEIGHT:
            case PropId.VALUE: case PropId.BG_COLOR: case PropId.TEXT_COLOR:
            case PropId.RADIUS: case PropId.BORDER_WIDTH: case PropId.BORDER_COLOR:
            case PropId.PAD_ALL: case PropId.OPA:
            case PropId.IMG_ANGLE: case PropId.IMG_ZOOM:
            case PropId.BRIGHTNESS: case PropId.LED_COLOR:
            case PropId.ARC_ANGLE_START: case PropId.ARC_ANGLE_END:
            case PropId.SCALE_NEEDLE_VALUE:
            case PropId.TRANSLATE_X: case PropId.TRANSLATE_Y:
            case PropId.TRANSFORM_ROTATION:
            case PropId.TRANSFORM_SCALE_X: case PropId.TRANSFORM_SCALE_Y:
                return true;
            default:
                return false;
        }
    }

    /** One policy: prop -> (curve, duration, delay [, reverse, repeat]).
     *  Immutable value. W5d v2 adds the playback leg (reverseMs > 0 plays
     *  target->start after the forward leg) and repeat (extra cycles,
     *  {@link #REPEAT_INFINITE} for endless gauge loops). */
    public static final class Entry {
        public static final int REPEAT_INFINITE = 0xFFFFFFFF;
        public final int propId, curve, durationMs, delayMs;
        public final int reverseMs;   // 0 = no playback leg
        public final int repeat;      // extra cycles (long-safe int; infinite = -1 wire 0xFFFFFFFF)
        public Entry(int propId, int curve, int durationMs, int delayMs) {
            this(propId, curve, durationMs, delayMs, 0, 0);
        }
        public Entry(int propId, int curve, int durationMs, int delayMs,
                     int reverseMs, int repeat) {
            if (!animatable(propId))
                throw new IllegalArgumentException("prop not animatable: " + propId);
            if (curve < 0 || curve > Curve.MAX)
                throw new IllegalArgumentException("curve 0.." + Curve.MAX);
            if (durationMs < 0) throw new IllegalArgumentException("duration >= 0");
            if (delayMs < 0) throw new IllegalArgumentException("delay >= 0");
            if (reverseMs < 0) throw new IllegalArgumentException("reverse >= 0");
            if (repeat < 0 && repeat != REPEAT_INFINITE)
                throw new IllegalArgumentException("repeat >= 0 or REPEAT_INFINITE");
            this.propId = propId; this.curve = curve;
            this.durationMs = durationMs; this.delayMs = delayMs;
            this.reverseMs = reverseMs; this.repeat = repeat;
        }
        boolean v2() { return reverseMs != 0 || repeat != 0; }
    }

    /** Single-prop policy blob (the common case). */
    public static byte[] of(int propId, int durationMs, int curve) {
        return of(new Entry(propId, curve, durationMs, 0));
    }

    /** Multi-prop policy blob; max 8 entries, no duplicate props.
     *  v1 wire when no entry uses reverse/repeat; v2 otherwise. */
    public static byte[] of(Entry... entries) {
        if (entries.length > 8) throw new IllegalArgumentException("max 8 policies");
        boolean v2 = false;
        for (int i = 0; i < entries.length; i++) {
            if (entries[i].v2()) v2 = true;
            for (int j = 0; j < i; j++)
                if (entries[i].propId == entries[j].propId)
                    throw new IllegalArgumentException("duplicate prop " + entries[i].propId);
        }
        int elen = v2 ? 20 : 12;
        ByteBuffer b = ByteBuffer.allocate(4 + elen * entries.length)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) (v2 ? 2 : 1)).put((byte) entries.length).putShort((short) 0);
        for (Entry e : entries) {
            b.putShort((short) e.propId).put((byte) e.curve).put((byte) 0)
             .putInt(e.durationMs).putInt(e.delayMs);
            if (v2) b.putInt(e.reverseMs).putInt(e.repeat);
        }
        return b.array();
    }

    /** W5d: infinite forward+playback loop policy — the gauge pattern.
     *  forwardMs out, reverseMs back, forever. Declare the target once;
     *  C oscillates start&lt;-&gt;target without further batches. */
    public static byte[] oscillate(int propId, int forwardMs, int reverseMs, int curve) {
        return of(new Entry(propId, curve, forwardMs, 0, reverseMs, Entry.REPEAT_INFINITE));
    }

    /** Clear all policies (cancels in-flight transition anims). */
    public static byte[] none() {
        return of();
    }

    // ------------------------------------------------------------------
    // Timeline builder
    // ------------------------------------------------------------------

    /** Keyframe timeline builder. Entries are content; play via ANIM_PLAY. */
    public static final class Timeline {
        private final Map<Integer, int[]> entries = new LinkedHashMap<>();
        // key = insertion index; value = {start, prop, curve, from, to, dur}
        private int count;
        private boolean loop;
        private int repeat;      // extra cycles; 0xFFFF infinite
        private int delayMs;

        /** Add a keyframe entry: at startMs animate prop from->to over durMs. */
        public Timeline add(int startMs, int propId, int curve,
                            int from, int to, int durMs) {
            if (!animatable(propId))
                throw new IllegalArgumentException("prop not animatable: " + propId);
            if (curve < 0 || curve > Curve.MAX)
                throw new IllegalArgumentException("curve 0.." + Curve.MAX);
            if (startMs < 0 || durMs <= 0)
                throw new IllegalArgumentException("start >= 0, dur > 0");
            if (count >= 32) throw new IllegalArgumentException("max 32 entries");
            entries.put(count++, new int[]{startMs, propId, curve, from, to, durMs});
            return this;
        }

        /** Loop the whole timeline; extraCycles 0xFFFF = infinite. */
        public Timeline loop(int extraCycles) {
            if (extraCycles < 0 || extraCycles > 0xFFFF)
                throw new IllegalArgumentException("repeat 0..0xFFFF");
            this.loop = true; this.repeat = extraCycles;
            return this;
        }

        public Timeline delay(int ms) {
            if (ms < 0) throw new IllegalArgumentException("delay >= 0");
            this.delayMs = ms;
            return this;
        }

        public byte[] build() {
            if (count == 0) throw new IllegalStateException("empty timeline");
            ByteBuffer b = ByteBuffer.allocate(12 + 20 * count)
                    .order(ByteOrder.LITTLE_ENDIAN);
            b.put((byte) 1).put((byte) (loop ? 1 : 0)).putShort((short) repeat)
             .putInt(delayMs).putShort((short) count).putShort((short) 0);
            for (int[] e : entries.values()) {
                b.putInt(e[0]).putShort((short) e[1]).put((byte) e[2]).put((byte) 0)
                 .putInt(e[3]).putInt(e[4]).putInt(e[5]);
            }
            return b.array();
        }
    }

    public static Timeline timeline() { return new Timeline(); }

    // ------------------------------------------------------------------
    // Node convenience (pure state setters, no commands)
    // ------------------------------------------------------------------

    /** Install a single-prop convergence policy on the node. */
    public static Node transition(Node n, int propId, int durationMs, int curve) {
        return n.set(PropId.TRANSITION, of(propId, durationMs, curve));
    }

    /** Declare a target WITH its policy in one call (order-safe: the C
     *  applier installs policies in a pre-pass before applying targets). */
    public static Node animate(Node n, int propId, int target,
                               int durationMs, int curve) {
        n.set(PropId.TRANSITION, of(propId, durationMs, curve));
        return n.set(propId, target);
    }

    /** Color-target overload (H1: colors are typed values on the wire). */
    public static Node animate(Node n, int propId, Color target,
                               int durationMs, int curve) {
        n.set(PropId.TRANSITION, of(propId, durationMs, curve));
        return n.set(propId, target);
    }

    /** Set timeline content (does not start playback). */
    public static Node timeline(Node n, byte[] blob) {
        return n.set(PropId.ANIM_TIMELINE, blob);
    }

    /** Playback state: STOPPED (reset pose) / PLAYING / PAUSED. */
    public static Node play(Node n, int state) {
        if (state < STOPPED || state > PAUSED)
            throw new IllegalArgumentException("state 0..2");
        return n.set(PropId.ANIM_PLAY, state);
    }

    /** Scrub position 0..65535 (keeps play state). */
    public static Node seek(Node n, int progress) {
        if (progress < 0 || progress > 0xFFFF)
            throw new IllegalArgumentException("progress 0..65535");
        return n.set(PropId.ANIM_SEEK, progress);
    }
}