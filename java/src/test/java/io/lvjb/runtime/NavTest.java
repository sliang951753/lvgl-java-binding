package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/** W2 navigation descriptor tests (mirror of lvjb_nav.c) + T2 composites. */
class NavTest {

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test void tileDescBytes() {
        byte[] t = Nav.tileDesc(1, 2, io.lvjb.generated.LvDir.HOR);
        assertEquals(4, t.length);
        assertEquals(1, t[0]);
        assertEquals(2, t[1]);
        assertEquals(io.lvjb.generated.LvDir.HOR, t[2]);
        assertThrows(IllegalArgumentException.class, () -> Nav.tileDesc(256, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Nav.tileDesc(0, 0, 0x10));
    }

    @Test void activeTileBytes() {
        byte[] a = Nav.activeTile(2, 3);
        assertEquals(2, a.length);
        assertEquals(2, a[0]);
        assertEquals(3, a[1]);
    }

    @Test void dateBytes() {
        byte[] d = Nav.date(2026, 12, 19);
        assertEquals(4, d.length);
        ByteBuffer b = le(d);
        assertEquals(2026, b.getShort());
        assertEquals(12, b.get());
        assertEquals(19, b.get());
        assertThrows(IllegalArgumentException.class, () -> Nav.date(2026, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> Nav.date(2026, 13, 1));
        assertThrows(IllegalArgumentException.class, () -> Nav.date(2026, 1, 32));
    }

    @Test void highlightBytes() {
        byte[] h = Nav.highlight(new int[]{2026, 2027}, new int[]{12, 1}, new int[]{19, 5});
        assertEquals(4 + 8, h.length);
        ByteBuffer b = le(h);
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        assertEquals(2, b.getShort());
        assertEquals(2026, b.getShort());
        assertEquals(12, b.get());
        assertEquals(19, b.get());
        assertEquals(2027, b.getShort());
        assertEquals(1, b.get());
        assertEquals(5, b.get());
        assertThrows(IllegalArgumentException.class,
                () -> Nav.highlight(new int[]{2026}, new int[]{1, 2}, new int[]{1, 2}));
    }

    @Test void msgButtonsJoin() {
        assertEquals("OK\nCancel", Nav.msgButtons("OK", "Cancel"));
        assertThrows(IllegalArgumentException.class, () -> Nav.msgButtons("a\nb"));
        assertThrows(IllegalArgumentException.class, () -> Nav.msgButtons());
    }

    @Test void w2WireIdsAppendOnly() {
        assertEquals(17, WidgetType.TAB_PAGE.wire);
        assertEquals(18, WidgetType.TILE.wire);
        assertEquals(21, WidgetType.TABVIEW.wire);
        assertEquals(22, WidgetType.TILEVIEW.wire);
        assertEquals(25, WidgetType.MSGBOX.wire);
        assertEquals(26, WidgetType.CALENDAR.wire);
        assertEquals(WidgetType.CALENDAR, WidgetType.fromWire(26));
    }

    @Test void compositesBuildStateOnly() {
        StateStore store = new StateStore();
        Node list = Composites.list(store, null,
                new String[]{"Fruit"}, new String[][]{{"Apple", "Pear"}});
        // container + header + 2 rows * (button + label) = 6 nodes
        assertEquals(6, store.nodeCount());
        assertTrue(store.hasPendingChanges());
        java.nio.ByteBuffer batch = store.collectDiff();
        assertNotNull(batch);
        assertTrue(batch.remaining() > BatchWriter.HEADER_SIZE);

        StateStore s2 = new StateStore();
        Composites.Window w = Composites.window(s2, null, "Settings", true);
        assertNotNull(w.closeButton);
        w.closeButton.enableEvents(EventMask.CLICKED);
        Node[] menu = Composites.menu(s2, null, "Home", "About");
        assertEquals(2, menu.length);
        assertNotNull(s2.collectDiff());
    }
}