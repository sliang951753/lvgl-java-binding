package io.lvjb.benchmark;

/** Pure-Java benchmark configuration (no LVGL/JNI dependency) so the scene
 *  registry and parameter parsing can be unit-tested without a native lib.
 *  The render backend is chosen externally by the native lib on
 *  java.library.path (build/cm = SW+ThorVG, build/cm-nv = NanoVG). */
public final class BenchConfig {

    /** Feature-stress scenes. Each isolates a render cost class. */
    public enum Scene {
        GRAD("grad"),       // linear / radial gradient fills (pixel-heavy)
        PATTERN("pattern"), // tiled vector pattern fills (many small ops)
        TRANSFORM("transform"), // rotation + scale animation (matrix ops)
        TEXT("text"),       // multi-size CJK+Latin text, rotated/scaled
        SHADOW("shadow"),   // drop shadows (blur — SW CPU vs GPU)
        MIXED("mixed");     // gradient + pattern + transform combined

        public final String id;
        Scene(String id) { this.id = id; }

        public static Scene fromId(String id) {
            for (Scene s : values()) if (s.id.equals(id)) return s;
            throw new IllegalArgumentException("unknown bench.scene: " + id
                    + " (grad|pattern|transform|text|shadow|mixed)");
        }
    }

    public final Scene scene;
    public final int count;   // grid side; count*count objects
    public final int width;
    public final int height;
    public final int frames;

    public BenchConfig(Scene scene, int count, int width, int height, int frames) {
        if (count < 1 || count > 64) throw new IllegalArgumentException("count out of range [1,64]: " + count);
        if (width < 16 || height < 16) throw new IllegalArgumentException("resolution too small");
        if (frames < 1) throw new IllegalArgumentException("frames must be >= 1");
        this.scene = scene; this.count = count; this.width = width; this.height = height; this.frames = frames;
    }

    /** Parse from system properties (bench.scene/count/width/height/frames). */
    public static BenchConfig fromSystemProperties() {
        Scene s = Scene.fromId(System.getProperty("bench.scene", "mixed"));
        int count = Integer.getInteger("bench.count", 14);
        int w = Integer.getInteger("bench.width", 1280);
        int h = Integer.getInteger("bench.height", 720);
        int f = Integer.getInteger("bench.frames", 400);
        return new BenchConfig(s, count, w, h, f);
    }

    public int objects() { return count * count; }

    @Override public String toString() {
        return "GfxBench scene=" + scene.id + " count=" + count + " (" + objects() + " objects) "
                + width + "x" + height + " frames=" + frames;
    }
}