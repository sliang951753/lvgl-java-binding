# Plan: Framework UX Enhancements (7 Items) & Cross-Demo Migration

> **Status**: Draft — awaiting user approval (`AGENTS.md` §7 design gate).
> **Scope**: Promote 7 App-level workarounds discovered during `CodeEditorApp` development into first-class `lvjb` framework capabilities (native C + append-only wire props + Java `io.lvjb.runtime` / `io.lvjb.ui`), then audit and migrate all demos (`java/src/demo/*`) with full regression testing per demo.

---

## 0. Architectural Invariants (Hard Red Lines)
- **Zero C→Java upcalls**: all events continue flowing through `pollEvents` ring buffer.
- **Tiny JNI surface unchanged**: remains 5 native methods (`applyBatch / pollEvents / start / stop / getText`).
- **PUBLIC-API-ONLY LVGL 9.6.1**: zero `*_private.h` includes, zero LVGL source edits.
- **`java.base` ONLY, `javac --release 11`**: enforced via `tools/check-base-only.ps1` / `check-base-only.sh`.
- **Wire append-only**: current max `PropId` is `KB_TARGET = 181` (`native/include/lvjb/lvjb_batch.h:419`, `PropId.java:319`). New props append strictly at `>= 182`.
- **Framework/app boundary (lesson 161)**: generic UI capabilities (`VirtualKeyboard`, `FONT_METRICS` dispatch, hover/cursor, popover anchoring, `RichEdit` draw primitives) live in `io.lvjb.runtime` / `io.lvjb.ui` / `native/src/core/`; editor/app domain logic stays in each demo.

---

## 1. Detailed Design for the 7 Items

### Item 1: 虚拟键盘多焦点路由 (`KB_TARGET_FOCUSED` / Auto-Focus Routing)
- **Current limitation**:
  - `LVJB_PROP_KB_TARGET = 181` (`native/src/core/lvjb_widgets.c:440`) stores a single static `uint32_t target` node ID.
  - Apps with multiple inputs (Find, Replace, Sidebar Search, Command Palette, New File, Terminal, RichEdit) must bind `kbTarget` to a dummy root node and duplicate a manual focus router + string editor in Java (`EditorStore.handleVirtualKey`).
- **LVGL 9.6.1 public API citations**:
  - `include/lvgl/core/lv_group.h:77` — `lv_group_t * lv_group_get_default(void);`
  - `include/lvgl/core/lv_group.h:180` — `lv_obj_t * lv_group_get_focused(const lv_group_t * group);`
  - `include/lvgl/widgets/lv_textarea.h:82,95,101` — `lv_textarea_add_char`, `lv_textarea_delete_char`, `lv_textarea_delete_char_forward`
  - `native/src/core/lvjb_focus.c:58-65` — active keypad/encoder indevs hold the currently active `lv_group_t *` via `lv_indev_get_group(indev)`.
- **Proposed design**:
  - Define sentinel `KB_TARGET_FOCUSED = -1` (`0xFFFFFFFFu` on wire; zero new `PropId` needed — reuses `LVJB_PROP_KB_TARGET = 181`!).
  - In `kb_route_cb` (`native/src/core/lvjb_widgets.c:386`), when `s->target == KB_TARGET_FOCUSED`:
    1. Resolve the active focused `lv_obj_t *focused` from the active keypad indev's group (`lv_indev_get_group` → `lv_group_get_focused`, fallback `lv_group_get_default()`).
    2. **If `focused` is an `lv_textarea`**: directly call `lv_textarea_add_char` / `lv_textarea_delete_char` (for printable/Backspace) and send `LV_EVENT_KEY` (for Enter/Esc/arrows) so native `lv_textarea` caret, selection, and `LV_EVENT_VALUE_CHANGED` work natively with zero Java string-splicing!
    3. **Otherwise** (e.g. `RichEdit` or focusable `Terminal` box): look up `focused`'s `java_id` in `lvjb_registry` and emit `LVJB_REC_INPUT / LV_EVENT_KEY` to that `java_id`.
  - Java API: `El.kbTargetFocused()` (sets `PropId.KB_TARGET = -1`) and `VirtualKeyboard.renderFocused(w, h)`.
  - **Backward compatibility**: positive `kbTarget(nodeId)` keeps exact existing behavior.

---

