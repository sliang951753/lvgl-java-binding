package io.lvjb.examples;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.generated.LvFlexFlow;
import io.lvjb.generated.LvGridAlign;
import io.lvjb.generated.LvTextAlign;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: style + layout descriptors (M4c), end-to-end through JNI.
 *
 * Builds a card UI styled entirely with declarative blobs:
 * - gradient background + shadow on the card
 * - PRESSED-state background via STYLE_EXT (part/state selector)
 * - font 20 + letter spacing via TEXT_STYLE
 * - flex column layout with gaps; a grow=1 spacer; pct widths
 * - then re-styles the container as a 2x2 grid and places children
 *   with GRID_CELL descriptors — all as ordinary property updates.
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.StyleLayoutExample
 */
public final class StyleLayoutExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 240, "lvjb-style-layout");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        Node card = store.create(WidgetType.OBJ, null);
        card.set(PropId.X, 10).set(PropId.Y, 10)
            .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 220)
            .set(PropId.RADIUS, 12)
            .set(PropId.BG_GRAD, StyleDescriptor.gradient(2 /*vertical*/,
                    Color.rgb(0xF8, 0xF9, 0xFF), Color.rgb(0xD8, 0xE2, 0xF8)))
            .set(PropId.SHADOW, StyleDescriptor.shadow(16, 0, 4, 0,
                    Color.rgb(0x30, 0x40, 0x60), 90))
            .set(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_COLUMN,
                    LvFlexAlign.ALIGN_CENTER, LvFlexAlign.ALIGN_CENTER, LvFlexAlign.ALIGN_START, 8, 0));

        Node title = store.create(WidgetType.LABEL, card);
        title.set(PropId.TEXT, "M4c descriptors")
             .set(PropId.TEXT_STYLE, StyleDescriptor.text(20, LvTextAlign.ALIGN_CENTER, 1, 0))
             .set(PropId.TEXT_COLOR, Color.rgb(0x1A, 0x24, 0x40));

        Node button = store.create(WidgetType.BUTTON, card);
        button.set(PropId.WIDTH, Layout.pct(80)).set(PropId.HEIGHT, 48)
              .set(PropId.RADIUS, 10)
              .set(PropId.STYLE_EXT, StyleDescriptor.ext()
                      .color(StyleDescriptor.selector(StyleDescriptor.PART_MAIN, 0),
                              StyleDescriptor.STYLE_BG_COLOR, Color.rgb(0x33, 0x66, 0xCC))
                      .color(StyleDescriptor.selector(StyleDescriptor.PART_MAIN,
                                      StyleDescriptor.STATE_PRESSED),
                              StyleDescriptor.STYLE_BG_COLOR, Color.rgb(0xCC, 0x55, 0x33))
                      .build());

        Node spacer = store.create(WidgetType.OBJ, card);
        spacer.set(PropId.WIDTH, 1).set(PropId.HEIGHT, 1)
              .set(PropId.OPA, 0)
              .set(PropId.FLEX_ITEM, Layout.flexItem(1));

        Node footer = store.create(WidgetType.LABEL, card);
        footer.set(PropId.TEXT, "flex: column + grow spacer")
              .set(PropId.TEXT_STYLE, StyleDescriptor.text(12, LvTextAlign.ALIGN_CENTER, 0, 0));

        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(120);   // let the render thread apply + draw flex layout

        // re-style: same container becomes a 2x2 grid; children get cells
        card.set(PropId.GRID, Layout.gridContainer(
                new int[]{Layout.gridFr(1), Layout.gridFr(1)},
                new int[]{Layout.gridFr(1), Layout.gridFr(1)}));
        title.set(PropId.GRID_CELL, Layout.gridCell(0, 2, 0, 1,
                LvGridAlign.ALIGN_CENTER, LvGridAlign.ALIGN_CENTER));
        button.set(PropId.GRID_CELL, Layout.gridCell(0, 1, 1, 1,
                LvGridAlign.ALIGN_CENTER, LvGridAlign.ALIGN_CENTER));
        footer.set(PropId.GRID_CELL, Layout.gridCell(1, 1, 1, 1,
                LvGridAlign.ALIGN_CENTER, LvGridAlign.ALIGN_CENTER));
        if (!pump.tick()) throw new AssertionError("expected re-style batch");
        Thread.sleep(120);

        // content-sized label: width follows text
        footer.set(PropId.WIDTH, Layout.contentSize());
        footer.set(PropId.TEXT, "grid 2x2 + content size");
        pump.tick();
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: StyleLayoutExample (gradient/shadow/state-style + flex->grid)");
    }
}
