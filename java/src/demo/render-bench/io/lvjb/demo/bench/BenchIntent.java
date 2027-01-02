package io.lvjb.demo.bench;

/**
 * Typed MVI intents for RenderBenchApp.
 */
public interface BenchIntent {

    final class SelectSuite implements BenchIntent {
        public final BenchState.Suite suite;
        public SelectSuite(BenchState.Suite suite) { this.suite = suite; }
    }

    final class NextSuite implements BenchIntent {}

    final class SetDensity implements BenchIntent {
        public final BenchState.Density density;
        public SetDensity(BenchState.Density density) { this.density = density; }
    }

    final class ToggleAnimate implements BenchIntent {}

    final class ToggleCacheMode implements BenchIntent {}

    final class ToggleAutoCycle implements BenchIntent {}

    final class ResetStats implements BenchIntent {}

    final class Tick implements BenchIntent {
        public final double frameMs;
        public Tick(double frameMs) { this.frameMs = frameMs; }
    }
}
