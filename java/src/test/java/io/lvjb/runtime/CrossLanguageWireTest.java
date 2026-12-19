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