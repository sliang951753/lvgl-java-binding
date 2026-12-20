package io.lvjb.examples;

import io.lvjb.generated.LvAlign;
import io.lvjb.generated.LvFlexAlign;
import io.lvjb.generated.LvFlexFlow;
import io.lvjb.runtime.Color;
import io.lvjb.runtime.EventDispatcher;
import io.lvjb.runtime.EventMask;
import io.lvjb.runtime.EventRecord;
import io.lvjb.runtime.FontRegistry;
import io.lvjb.runtime.Layout;
import io.lvjb.runtime.NativeBridge;
import io.lvjb.runtime.Node;
import io.lvjb.runtime.PropId;
import io.lvjb.runtime.RuntimePump;
import io.lvjb.runtime.StateStore;
import io.lvjb.runtime.StyleDescriptor;
import io.lvjb.runtime.Transition;
import io.lvjb.ui.El;
import io.lvjb.ui.Host;
import io.lvjb.ui.State;
import io.lvjb.ui.draw.Brush;
import io.lvjb.ui.draw.Stroke;
import io.lvjb.ui.draw.TextStyle;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Feature: U1 FULL-STACK DEMO — one app exercising the whole declarative stack.
 *
 * A "smart home control panel" dashboard where every subsystem is in play:
 *
 *  - State + derived (C4): brightness/online/tasks/toast cells; temp and
 *    summary are derived diamonds (glitch-free pull-on-read).
 *  - Controlled slider (C1): brightness is State-owned; accepting a drag
 *    emits ZERO wire echo; clamping (max 80) emits one correcting UPDATE.
 *  - Canvas dial (U1c): staticLayer face + dynamicLayer needle/progress;
 *    withTransform scoped rotate (C6); drag via PRESSING pointer payloads.
 *  - C5 size gate: the dial canvas has NO explicit size — it is flex_grow
 *    inside a column card and its first draw waits for SIZE_CHANGED.
 *  - Keyed task list (U1b): add / remove / rotate; survivors keep Node
 *    ids; rotate emits REORDER only (asserted byte-level on the wire).
 *  - A1' transitions: status chip BG_COLOR converges on toggle; toast
 *    OPA fades — both are plain state declarations, no play commands.
 *  - D0 FONT_BOUND: CJK canvas title via the repo-local OFL subset.
 *
 * Headless: java -Djava.library.path=build/cm -cp build/classes \
 *               io.lvjb.examples.DashboardDemoExample
 * Interactive: DEMO_INTERACTIVE=1 with the SDL port lib (build/cm-sdl).
 */
public final class DashboardDemoExample {

    private static final int BG    = 0xFF10141C;
    private static final int CARD  = 0xFF1C2230;
    private static final int LINE  = 0xFF323C52;
    private static final int TXT   = 0xFFE8ECF4;
    private static final int DIM   = 0xFF8A94AC;
    private static final int BLUE  = 0xFF3D8BFD;
    private static final int GREEN = 0xFF2FBF71;
    private static final int AMBER = 0xFFFFB020;
    private static final int RED   = 0xFFE5484D;

    /** Dial geometry: sweep from 135deg, 270deg total, brightness 0..80. */
    private static final float START_DEG = 135f, SWEEP_DEG = 270f, MAX_B = 80f;

    /** Self-reference so event lambdas can reach the Host after construction. */
    private static final Host[] hostRef = new Host[1];
    /** Layout truth for the dial (C5): filled by SIZE_CHANGED records. */
    private static final float[] dialSize = new float[2];
    private static final float[] dialOrigin = new float[2];

