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
    El.box().key("rpm").scope(() ->                  // own tracking scope
        El.label().text(rpm.get() + " RPM")));
```

Rules:
- States read INSIDE the supplier dirty only that scope; the root
  render counter does not move. Delivery is at the frame boundary,
  same as everything else — one frame(), one batch.
- The supplier is a render function: no state mutation inside.
- A root re-render re-runs the scope too (the supplier lambda may
  capture new locals) — isolation is one-way, inner dirt stays inner.
- The placeholder El never mounts a node; the produced subtree roots
  directly under the same parent. Keyed shuffle, refs and canvas
  lookups all work through the boundary.
- El builders are copy-on-share: chaining is allocation-free until an
  El is handed to children()/applyIf; after that, builder calls copy.
  Semantics are the old immutable ones — reuse of a shared El is safe.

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