#!/usr/bin/env bash
# Full Java-side verification: codegen -> compile (--release 11) ->
# java.base-only gate -> JUnit 5 -> codegen parser tests.
# Prereq: build/lvgl-961 checkout (cmake FetchContent or manual clone),
#         build/test-deps/junit-console.jar (see README).
set -euo pipefail
cd "$(dirname "$0")/.."

LVGL_DIR="${LVGL_DIR:-build/lvgl-961}"
JUNIT_JAR="${JUNIT_JAR:-build/test-deps/junit-console.jar}"

if [ ! -d "$LVGL_DIR/include/lvgl" ]; then
    echo "error: LVGL checkout missing at $LVGL_DIR" >&2
    echo "  git clone --depth 1 --branch v9.6.1 https://github.com/lvgl/lvgl.git $LVGL_DIR" >&2
    exit 1
fi
if [ ! -f "$JUNIT_JAR" ]; then
    mkdir -p "$(dirname "$JUNIT_JAR")"
    curl -sL -o "$JUNIT_JAR" https://repo1.maven.org/maven2/org/junit/platform/junit-platform-console-standalone/1.10.2/junit-platform-console-standalone-1.10.2.jar
fi

echo "== codegen =="
python tools/codegen/run.py --lvgl-dir "$LVGL_DIR" --out java/src/main/java \
    --model-json build/codegen/lvgl-api.json

echo "== compile (release 11) =="
mkdir -p build/classes build/example-classes build/test-classes
javac --release 11 -d build/classes $(find java/src/main/java -name '*.java')
# classpath resources (jar-packed assets for AssetRegistry examples/tests)
if [ -d java/src/main/resources ]; then
    cp -r java/src/main/resources/. build/classes/
fi
# examples live OUTSIDE the library tree (java/src/examples) and compile
# to a SEPARATE output dir — build/classes stays packaging-clean.
javac --release 11 -cp build/classes -d build/example-classes \
    $(find java/src/examples -name '*.java')
# full-app demos (java/src/demo) — same boundary, own output dir
if [ -d java/src/demo ]; then
    mkdir -p build/demo-classes
    javac --release 11 -cp build/classes -d build/demo-classes \
        $(find java/src/demo -name '*.java')
fi
# standalone benchmark apps (java/src/benchmark) — parallel to demo/examples
if [ -d java/src/benchmark ]; then
    mkdir -p build/benchmark-classes
    javac --release 11 -cp build/classes -d build/benchmark-classes \
        $(find java/src/benchmark -name '*.java')
fi
javac --release 11 -cp "build/classes:build/demo-classes:build/benchmark-classes:$JUNIT_JAR" -d build/test-classes \
    $(find java/src/test/java -name '*.java')

echo "== java.base-only gate =="
bash tools/check-base-only.sh build/classes

echo "== JUnit =="
java -jar "$JUNIT_JAR" execute -cp build/classes:build/demo-classes:build/benchmark-classes:build/test-classes \
    --scan-classpath=build/test-classes --fail-if-no-tests

echo "== codegen parser tests =="
python tools/codegen/test_codegen.py

echo "ALL GREEN"