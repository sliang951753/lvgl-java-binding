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

## 6h. Screen stack: Navigator

Declarative route stack — the Compose Navigation / SwiftUI `NavigationStack`
analog. A `Navigator` holds `State<List<RouteEntry>>`; each route renders as an
`El.scope` keyed by its route id, so `Remember` state and `DisposableEffect`
cleanups follow the route lifecycle automatically.

```java
Navigator nav = new Navigator(Navigator.route("home", HomePage::new));
Host host = new Host(store, disp, nav::render);

// inside a page builder (runs DURING render) capture the navigator, then close
// over it in handlers — current() is render-only, like any CompositionLocal:
El homePage() {
    Navigator n = Navigator.current();
    State<Integer> count = Remember.remember(() -> State.of(0));
    return El.column(8).children(
        El.label().text("count=" + count.get()),
        El.button().onClicked(() ->
            n.push(Navigator.route("detail", () -> detailPage()))));
}
```

API: `push(route)`, `pop()`, `replace(route)`, `popToRoot()`, `canPop()`,
`top()`, `size()`. `Navigator.route(id, builder)` and
`Navigator.route(id, builder, keepAlive)`.

Rules:
- By default only the TOP route is mounted (embedded memory). `pop()` unmounts
  it and runs its Composition cleanups in LIFO order.
- `keepAlive` routes stay mounted HIDDEN below the top, preserving scroll
  position and `Remember` state across a push/pop round trip.
- The navigator is provided via a `CompositionLocal`; capture
  `Navigator.current()` in the page builder (during render) and close over it —
  calling `current()` inside `onClicked` returns the default (`null`).

Source: `NavigatorExample` (push/pop via captured `current()`, keepAlive state
preservation, DisposableEffect cleanup on pop). See lesson 116.

## 6i. Virtualized list: LazyColumn

Fixed-height virtualized scrolling — the Compose `LazyColumn` / SwiftUI
`LazyVStack` analog. Only the visible window plus `overscan` rows on each side
are mounted; pure Java, reusing the existing SCROLL / SIZE_CHANGED events and
SCROLL_TO command (no C or wire change).

```java
El.lazyColumn(
    10000,                       // item count
    40,                          // fixed row height (px)
    2,                           // overscan rows each side
    i -> i,                      // keyFn: stable key per index
    i -> El.box().height(40)     // itemBuilder
            .children(El.label().text("Item " + i)));

// with a controller for programmatic scrolling:
LazyListController ctl = new LazyListController();
LazyList.column(ctl, 10000, 40, 2, i -> i, itemBuilder);
ctl.scrollToIndex(5000);         // mounts that window + positions the scrollbar
```

Rules:
- Content is `topSpacer(first*h) + window items + bottomSpacer((count-1-last)*h)`,
  so total scroll height stays `count*h` — LVGL's native scrollbar ratio and
  inertial scrolling are preserved.
- The scroll handler writes the window `State` ONLY when `[first,last]` crosses
  a row boundary; pixel-level micro-scrolls trigger no reconcile.
- Each item is a keyed memo scope, so rows that stay in the window across a
  scroll skip re-rendering (`Host.scopeSkipCount`).
- The viewport needs a definite height (e.g. `height(pct(100))` inside a sized
  parent); SIZE_CHANGED reports it. Spacer + item siblings are all keyed.
- Verify with `Host.dumpTree()`: mounted node count ≈ visible + 2*overscan, not
  `count`.
- Inside a keepAlive Navigator page, `El.lazyColumn` remembers its controller
  across re-renders, so the list keeps its window/scroll when you push a detail
  page and pop back — it does not go blank (lesson 123). The viewport scrolls
  vertically only (`scrollMode(LV_DIR_VER)`) and rows use `scrollOnFocus(false)`
  so keypad focus does not scroll-jump the list on mount.

Source: `LazyListExample` (10000 rows, bounded mounted nodes, scrollToIndex far
+ back); `LazyListTest`; `HmiConsoleApp` (keepAlive round trip). See lessons
117, 123, 124.

## 6i-2. Variable-height LazyColumn (Batch 4.1)

Rows whose height is not constant — wrapping text, expandable rows, mixed cards.
Pass a `HeightModel` instead of a fixed pixel height:

```java
// data-driven height: exact scroll mapping + exact native scrollbar
El.lazyColumn(
    rows.length,
    HeightModel.of(i -> 40 + wrapLines(rows[i]) * 18),  // heightFn: row i -> px
    2,                                                   // overscan
    i -> rows[i].id,                                     // keyFn
    i -> rowView(rows[i]));

// constant height is the same API (the fixed-height MVP path):
El.lazyColumn(count, HeightModel.fixed(44), 2, keyFn, itemBuilder);
```

How it stays exact (the Compose / SwiftUI contrast):
- Compose `LazyColumn` / SwiftUI `List` keep an **anchor** (first visible index +
  intra-row offset) + a measured cache + an **estimate**, so the scrollbar is
  approximate until every row is measured. That is the right choice when heights
  are unknown until layout (Batch 4.2, estimate-and-converge).
