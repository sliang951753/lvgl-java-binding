# Plan: A3 — Group & Theme (state-driven philosophy review)

Status: **REVIEW** (design pinned here before any implementation, per A1′ precedent).
Scope decision after review: **A3a theme + shared styles**, **A3b input group**.
Naive "theme commands / focus RPC" designs REJECTED below.

## 0. Progress

- **S2 theme control — DONE** (`OP_THEME_SET` = op 6, append-only). Pulled
  ahead of S1 because W5d pixel-parity work proved the uncontrollable
  auto-theme was the root of every remaining delta. One 12-byte op
  re-bakes palette + dark + base font and refreshes all existing nodes
  via `lv_obj_report_style_change(NULL)`; zero per-node ops. Emitted
  frame-first, idempotent by value. Gates: `test_theme_set`,
  `StateStoreTest.themeSetEmittedFirstAndIdempotentByValue`.
- **S1 shared styles — DONE** (`OP_STYLE_DEF`=7, `OP_STYLE_DEL`=8,
  `PROP_STYLES`=149; `native/src/core/lvjb_style_sheet.c`, Java `Style` /
  `StyleSlot` / `StyleBinding` / `El.style(...)`). Measured: 20 cards sharing
  2 slots re-skin in **2 ops** with zero per-node UPDATEs
  (`SharedStyleExample`). Gates: `test_shared_styles` (driven by
  Java-written fixtures), `SharedStyleTest` (8 cases).
  Review of the proposed design found three corrections, all source-verified
  and all implemented:
  1. *create-or-replace via `lv_style_reset` is UAF-prone* —
     `remove_style_core` (`lv_obj_style.c:1659`) resets+frees anything it
     deems local. Overwrite in place with `lv_style_set_prop` instead;
     never reset a live shared style.
  2. *full re-bind of `PROP_STYLES` kills transitions* —
     `lv_obj_add_style` calls `remove_trans_styles` (`:130`) and
     `lv_obj_remove_style` (`:133`) first. Diff by (style_id, selector)
     and add/remove only the delta.
  3. *the `lv_grad_dsc_t` lifetime worry does not apply* —
     `LV_STYLE_BG_GRAD` has flag 0 and `lv_obj_draw.c:83-88` reads the
     scalar `bg_grad_dir` / `bg_grad_color` / `bg_main_stop` props, never
     the pointer. Reuse existing STYLE_EXT 26–29; no embedded grad, no
     extra lifetime management.
  Also unguarded upstream: `lv_obj_add_style` silently returns past
  `style_cnt == 63` (6-bit field). The sheet must check and report.
- **S3 demo migration — DONE, PIXELS VERIFIED.** `WidgetsDemo` now
  calls `setTheme(primary, RED, false, fontNormal)` and declares 4 shared
  slots (card / page / muted / primary-text). Measured palette switch:
  **4 ops for the whole tree** (1 THEME_SET + 1 STYLE_DEF + 2 chart SERIES
  blobs, which carry colour inside node data and cannot ride a style).
  The FAB's `bgColor(primary)` was duplicate theme work and was deleted.
  Gates green: ctest 2/2, Java 226/226, examples ALL OK, base-only OK,
  selftest at 1280x720 + 480x640.
  Pixel parity re-diffed post-migration via `tools/parity-diff.sh` on a
  dedicated Xvfb (see lessons 88-89): **Profile diff = 0**.
- **Shop list fix (follow-up).** Display came back (restart termux-x11;
  lesson 86 colour-count check). Shop "Top products" rows overlapped
  name/price: the row declared width/height BEFORE STYLE_CLEAR, which
  erased them (they ARE style props) and collapsed the row to ~130px
  content width. Reordered clear-first (C demo order, shop.c:221-222).
  Verified by yellow-row bbox probe: 130px -> 569px wide, prices
  right-aligned, 4 rows visible, no overlap (lesson 87). Card heights
  stay 300px + max-height 300 (PCT(100) experiment reverted — not the
  cause). GRID_CAP probe bump reverted to 32.
- **3-tab parity audit — DONE.** `tools/parity-diff.sh` (Xvfb :2,
  windowmove-to-front + root-crop capture, tab-underline assertion).
  Profile 0 px. Shop delta = lv_rand() chart data (not comparable) +
  6px card height: C uses PCT(100)+max-height 300 (~294px), but the
  binding's PCT height inside a CONTENT track collapses to 0 (cards
  vanish) — real limitation, fixed 300 kept, comment at call site
  (lesson 89). Analytics 20.1% = known DRAW_TASK_ADDED debt (gradient
  area/bar fills, analytics.c:600-680) + horizontal scrollbar. No new
  regressions. Screenshot traps that produced false results are lesson
  88 (stale occluded-window captures faked an "orange ref" and identical
  per-tab diffs).
