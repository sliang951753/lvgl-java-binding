#!/usr/bin/env bash
# Rebuild the ORIGINAL LVGL 9.6.1 widgets-demo reference runner (SDL).
# Throwaway comparison harness — links the cm-sdl LVGL static libs, which
# were compiled WITH -DLVJB_PORT_SDL=1 (SDL driver + encoder mousewheel).
# A previous ad-hoc build missed that define => half-frozen reference
# (no timer/anim refresh path); this script is the reproducible fix.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$PWD
LV=$ROOT/build/lvgl-961
LIBDIR=$ROOT/build/cm-sdl/_deps/lvgl-build
OBJDIR=$ROOT/build/refobj
mkdir -p "$OBJDIR"
CFLAGS="-O2 -DLVJB_PORT_SDL=1 -DLV_CONF_PATH=\"$ROOT/build/refconf/lv_conf.h\" \
   -DLV_KCONFIG_IGNORE -DLV_LVGL_H_INCLUDE_SIMPLE \
   -I$LV/include/lvgl -I$LV -I$LV/src $(pkg-config --cflags sdl2 freetype2)"
# demo objects in the cmake lib were compiled with LV_USE_DEMO_WIDGETS=0
# (empty .o) — compile the demo sources fresh against refconf.
for f in "$LV"/demos/widgets/*.c "$LV"/demos/widgets/assets/*.c "$LV"/demos/lv_demos.c; do
    o="$OBJDIR/$(basename "${f%.c}").o"
    [ "$o" -nt "$f" ] || cc $CFLAGS -c "$f" -o "$o"
done
cc $CFLAGS tools/ref_demo_main.c "$OBJDIR"/*.o \
   "$LIBDIR/liblvgl.a" "$LIBDIR/liblvgl_thorvg.a" \
   $(pkg-config --libs sdl2) -lfreetype -lm -lstdc++ \
   -o build/ref_demo
echo "ref_demo rebuilt: $ROOT/build/ref_demo"
