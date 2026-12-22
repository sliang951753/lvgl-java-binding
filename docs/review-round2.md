# External review round 2 (S1/S2/S3 + Shop fix era) — verified & shipped

Every claim re-checked against source before fixing (reviewer line numbers
were accurate this round). Verdicts + resolution:

## Design suggestions

### D1. StyleSlot vs StateStore double state — CONFIRMED, FIXED
`StyleSlot.current/set()/get()` duplicated what StateStore tracks in
sentStyles/pendingStyles. Two silent traps: `slot.set(s)` without
`store.setStyle` never reaches the wire; `store.setStyle(slot, s)` left
`slot.get()` stale/null. **Fix**: StyleSlot is now a PURE ID HANDLE
(current/set/get deleted); `StateStore.setStyle(slot)` convenience
overload deleted with it. Single source of truth: `setStyle(slot, style)`.
All call sites audited — only SharedStyleTest used the old API (updated).

### D2. Theme as side effect in Supplier<El> / ThemeScope context — VALID, DEFERRED
WidgetsDemo's render lambda calls `store.setTheme` + `declareStyles`.
Idempotent-by-value makes this SAFE today (re-declaring costs nothing),
but it leaks StateStore into declarations and blocks local dark regions.
Token-object + Host-managed ThemeScope (CompositionLocal-like) is a real
API addition — own batch, after DRAW_TASK_ADDED. Not silently dropped.

## Implementation bugs (all P1 CONFIRMED, all FIXED)

### B1. 63-style guard used STALE bs->count — CONFIRMED
`lvjb_style_sheet.c` add-loop compared the pre-bind count: 63→1
replacement unbound all 63 then FAILED (LVGL cleared, table stale);
n>63 on a fresh node slipped through. **Fix**: up-front
`if (n > 63 || len != 4 + n*8) return false;` — also closes the
unchecked-trailing-bytes hole. Asserted in test_styles_ordered_cascade.

### B2. PROP_STYLES set-diff violated the ordered contract — CONFIRMED
Header says FULL ORDERED list; implementation did set-diff + tail append:
[A,B]→[B,A] no-op; [B]→[A,B] appended A ON TOP of B (inverted cascade).
**Fix**: longest-common-prefix keep (transitions survive), suffix
remove + re-add in DECLARATION order. Grounded in measured 9.6.1
semantics: lv_obj_add_style inserts at the FRONT of the normal block
(lv_obj_style.c:137-152) and get_prop_core returns the FIRST match —
most-recently-added wins, so declaration-order adds give "later wins".
(Two wrong models were tried and measured out before landing this one;
see lesson 90.) Follow-through: a rejected STYLES blob now FAILS the
batch (lvjb_core.c) instead of log-and-skip — Java must not believe a
binding C never applied. Other unknown props keep forward-compat skip.

### B3. First-frame commands swallowed — CONFIRMED
collectDiff create branch sent n.props then cleared dirtyProps;
Node.command rides dirtyProps ONLY (command≠state), so mount-frame
`.command(SCROLL_TO/CAL_PICK,…)` vanished. **Fix**: create branch emits
dirtyProps entries not covered by props, AFTER props, before clearing.
ReviewFixesTest.declaredCommandFiresAfterPropsEveryRender now asserts
the mount frame too (its old comment documented the bug as known).

### B4. Same-frame revert left withdrawn changes queued — CONFIRMED
setStyle(A) sent → setStyle(B) pending → setStyle(A) again hit the
sent-equals early return WITHOUT clearing pendingStyles/pendingStyleDels
→ withdrawn B (or even STYLE_DEL) still shipped. setTheme same.
**Fix**: sent-equal early return now withdraws pending state first.
Three new tests: style revert, delete-then-redeclare, theme revert.

## P2 items

- **Node prevIndex/moveSeq/nextMoveSeq dead code — CONFIRMED, DELETED.**
  Leftovers from the pre-ascending-schedule REORDER design; nothing
  reads them since the full-list ascending schedule landed.
- **MAX_PROPS expansion capacity — CONFIRMED, FIXED.** style_slot.props
  was 128 but PAD_ALL/MARGIN_ALL fan out 1→4 (worst case 512 tracked
  props); overflow escaped stale-removal tracking. Now MAX_TRACKED =
  MAX_PROPS*4 everywhere (array, add guard, stale array).
- **State.pendingNotify (U1④)** — reproduced and FIXED in review round 3
  (see below); the "unreproduced" note here is historical.

## Review round 3 addendum — SHIPPED

### B5. STYLES duplicate (style_id, selector) — CONFIRMED, FIXED
LVGL dedups on add, but the binding table kept duplicates: [A,B,A] then
shrink to [A,B] keeps prefix [A,B] and the suffix-removal loop strips A
from the LIVE prefix. Fix: reject duplicates at parse time (C, O(n²),
n≤63) AND in StyleBinding.Builder.add (Java, loud IllegalArgumentException).
Same slot at a DIFFERENT selector stays legal (asserted both sides).

### B6. State.pendingNotify stuck with two canvas scopes — REPRODUCED, FIXED
The round-2 "not reproduced" verdict was wrong — the reviewer's repro
shape works with one adjustment: the assertion must count DRAWS, not
assert a null batch (an unrelated frame may legitimately produce ops;
the bug is the redraw, not the batch). Verified red on the old code
(draws 3 instead of 2), green after. Root cause exactly as reported:
flushPendingTo cleared the single boolean only when NO other scope
dependent remained; two canvases sharing a draw-phase cell each saw
"someone else pending" forever. Fix: `Set<Dependent> pendingScopes`
(LinkedHashSet) — notify adds, flushPendingTo removes exactly its own
target, flushPending drains, removeDependent also clears the pending
mark (an unsubscribed scope must not stay dirty).

## Gates at landing
Round 2: ctest 2/2 (incl. new test_styles_ordered_cascade: reorder, prefix
insert, tail append, shrink, 63→1 replacement, n=64 reject, trailing
byte reject — all assert NO mutation on rejection), Java 229/229
(+3 revert tests, +1 slot-handle rework, mount-command assertions),
examples ALL OK, base-only OK, SDL build clean.
Round 3: ctest 2/2 (+duplicate reject + different-selector legal),
Java 231/231 (+duplicateSlotSelectorRejected,
+twoCanvasesSharingStateMustNotRedrawForever — verified RED on the old
State.java via git stash before landing the fix), examples ALL OK,
base-only OK, SDL build clean.