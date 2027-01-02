package io.lvjb.demo.bench;

import io.lvjb.runtime.AssetRegistry;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.HostPump;

import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * RenderBenchApp — interactive & automated GPU vs SW renderer benchmark demo.
 *
 * Covers every LVGL draw task type (FILL, BORDER, BOX_SHADOW, LINE, ARC,
 * TRIANGLE, VECTOR, PATTERN, LABEL, LETTER, LAYER), animations, rotated/scaled
 * Tvg_Scene sub-layers, and GPU label/image caching.
 *
 * Usage:
 *   java -Djava.library.path=build/win-sdl-egl -jar dist/demos/RenderBenchApp.jar
 *   DEMO_SELFTEST=1 java ... RenderBenchApp.jar   (cycles all 6 suites + EXAMPLE OK)
 *   -Dbench.suite=all_stress|primitives|vector|typography|transforms|canvas_img|images|blur_glass
 *   -Dbench.density=low|med|high
 *   -Dbench.fps=60            (target FPS; 0 = VSync / unpaced; pair with LVJB_VSYNC=1)
 *   -Dlvjb.demo.frames=120
 */
public final class RenderBenchApp {

    private RenderBenchApp() {}

    public static void main(String[] args) throws Exception {
        boolean selftest = System.getenv("DEMO_SELFTEST") != null;
        int maxFrames = Integer.getInteger("lvjb.demo.frames", selftest ? 35 : 0);
        int vw = Integer.getInteger("lvjb.demo.width", 1280);
        int vh = Integer.getInteger("lvjb.demo.height", 720);
        int targetFps = Integer.getInteger("bench.fps", 60);
        BenchState.Suite startSuite = BenchState.Suite.parse(System.getProperty("bench.suite", "all_stress"));
        BenchState.Density density = BenchState.Density.parse(System.getProperty("bench.density", "med"));

        NativeBridge.loadLibrary();
        NativeBridge.start(vw, vh, "lvjb RenderBench");

        // Register procedural PNG sprites & animated GIFs into the in-memory 'J:' fs
        AssetRegistry assets = new AssetRegistry();
        BenchAssets.registerAll(assets);
        ByteBuffer assetBatch = assets.collectDiff();
        if (assetBatch != null) RuntimePump.submit(assetBatch);

        BenchStore store = new BenchStore(BenchState.initial(startSuite, density));
        StateStore stateStore = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        try (HostPump pump = new HostPump(stateStore, dispatcher, () ->
                BenchSuites.render(store.state().get(), store::dispatch), 64)) {

            if (selftest) {
                runSelfTest(store, pump, Math.max(4, maxFrames / BenchState.Suite.values().length));
                return;
            }

            pump.tick();
            final int[] n = {0};
            pump.runLoop(targetFps, () -> (maxFrames == 0 || n[0] < maxFrames), ms -> {
                store.dispatch(new BenchIntent.Tick(ms));
                n[0]++;
            });
            BenchState fin = store.current();
            System.out.printf(Locale.US, "RENDERBENCH suite=%s density=%s targetFps=%d frames=%d avg=%.2fms (%.1f FPS)%n",
                    fin.suite.name(), fin.density.name(), targetFps, fin.samples, fin.avgMs(), fin.fps());
        } finally {
            NativeBridge.stop();
        }
    }

    private static void runSelfTest(BenchStore store, HostPump pump, int framesPerSuite) throws Exception {
        for (BenchState.Suite suite : BenchState.Suite.values()) {
            store.dispatch(new BenchIntent.SelectSuite(suite));
            for (int f = 0; f < framesPerSuite; f++) {
                long t0 = System.nanoTime();
                pump.tick();
                double ms = (System.nanoTime() - t0) / 1e6;
                store.dispatch(new BenchIntent.Tick(ms));
                Thread.sleep(8);
            }
            BenchState s = store.current();
            System.out.printf(Locale.US, "SUITE %-12s avg=%.2f ms  min=%.2f ms  max=%.2f ms  samples=%d%n",
                    suite.name(), s.avgMs(), s.minMs, s.maxMs, s.samples);
        }
        System.out.println("EXAMPLE OK");
    }
}
