package io.lvjb.ui;

import io.lvjb.generated.LvChartAxis;
import io.lvjb.runtime.Display;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.Transition;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/**
 * W5 wire contracts (widgets-demo parity): SERIES v2 multi-series blob,
 * SCALE_SECTIONS blob, SCALE_TEXT_SRC join, and the append-only prop ids.
 * Pure Java: byte-level, no native library.
 */
class W5ContractTest {

    @Test
    void seriesMultiV2Bytes() {
        byte[] b = Display.seriesMulti(
                new int[]{LvChartAxis.AXIS_PRIMARY_Y, LvChartAxis.AXIS_PRIMARY_Y},
                new int[]{0xFF808080, 0xFF2196F3},
                new int[][]{{10, 20, 30}, {40, 50, 60}});
        // 6B header + 2*8B series headers + 2*3*4B values
        assertEquals(6 + 16 + 24, b.length);
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(2, w.get(0));            // ver
        assertEquals(2, w.get(1));            // nser
        assertEquals(3, w.getShort(2));       // count
        assertEquals(0, w.getShort(4));       // pad
        assertEquals(LvChartAxis.AXIS_PRIMARY_Y, w.get(6));
        assertEquals(0xFF808080, w.getInt(10));
        assertEquals(LvChartAxis.AXIS_PRIMARY_Y, w.get(14));
        assertEquals(0xFF2196F3, w.getInt(18));
        assertEquals(10, w.getInt(22));
        assertEquals(30, w.getInt(30));
        assertEquals(40, w.getInt(34));       // series-major
        assertEquals(60, w.getInt(42));
    }

    @Test
    void seriesMultiRejectsRaggedAndOversize() {
        assertThrows(IllegalArgumentException.class, () -> Display.seriesMulti(
                new int[]{0}, new int[]{0xFF000000},
                new int[][]{{1, 2}, {3}}));           // ragged
        assertThrows(IllegalArgumentException.class, () -> Display.seriesMulti(
                new int[]{0, 0}, new int[]{0xFF000000},
                new int[][]{{1}, {2}}));              // argbs mismatch
        int[] big = new int[513];
        assertThrows(IllegalArgumentException.class, () -> Display.seriesMulti(
                new int[]{0}, new int[]{0xFF000000}, new int[][]{big}));
    }

