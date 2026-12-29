# lvgl-java-binding

Java ↔ LVGL binding with a **state-managed architecture** (NOT a 1:1 API mirror).

> **AI agents / contributors: read [`AGENTS.md`](AGENTS.md) FIRST.**
> It is the operating contract — hard red lines, the mandatory pre-push gate (never push
> red), batch + doc-sync discipline, test hygiene, and the Termux/termux-x11 environment.

## Core principles

1. **Java owns state.** The widget tree, properties, layout intent and
   application logic live in Java objects. Java is the single source of truth.
2. **LVGL C owns rendering.** The native side receives declarative state
   snapshots / diffs and translates them into LVGL calls. It never exposes
   LVGL handles or LVGL semantics back to Java.
3. **All platform specifics live in the C layer.** Display drivers, input
   devices, tick sources, threading model, EGL/SDL/framebuffer backends —
   everything platform-dependent is adapted inside `native/` behind the
   `lvjb_port_*` interface. Java code is platform-agnostic.
4. **Java data structures are auto-generated from the LVGL public API.**
   `tools/codegen` parses the vendored LVGL public headers (`lv_conf.h`,
   `src/**/*.h`) and emits Java enums / constant classes / property descriptors.
   Hand-written Java data models for LVGL concepts are forbidden — regenerate
   instead (`cmake --build ... --target lvjb_codegen` or `tools/codegen/run.py`).

## Repository layout

> Detailed navigation (key files + which file to touch per task): [`docs/repo-map.md`](docs/repo-map.md).

```
native/            C implementation (renderer + port layer + JNI bridge)
  include/lvjb/    Public C API of the binding (the ONLY headers codegen reads
                 alongside LVGL headers)
  include/jni/     Vendored OpenJDK JNI headers (jni.h + win32/linux jni_md.h)
                 so native/cross CMake builds never require a JDK
  src/core/        Platform-independent state-diff applier, registry, render loop
  src/jni/         Platform-independent 5-method JNI bridge + javac -h ABI header
  src/port/        Platform adapters (headless, SDL2, Win32; OS primitives in src/port/os/)
cmake/toolchains/  Cross-compilation toolchains (e.g. aarch64-hanguang.cmake)
java/              Java side: state model, widget tree, generated types, demos
gradle/            Gradle multi-module build (:lvjb-core, :lvjb-natives, :lvjb-demos)
assets/            Embedded demo resources (Lato, Ubuntu, FontAwesome 6, NotoSansSC TTFs)
tools/codegen/     LVGL header parser -> Java source generator
CMakeLists.txt     Native-only CMake build (FetchContent LVGL, FreeType, SDL2)
CMakePresets.json  Preset matrix (Windows Win32/Headless, Linux SDL2, WSL1 aarch64)
settings.gradle.kts / build.gradle.kts  Multi-module Java, native-JAR & demo fat-JAR build
docs/              Design documents (design.md = architecture + lessons;
                 usage-manual.md = submit timing / frame contract rules)
java/src/examples/ Sample applications (io.lvjb.examples) — OUTSIDE the
                 library tree
java/src/demo/     Full-app demos (io.lvjb.demo) — packaged as runnable fat-JARs
```

## Build & Packaging (CMake Native + Gradle Java)

The build is cleanly decoupled between **CMake** (native shared libraries per target, zero JDK needed) and **Gradle 8.12+** (Java 11 bytecode via `--release 11`, JUnit 5 tests, platform classifier native JARs, and zero-config self-extracting demo JARs):

### 1. Build Native Library (`liblvjb_native.so` / `lvjb_native.dll`)

Native presets install into `dist/native/<os>-<arch>/`:

```bash
# Windows x64 (Win32 backend; LVGL + FreeType via FetchContent)
cmake --workflow --preset win-win32
cmake --install build/win-win32 --config Release

# Linux x64 (SDL2 backend)
cmake --workflow --preset unix-sdl
cmake --install build/cm-sdl

# WSL 1 -> aarch64 Linux (/opt/hanguang/toolchain; LVGL + FreeType + SDL2 Wayland shared via FetchContent)
cmake --workflow --preset wsl-aarch64-hanguang-sdl
cmake --install build/wsl-aarch64-hanguang-sdl-release
```

### 2. Build Java Core, Native Classifier JARs & Runnable Demo JARs

