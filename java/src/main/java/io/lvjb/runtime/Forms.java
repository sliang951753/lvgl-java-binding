package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * W1 form-widget descriptor helpers.
 *
 * Most form props are plain STR/I32 (OPTIONS "\n"-joined, SELECTED index,
 * ONE_LINE/PASSWORD flags, KB_TEXTAREA node-id indirection...). Only two
 * need encoding:
 *
 * DIGIT_FORMAT (2B): digits u8 | sep_pos u8 (spinbox; sep_pos counts from
 *                    the RIGHT, 0 = no separator)
 * BTN_CTRL:          ver u8=1 | pad u8 | count u16 | count * u32 ctrl
 *                    (ctrl bits = LVGL lv_buttonmatrix_ctrl_t values;
 *                    use the generated LvButtonmatrixCtrl constants)
 *
 * BTN_MAP travels as a plain STR: entries joined with "\n"; an EMPTY
 * entry ("a\n\nb") is a row break. C parses it into a heap-owned
 * const char*[] with the required "" terminator.
 */
public final class Forms {
    private Forms() {}

    /** spinbox digit format: total digits + separator position from right. */
    public static byte[] digitFormat(int digits, int sepPos) {
        if (digits <= 0 || digits > 255) throw new IllegalArgumentException("digits " + digits);
        if (sepPos < 0 || sepPos > 255) throw new IllegalArgumentException("sepPos " + sepPos);
        return new byte[]{(byte) digits, (byte) sepPos};
    }

    /** buttonmatrix ctrl map, one u32 per button (LVGL copies it in C). */
    public static byte[] btnCtrl(int... ctrls) {
        if (ctrls == null || ctrls.length == 0 || ctrls.length > 0xFFFF)
            throw new IllegalArgumentException("ctrls");
        ByteBuffer b = ByteBuffer.allocate(4 + 4 * ctrls.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) 0).putShort((short) ctrls.length);
        for (int c : ctrls) b.putInt(c);
        return b.array();
    }

    /** Join button labels into a BTN_MAP string; "" entries = row breaks. */
    public static String btnMap(String... labels) {
        if (labels == null || labels.length == 0)
            throw new IllegalArgumentException("labels");
        for (String s : labels)
            if (s == null || s.indexOf('\n') >= 0)
                throw new IllegalArgumentException("label must be non-null, no newline: " + s);
        return String.join("\n", labels);
    }

    /** Join option labels for dropdown/roller OPTIONS. */
    public static String options(String... opts) {
        if (opts == null || opts.length == 0)
            throw new IllegalArgumentException("options");
        for (String s : opts)
            if (s == null || s.isEmpty() || s.indexOf('\n') >= 0)
                throw new IllegalArgumentException("option must be non-empty, no newline: " + s);
        return String.join("\n", opts);
    }
}