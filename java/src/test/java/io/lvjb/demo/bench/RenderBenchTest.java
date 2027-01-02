package io.lvjb.demo.bench;

import io.lvjb.runtime.AssetRegistry;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.StateStore;
import io.lvjb.ui.Host;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure JUnit 5 tests for RenderBenchApp MVI state/reducer and full declarative
 * mount/wire verification across all 6 draw-type suites (no native library needed).
 */
class RenderBenchTest {

    private Host host;

    @AfterEach
    void tearDown() {
        if (host != null) {
            host.dispose();
            host = null;
        }
    }

    @Test
    void storeReducerHandlesAllIntentsAndStats() {
        BenchStore store = new BenchStore(BenchState.initial(
                BenchState.Suite.PRIMITIVES, BenchState.Density.LOW));
        assertEquals(BenchState.Suite.PRIMITIVES, store.current().suite);
        assertEquals(BenchState.Density.LOW, store.current().density);
        assertTrue(store.current().animating);
        assertTrue(store.current().cacheStatic);
        assertFalse(store.current().autoCycle);

        store.dispatch(new BenchIntent.Tick(2.0));
        store.dispatch(new BenchIntent.Tick(4.0));
        assertEquals(2, store.current().frame);
        assertEquals(2, store.current().samples);
        assertEquals(3.0, store.current().avgMs(), 1e-6);
        assertEquals(2.0, store.current().minMs, 1e-6);
        assertEquals(4.0, store.current().maxMs, 1e-6);
        assertTrue(store.current().fps() > 300.0);

        store.dispatch(new BenchIntent.ToggleAnimate());
        assertFalse(store.current().animating);
        store.dispatch(new BenchIntent.Tick(5.0));
        assertEquals(2, store.current().frame, "paused animation must not advance frame");

        store.dispatch(new BenchIntent.ToggleCacheMode());
        assertFalse(store.current().cacheStatic);
        assertEquals(0, store.current().samples, "mode switch resets stats");

        store.dispatch(new BenchIntent.SetDensity(BenchState.Density.HIGH));
        assertEquals(BenchState.Density.HIGH, store.current().density);

        store.dispatch(new BenchIntent.NextSuite());
        assertEquals(BenchState.Suite.VECTOR, store.current().suite);

        store.dispatch(new BenchIntent.SelectSuite(BenchState.Suite.ALL_STRESS));
        assertEquals(BenchState.Suite.ALL_STRESS, store.current().suite);

        store.dispatch(new BenchIntent.Tick(10.0));
        store.dispatch(new BenchIntent.ResetStats());
        assertEquals(0, store.current().samples);
        assertEquals(0.0, store.current().avgMs(), 1e-6);
    }

    @Test
    void autoCycleAdvancesSuiteEvery90Frames() {
        BenchStore store = new BenchStore(BenchState.initial(
                BenchState.Suite.PRIMITIVES, BenchState.Density.LOW));
        store.dispatch(new BenchIntent.ToggleAutoCycle());
        assertTrue(store.current().autoCycle);

        for (int i = 0; i < 89; i++) {
            store.dispatch(new BenchIntent.Tick(1.0));
        }
        assertEquals(BenchState.Suite.PRIMITIVES, store.current().suite);
        store.dispatch(new BenchIntent.Tick(1.0));
        assertEquals(BenchState.Suite.VECTOR, store.current().suite);
        assertEquals(1, store.current().samples);
    }

    @Test
    void parseHelpersFallbackCleanly() {
        assertEquals(BenchState.Suite.VECTOR, BenchState.Suite.parse("vector"));
        assertEquals(BenchState.Suite.TYPOGRAPHY, BenchState.Suite.parse("Text Cache"));
        assertEquals(BenchState.Suite.IMAGES, BenchState.Suite.parse("images"));
        assertEquals(BenchState.Suite.BLUR_GLASS, BenchState.Suite.parse("blur_glass"));
        assertEquals(BenchState.Suite.ALL_STRESS, BenchState.Suite.parse("unknown"));
        assertEquals(BenchState.Density.HIGH, BenchState.Density.parse("high"));
        assertEquals(BenchState.Density.MEDIUM, BenchState.Density.parse("bad"));
    }

