# Widget completion plan (pre-M5)

Goal: expose every LVGL 9.6.1 widget that makes sense for this binding,
in dependency order, BEFORE starting M5 (EGL). One batch = one commit
(with its own tests + example rows), per the merge checklist in
`design-widget-extension.md`.

Rules that apply to EVERY batch:
- Wire IDs append-only (`WidgetType` from 11, `PropId` from 35).
- `lv_conf.h`: explicitly enable each `LV_USE_<WIDGET>` (no reliance on
  lv_conf_internal defaults).
- Each new widget: Java facade usage in an example + C assertions
  (create → set props → LVGL getters) + `tools/run-examples.sh` row.
- New LVGL enums → codegen extraction list, never hand-edit generated.
- Events: extend EventMask/C trampoline table only where the widget
  emits widget-specific codes (dropdown READY/CANCEL, textarea etc.).
- T2 composites (pure Java) need NO wire/C change — facade + example only.

---

## W0 — close the two hollow shells (DONE)

| item | work |
|------|------|
| IMAGE | `IMG_SRC` prop (STR path; enable `LV_USE_FS_POSIX` + drive letter), `IMG_ANGLE`/`IMG_ZOOM`/`IMG_PIVOT` (I32/BLOB); C vtable set_prop; test loads a real PNG (lodepng builtin) |
| LINE | `LINE_POINTS` prop (BLOB: count u16 + i16 x/y pairs, heap-owned like grid tracks, freed on replace/delete); test asserts point count + bbox |

Shipped: `IMG_SRC`(35 STR) / `IMG_ANGLE`(36) / `IMG_ZOOM`(37) /
`IMG_PIVOT`(38 BLOB) / `LINE_POINTS`(39 BLOB, float pairs, heap-owned,
registry-hook freed). `LV_USE_FS_POSIX` letter 'A' + `LV_USE_LODEPNG`.
`Media.java` helpers; C test decodes a real PNG (src_width>0), asserts
rotation/scale/pivot getters, point replace + delete; `ImageLineExample`.

## W1 — form basics (DONE)

dropdown (worked example in extension doc), textarea, keyboard,
roller, spinbox, buttonmatrix.

- Props: OPTIONS (STR "\n"-joined), SELECTED, ONE_LINE, DIR (dropdown);
  TEXT/ONE_LINE/PASSWORD/ACCEPTED (textarea); TEXTAREA attach (keyboard
  binds via node-id prop), MODE (roller), VALUE/MIN/MAX/DIGIT_FORMAT
  (spinbox), MAP (STR) + CTRL blob (buttonmatrix).
- Events: dropdown READY/CANCEL, textarea READY, keyboard READY/CANCEL,
  buttonmatrix VALUE_CHANGED (button index payload).
- lv_conf: LV_USE_DROPDOWN/TEXTAREA/KEYBOARD/ROLLER/SPINBOX/BUTTONMATRIX.
Shipped: widget ids 11..16, props 40..55, READY/CANCEL event bits 10/11.
Keyboard binds textarea BY NODE ID (KB_TEXTAREA). Roller mode sticky per
node (lvjb_forms.c). Buttonmatrix map heap-owned (LVGL keeps the pointer);
ctrl map copied by LVGL. Codegen: LvRollerMode/LvKeyboardMode/
LvButtonmatrixCtrl (+ eval_expr tolerates stray '='). VALUE_CHANGED
payloads extended to dropdown/roller/spinbox/buttonmatrix selections.
C test group + FormsTest (6) + FormExample. Java 58/58, ctest 2/2,
examples 11/11.

## W2 — containers & navigation

**9.6 deprecation finding:** `lv_list`, `lv_menu`, `lv_win` are marked
deprecated upstream ("build from flex column instead"). Per the extension
design (default to T2), these become PURE-JAVA composites — no wire/C
change: `Lists`/`Windows`/`Menus` facade helpers compose OBJ+LABEL+BUTTON
with flex. T1 here: tabview, tileview, msgbox, calendar (+headers).

Container-kind widget types: TAB_PAGE(17)/TILE(18) — CREATE materializes
the internal lv object (add_tab/add_tile) and registers it under the Java
node id, so children parent to it normally. Ids 19/20/23/24 stay RESERVED
(append-only rule: never reuse).

Shipped: TABVIEW(21)/TILEVIEW(22)/MSGBOX(25)/CALENDAR(26) + container
kinds TAB_PAGE(17)/TILE(18); props 56..69. Registry now records the
binding widget type (put_typed/type_of) — container kinds are class-wise
plain objs and class-only dispatch misrouted their TEXT prop. BUTTON got
a TEXT convenience (sets/creates first label child). T2 `Composites`
(list/window/menu) pure Java. Calendar highlight arrays heap-owned;
header added once per node. C nav test group + NavTest (7) +
NavigationExample. Java 65/65, ctest 2/2, examples 12/12.

## W3 — data display (T1)

chart, table, scale, span, arclabel, led, spinner.

- chart: TYPE/POINT_COUNT/RANGE props + SERIES blob (values i16 array,
  heap-owned); table: ROW/COL counts + CELL blob (row,col,text);
  scale: RANGE/SECTION blobs; span: SPAN_TEXT + per-span style via
  FONT prop (ties into M4d); arclabel: TEXT + angle props; led: COLOR/
  BRIGHTNESS; spinner: SPEED/TIME.
- Example: `DataDisplayExample` (chart with 2 series + table + scale +
  span rich text). Commit W3.

## W4 — media & code widgets (T1, external libs)

| widget | dependency | strategy |
|--------|-----------|----------|
| animimage | none (image src array) | straightforward |
| imagebutton | none | straightforward |
| qrcode | internal qrcodegen (no ext dep) | enable LV_USE_QRCODE |
| barcode | internal code128 (no ext dep) | enable LV_USE_BARCODE |
| gif | internal giflib wrapper | enable LV_USE_GIF |
| lottie | ThorVG already on | enable LV_USE_LOTTIE, src path |
| canvas | none, but Java-side pixel upload needs a PIXELS blob prop + draw-buffer story | do LAST in W4; may descope to T3-vector note |

- Example: `MediaExample` (animimage frames + qrcode + barcode + gif).
  Commit W4.

## W5 — explicitly OUT of scope (documented, not silently skipped)

- ffmpeg / gstreamer: heavyweight platform codecs; revisit with M5+
  real-device story (VJDBasic video experience applies there).
- 3dtexture: needs GL/GLES context — belongs to M5 EGL work, add then.
- ime: Pinyin IME, niche; add on demand (T1 recipe is ready).
- objx_templ / property: LVGL internals, not widgets.

Update design.md §8 milestone list + README table per batch.

---

## Order & rationale

W0 (debt) → W1 (forms: most apps need input first) → W2 (navigation) →
W3 (display) → W4 (media, heaviest deps last). After W4: re-run full
regression (Java + ctest + examples + SDL smoke both tracks), then M5.

Estimated: W0 small; W1/W2/W3 medium each; W4 medium + dependency
fiddling. Every batch ends green before the next starts.