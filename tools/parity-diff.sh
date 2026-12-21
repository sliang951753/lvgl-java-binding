#!/usr/bin/env bash
# Pixel-parity harness (NOT part of the binding build): screenshot the
# Java demo and the original C demo on the SAME tab at scroll-top and
# pixel-diff them. Runs on a private Xvfb display (:2) to avoid termux-x11's
# WM quirks (windowraise doesn't restack; windowmove does; windowactivate
# errors out — all measured, see docs lessons).
#
# Usage: tools/parity-diff.sh <profile|analytics|shop> [outdir]
# Preconditions:
#   - Xvfb :2 running (1400x800x24)
#   - java WidgetsDemo 1280x720 running on :2 (fresh state!)
#   - build/ref_demo built via tools/build-ref-demo.sh
# Captures ROOT crops, not window captures: Xvfb has no composite backing
# store, so `import -window` on an obscured window returns garbage/black.
set -euo pipefail
cd "$(dirname "$0")/.."
export DISPLAY=:2
TAB=${1:?tab name: profile|analytics|shop}
OUT=${2:-build/parity}
mkdir -p "$OUT"

case $TAB in
  profile)   IDX=0;;
  analytics) IDX=1;;
  shop)      IDX=2;;
  *) echo "bad tab: $TAB" >&2; exit 2;;
esac

# Tab-button centres measured from the live bar underline (1280x720 LARGE):
# buttons 640..852 / 853..1065 / 1066..1278, bar y=0..74.
declare -A TABX=( [0]=746 [1]=959 [2]=1172 )
TABY=37

JWIN=$(xdotool search --name "^lvjb widgets demo$" | head -1)
[ -n "$JWIN" ] || { echo "java demo window not found on :2" >&2; exit 1; }

bring_front() { # windowmove forces ConfigureNotify restack on this WM
  xdotool windowmove "$1" 0 0; xdotool windowraise "$1"; sleep 0.6
  eval "$(xdotool getwindowgeometry --shell "$1")"
  [ "$WIDTH" = 1280 ] && [ "$HEIGHT" = 720 ] || { echo "bad geometry" >&2; return 1; }
}

click_tab() { # $1=win $2=absx $3=absy — split steps, hold >=150ms (SDL poll)
  bring_front "$1"
  xdotool mousemove "$2" "$3"; sleep 0.5
  local under
  under=$(xdotool getmouselocation --shell | sed -n 's/^WINDOW=//p')
  [ "$under" = "$1" ] || { echo "pointer over $under, want $1" >&2; return 1; }
  xdotool mousedown 1; sleep 0.3; xdotool mouseup 1; sleep 1.5
}

scroll_top() { # wheel-up over the page body; pointer parked off-window after
  xdotool mousemove 640 400; sleep 0.3
  for i in $(seq 1 40); do xdotool click 4; done
  xdotool mousemove 1350 780
  sleep 1.2
}

shoot() { # $1=file — root crop of the 1280x720 window at 0,0
  import -window root -crop 1280x720+0+0 +repage "$1"
  local n
  n=$(identify -format %k "$1")
  [ "$n" -gt 100 ] || { echo "suspect capture: $1 has $n colours" >&2; return 1; }
  echo "$1: $n colours"
}

verify_tab() { # $1=png $2=IDX — underline must sit under the wanted tab
  python3 - "$1" "$2" <<'PY'
import sys
from PIL import Image
im = Image.open(sys.argv[1]).convert("RGB"); idx = int(sys.argv[2])
row = [im.getpixel((x, 72)) for x in range(1280)]
blue = [x for x, p in enumerate(row)
        if abs(p[0]-33) < 30 and abs(p[1]-150) < 30 and abs(p[2]-243) < 30]
runs = []
for x in blue:
    if runs and x == runs[-1][1]+1: runs[-1][1] = x
    else: runs.append([x, x])
want = (640 + idx*213, 852 + idx*213)
ok = any(abs(a-want[0]) < 6 and abs(b-want[1]) < 6 for a, b in runs)
print(f"underline {runs}, want {want}: {'OK' if ok else 'WRONG TAB'}")
sys.exit(0 if ok else 1)
PY
}

# --- Java side ---
click_tab "$JWIN" "${TABX[$IDX]}" "$TABY"
bring_front "$JWIN"
scroll_top
shoot "$OUT/java_$TAB.png"
verify_tab "$OUT/java_$TAB.png" "$IDX"

# --- C side ---
DISPLAY=:2 build/ref_demo >/dev/null 2>&1 &
REFPID=$!
trap 'kill $REFPID 2>/dev/null || true' EXIT
sleep 2.5
RWIN=$(xdotool search --name "ORIGINAL lvgl widgets demo" | head -1)
[ -n "$RWIN" ] || { echo "ref window not found" >&2; exit 1; }
if [ "$IDX" -ne 0 ]; then
  click_tab "$RWIN" "${TABX[$IDX]}" "$TABY"
fi
bring_front "$RWIN"
scroll_top
shoot "$OUT/ref_$TAB.png"
verify_tab "$OUT/ref_$TAB.png" "$IDX"

# --- diff ---
python3 - "$OUT/java_$TAB.png" "$OUT/ref_$TAB.png" "$OUT/diff_$TAB.png" <<'PY'
import sys
from PIL import Image, ImageChops
a = Image.open(sys.argv[1]).convert("RGB")
b = Image.open(sys.argv[2]).convert("RGB")
if a.size != b.size:
    print(f"SIZE MISMATCH {a.size} vs {b.size}"); sys.exit(1)
d = ImageChops.difference(a, b)
bbox = d.getbbox()
hist = d.convert("L").histogram()
n = sum(hist[1:])
total = a.size[0] * a.size[1]
print(f"diff pixels: {n}/{total} ({100*n/total:.3f}%)  bbox: {bbox}")
d.point(lambda v: min(255, v*8)).save(sys.argv[3])
PY
echo "done: $OUT/{java,ref,diff}_$TAB.png"