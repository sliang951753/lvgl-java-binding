package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: TTF fonts (M4d), end-to-end through JNI.
 *
 * Java side is pure DATA: register font names -> file paths, define
 * aliases, and attach fallback chains to labels. The font ENGINE lives
 * entirely in the C platform layer (LVGL font manager + FreeType here);
 * swapping engines never touches this file.
 *
 * - register "ubuntu" and "lato" from the pinned LVGL checkout's TTFs
 * - alias "ui" -> "brand" -> "ubuntu" (multi-hop alias resolution in C)
 * - label 1: alias "ui", 24px bold
 * - label 2: fallback chain ["lato", "ubuntu"] — glyphs missing in the
 *   first font fall through the chain (LVGL appends its builtin default)
 * - re-style label 1 to a different size in place (old font reference
 *   released by the font manager)
 * - delete label 2: its font reference is released via the registry hook
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.FontTtfExample
 */
public final class FontTtfExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-fonts");

        String base = System.getProperty("lvjb.fonts.dir", "build/lvgl-src/examples/libs");
        FontRegistry fonts = new FontRegistry();
        fonts.register("ubuntu", base + "/tiny_ttf/Ubuntu-Medium.ttf")
             .register("lato", base + "/freetype/Lato-Regular.ttf")
             .alias("brand", "ubuntu")
             .alias("ui", "brand");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.X, 16).set(PropId.Y, 24)
             .set(PropId.TEXT, "Ubuntu via alias, 24px bold")
             .set(PropId.TEXT_COLOR, Color.rgb(0x20, 0x30, 0x50))
             .set(PropId.FONT, FontRegistry.font("ui", 24,
                     FontRegistry.STYLE_BOLD, FontRegistry.KERNING_NORMAL));

        Node body = store.create(WidgetType.LABEL, null);
        body.set(PropId.X, 16).set(PropId.Y, 80)
            .set(PropId.TEXT, "Lato primary, Ubuntu fallback")
            .set(PropId.TEXT_COLOR, Color.rgb(0x50, 0x60, 0x80))
            .set(PropId.FONT, FontRegistry.font("lato", 18, "ubuntu"));

        // registrations first (pseudo node 0), then the widget tree
        submitFontConfig(fonts);
        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(150);   // render thread: FreeType loads + draws glyphs

        // in-place re-style: 24px bold -> 16px normal (old ref released)
        title.set(PropId.FONT, FontRegistry.font("ui", 16));
        title.set(PropId.TEXT, "Same alias, re-styled 16px");
        if (!pump.tick()) throw new AssertionError("expected re-style batch");
        Thread.sleep(120);

        // deleting the node releases its font reference in C
        store.delete(body);
        if (!pump.tick()) throw new AssertionError("expected delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: FontTtfExample (register/alias/fallback via font manager)");
    }

    private static void submitFontConfig(FontRegistry fonts) {
        java.nio.ByteBuffer cfg = fonts.collectDiff();
        if (cfg == null) throw new AssertionError("expected font config batch");
        RuntimePump.submit(cfg);
    }
}