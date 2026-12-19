#!/usr/bin/env python3
"""LVGL public-header -> Java codegen (M1 skeleton).

Pipeline: extract (enums / allowlisted #defines) -> JSON model -> Java emit.
Generated files go to <out>/io/lvjb/generated/ and are git-ignored;
regenerate rather than hand-edit.
"""
import argparse
import json
import pathlib
import sys


def extract(lvgl_dir: pathlib.Path) -> dict:
    """TODO(M1): parse lvgl headers for enums and allowlisted constants."""
    return {"lvgl_dir": str(lvgl_dir), "enums": {}, "defines": {}}


def emit(model: dict, out_dir: pathlib.Path) -> None:
    gen = out_dir / "io" / "lvjb" / "generated"
    gen.mkdir(parents=True, exist_ok=True)
    marker = gen / "Generated.java"
    marker.write_text(
        "package io.lvjb.generated;\n\n"
        "/** Marker; real generated types land in M1. Do not edit. */\n"
        "public final class Generated {\n"
        "    private Generated() {}\n"
        "    public static final String SOURCE = \"tools/codegen\";\n"
        "}\n"
    )
    print(f"codegen: wrote {marker}")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--lvgl-dir", required=True, type=pathlib.Path)
    ap.add_argument("--out", required=True, type=pathlib.Path)
    args = ap.parse_args()
    if not (args.lvgl_dir / "lvgl.h").exists():
        print(f"error: {args.lvgl_dir} does not look like an LVGL checkout", file=sys.stderr)
        return 1
    model = extract(args.lvgl_dir)
    emit(model, args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())