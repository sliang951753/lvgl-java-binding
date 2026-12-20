package io.lvjb.examples;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.generated.LvFlexFlow;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: D0 declarative foundations — the C-side groundwork under U1.
 *
 *   panel 1: SAVE/RESTORE scope stack (ops 42/43) with CONCAT semantics —
 *            outer translate, nested translate+rotate+scale, restore to
 *            identity. Same primitive drawn in every scope.
 *   panel 2: FONT_BOUND (0x80) self-drawn CJK text — the VECTOR node's
 *            FONT-prop TTF binding feeds DisplayList text ops. Re-sending
 *            the list never recreates the font (C test pins identity).
 *   panel 3: SIZE_CHANGED (bit14) — a flex_grow VECTOR canvas learns its
 *            layout-computed size via TYPE_SIZE records and redraws its
 *            content to fit. Java-set sizes are echo-suppressed; only
 *            layout truth arrives (the D0 spike contract).
 *
 * Pixel-asserted on the C side: test_d0_scope_transform (scope nesting,
 * transform persistence across recompiles, malformed-stack rejection),
 * test_d0_dl_ttf (TTF glyphs, binding identity), test_size_changed_spike.
 *
 * Run headless: java -Djava.library.path=build/cm -cp build/classes \
 *                   io.lvjb.examples.DeclarativeFoundationExample
 * Interactive:  DECL_FOUNDATION_INTERACTIVE=1 ... (SDL port)
 */
public final class DeclarativeFoundationExample {

    private static final Color BG    = Color.rgb(0x12, 0x16, 0x22);
    private static final Color CARD  = Color.rgb(0x20, 0x26, 0x38);
    private static final Color LINE  = Color.rgb(0x40, 0x4A, 0x66);
    private static final Color TXT   = Color.rgb(0x90, 0x9A, 0xB8);
    private static final Color BLUE  = Color.rgb(0x30, 0x80, 0xD0);
    private static final Color GREEN = Color.rgb(0x30, 0xB0, 0x60);
    private static final Color RED   = Color.rgb(0xE0, 0x50, 0x38);
    private static final Color AMBER = Color.rgb(0xFF, 0xC1, 0x07);

    /** The one primitive reused in every scope: an L-tick + square so
     *  rotation/scale are visually obvious. */
    private static DisplayList.Builder glyph(DisplayList.Builder b, Color c) {
        return b.beginPath(0).appendRect(0, 0, 24, 24, 4, 4).close().fill(c)
                .beginPath(0).moveTo(0, 30).lineTo(24, 30)
                .stroke(3f, c, 0, 0).close();
    }

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("DECL_FOUNDATION_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "D0: declarative foundations");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 16);

        // CJK font: repo-local subset of Noto Sans SC (SIL OFL), extracted
        // from the device's NotoSansCJK-Regular.ttc face 0 + pyftsubset.
        String cjkPath = System.getProperty("lvjb.cjk.font",
                "assets/fonts/NotoSansSC-subset.ttf");
        FontRegistry fonts = new FontRegistry();
        fonts.register("cjk", cjkPath);
        RuntimePump.submit(fonts.collectDiff());

        Node bg = store.create(WidgetType.OBJ, null);
        bg.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 480).set(PropId.BG_COLOR, BG);
        Node title = store.create(WidgetType.LABEL, null);
        title.set(PropId.TEXT, "D0: scope stack / CJK draw / size feedback")
             .set(PropId.X, 10).set(PropId.Y, 6)
             .set(PropId.TEXT_COLOR, Color.rgb(0xD0, 0xD8, 0xF0));