    @Test
    void benchAssetsProduceValidPngAndGifWireBlobs() {
        byte[] png = BenchAssets.buildSpritePng(0, BenchAssets.SPRITE_SIZE, BenchAssets.SPRITE_SIZE);
        assertTrue(png.length > 64);
        assertEquals((byte) 137, png[0]);
        assertEquals((byte) 'P', png[1]);
        assertEquals((byte) 'N', png[2]);
        assertEquals((byte) 'G', png[3]);

        byte[] gif = BenchAssets.buildAnimatedGif(0, BenchAssets.GIF_SIZE, BenchAssets.GIF_SIZE, BenchAssets.GIF_FRAMES);
        assertTrue(gif.length > 128);
        assertEquals((byte) 'G', gif[0]);
        assertEquals((byte) 'I', gif[1]);
        assertEquals((byte) 'F', gif[2]);
        assertEquals((byte) '8', gif[3]);
        assertEquals((byte) '9', gif[4]);
        assertEquals((byte) 'a', gif[5]);
        assertEquals((byte) 0x3B, gif[gif.length - 1], "GIF trailer byte");

        AssetRegistry reg = new AssetRegistry();
        BenchAssets.registerAll(reg);
        ByteBuffer batch = reg.collectDiff();
        assertNotNull(batch);
        assertTrue(batch.remaining() > 1024);
        assertEquals("J:bench-spr-0.png", BenchAssets.spritePath(0));
        assertEquals("J:bench-gif-0.gif", BenchAssets.gifPath(0));
        assertEquals("J:bench-lottie-0.json", BenchAssets.lottiePath(0));

        byte[] lottie = BenchAssets.buildLottieJson(0);
        assertTrue(lottie.length > 200);
        assertEquals((byte) '{', lottie[0]);
        assertEquals((byte) '}', lottie[lottie.length - 1]);
    }

    @Test
    void everySuiteMountsAndProducesValidWireBatches() {
        BenchStore store = new BenchStore(BenchState.initial(
                BenchState.Suite.PRIMITIVES, BenchState.Density.LOW));
        StateStore stateStore = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        host = new Host(stateStore, dispatcher, () ->
                BenchSuites.render(store.state().get(), store::dispatch));

        for (BenchState.Suite suite : BenchState.Suite.values()) {
            store.dispatch(new BenchIntent.SelectSuite(suite));
            ByteBuffer mount = host.frame(null);
            assertNotNull(mount, "mount batch null for " + suite);
            assertTrue(mount.remaining() > 16, "mount batch unexpectedly empty for " + suite);

            // Advance 2 animated frames and toggle cacheStatic to verify clean reconciliation
            store.dispatch(new BenchIntent.Tick(1.5));
            ByteBuffer step1 = host.frame(null);
            assertNotNull(step1);
            assertTrue(step1.remaining() > 0, "animated diff empty for " + suite);

            store.dispatch(new BenchIntent.ToggleCacheMode());
            store.dispatch(new BenchIntent.Tick(1.2));
            ByteBuffer step2 = host.frame(null);
            assertNotNull(step2);
            assertTrue(step2.remaining() > 0);
        }
    }

    @Test
    void allDensitiesReconcileWithoutKeyCollisions() {
        BenchStore store = new BenchStore(BenchState.initial(
                BenchState.Suite.ALL_STRESS, BenchState.Density.LOW));
        StateStore stateStore = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        host = new Host(stateStore, dispatcher, () ->
                BenchSuites.render(store.state().get(), store::dispatch));

        for (BenchState.Density d : BenchState.Density.values()) {
            store.dispatch(new BenchIntent.SetDensity(d));
            ByteBuffer b = host.frame(null);
            assertNotNull(b);
            assertTrue(b.remaining() > 16);
        }
    }
}