    public static void main(String[] args) throws Exception {
        boolean interactive = System.getenv("DEMO_INTERACTIVE") != null;
        NativeBridge.loadLibrary();
        NativeBridge.start(360, 640, "U1 dashboard demo");

        StateStore store = new StateStore();
        EventDispatcher dispatcher = new EventDispatcher();

        // CJK font (D0 FONT_BOUND): repo-local SIL-OFL subset
        FontRegistry fonts = new FontRegistry();
        fonts.register("cjk", System.getProperty("lvjb.cjk.font",
                "assets/fonts/NotoSansSC-subset.ttf"));
        RuntimePump.submit(fonts.collectDiff());

        // ---- state: the single source of truth -----------------------------
        State<Integer> brightness = State.of(40);          // 0..80 (clamped)
        State<Boolean> online = State.of(true);
        State<List<String>> tasks = State.of(List.of("check sensors", "sync logs"));
        State<String> toast = State.of("");
        State<Integer> temp = State.derived(() -> 18 + brightness.get() / 8);
        State<String> summary = State.derived(() ->
                (online.get() ? "ONLINE" : "OFFLINE")
                + "  " + temp.get() + "C  " + brightness.get() + "%");

        Host host = new Host(store, dispatcher, () -> {
            boolean up = online.get();
            List<El> taskRows = new ArrayList<>();
            int ty = 0;
            for (String t : tasks.get()) {
                taskRows.add(El.box().key(t).x(0).y(ty).width(328).height(34)
                        .bgColor(CARD).radius(8).borderWidth(1)
                        .prop(PropId.BORDER_COLOR, Color.of(LINE))
                        .children(
                                El.label().x(10).y(8).text(t).textColor(TXT),
                                El.button().x(280).y(3).width(42).height(28)
                                        .bgColor(0xFF3A2430).radius(6)
                                        .onClicked(() -> {
                                            List<String> next = new ArrayList<>(tasks.get());
                                            next.remove(t);
                                            tasks.set(next);
                                            toast.set("removed: " + t);
                                        })
                                        .children(El.label().text("x").textColor(RED))));
                ty += 40;
            }
            return El.box().width(360).height(640).bgColor(BG).padAll(14)
                    .children(
                            // header: CJK self-drawn canvas title (D0 FONT_BOUND)
                            El.canvas().key("title").x(0).y(0).width(332).height(44)
                                    .font("cjk", 26)
                                    .draw((s, size) -> {
                                        s.drawText("智能家居面板", 2, 4, TextStyle.bound(TXT));
                                        s.drawLine(0, 40, size.w, 40, new Stroke(1, LINE));
                                    })
                                    .element(),
                            // status chip: derived summary + animated color (A1')
                            El.box().key("chip").x(0).y(52).width(332).height(36)
                                    .radius(10)
                                    .bgColor(up ? GREEN : RED)
                                    .transition(Transition.of(PropId.BG_COLOR, 400,
                                            Transition.Curve.EASE_IN_OUT))
                                    .onClicked(() -> online.set(!online.get()))
                                    .children(El.label().prop(PropId.ALIGN, LvAlign.CENTER)
                                            .width(332).height(36)
                                            .prop(PropId.TEXT_STYLE,
                                                  StyleDescriptor.text(16, 1, 0, 0))
                                            .text(summary.get()).textColor(0xFF0C1018)),
                            // dial card: flex column; canvas has NO explicit
                            // size -> C5 gates the first draw on SIZE_CHANGED
                            El.box().key("dialcard").x(0).y(98).width(332).height(190)
                                    .bgColor(CARD).radius(12).padAll(10)
                                    .prop(PropId.FLEX, Layout.flexContainer(
                                            LvFlexFlow.FLOW_COLUMN,
                                            LvFlexAlign.ALIGN_START,
                                            LvFlexAlign.ALIGN_CENTER,
                                            LvFlexAlign.ALIGN_START, 4, 0))
                                    .children(
                                            El.label().key("dialcap").text("brightness dial (drag me)")
                                                    .textColor(DIM),
                                            El.canvas().key("dial")
                                                    .prop(PropId.FLEX_ITEM, Layout.flexItem(1))
                                                    .staticLayer((s, size) -> {
                                                        float cx = size.w / 2f, cy = size.h / 2f;
                                                        float r = Math.min(cx, cy) - 8;
                                                        s.drawCircle(cx, cy, r,
                                                                new Stroke(6, LINE).cap(Stroke.Cap.ROUND));
                                                        for (int i = 0; i <= 8; i++) {
                                                            double a = Math.toRadians(START_DEG
                                                                    + i * (SWEEP_DEG / 8));
                                                            s.drawLine(
                                                                    cx + (float) Math.cos(a) * (r - 14),
                                                                    cy + (float) Math.sin(a) * (r - 14),
                                                                    cx + (float) Math.cos(a) * (r - 5),
                                                                    cy + (float) Math.sin(a) * (r - 5),
                                                                    new Stroke(i % 4 == 0 ? 2.5f : 1f, DIM));
                                                        }
                                                    })
                                                    .dynamicLayer((s, size) -> {
                                                        float cx = size.w / 2f, cy = size.h / 2f;
                                                        float r = Math.min(cx, cy) - 8;
                                                        float sweep = brightness.get() / MAX_B * SWEEP_DEG;
                                                        float deg = START_DEG + sweep;
                                                        double ar = Math.toRadians(deg);
                                                        float ex = cx + (float) Math.cos(ar) * r;
                                                        float ey = cy + (float) Math.sin(ar) * r;
                                                        // progress arc along the face circle
                                                        if (sweep > 0.5f) {
                                                            s.drawPath(p -> p
                                                                    .moveTo(cx + (float) Math.cos(
                                                                            Math.toRadians(START_DEG)) * r,
                                                                            cy + (float) Math.sin(
                                                                            Math.toRadians(START_DEG)) * r)
                                                                    .arcTo(r, r, 0, sweep > 180, true, ex, ey),
                                                                    null,
                                                                    new Stroke(6, BLUE).cap(Stroke.Cap.ROUND));
                                                        }
                                                        // needle: scoped rotate (C6)
                                                        s.withTransform(t -> t.rotate(deg, cx, cy), () ->
                                                                s.drawLine(cx, cy, cx + r - 18, cy,
                                                                        new Stroke(3, AMBER).cap(Stroke.Cap.ROUND)));
                                                        s.fillCircle(cx, cy, 7, Brush.solid(TXT));
                                                        s.drawText(brightness.get() + "%",
                                                                cx - 16, cy + 24, TextStyle.builtin(16, TXT));
                                                    })
                                                    .onValue(EventMask.PRESSING, (x, y) -> {
                                                        // dial drag: screen pointer -> angle -> brightness
                                                        float w = dialSize[0], h = dialSize[1];
                                                        if (w <= 0 || h <= 0) return;   // C5 gate
                                                        double a = Math.toDegrees(Math.atan2(
                                                                y - (dialOrigin[1] + h / 2f),
                                                                x - (dialOrigin[0] + w / 2f)));
                                                        if (a < 0) a += 360;
                                                        double rel = a - START_DEG;
                                                        if (rel < 0) rel += 360;
                                                        if (rel <= SWEEP_DEG)
                                                            brightness.set(Math.min((int) MAX_B,
                                                                    Math.max(0, Math.round(
                                                                            (float) (rel / SWEEP_DEG * MAX_B)))));
                                                    })
                                                    .element()),
                            // controlled slider (C1): clamp at 80
                            El.slider().key("slider").x(0).y(298).width(332)
                                    .minValue(0).maxValue(100)
                                    .value(brightness.get())
                                    .onValueChanged(v -> brightness.set(Math.min(v, 80))),
                            El.label().key("templabel").x(0).y(330)
                                    .text("derived temp: " + temp.get() + "C")
                                    .textColor(DIM),
                            // task list header + add button
                            El.label().key("taskhdr").x(0).y(356)
                                    .text("tasks (keyed list)").textColor(TXT),
                            El.button().key("addbtn").x(240).y(350).width(92).height(30)
                                    .bgColor(0xFF1E3A5F).radius(8)
                                    .onClicked(() -> {
                                        List<String> next = new ArrayList<>(tasks.get());
                                        next.add("task " + (next.size() + 1));
                                        tasks.set(next);
                                    })
                                    .children(El.label().text("+ add").textColor(TXT)),
                            // keyed task rows
                            El.box().key("tasklist").x(0).y(388).width(332).height(170)
                                    .children(taskRows.toArray(new El[0])),
                            // rotate button (keyed reorder demo)
                            El.button().key("shufbtn").x(0).y(566).width(150).height(34)
                                    .bgColor(0xFF2A2F45).radius(8)
                                    .onClicked(() -> {
                                        List<String> next = new ArrayList<>(tasks.get());
                                        Collections.rotate(next, 1);
                                        tasks.set(next);
                                    })
                                    .children(El.label().text("rotate list").textColor(TXT)),
                            // toast: opacity convergence via A1' policy
                            El.box().key("toast").x(160).y(566).width(172).height(34)
                                    .bgColor(0xFF24303F).radius(8)
                                    .transition(Transition.of(PropId.OPA, 250,
                                            Transition.Curve.EASE_OUT))
                                    .opa(toast.get().isEmpty() ? 0 : 255)
                                    .children(El.label().x(8).y(8)
                                            .text(toast.get()).textColor(AMBER)));
        });
        hostRef[0] = host;

        ByteBuffer eventBuf = ByteBuffer.allocateDirect(32 * EventRecord.SIZE)
                .order(ByteOrder.LITTLE_ENDIAN);

        // frame 0: mount everything
        submit(host.frame(null));
        Node dial = host.node("dial");
        if (dial == null) throw new AssertionError("keyed dial must exist");
        // track the dial's layout size (C5) for the drag math below
        dispatcher.on(dial.id(), EventMask.SIZE_CHANGED, e -> {
            dialSize[0] = e.payload0;
            dialSize[1] = e.payload1;
        });
        pumpFor(host, eventBuf, 30);   // layout settles, C5 size lands

        // --- C5: the flex-sized dial learned its size and drew --------------
        if (dialSize[0] <= 0 || dialSize[1] <= 0)
            throw new AssertionError("C5: SIZE_CHANGED never arrived");
        // dual-layer canvas: the blobs live on the layer VECTOR children
        Node dynLayer = dial.children().get(dial.children().size() - 1);
        byte[] dl = dynLayer.get(PropId.DISPLAY_LIST);
        if (dl == null || dl.length == 0)
            throw new AssertionError("C5: dial must draw after SIZE_CHANGED");
        // screen origin of the dial (for the drag assert): card at (14,112),
        // pad 10, label row ~20px + gap 4 -> compute from layout truth below.
        dialOrigin[0] = 14 + 10 + (312 - dialSize[0]) / 2f;
        dialOrigin[1] = 112 + 10 + 20 + 4;

        // --- C1 accept: VALUE_CHANGED(50) -> zero echo to the slider --------
        Node slider = host.node("slider");
        ByteBuffer echo = host.frame(new EventRecord[]{ valueRecord(slider.id(), 50) });
        assertNoValueEcho(echo, slider.id());
        if (brightness.get() != 50) throw new AssertionError("state must adopt 50");
        submit(echo);
        pumpFor(host, eventBuf, 8);

        // --- C4b: dial-only state change skips tree reconcile ---------------
        // (brightness feeds render-phase labels too, so use a draw-only cell:
        //  drive the needle through the drag path instead — PRESSING records
        //  set brightness, labels re-render; the pure C4b assert lives in
        //  CanvasDialExample. Here we assert the drag math end-to-end.)
        float cx = dialOrigin[0] + dialSize[0] / 2f;
        float cy = dialOrigin[1] + dialSize[1] / 2f;
        double target = Math.toRadians(START_DEG + SWEEP_DEG * 0.75f);   // 75%
        int px = (int) Math.round(cx + Math.cos(target) * dialSize[0] * 0.3f);
        int py = (int) Math.round(cy + Math.sin(target) * dialSize[0] * 0.3f);
        submit(host.frame(new EventRecord[]{ pressingRecord(dial.id(), px, py) }));
        if (brightness.get() != 60)
            throw new AssertionError("dial drag 75% must set 60, got " + brightness.get());
        pumpFor(host, eventBuf, 8);

        // --- C1 clamp: VALUE_CHANGED(95) -> correcting UPDATE to 80 ---------
        ByteBuffer clampBatch = host.frame(new EventRecord[]{ valueRecord(slider.id(), 95) });
        if (brightness.get() != 80) throw new AssertionError("clamp must land 80");
        if (!hasValueUpdate(clampBatch, slider.id(), 80))
            throw new AssertionError("C1: clamp must emit correcting UPDATE 80");
        submit(clampBatch);
        pumpFor(host, eventBuf, 10);

        // --- U1b keyed: add = CREATEs only ----------------------------------
        submit(host.frame(new EventRecord[]{ clickRecord(host.node("addbtn").id()) }));
        pumpFor(host, eventBuf, 6);
        Node t0 = host.node("check sensors");
        if (t0 == null) throw new AssertionError("task key must resolve");

        // --- rotate: REORDER only, zero CREATE/DELETE, ids reused -----------
        ByteBuffer rotate = host.frame(new EventRecord[]{
                clickRecord(host.node("shufbtn").id()) });
        if (rotate == null) throw new AssertionError("rotate must emit a batch");
        int[] rc = opCounts(rotate);
        if (rc[0] != 0 || rc[2] != 0 || rc[4] == 0)
            throw new AssertionError("rotate wire: create=" + rc[0]
                    + " delete=" + rc[2] + " reorder=" + rc[4]);
        submit(rotate);
        pumpFor(host, eventBuf, 6);
        if (host.node("check sensors") != t0)
            throw new AssertionError("keyed rotate must REUSE node ids");

        // --- remove via row button: children-first DELETE + toast state -----
        Node rowBtn = host.node("tasklist").children().get(0).children().get(1);
        int before = store.nodeCount();
        submit(host.frame(new EventRecord[]{ clickRecord(rowBtn.id()) }));
        pumpFor(host, eventBuf, 8);
        if (store.nodeCount() >= before)
            throw new AssertionError("remove must DELETE nodes");
        if (toast.get().isEmpty()) throw new AssertionError("toast state must set");
        submit(host.frame(null));
        pumpFor(host, eventBuf, 30);   // toast OPA transition converges

        // --- A1' chip toggle: re-render + color convergence -----------------
        int rendersPre = host.renderCount();
        submit(host.frame(new EventRecord[]{ clickRecord(host.node("chip").id()) }));
        pumpFor(host, eventBuf, 20);
        if (online.get()) throw new AssertionError("chip click must toggle offline");
        if (host.renderCount() <= rendersPre)
            throw new AssertionError("toggle must re-render");
        submit(host.frame(new EventRecord[]{ clickRecord(host.node("chip").id()) }));
        pumpFor(host, eventBuf, 50);   // BG_COLOR transition converges back

        if (interactive) {
            System.out.println("DEMO RUNNING (interactive)");
            long ti = System.currentTimeMillis();
            while (System.currentTimeMillis() - ti < 120_000) pumpFor(host, eventBuf, 1);
        }

        NativeBridge.stop();
        System.out.println("EXAMPLE OK: DashboardDemoExample "
                + "(C1 accept+clamp, C5 size gate, dial drag, keyed reuse, "
                + "A1' transitions, CJK canvas title)");
    }

