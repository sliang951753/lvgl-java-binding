# LVGL 9.6.1 bugs found by lvgl-java-binding (with workarounds)

Bugs confirmed against the vendored LVGL 9.6.1 tree (`build/lvgl-961/`),
each reproduced by a binding regression test. Workarounds live in the
binding; **no vendored LVGL source is patched**. Upstream reports are
welcome — file each as a separate issue against `lvgl/lvgl`.

---

## 1. `lv_vector_path_append_arc`: last quadrant collapses at 90° multiples

**Symptom.** An arc whose sweep is an exact multiple of 90° (90, 180,
270…) loses its final quadrant: the arc renders ~90° short, or the last
segment collapses to a point. A 270° gauge face renders as 180°.

**Root cause.** `src/draw/lv_draw_vector.c`,
`lv_vector_path_append_arc()` splits the sweep into ≤90° segments and
computes the LAST segment's sweep as `fmodf(sweep, 90°)`. For an exact
multiple the float remainder is ~1e-7 (positive sweep) or ~90−ε
(negative sweep) instead of 90, so the final `append_arc` call draws a
degenerate segment.

**Workaround (binding).** `native/src/core/lvjb_vector.c`, compile
stage, `LVJB_DL_APPEND_ARC`: nudge exact multiples off the boundary by
0.001° before calling LVGL:

```c
float rem = fmodf(fabsf(sweep), 90.0f);
if (rem < 0.01f || rem > 89.99f)
    sweep += (sweep >= 0 ? 0.001f : -0.001f);
```

Visually identical (0.001° at r=100 is 0.0017 px), numerically stable.

**Regression.** `test_stroke_open` (180° arc: apex pixel painted, both
endpoint caps painted) — without the nudge the arc ends 90° early.

**Upstream fix sketch.** Compute the last segment as
`sweep - 90° * floorf(sweep / 90°)` with an epsilon snap, or special-case
`fmodf(...) < ε → 90°`.

---

## 2. `lv_draw_vector_dsc_set_stroke_dash`: silent no-op on a fresh dsc

**Symptom.** Calling `lv_draw_vector_dsc_set_stroke_dash(dsc, pattern,
n)` as the FIRST dash call on a freshly created dsc does nothing — the
stroke renders solid, no error, no log.

**Root cause.** The dsc's `stroke_dsc.dash_pattern` is a zeroed
`lv_array_t` with `inner_alloc == false`. The setter's `lv_array_resize`
refuses to grow an array it does not own, and the failure is swallowed.
Only a prior `lv_array_init` (which any earlier successful dash call
performs) makes subsequent calls work.

**Workaround (binding).** Prime with a zero-count call first:

```c
lv_draw_vector_dsc_set_stroke_dash(dsc, pattern, 0);  /* runs lv_array_init */
lv_draw_vector_dsc_set_stroke_dash(dsc, pattern, n);  /* now sticks */
```

The binding currently does not emit dash patterns for open strokes (see
bug 3 — the dash pipeline turned out NOT to be needed), but any future
`Stroke.dash` replay must keep the priming call.

**Regression.** Verified by task-list introspection during the op-44
investigation (dash count stayed 0 without priming, 2 with). The
permanent guard is the `strokeExt` wire path; add a pixel test when
dash rendering ships.

**Upstream fix sketch.** `lv_array_init` the dash pattern in
`lv_draw_vector_dsc_init` (or on first use inside the setter).

---

## 3. ThorVG SW stroke: solid pipeline closes open contours (chord artifact)

**Symptom.** Stroking an OPEN path (gauge arc, polyline) with the SOLID
stroke pipeline paints a chord between the endpoints — the arc looks
like a closed "D". `DrawScope.drawLine`/`drawArc` showed a diameter line
across the gauge.

**Root cause.** Two layers conspire:

1. The binding's canonical builder order is `…stroke…close()`, and the
   C compile stage used to translate CLOSE into
   `lv_vector_path_close(path)` — baking a real Close command into the
   path BEFORE the stroke flush copied it.
