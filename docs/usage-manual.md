# Usage manual — submit timing & the frame contract

Companion to `design.md` (lessons 62/69/71). This page is the **normative
rule set for application code**: when to call `submit()`, what may sit
between collecting a diff and submitting it, and what the buffer
ownership contract forbids. Everything here is enforced or exercised by
the gates (`W5ContractTest`, `DeclarativeCounterExample`, `WidgetsDemo`
selftest).

## 1. The one transaction rule

```java
submit(host.frame(records));   // ✅ always this shape
```

`host.frame(...)` internally calls `store.collectDiff()`, which **clears
the dirty marks** — the store now believes those ops shipped. Dropping
the returned batch loses the ops **forever**; no later frame re-emits
them.

```java
host.frame(records);           // ❌ BUG: ops silently vanish
ByteBuffer b = host.frame(records);
doSomethingElse();             // ❌ risky: see §2 before inserting anything
submit(b);
```

This was a real demo bug (lesson 69): five bare `frame()` calls made the
birthday TEXT write-back disappear while injected-record assertions
stayed green.

## 2. Buffer ownership: submit before the next collect

`StateStore` reuses **one grow-only writer buffer** (steady-state frames
are allocation- and copy-free). Consequences:

- A batch returned by `frame()` / `collectDiff()` is valid **only until
  the next `collectDiff()` call** — which also happens inside the next
  `frame()`. An unsubmitted diff is silently **overwritten**, not queued.
- Never hold two live batches. If you must inspect one while producing
  another, copy first (`RuntimePump.wireBytes(batch)` or
  `batch.duplicate()` + get into your own array — note `duplicate()`
  shares memory, it snapshots position/limit only).
- `submit()` reads from the buffer's **position**; don't rewind or flip
  a batch you intend to submit.

## 3. Ordering between batches: submission order is the contract

C applies batches in submission order. When two diffs have a dependency
(e.g. a widget's start pose must exist before its TRANSITION policy +
target arrive, lesson 71), the rule is:

```java
submit(host.frame(null));            // mount diff SHIPPED
node.set(PropId.TRANSITION, policy); // policy marks dirty
node.set(prop, target);
submit(host.store().collectDiff());  // policy diff shipped after
```

**No pump is required between them.** Settle time (C consuming the
batch, layout running, events coming back) is a *different* axis from
submission order. Insert `pumpFor`-style ticking only when you must
**observe** a C-side result, never to "make the ordering work".

## 4. Who owns cadence

The library ships **one tick** (`RuntimePump.tick()` / `host.frame()`);
the application owns the loop. The canonical app shape:

```java
submit(host.frame(null));        // declare: one frame mounts the UI
installPolicies();               // ordered follow-up diffs (§3)
while (running) {
    updateDataFromSensors();     // State.set(...) marks dirty
    pumpFor(host, buf, 10);      // poll events → frame → submit, ~100ms
}
```

- **Declaration phase: zero pumps.** Build the El tree, submit, install
  ordered policies, submit. Done.
- **Main loop: the only periodic pumper.** One pump iteration = poll
  native events → dispatch (callbacks mutate State) → collect diff →
  submit.
- **Assertions/tests: bounded pumps.** Advancing N ticks before checking
  a C-side outcome is the `advanceTime()` pattern; keep it in test-only
  code paths (e.g. `WidgetsDemo.runSelfTest`, opt-in via `DEMO_SELFTEST`).

## 5. Threading

All of `State.set`, `host.frame`, `collectDiff`, `submit` run on the
**single state thread**. There are no executors, no locks, and no
C→Java upcalls; native events reach Java only via `pollEvents` inside
your pump. Calling `submit` from another thread is unsupported.

## 6. Commands are triggers, not state