- When heights are **data-driven and known up front**, this binding keeps them
  **exact** with a `HeightIndex`: a *blocked prefix-sum* (block = 256) storing only
  per-block totals — O(n/256) memory (~3 KB per 100k rows), not O(n). Per-item
  heights are re-queried from the `HeightModel` on demand (≤256 scan in the located
  block). A uniform model takes an O(1) fast path, so fixed-height performance is
  unchanged.

Controller anchors (Compose-style) + exact programmatic scroll:
```java
LazyListController ctl = ...;                 // via LazyList.column(ctl, ...)
ctl.firstVisibleIndex();                      // item at viewport top
ctl.firstVisibleItemScrollOffset();           // px of that item scrolled past top
ctl.windowRange();                            // [first,last] currently mounted
ctl.scrollToIndex(i);                         // exact pixel target = prefixHeight(i)
```

Rules:
- `heightFn` must be cheap and pure (queried during scroll mapping); heights are
  treated as static for the index's lifetime.
- Spacers are `prefixHeight(first)` and `totalHeight - prefixHeight(last+1)`, so
  total scroll height and the native scrollbar ratio stay correct.
- Same virtualization budget as fixed-height: mounted ≈ visible + 2*overscan;
  surviving rows memo-skip across a boundary scroll.
- The remembered-controller keepAlive guarantee (6i / lesson 123) applies here too.

Source: `LazyVariableHeightExample` (5000 rows, 30/50/70px, bounded nodes, exact
anchor + scrollToIndex far/back); `HeightIndexTest`, `LazyVariableHeightTest`.
See lesson 125.

## 6i-3. Variable-height ESTIMATED route (Batch 4.2 — unknown row heights)

When row heights are **unknown until laid out** (text wrap, expandable rows, mixed
cards), use the estimate-and-converge route — the Compose `LazyColumn` / SwiftUI
`List` analog (vs the exact data-driven route in 6i-2):

```java
El.lazyColumn(count, HeightModel.estimated(48), overscan, keyFn, itemBuilder);
// optional contentType: per-type mean (faster convergence) + reuse
El.lazyColumn(count, HeightModel.estimated(48, i -> rows[i].type), overscan, keyFn, itemBuilder);
```

- `EstimatedHeightIndex` keeps a **bounded LRU measured cache** (O(viewport), NOT O(n))
  plus a **running-mean estimate** for unmeasured rows. Total height / scrollbar are
  approximate until enough rows are measured, then **converge** — the accepted
  Compose/SwiftUI trade-off (no O(n) full measurement for a "perfect" scrollbar).
- **Measurement is pure Java**: each mounted row reports its real height via
  `SIZE_CHANGED` once LVGL lays it out; `LazyList` writes it back and bumps a `measureRev`
  State so the spacers re-render. **No new JNI method, no upcall.**
- `scrollToIndex(i)` locates unmeasured rows by estimate, then refines the landing after
  measurement. `contentType` keeps a per-type running mean (`estimateForType`).
- Same virtualization budget + memo-skip + keepAlive guarantees as 6i / 6i-2.

Choose the route by scenario: **exact** (6i-2) when heights are computable from data and
you need a precise scrollbar / `scrollToIndex`; **estimated** (6i-3) when heights are
genuinely unknown and O(viewport) memory matters.

Source: `LazyEstimatedHeightExample` (5000 unknown-height rows, estimate converges,
bounded nodes); `EstimatedHeightIndexTest`, `LazyEstimatedHeightTest`. See lesson 133.

## 6j. Input focus groups: FocusGroupScope

State-driven keypad / encoder / external-keyboard focus — the industrial-HMI
answer to LVGL `lv_group` (A3b). No imperative focus RPC: focus is declared
state, LVGL owns the actual focused object and reports FOCUSED / DEFOCUSED back.

```java
// page belongs to group 1; fields join it automatically
FocusGroupScope.provide(1, () -> El.column(8).children(
    El.button().key("name").focusable().autoFocus(1),  // initial focus hint
    El.button().key("ok").focusable()));

// a modal in its OWN group takes over input while mounted; dismissing it
// restores the page underneath (keys cannot bleed through)
FocusGroupScope.provide(2, () -> dialog());
```

API: `FocusGroupScope.provide(groupId, content)`, `FocusGroupScope.current()`,
`FocusGroupScope.activeGroup()`; `El.focusable()`, `El.autoFocus(trigger)`,
`El.focusDefault()`. Wire props (append-only): `FOCUS_GROUP=153`,
`FOCUS_DEFAULT=154`, `FOCUS_REQUEST=155`.

Rules:
- `El.focusable()` joins the ambient group (default 1 when no scope) and carries
  `FOCUS_DEFAULT` reactively: 1 while its group is the active input group, else
  0. The topmost mounted scope is active (bound to every keypad/encoder indev).
- A modal scope mounting group 2 unbinds the page group; on unmount the page
  rebinds — automatic modal isolation, no manual restore.