```bash
# Compiles Java 11 bytecode (--release 11; works with JDK 11, 17, or 21)
gradle assembleDist

# Optional: regenerate native/src/jni/io_lvjb_runtime_NativeBridge.h via javac -h
gradle :lvjb-core:generateJniHeaders
```

Outputs under `dist/`:
- `dist/java/lvjb.jar` — pure `java.base`-only Java 11 library
- `dist/java/lvjb-natives-0.2.0-<os>-<arch>.jar` — platform native classifier JARs (`META-INF/native/<os>-<arch>/`)
- `dist/demos/<Demo>.jar` — universal self-extracting demo JARs (bundle `lvjb-core`, demo classes, `assets/`, and all built platform natives)

### 3. Run Any Demo (Zero `-Djava.library.path` Needed)

`NativeBridge.loadLibrary()` automatically resolves `-Dlvjb.native.path` → `System.loadLibrary("lvjb_native")` → classpath extraction from `/META-INF/native/<os>-<arch>/`:

```bash
java -jar dist/demos/SchneiderConfigApp.jar
java -Dlvjb.demo.width=480 -Dlvjb.demo.height=272 -jar dist/demos/SchneiderConfigApp.jar
java -jar dist/demos/Win11SettingsApp.jar
java -jar dist/demos/Win11ExplorerApp.jar
```

## Java-side verification (one command)

```bash
tools/run-java-tests.sh
```

Runs: codegen (LVGL headers -> generated Java) -> `javac --release 11` ->
jdeps java.base-only gate -> JUnit 5 tests -> codegen parser unit tests.
Test-only deps: JUnit console jar (auto-downloaded to `build/test-deps/`).
LVGL checkout expected at `build/lvgl-961` (or set `LVGL_DIR`).

## Status

- M0 done: skeleton + design docs.
- M1 done: codegen generates 26 constant classes (288 constants) from
  LVGL v9.6.1 public headers (`include/lvgl/**`); allowlist grows append-only.
- Java state core done (pre-M3): Node/StateStore/BatchWriter/EventRecord/
  EventDispatcher/DisplayList/Color — all `java.base`-only, unit-tested.
- M4 done: events + vector render + style/layout descriptors (M4c) +
  TTF fonts (M4d: Java registers names/aliases/paths/fallback chains;
  the C platform layer owns the engine — LVGL font manager + FreeType).
- Next: M5 EGL.

## Examples (one per feature — mandatory)

Every feature ships a runnable example in `io.lvjb.examples`:

