package io.lvjb.ui;

import io.lvjb.runtime.PropId;
import io.lvjb.runtime.Transition;

import java.util.Arrays;

/**
 * Immutable, strongly-typed keyframe animation timeline for {@link El#animTimeline}
 * and {@link El#enterAnimation}. Hides the low-level wire {@code byte[]} encoding
 * and {@link PropId} constants from application code.
 */
public final class AnimTimeline {

    private final byte[] wire;

    private AnimTimeline(byte[] wire) {
        this.wire = wire;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Convenience entrance preset: fade 0 -> 255. */
    public static AnimTimeline fadeIn(int durationMs) {
        return builder().fadeIn(durationMs).build();
    }

    /** Convenience entrance preset: fade 0 -> 255 + vertical slide {@code fromY -> 0}. */
    public static AnimTimeline fadeSlideY(int fromY, int durationMs) {
        return builder().fadeIn(durationMs).slideY(fromY, 0, durationMs).build();
    }

    byte[] wire() {
        return wire;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof AnimTimeline && Arrays.equals(wire, ((AnimTimeline) o).wire));
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(wire);
    }

    public static final class Builder {
        private final Transition.Timeline inner = Transition.timeline();

        public Builder fadeIn(int durationMs) {
            return fadeIn(0, durationMs);
        }

        public Builder fadeIn(int delayMs, int durationMs) {
            inner.add(delayMs, PropId.OPA, Transition.Curve.EASE_OUT, 0, 255, durationMs);
            return this;
        }

        public Builder fadeOut(int delayMs, int durationMs) {
            inner.add(delayMs, PropId.OPA, Transition.Curve.EASE_OUT, 255, 0, durationMs);
            return this;
        }

        public Builder slideX(int from, int to, int durationMs) {
            return slideX(0, from, to, durationMs);
        }

        public Builder slideX(int delayMs, int from, int to, int durationMs) {
            inner.add(delayMs, PropId.TRANSLATE_X, Transition.Curve.EASE_OUT, from, to, durationMs);
            return this;
        }

        public Builder slideY(int from, int to, int durationMs) {
            return slideY(0, from, to, durationMs);
        }

        public Builder slideY(int delayMs, int from, int to, int durationMs) {
            inner.add(delayMs, PropId.TRANSLATE_Y, Transition.Curve.EASE_OUT, from, to, durationMs);
            return this;
        }

        public Builder rotate(int delayMs, float fromDeg, float toDeg, int durationMs) {
            inner.add(delayMs, PropId.TRANSFORM_ROTATION, Transition.Curve.EASE_OUT,
                    Math.round(fromDeg * 10f), Math.round(toDeg * 10f), durationMs);
            return this;
        }

        public Builder scale(int delayMs, float fromScale, float toScale, int durationMs) {
            int f = Math.round(fromScale * 256f), t = Math.round(toScale * 256f);
            inner.add(delayMs, PropId.TRANSFORM_SCALE_X, Transition.Curve.EASE_OUT, f, t, durationMs);
            inner.add(delayMs, PropId.TRANSFORM_SCALE_Y, Transition.Curve.EASE_OUT, f, t, durationMs);
            return this;
        }

        public Builder width(int delayMs, int from, int to, int durationMs) {
            inner.add(delayMs, PropId.WIDTH, Transition.Curve.EASE_OUT, from, to, durationMs);
            return this;
        }

        public Builder height(int delayMs, int from, int to, int durationMs) {
            inner.add(delayMs, PropId.HEIGHT, Transition.Curve.EASE_OUT, from, to, durationMs);
            return this;
        }

        public Builder keyframe(int startMs, int propId, int curve, int from, int to, int durationMs) {
            inner.add(startMs, propId, curve, from, to, durationMs);
            return this;
        }

        public Builder loop(int repeatCount) {
            inner.loop(repeatCount);
            return this;
        }

        public Builder loopForever() {
            inner.loop(0xFFFF);
            return this;
        }

        public Builder delay(int delayMs) {
            inner.delay(delayMs);
            return this;
        }

        public AnimTimeline build() {
            return new AnimTimeline(inner.build());
        }
    }
}
