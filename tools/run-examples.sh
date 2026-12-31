#!/usr/bin/env bash
# Run every feature example and require "EXAMPLE OK" from each.
# Examples compile to build/example-classes (separate from the library's
# build/classes — see run-java-tests.sh). Pure-Java examples need only the
# library classes; JNI examples also need build/cm/liblvjb_native.so.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ ! -d build/example-classes ]; then
    echo "error: run tools/run-java-tests.sh first" >&2
    exit 1
fi

CP="build/classes:build/example-classes"
PURE_JAVA="CodegenConstantsExample StateTreeExample EventPipelineExample VectorDisplayListExample"

for ex in $PURE_JAVA; do
    echo "== $ex =="
    java -cp "$CP" "io.lvjb.examples.$ex" | tee /dev/stderr | grep -q "EXAMPLE OK"
done

if [ -f build/cm/liblvjb_native.so ]; then
    for ex in JniBridgeExample NativeEventsExample VectorRenderExample StyleLayoutExample FontTtfExample RichEditShowcase RichEditInputExample ImageLineExample FormExample NavigationExample DataDisplayExample MediaExample ShowcaseExample NativeDrawExample CustomWidgetExample DrawFamilyExample ClipShowcaseExample CanvasExample VectorExtExample TransitionExample AnimTimelineExample DeclarativeFoundationExample DeclarativeCounterExample KeyedShuffleExample CanvasDialExample DashboardDemoExample ExitTransitionExample SharedStyleExample RememberExample ThemeScopeExample DslExample EffectsExample DeclarativeV2Example NavigatorExample LazyListExample LazyVariableHeightExample LazyEstimatedHeightExample KeypadFocusExample; do
        echo "== $ex =="
        java -Djava.library.path=build/cm -cp "$CP" \
            "io.lvjb.examples.$ex" | tee /dev/stderr | grep -q "EXAMPLE OK"
    done
else
    echo "SKIP JNI examples (build/cm/liblvjb_native.so missing; cmake --build build/cm)" >&2
fi

# Full-app demo gate (bounded frames; DEMO_SELFTEST exercises the contracts)
if [ -f build/cm/liblvjb_native.so ] && [ -d build/demo-classes ]; then
    echo "== WidgetsDemo =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.WidgetsDemo \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== SmartHomeApp =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.SmartHomeApp \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== Win11SettingsApp =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.Win11SettingsApp \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== Win11ExplorerApp =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.Win11ExplorerApp \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== Win11ExplorerApp (480x272 compact) =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Dlvjb.demo.width=480 -Dlvjb.demo.height=272 \
        -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.Win11ExplorerApp \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== HmiConsoleApp (Navigator + LazyColumn + FocusGroup) =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.HmiConsoleApp \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== TrendApp (realtime + historical decimated trends) =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.TrendApp \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== PaintComprehensiveExample (every shape/fill/pattern/stroke/rotation/zoom/blend) =="
    java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.PaintComprehensiveExample \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== CodeEditorApp (VSCode layout + 5-language pluggable highlighting) =="
    DEMO_SELFTEST=1 java -Dlvjb.demo.frames=3 -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.editor.CodeEditorApp \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== CodeEditorExample (editor composite: cursor/edit/undo/selection) =="
    java -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.editor.CodeEditorExample \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
    echo "== CodeEditorDemo (scrolling editor + native keyboard + read-only) =="
    java -Djava.library.path=build/cm \
        -cp "build/classes:build/demo-classes" io.lvjb.demo.editor.CodeEditorDemo \
        | tee /dev/stderr | grep -q "EXAMPLE OK"
fi

# Standalone benchmark app gate (java/src/benchmark, parallel to demo/examples)
if [ -f build/cm/liblvjb_native.so ] && [ -d build/benchmark-classes ]; then
    echo "== GfxBench (render-throughput benchmark self-test) =="
    BENCH_SELFTEST=1 java -Djava.library.path=build/cm \
        -cp "build/classes:build/benchmark-classes" io.lvjb.benchmark.GfxBench \
        | tee /dev/stderr | grep -q "BENCHMARK OK"
fi

echo "ALL EXAMPLES OK"