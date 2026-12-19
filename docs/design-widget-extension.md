# Widget Extension Design — adding new widgets (v0.1)

Status: design baseline. Companion to `design.md` (state/batch contract) and
`design-events-and-vector.md` (events/vector). Grounded in LVGL v9.6.1
(`include/lvgl/core/lv_obj_class.h`, `src/widgets/*/lv_*.c`).

## 0. Principle

A widget is **(Java state schema) + (wire IDs) + (C applier vtable entry)**.
Adding one must NEVER require touching: JNI surface, batch header, event
transport, StateStore diff logic, or the port layer. If a new widget seems
to need any of those, the extension mechanism is wrong — fix the mechanism.

Three extension tiers, cheapest first:

| Tier | What you add | Java change | C change | codegen |
|------|--------------|-------------|----------|---------|
| T1: existing LVGL widget | wrap an LVGL widget we don't expose yet | 1 facade class + IDs | 1 vtable entry | optional new enums |
| T2: composite widget | pure-Java composition of existing nodes | 1 facade class only | none | none |
| T3: custom-drawn widget | new rendering via display list / draw tasks | facade + DisplayList usage | draw hook (vector path exists) | none |

**Default to T2.** A "gauge" = arc + label + vector needle; a "card" = obj +
label + image. Composites are free: no wire changes, no C changes, fully
unit-testable in Java. Only go T1 when LVGL already implements the behavior
(keyboard handling, roller physics, table virtualization…), and T3 when
pixels must be custom.

---

## 1. T1 — exposing an existing LVGL widget

Example: add `lv_dropdown`.

### Step 1: reserve wire IDs (append-only)

- `WidgetType.java`: append `DROPDOWN(11)` — next free u16. NEVER reuse or
  renumber existing values (old batches / persisted UIs must stay valid).
- `lvjb_batch.h`: append `LVJB_WIDGET_DROPDOWN = 11` (mirror).
- New properties it needs: append to `PropId.java` + `lvjb_prop_id`
  (e.g. `OPTIONS = 23 /* STR, '\n'-joined */`, `SELECTED = 24 /* I32 */`).
  Reuse generic props (TEXT/VALUE/CHECKED…) whenever semantics match.
- New events it emits: if the LVGL event code is already in `EventMask`,
  reuse the bit. Otherwise append a new bit (max 32) + mapping entry in
  `EventMask.toLvEventCode` and the C mirror table.

A CI check (`tools/check-wire-stability.*`, planned M3) diffs the ID
assignments against the previous release and fails on any
renumber/removal. Append-only is the contract.

### Step 2: C applier vtable entry

The applier dispatches on `lvjb_widget_type` through a per-type vtable:

```c
typedef struct {
    lv_obj_t *(*create)(lv_obj_t *parent);
    /* returns true if prop consumed; false -> generic style/geometry path */
    bool (*set_prop)(lv_obj_t *obj, uint16_t prop, lvjb_value_view v);
    /* optional: read back user-driven value for VALUE_CHANGED payload */
    int32_t (*get_value)(lv_obj_t *obj);
} lvjb_widget_vt;
```

`native/src/core/widgets/lvjb_dropdown.c`:

```c
static lv_obj_t *dd_create(lv_obj_t *parent) { return lv_dropdown_create(parent); }
static bool dd_set(lv_obj_t *o, uint16_t p, lvjb_value_view v) {
    switch (p) {
        case LVJB_PROP_OPTIONS:  lv_dropdown_set_options(o, v.str); return true;
        case LVJB_PROP_SELECTED: lv_dropdown_set_selected(o, v.i32); return true;
        default: return false;   /* generic props handled centrally */
    }
}
```

- Generic props (X/Y/WIDTH/HEIGHT/ALIGN/colors/OPA/HIDDEN/DISABLED…) are
  handled ONCE in the shared applier path; widget files only implement
  widget-specific behavior. This is why a typical T1 entry is ~30 lines.
- Registration: one line in `lvjb_widget_registry[]` indexed by wire type.
- Echo suppression + event trampoline are inherited from the core — the
  widget file never deals with them.
- Unknown prop for a type: log + ignore (never crash), per design.md §4.

### Step 3: Java facade (thin, state-only)

`java/src/main/java/io/lvjb/widgets/Dropdown.java`:

