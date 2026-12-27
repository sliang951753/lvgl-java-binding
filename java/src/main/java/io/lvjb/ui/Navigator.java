package io.lvjb.ui;

import io.lvjb.runtime.Layout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Plan v2 Phase 1 Batch 1.2: declarative navigation stack (the Compose
 * NavHost / SwiftUI NavigationStack analog). State-driven — the stack is a
 * {@link State} of {@link RouteEntry}; push/pop/replace mutate it and the
 * rendered tree reconciles. No imperative navigation RPC.
 *
 * <p>Each route page is wrapped in an {@link El#scope(String, Supplier)} keyed
 * by its unique route id, so a page's {@link Remember} state and
 * {@link Effects} follow its lifecycle: popping a route unmounts its scope and
 * runs DisposableEffect cleanups in LIFO order. By default only the top route
 * is mounted (embedded memory); a route marked {@code keepAlive} stays mounted
 * (HIDDEN) below the top so its scroll position and Remember state survive.
 *
 * <p>The Navigator is provided down the tree via a {@link CompositionLocal};
 * descendant pages call {@link #current()} to navigate without threading
 * callbacks through every layer.
 *
 * <pre>{@code
 * Navigator nav = new Navigator(Navigator.route("home", HomePage::new));
 * Host host = new Host(store, disp, nav::render);
 * // inside a page builder (runs during render): capture Navigator.current()
 * // into a local, then close over it in handlers (current() is only valid
 * // during render, like any CompositionLocal):
 * //   Navigator n = Navigator.current();
 * //   El.button().onClicked(() -> n.push(Navigator.route("detail", ...)));
 * }</pre>
 */
public final class Navigator {

    /** One route: a unique id (scope key), a page builder, and whether the
     *  page stays mounted (HIDDEN) when it is not the top of the stack. */
    public static final class RouteEntry {
        public final String id;
        public final Supplier<El> page;
        public final boolean keepAlive;

        public RouteEntry(String id, Supplier<El> page, boolean keepAlive) {
            if (id == null) throw new IllegalArgumentException("route id required");
            if (page == null) throw new IllegalArgumentException("route page required");
            this.id = id;
            this.page = page;
            this.keepAlive = keepAlive;
        }
    }

    /** Convenience factory: a non-keepAlive route. */
    public static RouteEntry route(String id, Supplier<El> page) {
        return new RouteEntry(id, page, false);
    }

    /** Convenience factory: explicit keepAlive. */
    public static RouteEntry route(String id, Supplier<El> page, boolean keepAlive) {
        return new RouteEntry(id, page, keepAlive);
    }

    private static final CompositionLocal<Navigator> LOCAL =
            new CompositionLocal<>(() -> null);

    private final State<List<RouteEntry>> stack;

    /** Create a navigator with a single root route. */
    public Navigator(RouteEntry root) {
        if (root == null) throw new IllegalArgumentException("root route required");
        List<RouteEntry> init = new ArrayList<>();
        init.add(root);
        this.stack = State.of(init);
    }

    /** The nearest provided Navigator (null outside a Navigator subtree). */
    public static Navigator current() {
        return LOCAL.current();
    }

    /** Push a route onto the top (it becomes the visible page). */
    public void push(RouteEntry r) {
        if (r == null) return;
        List<RouteEntry> next = new ArrayList<>(stack.get());
        next.add(r);
        stack.set(next);
    }

    /** Pop the top route (no-op at the root). The popped scope unmounts. */
    public void pop() {
        List<RouteEntry> cur = stack.get();
        if (cur.size() <= 1) return;
        List<RouteEntry> next = new ArrayList<>(cur);
        next.remove(next.size() - 1);
        stack.set(next);
    }

    /** Replace the top route in place (same stack depth). */
    public void replace(RouteEntry r) {
        if (r == null) return;
        List<RouteEntry> next = new ArrayList<>(stack.get());
        next.set(next.size() - 1, r);
        stack.set(next);
    }

    /** Pop everything above the root route. */
    public void popToRoot() {
        List<RouteEntry> cur = stack.get();
        if (cur.size() <= 1) return;
        List<RouteEntry> next = new ArrayList<>();
        next.add(cur.get(0));
        stack.set(next);
    }

    /** True when there is more than the root route (pop would do something). */
    public boolean canPop() {
        return stack.get().size() > 1;
    }

    /** Current stack depth. */
    public int size() {
        return stack.get().size();
    }

    /** The top (visible) route. */
    public RouteEntry top() {
        List<RouteEntry> s = stack.get();
        return s.get(s.size() - 1);
    }

    /** Read-only snapshot of the stack (root first). */
    public List<RouteEntry> routes() {
        return new ArrayList<>(stack.get());
    }

    /** Render the stack: provide this Navigator down, then mount the top
     *  route (plus any keepAlive routes below it, HIDDEN). Each page is a
     *  scope keyed by route id so its state follows its lifecycle. */
    public El render() {
        return LOCAL.provide(this, () -> {
            List<RouteEntry> s = stack.get();
            int topIdx = s.size() - 1;
            List<El> pages = new ArrayList<>();
            for (int i = 0; i < s.size(); i++) {
                RouteEntry r = s.get(i);
                boolean isTop = i == topIdx;
                if (!isTop && !r.keepAlive) continue;   // only top mounted by default
                final boolean hidden = !isTop;
                pages.add(El.scope(r.id, () -> {
                    El p = r.page.get();
                    return hidden ? p.hidden(true) : p;
                }));
            }
            return El.stack().key("nav-stack")
                    .width(Layout.pct(100)).height(Layout.pct(100))
                    .scrollable(false).padAll(0).borderWidth(0)
                    .children(pages.toArray(new El[0]));
        });
    }
}
