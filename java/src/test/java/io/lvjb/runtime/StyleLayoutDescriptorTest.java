package io.lvjb.runtime;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/** M4c descriptor byte-format tests (mirror of lvjb_style.c decoding). */
class StyleLayoutDescriptorTest {

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test void gradientBytes() {
        byte[] g = StyleDescriptor.gradient(1, Color.rgb(255, 0, 0), Color.rgb(0, 0, 255));
        assertEquals(12, g.length);
        ByteBuffer b = le(g);
        assertEquals(1, b.get());          // version
        assertEquals(1, b.get());          // dir horizontal
        assertEquals(0, b.getShort());     // pad
        assertEquals(0xFFFF0000, b.getInt());
        assertEquals(0xFF0000FF, b.getInt());
    }

    @Test void shadowBytes() {
        byte[] s = StyleDescriptor.shadow(12, 2, 3, 1, Color.rgb(0x20, 0x30, 0x40), 200);
        assertEquals(24, s.length);
        ByteBuffer b = le(s);
        assertEquals(1, b.get());
        assertEquals(200, b.get() & 0xFF);
        assertEquals(0, b.getShort());
        assertEquals(12, b.getInt());
        assertEquals(2, b.getInt());
        assertEquals(3, b.getInt());
        assertEquals(1, b.getInt());
        assertEquals(0xFF203040, b.getInt());
    }

    @Test void textBytesAndFontValidation() {
        byte[] t = StyleDescriptor.text(20, 1, 2, 4);
        assertEquals(12, t.length);
        ByteBuffer b = le(t);
        assertEquals(1, b.get());
        assertEquals(20, b.get());
        assertEquals(1, b.get());
        b.get();
        assertEquals(2, b.getInt());
        assertEquals(4, b.getInt());
        assertThrows(IllegalArgumentException.class, () -> StyleDescriptor.text(13, 0, 0, 0));
    }

    @Test void selectorEncoding() {
        // MAIN|PRESSED
        assertEquals(0x0800, StyleDescriptor.selector(StyleDescriptor.PART_MAIN,
                StyleDescriptor.STATE_PRESSED));
        // INDICATOR|CHECKED|FOCUSED
        assertEquals(0x0301, StyleDescriptor.selector(StyleDescriptor.PART_INDICATOR,
                StyleDescriptor.STATE_CHECKED | StyleDescriptor.STATE_FOCUSED));
        assertThrows(IllegalArgumentException.class,
                () -> StyleDescriptor.selector(6, 0));
    }

    @Test void extEntries() {
        byte[] e = StyleDescriptor.ext()
                .color(StyleDescriptor.selector(StyleDescriptor.PART_MAIN,
                        StyleDescriptor.STATE_PRESSED), StyleDescriptor.STYLE_BG_COLOR,
                        Color.rgb(0, 255, 0))
                .num(StyleDescriptor.selector(StyleDescriptor.PART_INDICATOR, 0),
                        StyleDescriptor.STYLE_RADIUS, 7)
                .build();
        assertEquals(3 + 20, e.length);
        ByteBuffer b = le(e);
        assertEquals(1, b.get());
        assertEquals(2, b.getShort());
        assertEquals(0x0800, b.getInt());
        assertEquals(StyleDescriptor.STYLE_BG_COLOR, b.get());
        assertEquals(2, b.get());          // color value type
        assertEquals(0xFF00FF00, b.getInt());
        assertEquals(1, b.getInt());       // INDICATOR selector
        assertEquals(StyleDescriptor.STYLE_RADIUS, b.get());
        assertEquals(1, b.get());          // num value type
        assertEquals(7, b.getInt());
    }

    @Test void pctMatchesLvglMacro() {
        // LV_PCT(x) = SPEC | min(x, PCT_POS_MAX); SPEC = 1<<29
        assertEquals(0x20000000 | 50, Layout.pct(50));
        assertEquals(0x20000000 | 100, Layout.pct(100));
        // negative: PCT_POS_MAX - max(x, -PCT_POS_MAX)
        int posMax = (0x1FFFFFFF - 1) / 2;
        assertEquals(0x20000000 | (posMax + 10), Layout.pct(-10));
        // clamp beyond max
        assertEquals(0x20000000 | posMax, Layout.pct(999999999));
        assertEquals(0x20000000 | 0x1FFFFFFF, Layout.contentSize());
        assertEquals(42, Layout.px(42));
    }

    @Test void gridTrackHelpers() {
        assertEquals(0x1FFFFFFF - 100 + 1, Layout.gridFr(1));
        assertEquals(0x1FFFFFFF - 101, Layout.GRID_CONTENT);
    }

    @Test void flexContainerBytes() {
        byte[] f = Layout.flexContainer(0 /*ROW*/, 2 /*CENTER*/, 2, 0, 5, 6);
        assertEquals(14, f.length);
        ByteBuffer b = le(f);
        assertEquals(1, b.get());
        assertEquals(0, b.get());
        assertEquals(2, b.get());
        assertEquals(2, b.get());
        assertEquals(0, b.get());
        b.get();
        assertEquals(5, b.getInt());
        assertEquals(6, b.getInt());
        assertEquals((byte) 0xFF, Layout.flexClear()[1]);
    }

    @Test void gridContainerBytes() {
        byte[] g = Layout.gridContainer(
                new int[]{Layout.gridFr(1), Layout.gridFr(2)},
                new int[]{80, Layout.GRID_CONTENT});
        assertEquals(4 + 16, g.length);
        ByteBuffer b = le(g);
        assertEquals(1, b.get());
        assertEquals(2, b.get());
        assertEquals(2, b.get());
        b.get();
        assertEquals(Layout.gridFr(1), b.getInt());
        assertEquals(Layout.gridFr(2), b.getInt());
        assertEquals(80, b.getInt());
        assertEquals(Layout.GRID_CONTENT, b.getInt());
        assertThrows(IllegalArgumentException.class,
                () -> Layout.gridContainer(new int[0], new int[]{1}));
    }

    @Test void gridCellBytes() {
        byte[] c = Layout.gridCell(1, 2, 0, 1, 1 /*CENTER*/, 3 /*STRETCH*/);
        assertEquals(8, c.length);
        ByteBuffer b = le(c);
        assertEquals(1, b.get());
        assertEquals(1, b.get()); assertEquals(2, b.get());
        assertEquals(0, b.get()); assertEquals(1, b.get());
        assertEquals(1, b.get()); assertEquals(3, b.get());
        assertThrows(IllegalArgumentException.class,
                () -> Layout.gridCell(0, 0, 0, 1, 0, 0));
    }

    @Test void descriptorsRideBlobPropsAndDiffSkipsEqualContent() {
        StateStore store = new StateStore();
        Node n = store.create(WidgetType.BUTTON, null);
        byte[] grad = StyleDescriptor.gradient(2, Color.rgb(1, 2, 3), Color.rgb(4, 5, 6));
        n.set(PropId.BG_GRAD, grad);
        ByteBuffer d1 = store.collectDiff();
        assertNotNull(d1);
        // same content again -> no diff (byte[] content equality)
        n.set(PropId.BG_GRAD, grad.clone());
        assertNull(store.collectDiff());
        // changed content -> diff
        n.set(PropId.BG_GRAD, StyleDescriptor.gradient(1, Color.rgb(1, 2, 3), Color.rgb(4, 5, 6)));
        assertNotNull(store.collectDiff());
    }
}
