package io.lvjb.examples;

import io.lvjb.runtime.AssetRegistry;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Media2;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: media & code widgets (W4) + jar-packed assets (Plan A).
 *
 * The logo PNG, bulb GIF and lottie JSON live in this example's CLASSPATH
 * (java/src/main/resources/assets/ — inside the jar when packaged). Java
 * reads them with getResourceAsStream and registers name->bytes; the C
 * side serves them through the in-memory 'J:' fs driver. Zero upcalls:
 * the bytes cross JNI once, as data.
 *
 * - IMAGE src "J:logo" (real PNG decode from jar bytes)
 * - ANIMIMAGE: two frames from the same asset, duration/repeat/start
 * - IMAGEBUTTON: released-state middle image from "J:logo"
 * - QRCODE / BARCODE: payload + colors/scale
 * - GIF: "J:bulb" playback, pause/resume/restart
 * - LOTTIE: draw-buffer size + "J:approve" json via ThorVG
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.MediaExample
 */
public final class MediaExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "lvjb-media");

        // --- jar assets: read HERE in Java, register as data ---
        AssetRegistry assets = new AssetRegistry();
        assets.registerResource("logo", "/assets/logo.png")
              .registerResource("bulb", "/assets/bulb.gif")
              .registerResource("approve", "/assets/approve.json");
        java.nio.ByteBuffer cfg = assets.collectDiff();
        if (cfg == null) throw new AssertionError("expected asset config batch");
        RuntimePump.submit(cfg);

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        // --- image from jar bytes ---
        Node img = store.create(WidgetType.IMAGE, null);
        img.set(PropId.X, 10).set(PropId.Y, 10)
           .set(PropId.IMG_SRC, AssetRegistry.path("logo"));

        // --- animimage: same asset twice (v1 demo), 900ms, 3 loops ---
        Node anim = store.create(WidgetType.ANIMIMAGE, null);
        anim.set(PropId.X, 170).set(PropId.Y, 10)
            .set(PropId.ANIM_FRAMES, Media2.animFrames(
                    AssetRegistry.path("logo"), AssetRegistry.path("logo")))
            .set(PropId.ANIM_DURATION, 900)
            .set(PropId.ANIM_REPEAT, 3)
            .set(PropId.ANIM_START, 1);

        // --- imagebutton ---
        Node ibtn = store.create(WidgetType.IMAGEBUTTON, null);
        ibtn.set(PropId.X, 10).set(PropId.Y, 150)
            .set(PropId.IMGBTN_SRC, Media2.imageButtonSrc(
                    0, null, AssetRegistry.path("logo"), null));

        // --- qrcode ---
        Node qr = store.create(WidgetType.QRCODE, null);
        qr.set(PropId.X, 170).set(PropId.Y, 150)
          .set(PropId.QR_SIZE, 100)
          .set(PropId.QR_DATA, "https://lvgl.io")
          .set(PropId.QR_DARK, Color.of(0xFF203040)).set(PropId.QR_LIGHT, Color.of(0xFFF0F0F0));

        // --- barcode (explicit height: non-tiled fit needs it) ---
        Node bc = store.create(WidgetType.BARCODE, null);
        bc.set(PropId.X, 10).set(PropId.Y, 280).set(PropId.HEIGHT, 40)
          .set(PropId.BC_DATA, "12345678")
          .set(PropId.BC_SCALE, 2);

        // --- gif from jar bytes ---
        Node gif = store.create(WidgetType.GIF, null);
        gif.set(PropId.X, 170).set(PropId.Y, 280)
           .set(PropId.GIF_SRC, AssetRegistry.path("bulb"));

        // --- lottie from jar bytes (buffer first, then src) ---
        Node lottie = store.create(WidgetType.LOTTIE, null);
        lottie.set(PropId.X, 10).set(PropId.Y, 360)
              .set(PropId.LOTTIE_SIZE, Media2.lottieSize(96, 96))
              .set(PropId.LOTTIE_SRC, AssetRegistry.path("approve"));

        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(250);

        // declarative media control: pause gif, swap anim frames
        gif.set(PropId.GIF_PAUSE, 1);
        anim.set(PropId.ANIM_FRAMES, Media2.animFrames(AssetRegistry.path("logo")));
        if (!pump.tick()) throw new AssertionError("expected control batch");
        Thread.sleep(100);
        gif.set(PropId.GIF_PAUSE, 0).set(PropId.GIF_RESTART, 1);
        if (!pump.tick()) throw new AssertionError("expected resume batch");
        Thread.sleep(100);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: MediaExample (jar assets via 'J:' fs + animimage/imagebutton/qrcode/barcode/gif/lottie)");
    }
}