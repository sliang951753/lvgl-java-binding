# Plan: A1' — Declarative Animation (state-driven)

Status: **DONE** (props 121–124, event bits 12–13, REC_ANIM=6).
Philosophy review preceded implementation: the naive "ANIM descriptor +
start command" design was REJECTED as disguised RPC. The shipped design
follows Compose `animate*AsState` / CSS transitions + @keyframes:
**animation is either a convergence policy on a target, or content plus
playback state — never a command.**

## 1. Why not "play animation" commands

State-driven invariant: UI = f(state); the Java store is the single
source of truth; diffs converge the screen to the declared state.
A "start anim from A to B" instruction breaks this three ways:

1. No steady-state semantics — replaying a batch re-triggers; content
   dedup (`Node.set`) swallows restarts (the ANIM_START nonce hack on
   prop 98 was the symptom).
2. Split truth — mid-flight the store says X=100 while the screen shows
   43; reconnect/replay rebuilds inconsistently.
3. Double-write races — a direct `set(X, …)` during an animation needs a
   cancel protocol; complexity lives in semantic patches.

Reference systems surveyed: Jetpack Compose (target-as-state), SwiftUI
(`withAnimation` as a modifier on state transactions), CSS (transition
as a persistent style; @keyframes as content), Flutter (implicit
animations declarative, explicit controllers an acknowledged escape
hatch), Reanimated (shared values live on the UI thread), Elm (tick as
input — rejected: Java GC jitter becomes visible frame drops).

## 2. Wire additions (append-only, v1 unchanged)

| ID | Name | Type | Meaning |
|----|------|------|---------|
| prop 121 | TRANSITION | BLOB | persistent convergence policies (≤8) |
| prop 122 | ANIM_TIMELINE | BLOB | keyframe content (1..32 entries) |
| prop 123 | ANIM_PLAY | I32 | playback STATE: 0 stopped / 1 playing / 2 paused |
| prop 124 | ANIM_SEEK | I32 | scrub position 0..65535 (keeps play state) |
| event bit 12 | ANIM_READY | mask | reached target / timeline end |
| event bit 13 | ANIM_CANCEL | mask | retarget / policy removal / node delete |
| record type 6 | REC_ANIM | ring | payload0 = PropId (0 = whole timeline) |

TYPE_ANIM codes are BINDING-synthetic (READY=1, CANCEL=2). They collide
numerically with LvEventCode.PRESSED/PRESS_LOST, so EventDispatcher keeps
a **separate routing table** (`byNodeAnim`) keyed on recordType.

### TRANSITION blob v1 (LE)
```
ver u8=1 | count u8 | pad u16
count * (prop u16 | curve u8 | pad u8 | dur u32 | delay u32)
```
count=0 clears all policies (cancels in-flight anims). Duplicate props,
non-animatable props, curve>6, wrong length → whole blob rejected;
**live policies are never clobbered by a malformed replacement**
(validate-into-tmp, then swap).

### ANIM_TIMELINE blob v1 (LE)
```
ver u8=1 | flags u8 (bit0 loop) | repeat u16 | delay u32 | count u16 | pad u16
count * (start u32 | prop u16 | curve u8 | pad u8 | from i32 | to i32 | dur u32)
```
repeat = extra cycles when looping; 0xFFFF = infinite. dur must be > 0.
Installing content does NOT play. Rebuilding while playing = CANCEL +
restart from 0.

### Curves (binding ids, stable across LVGL upgrades)
0 linear, 1 ease_in, 2 ease_out, 3 ease_in_out, 4 overshoot, 5 bounce,
6 step.

### Animatable whitelist v1 (16 props)
X, Y, WIDTH, HEIGHT, VALUE (slider/bar/arc/spinbox via widget setter),
BG_COLOR, TEXT_COLOR, BORDER_COLOR, LED_COLOR (ARGB per-channel incl.
alpha), RADIUS, BORDER_WIDTH, PAD_ALL, OPA, IMG_ANGLE, IMG_ZOOM,
BRIGHTNESS. BLOB/STR props are never animatable.

## 3. Semantics (pinned before implementation)

1. **CREATE lands immediately** — transitions apply to UPDATE only
   ("from where" is undefined at creation).
2. **Retarget** cancels the old anim (CANCEL event) and continues from
   the CURRENT rendered value, not the old target.
3. **Same target re-send is a semantic no-op** — StateStore dedup makes
   this free; no nonce hacks.
