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

## W3 — data display (T1) (DONE)

chart, table, scale, span, arclabel, led, spinner.

- chart: TYPE/POINT_COUNT/RANGE props + SERIES blob (values i16 array,
  heap-owned); table: ROW/COL counts + CELL blob (row,col,text);
  scale: RANGE/SECTION blobs; span: SPAN_TEXT + per-span style via
  FONT prop (ties into M4d); arclabel: TEXT + angle props; led: COLOR/
  BRIGHTNESS; spinner: SPEED/TIME.
- Example: `DataDisplayExample` (chart with 2 series + table + scale +
  span rich text). Commit W3.

Shipped: widget ids 27..33 (CHART/TABLE/SCALE/SPAN/ARCLABEL/LED/SPINNER),
props 70..93. `lvjb_display.c` owns series bookkeeping (SERIES re-send
removes the old series first; registry-hook forget on delete), table
cells and full-replace spans. Scale range reuses MIN_VALUE/MAX_VALUE.
SERIES header is 10B (ver|axis|count u16|pad u16|argb u32) — see design
lessons 22-24 (circular-cursor pitfall, clang -O2 decode miscompile,
header byte-count discipline). v1: one series per chart per set.
Codegen: LvChartType/LvChartAxis/LvScaleMode/LvArclabelDir (25 classes,
288 constants). `Display.java` helpers + DisplayTest (10). C display
test group + DataDisplayExample. Java 75/75, ctest 2/2, examples 13/13.

## W4 — media & code widgets (T1) (DONE, canvas descoped)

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

Shipped: widget ids 34..39 (ANIMIMAGE/IMAGEBUTTON/QRCODE/BARCODE/GIF/
LOTTIE), props 94..113. **Plan A jar assets implemented**: ASSET_SRC(94)
on pseudo node 0 -> `lvjb_assets.c` name->refcounted-bytes table +
runtime-registered 'J:' in-memory fs driver (zero upcalls; replace/
unregister safe mid-decode). `lvjb_media2.c` owns anim frame arrays +
lottie draw buffers (registry-hook freed). All deps internal: qrcodegen,
code128, AnimatedGIF, ThorVG lottie — no external libs. BatchWriter grew
auto-grow (direct-buffer doubling) for multi-MB asset blobs; color-prop
U32 list extended. Java `AssetRegistry` (registerResource reads the
classpath HERE) + `Media2` descriptors + Media2Test (9). C media test
group decodes a real PNG + GIF through 'J:', lottie json via 'A:'.
Resources ship in java/src/main/resources/assets/ (copied to
build/classes by run-java-tests.sh). Design lessons 25-28 (lottie class
extern, barcode HEIGHT prerequisite, test buffer sizing).
Canvas: descoped to T3 note (pixel-upload story needs its own design).
Java 84/84, ctest 2/2, examples 14/14.

### W4 design item: jar-packed assets (Plan A, approved)

Images shipped INSIDE the jar must load without breaking the
zero-upcall rule (C never calls back into Java). LVGL v9 fs drivers are
pure C function pointers (`lv_fs.h` `lv_fs_drv_t`; verified
`lv_fs_drv_register` exists at runtime — no compile-time slot needed).

Design mirrors the M4d font pattern (register bytes by name, reference
by string):

1. Java `AssetRegistry.register(name, InputStream)` — Java reads its own
   classpath resource and sends `ASSET_SRC` (BLOB: name + encoded bytes)
   to pseudo node 0, same op shape as FONT_SRC. Wire v1 unchanged; one
   appended prop id.
2. C `lvjb_assets.c` owns name→heap-bytes table (fonts-style capacity /
   replace discipline) and registers a read-only in-memory fs driver,
   letter **'J'**: open = name lookup returning a cursor, read/seek/
   tell/close = memory ops. Lazy decode: only encoded bytes stored;
   LVGL decode cache handles decoded pixels.
3. Usage: `node.set(PropId.IMG_SRC, "J:logo")` — decoders (lodepng etc.)
   go through the normal fs path. animimage/gif/lottie and jar-packed
   TTF reuse the same driver for free.

Rejected alternatives: Java-side ImageIO decode (moves the engine into
Java, ~30x pixel bloat over JNI, javax.imageio portability); extract to
cache dir + 'A:' path (Java owns path lifecycle, Android scoped-storage
pitfalls) — acceptable only as a stopgap.

Caveats to verify at implementation: single BLOB size vs batch buffer
growth policy (multi-MB images fine, confirm ByteBuffer growth);
replace-while-referenced semantics (reuse fonts refusal rule).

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

**Post-W4 full regression (done)**: Java 84/84, codegen 25/288, ctest 2/2,
examples 14/14, jdeps java.base only, SDL smoke BOTH tracks green
(offscreen render + Xvfb real input: 3 clicks, slider 20→75).
W0-W4 COMPLETE — next milestone: M5 (EGL).

Estimated: W0 small; W1/W2/W3 medium each; W4 medium + dependency
fiddling. Every batch ends green before the next starts.