package io.lvjb.demo.bench;

/**
 * Immutable MVI state for RenderBenchApp (follows docs/ui-architecture-guideline.md).
 */
public final class BenchState {

    public enum Suite {
        PRIMITIVES("Primitives", "FILL / BORDER / BOX_SHADOW / LINE / ARC / TRIANGLE"),
        VECTOR("Vector", "VECTOR paths / Beziers / gradients / patterns / blend"),
        TYPOGRAPHY("Text Cache", "LABEL batching & GPU LRU cache (static vs dynamic)"),
        TRANSFORMS("Transforms", "Rotated & scaled Tvg_Scene sub-layers + opacity"),
        CANVAS_IMG("Chart & UI", "Chart TRIANGLE area-fill + bars / sliders / gauges"),
        IMAGES("Images & GIF", "Animated GIFs + Lottie + rotated/scaled images + batch IMG_SRC swaps"),
        BLUR_GLASS("Blur & Mask", "Frosted-glass GPU 2-pass BLUR + rounded MASK_RECTANGLE"),
        ALL_STRESS("All-In-One", "Combined stress mix across all LVGL draw task types");

        public final String label;
        public final String summary;

        Suite(String label, String summary) {
            this.label = label;
            this.summary = summary;
        }

        public Suite next() {
            Suite[] all = values();
            return all[(ordinal() + 1) % all.length];
        }

        public static Suite parse(String name) {
            if (name == null || name.isEmpty()) return ALL_STRESS;
            for (Suite s : values()) {
                if (s.name().equalsIgnoreCase(name) || s.label.equalsIgnoreCase(name)) return s;
            }
            return ALL_STRESS;
        }
    }

    public enum Density {
        LOW("Low", 1),
        MEDIUM("Med", 2),
        HIGH("High", 3);

        public final String label;
        public final int factor;

        Density(String label, int factor) {
            this.label = label;
            this.factor = factor;
        }

        public static Density parse(String name) {
            if (name == null || name.isEmpty()) return MEDIUM;
            for (Density d : values()) {
                if (d.name().equalsIgnoreCase(name) || d.label.equalsIgnoreCase(name)) return d;
            }
            return MEDIUM;
        }
    }

    public final Suite suite;
    public final Density density;
    public final boolean animating;
    /** true = static label/image text (hits GPU picture LRU cache); false = per-frame mutated text. */
    public final boolean cacheStatic;
    public final boolean autoCycle;
    public final int frame;
    public final double lastMs;
    public final double minMs;
    public final double maxMs;
    public final double sumMs;
    public final int samples;

    public BenchState(Suite suite, Density density, boolean animating, boolean cacheStatic,
                      boolean autoCycle, int frame, double lastMs, double minMs, double maxMs,
                      double sumMs, int samples) {
        this.suite = suite;
        this.density = density;
        this.animating = animating;
        this.cacheStatic = cacheStatic;
        this.autoCycle = autoCycle;
        this.frame = frame;
        this.lastMs = lastMs;
        this.minMs = minMs;
        this.maxMs = maxMs;
        this.sumMs = sumMs;
        this.samples = samples;
    }

    public static BenchState initial(Suite suite, Density density) {
        return new BenchState(suite, density, true, true, false, 0,
                0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 0);
    }

    public double avgMs() {
        return samples > 0 ? sumMs / samples : 0.0;
    }

    public double fps() {
        double avg = avgMs();
        return avg > 0.05 ? 1000.0 / avg : 0.0;
    }

    public BenchState withSuite(Suite next) {
        return new BenchState(next, density, animating, cacheStatic, autoCycle,
                frame, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 0);
    }

    public BenchState withDensity(Density next) {
        return new BenchState(suite, next, animating, cacheStatic, autoCycle,
                frame, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 0);
    }

    public BenchState withAnimating(boolean next) {
        return new BenchState(suite, density, next, cacheStatic, autoCycle,
                frame, lastMs, minMs, maxMs, sumMs, samples);
    }

    public BenchState withCacheStatic(boolean next) {
        return new BenchState(suite, density, animating, next, autoCycle,
                frame, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 0);
    }

    public BenchState withAutoCycle(boolean next) {
        return new BenchState(suite, density, animating, cacheStatic, next,
                frame, lastMs, minMs, maxMs, sumMs, samples);
    }

    public BenchState withResetStats() {
        return new BenchState(suite, density, animating, cacheStatic, autoCycle,
                frame, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 0);
    }

    public BenchState withTick(double frameMs) {
        int nextFrame = animating ? frame + 1 : frame;
        Suite nextSuite = (autoCycle && animating && nextFrame > 0 && nextFrame % 90 == 0)
                ? suite.next() : suite;
        if (nextSuite != suite) {
            return new BenchState(nextSuite, density, animating, cacheStatic, autoCycle,
                    nextFrame, frameMs, frameMs, frameMs, frameMs, 1);
        }
        double nMin = Math.min(minMs, frameMs);
        double nMax = Math.max(maxMs, frameMs);
        return new BenchState(suite, density, animating, cacheStatic, autoCycle,
                nextFrame, frameMs, nMin, nMax, sumMs + frameMs, samples + 1);
    }
}
