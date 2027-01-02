package io.lvjb.ui;

import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;

/**
 * Declarative state-thread frame pump (P2.3): ties {@link Host},
 * {@link StateStore}, {@link EventDispatcher}, and {@link NativeBridge}
 * into a single minimal loop driver so apps don't hand-roll the direct
 * event buffer, {@code EventRecord.decode}, and {@code RuntimePump.submit}
 * boilerplate.
 *
 * <p>Also provides thread-safe {@link #post(Runnable)} and
 * {@link #postDelayed(long, Runnable)} dispatchers so background I/O or
 * worker threads can marshal state updates safely onto the UI/state thread.
 *
 * <pre>{@code
 * NativeBridge.loadLibrary();
 * NativeBridge.start(800, 480, "My App");
 * try (HostPump pump = new HostPump(() -> myApp())) {
 *     while (running) {
 *         pump.tick();
 *     }
 * } finally {
 *     NativeBridge.stop();
 * }
 * }</pre>
 */
public final class HostPump implements AutoCloseable {
    public static final int DEFAULT_EVENT_BUF_RECORDS = 64;

    private static final Runnable FENCE = () -> {};

    private static final class DelayedTask implements Comparable<DelayedTask> {
        final long dueNanos;
        final long seq;
        final Runnable task;

        DelayedTask(long dueNanos, long seq, Runnable task) {
            this.dueNanos = dueNanos;
            this.seq = seq;
            this.task = task;
        }

        @Override
        public int compareTo(DelayedTask o) {
            int cmp = Long.compare(this.dueNanos, o.dueNanos);
            return cmp != 0 ? cmp : Long.compare(this.seq, o.seq);
        }
    }

    private final Host host;
    private final StateStore store;
    private final EventDispatcher dispatcher;
    private final ByteBuffer eventBuf;
    private final ConcurrentLinkedQueue<Runnable> posted = new ConcurrentLinkedQueue<>();
    private final Object delayedLock = new Object();
    private final PriorityQueue<DelayedTask> delayed = new PriorityQueue<>();
    private final AtomicLong delayedSeq = new AtomicLong();
    private boolean closed;

    public HostPump(Supplier<El> rootFn) {
        this(rootFn, DEFAULT_EVENT_BUF_RECORDS);
    }

    public HostPump(Supplier<El> rootFn, int eventBufRecords) {
        this(new StateStore(), new EventDispatcher(), rootFn, eventBufRecords);
    }

    public HostPump(StateStore store, EventDispatcher dispatcher,
                    Supplier<El> rootFn, int eventBufRecords) {
        this.store = Objects.requireNonNull(store, "store");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.store.setDispatcher(this.dispatcher);
        this.host = new Host(this.store, this.dispatcher, Objects.requireNonNull(rootFn, "rootFn"));
        this.eventBuf = ByteBuffer.allocateDirect(eventBufRecords * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);
    }

    public Host host() { return host; }
    public StateStore store() { return store; }
    public EventDispatcher dispatcher() { return dispatcher; }

    /**
     * Thread-safe dispatch from any background thread onto the UI/state thread.
     * The task runs on the next {@link #tick()} before {@link Host#frame}.
     */
    public void post(Runnable task) {
        Objects.requireNonNull(task, "task");
        posted.add(task);
    }

    /**
     * Thread-safe delayed dispatch onto the UI/state thread. Tasks with
     * {@code delayMs <= 0} are queued immediately via {@link #post(Runnable)}.
     */
    public void postDelayed(long delayMs, Runnable task) {
        Objects.requireNonNull(task, "task");
        if (delayMs <= 0L) {
            post(task);
            return;
        }
        long due = System.nanoTime() + delayMs * 1_000_000L;
        synchronized (delayedLock) {
            delayed.add(new DelayedTask(due, delayedSeq.getAndIncrement(), task));
        }
    }

