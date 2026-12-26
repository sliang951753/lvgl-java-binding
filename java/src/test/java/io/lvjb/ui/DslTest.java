package io.lvjb.ui;

import io.lvjb.generated.LvFlexAlign;
import io.lvjb.generated.LvFlexFlow;
import io.lvjb.runtime.PropId;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review r4 DSL thickening: first-class layout containers (row/column/
 * stack/spacer) and strong-typed flex modifiers. These assert the emitted
 * wire blobs so the sugar stays byte-compatible with Layout.flexContainer.
 */
class DslTest {

    private static byte[] flex(El e) {
        Object v = e.props.get(PropId.FLEX);
        assertTrue(v instanceof byte[], "expected a FLEX blob");
        return (byte[]) v;
    }

    @Test
    void rowEmitsRowFlow() {
        byte[] b = flex(El.row());
        assertEquals(1, b[0]);                       // ver
        assertEquals(LvFlexFlow.FLOW_ROW, b[1]);
        assertEquals(LvFlexAlign.ALIGN_START, b[2]);
    }

    @Test
    void columnEmitsColumnFlow() {
        assertEquals(LvFlexFlow.FLOW_COLUMN, flex(El.column())[1]);
    }

    @Test
    void wrapFactories() {
        assertEquals(LvFlexFlow.FLOW_ROW_WRAP, flex(El.rowWrap())[1]);
        assertEquals(LvFlexFlow.FLOW_COLUMN_WRAP, flex(El.columnWrap())[1]);
    }

    @Test
    void gapOverloadSetsBothPads() {
        ByteBuffer b = ByteBuffer.wrap(flex(El.row(8))).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(8, b.getInt(6));
        assertEquals(8, b.getInt(10));
    }

    @Test
    void alignModifiersPreserveFlowAndGap() {
        El e = El.column(5).mainAlign(LvFlexAlign.ALIGN_CENTER).crossAlign(LvFlexAlign.ALIGN_END);
        byte[] b = flex(e);
        assertEquals(LvFlexFlow.FLOW_COLUMN, b[1], "flow must survive align edits");
        assertEquals(LvFlexAlign.ALIGN_CENTER, b[2]);
        assertEquals(LvFlexAlign.ALIGN_END, b[3]);
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(5, bb.getInt(6), "gap must survive align edits");
        assertEquals(5, bb.getInt(10));
    }

    @Test
    void gapModifierPreservesFlow() {
        byte[] b = flex(El.column().gap(4, 6));
        assertEquals(LvFlexFlow.FLOW_COLUMN, b[1]);
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(4, bb.getInt(6));
        assertEquals(6, bb.getInt(10));
    }

    @Test
    void spacerGrows() {
        Object v = El.spacer().props.get(PropId.FLEX_ITEM);
        assertTrue(v instanceof byte[]);
        byte[] b = (byte[]) v;
        assertEquals(1, b[0]);                       // ver
        assertEquals(1, b[1]);                       // grow = 1
    }

    @Test
    void flexGrowModifier() {
        byte[] b = (byte[]) El.box().flexGrow(3).props.get(PropId.FLEX_ITEM);
        assertEquals(3, b[1]);
    }

    @Test
    void stackIsPlainOverlayBox() {
        El e = El.stack();
        assertEquals(0, e.type);                     // box
        assertNull(e.props.get(PropId.FLEX), "stack must not impose a flex flow");
    }

    @Test
    void alignSetsAlignProp() {
        assertEquals(io.lvjb.generated.LvAlign.CENTER,
                El.stack().align(io.lvjb.generated.LvAlign.CENTER).props.get(PropId.ALIGN));
    }
}