- `autoFocus(trigger)` is an incrementing single-shot `FOCUS_REQUEST` hint; bump
  the value to re-request. LVGL decides the real focus and emits FOCUSED /
  DEFOCUSED (subscribe with `El.on(EventMask.FOCUSED, ...)`).
- C-side: groups are lazily created by id and recycled when the last member
  leaves or the node is deleted (UAF-safe; indevs unbound before group delete).
- Sibling scopes must be uniformly keyed (wrap bare `provide()` in
  `El.scope("slot", ...)` if a sibling is keyed).

Source: `KeypadFocusExample` (autoFocus form, modal isolation + page restore);
`FocusGroupTest`; C `test_focus`. See lessons 118–119.

## 6k. Debug inspection: Host.dumpTree()

Quantify reconciliation without a debugger — print the live tree and counters:

```java
System.out.println(host.dumpTree());
// node type / key / nodeId / [scope/memo] / slot + active-effect counts,
// plus global renderCount / scopeRenderCount / scopeSkipCount.
int skips = host.scopeSkipCount();   // El.memo hits that skipped re-render
```

Use it to assert virtualization budgets (mounted nodes ≈ visible + 2*overscan),
memo effectiveness (scopeSkipCount grows on stable re-render), and scope
isolation (a high-frequency State dirtying only its own scope, not the root).
Source: `DumpTreeTest`; see lesson 115.

## 6l. Trend charts: real-time + historical (Decimator)

Industrial trends come in two flavors with different scaling needs:

**Real-time** — a bounded ring buffer (e.g. last 120 samples), streamed into an
`El.chart()` and refreshed periodically. No virtualization needed: the data is
already small. This is the Compose/SwiftUI sliding-window approach.

