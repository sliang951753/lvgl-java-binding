package io.lvjb.examples;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvButtonmatrixCtrl;
import io.lvjb.generated.LvChartAxis;
import io.lvjb.generated.LvChartType;
import io.lvjb.generated.LvDir;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.generated.LvFlexFlow;
import io.lvjb.generated.LvKeyboardMode;
import io.lvjb.generated.LvRollerMode;
import io.lvjb.generated.LvScaleMode;
import io.lvjb.runtime.AssetRegistry;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.Composites;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.DisplayList;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.Forms;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.Media;
import io.lvjb.runtime.Media2;
import io.lvjb.runtime.Nav;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.WidgetType;

/**
 * Comprehensive showcase: 4 tabs, 30+ widgets, jar assets, vector overlay,
 * events, layout, styles — nearly every implemented feature in one demo.
 *
 * Runs interactively on SDL (X11) or headless (assertions + exit).
 * Headless: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.ShowcaseExample
 * SDL/X11:  java -Djava.library.path=build/cm-sdl -cp build/classes io.lvjb.examples.ShowcaseExample
 */
public final class ShowcaseExample {
    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("SHOWCASE_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(480, 640, "LVGL Showcase");

        // --- jar assets (Plan A: Java reads, C serves via 'J:' fs) ---
        AssetRegistry assets = new AssetRegistry();
        assets.registerResource("logo", "/assets/logo.png")
              .registerResource("bulb", "/assets/bulb.gif")
              .registerResource("approve", "/assets/approve.json");
        java.nio.ByteBuffer cfg = assets.collectDiff();
        if (cfg == null) throw new AssertionError("asset batch");
        RuntimePump.submit(cfg);

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();
        RuntimePump pump = new RuntimePump(store, dispatcher, 64);

        // === TABVIEW (full screen) ===
        Node tabs = store.create(WidgetType.TABVIEW, null);
        tabs.set(PropId.WIDTH, 480).set(PropId.HEIGHT, 640)
            .set(PropId.TAB_BAR_POS, LvDir.TOP)
            .set(PropId.TAB_BAR_SIZE, 44);

        Node p1 = store.create(WidgetType.TAB_PAGE, tabs);
        p1.set(PropId.TEXT, "Overview");
        Node p2 = store.create(WidgetType.TAB_PAGE, tabs);
        p2.set(PropId.TEXT, "Form");
        Node p3 = store.create(WidgetType.TAB_PAGE, tabs);
        p3.set(PropId.TEXT, "Data");
        Node p4 = store.create(WidgetType.TAB_PAGE, tabs);
        p4.set(PropId.TEXT, "Visual");

        // ===================== TAB 1: OVERVIEW =====================
        // Gradient header
        Node header = store.create(WidgetType.OBJ, p1);
        header.set(PropId.X, 0).set(PropId.Y, 0)
              .set(PropId.WIDTH, 480).set(PropId.HEIGHT, 70)
              .set(PropId.BG_GRAD, StyleDescriptor.gradient(2,
                      Color.rgb(0x1A, 0x23, 0x7E), Color.rgb(0x00, 0x96, 0x88)))
              .set(PropId.RADIUS, 0);
        Node title = store.create(WidgetType.LABEL, header);
        title.set(PropId.TEXT, "LVGL Java Binding")
             .set(PropId.ALIGN, LvAlign.CENTER)
             .set(PropId.TEXT_COLOR, Color.rgb(0xFF, 0xFF, 0xFF))
             .set(PropId.TEXT_STYLE, StyleDescriptor.text(24, 1, 0, 0));

        // Flex row of stat cards
        Node cardRow = store.create(WidgetType.OBJ, p1);
        cardRow.set(PropId.X, 10).set(PropId.Y, 80)
               .set(PropId.WIDTH, 460).set(PropId.HEIGHT, 70)
               .set(PropId.FLEX, Layout.flexContainer(
                       LvFlexFlow.FLOW_ROW, LvFlexAlign.ALIGN_SPACE_EVENLY,
                       LvFlexAlign.ALIGN_CENTER, LvFlexAlign.ALIGN_CENTER, 0, 8));
        String[][] stats = {{"Widgets", "33"}, {"Tests", "84"}, {"Examples", "15"}};
        for (String[] s : stats) {
            Node card = store.create(WidgetType.OBJ, cardRow);
            card.set(PropId.WIDTH, 130).set(PropId.HEIGHT, 60)
                .set(PropId.RADIUS, 8)
                .set(PropId.BG_COLOR, Color.rgb(0xE8, 0xEA, 0xF6))
                .set(PropId.FLEX, Layout.flexContainer(
                        LvFlexFlow.FLOW_COLUMN, LvFlexAlign.ALIGN_CENTER,
                        LvFlexAlign.ALIGN_CENTER, LvFlexAlign.ALIGN_CENTER, 2, 0))
                .set(PropId.FLEX_ITEM, Layout.flexItem(1));
            Node cv = store.create(WidgetType.LABEL, card);
            cv.set(PropId.TEXT, s[1])
              .set(PropId.TEXT_COLOR, Color.rgb(0x1A, 0x23, 0x7E))
              .set(PropId.TEXT_STYLE, StyleDescriptor.text(20, 1, 0, 0));
            Node cl = store.create(WidgetType.LABEL, card);
            cl.set(PropId.TEXT, s[0])
              .set(PropId.TEXT_COLOR, Color.rgb(0x60, 0x60, 0x60));
        }

        // Jar image with rotation
        Node img = store.create(WidgetType.IMAGE, p1);
        img.set(PropId.X, 20).set(PropId.Y, 170)
           .set(PropId.IMG_SRC, AssetRegistry.path("logo"))
           .set(PropId.IMG_ZOOM, 200)
           .set(PropId.IMG_ANGLE, 150);  // 15 degrees

        // Click counter button + label
        Node clickBtn = store.create(WidgetType.BUTTON, p1);
        clickBtn.set(PropId.X, 200).set(PropId.Y, 170)
                .set(PropId.WIDTH, 140).set(PropId.HEIGHT, 50)
                .set(PropId.TEXT, "Click me!");
        clickBtn.enableEvents(EventMask.CLICKED);
        Node clickLabel = store.create(WidgetType.LABEL, p1);
        clickLabel.set(PropId.X, 200).set(PropId.Y, 230)
                  .set(PropId.TEXT, "clicks: 0");
        final int[] clicks = {0};
        dispatcher.on(clickBtn.id(), EventMask.CLICKED, e -> {
            clicks[0]++;
            clickLabel.set(PropId.TEXT, "clicks: " + clicks[0]);
        });

        // Theme toggle switch
        Node themeSwitch = store.create(WidgetType.SWITCH, p1);
        themeSwitch.set(PropId.X, 370).set(PropId.Y, 175);
        themeSwitch.enableEvents(EventMask.VALUE_CHANGED);
        Node themeLabel = store.create(WidgetType.LABEL, p1);
        themeLabel.set(PropId.X, 360).set(PropId.Y, 210)
                  .set(PropId.TEXT, "Light");
        final boolean[] dark = {false};
        dispatcher.on(themeSwitch.id(), EventMask.VALUE_CHANGED, e -> {
            dark[0] = e.payload0 != 0;
            themeLabel.set(PropId.TEXT, dark[0] ? "Dark" : "Light");
            Color bg = dark[0] ? Color.rgb(0x20, 0x20, 0x30) : Color.rgb(0xFF, 0xFF, 0xFF);
            Color fg = dark[0] ? Color.rgb(0xE0, 0xE0, 0xE0) : Color.rgb(0x22, 0x22, 0x22);
            p1.set(PropId.BG_COLOR, bg);
            clickLabel.set(PropId.TEXT_COLOR, fg);
            themeLabel.set(PropId.TEXT_COLOR, fg);
        });

        // Slider + arc + bar
        Node slider = store.create(WidgetType.SLIDER, p1);
        slider.set(PropId.X, 20).set(PropId.Y, 280).set(PropId.WIDTH, 280)
              .set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 100).set(PropId.VALUE, 60);
        slider.enableEvents(EventMask.VALUE_CHANGED);
        Node sliderLabel = store.create(WidgetType.LABEL, p1);
        sliderLabel.set(PropId.X, 320).set(PropId.Y, 280).set(PropId.TEXT, "60");
        dispatcher.on(slider.id(), EventMask.VALUE_CHANGED, e ->
            sliderLabel.set(PropId.TEXT, String.valueOf(e.payload0)));

