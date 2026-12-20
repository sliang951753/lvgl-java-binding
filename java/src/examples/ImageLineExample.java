package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Media;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: IMAGE + LINE widgets (W0), end-to-end through JNI.
 *
 * - IMAGE loads a real PNG from disk via LVGL's POSIX fs driver
 *   (Java only passes "A:/abs/path"; the drive letter is platform config)
 * - rotation (0.1-deg units), zoom (256=100%), pivot — all plain props
 * - LINE draws a polyline from a float point-array blob; the array is
 *   heap-owned in C and replaced/freed declaratively
 * - re-sending points replaces the polyline; deleting the node frees it
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.ImageLineExample
 */
public final class ImageLineExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-image-line");

        String png = System.getProperty("lvjb.test.png",
                new java.io.File("build/lvgl-src/tests/micropy_test/test_img_lvgl_logo.png")
                        .getAbsolutePath());

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        Node img = store.create(WidgetType.IMAGE, null);
        img.set(PropId.X, 20).set(PropId.Y, 20)
           .set(PropId.IMG_SRC, Media.imagePath(png));

        Node line = store.create(WidgetType.LINE, null);
        line.set(PropId.X, 10).set(PropId.Y, 120)
            .set(PropId.LINE_POINTS, Media.linePoints(
                    new float[]{0, 80, 160, 240, 300},
                    new float[]{60, 0, 60, 10, 50}))
            .set(PropId.STYLE_EXT, io.lvjb.runtime.StyleDescriptor.ext()
                    .num(0, io.lvjb.runtime.StyleDescriptor.STYLE_BORDER_WIDTH, 0)
                    .build());

        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(150);   // render thread decodes PNG + draws

        // transform the image in place: 45 deg, 150%, pivot at (40,30)
        img.set(PropId.IMG_ANGLE, 450)
           .set(PropId.IMG_ZOOM, 384)
           .set(PropId.IMG_PIVOT, Media.pivot(40, 30));
        // replace the polyline (old heap array freed in C)
        line.set(PropId.LINE_POINTS, Media.linePoints(
                new float[]{0, 150, 300}, new float[]{0, 80, 0}));
        if (!pump.tick()) throw new AssertionError("expected update batch");
        Thread.sleep(120);

        // delete the line: registry hook frees its point array
        store.delete(line);
        if (!pump.tick()) throw new AssertionError("expected delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: ImageLineExample (PNG file src + transform + polyline replace/delete)");
    }
}