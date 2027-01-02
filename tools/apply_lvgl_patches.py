#!/usr/bin/env python3
"""Idempotently apply LVGL patches in the current working directory (LVGL src dir)."""
import os
import subprocess
import sys


def apply_patch(patch_path: str) -> None:
    if not os.path.isfile(patch_path):
        return
    # Already applied? (-R --check succeeds when the patch is already in place)
    rev = subprocess.run(
        ["git", "apply", "-R", "--check", patch_path],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    if rev.returncode == 0:
        return
    res = subprocess.run(["git", "apply", patch_path])
    if res.returncode != 0:
        print(f"warning: failed to apply {patch_path} (rc={res.returncode})", file=sys.stderr)


def main() -> None:
    for p in sys.argv[1:]:
        apply_patch(p)


if __name__ == "__main__":
    main()
