package io.lvjb.ui;

import io.lvjb.runtime.PropId;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;

/**
 * Plan v2 Phase 3 Batch 3.2 (A3b): declarative input-group scope — the
 * industrial-HMI keypad / encoder / external-keyboard focus analog.
 *
 * <p>{@link #provide} declares "this subtree belongs to focus group
 * {@code groupId}" via a {@link CompositionLocal}; descendant {@link El#focusable}
 * nodes join that group automatically. A runtime stack of active groups makes
 * the topmost mounted scope the active input group (bound to every keypad /
 * encoder indev through {@link PropId#FOCUS_DEFAULT}); when a scope unmounts
 * the previous group reclaims input — so a modal mounted with its own group
 * isolates keys, and dismissing it restores the page underneath (no key
 * bleed-through). This is state-driven focus, not an imperative focus RPC:
 * {@link El#autoFocus} is a hint ({@link PropId#FOCUS_REQUEST}), LVGL owns the
 * actual focused object and reports FOCUSED / DEFOCUSED back through events.
 *
 * <pre>{@code
 * // page (group 1)
 * FocusGroupScope.provide(1, () -> El.column(0).children(
 *     El.button().key("name").focusable().autoFocus(1),
 *     El.button().key("ok").focusable()));
 * // modal overlay (group 2) — keys isolated while mounted; page resumes on close
 * FocusGroupScope.provide(2, () -> dialog());
 * }</pre>
 */
public final class FocusGroupScope {

    private static final CompositionLocal<Integer> LOCAL =
            new CompositionLocal<>(() -> 0);
    /** Topmost active group id (0 = none). Focusable nodes read this to decide
     *  FOCUS_DEFAULT reactively; scopes subscribe by reading it during render. */
    private static final State<Integer> ACTIVE = State.of(0);
    private static final Deque<Integer> STACK = new ArrayDeque<>();

    private FocusGroupScope() {}

    /** The ambient group id provided by the nearest enclosing scope (0 if
     *  none). Valid during render, like any CompositionLocal. */
    public static int current() { return LOCAL.current(); }

    /** The currently active input group id (top of the mount stack). */
    public static int activeGroup() { return ACTIVE.get(); }

    /** Provide {@code groupId} to a subtree and make it the active input group
     *  while mounted; the previous group reclaims input on unmount. */
    public static El provide(int groupId, Supplier<El> content) {
        if (groupId <= 0) throw new IllegalArgumentException("groupId > 0");
        return LOCAL.provide(groupId, () -> El.scope(() -> {
            Effects.disposableEffect(() -> {
                STACK.push(groupId);
                ACTIVE.set(groupId);
                return () -> {
                    STACK.remove(groupId);
                    ACTIVE.set(STACK.isEmpty() ? 0 : STACK.peek());
                };
            });
            return content.get();
        }));
    }
}
