#!/usr/bin/env python3
"""LVGL public-header -> Java codegen (M1).

Parses enums from the pinned LVGL checkout's PUBLIC headers
(`include/lvgl/**` since v9.6; old src/*.h are deprecation shims) and emits
`java.base`-only Java constant classes into io/lvjb/generated/.

Pipeline: extract -> normalized JSON model (with header hashes for
reproducibility) -> emit. Generated files are git-ignored: regenerate,
never hand-edit.

Supported enum idioms (covers the allowlist):
  NAME = 0, NAME, NAME = (1 << 3), NAME = A | B, trailing commas, comments.
"""
import argparse
import hashlib
import json
import pathlib
import re
import sys

# enum typedef name -> (Java class name, header relative to include/lvgl)
ENUM_ALLOWLIST = {
    "lv_align_t": ("LvAlign", "core/lv_area.h"),
    "lv_dir_t": ("LvDir", "core/lv_area.h"),
    "lv_event_code_t": ("LvEventCode", "core/lv_event.h"),
    "lv_state_t": ("LvState", "core/lv_obj_style.h"),
    "lv_part_t": ("LvPart", "core/lv_obj_style.h"),
    "lv_obj_flag_t": ("LvObjFlag", "core/lv_obj.h"),
    "lv_vector_path_op_t": ("LvVectorPathOp", "draw/lv_draw_vector.h"),
    "lv_vector_fill_t": ("LvVectorFill", "draw/lv_draw_vector.h"),
    "lv_vector_stroke_cap_t": ("LvVectorStrokeCap", "draw/lv_draw_vector.h"),
    "lv_vector_stroke_join_t": ("LvVectorStrokeJoin", "draw/lv_draw_vector.h"),
    "lv_vector_blend_t": ("LvVectorBlend", "draw/lv_draw_vector.h"),
    "lv_vector_draw_style_t": ("LvVectorDrawStyle", "draw/lv_draw_vector.h"),
    "lv_gradient_spread_t": ("LvGradientSpread", "draw/lv_draw_vector.h"),
    "lv_vector_gradient_spread_t": ("LvVectorGradientSpread", "draw/lv_draw_vector.h"),
    "lv_vector_gradient_style_t": ("LvVectorGradientStyle", "draw/lv_draw_vector.h"),
    "lv_flex_align_t": ("LvFlexAlign", "layouts/lv_flex.h"),
    "lv_flex_flow_t": ("LvFlexFlow", "layouts/lv_flex.h"),
    "lv_grid_align_t": ("LvGridAlign", "layouts/lv_grid.h"),
    "lv_text_align_t": ("LvTextAlign", "font/lv_text.h"),
    "lv_grad_dir_t": ("LvGradDir", "core/lv_style.h"),
    "lv_roller_mode_t": ("LvRollerMode", "widgets/lv_roller.h"),
    "lv_keyboard_mode_t": ("LvKeyboardMode", "widgets/lv_keyboard.h"),
    "lv_buttonmatrix_ctrl_t": ("LvButtonmatrixCtrl", "widgets/lv_buttonmatrix.h"),
    "lv_chart_type_t": ("LvChartType", "widgets/lv_chart.h"),
    "lv_chart_axis_t": ("LvChartAxis", "widgets/lv_chart.h"),
    "lv_scale_mode_t": ("LvScaleMode", "widgets/lv_scale.h"),
    "lv_arclabel_dir_t": ("LvArclabelDir", "widgets/lv_arclabel.h"),
}

COMMENT_RE = re.compile(r"/\*.*?\*/|//[^\n]*", re.S)
# plain integer/bit-shift #defines used inside enum expressions (e.g.
# LV_FLEX_COLUMN feeding lv_flex_flow_t). Only simple literal idioms.
DEFINE_RE = re.compile(
    r"^\s*#define\s+(LV_\w+)\s+\(?\s*(\d+|1\s*<<\s*\d+)\s*\)?\s*$", re.M)
