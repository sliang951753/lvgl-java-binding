#!/usr/bin/env bash
# SDL port smoke test (M4): real window + real input round-trip.
#
# Track 1 (always): SDL offscreen driver — no display server needed, proves
#   window creation + render loop + clean shutdown on the SDL port.
# Track 2 (when Xvfb + xdotool available): real X11 display, synthetic
#   mouse clicks via xdotool must arrive as CLICKED events in Java
#   (LVGL SDL mouse indev -> trampoline -> SPSC ring -> listener).
#
# Prereq: cmake -S . -B build/cm-sdl -DLVJB_PORT=sdl -DLVJB_BUILD_JNI=ON
#         cmake --build build/cm-sdl && tools/run-java-tests.sh
set -euo pipefail
cd "$(dirname "$0")/.."

if [ ! -f build/cm-sdl/liblvjb_native.so ]; then
    echo "error: build/cm-sdl/liblvjb_native.so missing (see header)" >&2
    exit 1
fi
if [ ! -d build/example-classes ]; then
    echo "error: run tools/run-java-tests.sh first" >&2
    exit 1
fi

# make sure the SDL example is compiled even if tests ran before it existed
javac --release 11 -cp build/classes -d build/example-classes \
    java/src/examples/SdlSmokeExample.java

echo "== Track 1: SDL offscreen =="
SDL_VIDEODRIVER=offscreen java -Djava.library.path=build/cm-sdl \
    -cp build/classes:build/example-classes io.lvjb.examples.SdlSmokeExample 3 \
    | tee /dev/stderr | grep -q "EXAMPLE OK"

if command -v Xvfb >/dev/null && command -v xdotool >/dev/null; then
    echo "== Track 2: Xvfb + real input round-trip =="
    Xvfb :95 -screen 0 640x480x24 &
    XVFB_PID=$!
    trap 'kill $XVFB_PID 2>/dev/null || true' EXIT
    sleep 1
    export DISPLAY=:95

    OUT=$(mktemp)
    java -Djava.library.path=build/cm-sdl -cp build/classes:build/example-classes \
        io.lvjb.examples.SdlSmokeExample 12 >"$OUT" 2>&1 &
    JAVA_PID=$!
    sleep 4   # window up + first frames

    WID=$(xdotool search --name "lvjb-sdl-smoke" | head -1)
    if [ -z "$WID" ]; then
        echo "FAIL: SDL window not found on Xvfb"; cat "$OUT"; kill $JAVA_PID; exit 1
    fi
    eval "$(xdotool getwindowgeometry --shell "$WID")"   # X Y WIDTH HEIGHT
    echo "window $WID at $X,$Y ${WIDTH}x${HEIGHT}"
    # button: x=20..160 y=50..110 in window coords -> click its center
    for i in 1 2 3; do
        xdotool mousemove --window "$WID" 90 80 click 1
        sleep 0.4
    done
    # slider knob drag: default theme insets the track (padding + knob
    # radius), so grab the knob itself (value 20 -> x~72), not the track
    # start, and drag in steps so SDL sees motion while pressed.
    xdotool mousemove --window "$WID" 72 170
    sleep 0.4
    xdotool mousedown 1
    sleep 0.4
    for x in 110 150 190 230; do
        xdotool mousemove --window "$WID" $x 170
        sleep 0.3
    done
    xdotool mouseup 1

    wait $JAVA_PID
    cat "$OUT"
    CLICKS=$(sed -n 's/^clicks=\([0-9]*\).*/\1/p' "$OUT")
    SVAL=$(sed -n 's/.*sliderValue=\(-\?[0-9]*\).*/\1/p' "$OUT")
    grep -q "EXAMPLE OK" "$OUT" || { echo "FAIL: example did not complete"; rm -f "$OUT"; exit 1; }
    rm -f "$OUT"
    if [ "${CLICKS:-0}" -lt 3 ]; then
        echo "FAIL: expected >=3 real clicks, got ${CLICKS:-none}"; exit 1
    fi
    if [ "${SVAL:--1}" -lt 50 ]; then
        echo "FAIL: expected slider drag to raise value >=50, got ${SVAL:-none}"; exit 1
    fi
    echo "input round-trip: OK ($CLICKS clicks, slider=$SVAL)"
else
    echo "SKIP Track 2 (Xvfb/xdotool not installed)" >&2
fi

echo "SDL SMOKE OK"
