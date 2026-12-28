package io.lvjb.ui;

import io.lvjb.runtime.StyleSlot;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Immutable, composable element modifier chain — the Jetpack Compose
 * {@code Modifier} analog for {@code io.lvjb.ui}.
 *
 * <p>Custom components can accept a {@code Modifier} parameter and apply it
 * via {@link El#modifier(Modifier)}, letting callers control sizing, padding,
 * background, alignment, and click behavior without multiplying overloads:
 *
 * <pre>{@code
 * Modifier cardMod = Modifier.of()
 *     .fillMaxWidth()
 *     .padding(12, 16)
 *     .background(0xFFFFFFFF)
 *     .radius(8)
 *     .clickable(() -> dispatch(new CardClicked()));
 *
 * El.column(8).modifier(cardMod).children(...);
 * }</pre>
 */
public final class Modifier {

    /** Empty no-op modifier. */
    public static final Modifier NONE = new Modifier(null, null);

    private final Modifier prev;
    private final UnaryOperator<El> step;

    private Modifier(Modifier prev, UnaryOperator<El> step) {
        this.prev = prev;
        this.step = step;
    }

    /** Entrypoint for building a modifier chain (alias for {@link #NONE}). */
    public static Modifier of() {
        return NONE;
    }

    /** Append a single {@link El} transformation step. */
    public Modifier with(UnaryOperator<El> op) {
        Objects.requireNonNull(op, "op");
        return new Modifier(this, op);
    }

    /** Compose another modifier chain after this one (left-to-right order). */
    public Modifier then(Modifier other) {
        if (other == null || other == NONE) return this;
        if (this == NONE) return other;
        List<UnaryOperator<El>> steps = other.collectSteps();
        Modifier cur = this;
        for (UnaryOperator<El> s : steps) {
            cur = new Modifier(cur, s);
        }
        return cur;
    }

    /** Conditionally apply modifier additions when {@code cond} is true. */
    public Modifier when(boolean cond, UnaryOperator<Modifier> fn) {
        Objects.requireNonNull(fn, "fn");
        return cond ? Objects.requireNonNull(fn.apply(this), "when result") : this;
    }

    /** Apply all accumulated steps in declaration order to {@code target}. */
    public El apply(El target) {
        Objects.requireNonNull(target, "target");
        if (this == NONE) return target;
        List<UnaryOperator<El>> steps = collectSteps();
        El cur = target;
        for (UnaryOperator<El> s : steps) {
            cur = Objects.requireNonNull(s.apply(cur), "modifier step returned null");
        }
        return cur;
    }

    private List<UnaryOperator<El>> collectSteps() {
        List<UnaryOperator<El>> rev = new ArrayList<>();
        for (Modifier m = this; m != null && m.step != null; m = m.prev) {
            rev.add(m.step);
        }
        List<UnaryOperator<El>> ordered = new ArrayList<>(rev.size());
        for (int i = rev.size() - 1; i >= 0; i--) {
            ordered.add(rev.get(i));
        }
        return ordered;
    }

    // --- Sizing ---
    public Modifier width(int px)          { return with(e -> e.width(px)); }
    public Modifier height(int px)         { return with(e -> e.height(px)); }
    public Modifier size(int w, int h)     { return with(e -> e.size(w, h)); }
    public Modifier size(int square)       { return with(e -> e.size(square)); }
    public Modifier widthPct(int pct)      { return with(e -> e.widthPct(pct)); }
    public Modifier heightPct(int pct)     { return with(e -> e.heightPct(pct)); }
    public Modifier fillMaxWidth()         { return with(El::fillMaxWidth); }
    public Modifier fillMaxHeight()        { return with(El::fillMaxHeight); }
    public Modifier fillMaxSize()          { return with(El::fillMaxSize); }
    public Modifier wrapContentWidth()     { return with(El::wrapContentWidth); }
    public Modifier wrapContentHeight()    { return with(El::wrapContentHeight); }
    public Modifier wrapContentSize()      { return with(El::wrapContentSize); }
    public Modifier weight(int grow)       { return with(e -> e.flexGrow(grow)); }
    public Modifier flexGrow(int grow)     { return with(e -> e.flexGrow(grow)); }

    // --- Position & alignment ---
    public Modifier offset(int x, int y)   { return with(e -> e.x(x).y(y)); }
    public Modifier align(int lvAlign)     { return with(e -> e.align(lvAlign)); }
    public Modifier floating(boolean b)    { return with(e -> e.floating(b)); }

    // --- Padding ---
    public Modifier padding(int all)       { return with(e -> e.padAll(all)); }
    public Modifier padding(int vertical, int horizontal) {
        return with(e -> e.pad(vertical, horizontal));
    }
    public Modifier padding(int top, int right, int bottom, int left) {
        return with(e -> e.pad(top, right, bottom, left));
    }
    public Modifier paddingHorizontal(int px) { return with(e -> e.padHorizontal(px)); }
    public Modifier paddingVertical(int px)   { return with(e -> e.padVertical(px)); }
    public Modifier paddingTop(int px)        { return with(e -> e.padTop(px)); }
    public Modifier paddingBottom(int px)     { return with(e -> e.padBottom(px)); }
    public Modifier paddingLeft(int px)       { return with(e -> e.padLeft(px)); }
    public Modifier paddingRight(int px)      { return with(e -> e.padRight(px)); }

    // --- Visuals ---
    public Modifier background(int argb)   { return with(e -> e.bgColor(argb)); }
    public Modifier radius(int px)         { return with(e -> e.radius(px)); }
    public Modifier border(int width, int argb) {
        return with(e -> e.borderWidth(width).borderColor(argb));
    }
    public Modifier borderWidth(int px)    { return with(e -> e.borderWidth(px)); }
    public Modifier borderColor(int argb)  { return with(e -> e.borderColor(argb)); }
    public Modifier pressedBgColor(int argb) { return with(e -> e.pressedBgColor(argb)); }
    public Modifier pressedOpa(int opa)      { return with(e -> e.pressedOpa(opa)); }
    public Modifier focusedBorderColor(int argb) { return with(e -> e.focusedBorderColor(argb)); }
    public Modifier focusedBorderWidth(int px)   { return with(e -> e.focusedBorderWidth(px)); }
    public Modifier hoveredBgColor(int argb) { return with(e -> e.hoveredBgColor(argb)); }
    public Modifier checkedBgColor(int argb) { return with(e -> e.checkedBgColor(argb)); }
    public Modifier alpha(int opa)         { return with(e -> e.opa(opa)); }
    public Modifier opa(int opa)           { return with(e -> e.opa(opa)); }
    public Modifier shadow(int width, int ofsX, int ofsY, int spread, int argb, int opa) {
        return with(e -> e.shadow(width, ofsX, ofsY, spread, argb, opa));
    }
    public Modifier style(StyleSlot... slots) {
        StyleSlot[] copy = slots.clone();
        return with(e -> e.style(copy));
    }
    public Modifier transition(TransitionSpec spec) {
        Objects.requireNonNull(spec, "spec");
        return with(e -> e.transition(spec));
    }
    public Modifier enterAnimation(AnimTimeline timeline) {
        Objects.requireNonNull(timeline, "timeline");
        return with(e -> e.enterAnimation(timeline));
    }

    // --- Scrolling & state flags ---
    public Modifier scrollable(boolean b)  { return with(e -> e.scrollable(b)); }
    public Modifier scrollMode(int mask)   { return with(e -> e.scrollMode(mask)); }
    public Modifier scrollbarMode(int mode){ return with(e -> e.scrollbarMode(mode)); }
    public Modifier hidden(boolean b)      { return with(e -> e.hidden(b)); }
    public Modifier disabled(boolean b)    { return with(e -> e.disabled(b)); }

    // --- Interaction & identity ---
    public Modifier clickable(boolean b)   { return with(e -> e.clickable(b)); }
    public Modifier clickable(El.Handler onClick) {
        Objects.requireNonNull(onClick, "onClick");
        return with(e -> e.clickable(true).onClicked(onClick));
    }
    public Modifier focusable()            { return with(El::focusable); }
    public Modifier onKey(El.IntHandler h) {
        Objects.requireNonNull(h, "onKey");
        return with(e -> e.onKey(h));
    }
    public Modifier key(String key)        {
        Objects.requireNonNull(key, "key");
        return with(e -> e.key(key));
    }
}