    @Test
    void seriesV1StillSingle() {
        byte[] b = Display.series(LvChartAxis.AXIS_PRIMARY_Y, 0xFFE5484D, new int[]{7, 8});
        assertEquals(10 + 8, b.length);
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, w.get(0));
        assertEquals(2, w.getShort(2));
        assertEquals(0xFFE5484D, w.getInt(6));
        assertEquals(7, w.getInt(10));
    }

    @Test
    void scaleSectionsBytes() {
        byte[] b = Display.scaleSections(
                new int[]{0, 40}, new int[]{20, 60},
                new int[]{0xFF2196F3, 0xFF4CAF50});
        assertEquals(4 + 24, b.length);
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, w.get(0));
        assertEquals(2, w.getShort(2));
        assertEquals(0, w.getInt(4));
        assertEquals(20, w.getInt(8));
        assertEquals(0xFF2196F3, w.getInt(12));
        assertEquals(40, w.getInt(16));
        assertEquals(60, w.getInt(20));
        assertEquals(0xFF4CAF50, w.getInt(24));
        assertThrows(IllegalArgumentException.class,
                () -> Display.scaleSections(new int[]{0}, new int[]{}, new int[]{0}));
    }

    @Test
    void scaleTextJoin() {
        assertEquals("Jan\nFeb\nMar", Display.scaleText("Jan", "Feb", "Mar"));
        assertThrows(IllegalArgumentException.class, () -> Display.scaleText("a\nb"));
        assertThrows(IllegalArgumentException.class, Display::scaleText);
    }

    @Test
    void w5PropIdsAppendOnly() {
        // ids 127..140 are the W5 block; nothing may renumber earlier props
        assertEquals(127, PropId.ARC_ANGLE_START);
        assertEquals(128, PropId.ARC_ANGLE_END);
        assertEquals(129, PropId.ARC_BG_START);
        assertEquals(130, PropId.ARC_BG_END);
        assertEquals(131, PropId.ARC_ROTATION);
        assertEquals(132, PropId.ARC_MODE);
        assertEquals(133, PropId.LABEL_LONG_MODE);
        assertEquals(134, PropId.SCALE_TEXT_SRC);
        assertEquals(135, PropId.SCALE_POST_DRAW);
        assertEquals(136, PropId.SCALE_SECTIONS);
        assertEquals(137, PropId.SCALE_NEEDLE);
        assertEquals(138, PropId.CLICKABLE);
        assertEquals(139, PropId.CAL_PICK);
        assertEquals(140, PropId.SCALE_NEEDLE_VALUE);
        // spot-check pre-W5 anchors
        assertEquals(125, PropId.SCROLL_MODE);
        assertEquals(126, PropId.SCROLLBAR_MODE);
        assertEquals(121, PropId.TRANSITION);
    }

    // --- W5d: completed knob families -------------------------------------

    @Test
    void w5dPropIdsAppendOnly() {
        assertEquals(141, PropId.FLOATING);
        assertEquals(142, PropId.STYLE_CLEAR);
        assertEquals(143, PropId.TAB_BAR_PAD_LEFT);
        assertEquals(144, PropId.SCROLL_CHAIN);
        assertEquals(145, PropId.SCALE_LINE_NEEDLE);
        assertEquals(146, PropId.SCROLLABLE);
        assertEquals(147, PropId.SCROLL_TO);
        assertEquals(148, PropId.SCROLL_ON_FOCUS);
    }

    @Test
    void scrollToBytes() {
        byte[] b = PropId.scrollTo(0, -100, false);
        assertEquals(12, b.length);
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0, w.getInt(0));
        assertEquals(-100, w.getInt(4));
        assertEquals(0, w.getInt(8));
        byte[] a = PropId.scrollTo(5, 7, true);
        assertEquals(1, ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN).getInt(8));
    }

    @Test
    void scrollIntoViewBytes() {
        byte[] b = PropId.scrollIntoView(42, true, false);
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(42, w.getInt(0));
        assertEquals(0, w.getInt(4));
        assertEquals(2 | 4, w.getInt(8));
        byte[] c = PropId.scrollIntoView(9, false, true);
        assertEquals(1 | 2, ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN).getInt(8));
    }

    @Test
    void subgridBytes() {
        byte[] b = Layout.subgrid();
        assertEquals(4, b.length);
        assertEquals(2, b[0]);                  // v2
        assertEquals(0, b[1]);                  // nc = 0 -> NULL cols
        assertEquals(0, b[2]);                  // nr = 0 -> NULL rows
        // v1 gridContainer still rejects empty tracks
        assertThrows(IllegalArgumentException.class,
                () -> Layout.gridContainer(new int[0], new int[]{1}));
    }

    @Test
    void transitionV2OscillateBytes() {
        byte[] b = Transition.oscillate(PropId.VALUE, 4100, 2700, Transition.Curve.EASE_IN_OUT);
        assertEquals(4 + 20, b.length);
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(2, w.get(0));              // v2
        assertEquals(1, w.get(1));              // one entry
        assertEquals(PropId.VALUE, w.getShort(4));
        assertEquals(Transition.Curve.EASE_IN_OUT, w.get(6));
        assertEquals(4100, w.getInt(8));
        assertEquals(0, w.getInt(12));
        assertEquals(2700, w.getInt(16));       // reverse leg
        assertEquals(0xFFFFFFFF, w.getInt(20)); // infinite repeat
        // v1 stays 12B entries when no reverse/repeat used
        byte[] v1 = Transition.of(PropId.X, 300, Transition.Curve.EASE_OUT);
        assertEquals(4 + 12, v1.length);
        assertEquals(1, v1[0]);
    }

    @Test
    void gaugePropsAnimatable() {
        assertTrue(Transition.animatable(PropId.ARC_ANGLE_START));
        assertTrue(Transition.animatable(PropId.ARC_ANGLE_END));
        assertTrue(Transition.animatable(PropId.SCALE_NEEDLE_VALUE));
        assertFalse(Transition.animatable(PropId.SCROLL_TO));
        assertFalse(Transition.animatable(PropId.TEXT));
    }
}
