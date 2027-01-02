# Repository map — lvgl-java-binding

Navigation aid for agents/contributors. Read [`AGENTS.md`](../AGENTS.md) first for the
operating contract; this map tells you **where things live and which file to touch**.

## Top level
```
AGENTS.md            Agent operating contract (red lines + mandatory pre-push gate)
native/              C renderer + port layer + JNI bridge (LVGL 9.6.1 via FetchContent)
java/                Java state model, DSL, generated types, tests, examples, demos
tools/               Gate scripts + codegen (the verification entry points)
docs/                design.md (lessons), usage-manual.md, guideline, plans, reviews
assets/              Embedded TTFs/icons (Lato, Ubuntu, FontAwesome 6, NotoSansSC)
cmake/               Toolchains (aarch64 cross-build)
gradle/              Gradle multi-module build (:lvjb-core / :lvjb-natives / :lvjb-demos)
CMakeLists.txt       Native build (FetchContent LVGL/FreeType/SDL2)
CMakePresets.json    Preset matrix (headless / SDL / Win32 / aarch64)
build/               Build outputs (git-ignored): cm (headless), cm-sdl (SDL), classes…
```

## Java — `java/src/main/java/io/lvjb/`
| Package / file | Role |
|---|---|
| `runtime/NativeBridge.java` | The **5 JNI methods**: applyBatch / pollEvents / start / stop / getText |
| `runtime/PropId.java` | Append-only property IDs (wire); new props append after current max |
| `runtime/WidgetType.java`, `EventMask.java`, `EventRecord.java` | Wire constants + 32B event POD |
| `runtime/StateStore.java`, `Node.java`, `BatchWriter.java` | Dirty-node diff → single ByteBuffer |
| `runtime/RuntimePump.java`, `EventDispatcher.java` | Single Java pump thread; event dispatch (C1 sync) |
| `runtime/Color.java`, `StyleDescriptor.java`, `Layout.java`, `FontRegistry.java`, `DisplayList.java` | Packed ARGB, style/layout/font blobs, retained draw list |
| `generated/` | **Codegen output** (LVGL enums/constants) — never hand-edit |
| `ui/El.java` | The DSL facade (builders + props + handlers); state-only |
| `ui/Host.java` | Recomposition + frame contract + C1 native-truth sync (`getText` pull) |
| `ui/State.java`, `ReadState`, `Remember`, `Effects`, `CompositionLocal` | Reactive primitives |
| `ui/FocusGroupScope.java`, `ThemeScope.java`, `Navigator.java` | Input groups / theme / screen stack |
| `ui/LazyList.java`, `LazyListController.java`, `HeightIndex.java` | Virtualized list (+ commandedY scroll) |
| `ui/VirtualKeyboard.java` | Thin wrapper over the native `El.keyboard` widget (generic capability) |
| `ui/El.java` `richEdit()` + `spans/cursorPos/selectionRects/fontMetrics` | **Framework rich-text widget capability** (LVGL spangroup); language/editor-agnostic |
| `demo/editor/EditorModel.java`, `RichEditView.java`, `RichEditController.java`, `SyntaxHighlighter.java` | **Code-editor APP composite** (lesson 161: moved out of the framework): editable buffer/undo, scrolling line-numbered view, pluggable highlighter, palette |
| `demo/editor/syntax/` | App highlighter library ON `SyntaxHighlighter`: `DarkPlus` (VSCode Dark+), `KeywordHighlighter` + Java/C++/Shell/Python/HTML |
| `ui/Decimator.java`, `AnimTimeline.java` | Chart LOD / keyframe timelines |
| `ui/draw/` | `DrawScope`, `Brush` (pattern), `Stroke`, `TextStyle` (ttf/builtin) |

Other Java trees: `java/src/test/java` (JUnit), `java/src/examples` (`io.lvjb.examples`,
print `EXAMPLE OK`; `RichEditShowcase`/`RichEditInputExample` demonstrate the framework
rich-text widget), `java/src/demo` (`io.lvjb.demo`: TrendApp, Win11Paint/Explorer/Settings,
HmiConsole, SmartHome, `editor/` — the code-editor APP: `CodeEditorApp` MVI VSCode-style
5-language editor + `EditorModel`/`RichEditView`/`RichEditController`/`SyntaxHighlighter`
+ `syntax/` highlighters + `CodeEditorExample`/`CodeEditorDemo`).

