# External review audit (Gemini, 2026-12) — verified against source

Every claim checked against the actual tree (HEAD cfc88e8). Verdicts:
CONFIRMED / REAL-BUT-MISDIAGNOSED / FALSE / VALID-DIRECTION.

## P0 claims (C concurrency / memory)

### 1. SPSC ring — PARTLY CONFIRMED (real, latent)
- **Producer writes TAIL on coalescible overflow** (`lvjb_event_ring.c:48`):
  CONFIRMED contract violation. Dormant: `lvjb_events.c:130` always passes
  `coalescible=false`. Becomes live the moment continuous events are added.
  Fix direction: drop-NEWEST on full (producer never touches tail), or a
  producer-owned drop counter. Keep sticky OVERFLOW semantics.
- **`overflow_sticky` plain bool written by both threads**: CONFIRMED UB.
  Producer sets true (push), consumer sets false (pop). → `_Atomic bool`.
- **`seq_counter` consumer read races producer `++`** (pop:75): CONFIRMED
  (informational field, but still UB). → `_Atomic uint32_t`.
- **Strict-aliasing cast `*(atomic_uint*)&plain_uint32`** (HEAD/TAIL macros):
  CONFIRMED UB pedantically; works on clang/aarch64 in practice. Declare
  head/tail `_Atomic uint32_t` in the struct, delete the overlay macros.
- Gemini missed: `lvjb_ring_init` memsets atomics — fine only pre-threads.

### 2. `lvjb_registry_deinit` UAF — CONFIRMED (real, crash-class)
`registry.c:61-68` deletes objects in HASH order. Deleting a parent first
cascades the subtree; later slots hold dangling `obj` → `lv_obj_delete`
UAF. Also never calls `g_on_remove` → anim/vector/canvas/font side-table
leaks across stop/start. **Contrast**: the normal `lvjb_registry_remove`
path (registry.c:123-151) already does descendant-scan + on_remove +
tombstone correctly — deinit just never reused it.
Fix: iterate ids, call `lvjb_registry_remove(id, true)` (skips already-
deleted descendants naturally), then free table. Add a C regression:
parent+child registered, deinit, restart, no crash/leak (ASan unavailable
on Termux; use side-table counters + restart loop).

### 3. bridge volatile / init race — CONFIRMED (real, moderate)
- `volatile bool g_running/g_stop_req` (bridge.c:39-40): not C11 atomics;
  no ordering guarantees. → `_Atomic bool` (cheap, correct).
- `bridge_start` returns 0 before `port->init` runs on the render thread;
  init failure invisible to Java (thread just exits). CONFIRMED.
  Fix: semaphore/condvar handshake — start waits for init result.
- "apply inside g_q_mutex blocks submitter": TRUE but **documented,
  intentional** (bridge.c:18-21,77: slot lifetime trivial, bounded work).
  Moving apply outside the mutex requires per-slot ownership transfer;
  do it together with dynamic batch buffers (P1-1), not before.

## P1 claims (function / contract)

### 1. 64KB batch cap — CONFIRMED (real, user-visible)
`BatchWriter.ensure()` grows unboundedly; `BATCH_MAX_LEN 65536`
(bridge.c:24) rejects bigger → Java `IllegalStateException(-1)`.
Large TTF/PNG jar assets already ride this path. Fix: heap-allocated
queue slots (malloc per submit, free after apply), sane upper bound
(e.g. 16MB), apply outside the queue mutex via ownership transfer.

### 2. Event unsubscribe removes wrong callback — REAL BUG, WRONG MECHANISM
Gemini says "removes first match". Actual LVGL 9.6.1
`lv_obj_remove_event_cb_with_user_data` (lv_obj_event.c:169-188) removes
**ALL** dsc matching cb+user_data. Since every subscription uses the same
`trampoline` + `user_data=NULL`, unsubscribing ONE bit drops **every**
event callback on the object while `s->mask` still claims the rest.
Worse than reported. Dormant only because `Node.enableEvents` is
OR-only (no unsubscribe path exists yet).
Fix: one trampoline registration per object (filter=LvEventCode ALL),
mask filtering inside the trampoline via `sub_find`; sync only updates
the mask. Removes the whole add/remove-per-bit dance; also cuts LVGL
event-list churn. Add `Node.setEvents(mask)` (replace semantics;
superset of enable/disable) + C regression: subscribe 2 bits, drop 1,
other still fires.

### 3. EventDispatcher listener leak — CONFIRMED (real)
No `off()`/`removeNode()`; `StateStore.delete` doesn't notify dispatcher;
`byNode`/`byNodeAnim` hold listeners (and captured closures) forever.
Fix: `off(nodeId, mask, listener)` + `forgetNode(nodeId)`; wire
forgetNode into the reconciler/StateStore delete path (or document the
app contract until the ui layer lands). Java regression test.

### 4. Node edge cases — MIXED
- **create+delete same frame**: CONFIRMED minor. No CREATE emitted but a
  DELETE goes on the wire; C `op_delete` looks up registry, finds nothing,
  returns 0 — harmless today, wasted bytes + semantic noise. Fix in
  `markSubtreeDeleted`: if `n.created`, drop from `nodes` without
  enqueueing (children likewise).
- **reparent(null,-1) → 65535**: REAL BUT MISDIAGNOSED. 65535 ≥ child
  count → `lv_obj_move_to_index` no-ops (lv_obj_tree.c:224), which for
  "append" is coincidentally the desired outcome (set_parent already
  appended). No corruption. Still worth fixing for clarity: pass
  `(int32_t)(int16_t)index` in C so -1 means LVGL's last. Also note
  `Node.reparent(null, i>0)` silently ignores i — document or clamp.
