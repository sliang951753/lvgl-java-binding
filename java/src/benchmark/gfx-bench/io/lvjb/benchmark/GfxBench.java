package io.lvjb.benchmark;

import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.ui.CanvasEl;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.HostPump;
import io.lvjb.ui.State;

/** GfxBench — a standalone render-throughput benchmark app, parallel to the
 *  full-app demos (java/src/demo) and feature examples (java/src/examples).
 *
 *  It stresses the LVGL draw pipeline feature-by-feature (gradient / pattern /
 *  transform / text / shadow / mixed) with per-frame rotation+scale animation and
 *  NO frame-rate cap, so the native LVJB_PERF hook reports the true lv_timer_handler
 *  render cost. The backend under test is selected by the native lib on
 *  java.library.path: build/cm (SW + ThorVG) vs build/cm-nv (NanoVG / GPU).
 *
 *  Run:  tools/run-benchmark.sh [scene] [count] [width] [height] [frames]
 *  Self-test (gate): BENCH_SELFTEST=1 -> bounded frames over every scene, prints
 *  "BENCHMARK OK". Pure config logic is unit-tested in GfxBenchConfigTest. */
public final class GfxBench {

    private static void runScene(BenchConfig cfg) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(cfg.width, cfg.height, "GfxBench " + cfg.scene.id);
        try {
            State<Integer> frame = State.of(0);
            StateStore rs = new StateStore();
            EventDispatcher disp = new EventDispatcher();
            final Host[] hr = new Host[1];
            try (HostPump pump = new HostPump(rs, disp, () -> {
                float ang = frame.get() * 3f;
                if (cfg.scene == BenchConfig.Scene.SHADOW) return BenchScenes.shadowGrid(cfg, ang);
                CanvasEl canvas = El.canvas().width(cfg.width).height(cfg.height).draw((g, sz) -> {
                    if (cfg.scene == BenchConfig.Scene.TEXT) BenchScenes.textScene(g, sz, ang);
                    else BenchScenes.vectorScene(g, sz, cfg, ang);
                });
                return El.box().fillMaxSize().bgColor(0xFF101010).children(canvas);
            }, HostPump.DEFAULT_EVENT_BUF_RECORDS)) {
                hr[0] = pump.host();
                pump.tick();
                System.out.println("GFXBENCH RUNNING " + cfg);
                long t0 = System.nanoTime();
                for (int i = 0; i < cfg.frames; i++) {
                    frame.set(i);
                    // Backpressure: at high resolution the render queue/pool can fill
                    // faster than the bridge drains it. Wait + retry instead of crashing;
                    // keeps the queue saturated so LVJB_PERF measures real render cost.
                    for (int attempt = 0; ; attempt++) {
                        try { pump.tick(); break; }
                        catch (IllegalStateException queueFull) {
                            if (attempt > 4000) throw queueFull;
                            Thread.sleep(3);
                        }
                    }
                }
                long t1 = System.nanoTime();
                System.out.println("GFXBENCH WALL " + cfg.frames + " frames in "
                        + (t1 - t0) / 1_000_000 + " ms (submit loop)");
            }
        } finally {
            NativeBridge.stop();
        }
    }

    private static void selfTest() throws Exception {
        // Bounded smoke over every scene path; small grid so it is fast + within
        // the bridge queue/pool limits. Exercises config, all renderers, animation.
        for (BenchConfig.Scene s : BenchConfig.Scene.values()) {
            BenchConfig cfg = new BenchConfig(s, 6, 640, 480, 8);
            runScene(cfg);
        }
        System.out.println("BENCHMARK OK");
    }

    public static void main(String[] args) throws Exception {
        if (System.getenv("BENCH_SELFTEST") != null) { selfTest(); return; }
        BenchConfig cfg = BenchConfig.fromSystemProperties();
        runScene(cfg);
        System.out.println("GFXBENCH DONE");
    }
}