| Feature | Example | Needs native lib |
|---------|---------|------------------|
| Codegen constants (M1) | `CodegenConstantsExample` | no |
| State tree + diff | `StateTreeExample` | no |
| Event pipeline | `EventPipelineExample` | no |
| Vector display list | `VectorDisplayListExample` | no |
| JNI bridge (M3) | `JniBridgeExample` | yes |
| Native events + echo suppression (M4a) | `NativeEventsExample` | yes |
| Vector render + matrix animation (M4b) | `VectorRenderExample` | yes |
| Style + layout descriptors (M4c) | `StyleLayoutExample` | yes |
| TTF fonts: register/alias/fallback (M4d) | `FontTtfExample` | yes |
| Image file src + transform, line points (W0) | `ImageLineExample` | yes |
| Form widgets: dropdown/textarea/keyboard/roller/spinbox/buttonmatrix (W1) | `FormExample` | yes |
| Navigation: tabview/tileview/msgbox/calendar + T2 list/window/menu (W2) | `NavigationExample` | yes |
| Data display: chart/table/scale/span/arclabel/led/spinner (W3) | `DataDisplayExample` | yes |
| Media & code: animimage/imagebutton/qrcode/barcode/gif/lottie + jar assets 'J:' fs (W4) | `MediaExample` | yes |
| Comprehensive showcase: 4 tabs, 35+ widgets, jar assets, vector overlay, events, layout | `ShowcaseExample` | yes |
| Unified draw primitives: native rect/arc/line/text/image + vector paths in one display list (D1) | `NativeDrawExample` | yes |
| Custom Java-side widgets: GaugeDial / StarRating / SegBar + clip control + partial redraw, zero C changes | `CustomWidgetExample` | yes |
| Full draw family in op order 1..29: vector paths, clip regions, native rect/arc/line/text/image, fill/border/shadow/triangle, blur/mask/textExt/lineExt/fillGrad (D1d+D1e) | `DrawFamilyExample` | yes |
| Clip usage patterns: partial fill over full-width gradient, rounded crop, nested clips, mask-vs-clip (D1d; D4 zero-copy fast path for square corners) | `ClipShowcaseExample` | yes |
| Canvas: buffered draw target reusing the display list, clip on canvas, export buffer as "C:" image, clear (D2) | `CanvasExample` | yes |
| Vector family completion ops 30..41: arcTo/append*/fillRule/fillImage/fillTrans/strokeExt/strokeGrad/strokeTrans/blendMode/clearArea (D3) | `VectorExtExample` | yes |
| Declarative transitions: convergence policies (prop 121), 7 curves, mid-flight retarget, color incl. alpha, slider VALUE — no "play" commands (A1') | `TransitionExample` | yes |
| Keyframe timelines: content blob + playback STATE (play/pause/seek/stop), staggered entrance, infinite loop pulse, delete-mid-play safety (A1') | `AnimTimelineExample` | yes |
| Declarative foundations: SAVE/RESTORE concat scopes (ops 42/43), CJK self-drawn text via FONT_BOUND 0x80, SIZE_CHANGED-driven canvas redraw (D0) | `DeclarativeFoundationExample` | yes |
| Declarative core: El + State/derived + Host positional reconcile; controlled slider (sync-before-dispatch, zero drag echo), stable event proxies, prop-removal defaults (U1a) | `DeclarativeCounterExample` | yes |
| Keyed reconcile: shuffle reuses Node ids (REORDER-only wire), host.node(key) escape hatch, Todo add/remove exact op counts (U1b) | `KeyedShuffleExample` | yes |
| Canvas/DrawScope: withTransform/withClip scoped lambdas, Brush/Stroke/TextStyle, static-once + dynamic layers, C5 size gate, C4b draw-phase fast path, drag highlight (U1c) | `CanvasDialExample` | yes |
| FULL-STACK demo: one dashboard app using the whole U1 stack — State/derived diamonds, controlled slider (C1 accept+clamp), flex-sized canvas dial (C5) with drag via PRESSING payloads, keyed task list (REORDER-only rotate), A1' color/opacity transitions, CJK canvas title | `DashboardDemoExample` | yes |
| Open-stroke arcs/lines: OP_STROKE_OPEN (44) skips path-close at compile time — no chord across open arcs; SCROLL_MODE/SCROLLBAR_MODE props (125/126) tame default-theme chrome; LVGL 9.6.1 bug notes + workarounds | `docs/lvgl-bugs.md`, `test_stroke_open` | yes |
| Exit-animation deferral (U1d): removing an element with a duration>0 TRANSITION policy defers DELETE — exit targets (OPA/HEIGHT→0) converge in C, ANIM_READY/CANCEL releases the delete at the frame boundary; re-add mounts fresh | `ExitTransitionExample` | yes |
| Widgets-demo parity knobs (W5/W5c): arc angles, label wrap, scale text/sections/needles (image + owned LINE), STYLE_CLEAR, FLOATING, tab-bar branding pad, scroll chain, flex new-track | `WidgetsDemo` (java/src/demo), `W5ContractTest`, `test_w5_parity`/`test_w5c_parity` | yes |
| Scroll family completion (W5d): SCROLLABLE master switch (146, independent of dir mask 125), SCROLL_TO command blob (147: by-offset / into-view / recursive), SCROLL_ON_FOCUS (148); SCALE_SECTIONS re-send replaces; GRID v2 subgrid (NULL tracks); TRANSITION v2 oscillate (asymmetric infinite playback) drives the demo gauges in C — zero Java tick batches | `WidgetsDemo`, `W5ContractTest`, `test_w5d_completion` | yes |
| Review-4 hardening: SCALE sections validate-before-mutate (heap-overflow/UAF fix), needle length re-send keeps last value, obj→id registry hash (O(1) anim exec), STYLE_CLEAR honors stateMask; REORDER prefix-invariant schedule (full-list ascending), command≠state (dirty-only), El.ref/El.command first-class escapes, internal SIZE_CHANGED bit survives reconcile, beginExit gates on OPA/HEIGHT only + exiting nodes non-clickable | `ReviewFixesTest` (24-perm replay), `test_w5d_completion` (review-4 cases), `WidgetsDemo` | yes |
| S3 demo migration: `WidgetsDemo` drives the real theme via `setTheme` and shares card/page/muted/primary-text looks through 4 `StyleSlot`s. Palette switch measured at **4 ops for the whole tree** (1 THEME_SET + 1 STYLE_DEF + 2 chart SERIES data) — the FAB's duplicate `bgColor(primary)` deleted | `WidgetsDemo` selftest asserts the op histogram at 1280x720 + 480x640 | yes |
| S1 shared styles: `OP_STYLE_DEF`/`OP_STYLE_DEL` (ops 7/8) + `PROP_STYLES` (149) — one real `lv_style_t` shared by pointer across nodes; `Style` (immutable, value-equal) + `StyleSlot` (PURE id handle — contents live only in `StateStore.setStyle`) + `El.style(...)`. Re-skin is **O(slots), not O(nodes)**: 20 cards / 2 slots = **2 ops**, zero per-node UPDATEs. In-place overwrite (never reset a live style), ORDERED prefix-keep cascade diff (later entries win; untouched prefix keeps transitions), up-front count≤63 + exact-len validation (rejected blob fails the batch), unbind-before-free | `SharedStyleTest` (11), `test_shared_styles` + `test_styles_ordered_cascade` (reorder/prefix-insert/63→1/oversize/trailing-byte), `SharedStyleExample` (asserts op counts) | yes |
| S2 theme control: `OP_THEME_SET` (op 6, append-only) re-bakes the LVGL default theme (palette + dark + base font) — a full re-skin costs ONE 12-byte op and **zero per-node UPDATEs** (`lv_theme_default_init` → `lv_obj_report_style_change(NULL)`); emitted frame-first, idempotent by value, screen carries font_normal | `StateStoreTest.themeSetEmittedFirstAndIdempotentByValue`, `test_theme_set` (font refresh on existing nodes, new nodes themed, bad font + truncated payload rejected) | yes |
| W5d pixel parity (Profile tab): DPX at dpi 130 via `dpx()` helper, tabview re-declares font_normal (theme `styles.scr` truncates inheritance), transparent layout wrappers via `STYLE_CLEAR(SELECTOR_ALL)` (a plain box carries the theme card style), grid gap on the page not a wrapper, `LV_OPA_50`=127, header `align_to`-derived coords, FAB tint at font_normal — **Profile tab diff = 0 px at 1280x720** (re-verified post-S3) | `WidgetsDemo` selftest (1280x720 + 480x640), X11 pixel diff vs `ref_demo` | yes |
| 3-tab parity audit: `tools/parity-diff.sh` (dedicated Xvfb, windowmove-to-front + root-crop capture, tab-underline assertion). **Profile 0 px**; Shop delta = `lv_rand()` chart data (not comparable) + 6px card height (PCT-in-CONTENT-track collapses to 0 — binding limitation, fixed 300 kept); Analytics 20.1% = known DRAW_TASK_ADDED debt (gradient fills, analytics.c:600-680) + scrollbar. Lessons 88-89 | `WidgetsDemo`, parity script run per tab vs `ref_demo` | yes |
| Perf batch (embedded-Linux review, pure Java): El builders **copy-on-share** (owned flag + recursive freeze on escape; 10-prop chain = 1 El + 1 map, was 10+10); **`El.scope(...)`** recomposition boundaries — a high-frequency State re-renders ONLY its subtree (demo Mbps gauge dogfood: tick → root renders +0, scope renders +1); StateStore **incremental dirtyNodes registry** — collectDiff is O(dirty), wire stays byte-exact (id-sorted passes). Deferred C-side: RGB565/blob pool, blocking pollEvents. Lessons 92-93, docs/review-perf.md | `PerfReviewTest` (15), `WidgetsDemo` selftest `PERF scope gate` | yes |
| Chart primitives (ChartProxy shape): `CHART_GET_POINTS` (150, command-shaped pull → REC 8 layout+domain records, Java maps value↔pixel both ways), `CHART_PRESSED` (151 → REC 9 data-domain selection, SwiftUI chartXSelection shape), TRIANGLE per-stop opa gradient stops (wire dir 5/6), REC_SCROLL (10) + EV_SCROLL bit 16. Pull lifts echo suppression around its layout pass only (first-settle SIZE survives; ordinary echoes stay suppressed). Lessons 96 | `test_chart_primitives`, `ChartProxy`, `WidgetsDemo` pressed overlays | yes |
| **Chart area fill (prop 152, `CHART_AREA_FILL`)**: declarative fade-fill style OF THE SERIES — C draws it in the chart's OWN `DRAW_TASK_ADDED` pass from the live line points (official demo algorithm, pure C, zero upcalls). Same frame/coords/scroll as the line: **desync impossible by construction** (SwiftUI `AreaMark` / Compose `drawBehind` equivalent). Replaces the event-mirrored sibling-overlay fill, which lagged every scroll frame. Demo net deletion: overlay gradient loop + scrollX mirror State + REC_SCROLL subscription gone; palette switch drops to **2 per-node UPDATEs** (fill color read at draw time). Analytics parity **20.47% → 12.55%**. Lessons 94-99, docs/design-chart-area-fill.md | `test_chart_area_fill` (pixel tint + scroll-shift sync proof + mask select + mask=0), `DisplayTest.chartAreaFillPropAppended`, `WidgetsDemo` selftest | yes |
| Declarative v2 (P0–P2): `HostPump` (`AutoCloseable` + LIFO effect disposal), wire `LVJB_VT_UNSET` conditional styling revert, `El.memo` downward skipping, `State.derived` equality short-circuit & unmount detach, `Remember.rememberValue` + slot pruning, `El.when` conditional children, `El.freeze`, typed factories & two-way `State` bindings | `DeclarativeV2Example` | yes |
| **Complete UI application (`SmartHomeApp`)**: 5-screen modular Compose/SwiftUI-style app in `java/src/demo` (`io.lvjb.demo.smarthome`) — always-dark `ThemeScope` sidebar + Light/Dark workspace, cross-fade + slide page transitions, `StyleSlot` + `setTheme`, derived KPIs, per-card `Remember`, isolated `El.scope` + `El.canvas` gauge + `El.led`, `El.chart` + `El.table` + `El.spinner`, keyed list with exit transitions, `HostPump` | `SmartHomeApp` (`java/src/demo`) | yes |
| **Windows 11 Settings (`Win11SettingsApp`)**: 6-page Fluent Design 2 clone in `java/src/demo` (`io.lvjb.demo.win11settings`) — left nav rail with profile avatar, search box & 3px Win11 accent indicator pill, sticky non-scrolling page headers + scrollable content bodies, cross-fade + slide page transitions, state-driven modal dialogs (`FluentDialog`), Home Bento grid + Canvas wallpaper preview, expandable System Display/Sound/Storage cards + Table, keyed Bluetooth list with exit fade, Network live Chart + isolated throughput scope, Personalization live Win11 desktop preview + Light/Dark & Accent swatches, Windows Update Spinner + history Table | `Win11SettingsApp` (`java/src/demo`) | yes |
| **Windows 11 File Explorer (`Win11ExplorerApp`)**: multi-platform touch-friendly File Explorer in `java/src/demo` (`io.lvjb.demo.explorer`) — multi-tab browsing (`+` / close), cross-platform TTF fonts via `FontRegistry` (Segoe UI / Lato / DejaVu + NotoSansSC fallback), vector `El.canvas` hero icons & Fluent symbol badges, clickable breadcrumb bar, touch-first Command Bar replacing right-click menus, real `java.nio.file` Copy/Cut/Paste/Move-to/New Folder/Rename/Delete, Details (sticky sortable header) & Large Tiles views, Fluent Touch Keyboard for New Folder / Rename, and Fluent Properties / Move-to / Rename / Delete modal dialogs | `Win11ExplorerApp` (`java/src/demo`) | yes |
| **Schneider EcoStruxure HMI Configuration (`SchneiderConfigApp`)**: modernized Fluent Design 2 + Vijeo Designer HMI Configuration Menu in `java/src/demo` (`io.lvjb.demo.schneider`) — 6-resolution responsive layout (`1920x1080`, `1366x768`, `1280x800`, `1024x600`, `800x480`, `480x272`), single unified landscape command bar with Windows 11-style chevron breadcrumbs & top-left `← To Run Mode` button, JAR-embedded `Lato-Regular` + `Ubuntu-Medium` + `fa-solid-900` + `NotoSansSC` TTF fallback chain, Light/Dark themes, full Offline (1.0–1.8) / System (2.0–2.5) / Diagnostics (3.0–3.2) feature parity, modals, and dual-mode Numeric/IP + Full QWERTY on-screen keyboards | `SchneiderConfigApp` (`java/src/demo`) | yes |
| LazyColumn fixed-height virtualization (2.1): bounded mounted window + native inertial scroll + scrollToIndex | `LazyListExample` | yes |
| Variable-height exact route (4.1): `HeightModel.of` + `HeightIndex` blocked prefix-sum, exact scrollY↔index + Compose anchor | `LazyVariableHeightExample` | yes |
| **Variable-height estimated route (4.2)**: `HeightModel.estimated` + `EstimatedHeightIndex` (bounded LRU measured cache + running-mean estimate, O(viewport) memory); per-row SIZE_CHANGED measurement converges the scrollbar (Compose/SwiftUI style); contentType per-type mean | `LazyEstimatedHeightExample` | yes |
| Industrial trend chart (4.4/4.5): real-time ring + 200k-sample historical, min/max decimation, query/pan/zoom/cursor, dual-unit independent labeled Y axes | `TrendApp` (`java/src/demo`) | yes |
| **Paint comprehensive functional test**: every shape primitive (15 tools) × 4 fills × 8 patterns × 4 strokes × rotation sweep × 7 zooms × 3 blends + opacity, verified via draw-list command/hash diffs AND a native end-to-end matrix render (49 checks) | `PaintComprehensiveExample` (`java/src/demo`) | yes |
| SDL port smoke + real input (M4) | `SdlSmokeExample` | yes (`build/cm-sdl`) |

Run all: `tools/run-examples.sh` (requires `tools/run-java-tests.sh` first;
JNI example additionally needs `cmake --build build/cm`).
The SDL example runs via `tools/sdl-smoke.sh` (SDL port build, see below).
New features MUST add an example + a row here before merge.

## End-to-end demo (M3, headless)

```bash
tools/run-java-tests.sh                      # Java tests + wire fixture
cmake --build build/cm -j4                   # native + JNI shared lib
java -Djava.library.path=build/cm -cp build/classes io.lvjb.examples.JniBridgeExample
# -> EXAMPLE OK: JniBridgeExample (batches pumped, clean shutdown)
```

## Native build & tests (M2, headless track)

```bash
cmake -S . -B build/cm -G Ninja -DLVJB_PORT=headless \
      -DFETCHCONTENT_SOURCE_DIR_LVGL=$PWD/build/lvgl-961
cmake --build build/cm --target test_batch -j4
ctest --test-dir build/cm --output-on-failure
```

Headless port = real LVGL display with malloc buffer + no-op flush; runs
anywhere (CI/Termux, no windowing).

SDL smoke track (real window + real input round-trip):

```bash
cmake -S . -B build/cm-sdl -G Ninja -DLVJB_PORT=sdl -DLVJB_BUILD_JNI=ON \
      -DFETCHCONTENT_SOURCE_DIR_LVGL=$PWD/build/lvgl-961
cmake --build build/cm-sdl -j4
tools/sdl-smoke.sh   # offscreen track + Xvfb/xdotool input round-trip
```

## Windows build & tests (MSVC + LVGL Win32 backend)

FreeType is fetched and built statically from source automatically on Windows
(`LVJB_FETCH_FREETYPE=ON` by default; pass `-DFETCHCONTENT_SOURCE_DIR_FREETYPE=<dir>`
to reuse an existing checkout).

```powershell
# 1. Java build, jdeps java.base-only gate, JUnit 5, codegen tests
.\tools\run-java-tests.ps1

# 2. Native headless build + CTest (unit tests + wire fixture)
cmake -S . -B build/win-headless -G "Visual Studio 17 2022" -A x64 `
      -DLVJB_PORT=headless -DLVJB_BUILD_JNI=ON
cmake --build build/win-headless --config Release --parallel
ctest --test-dir build/win-headless -C Release --output-on-failure
.\tools\run-examples.ps1 -NativeDir build/win-headless

# 3. Native Win32 window backend (LVGL built-in Windows driver) + install to bin/
cmake -S . -B build/win-win32 -G "Visual Studio 17 2022" -A x64 `
      -DLVJB_PORT=win32 -DLVJB_BUILD_JNI=ON -DLVJB_BUILD_TESTS=OFF
cmake --build build/win-win32 --config Release --parallel
cmake --install build/win-win32 --config Release   # -> bin/lvjb_native.dll + bin/lvjb.jar
java "-Djava.library.path=bin" `
     -cp "bin/lvjb.jar;build/demo-classes" io.lvjb.demo.WidgetsDemo
```

Optional viewing aid: set `$env:LVJB_WIN32_ZOOM = "1.5"` to scale the Win32
window without changing logical coordinates.