/**
 * @file lv_conf.h
 * @brief lvgl-java-binding project LVGL configuration (v9.6.1).
 *
 * Minimal explicit config; everything else falls back to
 * lv_conf_internal.h defaults. Vector graphics is always-on per design
 * (design-events-and-vector.md §4 Q4); backend chosen per port.
 */
/* SDL smoke port: enable LVGL's built-in SDL2 driver only when the port
 * is selected (CMake passes -DLVJB_PORT_SDL=1). Headless stays SDL-free.
 * Must come BEFORE the include guard: lv_conf_internal.h checks
 * LV_CONF_H-defined-ness only via #ifndef at include time. */
#if defined(LVJB_PORT_SDL) && LVJB_PORT_SDL
#define LV_USE_SDL 0
#if defined(LVJB_SDL_HEADER_FLAT) && LVJB_SDL_HEADER_FLAT
#define LV_SDL_INCLUDE_PATH <SDL.h>
#endif
#define LV_SDL_RENDER_MODE LV_DISPLAY_RENDER_MODE_DIRECT
#define LV_SDL_DIRECT_EXIT 0    /* binding owns process lifetime */
#define LV_SDL_MOUSEWHEEL_MODE LV_SDL_MOUSEWHEEL_MODE_ENCODER
#endif
/* Win32 port: LVGL's built-in Windows driver (native window + GDI frame
 * buffer + pointer/keypad/encoder). CMake passes -DLVJB_PORT_WIN32=1. The
 * driver runs its own window/message thread, so it requires LVGL's
 * Windows OSAL (lv_lock); see LV_USE_OS below. */
#if defined(LVJB_PORT_WIN32) && LVJB_PORT_WIN32
#define LV_USE_WINDOWS 1
#endif

#ifndef LV_CONF_H
#define LV_CONF_H

/* clang-format off */

#define LV_COLOR_FORMAT_DEFAULT LV_COLOR_FORMAT_ARGB8888

/* stdlib: use platform C heap so large multi-tab/HD apps + FreeType + layers
 * never hit a fixed static pool ceiling. */
#define LV_USE_STDLIB_MALLOC    LV_STDLIB_CLIB
#define LV_USE_STDLIB_STRING    LV_STDLIB_CLIB
#define LV_USE_STDLIB_SPRINTF   LV_STDLIB_CLIB

/* Threading: the binding owns its render thread (native/src/port/os).
 * LVGL needs its own OSAL only when a driver touches LVGL from another
 * thread: the Win32 driver's window thread does, under lv_lock(). */
#if defined(LVJB_PORT_WIN32) && LVJB_PORT_WIN32
#define LV_USE_OS   LV_OS_WINDOWS
/* FreeType + ThorVG require >= 32 KiB draw-thread stack when LV_USE_OS is on */
#define LV_DRAW_THREAD_STACK_SIZE (64 * 1024)
#else
#define LV_USE_OS   LV_OS_NONE      /* binding owns threading in the port */
#endif
#define LV_DEF_REFR_PERIOD 8

/* Widgets exposed by WidgetType (M2 set) */
#define LV_USE_LABEL    1
#define LV_USE_OBSERVER 1
#define LV_USE_SYSMON   1
#ifdef LVJB_PERF_OVERLAY
#define LV_USE_PERF_MONITOR 1
#define LV_USE_PERF_MONITOR_LOG_MODE 0
#define LV_USE_PERF_MONITOR_POS LV_ALIGN_BOTTOM_RIGHT
#else
#define LV_USE_PERF_MONITOR 0
#endif
#define LV_USE_MEM_MONITOR  0
#define LV_USE_BUTTON   1
#define LV_USE_SLIDER   1
#define LV_USE_ARC      1
#define LV_USE_BAR      1
#define LV_USE_SWITCH   1
#define LV_USE_CHECKBOX 1
#define LV_USE_IMAGE    1
#define LV_USE_LINE     1

/* W1: form widgets */
#define LV_USE_DROPDOWN     1
#define LV_USE_TEXTAREA     1
#define LV_USE_KEYBOARD     1
#define LV_USE_ROLLER       1
#define LV_USE_SPINBOX      1
#define LV_USE_BUTTONMATRIX 1

/* W2: containers & navigation */
#define LV_USE_TABVIEW  1
#define LV_USE_TILEVIEW 1
#define LV_USE_MSGBOX   1
#define LV_USE_CALENDAR 1
#define LV_USE_CALENDAR_HEADER_ARROW 1
#define LV_USE_CALENDAR_HEADER_DROPDOWN 1

