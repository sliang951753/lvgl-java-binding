#!/usr/bin/env bash
# GfxBench — standalone render-throughput benchmark (parallel to demo/examples).
#
#   tools/run-benchmark.sh                 # gate: BENCH_SELFTEST over every scene
#   tools/run-benchmark.sh compare [count] [w] [h] [frames]
#                                          # run all scenes on SW (build/cm) and
#                                          # NanoVG (build/cm-nv), print ms/frame
#   tools/run-benchmark.sh run <scene> [count] [w] [h] [frames] [backend]
#                                          # single scene; backend=cm|cm-nv
#
# Backend is chosen by the native lib on java.library.path. NanoVG tree is built
# with: cmake -S . -B build/cm-nv -DLVJB_HEADLESS_NANOVG=ON && cmake --build build/cm-nv
set -euo pipefail
cd "$(dirname "$0")/.."

if [ ! -d build/benchmark-classes ]; then
    echo "error: run tools/run-java-tests.sh first" >&2
    exit 1
fi
export LD_LIBRARY_PATH="/system/lib64:/vendor/lib64:/vendor/lib64/egl:${LD_LIBRARY_PATH:-}"
export LD_PRELOAD="${PREFIX:-/data/data/com.termux/files/usr}/lib/libc++_shared.so"
CP="build/classes:build/benchmark-classes"

run_one() { # backend scene count w h frames
    local backend="$1" scene="$2" count="$3" w="$4" h="$5" frames="$6"
    LVJB_PERF=30 java -Djava.library.path="build/$backend" -cp "$CP" \
        -Dbench.scene="$scene" -Dbench.count="$count" -Dbench.width="$w" \
        -Dbench.height="$h" -Dbench.frames="$frames" io.lvjb.benchmark.GfxBench
}

mode="${1:-gate}"
case "$mode" in
gate)
    echo "== GfxBench self-test (SW) =="
    BENCH_SELFTEST=1 java -Djava.library.path=build/cm -cp "$CP" \
        io.lvjb.benchmark.GfxBench | tee /dev/stderr | grep -q "BENCHMARK OK"
    ;;
run)
    scene="${2:-mixed}"; count="${3:-14}"; w="${4:-1280}"; h="${5:-720}"; frames="${6:-300}"; backend="${7:-cm}"
    run_one "$backend" "$scene" "$count" "$w" "$h" "$frames"
    ;;
compare)
    count="${2:-20}"; w="${3:-1600}"; h="${4:-900}"; frames="${5:-200}"
    for backend in cm cm-nv; do
        if [ ! -f "build/$backend/liblvjb_native.so" ]; then
            echo "SKIP $backend (build/$backend/liblvjb_native.so missing)" >&2; continue
        fi
        for scene in grad pattern transform text shadow mixed; do
            echo "== $scene / $backend =="
            run_one "$backend" "$scene" "$count" "$w" "$h" "$frames" 2>&1 | grep -E "PERF|RUNNING" || true
        done
    done
    ;;
*)
    echo "usage: $0 [gate|compare|run ...]" >&2; exit 2
    ;;
esac