### Item 2: 可拖拽悬浮虚拟键盘 (`DraggableFloating` / `El.draggableOverlay`)
- **Current limitation**:
  - Lesson 155: `lv_keyboard` placed as an absolute `x/y` child without `.floating(true).align(BOTTOM_MID)` renders an empty panel; apps must manually build a wrapper card + drag handle + `PRESSED/PRESSING/RELEASED` anchor math + clamping in their MVI Store (`EditorView.java:57-109`).
- **LVGL 9.6.1 public API citations**:
  - `include/lvgl/core/lv_obj.h:71` — `LV_OBJ_FLAG_FLOATING = (1u << 18)`
  - `include/lvgl/indev/lv_indev.h:326` — `lv_indev_get_point(indev, &p)` (absolute screen coords when `local_coords == false`).
- **Proposed design**:
  - Pure Java framework helper in `io.lvjb.ui`:
    1. **`El.draggableHeader(...)` / `DraggableOverlay` controller** (or built into `VirtualKeyboard`): encapsulates `State<Integer> x, y` (default `-1` = bottom-center), drag anchor offset, viewport clamping `[minX..maxX, minY..maxY]`, and absolute-coord `PRESSED/PRESSING/RELEASED` handling.
    2. **`VirtualKeyboard.renderDraggable(int W, int H, int width, int height, ...)`**: renders the Fluent/themed floating card with a `30px` drag handle bar + close button + inner `El.keyboard().floating(true).align(BOTTOM_MID)` using `kbTargetFocused()` (Item 1) or explicit `targetNodeId`.
    3. Zero C changes needed (proven in `CodeEditorApp` Lesson 167 for both mouse and touch drag).

---

### Item 3: 物理键盘 `Enter` 误触发负坐标 `PRESSED` (Filter Non-Pointer `indev` in C)
- **Current limitation**:
  - In `native/src/core/lvjb_events.c:106-123`, `LV_EVENT_PRESSED / PRESSING / RELEASED / CLICKED` call `lv_indev_get_point(lv_indev_active(), &p)` unconditionally.
  - When a physical keyboard sends `LV_KEY_ENTER`, LVGL synthesizes `LV_EVENT_PRESSED` / `LV_EVENT_CLICKED` with `lv_indev_get_type(indev) == LV_INDEV_TYPE_KEYPAD`, whose `point` is `(0, 0)`. With `POINTER_LOCAL = 1`, `p.x - coords.x1` produces **negative coordinates** (`-393, -86`), causing cursor jumps to `(0, 0)` unless every app manually writes `if (px < 0 || py < 0) return;`.
- **LVGL 9.6.1 public API citations**:
  - `include/lvgl/indev/lv_indev.h:32` — `LV_INDEV_TYPE_POINTER`
  - `include/lvgl/indev/lv_indev.h:132` — `lv_indev_t * lv_indev_active(void);`
  - `include/lvgl/indev/lv_indev.h:230` — `lv_indev_type_t lv_indev_get_type(const lv_indev_t * indev);`
- **Proposed design**:
  - In `native/src/core/lvjb_events.c:106-123`:
    - Check `lv_indev_type_t itype = indev ? lv_indev_get_type(indev) : LV_INDEV_TYPE_NONE;`.
    - When `s->local_coords` is `true` (widget explicitly subscribed to pointer coordinates) AND `itype != LV_INDEV_TYPE_POINTER` (i.e. `LV_INDEV_TYPE_KEYPAD` / `ENCODER`), **suppress** synthetic `PRESSED / PRESSING / RELEASED / CLICKED` pointer records (or set `payload0 = payload1 = INT32_MIN`? **Recommended**: suppress when `local_coords == true && itype == LV_INDEV_TYPE_KEYPAD`, while still delivering `CLICKED` on regular buttons where `local_coords == false` so keyboard Enter still activates buttons!).
  - C unit test: send `LV_KEY_ENTER` to a `POINTER_LOCAL=1` RichEdit → assert `LV_EVENT_KEY` arrives and ZERO synthetic `PRESSED`/`CLICKED` arrive; send `LV_KEY_ENTER` to a normal `POINTER_LOCAL=0` button → assert `LV_EVENT_CLICKED` still fires.

---