        Node arc = store.create(WidgetType.ARC, p1);
        arc.set(PropId.X, 20).set(PropId.Y, 320)
           .set(PropId.WIDTH, 100).set(PropId.HEIGHT, 100)
           .set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 100).set(PropId.VALUE, 75);

        Node bar = store.create(WidgetType.BAR, p1);
        bar.set(PropId.X, 140).set(PropId.Y, 350).set(PropId.WIDTH, 200)
           .set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 100).set(PropId.VALUE, 45);

        // Checkbox + line
        Node cb = store.create(WidgetType.CHECKBOX, p1);
        cb.set(PropId.X, 140).set(PropId.Y, 390)
          .set(PropId.TEXT, "Enable feature").set(PropId.CHECKED, 1);

        Node line = store.create(WidgetType.LINE, p1);
        line.set(PropId.X, 20).set(PropId.Y, 440)
            .set(PropId.LINE_POINTS, Media.linePoints(
                    new float[]{0, 40, 80, 120, 160, 200},
                    new float[]{30, 0, 25, 5, 30, 10}));

        // T2 list composite (bottom of the page, explicit position)
        Node links = Composites.list(store, p1, new String[]{"Quick Links"},
                new String[][]{{"Documentation", "GitHub", "LVGL.io"}});
        links.set(PropId.X, 20).set(PropId.Y, 490)
             .set(PropId.WIDTH, 440).set(PropId.HEIGHT, 100);

        // ===================== TAB 2: FORM =====================
        Node dd = store.create(WidgetType.DROPDOWN, p2);
        dd.set(PropId.X, 10).set(PropId.Y, 10).set(PropId.WIDTH, 200)
          .set(PropId.OPTIONS, Forms.options("Red", "Green", "Blue", "Purple"))
          .set(PropId.SELECTED, 0);
        dd.enableEvents(EventMask.VALUE_CHANGED);

        Node roller = store.create(WidgetType.ROLLER, p2);
        roller.set(PropId.X, 230).set(PropId.Y, 10)
              .set(PropId.WIDTH, 120).set(PropId.HEIGHT, 100)
              .set(PropId.ROLLER_MODE, LvRollerMode.MODE_INFINITE)
              .set(PropId.OPTIONS, Forms.options("Mon", "Tue", "Wed", "Thu", "Fri"))
              .set(PropId.VISIBLE_ROWS, 3).set(PropId.SELECTED, 2);

        Node spin = store.create(WidgetType.SPINBOX, p2);
        spin.set(PropId.X, 370).set(PropId.Y, 10).set(PropId.WIDTH, 100)
            .set(PropId.DIGIT_FORMAT, Forms.digitFormat(4, 1))
            .set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 999)
            .set(PropId.VALUE, 42).set(PropId.STEP, 5);

        Node ta = store.create(WidgetType.TEXTAREA, p2);
        ta.set(PropId.X, 10).set(PropId.Y, 130).set(PropId.WIDTH, 220)
          .set(PropId.ONE_LINE, 1).set(PropId.PLACEHOLDER, "Type here...")
          .set(PropId.MAX_LENGTH, 64);

        Node sw = store.create(WidgetType.SWITCH, p2);
        sw.set(PropId.X, 250).set(PropId.Y, 130);
        Node cb2 = store.create(WidgetType.CHECKBOX, p2);
        cb2.set(PropId.X, 320).set(PropId.Y, 130).set(PropId.TEXT, "Agree");

        Node btnm = store.create(WidgetType.BUTTONMATRIX, p2);
        btnm.set(PropId.X, 10).set(PropId.Y, 180)
            .set(PropId.WIDTH, 460).set(PropId.HEIGHT, 80)
            .set(PropId.BTN_MAP, Forms.btnMap("1", "2", "3", "", "4", "5", "6"))
            .set(PropId.BTN_CTRL, Forms.btnCtrl(
                    LvButtonmatrixCtrl.CTRL_WIDTH_1,
                    LvButtonmatrixCtrl.CTRL_WIDTH_1,
                    LvButtonmatrixCtrl.CTRL_WIDTH_1,
                    LvButtonmatrixCtrl.CTRL_WIDTH_1,
                    LvButtonmatrixCtrl.CTRL_WIDTH_1,
                    LvButtonmatrixCtrl.CTRL_WIDTH_1))
            .set(PropId.ONE_CHECKED, 1);
        btnm.enableEvents(EventMask.VALUE_CHANGED);

        Node formStatus = store.create(WidgetType.LABEL, p2);
        formStatus.set(PropId.X, 10).set(PropId.Y, 270).set(PropId.TEXT, "form ready");
        dispatcher.on(dd.id(), EventMask.VALUE_CHANGED, e ->
            formStatus.set(PropId.TEXT, "dropdown -> " + e.payload0));
        dispatcher.on(btnm.id(), EventMask.VALUE_CHANGED, e ->
            formStatus.set(PropId.TEXT, "button -> " + e.payload0));

        Node kb = store.create(WidgetType.KEYBOARD, p2);
        kb.set(PropId.Y, 440).set(PropId.WIDTH, 480).set(PropId.HEIGHT, 200)
          .set(PropId.KB_TEXTAREA, ta.id())
          .set(PropId.KB_MODE, LvKeyboardMode.MODE_TEXT_LOWER);

        // ===================== TAB 3: DATA =====================
        Node chart = store.create(WidgetType.CHART, p3);
        chart.set(PropId.X, 10).set(PropId.Y, 10)
             .set(PropId.WIDTH, 460).set(PropId.HEIGHT, 160)
             .set(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
             .set(PropId.POINT_COUNT, 10)
             .set(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, 0, 100))
             .set(PropId.DIV_LINES, Display.divLines(4, 10))
             .set(PropId.SERIES, Display.series(LvChartAxis.AXIS_PRIMARY_Y,
                     0xFFE05038, new int[]{10, 45, 30, 80, 55, 65, 40, 70, 25, 90}));

        Node table = store.create(WidgetType.TABLE, p3);
        table.set(PropId.X, 10).set(PropId.Y, 180).set(PropId.WIDTH, 460)
             .set(PropId.ROW_COUNT, 4).set(PropId.COL_COUNT, 3)
             .set(PropId.COL_WIDTH, Display.colWidth(0, 160));
        String[][] data = {{"Sensor", "Value", "Unit"},
                {"Temp", "23.5", "\u00B0C"}, {"Humidity", "48", "%"}, {"Pressure", "1013", "hPa"}};
        for (int r = 0; r < 4; r++)
            for (int c = 0; c < 3; c++)
                table.set(PropId.CELL, Display.cell(r, c, 0, data[r][c]));

        Node scale = store.create(WidgetType.SCALE, p3);
        scale.set(PropId.X, 10).set(PropId.Y, 330)
             .set(PropId.WIDTH, 140).set(PropId.HEIGHT, 140)
             .set(PropId.SCALE_MODE, LvScaleMode.MODE_ROUND_INNER)
             .set(PropId.TICK_COUNT, 25).set(PropId.MAJOR_EVERY, 4)
             .set(PropId.LABEL_SHOW, 1)
             .set(PropId.MIN_VALUE, 0).set(PropId.MAX_VALUE, 120)
             .set(PropId.ANGLE_RANGE, 270).set(PropId.ROTATION, 135);

        Node span = store.create(WidgetType.SPAN, p3);
        span.set(PropId.X, 170).set(PropId.Y, 340).set(PropId.WIDTH, 290)
            .set(PropId.SPANS, Display.spans(
                    new String[]{"System ", "ONLINE", " | 33 widgets active"},
                    new int[]{0xFF808080, 0xFF30B060, 0xFF4080C0},
                    new int[]{16, 16, 16}, new int[]{0, 1, 0}));

        Node arcl = store.create(WidgetType.ARCLABEL, p3);
        arcl.set(PropId.X, 170).set(PropId.Y, 380)
            .set(PropId.WIDTH, 160).set(PropId.HEIGHT, 100)
            .set(PropId.TEXT, "curved text demo")
            .set(PropId.ARC_START, 200.0f).set(PropId.ARC_SIZE, 140.0f)
            .set(PropId.ARC_RADIUS, 50);

        Node led1 = store.create(WidgetType.LED, p3);
        led1.set(PropId.X, 350).set(PropId.Y, 390)
            .set(PropId.WIDTH, 28).set(PropId.HEIGHT, 28)
            .set(PropId.LED_COLOR, Color.of(0xFF30B060)).set(PropId.BRIGHTNESS, 220);
        Node led2 = store.create(WidgetType.LED, p3);
        led2.set(PropId.X, 390).set(PropId.Y, 390)
            .set(PropId.WIDTH, 28).set(PropId.HEIGHT, 28)
            .set(PropId.LED_COLOR, Color.of(0xFFD08030)).set(PropId.BRIGHTNESS, 180);
        Node led3 = store.create(WidgetType.LED, p3);
        led3.set(PropId.X, 430).set(PropId.Y, 390)
            .set(PropId.WIDTH, 28).set(PropId.HEIGHT, 28)
            .set(PropId.LED_COLOR, Color.of(0xFFE05038)).set(PropId.BRIGHTNESS, 200);

        Node spinner = store.create(WidgetType.SPINNER, p3);
        spinner.set(PropId.X, 380).set(PropId.Y, 440)
               .set(PropId.WIDTH, 56).set(PropId.HEIGHT, 56)
               .set(PropId.SPIN_TIME, 1000).set(PropId.SPIN_ARC, 200);

        // ===================== TAB 4: VISUAL =====================
        // Jar GIF
        Node gif = store.create(WidgetType.GIF, p4);
        gif.set(PropId.X, 10).set(PropId.Y, 10)
           .set(PropId.GIF_SRC, AssetRegistry.path("bulb"));

        // Jar Lottie
        Node lottie = store.create(WidgetType.LOTTIE, p4);
        lottie.set(PropId.X, 180).set(PropId.Y, 10)
              .set(PropId.LOTTIE_SIZE, Media2.lottieSize(120, 120))
              .set(PropId.LOTTIE_SRC, AssetRegistry.path("approve"));

        // QR code
        Node qr = store.create(WidgetType.QRCODE, p4);
        qr.set(PropId.X, 330).set(PropId.Y, 10)
          .set(PropId.QR_SIZE, 120)
          .set(PropId.QR_DATA, "https://lvgl.io")
          .set(PropId.QR_DARK, Color.of(0xFF1A237E)).set(PropId.QR_LIGHT, Color.of(0xFFF5F5F5));

        // Barcode
        Node bc = store.create(WidgetType.BARCODE, p4);
        bc.set(PropId.X, 10).set(PropId.Y, 160).set(PropId.HEIGHT, 50)
          .set(PropId.BC_DATA, "LVGL-JAVA-2026")
          .set(PropId.BC_SCALE, 2);

        // ImageButton from jar
        Node ibtn = store.create(WidgetType.IMAGEBUTTON, p4);
        ibtn.set(PropId.X, 10).set(PropId.Y, 230)
            .set(PropId.IMGBTN_SRC, Media2.imageButtonSrc(
                    0, null, AssetRegistry.path("logo"), null));

        // Animimage
        Node anim = store.create(WidgetType.ANIMIMAGE, p4);
        anim.set(PropId.X, 180).set(PropId.Y, 230)
            .set(PropId.ANIM_FRAMES, Media2.animFrames(
                    AssetRegistry.path("logo"), AssetRegistry.path("logo")))
            .set(PropId.ANIM_DURATION, 800)
            .set(PropId.ANIM_REPEAT, 0xFFFFFFFF)
            .set(PropId.ANIM_START, 1);

        // Vector overlay (path + fill + stroke + transform)
        Node vec = store.create(WidgetType.VECTOR, p4);
        vec.set(PropId.X, 10).set(PropId.Y, 380)
           .set(PropId.WIDTH, 460).set(PropId.HEIGHT, 200);
        DisplayList dl = DisplayList.builder()
                .beginPath(1)
                .moveTo(20, 100).lineTo(80, 20).lineTo(140, 100).close()
                .fill(Color.rgb(0x30, 0x80, 0xD0))
                .stroke(3.0f, Color.rgb(0x1A, 0x23, 0x7E), 0, 0)
                .beginPath(1)
                .moveTo(180, 20).cubicTo(220, 0, 280, 120, 320, 80).close()
                .stroke(4.0f, Color.rgb(0xE0, 0x50, 0x38), 1, 1)
                .beginPath(1)
                .moveTo(360, 100).quadTo(400, 10, 440, 100).close()
                .fill(Color.rgb(0x30, 0xB0, 0x60))
                .build();
        vec.set(PropId.DISPLAY_LIST, dl.bytes());

        // === initial flush ===
        if (!pump.tick()) throw new AssertionError("initial batch");
        Thread.sleep(300);

        // === declarative update: second chart series + theme ===
        chart.set(PropId.SERIES, Display.series(LvChartAxis.AXIS_SECONDARY_Y,
                0xFF3080D0, new int[]{50, 30, 60, 20, 80, 45, 70, 35, 55, 65}));
        if (!pump.tick()) throw new AssertionError("update batch");
        Thread.sleep(200);

        if (interactive) {
            System.out.println("SHOWCASE RUNNING (interactive) — close window or Ctrl+C to exit");
            // pump forever until killed
            while (true) {
                pump.tick();
                Thread.sleep(16);
            }
        } else {
            // headless: verify + exit
            Thread.sleep(200);
            pump.tick();
            NativeBridge.stop();
            System.out.println("EXAMPLE OK: ShowcaseExample (tabs=4 widgets=35+ vector_overlay=1 jar_assets=3)");
        }
    }
}