- **Review round 2 — SHIPPED** (docs/review-round2.md): 4 P1 fixed
  (STYLES stale-count guard → up-front n≤63 + exact-len; set-diff →
  ORDERED prefix-keep cascade, rejected blob fails the batch;
  first-frame commands no longer swallowed by the create pass;
  same-frame setStyle/setTheme revert withdraws pending), StyleSlot
  demoted to pure id handle (single source of truth = StateStore),
  Node prevIndex/moveSeq dead code deleted, MAX_TRACKED = 4*MAX_PROPS
  expansion capacity. Lesson 90 (add_style inserts at FRONT; local
  styles mask shared ones in tests). DEFERRED: ThemeScope/Token
  context (D2, own batch), State.pendingNotify (still unreproduced).
  Gates: ctest 2/2, Java 229/229, examples ALL OK, base-only OK.
- **Review round 3 — SHIPPED** (review-round2.md addendum): STYLES
  duplicate (id,selector) rejected on both sides (C parse + Java
  Builder); State.pendingNotify FINALLY reproduced (two canvases
  sharing a draw-phase cell redraw forever) and fixed — per-consumer
  `Set<Dependent> pendingScopes` replaces the single boolean;
  removeDependent also clears the pending mark. Repro verified RED
  pre-fix. Lesson 91. Gates: ctest 2/2, Java 231/231, examples ALL OK,
  base-only OK. U1④ ledger item CLOSED.
- **Perf review batch — SHIPPED** (docs/review-perf.md): pure-Java
  items 1–3 of the embedded-Linux performance review. El builders are
  copy-on-SHARE (owned flag, recursive freeze on escape; 10-prop chain
  = 1 El + 1 map, was 10+10); `El.scope()` recomposition boundaries
  (shell Entry, own tracking scope, frame-boundary delivery, keyed
  shuffle + canvas walks integrated; dogfooded on the demo Mbps gauge,
  selftest asserts root renders +0 per tick); StateStore collects via
  an incremental dirtyNodes registry, O(dirty) with byte-exact wire
  (id-sorted structural/update passes). Lessons 92–93. DEFERRED to
  C-side batches: RGB565/blob pool (item 4), blocking pollEvents
  (item 5), GraalVM smoke. Gates: ctest 2/2, Java 246/246, examples
  ALL OK (PERF scope gate OK), base-only OK, SDL smoke OK.

## 1. Current-state audit (what exists, what it implies)

Three style layers today, all state-driven already:

| Layer | Mechanism | Scope | Animatable |
|---|---|---|---|
| L0 default theme | `LV_USE_THEME_DEFAULT` fallback=1, auto-attached at display create | all widgets, all states | n/a |
| L1 plain props | BG_COLOR=11 … OPA=17 (core.c) | MAIN + default state | yes (A1′ whitelist) |
| L2 descriptors | BLOB 24–27: BG_GRAD / SHADOW / TEXT_STYLE / STYLE_EXT | part+state selectors | no (BLOB rule) |

Key facts found in code:
- **No `lv_style_t` anywhere**: every style write is a per-node *local* style.
  N widgets × same look = N duplicate descriptors and N local-style lists.
- **Theme is invisible to Java**: colors/dark-mode/base-font are whatever
  LVGL's default theme compiled in. No prop, no init call in our code.
- **STYLE_EXT** covers 15 binding style ids, value types i32/argb only.
  Pointer-valued styles (font, img src) cannot ride it; font is locked to
  the 7 built-in sizes inside TEXT_STYLE. No removal semantics.
- **Group plumbing half-exists**: `EventMask.FOCUSED`(bit6)/`DEFOCUSED`(bit7)
  already flow through the ring; STYLE_EXT can already declare
  `selector(part, STATE_FOCUSED)` styles. But nothing ever SETS the focused
  state: SDL keyboard indev is created (port_sdl.c:43) with **no group
  attached**, so keys go nowhere. Socket without power.
- Single implicit screen (`parent null => lv_screen_active()`), single
  display owned by the port. A2 will add screens; theme design must not
  assume "the one display" in its semantics (it may in v1 wiring).

## 2. Reference systems surveyed

**Theme**
- **Compose MaterialTheme**: theme is *data* (colors/typography/shapes)
  provided at a tree scope; widgets read it; changing the data recomposes
  dependents. No "applyTheme()" call. → theme = a value, convergence on change.
- **SwiftUI**: `.preferredColorScheme`, `.tint`, environment values —
  declarative overrides scoped to a subtree; system animates the change.
- **CSS custom properties**: `--primary` declared on `:root`, inherited;
  change the declaration → everything using `var()` converges. Cascade =
  theme(local override wins). Transitions animate the resolved values.
- **Flutter ThemeData**: immutable value object swapped in the widget tree;
  `ThemeData.lerp` even animates theme changes. Theme copy-with = our blob
  re-send.
