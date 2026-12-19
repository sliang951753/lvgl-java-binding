# Plan: Unified Draw Primitives + Canvas (D-batches)

Status: approved direction (user, 2026-12-19):
> 先把基础绘图补足，区分 lvgl 原生的绘制以及 vector 部分。便于将来在 Java 侧
> 直接自绘新的部件。canvas 属于带缓冲的画布，理论上应该复用所有绘图指令，
> 但是会多提供一个缓冲。缓冲可以作为图片再导入。

## Architecture: two command families, one replay engine

LVGL itself splits drawing into two families; the binding mirrors that split
instead of forcing everything through vector paths:

| Family | LVGL draw tasks | Strengths | Commands |
|--------|-----------------|-----------|----------|
| **VECTOR** (existing v1) | `lv_draw_vector` + ThorVG paths | beziers, affine transform, fill/stroke of arbitrary paths | PATH_BEGIN/MOVE_TO/LINE_TO/QUAD_TO/CUBIC_TO/CLOSE/FILL/STROKE/TRANSFORM (ops 1–9) |
| **NATIVE** (new, ops 16+) | `lv_draw_rect/arc/line/label/image` | rounded rects, gradients, shadows, text with font chain, image decode/transform — all the optimized widget-grade rasterizers | RECT/ARC/LINE/TEXT/IMAGE (below) |

Both families live in the SAME display-list blob (`PropId.DISPLAY_LIST`),
version stays 1, op space is append-only: vector keeps 1–9, native starts at
16 (gap reserved for future vector ops 10–15, e.g. FILL_GRAD on paths).
One compile-once/replay engine (`lvjb_vector.c`) dispatches per op; content
hashing, DRAW_MAIN replay, transform handling all reused unchanged.

Java side: `DisplayList.Builder` gains native-draw methods next to the path
methods — one builder, one blob, explicit naming (`rect(...)`, `arcDraw(...)`,
`text(...)`, `imageDraw(...)` vs path ops). This is the foundation for
"自绘新部件": a custom Java widget = OBJ/VECTOR node + a display list mixing
both families, no C changes per widget.

## D1: native draw commands (wire ops 16–20) — DONE

Status: implemented + verified (Java 94/94, ctest 2/2 with draw-task-count
assertions, NativeDrawExample headless + real X11 render screenshot-checked).
Bonus fix: M4b vector paths were never submitted (missing lv_draw_vector
finalization) — caught by the new VECTOR task-count assertion, see design
lesson 29.

All coordinates object-local (same as vector ops). Colors ARGB u32.

```
RECT (op 16, 33B):   f32 x, y, w, h | i32 radius | u32 bg_argb |
                     u8 grad_dir (0 none,1 VER,2 HOR) | u32 grad_argb |
                     u32 border_argb | i32 border_w | u8 border_side_full(1)
                     -> lv_draw_rect_dsc_t (bg+grad+border+radius)
ARC  (op 17, 26B):   f32 cx, cy | i32 radius | f32 start_deg, end_deg |
                     i32 width | u32 argb | u8 rounded_caps
                     -> lv_draw_arc_dsc_t
LINE (op 18, 22B):   f32 x1, y1, x2, y2 | i32 width | u32 argb | u8 rounded
                     -> lv_draw_line_dsc_t (straight line; polylines stay
                        vector or W0 LINE widget)
TEXT (op 19, var):   f32 x, y | u8 font_size_id (montserrat 12..28) |
                     u8 align | u16 letter_space? NO — keep v1 minimal:
                     f32 x, y | u8 font_id | u8 pad | u16 len | u32 argb |
                     len bytes UTF-8 (no NUL)
                     -> lv_draw_label_dsc_t; text heap-copied at compile,
                        freed with compiled_dl (same discipline as points)
IMAGE (op 20, var):  f32 x, y | i32 zoom (256=100%) | i32 angle (0.1 deg) |
                     u16 len | len bytes fs path ("A:..." or "J:...")
                     -> lv_draw_image_dsc_t; src resolved via LVGL fs at
                        compile time; path heap-copied. Jar assets work
                        for free ('J:' driver).
```

C: extend `lvjb_vector.c` compile/replay switch; new dsc types are stack
locals per replay (LVGL copies into draw tasks). TEXT/IMAGE strings owned by
compiled_dl, freed in `compiled_free`.

Java: `DisplayList.Builder.rect/arcDraw/lineDraw/text/imageDraw` + byte-level
tests. C tests: draw-task type counts + dsc field spot checks via
DRAW_MAIN capture (existing vector-test pattern).

Example: `NativeDrawExample` — one VECTOR node mixing RECT(rounded+gradient)
+ ARC + LINE + TEXT + IMAGE('J:' asset) + existing path ops.

## D2: CANVAS widget (id 40) — buffered target, same commands

```
WidgetType.CANVAS = 40 (append; 40 is free — last used 39 LOTTIE)
Props (append from 118; 114..116 D1b clip control, 117 D1c INVALIDATE_AREA):
  CANVAS_BUFFER = 118  BLOB: w i32 | h i32 | cf u8 (0 ARGB8888) | pad3
                       -> C allocates lv_draw_buf_create, lv_canvas_set_buffer
  DISPLAY_LIST  = 21   (REUSED — same blob, same engine)
  CANVAS_CLEAR  = 119  I32 argb: fill background + drop retained list
```

Replay path: on DISPLAY_LIST set, C compiles once (shared cache), then
`lv_canvas_init_layer` -> replay all ops into the layer -> 
`lv_canvas_finish_layer`. Retained: re-render on invalidation is a no-op
(buffer already holds pixels); list change re-renders buffer.

Buffer-as-image (user requirement): `lv_canvas_get_image()` returns
`lv_image_dsc_t*`. Expose via asset-style indirection, zero upcalls:
```
  CANVAS_EXPORT = 120  STR name: registers the canvas's lv_image_dsc_t in
                       the asset table under "C:<name>"; IMAGE/IMAGEBUTTON/
                       draw IMAGE op can use src "C:<name>".
                       Lifetime: export holds a ref on the canvas node;
                       deleting the canvas unregisters the name (registry
                       forget hook), in-flight image users keep the dsc
                       alive via existing refcount discipline.
```
('C:' is a name prefix inside the existing asset lookup, NOT a new fs
driver — the dsc is already decoded pixels, no fs involved. IMG_SRC setter
gains a branch: "C:" -> lv_image_set_src(dsc) instead of file path.)

Java: `Canvas` helper (buffer/clear/export descriptors) + tests.
C tests: buffer alloc, pixel spot-check after RECT replay (get_px),
export -> IMAGE src resolves, canvas delete unregisters.
Example: `CanvasExample` — draw primitives into canvas, export "C:thumb",
show it in an IMAGE widget scaled/rotated (buffer reused as image proof).

## Out of scope (explicitly deferred)

- FILL_GRAD on vector paths (op 10 reserved) — native RECT covers gradients
  for now; ThorVG gradient fill needs its own dsc plumbing.
- Shadows in RECT op (style layer SHADOW already exists; add later if
  custom widgets need it inside display lists).
- Canvas pixel readback to Java (get_px upload) — event-channel design
  needed, separate batch if requested.
- W5 media leftovers (ffmpeg etc.) unchanged.

## Verification per batch (unchanged discipline)

C assertions + Java byte-level tests + one runnable example + README row +
design.md lessons; single commit per batch, all green before next.