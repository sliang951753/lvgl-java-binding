#!/usr/bin/env bash
# Run every feature example and require "EXAMPLE OK" from each.
# Pure-Java examples need only build/classes; JniBridgeExample also needs
# the native shared lib (build/cm/liblvjb_native.so).
set -euo pipefail
cd "$(dirname "$0")/.."

if [ ! -d build/classes ]; then
    echo "error: run tools/run-java-tests.sh first" >&2
    exit 1
fi

PURE_JAVA="CodegenConstantsExample StateTreeExample EventPipelineExample VectorDisplayListExample"

for ex in $PURE_JAVA; do
    echo "== $ex =="
    java -cp build/classes "io.lvjb.examples.$ex" | tee /dev/stderr | grep -q "EXAMPLE OK"
done

if [ -f build/cm/liblvjb_native.so ]; then
    echo "== JniBridgeExample =="
    java -Djava.library.path=build/cm -cp build/classes \
        io.lvjb.examples.JniBridgeExample | tee /dev/stderr | grep -q "EXAMPLE OK"
else
    echo "SKIP JniBridgeExample (build/cm/liblvjb_native.so missing; cmake --build build/cm)" >&2
fi

echo "ALL EXAMPLES OK"