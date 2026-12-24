# Design v2: Chart area fill as a declarative series style (same-pass rendering)

Status: IMPLEMENTED (supersedes the sibling-overlay design for chart fills).
Result: ctest 2/2 (incl. scroll-shift sync proof), Java 256/256, examples /
SDL smoke / base-only green. Analytics parity 20.47% → **12.55%** (baseline
20.13%); Profile 0.000%, Shop 7.24% unchanged. Palette switch now costs 2
per-node UPDATEs (was 3): the fill reads series color at draw time.
Scope: targeted fix for "gradient fill desyncs from the line while moving/scrolling".

## 1. Problem statement

Analytics trend charts show a gradient area fill under each line. In the current
binding the fill is a **sibling VECTOR canvas** whose display list is recomputed
in Java from mirrored state (CHART_GET_POINTS pull + REC_SCROLL events).

Two independent clocks:

| | line (chart self-draw) | fill (overlay canvas) |
|---|---|---|
| drawn by | C, every DRAW_MAIN frame | C replay of a Java-built blob |
| position source | `obj->coords` + `scroll_left` read **at draw time** (`lv_chart.c:1068`) | Java state, updated **after** events round-trip |
| during scroll/anim | moves every frame | lags ≥1 frame; REC_SCROLL is coalescible (drops frames) |

Scrolling moves children synchronously (`lv_obj_scroll.c:475
lv_obj_move_children_by`) *before* LV_EVENT_SCROLL is sent, so any event-mirrored
overlay is structurally one beat behind, and double-subtracts scroll. No amount
of offset tuning fixes this; the architecture is the bug.

## 2. What native LVGL actually provides

Verified against the vendored 9.6.1 sources:

* `lv_chart.c` draws lines/points/bars only. **There is no gradient area fill in
  the native chart widget.**
* The official widgets demo adds the fill itself in
  `lv_demo_widgets_analytics.c:601` `chart_event_cb`, on
  **LV_EVENT_DRAW_TASK_ADDED**: when the chart's line draw task appears, the
  callback reads the task's *actual* `draw_line_dsc->points` and emits, into the
  **same layer, same draw pass**:
  - one `lv_draw_triangle` per segment (vertical grad, per-stop
    `opa = 255 - (y - coords.y1)*255/height`),
  - one `lv_draw_rect` from `max(p1.y,p2.y)` to `coords.y2` (vertical grad,
    top opa matched to the triangle, bottom opa 0).

Because the fill consumes the very same point array the line consumes, in the
same frame, sync is not "maintained" — it is **impossible to desync**.

## 3. Prior art: how Compose and SwiftUI solve "widget lacks a decoration"

* **Jetpack Compose** — `Modifier.drawBehind { … }` / `DrawScope`: custom
  drawing is a *modifier on the same layout node*, executed inside that node's
  own draw pass with its own size/position. Chart libraries (e.g. Vico) draw
  area fills with `Path` + `Brush.verticalGradient` in the same scope as the
  line. Nobody mirrors geometry into a sibling composable.
* **SwiftUI** — Swift Charts: `AreaMark(...).foregroundStyle(
  LinearGradient(...))`. The fill is a **declarative style of the mark itself**,
  rendered by the chart in its own pass. `.overlay {}` likewise attaches to the
  same view's geometry, never to an event feed.

Common principle: **the decoration is a declarative property of the data
series, rendered in the series' own draw pass — one geometry source, one
clock.** That is exactly the shape of LVGL's DRAW_TASK_ADDED hook.

## 4. Design

### 4.1 Public API (Java)

New append-only prop:

```
PropId.CHART_AREA_FILL = 152   // u32 bitmask, bit i = fade-fill series i
```

Usage (generic, any LINE/CURVE chart):

```java
El.of(WidgetType.CHART.wire)
  .prop(PropId.SERIES, seriesBlob)
  .prop(PropId.CHART_AREA_FILL, 0b11)   // fill both series
```

Semantics: "fade this series' color from the line down to the chart's bottom
edge, opacity decreasing linearly with y" — the direct analogue of
`AreaMark + LinearGradient` / `drawBehind + verticalGradient`. Series color,
geometry, height, scroll all come from the chart itself; nothing to configure.

### 4.2 Wire

Append-only: one new prop id (152), value = existing u32 encoding. No SERIES
blob change, no new record type, no new event. REC_SCROLL / CHART_GET_POINTS
remain as generic primitives for other consumers.

### 4.3 C side (zero upcalls, zero demo knowledge)

* Registry entry gains `uint32_t fill_mask`.
* Applying prop 152: store mask; if nonzero and no cb attached, attach one
  `lv_obj_add_event_cb(chart, area_fill_cb, LV_EVENT_DRAW_TASK_ADDED, …)`;
  if zero, remove cb.
* `area_fill_cb` is a faithful, generic port of the official demo algorithm
  (§2): guard `part == LV_PART_ITEMS && line_dsc`, resolve series via
  `base_dsc->id1`, loop segments, emit triangle + rect with per-stop opa into
  `base_dsc->layer`. Uses only public LVGL API.
* The hook **never crosses the C/Java boundary**: no points are sent to Java,
  no Java code runs at draw time. The earlier rejection of DRAW_TASK_ADDED
  assumed an upcall/mirror design; a declarative fill implemented wholly in C
  does not have that cost. Red line intact: JNI stays at 4 methods.

### 4.4 Demo migration (consumer only)

* Delete `visOverlay` / `revOverlay` sibling canvases, `visScrollX/revScrollX`
  state, the REC_SCROLL subscription used for mirroring, and the
  CHART_GET_POINTS pull used for overlay geometry.
* Add `.prop(PropId.CHART_AREA_FILL, …)` to both charts. Net code **deletion**.
* Pressed-point feedback (white ring / value bubble / bar shadow, props
  150/151, REC 8/9) is unaffected.

### 4.5 What we keep from the previous rounds (all generic, all still correct)

* pull suppression-window fix + echo-control C assertion (real bug, real test)
* LinkedHashMap declaration-order fix, empty-display-list fix, SCROLL
  primitive, TRIANGLE per-stop opa / LINEAR replay (other consumers).

## 5. Verification plan

1. **C, red first**: chart + fill mask → render → assert pixels below the line
   are tinted and above are not; then `lv_obj_scroll_by` + render → assert the
   tinted column profile **equals** the line's column profile shifted by the
   same scroll delta (same-frame sync proof). Mask=0 → no tint, cb removed.
2. Java contract test for prop 152 encoding; base-only check.
3. Full gates: ctest, java tests, examples, sdl-smoke, parity. Expected:
   Analytics parity converges toward ~0 contribution from the fill (identical
   algorithm and identical inputs as the reference), well under the 20.13%
   baseline; segment banding disappears for the same reason.
4. Visual: scroll/fling the Analytics card in the SDL demo — fill and line
   move as one object.

## 6. Risks / notes

* DRAW_TASK_ADDED fires per draw task; cost is O(segments) per frame — same
  cost the official demo pays. No allocation in the cb.
* CURVE charts: line dsc points are the interpolated polyline, so the fill
  follows the curve exactly (better than the Java mirror ever could).
* If a future need arises for *custom* per-chart decorations beyond fade-fill,
  revisit then with a generic decoration DSL — not needed for this fix.
