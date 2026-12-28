package io.lvjb.ui;

import io.lvjb.generated.LvFlexAlign;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Pluggable touch/on-screen keyboard composition local — lets any reusable
 * {@link #textField} component trigger the host application's soft keyboard
 * declaratively without passing keyboard callbacks through every layer.
 *
 * <pre>{@code
 * SoftKeyboardLocal.provide(req -> store.dispatch(new OpenKeyboard(req)), () ->
 *     El.scope(() -> SoftKeyboardLocal.textField("IP Address", state.ip,
 *         SoftKeyboardLocal.InputType.IP_ADDRESS,
 *         val -> store.dispatch(new SetIp(val)))));
 * }</pre>
 */
public final class SoftKeyboardLocal {

    public enum InputType {
        TEXT,
        PASSWORD,
        NUMBER,
        IP_ADDRESS
    }

    /** Immutable request handed to the ambient soft keyboard handler. */
    public static final class Request {
        public final String label;
        public final String currentValue;
        public final InputType inputType;
        public final Consumer<String> onSubmit;

        public Request(String label, String currentValue, InputType inputType, Consumer<String> onSubmit) {
            this.label = label == null ? "" : label;
            this.currentValue = currentValue == null ? "" : currentValue;
            this.inputType = inputType == null ? InputType.TEXT : inputType;
            this.onSubmit = Objects.requireNonNull(onSubmit, "onSubmit");
        }
    }

    @FunctionalInterface
    public interface Handler {
        void open(Request request);
    }

    private static final CompositionLocal<Handler> LOCAL = new CompositionLocal<>(() -> null);

    private SoftKeyboardLocal() {}

    /** Provide an ambient soft keyboard handler to {@code content}. */
    public static El provide(Handler handler, Supplier<El> content) {
        return LOCAL.provide(handler, content);
    }

    /** Current ambient soft keyboard handler, or {@code null} if none provided. */
    public static Handler current() {
        return LOCAL.current();
    }

    /**
     * Touch-friendly themed text field that opens the ambient
     * {@link SoftKeyboardLocal} handler on tap.
     */
    public static El textField(String label, String value, InputType inputType, Consumer<String> onSubmit) {
        Objects.requireNonNull(onSubmit, "onSubmit");
        Theme t = ThemeScope.current();
        Handler kb = current();
        String display = (value == null || value.isEmpty())
                ? (label == null ? "" : label)
                : (inputType == InputType.PASSWORD ? mask(value.length()) : value);
        boolean placeholder = (value == null || value.isEmpty());
        int border = isDark(t.bg) ? 0xFF45454E : 0xFFC8C8D0;
        int surface = isDark(t.bg) ? 0xFF282830 : 0xFFFFFFFF;
        int txtCol = placeholder ? (isDark(t.bg) ? 0xFF8C8C96 : 0xFF76767E) : t.text;

        El field = El.row(8)
                .fillMaxWidth()
                .height(38)
                .pad(6, 12)
                .radius(6)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .bgColor(surface)
                .borderWidth(1)
                .borderColor(border)
                .focusedBorderColor(t.accent)
                .focusedBorderWidth(2)
                .clickable(true)
                .scrollable(false)
                .scrollbarMode(0)
                .children(El.label().text(display).textColor(txtCol));

        if (kb != null) {
            field = field.onClicked(() -> kb.open(new Request(label, value, inputType, onSubmit)));
        }
        return field;
    }

    private static String mask(int len) {
        char[] c = new char[len];
        java.util.Arrays.fill(c, '*');
        return new String(c);
    }

    private static boolean isDark(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) < 128_000;
    }
}