# typedef enum { ... } name_t;
ENUM_RE = re.compile(r"typedef\s+enum\s*\{(.*?)\}\s*(\w+)\s*;", re.S)
ENTRY_RE = re.compile(r"(LV_\w+)\s*(?:=\s*([^,\n]+))?\s*,?")


def strip_comments(text: str) -> str:
    return COMMENT_RE.sub("", text)


def eval_expr(expr: str, known: dict) -> int:
    """Evaluate a C constant expression restricted to ints, names, <<, |, &, +, -, parens."""
    expr = expr.strip().rstrip(",").strip()
    # tolerate bit-field syntax in enums (lv_obj_flag_t style: NAME = 1 << 3,)
    # and stray leading '=' from adjacent-field captures
    expr = expr.lstrip("=").strip()
    # replace known names (longest first), strip U/L suffixes
    for name in sorted(known, key=len, reverse=True):
        expr = re.sub(r"\b" + name + r"\b", str(known[name]), expr)
    expr = re.sub(r"\b(0[xX][0-9a-fA-F]+|\d+)[uUlL]+\b", r"\1", expr)
    if not re.fullmatch(r"[0-9xXa-fA-F\s<>&|()+\-*/]+", expr):
        raise ValueError(f"unsupported expression: {expr!r}")
    return int(eval(expr, {"__builtins__": {}}, {}))  # noqa: S307 - charset-validated


def parse_enums(header_text: str) -> dict:
    """Return {enum_typedef: [(name, value), ...]} for one header."""
    text = strip_comments(header_text)
    out = {}
    # seed known constants from plain #defines so enum expressions like
    # LV_FLEX_FLOW_COLUMN = LV_FLEX_COLUMN resolve
    defines = {}
    for name, expr in DEFINE_RE.findall(text):
        try:
            defines[name] = eval_expr(expr, {})
        except ValueError:
            pass
    for body, tname in ENUM_RE.findall(text):
        known: dict = dict(defines)
        entries = []
        next_val = 0
        for m in ENTRY_RE.finditer(body):
            name, expr = m.group(1), m.group(2)
            if expr is not None and expr.strip():
                val = eval_expr(expr, known)
            else:
                val = next_val
            known[name] = val
            entries.append((name, val))
            next_val = val + 1
        out[tname] = entries
    return out


def extract(lvgl_dir: pathlib.Path) -> dict:
    inc = lvgl_dir / "include" / "lvgl"
    if not inc.is_dir():
        raise SystemExit(f"error: {inc} missing (need LVGL >= 9.6 public headers)")
    model = {"lvgl_version": read_version(lvgl_dir), "enums": {}, "header_sha256": {}}
    missing = []
    for tname, (java_name, rel) in ENUM_ALLOWLIST.items():
        path = inc / rel
        if not path.exists():
            missing.append(f"{tname}: {path}")
            continue
        raw = path.read_text(errors="replace")
        model["header_sha256"][rel] = hashlib.sha256(raw.encode()).hexdigest()
        enums = parse_enums(raw)
        if tname not in enums:
            # optional aliases (e.g. lv_gradient_spread_t vs lv_vector_gradient_spread_t)
            continue
        model["enums"][java_name] = {
            "c_type": tname,
            "header": rel,
            "entries": [{"name": n, "value": v} for n, v in enums[tname]],
        }
    required = {"LvAlign", "LvDir", "LvEventCode", "LvState", "LvPart"}
    absent = required - set(model["enums"])
    if absent:
        raise SystemExit(f"error: required enums not found: {sorted(absent)}; {missing}")
    return model


def read_version(lvgl_dir: pathlib.Path) -> str:
    h = lvgl_dir / "include" / "lvgl" / "lv_version.h"
    if not h.exists():
        h = lvgl_dir / "lv_version.h"
    text = h.read_text() if h.exists() else ""
    maj = re.search(r"LVGL_VERSION_MAJOR\s+(\d+)", text)
    mnr = re.search(r"LVGL_VERSION_MINOR\s+(\d+)", text)
    pat = re.search(r"LVGL_VERSION_PATCH\s+(\d+)", text)
    if maj and mnr and pat:
        return f"{maj.group(1)}.{mnr.group(1)}.{pat.group(1)}"
    return "unknown"


