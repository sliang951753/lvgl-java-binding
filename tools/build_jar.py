#!/usr/bin/env python3
"""Build lvjb.jar (library classes + resources) in a cross-platform way.

Invoked by CMake's lvjb_jar target. Runs codegen into java/src/main/java,
compiles all library sources with javac --release 11 -encoding UTF-8, copies
java/src/main/resources, and packages the output JAR.
"""
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--lvgl-dir", required=True)
    ap.add_argument("--repo-dir", required=True)
    ap.add_argument("--work-dir", required=True)
    ap.add_argument("--out-jar", required=True)
    ap.add_argument("--javac", required=True)
    ap.add_argument("--jar", required=True)
    args = ap.parse_args()

    repo = Path(args.repo_dir).resolve()
    work = Path(args.work_dir).resolve()
    out_jar = Path(args.out_jar).resolve()
    java_src = repo / "java" / "src" / "main" / "java"
    resources = repo / "java" / "src" / "main" / "resources"
    classes_dir = work / "classes"

    work.mkdir(parents=True, exist_ok=True)
    out_jar.parent.mkdir(parents=True, exist_ok=True)

    # 1. Generate LVGL constant classes (fast, idempotent)
    codegen = repo / "tools" / "codegen" / "run.py"
    model_json = work / "lvgl-api.json"
    subprocess.check_call([
        sys.executable, str(codegen),
        "--lvgl-dir", str(Path(args.lvgl_dir).resolve()),
        "--out", str(java_src),
        "--model-json", str(model_json),
    ])

    # 2. Collect all library .java files (including freshly generated ones)
    sources = sorted(str(p) for p in java_src.rglob("*.java"))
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

    # 3. Compile library (--release 11, UTF-8)
    subprocess.check_call([
        args.javac, "--release", "11", "-encoding", "UTF-8",
        "-d", str(classes_dir), f"@{argfile}",
    ])

    # 4. Copy classpath resources (e.g. jar-packed assets)
    if resources.is_dir():
        for root, _, files in os.walk(resources):
            rel = Path(root).relative_to(resources)
            dst_dir = classes_dir / rel
            dst_dir.mkdir(parents=True, exist_ok=True)
            for name in files:
                shutil.copy2(Path(root) / name, dst_dir / name)

    # 5. Package JAR
    subprocess.check_call([
        args.jar, "cf", str(out_jar), "-C", str(classes_dir), ".",
    ])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
