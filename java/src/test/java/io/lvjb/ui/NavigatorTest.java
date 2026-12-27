package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan v2 Phase 1 Batch 1.2: declarative Navigator stack. Pure Java.
 * Covers stack ops, top-only mounting + DisposableEffect cleanup on pop,
 * keepAlive state preservation, and CompositionLocal transmission.
 */
class NavigatorTest {

    private static Host host(java.util.function.Supplier<El> fn) {
        return new Host(new StateStore(), new EventDispatcher(), fn);
    }

    @Test
    void stackOperations() {
        Navigator nav = new Navigator(Navigator.route("root", () -> El.label().text("R")));
        assertEquals(1, nav.size());
        assertFalse(nav.canPop());
        assertEquals("root", nav.top().id);

        nav.push(Navigator.route("a", () -> El.label().text("A")));
        assertEquals(2, nav.size());
        assertTrue(nav.canPop());
        assertEquals("a", nav.top().id);

        nav.push(Navigator.route("b", () -> El.label().text("B")));
        assertEquals(3, nav.size());

        nav.replace(Navigator.route("c", () -> El.label().text("C")));
        assertEquals(3, nav.size(), "replace keeps depth");
        assertEquals("c", nav.top().id);

        nav.pop();
        assertEquals(2, nav.size());
        assertEquals("a", nav.top().id);

        nav.popToRoot();
        assertEquals(1, nav.size());
        assertEquals("root", nav.top().id);
        assertFalse(nav.canPop());

        nav.pop();                          // no-op at root
        assertEquals(1, nav.size());
    }

    @Test
    void onlyTopMountedAndPopRunsCleanup() {
        List<String> log = new ArrayList<>();
        Navigator nav = new Navigator(Navigator.route("root", () -> {
            Effects.disposableEffect(() -> { log.add("root+"); return () -> log.add("root-"); });
            return El.label().key("rootLbl").text("R");
        }));
        Host h = host(nav::render);
        h.frame();
        assertTrue(log.contains("root+"));
        assertNotNull(h.node("rootLbl"));

        nav.push(Navigator.route("detail", () -> {
            Effects.disposableEffect(() -> { log.add("detail+"); return () -> log.add("detail-"); });
            return El.label().key("detailLbl").text("D");
        }));
        h.frame();
        assertNotNull(h.node("detailLbl"));
        assertNull(h.node("rootLbl"), "non-keepAlive root unmounts when covered");
        assertTrue(log.contains("root-"), "root DisposableEffect cleanup runs on unmount");

        nav.pop();
        h.frame();
        assertNull(h.node("detailLbl"));
        assertTrue(log.contains("detail-"), "popped route cleanup runs");
        assertNotNull(h.node("rootLbl"), "root remounts on pop");
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepAlivePreservesRememberAndHides() {
        State<Integer>[] cap = new State[1];
        Navigator nav = new Navigator(Navigator.route("home", () -> {
            State<Integer> ctr = Remember.remember(() -> State.of(0));
            cap[0] = ctr;
            return El.label().key("homeLbl").text("H" + ctr.get());
        }, true));
        Host h = host(nav::render);
        h.frame();
        cap[0].set(7);
        h.frame();
        assertEquals(7, cap[0].get());

        nav.push(Navigator.route("detail", () -> El.label().key("detailLbl").text("D")));
        h.frame();
        assertNotNull(h.node("homeLbl"), "keepAlive home stays mounted below top");
        assertEquals(Integer.valueOf(1), h.node("homeLbl").get(PropId.HIDDEN),
                "covered keepAlive page is HIDDEN");
        assertEquals(7, cap[0].get(), "keepAlive Remember state preserved");

        nav.pop();
        h.frame();
        assertNotNull(h.node("homeLbl"));
        assertEquals(7, cap[0].get(), "state survives pop");
        assertEquals(Integer.valueOf(0), h.node("homeLbl").get(PropId.HIDDEN),
                "top page visible again");
    }

    @Test
    void compositionLocalTransmitsNavigator() {
        Navigator[] seen = new Navigator[1];
        Navigator nav = new Navigator(Navigator.route("root", () -> {
            seen[0] = Navigator.current();
            return El.label().text("R");
        }));
        Host h = host(nav::render);
        h.frame();
        assertSame(nav, seen[0], "page sees the provided Navigator via current()");
    }
}
