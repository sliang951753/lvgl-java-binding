#!/usr/bin/env bash
# Cross-path pixel gates for the Paint fill/transform family.
#
# Drives the REAL Paint draw lambdas on the SW headless port and on the ThorVG GL
# headless port, then diffs the composed frames. Two probes:
#   PaintGapsProbe   - polygon gradient, PATTERN fill, rotated text (transient
#                      sub-layer), rotated polygon with gradient fill
#   PaintPickerProbe - colour-picker flyout: svField stacked alpha gradients,
#                      hueBar multi-stop gradients inside a rounded withClip,
#                      alphaBar, preview swatch
#
# These are the cases a hand-written C fixture could not reproduce on both ports.
#
# Usage: tools/run-paint-probe.sh [gaps_threshold] [picker_threshold]
#   gaps   default 0.03: curve AA plus the SW-side gradient+rotation degradation
#   picker default 0.01: residual is the card drop shadow (BOX_SHADOW is still a
#                        SW fallback in the GL unit)
set -euo pipefail
cd "$(dirname "$0")/.."
TH_GAPS=${1:-0.01}
TH_PICKER=${2:-0.01}
S=${TMPDIR:-$PREFIX/tmp}
mkdir -p "$S"

if [ ! -f build/demo-classes/io/lvjb/demo/PaintPickerProbe.class ]; then
    echo "compiling probes..."
    mkdir -p build/demo-classes
    javac --release 11 -cp build/classes -d build/demo-classes \
        $(find java/src/demo/win11-paint -name '*.java')
fi

run_port() {
    local dir=$1 out=$2 cls=$3
    ( cd "build/$dir"
      if [ "$dir" = "cm-gl" ]; then
          export LD_LIBRARY_PATH=$PWD:$PWD/thorvg-gl-install/lib:/system/lib64:/vendor/lib64:/vendor/lib64/egl:$PREFIX/lib
          export LD_PRELOAD=$PREFIX/lib/libc++_shared.so
      else
          export LD_LIBRARY_PATH=$PWD:$PREFIX/lib
      fi
      LVJB_HEADLESS_DUMP=$out LVJB_HEADLESS_DUMP_AT=0 \
          java -Djava.library.path=$PWD \
               -cp ../../build/classes:../../build/demo-classes "$cls" ) \
        | grep -qE "PROBE OK"
}

to_png() {
python3 - "$1" "$2" <<'PY'
import struct, sys, zlib
raw = open(sys.argv[1], 'rb').read()
h = raw.split(b'\n', 3)
w, hh = map(int, h[1].split())
pix = h[3]
def ch(t, dd):
    return struct.pack('>I', len(dd)) + t + dd + struct.pack('>I', zlib.crc32(t + dd) & 0xffffffff)
rows = b''.join(b'\x00' + pix[y*w*3:(y+1)*w*3] for y in range(hh))
open(sys.argv[2], 'wb').write(b'\x89PNG\r\n\x1a\n'
    + ch(b'IHDR', struct.pack('>IIBBBBB', w, hh, 8, 2, 0, 0, 0))
    + ch(b'IDAT', zlib.compress(rows, 9)) + ch(b'IEND', b''))
PY
}

gate() {
    local name=$1 cls=$2 th=$3
    run_port cm    "$S/${name}_sw.ppm" "$cls"
    run_port cm-gl "$S/${name}_gl.ppm" "$cls"
    to_png "$S/${name}_sw.ppm" "$S/${name}_sw.png"
    to_png "$S/${name}_gl.ppm" "$S/${name}_gl.png"
    local ae ratio
    ae=$(magick compare -metric AE -fuzz 5% "$S/${name}_sw.png" "$S/${name}_gl.png" null: 2>&1 || true)
    ratio=$(python3 -c "import sys,re; m=re.search(r'\(([\d.]+)\)', sys.argv[1]); print(m.group(1) if m else '1')" "$ae")
    echo "$name diff: $ae (threshold $th)"
    python3 -c "import sys; sys.exit(0 if float(sys.argv[1]) <= float(sys.argv[2]) else 1)" "$ratio" "$th"
}

gate gaps   io.lvjb.demo.PaintGapsProbe   "$TH_GAPS"
gate picker io.lvjb.demo.PaintPickerProbe "$TH_PICKER"
echo "PAINT PROBES OK"