package io.lvjb.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cross-language wire fixture: writes a real batch file consumed by the C
 * test (native/test/test_bridge.c argv[1]). The C side asserts LVGL state
 * via getters, proving Java encoder and C decoder agree byte-for-byte.
 *
 * Fixture path is fixed (build/wire-fixture.bin) so ctest can find it;
 * the test also verifies the bytes locally.
 */
class CrossLanguageWireTest {

    public static final Path FIXTURE =
            Path.of(System.getProperty("user.dir"), "build", "wire-fixture.bin");
    public static final Path SHARED_FIXTURE =
            Path.of(System.getProperty("user.dir"), "build", "wire-shared.bin");
    public static final Path RESKIN_FIXTURE =
            Path.of(System.getProperty("user.dir"), "build", "wire-reskin.bin");
    public static final Path DEL_FIXTURE =
            Path.of(System.getProperty("user.dir"), "build", "wire-styledel.bin");

    @Test
    void writeFixtureForCTest() throws Exception {
        StateStore s = new StateStore();
        Node root = s.create(WidgetType.OBJ, null);          // id 1
        Node label = s.create(WidgetType.LABEL, root);       // id 2
        label.set(PropId.TEXT, "from java");
        label.set(PropId.X, 11);
        label.set(PropId.Y, 22);
        Node slider = s.create(WidgetType.SLIDER, root);     // id 3
        slider.set(PropId.MIN_VALUE, -50);
        slider.set(PropId.MAX_VALUE, 150);
        slider.set(PropId.VALUE, 40);

        ByteBuffer batch = s.collectDiff();
        assertNotNull(batch);
        byte[] wire = RuntimePump.wireBytes(batch);

        // S1 shared-style fixture: a SECOND batch, written by the same Java
        // encoder, proving STYLE_DEF / PROP_STYLES / STYLE_DEL agree with C.
        // (Hand-written LE bytes caused two false bug reports before; the
        // fixture is always Java-generated now.)
        StateStore s2 = new StateStore();
        StyleSlot card = StyleSlot.of("fixture-card");
        s2.setStyle(card, Style.builder()
                .bgColor(0xFF204060).radius(7).padAll(9).build());
        Node a = s2.create(WidgetType.OBJ, null);            // id 1
        Node bb = s2.create(WidgetType.OBJ, null);           // id 2
        a.set(PropId.STYLES, StyleBinding.builder().add(card).build());
        bb.set(PropId.STYLES, StyleBinding.builder().add(card).build());
        byte[] shared = RuntimePump.wireBytes(s2.collectDiff());
        Files.createDirectories(FIXTURE.getParent());
        Files.write(SHARED_FIXTURE, shared);
        // re-skin: SAME slot id, new contents => exactly ONE op, no node ops
        s2.setStyle(card, Style.builder()
                .bgColor(0xFF903010).radius(7).padAll(9).build());
        byte[] reskin = RuntimePump.wireBytes(s2.collectDiff());
        Files.write(RESKIN_FIXTURE, reskin);
        // delete the style => one STYLE_DEL
        s2.deleteStyle(card);
        byte[] del = RuntimePump.wireBytes(s2.collectDiff());
        Files.write(DEL_FIXTURE, del);

        Files.createDirectories(FIXTURE.getParent());
        Files.write(FIXTURE, wire);
        assertTrue(Files.size(FIXTURE) > 16);

        // sanity: header + expected op count
        // 3 CREATE + 2 UPDATE (new nodes carry props inside CREATE handling;
        // root OBJ has no props) = 5
        ByteBuffer b = ByteBuffer.wrap(wire).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(BatchWriter.MAGIC, b.getInt(0));
        assertEquals(5, b.getShort(6));
    }
}