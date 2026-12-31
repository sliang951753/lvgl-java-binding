package io.lvjb.benchmark;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Pure-Java contract for the benchmark config / scene registry (no native lib). */
class GfxBenchConfigTest {

    @Test void sceneRegistryRoundTrips() {
        for (BenchConfig.Scene s : BenchConfig.Scene.values()) {
            assertSame(s, BenchConfig.Scene.fromId(s.id));
        }
        assertEquals(6, BenchConfig.Scene.values().length);
        assertThrows(IllegalArgumentException.class, () -> BenchConfig.Scene.fromId("nope"));
    }

    @Test void objectCountIsGridSquared() {
        BenchConfig c = new BenchConfig(BenchConfig.Scene.MIXED, 14, 1280, 720, 400);
        assertEquals(196, c.objects());
        assertEquals(2304, new BenchConfig(BenchConfig.Scene.GRAD, 48, 3840, 2160, 90).objects());
    }

    @Test void rejectsOutOfRangeParameters() {
        assertThrows(IllegalArgumentException.class,
                () -> new BenchConfig(BenchConfig.Scene.TEXT, 0, 1280, 720, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new BenchConfig(BenchConfig.Scene.TEXT, 65, 1280, 720, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new BenchConfig(BenchConfig.Scene.TEXT, 10, 8, 720, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new BenchConfig(BenchConfig.Scene.TEXT, 10, 1280, 720, 0));
    }

    @Test void defaultsParseFromSystemProperties() {
        String prev = System.getProperty("bench.scene");
        try {
            System.clearProperty("bench.scene");
            BenchConfig c = BenchConfig.fromSystemProperties();
            assertEquals(BenchConfig.Scene.MIXED, c.scene);
            assertEquals(14, c.count);
            assertEquals(1280, c.width);
            assertEquals(720, c.height);
            assertEquals(400, c.frames);
        } finally {
            if (prev != null) System.setProperty("bench.scene", prev);
        }
    }

    @Test void toStringReportsSceneAndObjects() {
        BenchConfig c = new BenchConfig(BenchConfig.Scene.SHADOW, 30, 3840, 2160, 60);
        String s = c.toString();
        assertTrue(s.contains("shadow"));
        assertTrue(s.contains("900 objects"));
        assertTrue(s.contains("3840x2160"));
    }
}