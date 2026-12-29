package io.lvjb.ui;

import io.lvjb.runtime.PropId;
import io.lvjb.runtime.Transition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Immutable, strongly-typed implicit property transition policy for {@link El#transition(TransitionSpec)}.
 * Hides raw {@code byte[]} wire encoding and {@link PropId} constants from application code.
 */
public final class TransitionSpec {

    private final byte[] wire;

    private TransitionSpec(byte[] wire) {
        this.wire = wire;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static TransitionSpec none() {
        return new TransitionSpec(Transition.none());
    }

    public static TransitionSpec bgColor(int durationMs) {
        return builder().bgColor(durationMs, Transition.Curve.EASE_OUT).build();
    }

    public static TransitionSpec opacity(int durationMs) {
        return builder().opacity(durationMs, Transition.Curve.EASE_OUT).build();
    }

    public static TransitionSpec value(int durationMs) {
        return builder().value(durationMs, Transition.Curve.EASE_OUT).build();
    }

    byte[] wire() {
        return wire;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof TransitionSpec && Arrays.equals(wire, ((TransitionSpec) o).wire));
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(wire);
    }

    public static final class Builder {
        private final List<Transition.Entry> entries = new ArrayList<>();

        public Builder bgColor(int durationMs, int curve)   { return prop(PropId.BG_COLOR, durationMs, curve, 0); }
        public Builder textColor(int durationMs, int curve) { return prop(PropId.TEXT_COLOR, durationMs, curve, 0); }
        public Builder opacity(int durationMs, int curve)   { return prop(PropId.OPA, durationMs, curve, 0); }
        public Builder value(int durationMs, int curve)     { return prop(PropId.VALUE, durationMs, curve, 0); }
        public Builder x(int durationMs, int curve)         { return prop(PropId.X, durationMs, curve, 0); }
        public Builder y(int durationMs, int curve)         { return prop(PropId.Y, durationMs, curve, 0); }
        public Builder width(int durationMs, int curve)     { return prop(PropId.WIDTH, durationMs, curve, 0); }
        public Builder height(int durationMs, int curve)    { return prop(PropId.HEIGHT, durationMs, curve, 0); }
        public Builder translateX(int durationMs, int curve){ return prop(PropId.TRANSLATE_X, durationMs, curve, 0); }
        public Builder translateY(int durationMs, int curve){ return prop(PropId.TRANSLATE_Y, durationMs, curve, 0); }
        public Builder rotation(int durationMs, int curve)  { return prop(PropId.TRANSFORM_ROTATION, durationMs, curve, 0); }
        public Builder scaleX(int durationMs, int curve)    { return prop(PropId.TRANSFORM_SCALE_X, durationMs, curve, 0); }
        public Builder scaleY(int durationMs, int curve)    { return prop(PropId.TRANSFORM_SCALE_Y, durationMs, curve, 0); }

        public Builder prop(int propId, int durationMs, int curve, int delayMs) {
            entries.add(new Transition.Entry(propId, curve, durationMs, delayMs));
            return this;
        }

        public TransitionSpec build() {
            return new TransitionSpec(Transition.of(entries.toArray(new Transition.Entry[0])));
        }
    }
}