2. Even with a genuinely open path, ThorVG's SW solid-stroke export
   (`tvgSwStroke.cpp`) joins contour ends when the outline's `closed`
   flag is set; the dash pipeline (`tvgSwShape.cpp` `_outlineEnd`)
   keeps `closed=false`. An initially promising workaround — force the
   dash pipeline with an over-long dash — still showed the chord
   because of (1): the Close was already inside the path data.

**Workaround (binding).** New wire op **44 `STROKE_OPEN`** (append-only,
same payload as STROKE 8). The fix is at COMPILE time, not replay:

- `STROKE_OPEN` sets `path_open = true`;
- the matching `CLOSE` then SKIPS `lv_vector_path_close(path)` — the
  path data itself stays open, so the solid pipeline exports
  `closed=false` and `_endSubPath` emits caps instead of a chord;
- replay flushes the open path at the STROKE_OPEN op and drops the
  pointer so the later CLOSE cannot re-add it.

Java: `DrawScope.drawArc/drawLine` and stroke-only `drawPath` emit op 44;
filled paths keep the legacy close-then-fill order (fillGrad needs a
closed path — see design.md lesson 66).

**Regression.** `test_stroke_open`: 180° top-half arc, width 6. Legacy
STROKE(8) paints the chord midpoint (100,60); STROKE_OPEN(44) leaves it
background while apex (100,10) and both endpoint caps stay painted.
Java byte-level: `CanvasContractTest.drawArcEmitsStrokeOpen44` etc.

**Upstream note.** This is arguably a binding-protocol issue rather than
an LVGL bug — but the ThorVG solid-stroke behavior (open contours with
`closed=true` outlines) is worth an upstream discussion: path Close
semantics vs. stroke cap joining are conflated.

---

## Non-bugs investigated along the way (do not re-report)

- **"TRANSFORM has no effect"** (external review): misdiagnosis — the
  affine→lv_matrix mapping is row-major with e/f translation; covered by
  `test_d0_scope_transform`.
- **Stray scrollbars / white theme borders on plain containers**: LVGL
  default theme behavior, not a bug. The binding now exposes props
  **125 SCROLL_MODE** (`lv_dir_t`) and **126 SCROLLBAR_MODE**
  (`lv_scrollbar_mode_t`) so declarative UIs can opt out explicitly
  (C2-resettable; defaults 15/3 mirror the theme).
- **`lv_obj_set_align` vs `lv_obj_align`**: both set the style align;
  `lv_obj_align` additionally zeroes x/y. Centering a label requires
  `LV_SIZE_CONTENT` size (`Layout.contentSize()`), not a full-size box —
  theme pads otherwise offset the text.
- **"ref_demo is half-frozen / tabs don't switch / wheel does nothing"**
  (W5 parity sessions): THREE separate causes, none in the binding.
  (1) The old ad-hoc ref_demo build compiled the demo sources without
  `LV_USE_DEMO_WIDGETS=1` reaching every TU and/or without
  `-DLVJB_PORT_SDL=1` — rebuild ONLY via `tools/build-ref-demo.sh`,
  which compiles demos fresh against `build/refconf` and links the
  cm-sdl LVGL libs (built with the SDL define). (2) LVGL's SDL mouse
  handler calls `lv_indev_read` synchronously per SDL event; xdotool
  `click` (down+up ~12ms apart) can collapse into one 5ms poll batch
  and lose the CLICKED edge — press styling and drags still work, which
  makes it look like "hit-test broken". Hold synthetic clicks >=150ms
  (`mousedown; sleep 0.6; mouseup`). (3) `LV_SDL_MOUSEWHEEL_MODE=ENCODER`
  routes the wheel to an ENCODER indev with no group assigned in the
  stock demo — wheel scrolling is a no-op BY DESIGN; drag-scroll works.
  With all three understood, the reference is fully live: tab switches,
  drag scroll, slider drag, and the Analytics gauges animate in place
  (idle-diff bbox non-empty on the gauge row).
- **Analytics gauges "missing"**: they are BELOW the fold at 1280x720 —
  Monthly Target (concentric arcs), Sessions and Network Speed (scales
  with needles) only appear after drag-scrolling down. Screenshot
  comparisons must scroll to them first.
