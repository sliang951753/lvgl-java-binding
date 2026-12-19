package io.lvjb.examples;

import io.lvjb.generated.LvDir;
import io.lvjb.runtime.Composites;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Nav;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.WidgetType;

/**
 * Feature: navigation widgets (W2), end-to-end through JNI.
 *
 * T1 (real LVGL widgets):
 * - tabview with two TAB_PAGE container nodes; children parent to the
 *   materialized pages; ACTIVE switches tabs; tab bar moved to top
 * - tileview with two TILE nodes; TILE_DESC positions them; ACTIVE_TILE
 *   switches by grid index
 * - msgbox: title + body + footer buttons + close button
 * - calendar: today/shown dates, arrow header, highlighted dates
 *
 * T2 (pure-Java composites for upstream-deprecated list/win/menu):
 * - Composites.list / window / menu build the same UIs from OBJ+LABEL+
 *   BUTTON with flex — zero wire/C change, every row keeps its own id
 *
 * Run: java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.NavigationExample
 */
public final class NavigationExample {
    public static void main(String[] args) throws Exception {
        NativeBridge.loadLibrary();
        NativeBridge.start(320, 480, "lvjb-nav");

        StateStore store = new StateStore();
        RuntimePump pump = new RuntimePump(store, new EventDispatcher(), 16);

        // --- tabview with container-kind pages ---
        Node tabs = store.create(WidgetType.TABVIEW, null);
        tabs.set(PropId.WIDTH, 320).set(PropId.HEIGHT, 200)
            .set(PropId.TAB_BAR_POS, LvDir.TOP)
            .set(PropId.TAB_BAR_SIZE, 40);
        Node page1 = store.create(WidgetType.TAB_PAGE, tabs);
        page1.set(PropId.TEXT, "List");
        Node page2 = store.create(WidgetType.TAB_PAGE, tabs);
        page2.set(PropId.TEXT, "Calendar");

        // T2 list composite inside page 1 (upstream lv_list is deprecated)
        Composites.list(store, page1,
                new String[]{"Fruit"}, new String[][]{{"Apple", "Pear", "Plum"}});

        // calendar inside page 2
        Node cal = store.create(WidgetType.CALENDAR, page2);
        cal.set(PropId.CAL_TODAY, Nav.date(2026, 12, 19))
           .set(PropId.CAL_SHOWN, Nav.date(2026, 12, 1))
           .set(PropId.CAL_HEADER, Nav.HEADER_ARROW)
           .set(PropId.CAL_HIGHLIGHT, Nav.highlight(
                   new int[]{2026, 2026}, new int[]{12, 12}, new int[]{25, 31}));

        // --- tileview below ---
        Node tiles = store.create(WidgetType.TILEVIEW, null);
        tiles.set(PropId.Y, 210).set(PropId.WIDTH, 320).set(PropId.HEIGHT, 120);
        Node tileA = store.create(WidgetType.TILE, tiles);
        tileA.set(PropId.TILE_DESC, Nav.tileDesc(0, 0, LvDir.HOR));
        Node tileB = store.create(WidgetType.TILE, tiles);
        tileB.set(PropId.TILE_DESC, Nav.tileDesc(1, 0, LvDir.HOR));
        Node la = store.create(WidgetType.LABEL, tileA);
        la.set(PropId.TEXT, "tile A").set(PropId.ALIGN, io.lvjb.generated.LvAlign.CENTER);
        Node lb = store.create(WidgetType.LABEL, tileB);
        lb.set(PropId.TEXT, "tile B").set(PropId.ALIGN, io.lvjb.generated.LvAlign.CENTER);

        // --- msgbox on top ---
        Node msg = store.create(WidgetType.MSGBOX, null);
        msg.set(PropId.MSG_TITLE, "Confirm")
           .set(PropId.MSG_BODY, "Switch to the calendar tab?")
           .set(PropId.MSG_BUTTONS, Nav.msgButtons("OK", "Cancel"))
           .set(PropId.MSG_CLOSE, 1);

        if (!pump.tick()) throw new AssertionError("expected initial batch");
        Thread.sleep(200);

        // declarative navigation: switch tab + tile, close msgbox by delete
        tabs.set(PropId.ACTIVE, 1);
        tiles.set(PropId.ACTIVE_TILE, Nav.activeTile(1, 0));
        store.delete(msg);
        if (!pump.tick()) throw new AssertionError("expected navigation batch");
        Thread.sleep(150);

        // T2 window composite with a closable header (pure Java)
        Composites.Window win = Composites.window(store, null, "Settings", true);
        win.closeButton.enableEvents(EventMask.CLICKED);
        Node item = store.create(WidgetType.LABEL, win.content);
        item.set(PropId.TEXT, "a settings row");
        if (!pump.tick()) throw new AssertionError("expected window batch");
        Thread.sleep(100);

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: NavigationExample (tabview/tileview/msgbox/calendar + T2 list/window)");
    }
}