### Item 4: 当前行高亮与行号随滚动对齐 (Native C `CURRENT_LINE_STYLE` in `lvjb_richedit.c`)
- **Current limitation**:
  - `RichEditView` currently renders the current-line highlight band as an external sibling `El.box()` and forces a Java re-render on every pixel of native scroll (`scrollYState`) just to reposition the band and gutter labels.
- **LVGL 9.6.1 public API citations**:
  - `native/src/core/lvjb_richedit.c:320-358` — `re_draw_cb` already runs on `LV_EVENT_DRAW_POST` with exact `cc` (content coords), `sx/sy` (scroll offsets), `lh` (line height), and `s->cur_line`.
- **Proposed design**:
  - Append wire prop **`LVJB_PROP_CURRENT_LINE_BG = 182`** (BLOB 8B: `argb u32 | opa u8 | enabled u8 | pad u16`; or `I32` with `opa` in alpha byte — **Recommended**: 8B BLOB matching `CURSOR_POS` style, or packed ARGB where alpha `0` = disabled, `1..255` = `lv_opa_t` — packed ARGB `I32` is even simpler and zero-alloc!).
  - In `lvjb_richedit.c` `re_draw_cb`:
    - Before drawing selection rects and caret, if `s->cur_line_opa > 0`, draw a full-width rect `[cc.x1, cc.x2]` at `y1 = cc.y1 + cur_line * lh - sy`, `y2 = y1 + lh - 1` (clipped to `cc`)!
    - Because it draws **inside** the `RichEdit` widget itself, LVGL native scrolling moves the highlight band at **60fps with ZERO Java re-render and ZERO pixel lag**!
  - For the **line-number gutter**: keep `RichEditView`'s pixel-accurate `scrollYState` alignment (or let `RichEditView` render the gutter inside a synced native scroll container so even gutter scrolling has zero lag — see Open Question #2).
  - Java API: `El.currentLineBg(int argb)` (alpha byte = opacity, `0` disables).

---

### Item 5: 鼠标 Hover 态与光标形状 (`LV_STATE_HOVERED` + System Cursor Shape)
- **Current limitation**:
  - Desktop buttons, tabs, list rows, drag handles, and text areas show no hover feedback and keep the default arrow cursor everywhere.
- **LVGL 9.6.1 public API citations**:
  - `include/lvgl/core/lv_obj_style.h:40` — `LV_STATE_HOVERED = 1 << 6` (already mapped in `StyleDescriptor.STATE_HOVERED = 32` at `StyleDescriptor.java:43`!).
  - `include/lvgl/core/lv_obj.h:470,753` — `LV_STATE_HOVERED` is updated by LVGL pointer indev when hover detection is enabled (verify `LV_USE_INDEV_HOVER` / pointer `lv_indev_t` hover state in LVGL 9.6.1).
  - `native/src/port/lvjb_port_sdl.c:43` / `lvjb_port_win32.c` — SDL3 provides `SDL_CreateSystemCursor(SDL_SYSTEM_CURSOR_*)` + `SDL_SetCursor(...)`; Win32 provides `LoadCursor(NULL, IDC_*)` + `SetCursor(...)`.
- **Proposed design**:
  - **Part A — Hover styling (zero new wire prop needed if `STYLE_EXT` already supports `STATE_HOVERED`!)**:
    - Verify `native/src/core/lvjb_style.c` decodes `STATE_HOVERED` → `LV_STATE_HOVERED` and add ergonomic Java helpers on `El`: `.hoveredBgColor(int argb)`, `.hoveredTextColor(int argb)`, `.hoveredBorderColor(int argb)`.
  - **Part B — Cursor shape (`LVJB_PROP_CURSOR_SHAPE = 183`, I32)**:
    - Enum `CursorShape`: `DEFAULT = 0` (arrow), `POINTER = 1` (hand), `TEXT = 2` (I-beam), `MOVE = 3` (all-scroll/move), `EW_RESIZE = 4`, `NS_RESIZE = 5`, `CROSSHAIR = 6`, `NOT_ALLOWED = 7`.
    - C side stores `cursor_shape` per `lv_obj_t *` in a small side table (or user-data registry), and on pointer hover/enter (or per-tick hit-test of hovered obj in `lvjb_port_win32.c` / `lvjb_port_sdl.c`), calls the port hook `lvjb_port_set_cursor(shape)` (no-op in headless port).
  - Java API: `El.cursor(CursorShape.POINTER)` / `El.cursor(CursorShape.TEXT)` / `El.cursor(CursorShape.MOVE)`.