        // ---- panel 1: SAVE/RESTORE with concat semantics ------------------
        Node cap1 = store.create(WidgetType.LABEL, null);
        cap1.set(PropId.TEXT, "42/43 save+restore, concat scopes")
            .set(PropId.X, 12).set(PropId.Y, 28).set(PropId.TEXT_COLOR, TXT);
        Node p1 = store.create(WidgetType.VECTOR, null);
        p1.set(PropId.X, 10).set(PropId.Y, 44)
          .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 120);
        DisplayList.Builder b1 = DisplayList.builder()
                .rect(0, 0, 300, 120, 8, CARD, 0, null, LINE, 1, true);
        b1.save().translate(16, 20);  glyph(b1, GREEN);   // T(16,20)
        b1.save().translate(80, 0);   glyph(b1, BLUE);    // +T(80,0) concat
        b1.save().translate(70, 6).rotate(20).scale(1.2f, 1.2f);
        glyph(b1, AMBER);                               // +rotate+scale
        b1.restore();                                   // back to blue scope
        b1.translate(70, 44);         glyph(b1, RED);    // concat on restored
        b1.restore().restore();                         // fully unwound
        b1.save().translate(240, 70); glyph(b1, TXT); b1.restore();
        p1.set(PropId.DISPLAY_LIST, b1.build().bytes());

        // ---- panel 2: FONT_BOUND CJK self-drawn text ----------------------
        Node cap2 = store.create(WidgetType.LABEL, null);
        cap2.set(PropId.TEXT, "0x80 FONT_BOUND: TTF in display lists")
            .set(PropId.X, 12).set(PropId.Y, 172).set(PropId.TEXT_COLOR, TXT);
        Node p2 = store.create(WidgetType.VECTOR, null);
        p2.set(PropId.X, 10).set(PropId.Y, 188)
          .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 110)
          .set(PropId.FONT, FontRegistry.font("cjk", 24));
        p2.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 0, 300, 110, 8, CARD, 0, null, LINE, 1, true)
                .text(14, 12, DisplayList.FONT_BOUND, 0,
                      Color.rgb(0xE8, 0xEA, 0xF0), "你好世界")
                .text(14, 48, DisplayList.FONT_BOUND, 0, AMBER, "自绘图形")
                .textExt(150, 48, 140, 40, DisplayList.FONT_BOUND, 0, TXT,
                         0, 0, 0, 0, "声明式")
                .text(14, 88, 12, 0, TXT, "montserrat still works")
                .build().bytes());

        // ---- panel 3: SIZE_CHANGED-driven canvas ---------------------------
        Node cap3 = store.create(WidgetType.LABEL, null);
        cap3.set(PropId.TEXT, "bit14 SIZE_CHANGED: layout -> redraw")
            .set(PropId.X, 12).set(PropId.Y, 306).set(PropId.TEXT_COLOR, TXT);
        Node row = store.create(WidgetType.OBJ, bg);
        row.set(PropId.X, 10).set(PropId.Y, 322)
           .set(PropId.WIDTH, 300).set(PropId.HEIGHT, 100)
           .set(PropId.BG_COLOR, CARD).set(PropId.PAD_ALL, 6)
           .set(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_ROW,
                   LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_CENTER,
                   LvFlexAlign.ALIGN_START, 0, 8));
        Node fixed = store.create(WidgetType.OBJ, row);
        fixed.set(PropId.WIDTH, 80).set(PropId.HEIGHT, 60)
             .set(PropId.BG_COLOR, LINE);
        Node canvas = store.create(WidgetType.VECTOR, row);
        canvas.set(PropId.HEIGHT, 60)
              .set(PropId.FLEX_ITEM, Layout.flexItem(1))
              .setEvents(EventMask.SIZE_CHANGED);
        final int[] seen = new int[2];
        dispatcher.on(canvas.id(), EventMask.SIZE_CHANGED, e -> {
            seen[0] = e.payload0;
            seen[1] = e.payload1;
            // Compose-style Canvas { ctx, size in }: redraw to fit the
            // layout-computed size. Java-set W/H never echoes back, so
            // this listener only fires on real layout truth.
            canvas.set(PropId.DISPLAY_LIST, DisplayList.builder()
                    .rect(0, 0, e.payload0, e.payload1, 6,
                          Color.rgb(0x1A, 0x2A, 0x3A), 0, null, BLUE, 1, true)
                    .fillRect(4, e.payload1 - 14, Math.max(8, e.payload0 - 8), 10,
                              3, GREEN)
                    .text(6, 6, 12, 0, Color.rgb(0xE8, 0xEA, 0xF0),
                          e.payload0 + "x" + e.payload1)
                    .build().bytes());
        });

        if (!pump.tick()) throw new AssertionError("initial batch");
        // layout pass + event round-trip: pump until the size lands
        long t0 = System.currentTimeMillis();
        while (seen[0] == 0 && System.currentTimeMillis() - t0 < 3000) {
            pump.tick();
            Thread.sleep(16);
        }
        if (seen[0] <= 100 || seen[1] != 60)
            throw new AssertionError("SIZE_CHANGED not delivered: "
                    + seen[0] + "x" + seen[1]);
        // the redraw batch triggered by the listener must flush too
        pump.tick();
        Thread.sleep(150);

        // re-send panel 2's list with different text: font binding identity
        // is pinned by the C test; here we just exercise the path end-to-end
        p2.set(PropId.DISPLAY_LIST, DisplayList.builder()
                .rect(0, 0, 300, 110, 8, CARD, 0, null, LINE, 1, true)
                .text(14, 12, DisplayList.FONT_BOUND, 0,
                      Color.rgb(0xE8, 0xEA, 0xF0), "状态驱动")
                .text(14, 48, DisplayList.FONT_BOUND, 0, GREEN, "画布尺寸")
                .textExt(150, 48, 140, 40, DisplayList.FONT_BOUND, 0, TXT,
                         0, 0, 0, 0, "中文字体")
                .text(14, 88, 12, 0, TXT, "same binding, new glyphs")
                .build().bytes());
        if (!pump.tick()) throw new AssertionError("re-send batch");
        Thread.sleep(120);

        if (interactive) {
            System.out.println("DECL FOUNDATION RUNNING (interactive)");
            long ti = System.currentTimeMillis();
            while (System.currentTimeMillis() - ti < 120_000) {
                pump.tick();
                Thread.sleep(16);
            }
        }

        store.delete(p1); store.delete(p2); store.delete(canvas);
        store.delete(fixed); store.delete(row);
        if (!pump.tick()) throw new AssertionError("delete batch");
        Thread.sleep(80);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: DeclarativeFoundationExample "
                + "(scope stack + CJK draw + size-driven canvas " + seen[0] + "x" + seen[1] + ")");
    }
}