    /**
     * Drain all currently queued {@link #post} tasks and due
     * {@link #postDelayed} tasks on the calling (UI/state) thread.
     * Tasks re-posted during draining are deferred to the next tick.
     *
     * @return number of tasks executed
     */
    public int drainPosted() {
        return drainPostedAt(System.nanoTime());
    }

    int drainPostedAt(long nowNanos) {
        int count = 0;
        List<Runnable> dueDelayed = null;
        synchronized (delayedLock) {
            while (!delayed.isEmpty() && (delayed.peek().dueNanos - nowNanos) <= 0L) {
                if (dueDelayed == null) dueDelayed = new ArrayList<>();
                dueDelayed.add(delayed.poll().task);
            }
        }
        if (dueDelayed != null) {
            for (Runnable r : dueDelayed) {
                r.run();
                count++;
            }
        }
        if (!posted.isEmpty()) {
            posted.add(FENCE);
            while (true) {
                Runnable r = posted.poll();
                if (r == null || r == FENCE) break;
                r.run();
                count++;
            }
        }
        return count;
    }

    /**
     * One declarative frame: poll native events (blocking up to 16ms when
     * idle via JNI), drain any background-posted UI tasks, reconcile the
     * {@link Host}, and submit the diff batch if anything changed.
     * Returns true when a batch was submitted.
     */
    public boolean tick() {
        int n = NativeBridge.pollEvents(eventBuf);
        EventRecord[] records = n > 0 ? EventRecord.decode(eventBuf, n) : null;
        drainPosted();
        ByteBuffer batch = host.frame(records);
        if (batch == null) return false;
        RuntimePump.submit(batch);
        return true;
    }

    /**
     * Run a steady frame-paced UI loop while {@code running.getAsBoolean()} is true.
     *
     * <ul>
     *   <li>{@code targetFps > 0}: monotonic deadline pacing ({@code 1e9 / targetFps} ns)
     *       via {@link LockSupport#parkNanos} for stable 30/60/120 FPS with low CPU.</li>
     *   <li>{@code targetFps <= 0}: VSync / event-driven pacing (no extra Java sleep;
     *       pair with {@code LVJB_VSYNC=1} to lock directly to display VSync).</li>
     * </ul>
     *
     * @param targetFps target frames per second, or {@code <= 0} for VSync/unpaced
     * @param running   loop continuation predicate
     * @param onFrameMs optional callback receiving the measured frame period in ms
     */
    public void runLoop(int targetFps, BooleanSupplier running, DoubleConsumer onFrameMs) {
        Objects.requireNonNull(running, "running");
        final long periodNs = targetFps > 0 ? (1_000_000_000L / targetFps) : 0L;
        long nextDeadline = System.nanoTime();
        long prevEnd = nextDeadline;
        while (running.getAsBoolean()) {
            tick();
            long now = System.nanoTime();
            if (periodNs > 0L) {
                nextDeadline += periodNs;
                long rem = nextDeadline - now;
                if (rem > 0L) {
                    LockSupport.parkNanos(rem);
                    now = System.nanoTime();
                } else if (rem < -2L * periodNs) {
                    // Resync after a stall so we never burst-catch-up
                    nextDeadline = now;
                }
            }
            if (onFrameMs != null) {
                onFrameMs.accept((now - prevEnd) / 1e6);
            }
            prevEnd = now;
        }
    }

    /** Clean teardown: disposes the {@link Host} (running all
     *  {@link Effects#disposableEffect} cleanups in LIFO order) and flushes
     *  the final DELETE batch if the native bridge is still running. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        posted.clear();
        synchronized (delayedLock) {
            delayed.clear();
        }
        host.dispose();
        ByteBuffer teardown = store.collectDiff();
        if (teardown != null) {
            try {
                RuntimePump.submit(teardown);
            } catch (IllegalStateException ignored) {
                // bridge may already be stopped
            }
        }
    }
}
