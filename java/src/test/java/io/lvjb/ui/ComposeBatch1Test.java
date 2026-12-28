package io.lvjb.ui;

import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.StyleDescriptor;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies P0 Batch 1 Jetpack Compose parity additions:
 * - El sizing & directional padding sugar (STYLE_EXT merge)
 * - Immutable composable Modifier
 * - ReadState.select(...) O(1) MVI slice recomposition
 * - HostPump.post(...) and HostPump.postDelayed(...) thread-safe dispatch
 */
class ComposeBatch1Test {

    private static Map<Integer, Integer> decodeMainStyleExt(byte[] blob) {
        assertNotNull(blob, "STYLE_EXT blob");
        assertTrue(blob.length >= 3);
        assertEquals(1, blob[0]);
        ByteBuffer buf = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        int count = buf.getShort(1) & 0xFFFF;
        assertEquals(3 + count * 10, blob.length);
        Map<Integer, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            int off = 3 + i * 10;
            int sel = buf.getInt(off);
            int prop = blob[off + 4] & 0xFF;
            int val = buf.getInt(off + 6);
            if (sel == 0) out.put(prop, val);
        }
        return out;
    }

    @Test
    void elSizingAndDirectionalPaddingMergeCleanly() {
        Host host = new Host(new StateStore(), new EventDispatcher(), () ->
                El.box().key("root").fillMaxSize().children(
                        El.box().key("card")
                                .size(320, 180)
                                .pad(10, 20)
                                .padTop(14), // overrides top in-place without duplicating
                        El.box().key("wrap")
                                .wrapContentSize()
                                .pad(1, 2, 3, 4),
                        El.box().key("pct")
                                .widthPct(60)
                                .heightPct(40)
                ));
        host.frame();

        Node root = host.node("root");
        assertEquals(Layout.pct(100), root.getInt(PropId.WIDTH, -1));
        assertEquals(Layout.pct(100), root.getInt(PropId.HEIGHT, -1));

        Node card = host.node("card");
        assertEquals(320, card.getInt(PropId.WIDTH, -1));
        assertEquals(180, card.getInt(PropId.HEIGHT, -1));
        byte[] cardExt = card.getBytes(PropId.STYLE_EXT);
        Map<Integer, Integer> cardPads = decodeMainStyleExt(cardExt);
        assertEquals(4, cardPads.size(), "in-place override must not duplicate entries");
        assertEquals(14, cardPads.get(StyleDescriptor.STYLE_PAD_TOP));
        assertEquals(10, cardPads.get(StyleDescriptor.STYLE_PAD_BOTTOM));
        assertEquals(20, cardPads.get(StyleDescriptor.STYLE_PAD_LEFT));
        assertEquals(20, cardPads.get(StyleDescriptor.STYLE_PAD_RIGHT));

        Node wrap = host.node("wrap");
        assertEquals(Layout.contentSize(), wrap.getInt(PropId.WIDTH, -1));
        assertEquals(Layout.contentSize(), wrap.getInt(PropId.HEIGHT, -1));
        Map<Integer, Integer> wrapPads = decodeMainStyleExt(wrap.getBytes(PropId.STYLE_EXT));
        assertEquals(1, wrapPads.get(StyleDescriptor.STYLE_PAD_TOP));
        assertEquals(2, wrapPads.get(StyleDescriptor.STYLE_PAD_RIGHT));
        assertEquals(3, wrapPads.get(StyleDescriptor.STYLE_PAD_BOTTOM));
        assertEquals(4, wrapPads.get(StyleDescriptor.STYLE_PAD_LEFT));

        Node pct = host.node("pct");
        assertEquals(Layout.pct(60), pct.getInt(PropId.WIDTH, -1));
        assertEquals(Layout.pct(40), pct.getInt(PropId.HEIGHT, -1));
    }

    @Test
    void modifierIsImmutableComposableAndReusable() {
        AtomicInteger clicks = new AtomicInteger();
        Modifier base = Modifier.of()
                .fillMaxWidth()
                .padding(8, 16)
                .radius(6);
        Modifier accent = Modifier.of()
                .background(0xFF0078D4)
                .border(2, 0xFF005A9E)
                .clickable(clicks::incrementAndGet);
        Modifier combined = base.then(accent).when(true, m -> m.height(48));

        EventDispatcher disp = new EventDispatcher();
        Host host = new Host(new StateStore(), disp, () ->
                El.column().children(
                        El.box().key("a").modifier(base),
                        El.box().key("b").modifier(combined)
                ));
        host.frame();

        Node a = host.node("a");
        Node b = host.node("b");
        assertEquals(Layout.pct(100), a.getInt(PropId.WIDTH, -1));
        assertEquals(6, a.getInt(PropId.RADIUS, -1));
        assertNull(a.getObject(PropId.BG_COLOR), "base modifier must not be mutated by then()");

        assertEquals(48, b.getInt(PropId.HEIGHT, -1));
        assertEquals(Color.of(0xFF0078D4), b.get(PropId.BG_COLOR, Color.class));
        assertEquals(2, b.getInt(PropId.BORDER_WIDTH, -1));
        assertEquals(1, b.getInt(PropId.CLICKABLE, -1));

        // Simulate click on b via wire EventRecord
        ByteBuffer evBuf = ByteBuffer.allocate(EventRecord.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        evBuf.putShort(0, (short) EventRecord.TYPE_INPUT);
        evBuf.putShort(2, (short) io.lvjb.generated.LvEventCode.CLICKED);
        evBuf.putInt(4, b.id());
        disp.dispatch(EventRecord.decode(evBuf, 1));
        assertEquals(1, clicks.get());
    }

    static final class AppSnapshot {
        final String title;
        final int counter;

        AppSnapshot(String title, int counter) {
            this.title = title;
            this.counter = counter;
        }
    }

    @Test
    void readStateSelectIsolatesSliceRecomposition() {
        State<AppSnapshot> rootState = State.of(new AppSnapshot("Home", 0));
        ReadState<AppSnapshot> readOnly = rootState;
        ReadState<String> titleSlice = readOnly.select(s -> s.title);
        ReadState<Integer> countSlice = readOnly.select(s -> s.counter);

        int[] rootRenders = {0};
        int[] titleRenders = {0};
        int[] countRenders = {0};

        Host host = new Host(new StateStore(), new EventDispatcher(), () -> {
            rootRenders[0]++;
            return El.column().children(
                    El.scope("title-scope", () -> {
                        titleRenders[0]++;
                        return El.label().key("title").text(titleSlice.get());
                    }),
                    El.scope("count-scope", () -> {
                        countRenders[0]++;
                        return El.label().key("count").text("n=" + countSlice.get());
                    })
            );
        });

        host.frame();
        assertEquals(1, rootRenders[0]);
        assertEquals(1, titleRenders[0]);
        assertEquals(1, countRenders[0]);

        // Mutate only counter -> only count-scope recomposes
        rootState.set(new AppSnapshot("Home", 1));
        host.frame();
        assertEquals(1, rootRenders[0], "root must not recompose");
        assertEquals(1, titleRenders[0], "unrelated title slice must not recompose");
        assertEquals(2, countRenders[0], "changed count slice must recompose");
        assertEquals("n=1", host.node("count").getString(PropId.TEXT, ""));

        // Mutate only title -> only title-scope recomposes
        rootState.set(new AppSnapshot("Settings", 1));
        host.frame();
        assertEquals(1, rootRenders[0]);
        assertEquals(2, titleRenders[0]);
        assertEquals(2, countRenders[0]);
        assertEquals("Settings", host.node("title").getString(PropId.TEXT, ""));
    }

    @Test
    void hostPumpPostAndPostDelayedAreThreadSafeAndBounded() throws Exception {
        State<Integer> value = State.of(0);
        HostPump pump = new HostPump(() -> El.label().key("v").text("v=" + value.get()));

        // Multi-threaded post
        int threads = 4;
        int perThread = 25;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        pump.post(() -> value.set(value.peek() + 1));
                    }
                } catch (InterruptedException ignored) {
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));

        int ran = pump.drainPosted();
        assertEquals(threads * perThread, ran);
        assertEquals(threads * perThread, value.peek());

        // Self-reposting task must not infinite-loop within a single drainPosted()
        AtomicInteger ticks = new AtomicInteger();
        Runnable[] self = new Runnable[1];
        self[0] = () -> {
            if (ticks.incrementAndGet() < 3) {
                pump.post(self[0]);
            }
        };
        pump.post(self[0]);
        assertEquals(1, pump.drainPosted());
        assertEquals(1, ticks.get());
        assertEquals(1, pump.drainPosted());
        assertEquals(2, ticks.get());
        assertEquals(1, pump.drainPosted());
        assertEquals(3, ticks.get());
        assertEquals(0, pump.drainPosted());

        // Delayed ordering
        List<String> order = new ArrayList<>();
        long base = System.nanoTime();
        pump.postDelayed(50, () -> order.add("late"));
        pump.postDelayed(10, () -> order.add("early"));
        assertEquals(0, pump.drainPostedAt(base + 5_000_000L));
        assertTrue(order.isEmpty());
        assertEquals(1, pump.drainPostedAt(base + 20_000_000L));
        assertEquals(List.of("early"), order);
        assertEquals(1, pump.drainPostedAt(base + 100_000_000L));
        assertEquals(List.of("early", "late"), order);
    }
}
