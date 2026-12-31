# Session Handoff — lvgl-java-binding RichEdit / VSCode editor

Snapshot for resuming work. The full durable record is `docs/design.md` (lessons 100–163)
and git history; this file is the quick-resume index.

## State at handoff
- Branch `main`, working tree clean. This session's RichEdit/VSCode work ends at commit
  `13e1ba1` (lessons 142–163); the handoff doc was rebased onto the latest `origin/main`.
- **Concurrent work**: the repo is shared — another session advanced `main` with framework
  UX enhancements (KB_TARGET_FOCUSED, draggable keyboard, keypad filter, native current-line,
  hover/cursor, FONT_METRICS, popovers), Win11-Explorer keyboard fixes, and wide-screen
  keyboard size caps (commits up to `ba74ec5`). Some "optional next steps" below may already
  be partly addressed by that work — re-check before starting.
- Gates at this session's last verification: **Java 466 · ALL EXAMPLES OK · java.base-only OK
  · ctest 3/3** (re-run after merging concurrent changes, counts may differ).
- No C changes in this session's last several batches (pure Java/app + docs).

## Architecture (the key boundary — lesson 161)
- **Framework `io.lvjb.ui`**: basic widgets + generic capabilities ONLY. Its rich-text
  contribution is the `El.richEdit()` widget + `spans/cursorPos/selectionRects/fontMetrics`
  props (LVGL spangroup). `VirtualKeyboard` is a thin generic `El.keyboard` wrapper.
  Demonstrated by framework examples `RichEditShowcase` / `RichEditInputExample`.
- **App `io.lvjb.demo.editor`**: the code-editor composite — `EditorModel` (buffer/undo),
  `RichEditView`/`RichEditController` (scrolling line-numbered view), `SyntaxHighlighter`,
  `syntax/` highlighters (DarkPlus + Java/C++/Shell/Python/HTML), and the apps
  `CodeEditorApp` (MVI VSCode editor), `CodeEditorExample`, `CodeEditorDemo`.
- **MVI** (`docs/ui-architecture-guideline.md`, Rules 1–6): `EditorState` (immutable value
  object, equals/hashCode over observable fields, NO manual rev counter) + typed
  `EditorIntent` + `EditorStore` (private State, ReadState, single dispatch reducer) +
  pure `EditorView`. Mutable buffers are Store-owned render caches; `Doc.editSeq` is the
  content version participating in equality. Side effects behind `FileOps` port.

## Feature inventory (CodeEditorApp)
Multi-document tabs (open/activate/close) · functional menus (File/Edit/Selection/View/
Go/Run/Terminal/Help) · Save (FileOps) · Go to Line (numeric-keypad modal) · About modal ·
Run/Terminal bottom panels · 5-language highlighting with **cross-line block comments**
(stateful carry, lesson 162) · native virtual keyboard (C routes KEY to editor node, no
upcall) · read-only mode · virtualized scroll for huge files · touch tap-to-cursor +
long-press selection · **current-line highlight + brighter active line number + minimap**
(lesson 163).

## Build / test / run
```bash
export PATH="$PREFIX/bin:$PATH"; cd ~/workspace/lvgl-java-binding
# Java compile + tests (THIS compiles; run-examples only runs)
bash tools/run-java-tests.sh
bash tools/run-examples.sh                 # all examples + demo selftests
bash tools/check-base-only.sh build/classes
ctest --test-dir build/cm                  # C tests (3)
# C changes require BOTH trees:
cmake --build build/cm -j4 && cmake --build build/cm-sdl --target lvjb_native -j4
# Run the VSCode editor (SDL window):
export DISPLAY=:1 XDG_RUNTIME_DIR="$PREFIX/tmp"
java -Djava.library.path=build/cm-sdl -Dlvjb.demo.width=1280 -Dlvjb.demo.height=720 \
  -cp build/classes:build/demo-classes io.lvjb.demo.editor.CodeEditorApp
```

## Environment gotchas (Termux aarch64)
- `$PREFIX=/data/data/com.termux/files/usr`; `/tmp` not writable.
- `search_files`/ripgrep may error (`unexpected e_type`); fall back to terminal `grep`.
- xdotool synthetic keyboard/wheel do NOT reach SDL; clicks/long-press/drag DO.
- Screenshot: `W=$(xdotool search --name "VSCode" | tail -1); import -window $W build/x.png`.
  Kill stray java instances by exact PID (duplicate instances cause all-black screenshots).
- Montserrat built sizes: 12/16/18/20/24/28 (NOT 10/11/13/14). FontAwesome `assets/fonts/
  fa-solid-900.ttf`; Maple Mono default editor font. Avoid non-Montserrat glyphs (tofu).
- Native keyboard renders only with `.floating(true).align(BOTTOM_MID).fontSize(16)`.
- El props: TEXT_COLOR/BG_COLOR store `Color` objects (read `.argb`); X/Y/WIDTH/HEIGHT/OPA
  store Integer.

## Optional next steps (not started)
- Wire Go/Run/Terminal/Help to richer behavior; Save to a real disk FileOps impl.
- Python triple-quoted docstring coloring (currently treated as strings, not block comments).
- Minimap drag-to-scroll (currently click-to-jump); current-line band during fast inertial
  scroll may lag one frame.
- Responsive snapshot: buffers are still Store-owned mutable render caches (deliberate
  zero-copy tradeoff); full immutable-line snapshots would regress large-file performance.
- Legacy non-MVI demos (TrendApp/Win11*) grandfathered; migrate when touched.

## Recovery
- Past conversation: `session_search(query='RichEdit MVI VSCode editor', detail='full')`.
- Durable lessons: `docs/design.md` lessons 142–163; manual `docs/usage-manual.md` §8.10–8.14;
  package map `docs/repo-map.md`; skill `state-driven-ui-bindings`
  (`references/agent-gates-and-pitfalls.md`).