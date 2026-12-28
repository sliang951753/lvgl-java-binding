package io.lvjb.ui;

import io.lvjb.generated.LvEventCode;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Headless declarative UI test harness — the Jetpack Compose
 * {@code ComposeTestRule} analog for {@code io.lvjb.ui}.
 *
 * <p>Pure {@code java.base} (zero external test framework dependency), so it
 * works identically in JUnit 5 tests and standalone self-test runners without
 * loading the native LVGL library:
 *
 * <pre>{@code
 * try (LvjbTestHost ui = LvjbTestHost.create(() -> myApp(store))) {
 *     ui.onNodeWithKey("inc-btn").assertExists().performClick();
 *     ui.onNodeWithKey("count-lbl").assertTextEquals("1");
 * }
 * }</pre>
 */
public final class LvjbTestHost implements AutoCloseable {

    private final StateStore store;
    private final EventDispatcher dispatcher;
    private final Host host;

    private LvjbTestHost(Supplier<El> rootFn) {
        this.store = new StateStore();
        this.dispatcher = new EventDispatcher();
        this.store.setDispatcher(this.dispatcher);
        this.host = new Host(this.store, this.dispatcher, Objects.requireNonNull(rootFn, "rootFn"));
        this.host.frame();
    }

    /** Create a headless test host and execute the initial mount frame. */
    public static LvjbTestHost create(Supplier<El> rootFn) {
        return new LvjbTestHost(rootFn);
    }

    public Host host() { return host; }
    public StateStore store() { return store; }
    public EventDispatcher dispatcher() { return dispatcher; }

    /** Advance one declarative frame with no incoming events. */
    public LvjbTestHost frame() {
        host.frame();
        return this;
    }

    /** Simulate a display/window resize event (updates {@link Host#viewportWidth()} / height). */
    public LvjbTestHost resize(int width, int height) {
        host.frame(wireEvent(EventRecord.TYPE_SIZE, LvEventCode.RESOLUTION_CHANGED, Node.SCREEN, width, height));
        return this;
    }

    public String dumpTree() { return host.dumpTree(); }

    /** Look up a mounted node by its {@link El#key(String)}. */
    public NodeHandle onNodeWithKey(String key) {
        Objects.requireNonNull(key, "key");
        return new NodeHandle("key=\"" + key + "\"", () -> host.node(key));
    }

    /** Look up the first mounted node whose {@link PropId#TEXT} equals {@code text}. */
    public NodeHandle onNodeWithText(String text) {
        Objects.requireNonNull(text, "text");
        return new NodeHandle("text=\"" + text + "\"", () -> findByText(host.rootNode(), text));
    }

    @Override
    public void close() {
        host.dispose();
    }

    private static Node findByText(Node n, String text) {
        if (n == null) return null;
        if (text.equals(n.getString(PropId.TEXT, null))) return n;
        for (Node c : n.children()) {
            Node found = findByText(c, text);
            if (found != null) return found;
        }
        return null;
    }