---

### Item 6: `FONT_METRICS` 事件易被提前消费 (First-Class `EventDispatcher` Routing)
- **Current limitation**:
  - `EventDispatcher.dispatch()` (`EventDispatcher.java:126-160`) only routes `TYPE_CHART_*`, `TYPE_ANIM`, and `byNode` (`LV_EVENT_*`). `EventRecord.TYPE_FONT_METRICS (11)` falls through and is silently discarded!
  - Because `HostPump.tick()` drains `pollEvents` and passes records to `host.frame(records)` → `dispatcher.dispatch(records)`, any app using `HostPump` loses `FONT_METRICS` unless it bypasses `HostPump` with a custom `tickUnified` loop (`CodeEditorApp.java`).
- **Proposed design**:
  - Pure Java framework fix (zero C/wire changes):
    1. In `EventDispatcher.java`: add `onFontMetrics(int nodeId, Listener l)` / `offFontMetrics(int nodeId, Listener l)` (and clean up in `forgetNode(nodeId)`), dispatching `r.recordType == EventRecord.TYPE_FONT_METRICS` directly to subscribed listeners!
    2. In `El.java`: add `El.onFontMetrics(PointHandler h)` (using sentinel bit `FONT_METRICS_BIT = 1 << 22`, forwarding `(advance, lineHeight)` to `h.onPoint(ev.payload0, ev.payload1)`), wired in `Host.installHandlers` just like `CHART_PRESSED_BIT`.
  - Result: `CodeEditorApp` and `CodeEditorDemo` can use standard `HostPump.tick()` with zero custom polling loop, and lazy-mounted editors (opened from Welcome Screen) never miss `FONT_METRICS`!

---

### Item 7: 底部状态栏弹窗锚定定位 (`El.popover` Anchoring & Screen Clamping)
- **Current limitation**:
  - `OverlaysView.statusFlyout` manually mirrors `StatusBarView`'s pixel math (`roX`, `langX`, `encX`, `indX`) to position popups above StatusBar buttons.
  - Framework already has `El.popover(open, anchor, lvAlign, ofsX, ofsY, onDismiss, content)` (`El.java:945`) and `PropId.ALIGN_TO = 168`, which align a floating card relative to a live `Node` anchor and clamp within the viewport!
- **Proposed design**:
  - Verify `ALIGN_TO` (`native/src/core/lvjb_core.c` / `lvjb_display.c`) clamps both X and Y cleanly inside the screen bounds (including `LV_ALIGN_OUT_TOP_MID`, `LV_ALIGN_OUT_TOP_RIGHT`, `LV_ALIGN_OUT_TOP_LEFT`, `LV_ALIGN_OUT_BOTTOM_LEFT`).
  - If `ALIGN_TO` clamping has any edge-case gap (e.g. parent-offset or margin clamping), fix it in `lvjb` once, then expose clean `El.popover(...)` / `AnchorRef` usage for all anchored menus & flyouts.

---

## 2. Wire Protocol Summary (Append-Only, Max was 181)

| PropId | Name | Type | Payload | Purpose |
|---:|---|---|---|---|
| `181` | `KB_TARGET` *(existing)* | `I32` | `nodeId` or `-1` (`KB_TARGET_FOCUSED`) | Item 1: auto-route virtual keyboard to focused widget |
| `182` | `CURRENT_LINE_BG` *(new)* | `I32` | Packed ARGB (`alpha=0` disables, `1..255` = `lv_opa_t`) | Item 4: native C current-line highlight in `lvjb_richedit.c` |
| `183` | `CURSOR_SHAPE` *(new)* | `I32` | `0..7` (`CursorShape` enum) | Item 5: native OS pointer cursor shape on hover |

*(Items 2, 3, 6, 7 require **zero** new `PropId`s!)*

---

## 3. Rollout Batches (Each Batch Passes Full Gate Before Next)

1. **Batch F1 (C + Java Core — Items 3, 6, 1)**:
   - Filter keypad-synthesized pointer events in `lvjb_events.c` when `local_coords == true` + C test.
   - Add first-class `TYPE_FONT_METRICS` dispatch in `EventDispatcher` / `Host` / `El.onFontMetrics` + JUnit tests.
   - Add `KB_TARGET_FOCUSED (-1)` in `lvjb_widgets.c` + `El.kbTargetFocused()` + C test & JUnit test.