- **Color VT_U32 hardcoded prop list** (BatchWriter:98-102): CONFIRMED
  fragility, 9 ids today. Fix: keep `Color` object in props map, encode
  VT_U32 from the value type, delete the id list. (Wire bytes unchanged
  — pure encoder refactor; byte-level tests must stay green.)
- **opCount > 0xFFFF unchecked in finish()**: CONFIRMED trivial; add
  `IllegalStateException` guard (props count already guarded).

## P2 claims (performance / scale)

1. **Double direct-buffer alloc per frame**: CONFIRMED
   (StateStore:64 new 64KB writer + RuntimePump.submit exact copy).
   Fix without breaking the 4-method JNI surface: keep signature
   `applyBatch(ByteBuffer)`, but reuse ONE persistent direct buffer in
   RuntimePump, copy into it, `limit(len)` — JNI reads GetDirectBufferCapacity?
   NO — check NativeBridge.c: it uses remaining (position/limit invisible
   to JNI per RuntimePump comment). Actual fix: JNI already receives
   capacity-sized exact buffer; add length via `buf.limit()` is invisible.
   → Either (a) grow-only reusable exact buffer with a trailing length
   header field (wire header has reserved u32 at offset 12 — could carry
   byte length; append-only-compatible since C ignores it today), or
   (b) accept Gemini's `applyBatch(ByteBuffer,int)` signature change —
   it does NOT add a 5th method, only changes one signature. (b) is
   cleaner; "4 JNI methods" invariant preserved. BatchWriter itself can
   also become reusable (reset instead of realloc).
2. **`lvjb_registry_id_of` O(N) × 10 in on_registry_remove** (core.c:381-395):
   CONFIRMED. Also called per-prop in apply_generic_prop paths. Fix:
   `g_on_remove(uint32_t id, lv_obj_t*)` signature (registry knows the id
   at every call site), thread id through op_update. Cheap, mechanical.
3. **Static caps** (SUB_CAP 128, DL_CACHE 32, ANIM 64, CANVAS 16, GRID 32,
   FONT_BIND 128): CONFIRMED as scale ceilings with silent/logged failure.
   Valid direction, NOT urgent; dynamic growth or per-node extension
   slot is a design decision (defer to a dedicated batch; document caps
   in README meanwhile). Registry itself already grows dynamically.

## Documentation drift — ALL CONFIRMED (cheap fixes)
- README:32,34 `cmake/`, `examples/` dirs don't exist → fix tree listing.
- README:59 "14 classes / 203 constants" vs codegen allowlist now 27 → update.
- design.md:49-50 "single direct ByteBuffer reused" → false today (P2-1).
- design.md:58 "lock-free queue" → actually mutex (intentional) → sync doc.
- design.md:70-71 per-node version idempotence → `(void)seq` (core.c:423);
   no versioning exists. Either implement or (preferred) delete the claim:
   single-producer FIFO queue already guarantees order; replay idempotence
   comes from StateStore dedup, not wire seq. Document that honestly.
- CMakeLists:74-75 (+test target ~138) `${lvgl_SOURCE_DIR}/src` include:
   comment cites D1 private-header usage, but lesson 35 removed all
   *_private.h includes (verified: zero in src/ and test/). lvjb_clip.h
   uses only public lv_draw.h. → remove include dirs, let the compiler
   enforce the red line. MUST rebuild both trees + full ctest to prove.
- design.md:308 lesson 25 formatting (`agree.25.`) → newline fix.
- design-widget-extension.md plans (io.lvjb.widgets facade, widgets.md,
   check-wire-stability) not landed: TRUE, already tracked as deferred.

## Strategic claim: "declarative layer missing" — VALID DIRECTION
Accurate framing: current runtime = react-dom/Applier equivalent;
examples are imperative retained-mode. A pure-Java `io.lvjb.ui` layer
(State<T> + immutable element tree + keyed reconciler over StateStore)
needs zero C changes and is the actual "Compose/SwiftUI experience".
This is a NEW milestone (call it **U1**), larger than A3. Sequencing
decision for the user:
  option 1: hardening batch (H1) → A3a/A3b → U1
  option 2: H1 → U1 (declarative UX first) → A3a/A3b on top of U1
Note: A3's THEME/GROUP props are orthogonal to U1 (wire-level either way);
U1's reconciler benefits from EventDispatcher.forgetNode + setEvents
being fixed first (both in H1).

## Proposed H1 hardening batch — SHIPPED (all items below landed)
C: ring atomics + drop-newest, registry_deinit reuse remove path,
   bridge _Atomic + init handshake, events single-trampoline redesign,
   reparent index sign fix, on_registry_remove(id) threading,
   dynamic batch slots + apply-outside-mutex + cap raise (16 MiB).
Java: JNI applyBatch(ByteBuffer,int) + reusable buffers, Color-as-value
   encoding, setEvents, EventDispatcher.off/forgetNode + delete hook,
   create+delete same-frame elision, opCount guard.
Build/docs: src include dirs removed (compiler-enforced red line),
   README/design drift fixed, lessons 53–57 appended.
Tests: C deinit-restart / unsubscribe / big-batch (200 KiB) / ring
   drop-newest regressions; Java HardeningTest (8); full suite
   ctest 2/2, Java 145/145, examples 23/23, SDL smoke both tracks.
Deferred (own batches): static-cap growth, U1 declarative layer, A3a/A3b.