    private static EventRecord[] wireEvent(int recordType, int eventCode, int nodeId, int p0, int p1) {
        ByteBuffer buf = ByteBuffer.allocate(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort(0, (short) recordType);
        buf.putShort(2, (short) eventCode);
        buf.putInt(4, nodeId);
        buf.putInt(12, p0);
        buf.putInt(16, p1);
        return EventRecord.decode(buf, 1);
    }

    /** Fluent assertion + interaction handle for a queried UI node. */
    public final class NodeHandle {
        private final String desc;
        private final Supplier<Node> lookup;

        private NodeHandle(String desc, Supplier<Node> lookup) {
            this.desc = desc;
            this.lookup = lookup;
        }

        /** Raw runtime {@link Node} (or {@code null} if not mounted). */
        public Node node() { return lookup.get(); }

        private Node requireNode() {
            Node n = lookup.get();
            if (n == null) throw new AssertionError("Expected node [" + desc + "] to exist, but it was not found");
            return n;
        }

        public NodeHandle assertExists() {
            requireNode();
            return this;
        }

        public NodeHandle assertDoesNotExist() {
            Node n = lookup.get();
            if (n != null) throw new AssertionError("Expected node [" + desc + "] not to exist, but found id=" + n.id());
            return this;
        }

        public NodeHandle assertTextEquals(String expected) {
            Node n = requireNode();
            String actual = n.getString(PropId.TEXT, null);
            if (!Objects.equals(expected, actual)) {
                throw new AssertionError("Node [" + desc + "] text mismatch: expected=\"" + expected + "\" actual=\"" + actual + "\"");
            }
            return this;
        }

        public NodeHandle assertTextContains(String substring) {
            Node n = requireNode();
            String actual = n.getString(PropId.TEXT, "");
            if (!actual.contains(substring)) {
                throw new AssertionError("Node [" + desc + "] text \"" + actual + "\" does not contain \"" + substring + "\"");
            }
            return this;
        }

        public NodeHandle assertValueEquals(int expected) {
            Node n = requireNode();
            int actual = n.getInt(PropId.VALUE, Integer.MIN_VALUE);
            if (actual != expected) {
                throw new AssertionError("Node [" + desc + "] value mismatch: expected=" + expected + " actual=" + actual);
            }
            return this;
        }

        public NodeHandle assertChecked(boolean expected) {
            Node n = requireNode();
            boolean actual = n.getInt(PropId.CHECKED, 0) != 0;
            if (actual != expected) {
                throw new AssertionError("Node [" + desc + "] checked mismatch: expected=" + expected + " actual=" + actual);
            }
            return this;
        }

        public NodeHandle assertHidden(boolean expected) {
            Node n = requireNode();
            boolean actual = n.getInt(PropId.HIDDEN, 0) != 0;
            if (actual != expected) {
                throw new AssertionError("Node [" + desc + "] hidden mismatch: expected=" + expected + " actual=" + actual);
            }
            return this;
        }

        public NodeHandle assertDisabled(boolean expected) {
            Node n = requireNode();
            boolean actual = n.getInt(PropId.DISABLED, 0) != 0;
            if (actual != expected) {
                throw new AssertionError("Node [" + desc + "] disabled mismatch: expected=" + expected + " actual=" + actual);
            }
            return this;
        }

        /** Simulate a click and advance one frame. */
        public NodeHandle performClick() {
            Node n = requireNode();
            host.frame(wireEvent(EventRecord.TYPE_INPUT, LvEventCode.CLICKED, n.id(), 0, 0));
            return this;
        }

        /** Simulate a long press and advance one frame. */
        public NodeHandle performLongClick() {
            Node n = requireNode();
            host.frame(wireEvent(EventRecord.TYPE_INPUT, LvEventCode.LONG_PRESSED, n.id(), 0, 0));
            return this;
        }

        /** Simulate a VALUE_CHANGED event (slider/arc/dropdown) and advance one frame. */
        public NodeHandle performValueChange(int value) {
            Node n = requireNode();
            host.frame(wireEvent(EventRecord.TYPE_VALUE, LvEventCode.VALUE_CHANGED, n.id(), value, 0));
            return this;
        }

        /** Simulate CHECKED or UNCHECKED event (checkbox/switch) and advance one frame. */
        public NodeHandle performCheck(boolean checked) {
            Node n = requireNode();
            int code = checked ? LvEventCode.CHECKED : LvEventCode.UNCHECKED;
            host.frame(wireEvent(EventRecord.TYPE_INPUT, code, n.id(), 0, 0));
            return this;
        }

        /** Simulate a SCROLL event and advance one frame. */
        public NodeHandle performScroll(int scrollX, int scrollY) {
            Node n = requireNode();
            host.frame(wireEvent(EventRecord.TYPE_SCROLL, LvEventCode.SCROLL, n.id(), scrollX, scrollY));
            return this;
        }

        /** Simulate a SIZE_CHANGED event on this node and advance one frame. */
        public NodeHandle performResize(int width, int height) {
            Node n = requireNode();
            host.frame(wireEvent(EventRecord.TYPE_SIZE, LvEventCode.SIZE_CHANGED, n.id(), width, height));
            return this;
        }

        /** Simulate a KEY event ({@link KeyCode}) on this node and advance one frame. */
        public NodeHandle performKey(int keyCode) {
            Node n = requireNode();
            host.frame(wireEvent(EventRecord.TYPE_INPUT, LvEventCode.KEY, n.id(), keyCode, 0));
            return this;
        }

        /** Complete an in-flight exit animation on {@code nodeId} (sends ANIM_READY). */
        public LvjbTestHost finishExitAnimation(int exitingNodeId) {
            host.frame(wireEvent(EventRecord.TYPE_ANIM, EventRecord.ANIM_READY, exitingNodeId, 0, 0));
            return LvjbTestHost.this;
        }
    }
}
