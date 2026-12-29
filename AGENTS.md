# AGENTS.md — Agent operating contract for lvgl-java-binding

**Read this FIRST before any change.** It exists because batches were once pushed
non-green and a large framework upgrade shipped with zero documentation. These rules
prevent a repeat. Deeper detail lives in `docs/design.md` (numbered lessons),
`docs/usage-manual.md`, `docs/ui-architecture-guideline.md`, and the Hermes skill
`state-driven-ui-bindings`.

## 0. What this project is
Java owns state; LVGL **9.6.1** C renders declarative diff batches. **NOT a 1:1 API
mirror.** See `README.md` + `docs/design.md` §1–§5. GitHub: `sliang951753/lvgl-java-binding`.

## 1. Hard red lines (never violate)
- **Zero C→Java upcalls.** Events reach Java only via `pollEvents`; readback (e.g.
  `getText`) is a Java→C **pull**, never a callback into Java.
- **Tiny JNI surface** (< 10 native methods; currently 5: `applyBatch / pollEvents /
  start / stop / getText`).
- **`java.base` ONLY, `javac --release 11`.** No `java.desktop` / `java.logging` /
  third-party runtime deps. Colors = packed ARGB int (`io.lvjb.runtime.Color`).
  Enforce with `tools/check-base-only.sh`.
- **PUBLIC-API-ONLY LVGL.** No `*_private.h`, no private struct fields. ONE user-granted
  exception: `_clip_area` isolated in `native/include/lvjb/lvjb_clip.h` (9.6 tripwire).
  Audit before draw-code commits: `grep -rn "_private\.h\|_internal(" native/src native/test`.
- **Wire append-only.** Never renumber/reuse `PropId` / `WidgetType` / `EventMask`;
  deletions tombstone. New props append after the current max.
- **Java LVGL data models are codegen-generated** (`tools/codegen`); never hand-write them.
- **Single ByteBuffer diff per frame**, one `applyBatch` JNI call.

## 2. Definition of Done — MANDATORY pre-push gate
A batch is **NOT done until ALL of these pass on THIS host. Never push red.**
```bash
export PATH="$PREFIX/bin:$PATH"
ctest --test-dir build/cm          # C tests (3/3)
bash tools/run-java-tests.sh       # codegen + javac --release 11 + jdeps base-only + JUnit (full scan)
bash tools/run-examples.sh         # every example prints EXAMPLE OK
```
- After **C changes rebuild BOTH** `build/cm` AND `build/cm-sdl` (SDL demos otherwise
  silently run old code).
- Run the **FULL JUnit scan**, not just the test you touched — order-dependent failures
  only appear in the full scan.
- If a gate fails, **FIX it before committing.** Do not commit/push a known failure.

## 3. Batch discipline
- **One commit per batch.** Message states what changed + the gate results.
- **EVERY batch syncs**: code + C asserts / Java tests + a runnable example +
  README / `usage-manual.md` + a numbered `docs/design.md` lesson (+ plan if applicable).
  A feature with no doc update is **incomplete** — this is exactly how the framework
  upgrade shipped undocumented.
- After commit: `git push`, then `git fetch` + **read back `HEAD == origin/main`** via
  `git log`. Report the real hash, never a guessed one.
- Clean up probes / screenshots / temp debug and kill stale demo JVMs (EXACT pid) before commit.

## 4. Verify before fix; never mask assertions
- **Reproduce the failure yourself first** (isolate-rerun); classify the root cause.
- **Do NOT weaken/delete an assertion** to make a test pass. Fix the code or the test hygiene.
- "Passes isolated, fails in full scan" = **shared/global state pollution**, not a flaky test.
- Treat external/LLM reviews as leads, not verdicts: verify each claim against the tree
  (file:line) before acting.

## 5. Test hygiene (caused a real regression — lesson 131)
- `FocusGroupScope.ACTIVE/STACK` and similar are **global static State** restored only on
  scope unmount (DisposableEffect cleanup). Any test creating a `Host` with focus scopes
  **MUST dispose it** (`@AfterEach host.dispose()`) or the active group leaks into later tests.
- A standalone `El.textField` is focusable and leaks too if undisposed.
- **Async native feedback can lag the first command after mount** (the viewport SCROLL
  handler isn't wired yet, so `scrollY` stays stale). For consecutive relative commands,
  track the **commanded** offset (`LazyListController.commandedY`); don't delta from stale
  feedback.

## 6. Environment (Termux aarch64)
- `$PREFIX=/data/data/com.termux/files/usr`; **`/tmp` NOT writable** → logs to `build/` or `$PREFIX/tmp`.
- GUI demos run on **termux-x11** (`termux-x11 :1 -ac`, `DISPLAY=:1`) so the USER can see
  them. **Xvfb is invisible to the user** — do not use it for demos they must watch.
- Restart X: kill leftover X procs, remove stale `$PREFIX/tmp/.X11-unix/X1` + `.X1-lock`.
- Verify GUI via `import -window root` screenshot + vision; input via `xdotool`.
- **No SDL zoom**; size demos with `-Dlvjb.demo.width/height`; always pass `-Dlvjb.demo.frames`.
- Kill demos by **EXACT pid** (`pkill` kills the wrapper, the java child survives). Keep
  `kill` and `cmake --build` in separate calls.

## 7. Design gate for architecture work
- Architecture-level capability: write `docs/plan-<topic>.md` (cite LVGL header file:line,
  pin semantics, list open questions), commit+push, **WAIT for user approval** before
  implementing. Scaffolding/bootstrap is exempt; feature implementation is not.
- **UX consistency**: per-axis / per-item controls are either ALL independent or ALL
  unified, never mixed (one auto + one controllable was rejected).
- App architecture: follow `docs/ui-architecture-guideline.md` (UDF / MVI). Mandatory for
  new/rewritten screens; shipped demos are grandfathered (§6) until migrated.

## 8. Where things live
| Path | Purpose |
|---|---|
| `docs/design.md` | Numbered lessons — institutional memory; add one per batch |
| `docs/repo-map.md` | Repository map — where things live + which file to touch per task |
| `docs/usage-manual.md` | API usage + the frame/submit contract |
| `docs/ui-architecture-guideline.md` | App-level UDF/MVI standard + applicability (§6) |
| `tools/` | `run-java-tests.sh`, `run-examples.sh`, `check-base-only.sh`, `codegen/` |
| Hermes skill `state-driven-ui-bindings` | Deep pitfalls + `references/` |