## C — `native/`
| Path | Role |
|---|---|
| `src/jni/lvjb_jni.c` | JNI exports (5 methods); ABI header `io_lvjb_runtime_NativeBridge.h` |
| `src/core/lvjb_core.c` | Batch applier (prop dispatch, ALIGN_TO batch-end deferral) |
| `src/core/lvjb_bridge.c` | Mutex batch queue + `lvjb_bridge_get_text` (lv_lock) |
| `src/core/lvjb_widgets.c` | Per-widget vtables (exact-class dispatch) |
| `src/core/lvjb_display.c` | Chart series/axis/cursor |
| `src/core/lvjb_vector.c` | Display-list replay (DRAW_MAIN), transforms, pattern brush |
| `src/core/lvjb_event_ring.c`, `lvjb_events.c` | Lock-free SPSC ring + trampolines (zero upcalls) |
| `src/core/lvjb_registry.c` | javaId → lv_obj_t* registry (render-thread only) |
| `src/core/lvjb_fonts.c`, `lvjb_anim.c`, `lvjb_style*.c`, `lvjb_focus.c`, `lvjb_forms.c`, `lvjb_nav.c`, `lvjb_media*.c`, `lvjb_canvas.c`, `lvjb_assets.c` | Fonts / anim / style / focus / forms / nav / media / canvas / assets |
| `src/port/` | Backends: headless, SDL2, SDL2+EGL (`sdl_egl`, X11/Mesa & Windows/ANGLE), Termux:GUI, Win32; OS primitives in `port/os/` |
| `include/lvjb/` | Public C API (codegen reads these); **`lvjb_clip.h` = the ONLY `_clip_area` exception** |

## Tools — the gate entry points (`tools/`)
| Script | Purpose |
|---|---|
| `run-java-tests.sh` | codegen → `javac --release 11` → jdeps base-only → **full JUnit scan** → parser tests |
| `run-examples.sh` | Runs every example, greps `EXAMPLE OK` (fails otherwise) |
| `check-base-only.sh` | jdeps gate: shipped classes depend on `java.base` only |
| `sdl-smoke.sh` | SDL visual smoke |
| `run-paint-probe.sh` | Cross-path pixel gate: drives the real Paint draw lambdas (`PaintGapsProbe`, `PaintPickerProbe`) on the SW and GL headless ports and diffs them |
| `codegen/run.py` | LVGL header parser → Java generator |

## Navigate by task
- **Add a widget**: T2 pure-Java composite (no wire change) → else T1 wrap (append PropId/
  WidgetType + ~30-line C vtable in `lvjb_widgets.c`) → T3 custom-drawn (DisplayList). See
  `docs/design-widget-extension.md`. Ship 4 tests + an example.
- **Add a prop**: append `PropId` (Java) + C applier case (`lvjb_core.c`/`lvjb_widgets.c`) +
  wire-byte test + example. Never renumber.
- **Add a draw op**: `DisplayList` builder (Java) + replay case (`lvjb_vector.c`) + op-order test.
- **Fix a bug**: reproduce (isolate-rerun) → root cause → fix (never weaken assertions) →
  full gate. See AGENTS.md §4–§5.
- **Run/verify a demo visually**: termux-x11 (`DISPLAY=:1`), screenshot + vision. AGENTS.md §6.

## Docs
`design.md` (numbered lessons — add one per batch) · `usage-manual.md` (API + frame contract) ·
`ui-architecture-guideline.md` (app UDF/MVI + applicability §6) · `design-widget-extension.md` ·
`plan-*.md` (proposals) · `review-*.md` (audits) · `agent-rules.md` (pointer to AGENTS.md).

GPU renderer work: **`thorvg-gl-integration-lessons.md`** — every problem hit while
replacing the SW draw unit with ThorVG GL (per-task clipping, FULL vs DIRECT,
double-transformed gradients, transient sub-layer backgrounds/FBOs, dropped
image transforms, PATTERN without a composite API, glyph stride/ownership, FBO
leaks, per-frame shader relinks, measurement hygiene). Read it before touching
`native/src/draw/lv_draw_thorvg_gl.c`.