2. **Batch F2 (C + Java Rendering & Desktop UX — Items 4, 5)**:
   - Add `LVJB_PROP_CURRENT_LINE_BG (182)` in `lvjb_richedit.c` + `El.currentLineBg` + C test & JUnit test.
   - Verify `LV_STATE_HOVERED` in `lvjb_style.c`, add `El.hoveredBgColor/TextColor/BorderColor`, add `LVJB_PROP_CURSOR_SHAPE (183)` + Win32/SDL port hooks + tests.
3. **Batch F3 (Java UI Helpers & Popover Audit — Items 2, 7)**:
   - Add `VirtualKeyboard.renderDraggable(...)` in `io.lvjb.ui` (reusable across all demos).
   - Verify & harden `El.popover(...)` + `ALIGN_TO` viewport clamping across top/bottom/left/right edges.
4. **Batch F4 (Cross-Demo Audit, Migration & Full Regression Gate)**:
   - Audit and migrate **all demos** in `java/src/demo/`:
     - `CodeEditorApp` & `CodeEditorDemo`: remove `tickUnified` workaround (use `El.onFontMetrics`), remove `px < 0 || py < 0` guards, use `KB_TARGET_FOCUSED` + `VirtualKeyboard.renderDraggable`, use native `currentLineBg`, add hover & cursor shapes (`POINTER`/`TEXT`/`MOVE`), migrate StatusBar flyouts to `El.popover(anchor, ...)`.
     - `Win11PaintApp` (`PaintOverlays`, `PaintCanvasView`, `PaintInspector`): audit `PRESSED/PRESSING` pointer handling, popovers/menus, hover states, and `CROSSHAIR`/`POINTER` cursor shapes.
     - `Win11ExplorerApp` & `Win11SettingsApp`: add hover states + `POINTER`/`TEXT` cursor shapes, audit menus/popovers.
     - `WidgetsDemo`, `HmiConsoleApp`, `SchneiderConfigApp`, `SmartHomeApp`, `TrendApp`: audit keyboard, popovers, hover states, and `PRESSED` handlers; migrate any matching workarounds.
   - **Full Regression Test Matrix**:
     - C `ctest` (when C toolchain is available; rebuild both headless & Win32/SDL native libs!)
     - `javac --release 11` + `check-base-only`
     - Full JUnit 5 scan (all 58+ containers)
     - `DEMO_SELFTEST=1` + live smoke check for **every single demo** (`CodeEditorApp`, `Win11ExplorerApp`, `Win11PaintApp`, `Win11SettingsApp`, `HmiConsoleApp`, `SchneiderConfigApp`, `SmartHomeApp`, `TrendApp`, `WidgetsDemo`).

---

## 4. Open Questions (Please Confirm Before Implementation)

1. **C native rebuild on Windows**: Do we have the Win32 CMake/MSVC/MinGW toolchain ready on this host to rebuild `lvjb_native.dll` for Items 1, 3, 4, 5, or should we verify `cmake --build build/win-win32` first?
2. **Item 4 (Gutter scroll sync)**: Should we keep the gutter as Java `El.label()`s (now only updating on scroll while the current-line highlight band moves natively in C at 60fps), or also move gutter line-number drawing into C (`lvjb_richedit.c`)? *(Recommended: keep gutter in Java + move current-line band to C — keeps `RichEdit` widget generic and avoids coupling line-number formatting into C.)*
3. **Item 5 (Cursor shapes on SDL vs Win32)**: Should `CURSOR_SHAPE` be implemented for both `lvjb_port_win32.c` and `lvjb_port_sdl.c` (with no-op in `lvjb_port_headless.c`)? *(Recommended: yes, both Win32 and SDL3 have 5-line system cursor APIs.)*
4. **Item 1 (`KB_TARGET_FOCUSED` with `lv_textarea`)**: When a `lv_textarea` is focused, should `kb_route_cb` call `lv_textarea_add_char` / `lv_textarea_delete_char` directly in C (native caret/selection support + fires `VALUE_CHANGED` to Java), while non-textarea widgets (`RichEdit`, `Terminal`) receive `LV_EVENT_KEY`? *(Recommended: yes — cleanest native behavior for every demo.)*
