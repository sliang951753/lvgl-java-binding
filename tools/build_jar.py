#!/usr/bin/env python3
"""Build lvjb.jar or a standalone executable demo fat-JAR in a cross-platform way.

Invoked by CMake's lvjb_jar and lvjb_demo_<Demo> targets:
- Library mode (default): runs codegen, compiles java/src/main/java with
  javac --release 11 -encoding UTF-8, copies java/src/main/resources, and
  packages lvjb.jar.
- Demo fat-JAR mode (--demo <Name>): additionally compiles java/src/demo,
  embeds repo assets/ (fonts, images) and bundled LVGL TTF fonts (Lato/Ubuntu)
  plus any --extra-font paths under assets/fonts/, and sets
  Main-Class: io.lvjb.demo.<Name> so the JAR runs directly via `java -jar`.
"""
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path


def copy_tree(src: Path, dst: Path) -> None:
    if not src.is_dir():
        return
    for root, _, files in os.walk(src):
        rel = Path(root).relative_to(src)
        dst_dir = dst / rel
        dst_dir.mkdir(parents=True, exist_ok=True)
        for name in files:
            shutil.copy2(Path(root) / name, dst_dir / name)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--lvgl-dir", required=True)
    ap.add_argument("--repo-dir", required=True)
    ap.add_argument("--work-dir", required=True)
    ap.add_argument("--out-jar", required=True)
    ap.add_argument("--javac", required=True)
    ap.add_argument("--jar", required=True)
    ap.add_argument("--demo", default="",
                    help="Simple class name under io.lvjb.demo (e.g. Win11ExplorerApp)")
    ap.add_argument("--extra-font", action="append", default=[],
                    help="Additional TTF/TTC font path to embed under assets/fonts/")
    args = ap.parse_args()

    repo = Path(args.repo_dir).resolve()
    lvgl_dir = Path(args.lvgl_dir).resolve()
    work = Path(args.work_dir).resolve()
    out_jar = Path(args.out_jar).resolve()
    java_src = repo / "java" / "src" / "main" / "java"
    demo_src = repo / "java" / "src" / "demo"
    resources = repo / "java" / "src" / "main" / "resources"
    repo_assets = repo / "assets"
    classes_dir = work / "classes"

    work.mkdir(parents=True, exist_ok=True)
    out_jar.parent.mkdir(parents=True, exist_ok=True)

    # 1. Generate LVGL constant classes (fast, idempotent; skip if lvgl headers absent)
    codegen = repo / "tools" / "codegen" / "run.py"
    model_json = work / "lvgl-api.json"
    if (lvgl_dir / "src").is_dir() or (lvgl_dir / "include").is_dir():
        subprocess.check_call([
            sys.executable, str(codegen),
            "--lvgl-dir", str(lvgl_dir),
            "--out", str(java_src),
            "--model-json", str(model_json),
        ])

    # 2. Collect library .java files (+ demo .java files in fat-JAR mode)
    sources = sorted(str(p) for p in java_src.rglob("*.java"))
    if args.demo:
        sources.extend(sorted(str(p) for p in demo_src.rglob("*.java")))
    if not sources:
        sys.stderr.write(f"error: no Java sources found under {java_src}\n")
        return 1

    if classes_dir.exists():
        shutil.rmtree(classes_dir)
    classes_dir.mkdir(parents=True, exist_ok=True)

    # Write @argfile with forward slashes/quoting for Windows path safety
    argfile = work / "sources.txt"
    with argfile.open("w", encoding="utf-8") as f:
        for s in sources:
            f.write('"' + s.replace("\\", "/") + '"\n')

    # 3. Compile (--release 11, UTF-8)
    subprocess.check_call([
        args.javac, "--release", "11", "-encoding", "UTF-8",
        "-d", str(classes_dir), f"@{argfile}",
    ])

    # 4. Copy classpath resources (e.g. jar-packed assets)
    copy_tree(resources, classes_dir)

    # 5. In demo fat-JAR mode, embed repo assets/ + bundled LVGL TTF fonts + extra fonts
    if args.demo:
        copy_tree(repo_assets, classes_dir / "assets")
        fonts_dst = classes_dir / "assets" / "fonts"
        fonts_dst.mkdir(parents=True, exist_ok=True)
        bundled_ttfs = [
            lvgl_dir / "examples" / "libs" / "freetype" / "Lato-Regular.ttf",
            lvgl_dir / "examples" / "libs" / "tiny_ttf" / "Ubuntu-Medium.ttf",
        ]
        for ttf in bundled_ttfs:
            if ttf.is_file():
                shutil.copy2(ttf, fonts_dst / ttf.name)
        for extra in args.extra_font:
            p = Path(extra)
            if p.is_file():
                shutil.copy2(p, fonts_dst / p.name)
            else:
                sys.stderr.write(f"warning: extra font not found: {extra}\n")

    # 6. Package JAR (with Main-Class manifest entry for runnable demo fat-JARs)
    if args.demo:
        main_class = f"io.lvjb.demo.{args.demo}"
        subprocess.check_call([
            args.jar, "cfe", str(out_jar), main_class, "-C", str(classes_dir), ".",
        ])
    else:
        subprocess.check_call([
            args.jar, "cf", str(out_jar), "-C", str(classes_dir), ".",
        ])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
