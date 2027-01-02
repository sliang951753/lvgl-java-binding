package io.lvjb.demo.bench;

import io.lvjb.ui.ReadState;
import io.lvjb.ui.State;

/**
 * Pure MVI Store for RenderBenchApp. Holds private State<BenchState>, exposes
 * ReadState<BenchState> and a single dispatch(BenchIntent) reducer entry point.
 */
public final class BenchStore {

    private final State<BenchState> uiState;

    public BenchStore(BenchState initial) {
        this.uiState = State.of(initial);
    }

    public ReadState<BenchState> state() {
        return uiState;
    }

    public BenchState current() {
        return uiState.peek();
    }

    public void dispatch(BenchIntent intent) {
        if (intent == null) return;
        BenchState cur = uiState.peek();
        if (intent instanceof BenchIntent.SelectSuite) {
            BenchState.Suite target = ((BenchIntent.SelectSuite) intent).suite;
            if (target != null && target != cur.suite) uiState.set(cur.withSuite(target));
        } else if (intent instanceof BenchIntent.NextSuite) {
            uiState.set(cur.withSuite(cur.suite.next()));
        } else if (intent instanceof BenchIntent.SetDensity) {
            BenchState.Density d = ((BenchIntent.SetDensity) intent).density;
            if (d != null && d != cur.density) uiState.set(cur.withDensity(d));
        } else if (intent instanceof BenchIntent.ToggleAnimate) {
            uiState.set(cur.withAnimating(!cur.animating));
        } else if (intent instanceof BenchIntent.ToggleCacheMode) {
            uiState.set(cur.withCacheStatic(!cur.cacheStatic));
        } else if (intent instanceof BenchIntent.ToggleAutoCycle) {
            uiState.set(cur.withAutoCycle(!cur.autoCycle));
        } else if (intent instanceof BenchIntent.ResetStats) {
            uiState.set(cur.withResetStats());
        } else if (intent instanceof BenchIntent.Tick) {
            double ms = Math.max(0.0, ((BenchIntent.Tick) intent).frameMs);
            uiState.set(cur.withTick(ms));
        }
    }
}
