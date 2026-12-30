package io.lvjb.examples;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: RichEdit (B1, lesson 142) — editable rich-text widget extending the
 * native lv_spangroup via PUBLIC API only (no LVGL source edits, no private
 * headers). Plan A: Java owns content/logic; C renders per-span styled text.
 *
 * - register the built-in Maple Mono monospace variants (regular/bold/italic/
 *   bolditalic) under "mono" + "-bold/-italic/-bolditalic" alias names
 * - SPANS: per-span ARGB color + pixel font size + bold/italic/underline flags
 * - FONT_FAMILY selects the family (default "mono"); variants resolve by flags
 * - in-place replace (old fonts released) + delete (fonts released via hook)
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes:build/example-classes \
 *      io.lvjb.examples.RichEditShowcase
 */
public final class RichEditShowcase {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(480, 320, "lvjb-richedit");

        String dir = System.getProperty("lvjb.maple.dir", "assets/fonts");
        FontRegistry fonts = new FontRegistry();
        fonts.register("mono", dir + "/MapleMono-Regular.ttf")
             .register("mono-bold", dir + "/MapleMono-Bold.ttf")
             .register("mono-italic", dir + "/MapleMono-Italic.ttf")
             .register("mono-bolditalic", dir + "/MapleMono-BoldItalic.ttf");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 480).set(PropId.HEIGHT, 320)
          .set(PropId.BG_COLOR, Color.rgb(0x1E, 0x1E, 0x2E));

        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.X, 16).set(PropId.Y, 12)
             .set(PropId.TEXT, "RichEdit: Maple Mono, per-span color/size/style")
             .set(PropId.TEXT_COLOR, Color.rgb(0xCD, 0xD6, 0xF4));

        // a code-like snippet: keyword bold blue, string green, comment italic gray
        Node re = store.create(WidgetType.SPAN, null);
        re.set(PropId.X, 16).set(PropId.Y, 48)
          .set(PropId.WIDTH, 448).set(PropId.HEIGHT, 220)
          .set(PropId.FONT_FAMILY, "mono");
        re.set(PropId.SPANS, Display.spans(
                new String[]{ "public ", "class ", "Demo ", "{ ", "String ", "s ", "= ",
                              "\"hello\"", "; ", "/* comment */", " }" },
                new int[]{ 0xFFCBA6F7, 0xFFCBA6F7, 0xFF89B4FA, 0xFFA6ADC8, 0xFF89B4FA,
                           0xFFA6ADC8, 0xFFA6ADC8, 0xFFA6E3A1, 0xFFA6ADC8, 0xFF6C7086, 0xFFA6ADC8 },
                new int[]{ 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18 },
                new int[]{ 1, 1, 0, 0, 0, 0, 0, 0, 0, 2, 0 }));   /* bold kw, italic comment */

        submitFontConfig(fonts);
        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(200);   // render thread: FreeType loads Maple Mono + draws glyphs

        if (System.getProperty("richedit.visual.hold") != null) {
            for (int i = 0; i < 100000; i++) Thread.sleep(16);   // SDL screenshot inspection
        }

        // B2 (lesson 143): incremental edits — no full rebuild.
        // replace span 7 (the "hello" string) in place with a new literal
        re.set(PropId.SPAN_SET_AT, Display.spanAt(7, 0xFFF9E2AF, 18, 0, "\"world\""));
        if (!pump.tick()) throw new AssertionError("expected span-set batch");
        // append a trailing comment span (index == count)
        re.set(PropId.SPAN_SET_AT, Display.spanAt(11, 0xFF6C7086, 18, 2, " // edited"));
        if (!pump.tick()) throw new AssertionError("expected span-append batch");
        // delete span 3 (the "{ " punctuation), shifting the rest
        re.set(PropId.SPAN_DELETE_AT, 3);
        if (!pump.tick()) throw new AssertionError("expected span-delete batch");
        Thread.sleep(150);

        // in-place replace: a single bold-italic amber span (old fonts released)
        re.set(PropId.SPANS, Display.spans(
                new String[]{ "Replaced: bold-italic Maple Mono" },
                new int[]{ 0xFFFAB387 }, new int[]{ 20 }, new int[]{ 3 }));
        if (!pump.tick()) throw new AssertionError("expected replace batch");
        Thread.sleep(150);

        // deleting the node releases its font references in C (LV_EVENT_DELETE hook)
        store.delete(re);
        if (!pump.tick()) throw new AssertionError("expected delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: RichEditShowcase (spans color/size/bold/italic + incremental edit via Maple Mono)");
    }

    private static void submitFontConfig(FontRegistry fonts) {
        java.nio.ByteBuffer cfg = fonts.collectDiff();
        if (cfg == null) throw new AssertionError("expected font config batch");
        RuntimePump.submit(cfg);
    }
}