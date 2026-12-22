# Performance review — embedded-Linux readiness (audit + shipped batch)

External review conclusion: the architecture (1 JNI submit/frame, zero
upcalls, hot path in C, java.base-only) is a good fit for small embedded
Linux boards; the remaining bottlenecks are JVM baseline noise and
Java-side allocation / re-render granularity. This document records the
per-item verification against the code and what shipped.

## Verdict per item (verified before fixing, per house rule)

| # | Claim | Verdict | Action |
|---|-------|---------|--------|
| 1 | El chained builders allocate a Map+El per call | **CONFIRMED** — `withProp` did `new LinkedHashMap<>(props)` + `new El(...)` every call; a 10-prop chain = 10 maps + 10 Els | **SHIPPED**: copy-on-SHARE (below) |
| 2 | Host has root-only render granularity | **CONFIRMED** — one root `Supplier<El>`; any render-phase State change re-ran the whole tree | **SHIPPED**: `El.scope(...)` boundaries (below) |
| 3 | collectDiff/hasPendingChanges scan all nodes (3 passes) | **CONFIRMED** — three `nodes.values()` walks per frame | **SHIPPED**: incremental `dirtyNodes` registry (below) |
| 4 | Canvas pixel memory + bridge malloc churn | PARTLY — Canvas blobs are Java-built display lists, not pixel buffers; the ARGB8888 pixel allocation lives in `lvjb_canvas.c` (C-side, real). RGB565 + grow-only pool = separate C batch | DEFERRED (C-side batch) |
| 5 | RuntimePump polls every 16ms even when idle | CONFIRMED (design: frame boundary IS the scheduler) | DEFERRED — needs a blocking pollEvents (pthread cond/eventfd), C-side batch |

Deployment guidance from the review (kept as reference, not code):
- 64–128MB boards (i.MX6ULL/T113/RV1106): GraalVM Native Image is viable
  with zero rework thanks to java.base-only + no reflection + 4-method
  JNI; target RSS ~15MB. Pair with RGB565 + bounded canvases.
- 256–512MB boards (RK3566/i.MX8M/RPi Zero 2W): jlink runtime (java.base
  only) + `-Xmx32m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`. The C1-only
  flag cuts JIT memory and removes the C2 warm-up CPU spike.
- 1GB+: stock JVM is fine.

## Item 1 — El copy-on-SHARE (shipped)

Public API and semantics unchanged: an El handed to a parent is never
mutated afterwards; render functions stay pure.

Mechanism: every El carries a private `owned` flag. A fresh factory
result is exclusively owned by the builder chain, so `withProp` /
`withHandler` / `key` / `command` mutate IN PLACE (maps lazily upgraded
from the shared empty singletons). The moment an El escapes — passed to
`children(...)` (freezes the kid's whole subtree), `applyIf` (freezes the
receiver before fn runs) — it is frozen; any later builder call copies
first (`mut()`).

Allocation profile: a 10-prop chain went from 10 maps + 10 Els to
1 El + 1 map. A 150-node page re-render drops ~80%+ of its temporary
maps. Frozen-branch derivation (`base.text(...)` after sharing) still
copies, exactly as the old copy-on-write did.

Pitfall found while implementing: freezing must be RECURSIVE
(`freezeTree`), or a grandchild stays mutable through a stale chain tip
after its parent was shared. Also `key` had to stay public (demo reads
it); it is builder-set now, documented read-only outside El.

## Item 2 — El.scope local sub-rendering (shipped)

`El.box().scope(() -> subtree)` marks a recomposition boundary
(Compose RecompositionScope shape, simplified):

- The placeholder never mounts a node. Host keeps a scope SHELL Entry
  (`node == null`, `child` = produced subtree root, `scopeParent` =
  runtime parent). Wire tree shape is unchanged — the produced subtree
  roots directly under the same parent.
- The supplier runs in its OWN tracking scope (`State.track`), so cells
  it reads dirty ONLY the shell (`scopeDirty` set), delivered at the
  frame boundary next to render/canvas dirt. A 20Hz gauge tick re-runs
  one supplier + one local reconcile; the root render counter does not
  move.
- Parent reconcile swaps the placeholder El (a NEW supplier lambda may
  capture new render locals) and re-runs the scope — same rule as C4b
  canvas lambdas. Isolation is one-way: inner dirt stays inner; outer
  re-runs rebuild inner suppliers.
- Reconcile integration: `slotMatches` treats shells as a distinct slot
  kind (placeholder type is meaningless); keyed shuffle moves the
  shell's `topNode()` (produced root); type change inside a scope
  remounts the child in place (REORDER keeps its sibling slot);
  find/findKey/canvas walks descend through `child`; exit-animation
  deferral skips shells (no node to fade).
- Read-set shrink safety: the shell's invalidator doubles as the scope
  marker; `runScope` re-collects subscriptions via removeDependent,
  which clears `pendingScopes` (round-3 machinery) — a scope that stops
  reading a cell can never be re-dirtied by it. Regression test:
  `scopeShrinkingReadsMustNotRedrawForever`.

Dogfood: WidgetsDemo's live Mbps readout (`g3-val`) is now a scope.
Selftest gate: a lone `mbps` tick must produce root renders +0, scope
renders +1 (asserted in DEMO_SELFTEST; printed as `PERF scope gate OK`).

## Item 3 — incremental dirty registry (shipped)

`Node.markDirty()` registers into `StateStore.dirtyNodes`
(LinkedHashSet) on every dirty-flag path: set/command/setEvents/
reparent/reorder/create. `hasPendingChanges` and all three collectDiff
passes iterate the registry — O(dirty), not O(nodes).

Byte-exactness preserved (the wire contract is pinned by tests):
- creates: first-dirty order == id order (ids monotonic, create()
  registers immediately) — parent-first holds without a sort;
- structural + update passes: sort the (small) candidate lists by id,
  reproducing the old full-scan emission order exactly. Test:
  `updateOrderIsIdOrderRegardlessOfDirtyOrder` dirties nodes in REVERSE
  id order and asserts ascending UPDATE ids on the wire.
- `syncFromNative` withdraws a pending write; registry membership may
  linger but flags are re-checked per node (empty visit = no-op).
- deletes elide never-sent nodes from the registry too.

## Gates

- ctest 2/2 (C untouched this batch)
- Java 246/246 (was 231; +15 PerfReviewTest)
- examples ALL OK; WidgetsDemo selftest 1280×720 + 480×640, S3 re-skin
  still 4 ops, PERF scope gate OK
- base-only OK; SDL smoke OK (window + input round-trip)

## Deferred (own batches, C-side)

- Item 4: RGB565 canvas option + grow-only blob pool in lvjb_bridge.c.
- Item 5: blocking pollEvents (cond/eventfd) for ~0% idle CPU.
- GraalVM Native Image smoke (needs a Graal toolchain; the code is
  already reflection-free so it should be a config-only exercise).