# Per-class prefix overrides: default strips "LV_<first-token>_", but some
# enums have longer C prefixes (LV_VECTOR_STROKE_CAP_* etc.).
PREFIX_OVERRIDES = {
    "LvVectorStrokeCap": "LV_VECTOR_STROKE_CAP_",
    "LvVectorStrokeJoin": "LV_VECTOR_STROKE_JOIN_",
    "LvVectorPathOp": "LV_VECTOR_PATH_OP_",
    "LvVectorDrawStyle": "LV_VECTOR_DRAW_STYLE_",
    "LvVectorGradientSpread": "LV_VECTOR_GRADIENT_SPREAD_",
    "LvVectorGradientStyle": "LV_VECTOR_GRADIENT_STYLE_",
    "LvVectorFill": "LV_VECTOR_FILL_",
    "LvVectorBlend": "LV_VECTOR_BLEND_",
    "LvButtonmatrixCtrl": "LV_BUTTONMATRIX_",   # keep CTRL_ prefix in Java names
}


def java_const_name(c_name: str, java_class: str = "") -> str:
    prefix = PREFIX_OVERRIDES.get(java_class)
    if prefix and c_name.startswith(prefix):
        return c_name[len(prefix):]
    # LV_ALIGN_TOP_LEFT -> TOP_LEFT ; LV_EVENT_CLICKED -> CLICKED
    parts = c_name.split("_")
    return "_".join(parts[2:]) if len(parts) > 2 else c_name


def emit(model: dict, out_dir: pathlib.Path) -> list:
    gen = out_dir / "io" / "lvjb" / "generated"
    gen.mkdir(parents=True, exist_ok=True)
    written = []
    for java_name, enum in sorted(model["enums"].items()):
        lines = [
            "package io.lvjb.generated;",
            "",
            "/**",
            f" * Generated from LVGL {model['lvgl_version']} {enum['header']} ({enum['c_type']}).",
            " * DO NOT EDIT - regenerate with tools/codegen/run.py.",
f" * Source sha256: {model['header_sha256'][enum['header']]}",
            " */",
            f"public final class {java_name} {{",
            f"    private {java_name}() {{}}",
            "",
        ]
        seen = set()
        for e in enum["entries"]:
            jname = java_const_name(e["name"], java_name)
            if jname in seen or not jname:
                continue
            seen.add(jname)
            lines.append(f"    public static final int {jname} = {e['value']};")
        lines += ["", "    /** LVGL C name of a value, for diagnostics. */",
                  "    public static String nameOf(int value) {",
                  "        switch (value) {"]
        seen2 = set()
        for e in enum["entries"]:
            if e["value"] in seen2:
                continue
            seen2.add(e["value"])
            lines.append(f"            case {e['value']}: return \"{e['name']}\";")
        lines += ["            default: return \"UNKNOWN(\" + value + \")\";",
                  "        }", "    }", "}", ""]
        path = gen / f"{java_name}.java"
        path.write_text("\n".join(lines))
        written.append(path)
    return written


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--lvgl-dir", required=True, type=pathlib.Path)
    ap.add_argument("--out", required=True, type=pathlib.Path)
    ap.add_argument("--model-json", type=pathlib.Path, default=None,
                    help="also write the normalized JSON model here")
    args = ap.parse_args()
    model = extract(args.lvgl_dir)
    if args.model_json:
        args.model_json.parent.mkdir(parents=True, exist_ok=True)
        args.model_json.write_text(json.dumps(model, indent=2))
    written = emit(model, args.out)
    total = sum(len(e["entries"]) for e in model["enums"].values())
    print(f"codegen: LVGL {model['lvgl_version']}: {len(written)} classes, {total} constants")
    for p in written:
        print(f"  {p.name}")
    return 0


if __name__ == "__main__":
    sys.exit(main())