```java
public final class Dropdown {
    private final Node node;
    public Dropdown(StateStore s, Node parent) {
        node = s.create(WidgetType.DROPDOWN, parent);
        node.enableEvents(EventMask.VALUE_CHANGED);
    }
    public Dropdown options(String... items) {
        node.set(PropId.OPTIONS, String.join("\n", items)); return this;
    }
    public Dropdown selected(int i) { node.set(PropId.SELECTED, i); return this; }
    public int selected() { return node.getInt(PropId.SELECTED, 0); }
    public Node node() { return node; }
}
```

Rules for facades:
- **No native calls, no LVGL types** in signatures. Only state mutations.
- Typed setters/getters over the prop bag; validate ranges in Java
  (fail fast on the state thread, not in C).
- Value getters read Java state; the event pump updates state from
  USER-origin VALUE_CHANGED records (single source of truth stays Java).
- Facades live in `io.lvjb.widgets`, hand-written (they are API, not
  LVGL-derived data). Generated code stays confined to `io.lvjb.generated`.

### Step 4: tests + example (required for merge)

1. Java: facade sets expected props/mask on the Node (pure state test).
2. Java: batch bytes for the new IDs match the wire spec (BatchWriter test).
3. C: applier unit test feeds a hand-built batch and asserts LVGL object
   state via LVGL getters (M2 harness, headless display).
4. Golden example snapshot once SDL port lands (M2+).
5. **Runnable example** in `io.lvjb.examples` + row in README examples
   table + registered in tools/run-examples.sh. Every feature ships one.

### Step 5: docs

One row in `docs/widgets.md` support matrix (planned): widget, tier,
props, events, LVGL version introduced, limitations.

---

## 2. T2 — composite widgets (pure Java)

```java
public final class Gauge {           // io.lvjb.widgets.composite
    private final Arc arc;           // existing facades
    private final Label value;
    private final Node needle;       // VECTOR node + DisplayList
    public Gauge setValue(float v) { // state math only
        arc.value(v); value.text(fmt(v));
        needle.set(PropId.TRANSFORM, rotationMatrix(v));
        return this;
    }
}
```

- Zero wire/C/codegen changes. Lives entirely on the state thread.
- Animation = property interpolation over ticks in Java (or later: a
  declarative `Anim` descriptor prop handled by the C applier — that
  would be a core feature, not a widget extension).
- This tier is the answer to "we need a new widget fast": prototype as
  T2, promote to T1/T3 only if profiling or behavior demands it.

## 3. T3 — custom-drawn widgets

Two sanctioned mechanisms, both already in the core design:

1. **VECTOR node + DisplayList** (preferred): retained, hash-cached,
   resolution independent. New "widget" = Java facade producing display
   lists (see design-events-and-vector.md §2). No new C code per widget.
2. **Native draw-task plugin** (escape hatch, rare): for effects LVGL
   draws better than our display-list subset (e.g. lv_scale majors).
   Requires a new `lvjb_widget_type` + a C file registering a
   `LV_EVENT_DRAW_TASK_ADDED` handler. Must obey: render-thread only,
   no allocation in the draw pass, state comes from props — never from
   Java callbacks during draw.

## 4. What codegen does / doesn't generate for widgets

- Generates: LVGL enums/constants used as prop VALUES (align, dir, part,
  state, event codes, vector enums) — regenerated on LVGL upgrade.
- Does NOT generate: WidgetType/PropId/EventMask (binding-stable spaces),
  facades (hand-written API), C vtables (hand-written behavior).
- Rationale: LVGL upgrades must not renumber the wire space; generation
  is confined to value constants where drift is impossible by construction.
- When a new LVGL widget needs a new enum (e.g. `lv_roller_mode_t`): add
  one line to `ENUM_ALLOWLIST` in tools/codegen/run.py, regenerate, done.

## 5. Upgrade & compatibility rules (summary)

1. Wire IDs append-only; deletions tombstone the value, never reuse.
2. `LVJB_BATCH_SCHEMA_VERSION` bumps only on layout changes, not on new
   IDs; C rejects unknown widget/prop IDs gracefully (log + skip node).
3. Java facade may be richer than the C backend (capability events let
   facades degrade); C must tolerate props it doesn't know.
4. Every new widget ships with the 4-test set above; no exceptions.

## 6. Worked example checklist (T1 dropdown)

- [ ] `WidgetType.DROPDOWN(11)` + `LVJB_WIDGET_DROPDOWN=11`
- [ ] `PropId.OPTIONS=23`, `SELECTED=24` + C mirrors
- [ ] `lvjb_dropdown.c` (~30 lines) + registry line
- [ ] `Dropdown.java` facade + validation
- [ ] Java state test + wire byte test + C applier test
- [ ] `docs/widgets.md` row
- [ ] commit (single commit per widget, per user's git discipline)