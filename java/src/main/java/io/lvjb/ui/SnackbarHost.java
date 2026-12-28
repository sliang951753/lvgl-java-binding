package io.lvjb.ui;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;

import java.util.Objects;

/**
 * Reusable toast / snackbar host — the Jetpack Compose {@code SnackbarHost}
 * analog. Renders a non-blocking floating pill anchored at bottom-center with
 * smooth enter/exit transitions and an optional action button.
 */
public final class SnackbarHost {

    private static final AnimTimeline ENTER = AnimTimeline.fadeIn(160);
    private static final TransitionSpec EXIT = TransitionSpec.opacity(140);

    private SnackbarHost() {}

    /** Immutable snackbar payload for {@link Controller}. */
    public static final class Message {
        public final String text;
        public final String actionLabel;
        public final El.Handler onAction;

        public Message(String text, String actionLabel, El.Handler onAction) {
            this.text = Objects.requireNonNull(text, "text");
            this.actionLabel = actionLabel;
            this.onAction = onAction;
        }
    }

    /**
     * Stateful snackbar controller (Compose {@code SnackbarHostState} analog).
     * Exposes {@link ReadState} for reactive rendering and supports optional
     * timed auto-dismiss via {@link HostPump#postDelayed}.
     */
    public static final class Controller {
        private final State<Message> current = State.of(null);
        private long generation;

        public ReadState<Message> state() {
            return current;
        }

        public void show(String text) {
            show(text, null, null);
        }

        public void show(String text, String actionLabel, El.Handler onAction) {
            generation++;
            current.set(new Message(text, actionLabel, onAction));
        }

        /** Show a message and auto-dismiss it after {@code durationMs} via {@code pump}. */
        public void show(HostPump pump, String text, long durationMs) {
            show(pump, text, null, null, durationMs);
        }

        public void show(HostPump pump, String text, String actionLabel,
                         El.Handler onAction, long durationMs) {
            Objects.requireNonNull(pump, "pump");
            long token = ++generation;
            current.set(new Message(text, actionLabel, onAction));
            if (durationMs > 0L) {
                pump.postDelayed(durationMs, () -> {
                    if (generation == token) current.set(null);
                });
            }
        }

        public void dismiss() {
            generation++;
            current.set(null);
        }
    }

    /** Render a reactive snackbar host bound to {@code controller} (bottom-center). */
    public static El host(Controller controller) {
        return host(controller, LvAlign.BOTTOM_MID, -24);
    }

    /** Render a reactive snackbar host with custom alignment and vertical offset. */
    public static El host(Controller controller, int lvAlign, int offsetY) {
        Objects.requireNonNull(controller, "controller");
        return El.scope(() -> {
            Message msg = controller.state().get();
            if (msg == null) return El.box().size(0, 0).floating(true).hidden(true).clickable(false);
            return banner(msg.text, msg.actionLabel, msg.onAction, lvAlign, offsetY);
        });
    }

    /** Render a standalone floating snackbar banner (returns null when message is blank). */
    public static El banner(String message) {
        return banner(message, null, null, LvAlign.BOTTOM_MID, -24);
    }

    /** Render a floating snackbar banner with an optional action button. */
    public static El banner(String message, String actionLabel, El.Handler onAction) {
        return banner(message, actionLabel, onAction, LvAlign.BOTTOM_MID, -24);
    }

    /** Render a floating snackbar banner with custom alignment and vertical offset. */
    public static El banner(String message, String actionLabel, El.Handler onAction,
                            int lvAlign, int offsetY) {
        if (message == null || message.isEmpty()) return null;
        Theme t = ThemeScope.current();
        El actionEl = null;
        if (actionLabel != null && !actionLabel.isEmpty() && onAction != null) {
            actionEl = El.button()
                    .wrapContentSize()
                    .padAll(0).pad(4, 10)
                    .radius(4)
                    .bgColor(t.accent)
                    .borderWidth(0)
                    .onClicked(onAction)
                    .children(El.label().text(actionLabel).textColor(0xFFFFFFFF));
        }
        return El.row(12)
                .wrapContentSize()
                .padAll(0).pad(10, 18)
                .radius(10)
                .floating(true)
                .align(lvAlign)
                .y(offsetY)
                .mainAlign(LvFlexAlign.ALIGN_CENTER)
                .crossAlign(LvFlexAlign.ALIGN_CENTER)
                .trackAlign(LvFlexAlign.ALIGN_CENTER)
                .bgColor(0xEE1E293B)
                .borderWidth(1)
                .borderColor(0xFF334155)
                .shadow(20, 0, 6, 0, 0xFF000000, 90)
                .scrollable(false)
                .scrollbarMode(0)
                .enterAnimation(ENTER)
                .transition(EXIT)
                .children(
                        El.label().text(message).textColor(0xFFFFFFFF),
                        actionEl
                );
    }
}