- **Qt QPalette / GTK CSS**: palettes are value objects set on widgets,
  propagated; GTK themes are literally CSS. Both confirm: palette-as-state.

**Focus / input group**
- **HTML**: `tabindex` is a *declared attribute*; focus itself is ephemeral
  interaction state owned by the UA (browser), reported via focus/blur
  events. `autofocus` is a *hint*, not a command. The DOM never receives
  "focus(node)" RPCs from application state.
- **Compose**: `focusProperties { next = … }` declares traversal order;
  FocusRequester is the acknowledged imperative escape hatch (like Flutter
  explicit controllers) — we reject the escape hatch for v1.
- **SwiftUI**: `@FocusState` — app owns *which field is focused* as state,
  but system-driven focus (keyboard tab) writes back into the binding.
  Two-way binding = event upstream + state downstream.
- **Elm**: focus moves are user inputs → events → model update → view.
  The model may then declare a focus correction. Exactly our ring model.

Common conclusion: **membership and traversal order are declared state;
the focused index is interaction-owned runtime state reported via events,
with an optional declared *desired* focus that converges idempotently.**
"focus next/prev" as wire ops would be disguised RPC (same three failures
as A1: replay re-triggers, split truth, nonce hacks). Rejected.

## 3. A3a — Theme & shared styles (pinned semantics)

### 3.1 THEME: display-level BLOB prop, idempotent convergence
- New prop `THEME` (BLOB) carried on the **screen-root pseudo-node** or a
  dedicated display node (decision: dedicated node id space is A2 work;
  v1 rides on the root node, documented as display-scoped).
- Blob v1: `ver u8=1 | flags u8 (bit0 dark) | pad u16 | primary argb u32 |
  secondary argb u32 | font_size u8 (built-in id) | pad u8 | pad u16`.
- C: `lv_theme_default_init(disp, primary, secondary, dark, font)` then
  `lv_display_set_theme`. **Same-blob re-send = no-op** (memcmp dedup,
  StateStore already gives us this for free).
- Re-init while widgets exist: LVGL theme applies via `LV_EVENT_STYLE_CHANGED`
  cascade — verify on 9.6.1 whether existing objects refresh (theme attach
  happens in class constructor; may need `lv_obj_report_style_change`).
  This is the #1 implementation risk; test FIRST.
- Theme change is NOT animated in v1 (widgets snap). A1′ transitions on L1
  props still compose on top. Deferred: theme cross-fade.

### 3.2 Shared styles: STYLE_CLASS content + STYLE_USE references
LVGL's `lv_style_t` maps to the CSS-class idea:
- New prop `STYLE_CLASS` (BLOB) on any node: declares a named-by-node-id
  reusable style = STYLE_EXT entry list (same 10B entries, same binding
  id spaces). C allocates one `lv_style_t` per declaring node, owned by
  the registry entry, freed on DELETE **after detaching from all users**.
- New prop `STYLE_USE` (BLOB): ordered list of node ids whose STYLE_CLASS
  to attach (`lv_obj_add_style`), + selector per reference. Order = LVGL
  precedence (later wins), local styles still win over classes — document
  the cascade: **theme < classes (in listed order) < local**.
- Re-send of STYLE_USE = full re-attach (remove all class refs, re-add);
  idempotent because dedup swallows identical blobs.
- Editing a STYLE_CLASS blob mutates the shared `lv_style_t` in place
  (`lv_style_reset` + re-set) then `lv_obj_report_style_change(NULL)` —
  all users converge in one frame. This is the CSS-custom-property win:
  100 buttons, one 60-byte diff to re-skin.
- Dangling refs (STYLE_USE pointing at deleted/no-class node): skip entry,
  log, never crash; deletion order must not matter (registry remove hook
  detaches users first — mirror of grid `lvjb_layout_forget` pattern).
- Wire cost: 2 new prop ids, zero JNI change, zero schema bump.

### 3.3 STYLE_EXT growth (append-only, same batch)
- Extend binding style ids 16+: OUTLINE_WIDTH/OPA/COLOR/PAD, ARC_WIDTH/
  COLOR/OPA, LINE_WIDTH/COLOR/OPA/ROUND, IMAGE_RECOLOR(+OPA), TRANSLATE_X/Y,
  TRANSFORM_ROTATION/SCALE_X/SCALE_Y (i32 units pinned; shipped as SCALE_X/Y, not ZOOM — lesson 132), BG_OPA already=2, MARGIN via
  translate? NO — margin is layout, stays out.
- value_type 3 = pointer-token (font id into FontRegistry, img src node id)
  only where a stable token space already exists; otherwise defer.
- Removal: `value_type 0` = remove local prop for selector
  (`lv_obj_remove_local_style_prop`) — gives EXT true convergence semantics
  (currently entries can only accumulate).