**Historical** — potentially millions of samples. You cannot load or draw them
all (LVGL's SERIES blob also caps at 512 points). Instead virtualize in the DATA
domain: query the visible time window and *decimate* it to ~chart-width points.
Render cost becomes O(visible pixels), not O(total samples) — the Vico / SwiftUI
Charts / TradingView pattern.

```java
// Decimator (io.lvjb.ui): pure Java, reusable.
int[] raw = ...;                                  // e.g. 200000 samples
Decimator.Result r = Decimator.minMax(raw, from, to, 256);  // <=512 pts, keeps spikes
// r.values / r.sourceIndex / r.yMin / r.yMax
El.chart().width(w).height(h).bgColor(0xFF141922)
    .prop(PropId.CHART_TYPE, LvChartType.TYPE_LINE)
    .prop(PropId.POINT_COUNT, r.size())
    .prop(PropId.CHART_AXIS, Display.chartAxis(LvChartAxis.AXIS_PRIMARY_Y, r.yMin, r.yMax))
    .prop(PropId.SERIES, Display.seriesMulti(axes, colors, new int[][]{r.values}))
    .prop(PropId.CHART_AREA_FILL, 1)
    .onChartPressed((idx, value) -> {             // cursor value reading
        if (idx < 0) return;                      // ignore release; keep sticky cursor
        int sample = r.sourceIndex[idx];          // decimated index -> original sample
        readout.set(timeOf(sample) + "  " + raw[sample]);
    });
```

Rules:
- `Decimator.minMax` (min/max per bucket) preserves transients — the industrial
  default; `Decimator.lttb` preserves smooth shape at exactly `buckets` points.
  Keep `buckets <= 256` so minMax output stays within the 512-point SERIES cap.
- `sourceIndex[k]` maps each output point back to its original sample, so a cursor
  reading recovers the true timestamp/value (not the decimated approximation).
- Pan/zoom = change the window and re-query+re-decimate (LVGL 9.6.1 has no built-in
  chart zoom; zoom lives in the data domain). Cache the Result by window so a
  cursor-only change does not re-decimate.
- `El.onChartPressed` wires CHART_PRESSED(151): the handler receives
  `(index, x)` — `index` = nearest decimated point (-1 on release/press-lost),
  `x` = the **plot-relative pixel x** of the pointer (not the series value; the
  value is recoverable from the decimated array). The feedback recomputes both
  from the live indev pointer on PRESSED **and PRESSING** and dedupes on
  `(index, x)`, so a drag that pans the window still emits as x moves.
- Visible cursor marker: `El.chartCursor(argb, dir)` (prop 156) lazily creates a
  crosshair (dir 12 = LV_DIR_VER vertical line); `El.chartCursorPoint(series, id)`
  (157) sticks it to a data point (line + dot), id -1 detaches; `El.chartCursorPos(x,y)`
  (158) free-positions it. Drive the point id from the onChartPressed index.
- Cursor **style** is customizable: `El.chartCursorStyle(lineWidth, lineOpa,
  dashWidth, dashGap, pointSize, pointRadius, pointOpa)` (prop 159) writes the
  LVGL `LV_PART_CURSOR` part styles — the cursor line width/opacity/dash and the
  point-marker size/radius/opacity. `dashWidth 0` = solid. The colour still comes
  from `chartCursor` (LVGL overrides the part colour with the cursor colour).
- **Swipe-to-pan + tap-cursor (TrendApp model A)** — driven by the pixel x, not a
  velocity-gated flick, so it is reliable with mouse and touch. A **drag always
  pans** the window by `Δwin = −(x − startX)·winSpan/plotWidth` (data follows the
  finger); a **tap** (press + release with <8px travel) places/moves the cursor.
  There is NO cursor-grab zone, so pan vs cursor can never be mis-triggered (an
  earlier model B grabbed the cursor when a drag started within ±3 decimated points
  of it — that invisible boundary caused mis-operation and was removed). Panning
  pauses live-follow and clears the cursor. To keep the data points STABLE while
  panning (no per-frame morph and no jump at drag onset), render ALWAYS from one
  absolute-grid LOD decimation (normal viewing AND drag): bucket step is fixed by
  zoom, boundaries align to absolute sample multiples, and panning just slides a
  rigid `Decimator.slice` of it — never re-sample per frame or switch representation
  mid-gesture (the TradingView / SwiftUI Charts principle). The y range auto-fits the
  visible slice normally and is held fixed during a drag; keep the slice within the
  1..512 SERIES cap. `El.onChartGesture` (prop 160, TYPE_GESTURE)
  is an *optional* LVGL velocity-gated flick alternative; pixel-drag is the default.
- Historical live-follow: keep a growable sample buffer + a `histLive` flag. A live
  tick appends samples and, while following, slides the window to the tail; any
  pan/zoom/query/cursor interaction pauses following (freezes the view while data
  still accumulates); a Live button resumes. Set the chart `scrollable(false)` so a
  drag is not stolen by scroll takeover.
- Chart axes (TrendApp): each Y axis has its **own independent auto/fix toggle**
  (`Y1:Auto/Fix` = left primary, `Y2:Auto/Fix` = right secondary) — toggling one does
  not affect the other. Switching an axis Auto->Fixed captures that axis's current
  range (no jump); the lock holds while panning and re-fits on release. LVGL 9 charts
  have no built-in tick labels, so **axis labels are Java-positioned `El.label`
  widgets** around the chart: left Y = primary value+unit, right Y = secondary
  value+unit, bottom X = the time range across the window. For **multiple units with
  independent Y axes**, bind each series to an axis (`SERIES` v2 per-series axis byte)
  and set a per-axis range via `CHART_AXIS(72)`; use the append-only
  `.command(PropId.CHART_AXIS, …)` path twice (primary + secondary) since `.prop` is
  keyed by id and would collide. Keep channels x-aligned by sampling the secondary at
  the primary slice's `sourceIndex`. TrendApp shows temperature (C, left) + pressure
  (kPa, right).
- Style: LVGL chart defaults to a white plot — set `bgColor` dark for a dark theme.
  The default Montserrat font lacks `· ◀ ▶ − °` glyphs; use ASCII in labels. Valid
  `StyleDescriptor.text` sizes are 12/14/16/18/20/24/28 (others throw).

Source: `TrendApp` (realtime ring + 200000-sample historical, query/pan/zoom/cursor,
cursor style + pixel-drag pan + configurable/dual-unit labeled axes); `DecimatorTest`.
See lessons 126–130.

## 6m. Widget transforms, anchored popovers & controlled text (framework upgrade)

Visual transforms (preserve layout, like Compose `offset`/`graphicsLayer`):

```java
El.box().key("card").x(100).y(200)
    .translate(10, -20)        // visual offset; layout X/Y unchanged (161/162)
    .rotate(45.5f)             // 0.1-degree units (163)
    .scale(1.5f, 2.0f)         // 256 = 1.0x (164/165)
    .pivot(50, 50)             // transform pivot (166/167)
    .enterAnimation(AnimTimeline.fadeSlideY(-12, 160)); // slides TRANSLATE_Y, not Y
```

Controlled single-line text field (Compose/SwiftUI `TextField`):

```java
State<String> name = State.of("");
El.textField(name)             // textArea().oneLine(true).focusable().onTextChanged(name::set)
```

Two-way binding is **C1 sync, zero echo**: a native `VALUE_CHANGED` reaches Java via
`pollEvents`; the Host adopts native truth (`NativeBridge.getText` — a Java→C **pull**,
lv_lock-guarded, the 5th JNI method, NOT an upcall) *before* the user callback, and an
accepted edit emits no redundant UPDATE batch. `textField` joins the active focus group
(`focusDefault` when none), so it works with the OS keyboard/IME. For tests, inject the
native text via `host.setTextReader(id -> "...")`.

Anchored popover (Compose `Popup` / SwiftUI `.popover`):

```java
final Node[] btn = new Node[1];
El.button().key("btn").ref(n -> btn[0] = n).pointerLocal(true);
// open ? scrim + anchored card : null
El.popover(open.get(), btn[0], LvAlign.OUT_BOTTOM_LEFT, 0, 4,
        () -> open.set(false), () -> El.column().key("menu").size(160, 120));
```

`El.alignTo(anchorNode, lvAlign, ofsX, ofsY, clamp)` emits `ALIGN_TO(168)`; C **defers
it to batch end** (after every node is created/laid out) so the anchor exists — you can
align to a sibling declared later in the same frame. `El.pointerLocal(true)`
(`POINTER_LOCAL` 169) reports pointer events in widget-local coords (canvas hit-testing).

Draw upgrades: `Brush.pattern(Brush.Pattern.DIAG_DOWN, scale, fg, bg)` pattern brush;
`TextStyle.ttf(sizePx, argb, "sans", "cjk")` vs `TextStyle.builtin(sizeId, argb)`;
`DrawScope.drawText/withTransform/withBlendMode` stay stateless (a solid stroke after a
dashed one auto-emits `strokeExt(0)` to clear the dash).

Source: `FrameworkUpgradeTest`, `Win11PaintApp` (transforms + pattern brush + local
pointer + popovers). See lesson 132.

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

### 8.9 Industrial HMI: Navigator + LazyColumn + FocusGroup together

`HmiConsoleApp` is the combined reference for the three Plan v2 features in a
keypad-driven device console (480×320 panel):

```java
Navigator nav = new Navigator(Navigator.route("devices", App::devicesPage, true));
HostPump pump = new HostPump(store, disp, nav::render);

// devices page: focus group 1 + a 500-row virtualized list
El devicesPage() {
    Navigator n = Navigator.current();             // capture during render
    return FocusGroupScope.provide(1, () -> El.column(0).children(
        titleBar(),
        El.box().height(VH - 40).children(
            El.lazyColumn(500, 44, 2, i -> i,
                i -> El.button().key("dev-" + i).height(44).focusable()
                        .onClicked(() -> n.push(Navigator.route("detail",
                                () -> detailPage(i))))))));
}

// detail page: a Configure modal in its OWN group isolates keypad input.
// The detail page is a STACK whose children are [body column, modal overlay]:
// the modal must be a SIBLING in a stack (full-window scrim + centered card),
// NOT a flex child of a column — a flex child flows below the content and is
// clipped. Structural containers use scrollable(false).padAll(0).borderWidth(0).
El.stack().width(VW).height(VH).scrollable(false).padAll(0).children(
    bodyColumn(),                                  // title/info/actions
    El.when(configureModal.get(), () -> El.scope("modal-slot", () ->
        FocusGroupScope.provide(2, () -> configureDialog()))));
```

What it demonstrates end-to-end (asserted by `DEMO_SELFTEST=1`):
- Navigator push/pop with a keepAlive list (scroll window survives the trip).
- LazyColumn mounts only the visible window + overscan of 500 rows
  (`Host.dumpTree()` count, not 500).
- FocusGroupScope modal isolation: opening Configure makes group 2 the active
  input group (`activeGroup()==2`, modal field `FOCUS_GROUP==2`), `autoFocus`
  emits FOCUSED feedback; dismissing restores group 1.

`Win11SettingsApp` applies the same FocusGroupScope pattern to its real Fluent
modals (group 1 shell / group 2 dialog, focusable nav + dialog buttons) — keypad
input cannot bleed through an open dialog. See lessons 116–124.

### 8.10 RichEdit code editor: native keyboard + read-only (B6)

`CodeEditorDemo` is the reference for the editable RichEdit (lessons 142–155):
syntax-highlighted spangroup, Java-owned buffer/cursor/undo, virtualized scroll,
touch tap-to-cursor + long-press selection, and an **optional native keyboard**.

```java
EditorModel model = EditorModel.of(source, new JavaHighlighter()); // pluggable highlight (156)
RichEditController ctl = new RichEditController();
VirtualKeyboard kb = new VirtualKeyboard();          // thin El.keyboard() wrapper
State<Boolean> readOnly = State.of(false);
State<Integer> kbTargetId = State.of(0);             // editor node id, set after mount

El.IntHandler keyHandler = k -> {                    // physical + virtual share ONE path
    if (k == KeyCode.ESC) { kb.visible.set(false); return; }   // native close hides tray
    if (k == KeyCode.BACKSPACE) model.deleteBackward();        // no-op when readOnly
    else if (k >= 32 && k < 127) model.insertChar((char) k);
    /* ...navigation... */ rev.set(rev.get() + 1);
};
// in render: model.setReadOnly(readOnly.get());
El editor = RichEditView.render(ctl, model, SIZE, vpH, GUTTER, contentW, 0, keyHandler);
kbTargetId.set(ctl.editorNode.id());                 // ref capture (156), no struct navigation
if (kb.visible.get())
    kids.add(kb.render(width, height, kbTargetId.get()));   // optional tray
```

**Native keyboard routing (方案 B, lesson 155).** `El.keyboard()` is LVGL's
`lv_keyboard`; the binding attaches an extra C event cb that maps each pressed
button to a key code and emits `LV_EVENT_KEY` to the `kbTarget(nodeId)` editor
node through the normal event pipeline — **no textarea, no C→Java upcall, no LVGL
source edits**. LVGL keeps native layer switching (lower/upper/special/number).

**Two rendering requirements** (or the tray draws as an empty panel):
- `.floating(true).align(LvAlign.BOTTOM_MID)` — an absolute x/y child keyboard is
  not laid out; the floating bottom-mid overlay (as in `WidgetsDemo`) draws keys.
- `.fontSize(16)` — give the internal buttons a valid inherited font (Montserrat
  14 is not built; 16 is). `VirtualKeyboard.render` sets both for you.

**Read-only mode.** `model.setReadOnly(true)` makes insert/delete/newline/
delete-selection no-ops while cursor navigation still works; the demo's
Read-only/Edit button toggles it and the status bar shows `READ-ONLY`. The
keyboard is optional (`kb.visible`), independent of read-only.

### 8.11 Pluggable syntax highlighting + VSCode editor demo (lesson 156)

The editor is **language-agnostic**. `EditorModel` owns only buffer/
cursor/selection/undo/read-only; coloring is supplied through a
`io.lvjb.demo.editor.SyntaxHighlighter` (per-line, stateless `List<Span> highlight(String)`):

```java
EditorModel plain = EditorModel.of(text);                       // neutral, no highlight
EditorModel java  = EditorModel.of(text, new JavaHighlighter()); // colored
```

`io.lvjb.demo.editor.syntax` is an app library built ON that interface: `DarkPlus`
(the VSCode Dark+ palette), a `KeywordHighlighter` base, and `JavaHighlighter`,
`CppHighlighter` (`#` preprocessor), `ShellHighlighter` (`#` comments, `$VAR`),
`PythonHighlighter` (`#` comments, `@decorator`), `HtmlHighlighter` (tags/attributes/strings/comments). Highlighting is per-line, but a
stateful carry (lesson 162) colors multi-line block comments (`/* */`, `<!-- -->`) across
every line they span — see 8.14.

**Framework vs. app boundary (lesson 161).** `EditorModel`, `SyntaxHighlighter`,
`RichEditView`, `RichEditController` and the `syntax/` highlighters are all **code-editor
app code** under `io.lvjb.demo.editor` — *not* framework. The `io.lvjb.ui` framework
provides only basic widgets and generic capabilities; its rich-text contribution is the
`El.richEdit()` widget plus the `spans`/`cursorPos`/`selectionRects`/`fontMetrics` props
(demonstrated by the `RichEditShowcase` / `RichEditInputExample` framework examples). The
editor composite is built on top of that widget in the app layer.

`io.lvjb.demo.editor.CodeEditorApp` is the VSCode-styled reference app: title bar,
activity bar, explorer side bar (one sample file per language), tab bar, the
RichEdit, and a blue status bar with Keyboard / Read-only toggles. Clicking a file
swaps the buffer and its highlighter; `ctl.bg/gutterBg/text/gutterText` set the
editor palette, and `ctl.editorNode` (captured via `El.ref`) gives the display node
for keyboard routing without structural navigation.

**Chrome gotchas:** label `fontSize` must be a built-in Montserrat size
(12/16/18/20/24/28 — 14 is unbuilt) or it throws; use a TTF `fontFamily` for
arbitrary px. Keep chrome text ASCII (em-dash/middot/triangle render as tofu).
For VSCode-style icons register `"fa"` → `fa-solid-900.ttf` and use
`El.font(FontSpec.of("fa", px, FontSpec.NORMAL))`. **`El.align` is parent-relative
and x/y are offsets from it** — to center a glyph in a cell, wrap it in a
positioned box and `align(CENTER)` the child inside; `align(CENTER)+x/y` on a bar
child piles icons mid-bar or flies them off-screen (lesson 157).

### 8.12 MVI multi-document editor (lesson 158)

`CodeEditorApp` is a pure **MVI** app (see `ui-architecture-guideline.md`), the reference
for complex screens. Four pieces, mirroring the Schneider `Config*` trio:

```java
EditorStore store = new EditorStore();                 // Store<EditorState, EditorIntent>
store.dispatch(new EditorIntent.OpenFile(0));          // intents flow up
// pure view: state flows down, every interaction dispatches an intent
El root = EditorView.render(store.state().get(), store, W, H, store.files());
```

- **`EditorState`** — immutable snapshot + `Builder` (`toBuilder()`/`build()`), unmodifiable
  `docs` list; carries open docs, active tab, `openMenu`, activity, toggles, and per-doc
  cursor/scroll projections. No `equals` override → each dispatch's new instance notifies
  `State.set` (which dedupes by `Objects.equals`), so **no manual revision bump** (Rule 4).
- **`EditorIntent`** — typed Java 11 hierarchy (`OpenFile`, `ActivateTab`, `CloseTab`, `Key`,
  `SetCursor`, `ToggleMenu`, `MenuAction`, `SetActivity`, `Toggle*`, `Undo`/`Redo`, …).
- **`EditorStore`** — private `State` cell, exposes `ReadState`, single `dispatch` reducer
  owns all invariants + cross-cutting policies (editing/navigation dismiss the open menu).
  The performant `EditorModel` buffers + `RichEditController` scroll handles are domain
  objects owned here; the snapshot carries their observable projections.
- **`EditorView`** — pure `render(state, dispatch, W, H, files)`: zero `State.set`, zero I/O.
  Functional drop-down menus, multi-tab bar (activate + close ×), activity-bar switching,
  window controls and status-bar toggles all dispatch named intents.

Multi-document: opening explorer files accumulates tabs; `ActivateTab`/`CloseTab` manage
them; the active doc drives the editor, title bar and status-bar language. Shared monospace
`FONT_METRICS` are applied to every doc via `store.setFontMetrics(...)`. The reducer is
covered by pure JUnit contracts (`EditorStoreTest`, no native library).

### 8.13 Functional menus, Save, Go to Line, panels (lesson 159)

Every title-bar menu now performs real work:

- **Save** goes through a `FileOps` side-effect port (Rule 5): `interface FileOps { void
  save(String name, String content); }`, injected into `EditorStore` (default
  `InMemoryFileOps`). The reducer never touches the filesystem; a real app supplies a
  disk/remote implementation. Saving shows a transient status **toast** (`Saved <name>`)
  that editing/navigation clears.
- **Go to Line** is a pure-MVI numeric-keypad modal — *not* an LVGL textarea, because
  reading textarea text back into Java would require a forbidden C→Java upcall. Intents
  `GotoLineInput("0".."9"|"back")`, `GotoLineConfirm`, `DismissDialog`; confirm parses and
  clamps the line, moves the cursor and scrolls.
- **About** modal and **Run/Terminal** bottom panels (`bottomPanel` = `"output"`/
  `"terminal"`, `panelText`). Run renders simulated per-language build/run output; the
  panel docks above the status bar and shrinks the editor viewport. `TogglePanel` or the
  menu toggles it; a close × dismisses.

Modals use a `modalShell`: a full-screen transparent container holding a dim backdrop
button (click dismisses) plus the centered dialog as a later sibling (renders on top).
Centered text uses a full-width wrapper box + `align(CENTER)` (lesson 157). Avoid
non-Montserrat glyphs (use `Del`, ASCII `-`) to prevent tofu.

### 8.14 Cross-line block comments + editor internals (lessons 162–163)

**Cross-line block comments (162).** `SyntaxHighlighter` gained a stateful contract:
`Highlighted highlightStateful(String line, int carryIn)` returning the spans plus a carry
state (`0` normal, `1` inside an unterminated block comment). `KeywordHighlighter` (Java/C++
`/* */`) and `HtmlHighlighter` (`<!-- -->`) carry the state across lines; the model feeds each
line's carry into the next. `EditorModel` keeps a `carryFrontier` and re-tokenizes only lines
whose text or carry-in changed, so editing inside a block propagates forward efficiently.
`highlight(line)` still works (delegates with carry 0).

**Editor internals (163).** `RichEditController` flags drive three VSCode-style touches:
- `showCurrentLine` — a translucent white band over the cursor line (`currentLineOpa`),
  `clickable(false)` so taps pass through; repositions on scroll.
- `gutterActive` — the cursor's line number is drawn brighter (the VSCode app uses white).
- `showMinimap` / `minimapWidth` — a right-side document overview of sampled colored line
  blocks (pitch capped at 3px) plus a translucent viewport slider; clicking it jumps to that
  line. The text area shrinks by `minimapWidth` to make room.

```java
ctl.showCurrentLine = true;
ctl.gutterActive = 0xFFFFFFFF;
ctl.showMinimap = true; ctl.minimapWidth = 64;
```

### 8.15 Fluent UI 2 CodeEditorApp: Dark/Light dual theme & full RichEdit showcase (lesson 164)

`CodeEditorApp` (`java/src/demo/code-editor`) is now a modular Fluent UI 2 (Windows 11 Dark
& Light Mode) MVI reference app:

- **Dual theme (`FluentTokens` + `SyntaxPalette`)**: `ToggleTheme` switches UI surfaces
  (`#202020/#1C1C1C/#2B2B2B` Dark vs `#F3F3F3/#FFFFFF/#F9F9F9` Light), swaps `EditorModel`'s
  `SyntaxHighlighter` between `DarkPlus` and `LightPlus` via `EditorModel.setHighlighter(...)`,
  updates every `RichEditController` palette, and calls `StateStore.setTheme(...)`.
- **JAR-portable fonts**: `FluentTokens.initFonts()` extracts `MapleMono-*`, `Lato-Regular`,
  `Ubuntu-Medium`, `fa-solid-900`, and `NotoSansSC-subset` from `/assets/fonts/` inside the
  standalone fat-JAR so `java -jar dist/demos/CodeEditorApp.jar` runs from any directory.
- **Full RichEdit capabilities**: multi-document tabs with dirty-dot tracking, side-by-side
  Split Right dual `RichEditView` panes, Command Palette (`>` commands + fuzzy file open),
  Find & Replace (`Aa`/`ab`/`.*` regex + match highlights), IntelliSense completion popup +
  side Documentation card (triggered on `.` or toolbar), Status Bar Flyouts (Git branch,
  Spaces/Tabs, Encoding, Language Mode live re-highlight, Read-only amber lock popover, Font
  size zoom `12–20px`), and `LargeBenchmark.java` (2000 lines) for hybrid lazy virtualization.

## GfxBench — standalone render benchmark (`java/src/benchmark`)

A third app category parallel to `demo`/`examples`: `java/src/benchmark/gfx-bench`
(`io.lvjb.benchmark.GfxBench`), compiled to `build/benchmark-classes` by
`tools/run-java-tests.sh`, gated by `tools/run-benchmark.sh` (`BENCH_SELFTEST=1` →
`BENCHMARK OK`, also wired into `tools/run-examples.sh`). It compares draw backends
(SW+ThorVG `build/cm` vs NanoVG `build/cm-nv`, `-DLVJB_HEADLESS_NANOVG=ON`) feature-by-
feature (grad/pattern/transform/text/shadow/mixed) under per-frame rotation+scale animation
with no fps cap; native `LVJB_PERF=N` reports `lv_timer_handler` ms. The submit loop uses
backpressure (wait+retry on `applyBatch -1` queue-full) so high-res scenes don't crash.
Pure config logic is unit-tested (`GfxBenchConfigTest`). Findings + source-level root cause
(canvas GPU→CPU **row-by-row `glReadPixels`** readback dominates canvas scenes; per-shape GL
state overhead hurts op-heavy scenes; GPU wins only pixel-bound gradient/shadow) are in
`docs/benchmark-nanovg-vs-sw.md`. Binding limit: heavy scenes cap ~900 objects (16 MiB pool
/ `BATCH_QUEUE_CAP`).

## Running the Java demos on the ThorVG GL path

The Java layer is backend-agnostic: switching a demo from SW to GPU hardware
acceleration is **only** a matter of pointing `-Djava.library.path` at a differently
configured native build. No demo source changes.

| Build tree | Port | Draw unit |
|---|---|---|
| `build/cm` | headless | SW (pixel goldens, Java tests, examples) |
| `build/cm-sdl-sw` | SDL2 / X11 | SW (visual SW baseline) |
| `build/cm-gl` | headless | ThorVG GL (Adreno; cross-path pixel diffs) |
| `build/cm-tgui` | Termux:GUI | ThorVG GL (on-device interactive) |
| `build/win-sdl-egl` | SDL2 + ANGLE (Win64) | ThorVG GL (GLES 3.0 over Direct3D 11) |

Configure with `-DLVJB_PORT=<headless|sdl|sdl_egl|tgui> -DLVJB_DRAW_THORVG_GL=ON`.

### Windows SDL2 + ANGLE (GLES 3.0) build & run

Prerequisites on Windows x64: Visual Studio 2022 (MSVC x64 + Ninja), CMake, Python 3 with
`meson` (`pip install --user meson`), and JDK 11. Prebuilt SDL2 (`2.32.10` VC x64) and ANGLE
(`libEGL.dll` + `libGLESv2.dll` + Khronos headers) are auto-fetched by CMake (or reused from
`build/deps/sdl2/SDL2-2.32.10` and `build/deps/angle/angle-x64`, or overridden via
`-DLVJB_WIN_SDL2_DIR=... -DLVJB_WIN_ANGLE_DIR=...`).

```powershell
cmake --preset win-sdl-egl
cmake --build --preset win-sdl-egl-release --parallel

# C smoke test (dumps an 800x480 PPM when SEGL_DUMP is set)
.\build\win-sdl-egl\Release\sdl_egl_smoke.exe 2000

# Any Java demo (zero demo code changes; put build\win-sdl-egl on PATH for dependent DLLs)
$env:PATH = "$PWD\build\win-sdl-egl;$env:PATH"
java "-Djava.library.path=build\win-sdl-egl" -cp "build\classes;build\demo-classes" io.lvjb.demo.WidgetsDemo
```

On-device interactive run (native SurfaceView resolution, FPS overlay on):

```bash
export LD_LIBRARY_PATH="$PWD/build/cm-tgui:$PWD/build/cm-tgui/thorvg-gl-install/lib:/system/lib64:/vendor/lib64:/vendor/lib64/egl:$PREFIX/lib"
export LD_PRELOAD="$PREFIX/lib/libc++_shared.so"
LVJB_FPS=60 java -Dlvjb.demo.width=2244 -Dlvjb.demo.height=945 \
  -Djava.library.path=build/cm-tgui -cp build/classes:build/demo-classes \
  io.lvjb.demo.Win11PaintApp
```

Cross-path pixel gate (drives the real Paint draw lambdas on both ports):
`bash tools/run-paint-probe.sh`.

**Before touching `native/src/draw/lv_draw_thorvg_gl.c`, read
`docs/thorvg-gl-integration-lessons.md`** — it records every integration defect
found so far with its root cause, including the ones that look like application
bugs but are renderer bugs (erased toolbars, vanished rotated text, gradient
seams, blank first frame).

Two measurement rules that repeatedly mattered: compare at **native resolution**
(downscaled text looks broken when it is fine), and **stop any interactive GPU app
before running the headless GL tests** — a live app holding the Adreno EGL context
makes them fail intermittently.