package io.lvjb.runtime;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * M4c style descriptors: declarative, immutable byte blobs sent as regular
 * BLOB props. C decodes them into lv_obj_set_local_style_prop / typed
 * setters with part+state selectors. No JNI change, no wire schema bump —
 * descriptors ride inside VT_BLOB values (docs/design.md §7.2).
 *
 * Selector encoding (u32): low byte = binding PART id, remaining bits =
 * binding STATE mask. Binding spaces are stable across LVGL upgrades
 * (same rule as PropId/WidgetType).
 *
 * PART ids:  0 MAIN, 1 INDICATOR, 2 KNOB, 3 ITEMS, 4 SCROLLBAR, 5 SELECTED
 * STATE bits: 1 CHECKED, 2 FOCUSED, 4 FOCUS_KEY, 8 PRESSED, 16 DISABLED,
 *             32 HOVERED, 64 EDITED, 128 USER_1
 *
 * Blob formats v1 (LE), all start u8 version=1:
 *
 * BG_GRAD (12B):    ver u8 | dir u8 (LvGradDir: 0 none,1 VER,2 HOR) | pad u16 |
 *                   main argb u32 | grad argb u32
 *                   (main stop 0 / grad stop 255 fixed in v1)
 * SHADOW (24B):     ver u8 | opa u8 | pad u16 | width i32 | ofs_x i32 |
 *                   ofs_y i32 | spread i32 | argb u32
 * TEXT_STYLE (12B): ver u8 | font u8 (size id: 12/14/16/18/20/24/28) |
 *                   align u8 (LvTextAlign) | pad u8 | letter_space i32 |
 *                   line_space i32
 * STYLE_EXT:        ver u8 | count u16 | entries:
 *                   selector u32 | style_prop u8 (binding STYLE_* id) |
 *                   value_type u8 (1 i32, 2 argb u32) | value u32
 */
public final class StyleDescriptor {
    private StyleDescriptor() {}

    // binding part ids
    public static final int PART_MAIN = 0, PART_INDICATOR = 1, PART_KNOB = 2,
            PART_ITEMS = 3, PART_SCROLLBAR = 4, PART_SELECTED = 5;
    // binding state bits
    public static final int STATE_CHECKED = 1, STATE_FOCUSED = 2,
            STATE_FOCUS_KEY = 4, STATE_PRESSED = 8, STATE_DISABLED = 16,
            STATE_HOVERED = 32, STATE_EDITED = 64, STATE_USER_1 = 128;

    // binding style-prop ids for STYLE_EXT entries (append-only).
    // Mirrored in lvjb_style.c; deliberately NOT LVGL's LV_STYLE_* numbers.
    public static final int STYLE_BG_COLOR = 1, STYLE_BG_OPA = 2,
            STYLE_TEXT_COLOR = 3, STYLE_RADIUS = 4, STYLE_BORDER_WIDTH = 5,
            STYLE_BORDER_COLOR = 6, STYLE_BORDER_OPA = 7, STYLE_PAD_ALL = 8,
            STYLE_OPA = 9, STYLE_PAD_TOP = 10, STYLE_PAD_BOTTOM = 11,
            STYLE_PAD_LEFT = 12, STYLE_PAD_RIGHT = 13,
            STYLE_PAD_ROW = 14, STYLE_PAD_COLUMN = 15;
    // W5 (append-only): widgets-demo parity
    public static final int STYLE_ARC_WIDTH = 16, STYLE_ARC_COLOR = 17,
            STYLE_ARC_OPA = 18, STYLE_ARC_ROUNDED = 19, STYLE_TEXT_OPA = 20,
            STYLE_MARGIN_ALL = 21, STYLE_LENGTH = 22, STYLE_MAX_HEIGHT = 23,
            STYLE_LINE_WIDTH = 24, STYLE_LINE_COLOR = 25;
    // W5c (append-only): per-selector bg gradient (chart area fill etc.)
    public static final int STYLE_BG_GRAD_COLOR = 26, STYLE_BG_GRAD_DIR = 27,
            STYLE_BG_MAIN_STOP = 28, STYLE_BG_GRAD_STOP = 29;

    public static int selector(int part, int stateMask) {
        if (part < 0 || part > 5) throw new IllegalArgumentException("part " + part);
        if ((stateMask & ~0xFF) != 0) throw new IllegalArgumentException("state mask");
        return part | (stateMask << 8);
    }

    /** BG gradient on MAIN. dir uses LvGradDir values:
     * 0 NONE, 1 VERTICAL, 2 HORIZONTAL (LVGL enum order!). */
    public static byte[] gradient(int dir, Color main, Color grad) {
        ByteBuffer b = buf(12);
        b.put((byte) 1).put((byte) dir).putShort((short) 0)
         .putInt(main.argb).putInt(grad.argb);
        return b.array();
    }

    public static byte[] shadow(int width, int ofsX, int ofsY, int spread, Color c, int opa) {
        ByteBuffer b = buf(24);
        b.put((byte) 1).put((byte) opa).putShort((short) 0)
         .putInt(width).putInt(ofsX).putInt(ofsY).putInt(spread).putInt(c.argb);
        return b.array();
    }

    /** font: built-in montserrat size id (12,14,16,18,20,24,28). */
    public static byte[] text(int fontSize, int textAlign, int letterSpace, int lineSpace) {
        switch (fontSize) {
            case 12: case 14: case 16: case 18: case 20: case 24: case 28: break;
            default: throw new IllegalArgumentException("font size " + fontSize);
        }
        ByteBuffer b = buf(12);
        b.put((byte) 1).put((byte) fontSize).put((byte) textAlign).put((byte) 0)
         .putInt(letterSpace).putInt(lineSpace);
        return b.array();
    }

    /** Builder for part/state-scoped style entries (STYLE_EXT). */
    public static ExtBuilder ext() { return new ExtBuilder(); }

    public static final class ExtBuilder {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private int count;

        private void entry(int selector, int styleProp, int valueType, int value) {
            ByteBuffer t = buf(10);
            t.putInt(selector).put((byte) styleProp).put((byte) valueType).putInt(value);
            out.write(t.array(), 0, 10);
            count++;
        }
        public ExtBuilder num(int selector, int styleProp, int value) {
            entry(selector, styleProp, 1, value); return this;
        }
        public ExtBuilder color(int selector, int styleProp, Color c) {
            entry(selector, styleProp, 2, c.argb); return this;
        }
        public byte[] build() {
            if (count > 0xFFFF) throw new IllegalStateException("too many entries");
            ByteBuffer hdr = buf(3);
            hdr.put((byte) 1).putShort((short) count);
            byte[] body = out.toByteArray();
            byte[] all = new byte[3 + body.length];
            System.arraycopy(hdr.array(), 0, all, 0, 3);
            System.arraycopy(body, 0, all, 3, body.length);
            return all;
        }
    }

    private static ByteBuffer buf(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }
}
