#!/usr/bin/env bash
# Cross-path pixel gate for the Paint fill/transform family.
#
# Drives the REAL Paint draw lambda (PaintGapsProbe) on the SW headless port and
# on the ThorVG GL headless port, then diffs the composed frames. Covers polygon
# gradient fill, PATTERN fill, rotated text (drawn into a transient sub-layer)
# and a rotated polygon with gradient fill -- the cases a hand-written C fixture
# could not reproduce on both ports.
#
# Usage: tools/run-paint-probe.sh [max_diff_ratio]
#   default threshold 0.03 (3% of pixels at 5% fuzz). Curve AA and the SW-side
#   gradient+rotation degradation account for the residual.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$PWD
THRESH=${1:-0.03}
S=${TMPDIR:-$PREFIX/tmp}
mkdir -p "$S"

if [ ! -f build/demo-classes/io/lvjb/demo/PaintGapsProbe.class ]; then
    echo "compiling probe..."
    mkdir -p build/demo-classes
    javac --release 11 -cp build/classes -d build/demo-classes \
        $(find java/src/demo/win11-paint -name '*.java')
fi

run_port() {
    local dir=$1 out=$2
    ( cd "build/$dir"
      if [ "$dir" = "cm-gl" ]; then
          export LD_LIBRARY_PATH=$PWD:$PWD/thorvg-gl-install/lib:/system/lib64:/vendor/lib64:/vendor/lib64/egl:$PREFIX/lib
          export LD_PRELOAD=$PREFIX/lib/libc++_shared.so
      else
          export LD_LIBRARY_PATH=$PWD:$PREFIX/lib
      fi
      LVJB_HEADLESS_DUMP=$out LVJB_HEADLESS_DUMP_AT=0 \
          java -Djava.library.path=$PWD \
               -cp ../../build/classes:../../build/demo-classes \
               io.lvjb.demo.PaintGapsProbe ) | grep -q "PROBE OK"
}

run_port cm    "$S/probe_sw.ppm"
run_port cm-gl "$S/probe_gl.ppm"

python3 - "$S/probe_sw.ppm" "$S/probe_gl.ppm" "$S/probe_sw.png" "$S/probe_gl.png" <<'PY'
import struct, sys, zlib
def conv(src, dst):
    raw = open(src, 'rb').read()
    h = raw.split(b'\n', 3)
    w, hh = map(int, h[1].split())
    pix = h[3]
    def ch(t, dd):
        return struct.pack('>I', len(dd)) + t + dd + struct.pack('>I', zlib.crc32(t + dd) & 0xffffffff)
    rows = b''.join(b'\x00' + pix[y*w*3:(y+1)*w*3] for y in range(hh))
    open(dst, 'wb').write(b'\x89PNG\r\n\x1a\n'
        + ch(b'IHDR', struct.pack('>IIBBBBB', w, hh, 8, 2, 0, 0, 0))
        + ch(b'IDAT', zlib.compress(rows, 9)) + ch(b'IEND', b''))
conv(sys.argv[1], sys.argv[3])
conv(sys.argv[2], sys.argv[4])
PY

AE=$(magick compare -metric AE -fuzz 5% "$S/probe_sw.png" "$S/probe_gl.png" null: 2>&1 || true)
RATIO=$(python3 -c "import sys,re; s=sys.argv[1]; m=re.search(r'\(([\d.]+)\)', s); print(m.group(1) if m else '1')" "$AE")
echo "paint probe diff: $AE (threshold $THRESH)"
python3 -c "import sys; sys.exit(0 if float(sys.argv[1]) <= float(sys.argv[2]) else 1)" "$RATIO" "$THRESH"
echo "PAINT PROBE OK"