`Node.set(...)` declares persistent node state (re-sent on change, kept
in the node's prop snapshot). `Node.command(...)` fires a **one-shot
trigger** (CAL_PICK, SCROLL_TO, …): it marks only the dirty set, never
the persistent props — a snapshot/replay of the node will NOT re-fire
old commands. Both ship on the **next** `collectDiff()`; same
transaction rule: the diff that carries them must be submitted.

```java
cal.command(PropId.CAL_PICK, 1);
submit(host.store().collectDiff());   // ✅
```

Declarative equivalents (preferred inside an El tree):

```java
El.of(WidgetType.CALENDAR.wire).key("cal")
  .ref(calRef::set)                    // Consumer<Node>: Node on mount, null on unmount
  .command(PropId.CAL_PICK, day);      // fires after props, every render it appears
```

`El.ref` replaces the old `Host[] hostRef` escape-hatch pattern;
`El.command` queues triggers that Host applies after the node's props
in the same update.

## 6b. High-frequency values: put them behind El.scope

By default any State read in the root render lambda re-renders the
WHOLE tree when it changes. For a 10–20Hz gauge/counter that is wasted
work on small ARM boards. Wrap the hot subtree in a scope:

```java
El.box().children(
    staticHeader(),                                  // rebuilt only on root dirt
    El.scope("rpm", () ->                            // own tracking scope
        El.label().text(rpm.get() + " RPM")));
```

Rules:
- States read INSIDE the supplier dirty only that scope; the root
  render counter does not move. Delivery is at the frame boundary,
  same as everything else — one frame(), one batch.
- The supplier is a render function: no state mutation inside.
- A root re-render re-runs the scope too (the supplier lambda may
  capture new locals) — isolation is one-way, inner dirt stays inner.
  When both happen in one frame the scope still runs exactly ONCE.
- `El.scope` is a STATIC factory (`El.scope(fn)` / `El.scope(key, fn)`).
  The placeholder mounts no node and carries nothing but the key and the
  supplier — props attached to it would be ignored, so the API offers no
  way to set them. Nesting is allowed, including a scope directly
  returning another scope.
- The produced subtree roots directly under the same parent. Keyed
  shuffle, refs and canvas lookups all work through the boundary.
- El builders are copy-on-share: chaining is allocation-free until an
  El is handed to children()/applyIf; after that, builder calls copy.
  Do NOT reuse a named template directly among siblings —
  `children(base.text("A"), base.text("B"))` mutates the same owned base
  in place (args evaluate before children() freezes) and now THROWS.
  Use `base.copy()` per use for legitimate template reuse (lesson 102).

## 6c. Chart decorations: style the series, don't mirror geometry

The area gradient under a LINE/CURVE series is a **declarative prop**:

```java
El.of(WidgetType.CHART.wire)
  .prop(PropId.SERIES, seriesBlob)
  .prop(PropId.CHART_AREA_FILL, 0b11);   // bit i = fade-fill series i
```

C draws the fill in the chart's OWN draw pass from the live line points
(`DRAW_TASK_ADDED`, the official widgets-demo algorithm): same frame,
same coords, same scroll as the line — it cannot desync while scrolling
or animating. Palette switches cost nothing extra: the fill reads the
series color at draw time. `mask=0` removes the fill.

Do NOT rebuild the fill as a sibling canvas fed by mirrored events
(CHART_GET_POINTS + REC_SCROLL): the line moves every render frame while
the mirror updates a beat late and coalescible records drop frames —
that design desyncs by construction (design.md lesson 97). Sibling
overlays remain right for *selection* decorations (pressed ring, value
bubble) driven by CHART_PRESSED + ChartProxy, which tolerate a beat of
latency because they appear on discrete press events, not every frame.

## 6d. Component-local state: remember

A reusable component can own internal state without lifting it to the app
root — the Compose `remember` / SwiftUI `@State` analog (review r4). Call
`Remember.remember(init)` inside a render function (the Host root render
or an `El.scope` supplier); the value is created once, survives every
re-render of that boundary, and is discarded automatically when the
boundary unmounts:

```java
El counterChip(String name) {
    return El.scope(name, () -> {
        State<Integer> count = Remember.remember(() -> State.of(0));
        return El.box().children(
            El.label().text(name + "=" + count.get()),
            El.button().onClicked(() -> count.set(count.get() + 1))
                .children(El.label().text("+1")));
    });
}
```

Rules:
- Two instances of the same component keep INDEPENDENT state (each scope
  shell has its own slot table).
- A remembered `State` read in the boundary subscribes it through the
  normal tracking path, so a scope-local cell re-renders only that
  component — not the root.
- Unmounting the component (e.g. a conditional swaps it out) discards its
  slots; a remount starts fresh. This is automatic lifecycle, no cleanup
  code.
- Positional `remember(init)` keys by call order — keep calls in a STABLE
  order. For conditional state use the keyed form
  `Remember.remember("name", init)`.
- Calling `remember` outside a render function throws.

Source: `RememberExample` (independent components, survives re-render,
unmount resets). The slot table lives on `Composition` (Host root + each
scope Entry); see lesson 103.

## 6e. Implicit context: CompositionLocal / ThemeScope

Thread a value down the tree without prop-drilling — the Compose
`CompositionLocal` / SwiftUI `@Environment` analog (review r4). A provider
makes a value current for its subtree; any descendant reads it:

```java
CompositionLocal<Theme> LocalTheme = new CompositionLocal<>(() -> Theme.LIGHT);

El.box().children(
    LocalTheme.provide(Theme.DARK, () -> sidebar()),  // dark subtree
    mainContent());                                 // light (default)

// inside any component below a provider:
Theme t = LocalTheme.current();
```

`ThemeScope` is a ready-made `CompositionLocal<Theme>` with `LIGHT`/`DARK`
tokens (`ThemeScope.provide(theme, subtree)` / `ThemeScope.current()`),
expressing "dark sidebar, light main content" in one tree.

Rules:
- `provide` runs its subtree INLINE — State reads inside subscribe the
  enclosing render scope (a provider does NOT isolate, unlike `El.scope`).
- The active context is snapshotted onto the produced El and propagated
  to descendants, so `El.scope` boundaries (which run later, during
  reconcile) inherit the value in effect when they were built.
- Nested providers shadow outer ones for the same key; the outer value
  is restored on exit. Outside any provider, `current()` returns the
  default.
- Theme tokens are immutable VALUES, not side effects — no global theme
  setter called from the view layer. For LVGL shared-style re-skinning,
  combine with `StateStore.setStyle` / THEME_SET (§6).

Source: `ThemeScopeExample` (local dark sidebar + light main, scope
inheritance, dynamic re-theme). See lesson 104.

## 6f. First-class layout containers (DSL)

High-frequency containers and flex modifiers are first-class API (review
r4); `El.of` / `El.prop` are the escape hatch for anything without sugar.

```java
El.column(8).children(                 // vertical flex, 8px gap
    El.row(6)                          // horizontal flex, 6px gap
        .crossAlign(LvFlexAlign.ALIGN_CENTER)
        .children(
            El.label().text("Title"),
            El.spacer(),               // grows to fill leftover width
            El.button().children(El.label().text("OK"))),
    El.stack().flexGrow(1)             // overlay area, fills leftover height
        .children(
            El.label().text("base").align(LvAlign.CENTER),
            El.label().text("overlay").align(LvAlign.CENTER)));
```

Containers: `El.row()` / `El.column()` (optionally `row(gap)` /
`column(gap)`), `El.rowWrap()` / `El.columnWrap()` (wrap to new tracks),
`El.stack()` (LV_LAYOUT_NONE overlay — position children with `align`),
`El.spacer()` (a flex child with grow=1).

Modifiers: `mainAlign` / `crossAlign` / `trackAlign` (LvFlexAlign),
`gap(row, column)`, `flexGrow(n)` / `flexGrow(n, newTrack)`, `align(LvAlign)`.
The align/gap modifiers re-encode the FLEX blob WITHOUT losing the flow or
gap, so they compose freely (`El.column(5).mainAlign(CENTER)` keeps both).

These emit the exact same wire blobs as `Layout.flexContainer` /
`Layout.flexItem` — sugar, not a new protocol. Source: `DslExample`; see
lesson 107.

## 6g. Lifecycle side effects: Effects

Run setup/cleanup tied to a component's lifetime — the Compose
`LaunchedEffect` / `DisposableEffect` analogs (review r4), built on the same
per-boundary `Composition` as `Remember`.

```java
El.scope(() -> {
    Effects.disposableEffect(nodeId, () -> {
        Listener l = ev -> handle(ev);          // setup (runs AFTER commit)
        dispatcher.on(nodeId, MASK, l);
        return () -> dispatcher.off(nodeId, MASK, l);   // cleanup
    });
    Effects.launchedEffect(userId, () -> loadUser(userId));
    return El.label().text(...);
});
```

Rules:
- Effects run AFTER the subtree is reconciled (commit phase), so the body
  may touch runtime nodes (`host.node(key)`).
- An effect runs on ENTER and re-runs when its `key` changes; the previous
  cleanup runs first. A constant-key effect runs once.
- Cleanup runs on key change, when the effect is no longer declared
  (conditional), and when the component UNMOUNTS — automatic, no manual
  teardown.
- `disposableEffect(key, supplier)` returns a cleanup Runnable;
  `launchedEffect(key, block)` is fire-and-forget (no cleanup). Both have
  no-key overloads that run once on enter.
- Declare only inside a render function; positional slot keyed by call
  order (keep a STABLE order, like `Remember`). Single-threaded:
  `launchedEffect` runs the block synchronously at commit — hand long work
  to your own executor.

Source: `EffectsExample` (setup/cleanup on enter/leave, no re-run on stable
re-render). See lesson 108.

## 7. Quick checklist

| Situation | Rule |
|---|---|
| Called `frame()` | `submit()` its result in the same breath (§1) |
| Need a second diff | Submit or copy the first before collecting (§2) |
| Diff B depends on diff A | Submit A before collecting B; no pump needed (§3) |
| Need to observe C's reaction | Pump bounded ticks, then assert (§4) |
| Periodic data updates | Main loop only; never pump during declaration (§4) |
| Chart area gradient | `CHART_AREA_FILL` prop, never a mirrored sibling canvas (§6c) |
| Text/image over a shape in one canvas | Declare the shape FIRST — DL order IS paint order across both draw families (lesson 100) |
| Props order matters (STYLE_CLEAR etc.) | Prop maps are LinkedHashMap — declaration order IS wire order |
| Assembling children in pieces | One `children()` call — it REPLACES, not appends |
| Any of the above | State thread only (§5) |

## 8. Case studies

Working patterns, each distilled from a gated example or the widgets
demo. All snippets use the real API (`io.lvjb.ui.*`, `io.lvjb.runtime.*`)
and assume the canonical loop of §4.

### 8.1 Minimal app: counter + controlled slider

Source: `DeclarativeCounterExample` (runs in `tools/run-examples.sh`).
Shows mount-once, derived state, and the C1 controlled-input contract.

```java
State<Integer> count  = State.of(0);
State<Integer> volume = State.of(20);
State<String>  title  = State.derived(() -> "count=" + count.get() + " vol=" + volume.get());

Host host = new Host(store, dispatcher, () ->
    El.box().width(300).height(220).bgColor(0xFFF2F2F7).padAll(12)
        .children(
            El.label().text(title.get()),
            El.button().width(120).height(44)
                .onClicked(() -> count.set(count.get() + 1))
                .children(El.label().text("+1")),
            El.slider().width(260).minValue(0).maxValue(100)
                .value(volume.get())
                .onValueChanged(volume::set)));

submit(host.frame(null));            // one frame mounts the whole tree
while (running) pump(host, eventBuf); // poll -> dispatch -> diff -> submit
```

Points:
- `State.derived` is pull-on-read and diamond-safe: the title updates
  when EITHER input changes, no manual wiring.
- The slider is **controlled**: its value prop comes from State. When a
  drag event is accepted (`volume::set` adopts it), the next diff emits
  ZERO value echo — no drag jitter. A rejecting callback (clamp) emits
  one correcting UPDATE instead.
- Button clicks mutate State inside the dispatcher; the re-render and
  the diff ride the SAME frame as the event (§1).

### 8.2 Periodic data: the live chart

Source: `WidgetsDemo` Analytics tab. The visitors line re-shapes every
3 s with no special machinery — just a State tick in the main loop:

```java
// main loop (the ONLY periodic pumper, §4)
long ms = System.currentTimeMillis() - t0;
visitors.set((int) (ms / 3000));                 // tick every 3 s
pumpFor(host, eventBuf, 10);

// render lambda: data is a pure function of the tick
int tick = visitors.get();
int[] vis = new int[12];
for (int i = 0; i < 12; i++) vis[i] = 10 + ((i * 37 + tick * 11) % 70);
El.of(WidgetType.CHART.wire).key("chart-vis")
    .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
    .prop(PropId.POINT_COUNT, 12)
    .prop(PropId.SERIES, Display.series(LvChartAxis.AXIS_PRIMARY_Y, primary, vis))
    .prop(PropId.CHART_AREA_FILL, 1);            // gradient under the line (§6c)
```

Only the SERIES blob re-ships when the tick changes; the chart card,
axes and labels stay untouched. Static charts (the revenue bars) simply
have no tick term in their data formula.

### 8.3 High-frequency readout: scope isolation

Source: `WidgetsDemo` Mbps gauge label (~20 Hz). Without a scope, every
tick would re-render the 150-node tree; with one, only the label:

```java
El.scope("g3-val", () ->
    El.label().text(mbps.get() + " Mbps"))
```

The demo's perf gate asserts exactly this: a lone mbps tick adds
+1 scope render and +0 root renders. Use scopes for any value that
changes faster than the rest of the UI (§6b).

### 8.4 Chart selection overlay: press ring + value bubble

Source: `WidgetsDemo.visOverlay` / `revOverlay`. The area fill is a
series style (§6c), but *selection* decorations are a sibling canvas —
discrete press events tolerate a beat of latency:

```java
El.canvas().key("chart-vis-overlay")
    .width(Layout.pct(200)).height(Layout.pct(100))
    .prop(PropId.CLICKABLE, 0)                   // taps fall through to the chart
    .draw((scope, size) -> {
        ChartProxy p = visProxy.get();           // geometry readback, not mirrors
        int pressed = visPressed.get();          // CHART_PRESSED event state
        if (p == null || pressed < 0) return;
        float cx = p.ofsX + p.xOf(pressed), cy = p.ofsY + p.yOf(vis[pressed]);
        scope.drawCircle(cx, cy, r, new Stroke(2, 0xFFFFFFFF));
        // bubble: shape FIRST, text SECOND — DL order is paint order (§8.5)
        scope.fillRoundRect(tx - pad, ty - pad, w, h, rad, Brush.solid(primary));
        scope.drawText(text, tx, ty, TextStyle.builtin(fontSize, 0xFFFFFFFF));
    });
```

Rules:
- Geometry comes from `ChartProxy` (xOf/yOf/barColX…) — the SAME integer
  math lv_chart uses; never re-derive point positions from raw data.
- The overlay is a normal grid child, NOT floating: floating children
  are skipped by grid item_repos (no cell size, no scroll sync).
- Line-chart bubbles use `yOf(value)`; bar-chart shadows use the BAR
  helpers (`barBlockW/barColW/barColX`) and `yOf(value, series)`.

### 8.5 Custom canvas drawing: two families, one paint order

Source: lesson 100 regression (`test_dl_family_order`). A canvas draw
lambda mixes vector shapes (`fillRoundRect`, paths, gradients) and
native ops (`drawText`, `drawImage`, `raw().boxShadow`). They render in
**declaration order** — the replay engine flushes pending vector work
before every native op:

```java
.draw((scope, size) -> {
    scope.fillRoundRect(x, y, w, h, rad, Brush.solid(0xFF2196F3)); // below
    scope.drawText("58", tx, ty, TextStyle.builtin(16, 0xFFFFFFFF)); // above
})
```

Before the fix, vector ops ALWAYS painted over native ops of the same
segment regardless of order — a bubble erased its own digits. If you
ever see text vanish under a shape, check you are on a build with
lesson 100, not the draw order.

### 8.6 C-driven animation: declare once, oscillate forever

Source: `WidgetsDemo` gauge needles (W5d). The animation runs entirely
in C — no per-frame Java traffic:

```java
// mount gate: the start pose must EXIST in C before the policy lands (§3)
arc.applyIf(gaugesMounted.get(), a -> a
    .transition(Transition.oscillate(PropId.VALUE, fwdMs, revMs,
                                     Transition.Curve.EASE_IN_OUT))
    .prop(PropId.VALUE, target));
```

`Transition.oscillate(prop, fwd, rev, curve)` loops start↔target forever;
`Transition.none()` cancels. Java only mirrors the waveform for legend
TEXT (poll, no upcalls). Ordering rule: submit the mount diff FIRST,
then the policy diff — no pump between them (§3).

### 8.7 Forms: textarea + dropdown + keyboard

Source: `WidgetsDemo` Profile tab. Form values are controlled State;
the on-screen keyboard binds to whichever textarea has focus:

```java
El.of(WidgetType.TEXTAREA.wire).key("username-ta")
    .prop(PropId.TEXT, username.get())
    .onValueChanged(username::set),
El.of(WidgetType.DROPDOWN.wire).key("gender-dd")
    .prop(PropId.OPTIONS, "Male\nFemale\nOther")
    .prop(PropId.SELECTED, gender.get()),
El.of(WidgetType.KEYBOARD.wire).key("kb")
    .prop(PropId.KB_TEXTAREA, kbTarget.get())    // node id of the active textarea
```

The calendar picker is a command, not state (§6):
`cal.command(PropId.CAL_PICK, day)` fires once; a snapshot replay never
re-fires it. The demo selftest asserts the picked date formats back
into the birthday textarea and the calendar closes.

**Screen-level overlays (lesson 101).** The keyboard and the calendar
mount in the ROOT render as FLOATING siblings of the tabview — never
inside a tab page (there the keyboard lands below the scroll fold and
the calendar loses its backdrop). The calendar gets a modal scrim: a
full-screen `El.box()` with `bgColor(grey) + OPA(LV_OPA_50) +
CLICKABLE(1)`, mounted/unmounted with it. On textarea focus the tabview
height shrinks by the keyboard height so the keyboard always fits the
display, and `SCROLL_TO` (recursive) reveals the focused field — the
original `ta_event_cb` behavior.

### 8.8 Theme re-skin: one op, zero per-node updates

Source: `WidgetsDemo` palette buttons (S3 gate). A palette switch is a
single `OP_THEME_SET` that re-bakes every themed widget in C:

```java
store.setTheme(primaryArgb, secondaryArgb, dark, /*montserrat*/ 16);
// rides the NEXT collectDiff — no per-node UPDATEs needed
```

The gate asserts exactly 1 THEME_SET and 0 node UPDATEs in the re-skin
batch. Same-frame revert (A→B→A before submit) withdraws the pending
change. Don't hand-repaint themed widgets with per-node bgColor —
that fights the theme and bloats the wire.