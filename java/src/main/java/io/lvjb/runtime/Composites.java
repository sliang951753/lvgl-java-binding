package io.lvjb.runtime;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.generated.LvFlexFlow;

/**
 * T2 composites for widgets DEPRECATED in LVGL 9.6 (list / win / menu).
 * Upstream guidance: "build from a flex column instead" — so these are
 * PURE JAVA compositions of existing nodes. Zero wire/C change; every
 * piece stays individually addressable state (buttons keep their own
 * node ids and event masks).
 */
public final class Composites {
    private Composites() {}

    /** Vertical flex container (the base of list/win/menu composites). */
    public static Node column(StateStore store, Node parent) {
        Node col = store.create(WidgetType.OBJ, parent);
        col.set(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_COLUMN,
                LvFlexAlign.ALIGN_START, LvFlexAlign.ALIGN_START,
                LvFlexAlign.ALIGN_START, 4, 0));
        return col;
    }

    /**
     * List composite: section headers (LABEL) + full-width row buttons.
     * Returns the container; row buttons are created in order and can be
     * subscribed to individually via enableEvents.
     */
    public static Node list(StateStore store, Node parent, String[] sections, String[][] items) {
        if (sections.length != items.length)
            throw new IllegalArgumentException("sections/items length mismatch");
        Node col = column(store, parent);
        col.set(PropId.WIDTH, Layout.pct(100));
        for (int s = 0; s < sections.length; s++) {
            Node header = store.create(WidgetType.LABEL, col);
            header.set(PropId.TEXT, sections[s])
                  .set(PropId.TEXT_COLOR, Color.rgb(0x60, 0x70, 0x90));
            for (String item : items[s]) {
                Node row = store.create(WidgetType.BUTTON, col);
                row.set(PropId.WIDTH, Layout.pct(100)).set(PropId.HEIGHT, 44);
                Node label = store.create(WidgetType.LABEL, row);
                label.set(PropId.TEXT, item);
                center(label);
            }
        }
        return col;
    }

    /**
     * Window composite: header row (title + optional close button) above
     * a grow=1 content column. Returns the content node for children;
     * the close button (if requested) is the LAST created node — subscribe
     * via the returned Window parts.
     */
    public static final class Window {
        public final Node frame, header, title, content, closeButton;
        Window(Node frame, Node header, Node title, Node content, Node closeButton) {
            this.frame = frame; this.header = header; this.title = title;
            this.content = content; this.closeButton = closeButton;
        }
    }

    public static Window window(StateStore store, Node parent, String titleText, boolean closable) {
        Node frame = column(store, parent);
        frame.set(PropId.WIDTH, Layout.pct(100)).set(PropId.HEIGHT, Layout.pct(100));
        Node header = store.create(WidgetType.OBJ, frame);
        header.set(PropId.WIDTH, Layout.pct(100)).set(PropId.HEIGHT, 40)
              .set(PropId.FLEX, Layout.flexContainer(LvFlexFlow.FLOW_ROW,
                      LvFlexAlign.ALIGN_CENTER, LvFlexAlign.ALIGN_CENTER,
                      LvFlexAlign.ALIGN_START, 0, 8));
        Node title = store.create(WidgetType.LABEL, header);
        title.set(PropId.TEXT, titleText);
        Node close = null;
        if (closable) {
            close = store.create(WidgetType.BUTTON, header);
            close.set(PropId.WIDTH, 32).set(PropId.HEIGHT, 32);
            Node x = store.create(WidgetType.LABEL, close);
            x.set(PropId.TEXT, "X");
            center(x);
        }
        Node content = column(store, frame);
        content.set(PropId.WIDTH, Layout.pct(100))
               .set(PropId.FLEX_ITEM, Layout.flexItem(1));
        return new Window(frame, header, title, content, close);
    }

    /**
     * Menu composite: a column of full-width navigation buttons. Each
     * button is a normal node — wire CLICKED to page switching in the
     * app's listener (state-driven; no C menu machinery needed).
     */
    public static Node[] menu(StateStore store, Node parent, String... entries) {
        Node col = column(store, parent);
        col.set(PropId.WIDTH, Layout.pct(100));
        Node[] buttons = new Node[entries.length];
        for (int i = 0; i < entries.length; i++) {
            Node b = store.create(WidgetType.BUTTON, col);
            b.set(PropId.WIDTH, Layout.pct(100)).set(PropId.HEIGHT, 48);
            Node label = store.create(WidgetType.LABEL, b);
            label.set(PropId.TEXT, entries[i]);
            center(label);
            buttons[i] = b;
        }
        return buttons;
    }

    /** Center a child in its parent. Uses X/Y=0 + ALIGN (self-alignment),
     * NOT the ALIGN prop alone: lv_obj_set_align changes the parent's
     * reference point, which is not what composites want. */
    private static void center(Node n) {
        n.set(PropId.X, 0).set(PropId.Y, 0)
         .set(PropId.ALIGN, io.lvjb.generated.LvAlign.CENTER);
    }
}