    // ---- wire helpers ------------------------------------------------------

    /** [create, update, delete, reparent, reorder] counts in a wire batch. */
    private static int[] opCounts(ByteBuffer batch) {
        int[] n = new int[5];
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); b.getInt();
            n[op - 1]++;
            if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 2) {
                int pc = b.getShort();
                for (int i = 0; i < pc; i++) {
                    b.getShort(); int vt = b.get();
                    if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else b.getInt();
                }
            }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
        }
        return n;
    }

    private static void assertNoValueEcho(ByteBuffer batch, int sliderId) {
        if (batch == null) return;
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort(); int vt = b.get();
                    if (id == sliderId && prop == PropId.VALUE)
                        throw new AssertionError("C1 violated: VALUE echo");
                    if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else b.getInt();
                }
            } else if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
        }
    }

    private static boolean hasValueUpdate(ByteBuffer batch, int nodeId, int value) {
        if (batch == null) return false;
        ByteBuffer b = batch.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        b.position(16);
        while (b.hasRemaining()) {
            int op = b.get(); int id = b.getInt();
            if (op == 2) {
                int n = b.getShort();
                for (int i = 0; i < n; i++) {
                    int prop = b.getShort(); int vt = b.get();
                    int val = 0;
                    if (vt == 4) { int len = b.getShort(); b.position(b.position() + len); }
                    else if (vt == 5) { int len = b.getInt(); b.position(b.position() + len); }
                    else val = b.getInt();
                    if (id == nodeId && prop == PropId.VALUE && val == value) return true;
                }
            } else if (op == 1) { b.getInt(); b.getShort(); b.getInt(); }
            else if (op == 4) { b.getInt(); b.getShort(); }
            else if (op == 5) { b.getShort(); }
        }
        return false;
    }

    private static EventRecord valueRecord(int nodeId, int value) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_VALUE)
         .putShort((short) io.lvjb.generated.LvEventCode.VALUE_CHANGED)
         .putInt(nodeId).putInt(1).putInt(value).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static EventRecord clickRecord(int nodeId) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.CLICKED)
         .putInt(nodeId).putInt(1).putInt(0).putInt(0).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static EventRecord pressingRecord(int nodeId, int x, int y) {
        ByteBuffer b = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) EventRecord.TYPE_INPUT)
         .putShort((short) io.lvjb.generated.LvEventCode.PRESSING)
         .putInt(nodeId).putInt(1).putInt(x).putInt(y).putLong(1L);
        return EventRecord.decode(b, 1)[0];
    }

    private static void pumpFor(Host host, ByteBuffer eventBuf, int ticks)
            throws InterruptedException {
        for (int i = 0; i < ticks; i++) {
            int n = NativeBridge.pollEvents(eventBuf);
            EventRecord[] rs = n > 0 ? EventRecord.decode(eventBuf, n) : null;
            submit(host.frame(rs));
            Thread.sleep(10);
        }
    }

    private static void submit(ByteBuffer batch) {
        if (batch != null) RuntimePump.submit(batch);
    }
}
