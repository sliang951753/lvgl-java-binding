#!/usr/bin/env bash
# Gate: shipped Java classes must depend on java.base ONLY (design.md §7.1).
# Usage: tools/check-base-only.sh <classes-dir>
set -euo pipefail
CLASSES="${1:?usage: check-base-only.sh <classes-dir>}"
OUT=$(jdeps --multi-release 11 -s "$CLASSES")
echo "$OUT"
# jdeps -s lines look like: "classes -> java.base"
BAD=$(echo "$OUT" | grep -E -- '^\S+ ->' | grep -vE -- '-> java\.base$' || true)
if [ -n "$BAD" ]; then
    echo "FAIL: non-java.base dependencies found:" >&2
    echo "$BAD" >&2
    exit 1
fi
echo "OK: java.base only"