/* W3: data display */
#define LV_USE_CHART    1
#define LV_USE_TABLE    1
#define LV_USE_SCALE    1
#define LV_USE_SPAN     1
#define LV_USE_ARCLABEL 1
#define LV_USE_LED      1
#define LV_USE_SPINNER  1

/* W4: media & code widgets. qrcode selects canvas; lottie needs
 * vector+ThorVG (already on above). gif = bundled AnimatedGIF, no ext dep. */
#define LV_USE_ANIMIMG    1
#define LV_USE_IMAGEBUTTON 1
#define LV_USE_CANVAS     1
#define LV_USE_QRCODE     1
#define LV_USE_BARCODE    1
#define LV_USE_GIF        1
#define LV_USE_LOTTIE     0

/* W0: file assets (image src) + PNG decode. Platform fs driver is an OS
 * decision made HERE (engine side); Java always passes "A:" + absolute
 * path ("A:/abs/path" on POSIX, "A:C:\\abs\\path" on Windows) — the
 * letter is the only contract. */
#if defined(_WIN32)
#define LV_USE_FS_WIN32 1
#define LV_FS_WIN32_LETTER 'A'
#define LV_FS_WIN32_PATH ""
#else
#define LV_USE_FS_POSIX 1
#define LV_FS_POSIX_LETTER 'A'
#define LV_FS_POSIX_PATH ""
#endif
#define LV_USE_LODEPNG 1
#define LV_CACHE_DEF_SIZE (8 * 1024 * 1024)
#define LV_IMAGE_HEADER_CACHE_DEF_CNT 64

/* Vector graphics: always-on (design decision). SW backend via ThorVG
 * internal for the headless/SDL ports; GPU backends override per-port. */
#define LV_USE_FLOAT 1              /* required by LV_USE_MATRIX in 9.6 */
#define LV_USE_VECTOR_GRAPHIC 1
#define LV_USE_MATRIX 1
#define LV_USE_THORVG 0
#define LV_USE_DRAW_THORVG_GL 1
#define LV_USE_DRAW_SW 0   /* pure ThorVG GL path: SW draw unit compiled out */
#define LV_DRAW_HAS_VECTOR_SUPPORT 1
#define LV_USE_THORVG_INTERNAL 0
/* D1d internal clip: rounded-corner masking of sub-layers needs the complex
 * SW mask engine (lv_draw_mask_rect); explicit per lv_conf discipline. */
#define LV_DRAW_SW_COMPLEX 0
/* D1e: LINEAR/RADIAL/CONICAL gradients on FILL/TRIANGLE (lv_grad_*_init) */
#define LV_USE_DRAW_SW_COMPLEX_GRADIENTS 0
/* D1e: up to 4 gradient stops on the wire (LVGL default is 2) */
#define LV_GRADIENT_MAX_STOPS 4

/* Built-in fonts for TEXT_STYLE descriptor size ids (StyleDescriptor.text).
 * 14 is LVGL's default; enable the rest of the v1 size set. */
#define LV_FONT_MONTSERRAT_12 1
#define LV_FONT_MONTSERRAT_16 1
#define LV_FONT_MONTSERRAT_18 1
#define LV_FONT_MONTSERRAT_20 1
#define LV_FONT_MONTSERRAT_24 1
#define LV_FONT_MONTSERRAT_28 1

/* M4d TTF fonts: engine is a PLATFORM decision (FreeType here, resolved
 * by LVGL's cmake via pkg-config). Java only registers names/aliases/
 * fallback chains + file paths; it never sees the engine. */
#define LV_USE_FONT_MANAGER 1
#define LV_FONT_MANAGER_NAME_MAX_LEN 32   /* per-name cap in a family chain */
#define LV_USE_FREETYPE 1
#define LV_FREETYPE_USE_LVGL_PORT 0       /* platform libc file I/O */
#define LV_FREETYPE_CACHE_FT_GLYPH_CNT 256

/* Diagnostics: asserts on for development; log off (quiet tests) */
#define LV_USE_ASSERT_NULL          1
#define LV_USE_ASSERT_MALLOC        1
#define LV_USE_ASSERT_OBJ           1
#define LV_USE_LOG 1
#define LV_LOG_LEVEL LV_LOG_LEVEL_USER
#define LV_LOG_PRINTF 1

/* clang-format on */
#endif /* LV_CONF_H */