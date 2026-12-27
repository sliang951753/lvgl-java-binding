package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.Transition;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * U1d exit-animation state machine — extracted from Host (review r4
 * maintainability). A removed entry whose TRANSITION policy animates OPA
 * or HEIGHT defers its DELETE so the exit can play; Java declares the exit
 * TARGET (plain prop UPDATEs, C converges per policy) and waits for the
 * ANIM_READY / ANIM_CANCEL lifecycle record — no play commands, no upcalls.
 *
 * <p>Package-private collaborator; the final tree teardown (hardUnmount)
 * stays in Host and is supplied as a hook. Behavior is identical to the
 * former inline implementation.
 */
final class ExitController {
    private final EventDispatcher dispatcher;
    private final Consumer<Host.Entry> hardUnmount;

    /** Entries removed from the El tree but kept alive so their exit
     *  animation can play. Lifecycle records drive the final DELETE. */
    private final List<Host.Entry> exiting = new ArrayList<>();

    ExitController(EventDispatcher dispatcher, Consumer<Host.Entry> hardUnmount) {
        this.dispatcher = dispatcher;
        this.hardUnmount = hardUnmount;
    }

    /** Begin an exit if the policy animates an exit target; true when the
     *  node is kept alive (caller must NOT hard-delete it yet).
     *  Review fix (U1 leftover): only defer when the policy actually
     *  animates OPA or HEIGHT — the exit targets. A policy on some other
     *  prop (X, BG_COLOR…) never emits READY for OPA/HEIGHT, so deferring
     *  on it pinned the node forever. Such removals hard-delete at once.
     *  The exiting node is also made non-clickable so it cannot eat input
     *  while invisible-but-alive. */
    boolean beginExit(Host.Entry e) {
        if (e.scope != null) return false;   // shells have no node to fade
        Object policy = e.el.props.get(PropId.TRANSITION);
        if (!(policy instanceof byte[]) || !exitAnimates((byte[]) policy)) return false;
        e.exiting = true;
        exiting.add(e);
        // Exit interrupts any in-flight ENTER animation (Compose/SwiftUI
        // semantics): a PLAYING enter timeline keeps driving OPA/Y and would
        // fight the exit OPA target, so the exit transition never converges
        // and ANIM_READY never fires (the node stalls alive forever). Pause
        // the timeline first to freeze its pose; the exit fade then runs
        // alone. No-op for nodes without a timeline. Done BEFORE the exit
        // targets so the pause itself cannot race them.
        e.node.set(PropId.ANIM_PLAY, Transition.PAUSED);
        // exit targets: fade out + shrink height (both animatable); props
        // without a policy snap immediately, the rest converge in C.
        // Set targets BEFORE enabling ANIM_CANCEL so retargeting any in-flight
        // enter animation doesn't emit a premature CANCEL that aborts the exit.
        e.node.set(PropId.OPA, 0);
        e.node.set(PropId.HEIGHT, 0);
        e.node.set(PropId.CLICKABLE, 0);   // no input while exiting
        int nodeId = e.node.id();
        EventDispatcher.Listener prevReady = e.proxies.remove(EventMask.ANIM_READY);
        if (prevReady != null) dispatcher.off(nodeId, EventMask.ANIM_READY, prevReady);
        EventDispatcher.Listener prevCancel = e.proxies.remove(EventMask.ANIM_CANCEL);
        if (prevCancel != null) dispatcher.off(nodeId, EventMask.ANIM_CANCEL, prevCancel);
        EventDispatcher.Listener done = ev -> e.exiting = false; // marked; swept in frame()
        e.proxies.put(EventMask.ANIM_READY, done);
        e.proxies.put(EventMask.ANIM_CANCEL, done);
        dispatcher.on(nodeId, EventMask.ANIM_READY, done);
        dispatcher.on(nodeId, EventMask.ANIM_CANCEL, done);
        e.internalMask |= EventMask.ANIM_READY | EventMask.ANIM_CANCEL;
        e.node.enableEvents(EventMask.ANIM_READY | EventMask.ANIM_CANCEL);
        return true;
    }

    /** True if the runtime node currently belongs to an exiting entry. */
    boolean isExiting(io.lvjb.runtime.Node node) {
        for (Host.Entry e : exiting) if (e.node == node) return true;
        return false;
    }

    /** Cancel and hard-unmount any exiting entries whose node is a
     *  descendant of {@code ancestor} (called when a parent hard-unmounts
     *  so exiting children are not left orphaned in {@code exiting}). */
    void cancelSubtree(io.lvjb.runtime.Node ancestor) {
        if (ancestor == null || exiting.isEmpty()) return;
        for (int i = exiting.size() - 1; i >= 0; i--) {
            Host.Entry e = exiting.get(i);
            if (isDescendantOf(e.node, ancestor)) {
                exiting.remove(i);
                e.exiting = false;
                hardUnmount.accept(e);
            }
        }
    }

    /** Cancel and hard-unmount every exiting entry, regardless of ancestry.
     *  Called from Host.dispose(): an exiting root orphaned by a root-type
     *  switch is NOT a descendant of the new root, so cancelSubtree alone
     *  would leak its listeners. Drain from the tail; hardUnmount may itself
     *  cancelSubtree descendants out of {@code exiting}, so re-check isEmpty
     *  each pass (each entry is removed exactly once — no double unmount). */
    void cancelAll() {
        while (!exiting.isEmpty()) {
            Host.Entry e = exiting.remove(exiting.size() - 1);
            e.exiting = false;
            hardUnmount.accept(e);
        }
    }

    private static boolean isDescendantOf(io.lvjb.runtime.Node n, io.lvjb.runtime.Node ancestor) {
        for (io.lvjb.runtime.Node p = n.parent(); p != null; p = p.parent()) {
            if (p == ancestor) return true;
        }
        return false;
    }

    /** True when the policy animates OPA or HEIGHT with duration > 0 —
     *  exactly the props beginExit declares as exit targets. */
    private static boolean exitAnimates(byte[] blob) {
        if (blob == null || blob.length < 4 || blob[0] < 1 || blob[0] > 2) return false;
        int count = blob[1] & 0xFF;
        int elen = blob[0] == 1 ? 12 : 20;
        if (blob.length < 4 + elen * count) return false;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(blob)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            int prop = b.getShort(4 + elen * i) & 0xFFFF;
            if ((prop == PropId.OPA || prop == PropId.HEIGHT)
                    && b.getInt(4 + elen * i + 4) > 0) return true;
        }
        return false;
    }

    /** Sweep finished exits at the frame boundary (after record dispatch,
     *  before render — the DELETE rides this frame's diff). */
    void sweep() {
        for (int i = exiting.size() - 1; i >= 0; i--) {
            Host.Entry e = exiting.get(i);
            if (!e.exiting) {
                exiting.remove(i);
                hardUnmount.accept(e);
            }
        }
    }
}