4. **Policy + target in ONE UPDATE**: the C applier runs a PRE-PASS that
   installs TRANSITION blobs before applying targets, so Java map
   ordering cannot matter (`Transition.animate()` relies on this).
5. **DELETE/HIDDEN** forgets anims before obj destruction (no dangling
   `var`); timeline driver deleted via its own var first, then
   per-prop transition execs — surgical, never `exec_cb=NULL` blanket.
6. **STOPPED from playing/paused** restores the from-pose explicitly
   (LVGL only poses not-yet-started entries when early_apply is set;
   ours is OFF, see §4). **STOPPED when settled-at-end is a no-op** —
   the end pose is valid state; only SEEK or a new PLAY changes it.
7. **PAUSE** freezes the pose and records progress; **PLAY** resumes
   from the scrub position (seek≠0) or restarts (seek=0).
8. READY/CANCEL flow through the EXISTING SPSC ring, mask-gated,
   polling-only. Zero C→Java upcalls. Anim records bypass echo
   suppression by design (a CANCEL emitted while applying the retarget
   UPDATE is exactly what the listener must see).
9. Flex/grid geometry animation re-layouts every frame — documented
   perf warning, not blocked.

## 4. LVGL 9.6 quirks encountered (see design.md lessons 48–51)

- **Timeline pose clobber**: `lv_anim_timeline_start` early-applies the
  driver through `anim_timeline_set_act_time` BEFORE registering as
  running; entries posed while paused get overwritten by the driver's
  start value. Fix: entries `early_apply=false` + explicit from-pose
  restoration on STOPPED + re-pose after start.
- **Headless tick source**: the bridge render loop never advanced LVGL
  time (SDL port installs SDL_GetTicks; headless installed nothing).
  Bridge now installs a CLOCK_MONOTONIC source when the port hasn't,
  and RESTORES the previous callback on stop (unit tests mix wall-clock
  bridge runs with manual lv_tick_inc pumps).
- **Ring clamp ordering**: `n > max` must clamp BEFORE the overflow
  branch, else `take = n > max-1 ? …` can run with unclamped n.
- **EventRecord.decode** now reads ABSOLUTE offsets (never touches
  buffer position). Callers fabricating multi-record buffers must
  `position(i*32)` per record — records are 32B (28B data + 4B pad);
  relative puts only advance 28B and drift by 4B per record.
- **Quantised-progress completion trap (lesson 52)**: the poller must
  NOT require `get_progress() == 0xFFFF` to settle — lv_map integer
  division + anim_timer deleting the driver on the first overshooting
  tick means the exact-end sample is routinely missed under wall-clock
  scheduling (deterministic anim_pump grids hid it). Completion keys on
  `lv_anim_get(tl, NULL) == NULL` and settles ALL unfired tracks there;
  approximate-progress per-track READY is only valid mid-flight
  (end_time < playtime).

## 5. Timers: deliberately NOT exposed

`lv_timer`/`lv_async` need C callbacks. The Java side already owns the
drive loop (`RuntimePump.tick()`); periodic work belongs in a Java
scheduler mutating state — zero wire changes, zero upcalls. Only tasks
that genuinely need LVGL-thread context would justify a C-side timer
with event-ring feedback; none exist today.

## 6. Tests & examples

- C: `test_anim` (7 groups: policy pre-pass, mid-flight retarget,
  dedup, color alpha, slider VALUE, malformed-blob isolation, explicit
  clear) + `test_anim_timeline` (play/pause/seek/stop/settled-idempotent,
  rebuild-cancel, delete-mid-play) + `test_anim_timeline_wallclock`
  (completion under the REAL bridge thread — regression for lesson 52)
  + ring empty-sticky regression.
- Java: `TransitionTest` (12): blob byte layouts, validation, dedup
  semantics, play/seek I32 encoding, TYPE_ANIM routing isolation.
- Examples: `TransitionExample` (4 curves, retarget, color incl. alpha,
  slider), `AnimTimelineExample` (staggered entrance, pause/seek,
  infinite pulse, delete-mid-play). Both registered in run-examples.sh.

## 7. Deferred

- ANIM_TIMELINE reverse playback, per-entry repeat (wire has room in
  flags; append-only when needed).
- Screen-load animations (A2 batch, reuses curve ids).
- Scroll/group/theme (A2/A3 batches).