## 4. A3b — Input group (pinned semantics)

### 4.1 GROUP: content BLOB, focus index is NOT stored in Java
- New prop `GROUP` (BLOB) on any node (the "owner", typically screen root):
  `ver u8=1 | flags u8 (bit0 wrap) | pad u16 | count u16 | pad u16 |
  count * node_id u32` — **ordered membership = declared tab order**.
- C: one `lv_group_t` per owner node, registry-owned; members added in
  list order; re-send with different list = full rebuild (remove all,
  re-add), same list = no-op. DELETE of a member auto-removes from group
  (LVGL does this natively on obj delete — verify; else remove hook).
- Encoder/keypad indev binding: port attaches its keyboard indev to the
  **default group** (`lv_group_set_default`); owner sets default when its
  GROUP prop lands. v1 single group is default; multi-group display
  routing deferred to A2 (multi-screen).
- **Focused member is runtime state owned by LVGL**, reported via existing
  FOCUSED/DEFOCUSED event bits (already wired!). Java learns focus from
  the ring, exactly like VALUE_CHANGED for sliders. No new event record.
- New prop `GROUP_FOCUS` (I32) on the owner: *desired* focused member
  (node id; -1 = none). Convergence semantics pinned:
  1. Same value re-send = **no-op** (dedup; never steals focus back).
  2. Value change → `lv_group_focus_obj` once. If user then tabs away,
     the store still says the old desire — that's fine: desire ≠ truth,
     truth flows upstream via events (SwiftUI @FocusState two-way model).
  3. To re-assert after user movement, Java sends a *different* value
     (e.g. -1 then N). No nonce: -1↔N is meaningful state, not a hack.
  4. CREATE with GROUP_FOCUS lands immediately (like A1′ rule 1).
  5. Focused node deleted → LVGL moves focus per its rules; event reports
     the new truth; desire prop unchanged (stale desire is inert).
- Editing mode (encoder enter/leave edit) stays LVGL-internal in v1;
  EDITED state styles already declarable via STYLE_EXT.

### 4.2 What we explicitly do NOT build
- focus_next/prev/enter/leave wire ops — RPC, rejected (§2).
- C-side key remapping tables — SDL indev already emits LVGL keys; Java
  sees KEY events with payload0=key (events.c:122) and can react by state.
- Per-indev Java objects — indevs are port-owned, invisible to Java
  (layering rule §5).

## 5. Test & example plan (hard requirements, per batch rule)

A3a:
- C `test_theme`: init idempotence (memcmp no-op), dark flag flips resolved
  bg on an untouched button, **live re-theme refreshes existing widgets**
  (the §3.1 risk — assert resolved style, not just return codes).
- C `test_style_class`: shared attach/detach, edit-class converges all
  users, delete-class detaches users first, dangling STYLE_USE skipped,
  cascade order theme<class<local, EXT removal value_type 0.
- Java `ThemeTest`/`StyleClassTest`: byte layouts, dedup, validation.
- Example `ThemeExample`: two palettes toggled by a switch (state-driven
  re-skin of a whole form), shared class re-color, focused/pressed styles.
A3b:
- C `test_group`: membership rebuild, wrap flag, focus desire convergence
  (rules 1–5), member-delete focus migration + event truth, default-group
  routing under SDL keyboard (headless: `lv_indev` keypad test driver).
- Java `GroupTest`: blob layout, desire I32 encoding, FOCUSED routing.
- Example `GroupExample`: keypad/arrow-key traversal over a form, desire
  correction button, focused styles via STYLE_EXT (socket finally powered).
- run-examples.sh registrations; README rows; lessons appended.

## 6. Batch split & order

1. **A3a** theme + STYLE_CLASS/STYLE_USE + EXT growth — one commit.
   (Do the live-refresh spike FIRST; if LVGL 9.6.1 cannot refresh existing
   objects cheaply, fall back to document-and-defer theme switching to
   screen reload, and ship classes independently.)
2. **A3b** group — one commit, depends on nothing from A3a but benefits
   from FOCUSED styles in its example.
3. A2 (scroll/screens) after; multi-group/multi-display routing revisited
   there. THEME on root node gets migrated to display node in A2 (wire
   unchanged — same prop, different carrier; document as carrier move).

## 7. Open questions (resolve during A3a spike)
- Does `lv_theme_default_init` on a live display re-apply to existing
  objects in 9.6.1, or only to newly created ones? (drives §3.1 fallback)
- `lv_obj_report_style_change(NULL)` cost on large trees — acceptable for
  a palette switch (rare, user-initiated), measure once.
- STYLE_CLASS blob size cap (entries u16 like EXT) and per-node style
  memory budget under LV_MEM_SIZE=512K.