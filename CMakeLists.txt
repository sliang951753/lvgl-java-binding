cmake_minimum_required(VERSION 3.20)
project(lvgl_java_binding C CXX)  # CXX: ThorVG internal (vector backend)

set(CMAKE_C_STANDARD 99)
set(CMAKE_CXX_STANDARD 14)
# static libs (lvgl, lvjb_*) link into liblvjb_native.so
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# ---- Options ---------------------------------------------------------------
find_package(Python3 COMPONENTS Interpreter REQUIRED)
set(LVJB_PORT "headless" CACHE STRING "Platform backend: headless | sdl | sdl_egl | tgui | win32")
set_property(CACHE LVJB_PORT PROPERTY STRINGS headless sdl sdl_egl tgui win32)
set(_lvjb_valid_ports headless sdl sdl_egl tgui win32)
if(NOT LVJB_PORT IN_LIST _lvjb_valid_ports)
    message(FATAL_ERROR "Unknown LVJB_PORT='${LVJB_PORT}'. Expected one of: ${_lvjb_valid_ports}")
endif()
option(LVJB_DRAW_THORVG_GL "ThorVG GL draw unit (GPU vector/canvas, zero-copy display)" OFF)
# EGL/GLES driver selection: sdl_egl runs on SDL's windowing (Mesa on X11,
# ANGLE D3D11 on Windows), headless GL / Termux:GUI use the system Adreno driver.
# On-screen ports get the LVGL bottom-right perf overlay; the headless baseline
# keeps it off because it perturbs the pixel-golden readback tests.
if(LVJB_PORT STREQUAL "sdl" OR LVJB_PORT STREQUAL "sdl_egl" OR LVJB_PORT STREQUAL "tgui")
    add_compile_definitions(LVJB_PERF_OVERLAY=1)
endif()
set(LVJB_WIN_RUNTIME_DLLS "")
include(FetchContent)
if(LVJB_PORT STREQUAL "sdl_egl" OR (WIN32 AND LVJB_DRAW_THORVG_GL))
    if(WIN32)
        # Precompiled ANGLE (libEGL + libGLESv2 + Khronos headers) for Windows x64.
        set(LVJB_WIN_ANGLE_DIR "" CACHE PATH "Path to prebuilt ANGLE x64 root (containing include/, lib/, bin/)")
        if(LVJB_WIN_ANGLE_DIR STREQUAL "" AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/build/deps/angle/angle-x64/include/EGL/egl.h")
            set(LVJB_WIN_ANGLE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/build/deps/angle/angle-x64" CACHE PATH "" FORCE)
        endif()
        if(LVJB_WIN_ANGLE_DIR STREQUAL "")
            FetchContent_Declare(
                win_angle
                URL https://github.com/mmozeiko/build-angle/releases/download/2026-12-27/angle-x64-2026-12-27.zip
                DOWNLOAD_EXTRACT_TIMESTAMP TRUE
            )
            FetchContent_GetProperties(win_angle)
            if(NOT win_angle_POPULATED)
                FetchContent_Populate(win_angle)
            endif()
            set(_lvjb_angle_root "${win_angle_SOURCE_DIR}")
            if(EXISTS "${win_angle_SOURCE_DIR}/angle-x64/include/EGL/egl.h")
                set(_lvjb_angle_root "${win_angle_SOURCE_DIR}/angle-x64")
            endif()
        else()
            set(_lvjb_angle_root "${LVJB_WIN_ANGLE_DIR}")
        endif()
        add_library(lvjb_win_egl SHARED IMPORTED)
        set_target_properties(lvjb_win_egl PROPERTIES
            IMPORTED_IMPLIB "${_lvjb_angle_root}/lib/libEGL.dll.lib"
            IMPORTED_LOCATION "${_lvjb_angle_root}/bin/libEGL.dll"
            INTERFACE_INCLUDE_DIRECTORIES "${_lvjb_angle_root}/include")
        add_library(lvjb_win_glesv2 SHARED IMPORTED)
        set_target_properties(lvjb_win_glesv2 PROPERTIES
            IMPORTED_IMPLIB "${_lvjb_angle_root}/lib/libGLESv2.dll.lib"
            IMPORTED_LOCATION "${_lvjb_angle_root}/bin/libGLESv2.dll"
            INTERFACE_INCLUDE_DIRECTORIES "${_lvjb_angle_root}/include")
        set(LVJB_EGL_LIBS lvjb_win_egl lvjb_win_glesv2)
        list(APPEND LVJB_WIN_RUNTIME_DLLS
            "${_lvjb_angle_root}/bin/libEGL.dll"
            "${_lvjb_angle_root}/bin/libGLESv2.dll"
            "${_lvjb_angle_root}/bin/d3dcompiler_47.dll")
    else()
        find_package(PkgConfig REQUIRED)
        pkg_check_modules(LVJB_EGL REQUIRED IMPORTED_TARGET egl glesv2)
        set(LVJB_EGL_LIBS PkgConfig::LVJB_EGL)
    endif()
else()
    set(LVJB_EGL_LIBS /system/lib64/libEGL.so /system/lib64/libGLESv2.so)
endif()
option(LVJB_FETCH_SDL2 "Build SDL2 from source via FetchContent instead of pkg-config" OFF)
if(LVJB_PORT STREQUAL "sdl" OR LVJB_PORT STREQUAL "sdl_egl")
    add_compile_definitions(LVJB_PORT_SDL=1)
    if(NOT WIN32)
        # LVGL's lv_sdl_sw.c uses aligned_alloc (C11); expose it on bionic.
        add_compile_definitions(_GNU_SOURCE _ISOC11_SOURCE)
    endif()
    if(WIN32 AND LVJB_PORT STREQUAL "sdl_egl")
        # Precompiled SDL2 VC x64 for Windows.
        set(LVJB_WIN_SDL2_DIR "" CACHE PATH "Path to prebuilt SDL2 VC root (containing include/, lib/x64/)")
        if(LVJB_WIN_SDL2_DIR STREQUAL "" AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/build/deps/sdl2/SDL2-2.32.10/include/SDL.h")
            set(LVJB_WIN_SDL2_DIR "${CMAKE_CURRENT_SOURCE_DIR}/build/deps/sdl2/SDL2-2.32.10" CACHE PATH "" FORCE)
        endif()
        if(LVJB_WIN_SDL2_DIR STREQUAL "")
            FetchContent_Declare(
                win_sdl2
                URL https://github.com/libsdl-org/SDL/releases/download/release-2.32.10/SDL2-devel-2.32.10-VC.zip
                DOWNLOAD_EXTRACT_TIMESTAMP TRUE
            )
            FetchContent_GetProperties(win_sdl2)
            if(NOT win_sdl2_POPULATED)
                FetchContent_Populate(win_sdl2)
            endif()
            set(_lvjb_sdl2_root "${win_sdl2_SOURCE_DIR}")
            if(EXISTS "${win_sdl2_SOURCE_DIR}/SDL2-2.32.10/include/SDL.h")
                set(_lvjb_sdl2_root "${win_sdl2_SOURCE_DIR}/SDL2-2.32.10")
            endif()
        else()
            set(_lvjb_sdl2_root "${LVJB_WIN_SDL2_DIR}")
        endif()
        add_library(lvjb_win_sdl2 SHARED IMPORTED)
        set_target_properties(lvjb_win_sdl2 PROPERTIES
            IMPORTED_IMPLIB "${_lvjb_sdl2_root}/lib/x64/SDL2.lib"
            IMPORTED_LOCATION "${_lvjb_sdl2_root}/lib/x64/SDL2.dll"
            INTERFACE_INCLUDE_DIRECTORIES "${_lvjb_sdl2_root}/include")
        set(LVJB_SDL2_LIB lvjb_win_sdl2)
        list(APPEND LVJB_WIN_RUNTIME_DLLS "${_lvjb_sdl2_root}/lib/x64/SDL2.dll")
        set(CONFIG_LV_USE_SDL OFF CACHE BOOL "" FORCE)
        set(LV_USE_SDL OFF CACHE BOOL "" FORCE)
    elseif(LVJB_FETCH_SDL2)
        add_compile_definitions(LVJB_SDL_HEADER_FLAT=1)
        set(LV_USE_PKG_CONFIG_SDL2 OFF CACHE BOOL "" FORCE)
        set(CONFIG_LV_USE_SDL OFF CACHE BOOL "" FORCE)
        FetchContent_Declare(
            sdl2
            GIT_REPOSITORY https://github.schneider-electric.com/HMI-VijeoDesigner/sdl.git
            GIT_TAG        main
            GIT_SHALLOW    TRUE
        )
        set(SDL_SHARED           OFF CACHE BOOL "" FORCE)
        set(SDL_STATIC           ON  CACHE BOOL "" FORCE)
        set(SDL_STATIC_PIC       ON  CACHE BOOL "" FORCE)
        set(SDL_TEST             OFF CACHE BOOL "" FORCE)
        set(SDL2_DISABLE_INSTALL ON  CACHE BOOL "" FORCE)
        set(SDL_LIBC             ON  CACHE BOOL "" FORCE)
        FetchContent_MakeAvailable(sdl2)
        set(LVJB_SDL2_LIB SDL2::SDL2-static)
    else()
        # LVGL's built-in SDL2 driver + pkg-config resolution (Termux/desktop ships sdl2)
        set(LV_USE_PKG_CONFIG_SDL2 ON CACHE BOOL "" FORCE)
        # LVGL links SDL2 PRIVATE into its static lib; the final shared link
        # must carry -lSDL2 itself.
        find_package(PkgConfig REQUIRED)
        pkg_check_modules(SDL2 REQUIRED IMPORTED_TARGET sdl2)
        set(LVJB_SDL2_LIB PkgConfig::SDL2)
        if(LVJB_PORT STREQUAL "sdl_egl")
            # sdl_egl uses SDL2 directly (own EGL port), not LVGL's SDL driver.
            set(CONFIG_LV_USE_SDL OFF CACHE BOOL "" FORCE)
            set(LV_USE_SDL OFF CACHE BOOL "" FORCE)
        endif()
    endif()
elseif(LVJB_PORT STREQUAL "win32")
    # LVGL's built-in Windows driver (native window, GDI, Win32 input).
    # lv_conf.h keys LV_USE_WINDOWS + LV_USE_OS=LV_OS_WINDOWS off this.
    if(NOT WIN32)
        message(FATAL_ERROR "LVJB_PORT=win32 requires a Windows target")
    endif()
    add_compile_definitions(LVJB_PORT_WIN32=1)
endif()
option(LVJB_BUILD_JNI "Build JNI bridge into lvjb_native (uses vendored JNI headers, no JDK required)" ON)
option(LVJB_BUILD_JAR "Legacy: build lvjb.jar via CMake/Python (prefer Gradle: ./gradlew :lvjb-core:jar)" OFF)
option(LVJB_BUILD_TESTS "Build native unit tests" ON)
set(LVJB_BUILD_DEMO "" CACHE STRING
    "Legacy: standalone demo fat-JAR (prefer Gradle: ./gradlew :lvjb-demos:build)")
set_property(CACHE LVJB_BUILD_DEMO PROPERTY STRINGS
    "" SchneiderConfigApp Win11ExplorerApp Win11SettingsApp SmartHomeApp WidgetsDemo ALL)
set(LVJB_DEMO_FONTS "" CACHE STRING
    "Optional semicolon-separated TTF/TTC font paths to embed into demo JAR(s) under assets/fonts/")

# ---- Toolchain portability ----------------------------------------------------
if(MSVC)
    # Sources are UTF-8 (comments + string literals); MSVC otherwise reads
    # them in the ANSI code page.
    add_compile_options("$<$<COMPILE_LANGUAGE:C,CXX>:/utf-8>")
    # strdup/fopen/snprintf are standard here; silence MSVC's deprecations.
    # _DISABLE_CONSTEXPR_MUTEX_CONSTRUCTOR: JDK 11 bundles an older msvcp140.dll
    # (14.31) that crashes on MSVC 17.10+'s constexpr std::mutex constructor.
    add_compile_definitions(_CRT_SECURE_NO_WARNINGS _CRT_NONSTDC_NO_DEPRECATE
                            _DISABLE_CONSTEXPR_MUTEX_CONSTRUCTOR)
endif()

# ---- FreeType (M4d TTF fonts; engine is a platform decision) ----------------
# LVGL links freetype PRIVATE into its static lib, so every final binary
# (shared lib AND test executables) must carry -lfreetype itself. Same rule
# as SDL2 (design.md lesson 15).
# Windows has no system FreeType/pkg-config: build it from source (static,
# no zlib/png/bzip2/brotli/harfbuzz deps). Elsewhere use pkg-config.
if(WIN32)
    set(_lvjb_fetch_ft_default ON)
else()
    set(_lvjb_fetch_ft_default OFF)
endif()
option(LVJB_FETCH_FREETYPE "Build FreeType from source instead of pkg-config"
       ${_lvjb_fetch_ft_default})
if(LVJB_FETCH_FREETYPE)
    # Release tarball (no git history, no submodules): far more robust
    # than a clone on slow links. Offline: -DFETCHCONTENT_SOURCE_DIR_FREETYPE=<dir>
    FetchContent_Declare(
        freetype
        URL      https://github.com/freetype/freetype/archive/refs/tags/VER-2-14-3.tar.gz
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE   # same tag LVGL 9.6.1 fetches
    )
    set(FT_DISABLE_ZLIB     ON  CACHE BOOL "" FORCE)  # bundled gzip copy
    set(FT_DISABLE_BZIP2    ON  CACHE BOOL "" FORCE)
    set(FT_DISABLE_PNG      ON  CACHE BOOL "" FORCE)
    set(FT_DISABLE_HARFBUZZ ON  CACHE BOOL "" FORCE)
    set(FT_DISABLE_BROTLI   ON  CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS   OFF CACHE BOOL "" FORCE)
    set(SKIP_INSTALL_ALL    ON  CACHE BOOL "" FORCE)  # don't install freetype into bin/
    FetchContent_MakeAvailable(freetype)
    set(LVJB_FREETYPE_LIB freetype)
    # We wire freetype into lvgl ourselves (below); keep LVGL's own
    # find_package/pkg-config/fetch resolution out of it.
    set(CONFIG_LV_USE_FREETYPE OFF CACHE BOOL "" FORCE)
else()
    find_package(PkgConfig REQUIRED)
    pkg_check_modules(FREETYPE REQUIRED IMPORTED_TARGET freetype2)
    set(LVJB_FREETYPE_LIB PkgConfig::FREETYPE)
    set(LV_USE_PKG_CONFIG_FREETYPE ON CACHE BOOL "" FORCE)
    # LVGL's dependencies.cmake gates on CONFIG_LV_USE_FREETYPE, which is only
    # auto-derived when LV_BUILD_SET_CONFIG_OPTS parses lv_conf.h. Set it
    # explicitly so LVGL's own cmake adds the freetype include dirs.
    set(CONFIG_LV_USE_FREETYPE ON CACHE BOOL "" FORCE)
endif()
# freetype includes are PRIVATE to the lvgl target, but lvgl_examples /
# lvgl_demos include lv_freetype_private.h without them -> keep them off
# (the binding never uses LVGL's example/demo code). The gates are the
# CONFIG_LV_BUILD_* options, not LV_BUILD_*.
set(CONFIG_LV_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(CONFIG_LV_BUILD_DEMOS OFF CACHE BOOL "" FORCE)
set(LV_BUILD_INSTALL OFF CACHE BOOL "" FORCE)  # only install binding outputs into bin/

# ---- LVGL via FetchContent (no system packages) ----------------------------
option(LVJB_HEADLESS_NANOVG "Headless port renders via NanoVG EGL pbuffer (benchmark)" OFF)
if(LVJB_HEADLESS_NANOVG)
    set(LV_BUILD_CONF_PATH ${CMAKE_CURRENT_SOURCE_DIR}/native/lv_conf_nanovg.h CACHE STRING "" FORCE)
    add_compile_definitions(LVJB_HEADLESS_NANOVG=1)
elseif(LVJB_DRAW_THORVG_GL)
    set(LV_BUILD_CONF_PATH ${CMAKE_CURRENT_SOURCE_DIR}/native/lv_conf_thorvg_gl.h CACHE STRING "" FORCE)
    # Disable LVGL bundled SW ThorVG before LVGL configure (avoid tvg_* clash).
    set(CONFIG_LV_USE_THORVG OFF CACHE BOOL "" FORCE)
    set(CONFIG_LV_USE_THORVG_INTERNAL OFF CACHE BOOL "" FORCE)
else()
    set(LV_BUILD_CONF_PATH ${CMAKE_CURRENT_SOURCE_DIR}/native/lv_conf.h CACHE STRING "" FORCE)
endif()
# Reuse an existing checkout for EVERY build dir (build/cm, build/win-*):
# without this, a fresh build dir re-clones (and first wipes) SOURCE_DIR.
if((NOT DEFINED FETCHCONTENT_SOURCE_DIR_LVGL OR FETCHCONTENT_SOURCE_DIR_LVGL STREQUAL "")
   AND EXISTS ${CMAKE_CURRENT_SOURCE_DIR}/build/lvgl-961/CMakeLists.txt)
    set(FETCHCONTENT_SOURCE_DIR_LVGL "${CMAKE_CURRENT_SOURCE_DIR}/build/lvgl-961"
        CACHE PATH "Local LVGL 9.6.1 checkout" FORCE)
endif()
if(WIN32)
    set(_lvjb_lvgl_patch_cmd ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/apply_lvgl_patches.py
        ${CMAKE_CURRENT_SOURCE_DIR}/patches/lvgl-9.6.1-nanovg-readback.patch
        ${CMAKE_CURRENT_SOURCE_DIR}/patches/lvgl-9.6.1-thorvg-gl.patch)
else()
    set(_lvjb_lvgl_patch_cmd bash -c "patch -p1 -N -r /dev/null < ${CMAKE_CURRENT_SOURCE_DIR}/patches/lvgl-9.6.1-nanovg-readback.patch || true; patch -p1 -N -r /dev/null < ${CMAKE_CURRENT_SOURCE_DIR}/patches/lvgl-9.6.1-thorvg-gl.patch || true")
endif()
FetchContent_Declare(
    lvgl
    GIT_REPOSITORY https://github.com/lvgl/lvgl.git
    GIT_TAG        v9.6.1   # pinned; bump deliberately + re-run codegen
    GIT_SHALLOW    TRUE
    # GLES acceleration: single-shot canvas-layer readback (one glReadPixels +
    # CPU Y-flip instead of one glReadPixels per row). Idempotent (-N skips
    # already-applied hunks on the reused local checkout). See
    # docs/benchmark-nanovg-vs-sw.md.
    PATCH_COMMAND  ${_lvjb_lvgl_patch_cmd}
#    SOURCE_DIR     ${CMAKE_CURRENT_SOURCE_DIR}/build/lvgl-961  # reuse local checkout if present
)
FetchContent_MakeAvailable(lvgl)
if(WIN32 AND LVJB_DRAW_THORVG_GL)
    # Also ensure patches are applied when reusing an existing FETCHCONTENT_SOURCE_DIR_LVGL
    # (FetchContent skips PATCH_COMMAND when FETCHCONTENT_SOURCE_DIR_* is set).
    execute_process(
        COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/apply_lvgl_patches.py
            ${CMAKE_CURRENT_SOURCE_DIR}/patches/lvgl-9.6.1-nanovg-readback.patch
            ${CMAKE_CURRENT_SOURCE_DIR}/patches/lvgl-9.6.1-thorvg-gl.patch
        WORKING_DIRECTORY ${lvgl_SOURCE_DIR}
    )
endif()
if(LVJB_PORT STREQUAL "sdl" OR LVJB_PORT STREQUAL "sdl_egl")
    # lv_sdl_sw.c uses aligned_alloc (C11); LVGL defaults to C99 which hides it.
    set_target_properties(lvgl PROPERTIES C_STANDARD 11)
endif()
if(LVJB_FETCH_FREETYPE)
    # lv_freetype.c needs <ft2build.h>; static lvgl carries the link dep on
    # to every consumer as $<LINK_ONLY:freetype>.
    target_link_libraries(lvgl PRIVATE freetype)
endif()
if(LVJB_PORT STREQUAL "sdl" AND LVJB_FETCH_SDL2)
    # lv_sdl_window.c needs <SDL.h> from FetchContent SDL2
    target_link_libraries(lvgl PRIVATE ${LVJB_SDL2_LIB})
endif()

# ---- OS services (threads/locks/time/atomics; lvjb_os.h) --------------------
# The core and JNI layers are platform independent; this is the only place
# OS primitives are implemented. Selected by OS family, not by display port.
if(WIN32)
    add_library(lvjb_os STATIC native/src/port/os/lvjb_os_win32.c)
else()
    add_library(lvjb_os STATIC native/src/port/os/lvjb_os_posix.c)
    find_package(Threads REQUIRED)
    target_link_libraries(lvjb_os PUBLIC Threads::Threads)
endif()
target_include_directories(lvjb_os PUBLIC native/include)

# ---- Binding native core ----------------------------------------------------
add_library(lvjb_core STATIC
    native/src/core/lvjb_core.c
    native/src/core/lvjb_registry.c
    native/src/core/lvjb_widgets.c
    native/src/core/lvjb_event_ring.c
    native/src/core/lvjb_bridge.c
    native/src/core/lvjb_events.c
    native/src/core/lvjb_vector.c
    native/src/core/lvjb_style.c
    native/src/core/lvjb_style_sheet.c
    native/src/core/lvjb_fonts.c
    native/src/core/lvjb_media.c
    native/src/core/lvjb_forms.c
    native/src/core/lvjb_nav.c
    native/src/core/lvjb_focus.c
    native/src/core/lvjb_display.c
    native/src/core/lvjb_assets.c
    native/src/core/lvjb_media2.c
    native/src/core/lvjb_canvas.c
    native/src/core/lvjb_richedit.c
    native/src/core/lvjb_anim.c
)
target_include_directories(lvjb_core PUBLIC native/include)
# H1: NO ${lvgl_SOURCE_DIR}/src include — the public-API-only red line is
# now compiler-enforced (lesson 35 removed all *_private.h includes; the
# D1-era include path was stale and would silently re-allow them).
# Link FreeType PUBLIC here so lvjb_port, lvjb_native, and all test binaries
# inherit it transitively without duplicating link lines.
target_link_libraries(lvjb_core PUBLIC lvgl lvjb_os ${LVJB_FREETYPE_LIB})

# ---- Port backend (all platform code lives here) ----------------------------
add_library(lvjb_port STATIC native/src/port/lvjb_port_${LVJB_PORT}.c)
target_link_libraries(lvjb_port PUBLIC lvjb_core)
if(LVJB_HEADLESS_NANOVG)
    target_include_directories(lvjb_port PRIVATE ${lvgl_SOURCE_DIR}/src)
endif()
if(LVJB_DRAW_THORVG_GL)
    target_include_directories(lvjb_port PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/native/src/draw)
    target_link_libraries(lvjb_port PUBLIC lvjb_draw_thorvg_gl ${LVJB_EGL_LIBS})
endif()
if(LVJB_PORT STREQUAL "sdl" OR LVJB_PORT STREQUAL "sdl_egl")
    target_link_libraries(lvjb_port PUBLIC ${LVJB_SDL2_LIB})
endif()
if(LVJB_PORT STREQUAL "sdl_egl" AND NOT LVJB_DRAW_THORVG_GL)
    message(FATAL_ERROR "LVJB_PORT=sdl_egl requires -DLVJB_DRAW_THORVG_GL=ON")
endif()
if(LVJB_PORT STREQUAL "tgui")
    if(NOT LVJB_DRAW_THORVG_GL)
        message(FATAL_ERROR "LVJB_PORT=tgui requires -DLVJB_DRAW_THORVG_GL=ON")
    endif()
    # NOTE: do NOT link libandroid here. It pulls libandroid_runtime, whose
    # JNI_OnLoad registers com/android/internal/protolog/ProtoLogNative and aborts
    # in a standalone JVM (Java demos). The port only uses the AHardwareBuffer*
    # type via termuxgui + eglGetNativeClientBufferANDROID (EGL ext), no libandroid
    # function calls, so the link is unnecessary.
    target_link_libraries(lvjb_port PUBLIC termuxgui)
endif()

# ---- ThorVG GL draw unit (GPU vector/canvas; LVGL stays pristine) ------------
# The draw unit lives in native/src/draw (lvjb-managed), NOT inside the fetched
# LVGL tree. It needs LVGL private draw headers, so it is a SEPARATE target with
# its own ${lvgl_SOURCE_DIR}/src include (lvjb_core stays public-API-only).
if(LVJB_DRAW_THORVG_GL)
    include(ExternalProject)
    if((NOT DEFINED FETCHCONTENT_SOURCE_DIR_THORVG_GL OR FETCHCONTENT_SOURCE_DIR_THORVG_GL STREQUAL "")
       AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/build/deps/thorvg-src/meson.build")
        set(FETCHCONTENT_SOURCE_DIR_THORVG_GL "${CMAKE_CURRENT_SOURCE_DIR}/build/deps/thorvg-src"
            CACHE PATH "Local ThorVG v1.1.4 checkout" FORCE)
    endif()
    # ThorVG v1.1.4 with CPU+GL engines, GLES extra, C API (meson).
    FetchContent_Declare(thorvg_gl
        GIT_REPOSITORY https://github.com/thorvg/thorvg.git
        GIT_TAG        v1.1.4
        GIT_SHALLOW    TRUE
        SOURCE_SUBDIR  _unused_   # meson build, not add_subdirectory
    )
    FetchContent_GetProperties(thorvg_gl)
    if(NOT thorvg_gl_POPULATED)
        FetchContent_Populate(thorvg_gl)
    endif()
    set(THORVG_GL_INSTALL "${CMAKE_CURRENT_BINARY_DIR}/thorvg-gl-install")
    file(MAKE_DIRECTORY "${THORVG_GL_INSTALL}/include/thorvg-1")
    # Disable LVGL's bundled SW ThorVG to avoid tvg_* symbol clash with external GL ThorVG.
    set(CONFIG_LV_USE_THORVG OFF CACHE BOOL "" FORCE)
    set(CONFIG_LV_USE_THORVG_INTERNAL OFF CACHE BOOL "" FORCE)
    set(LV_USE_THORVG_INTERNAL OFF CACHE BOOL "" FORCE)
    if(WIN32)
        ExternalProject_Add(thorvg_gl_build
            SOURCE_DIR        "${thorvg_gl_SOURCE_DIR}"
            DOWNLOAD_COMMAND  ""
            UPDATE_COMMAND    ""
            PATCH_COMMAND     ""
            CONFIGURE_COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/build_thorvg_win.py
                configure --source <SOURCE_DIR> --build <BINARY_DIR> --prefix "${THORVG_GL_INSTALL}"
            BUILD_COMMAND     ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/build_thorvg_win.py
                build --source <SOURCE_DIR> --build <BINARY_DIR> --prefix "${THORVG_GL_INSTALL}"
            INSTALL_COMMAND   ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/build_thorvg_win.py
                install --source <SOURCE_DIR> --build <BINARY_DIR> --prefix "${THORVG_GL_INSTALL}"
            BUILD_BYPRODUCTS  "${THORVG_GL_INSTALL}/lib/thorvg-1.lib" "${THORVG_GL_INSTALL}/bin/thorvg-1.dll"
            BUILD_IN_SOURCE   FALSE
        )
        add_library(thorvg_gl SHARED IMPORTED GLOBAL)
        set_target_properties(thorvg_gl PROPERTIES
            IMPORTED_IMPLIB "${THORVG_GL_INSTALL}/lib/thorvg-1.lib"
            IMPORTED_LOCATION "${THORVG_GL_INSTALL}/bin/thorvg-1.dll"
            INTERFACE_INCLUDE_DIRECTORIES "${THORVG_GL_INSTALL}/include/thorvg-1")
        list(APPEND LVJB_WIN_RUNTIME_DLLS "${THORVG_GL_INSTALL}/bin/thorvg-1.dll")
    else()
        ExternalProject_Add(thorvg_gl_build
            SOURCE_DIR        "${thorvg_gl_SOURCE_DIR}"
            DOWNLOAD_COMMAND  ""
            UPDATE_COMMAND    ""
            PATCH_COMMAND     ""
            CONFIGURE_COMMAND ${CMAKE_COMMAND} -E env
                "LD_PRELOAD=$ENV{PREFIX}/lib/libjsoncpp.so $ENV{PREFIX}/lib/libc++_shared.so"
                meson setup <BINARY_DIR> <SOURCE_DIR>
                -Dengines=cpu,gl -Dextra=opengl_es -Dbindings=capi
                -Dstatic=true -Dloaders=ttf,lottie -Dtools= -Dtests=false
                --prefix=${THORVG_GL_INSTALL}
            BUILD_COMMAND     ${CMAKE_COMMAND} -E env
                "LD_PRELOAD=$ENV{PREFIX}/lib/libjsoncpp.so $ENV{PREFIX}/lib/libc++_shared.so"
                ninja -C <BINARY_DIR>
            INSTALL_COMMAND   ${CMAKE_COMMAND} -E env
                "LD_PRELOAD=$ENV{PREFIX}/lib/libjsoncpp.so $ENV{PREFIX}/lib/libc++_shared.so"
                ninja -C <BINARY_DIR> install
            BUILD_BYPRODUCTS  "${THORVG_GL_INSTALL}/lib/libthorvg-1.so"
            BUILD_IN_SOURCE   FALSE
        )
        add_library(thorvg_gl SHARED IMPORTED GLOBAL)
        set_target_properties(thorvg_gl PROPERTIES
            IMPORTED_LOCATION "${THORVG_GL_INSTALL}/lib/libthorvg-1.so"
            INTERFACE_INCLUDE_DIRECTORIES "${THORVG_GL_INSTALL}/include/thorvg-1")
    endif()
    add_dependencies(thorvg_gl thorvg_gl_build)

    add_library(lvjb_draw_thorvg_gl STATIC
        native/src/draw/lv_draw_thorvg_gl.c
        native/src/draw/lvjb_lottie_thorvg.c)
    target_include_directories(lvjb_draw_thorvg_gl PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/native/include
        ${lvgl_SOURCE_DIR}/src ${lvgl_SOURCE_DIR} ${LV_BUILD_CONF_DIR})
    target_link_libraries(lvjb_draw_thorvg_gl PUBLIC lvgl thorvg_gl ${LVJB_EGL_LIBS})
    target_compile_definitions(lvjb_draw_thorvg_gl PUBLIC LV_USE_DRAW_THORVG_GL=1)
    add_dependencies(lvjb_draw_thorvg_gl thorvg_gl_build)
endif()

# ---- Shared lib + JNI ---------------------------------------------------------
add_library(lvjb_native SHARED native/src/lvjb_native.c)
# lvjb_core (lvjb_bridge.c) calls lvjb_port_get() in lvjb_port, while lvjb_port
# calls into lvjb_core/lvgl. List lvjb_core BEFORE lvjb_port so GNU ld resolves
# lvjb_port_get in single-pass static archive linking (also works with --as-needed).
target_link_libraries(lvjb_native PRIVATE lvjb_core lvjb_port)
if(LVJB_HEADLESS_NANOVG)
    # GPU benchmark port calls glFinish directly; link the system GLES/EGL driver.
    target_link_libraries(lvjb_native PRIVATE /system/lib64/libEGL.so /system/lib64/libGLESv2.so)
endif()
if(LVJB_DRAW_THORVG_GL)
    target_link_libraries(lvjb_native PRIVATE lvjb_draw_thorvg_gl ${LVJB_EGL_LIBS})
endif()
# Windows: put the DLL at the build-dir root for every configuration (multi-
# config generators would add Release/ Debug/), mirroring build/cm/liblvjb_
# native.so so -Djava.library.path=<build dir> works on every platform.
set_target_properties(lvjb_native PROPERTIES
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_CURRENT_BINARY_DIR}$<0:>")
if(WIN32 AND LVJB_WIN_RUNTIME_DLLS)
    add_custom_command(TARGET lvjb_native POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E copy_if_different ${LVJB_WIN_RUNTIME_DLLS} "${CMAKE_CURRENT_BINARY_DIR}"
        COMMENT "Copying Windows SDL2/ANGLE/ThorVG runtime DLLs next to lvjb_native.dll"
    )
endif()
if(LVJB_BUILD_JNI)
    # Use vendored JNI headers (GPLv2+Classpath exception from OpenJDK) so
    # native/cross builds never require a target or host JDK installation.
    set(_lvjb_jni_inc "${CMAKE_CURRENT_SOURCE_DIR}/native/include/jni")
    if(WIN32)
        set(_lvjb_jni_md "${_lvjb_jni_inc}/win32")
    else()
        set(_lvjb_jni_md "${_lvjb_jni_inc}/linux")
    endif()
    target_sources(lvjb_native PRIVATE native/src/jni/lvjb_jni.c)
    target_include_directories(lvjb_native PRIVATE "${_lvjb_jni_inc}" "${_lvjb_jni_md}")
    target_compile_definitions(lvjb_native PRIVATE LVJB_WITH_JNI=1)
endif()

# ---- Codegen target -----------------------------------------------------------
add_custom_target(lvjb_codegen
    COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/codegen/run.py
            --lvgl-dir ${lvgl_SOURCE_DIR}
            --out ${CMAKE_CURRENT_SOURCE_DIR}/java/src/main/java
            --model-json ${CMAKE_CURRENT_BINARY_DIR}/codegen/lvgl-api.json
    COMMENT "Generating Java types from LVGL public headers"
)

# ---- Java library JAR & optional standalone Demo fat-JARs ---------------------
if(LVJB_BUILD_JAR OR NOT LVJB_BUILD_DEMO STREQUAL "")
    find_program(LVJB_JAVAC javac HINTS $ENV{JAVA_HOME}/bin)
    find_program(LVJB_JAR   jar   HINTS $ENV{JAVA_HOME}/bin)
    if(NOT LVJB_JAVAC OR NOT LVJB_JAR)
        message(FATAL_ERROR "javac/jar not found; set JAVA_HOME or pass -DLVJB_BUILD_JAR=OFF -DLVJB_BUILD_DEMO=")
    endif()
    file(GLOB_RECURSE _lvjb_java_handwritten CONFIGURE_DEPENDS
        "${CMAKE_CURRENT_SOURCE_DIR}/java/src/main/java/*.java"
        "${CMAKE_CURRENT_SOURCE_DIR}/java/src/main/resources/*"
    )
endif()

if(LVJB_BUILD_JAR)
    set(LVJB_JAR_FILE "${CMAKE_CURRENT_BINARY_DIR}/lvjb.jar")
    add_custom_command(
        OUTPUT "${LVJB_JAR_FILE}"
        COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/build_jar.py
                --lvgl-dir "${lvgl_SOURCE_DIR}"
                --repo-dir "${CMAKE_CURRENT_SOURCE_DIR}"
                --work-dir "${CMAKE_CURRENT_BINARY_DIR}/jar-work"
                --out-jar  "${LVJB_JAR_FILE}"
                --javac    "${LVJB_JAVAC}"
                --jar      "${LVJB_JAR}"
        DEPENDS ${_lvjb_java_handwritten}
                "${CMAKE_CURRENT_SOURCE_DIR}/tools/build_jar.py"
                "${CMAKE_CURRENT_SOURCE_DIR}/tools/codegen/run.py"
        COMMENT "Building lvjb.jar"
    )
    add_custom_target(lvjb_jar ALL DEPENDS "${LVJB_JAR_FILE}")
endif()

set(_lvjb_demo_jar_files "")
if(NOT LVJB_BUILD_DEMO STREQUAL "")
    set(_lvjb_known_demos SchneiderConfigApp Win11ExplorerApp Win11SettingsApp SmartHomeApp WidgetsDemo)
    if(LVJB_BUILD_DEMO STREQUAL "ALL")
        set(_lvjb_demos_to_build ${_lvjb_known_demos})
    else()
        if(NOT LVJB_BUILD_DEMO IN_LIST _lvjb_known_demos)
            message(FATAL_ERROR
                "Unknown LVJB_BUILD_DEMO='${LVJB_BUILD_DEMO}'. Expected one of: ${_lvjb_known_demos}; ALL")
        endif()
        set(_lvjb_demos_to_build "${LVJB_BUILD_DEMO}")
    endif()

    file(GLOB_RECURSE _lvjb_demo_sources CONFIGURE_DEPENDS
        "${CMAKE_CURRENT_SOURCE_DIR}/java/src/demo/*.java"
        "${CMAKE_CURRENT_SOURCE_DIR}/assets/*"
    )
    set(_lvjb_extra_font_args "")
    foreach(_f ${LVJB_DEMO_FONTS})
        list(APPEND _lvjb_extra_font_args --extra-font "${_f}")
    endforeach()

    foreach(_demo ${_lvjb_demos_to_build})
        set(_demo_jar "${CMAKE_CURRENT_BINARY_DIR}/${_demo}.jar")
        add_custom_command(
            OUTPUT "${_demo_jar}"
            COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/build_jar.py
                    --lvgl-dir "${lvgl_SOURCE_DIR}"
                    --repo-dir "${CMAKE_CURRENT_SOURCE_DIR}"
                    --work-dir "${CMAKE_CURRENT_BINARY_DIR}/demo-jar-work/${_demo}"
                    --out-jar  "${_demo_jar}"
                    --javac    "${LVJB_JAVAC}"
                    --jar      "${LVJB_JAR}"
                    --demo     "${_demo}"
                    ${_lvjb_extra_font_args}
            DEPENDS ${_lvjb_java_handwritten}
                    ${_lvjb_demo_sources}
                    "${CMAKE_CURRENT_SOURCE_DIR}/tools/build_jar.py"
                    "${CMAKE_CURRENT_SOURCE_DIR}/tools/codegen/run.py"
            COMMENT "Building standalone demo JAR ${_demo}.jar (with embedded resources)"
        )
        add_custom_target(lvjb_demo_${_demo} ALL DEPENDS "${_demo_jar}")
        list(APPEND _lvjb_demo_jar_files "${_demo_jar}")
    endforeach()
endif()

# ---- Install (JNI shared library + lvjb.jar + demo JARs -> <repo>/bin) --------
install(TARGETS lvjb_native
    RUNTIME DESTINATION .
    LIBRARY DESTINATION .
    ARCHIVE EXCLUDE_FROM_ALL
)
if(WIN32 AND LVJB_WIN_RUNTIME_DLLS)
    install(FILES ${LVJB_WIN_RUNTIME_DLLS} DESTINATION .)
endif()
if(LVJB_BUILD_JAR)
    install(FILES "${LVJB_JAR_FILE}" DESTINATION .)
endif()
if(_lvjb_demo_jar_files)
    install(FILES ${_lvjb_demo_jar_files} DESTINATION .)
endif()

# ---- Tests ---------------------------------------------------------------------
if(LVJB_BUILD_TESTS)
    enable_testing()
    add_executable(test_batch native/test/test_batch.c)
    target_link_libraries(test_batch PRIVATE lvjb_port)
    if(LVJB_HEADLESS_NANOVG)
        target_link_libraries(test_batch PRIVATE /system/lib64/libEGL.so /system/lib64/libGLESv2.so)
    endif()
    add_test(NAME batch_applier COMMAND test_batch)

    add_executable(test_bridge native/test/test_bridge.c)
    target_link_libraries(test_bridge PRIVATE lvjb_port)
    if(LVJB_DRAW_THORVG_GL)
        add_executable(gl_smoke native/test/gl_smoke.c)
        target_link_libraries(gl_smoke PRIVATE lvjb_port)
    endif()
    if(LVJB_PORT STREQUAL "sdl_egl")
        add_executable(sdl_egl_smoke native/test/sdl_egl_smoke.c)
        target_link_libraries(sdl_egl_smoke PRIVATE lvjb_port)
        if(WIN32 AND LVJB_WIN_RUNTIME_DLLS)
            add_custom_command(TARGET sdl_egl_smoke POST_BUILD
                COMMAND ${CMAKE_COMMAND} -E copy_if_different ${LVJB_WIN_RUNTIME_DLLS} "$<TARGET_FILE_DIR:sdl_egl_smoke>"
            )
        endif()
    endif()
    add_executable(bench_widgets native/test/bench_widgets.c)
    target_link_libraries(bench_widgets PRIVATE lvjb_port)
    if(WIN32 AND LVJB_WIN_RUNTIME_DLLS)
        add_custom_command(TARGET bench_widgets POST_BUILD
            COMMAND ${CMAKE_COMMAND} -E copy_if_different ${LVJB_WIN_RUNTIME_DLLS} "$<TARGET_FILE_DIR:bench_widgets>"
        )
    endif()
    if(LVJB_PORT STREQUAL "tgui")
        add_executable(bench_tgui native/test/bench_tgui.c)
        target_link_libraries(bench_tgui PRIVATE lvjb_port)
        target_include_directories(bench_tgui PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/native/src/draw)
        add_executable(paint_tgui native/test/paint_tgui.c)
        target_link_libraries(paint_tgui PRIVATE lvjb_port)
        target_include_directories(paint_tgui PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/native/src/draw)
    endif()
    if(LVJB_DRAW_THORVG_GL)
        add_executable(test_canvas_image native/test/test_canvas_image.c)
        target_link_libraries(test_canvas_image PRIVATE lvjb_port)
        target_include_directories(test_canvas_image PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/native/src/draw)
    endif()
    if(LVJB_HEADLESS_NANOVG)
        target_link_libraries(test_bridge PRIVATE /system/lib64/libEGL.so /system/lib64/libGLESv2.so)
    endif()
    # Clip conformance: identical source/assertions on the SW and GL headless
    # ports, so a GPU draw unit that ignores lv_draw_task_t::clip_area fails the
    # same test the SW renderer passes. Also dumps a PPM for cross-path diffing.
    if(LVJB_PORT STREQUAL "headless")
        add_executable(test_clip native/test/test_clip.c)
        target_link_libraries(test_clip PRIVATE lvjb_port)
        if(LVJB_DRAW_THORVG_GL OR LVJB_HEADLESS_NANOVG)
            target_link_libraries(test_clip PRIVATE ${LVJB_EGL_LIBS})
        endif()
        add_test(NAME clip_conformance COMMAND test_clip clip_${LVJB_PORT})
        add_executable(test_paint_gaps native/test/test_paint_gaps.c)
        target_link_libraries(test_paint_gaps PRIVATE lvjb_port)
        if(LVJB_DRAW_THORVG_GL OR LVJB_HEADLESS_NANOVG)
            target_link_libraries(test_paint_gaps PRIVATE ${LVJB_EGL_LIBS})
        endif()
        add_test(NAME paint_gaps COMMAND test_paint_gaps gaps_${LVJB_PORT})

        add_executable(test_gl_conformance native/test/test_gl_conformance.c)
        target_link_libraries(test_gl_conformance PRIVATE lvjb_port)
        if(LVJB_DRAW_THORVG_GL OR LVJB_HEADLESS_NANOVG)
            target_link_libraries(test_gl_conformance PRIVATE ${LVJB_EGL_LIBS})
        endif()
        add_test(NAME gl_conformance COMMAND test_gl_conformance)
    endif()
    # D1c: flush-area probe exists only in the headless port
    if(LVJB_PORT STREQUAL "headless")
        target_compile_definitions(test_bridge PRIVATE LVJB_PORT_HEADLESS=1)
    endif()
    # H1: no src include here either — tests are public-API-only too
    # (the D1c flush-area probe uses the headless port's own hook).
    # real TTF files from the pinned LVGL checkout; absolute paths so ctest
    # works regardless of its working directory
    target_compile_definitions(test_bridge PRIVATE
        LVJB_TEST_TTF_PATH="${lvgl_SOURCE_DIR}/examples/libs/tiny_ttf/Ubuntu-Medium.ttf"
        LVJB_TEST_TTF2_PATH="${lvgl_SOURCE_DIR}/examples/libs/freetype/Lato-Regular.ttf")
    # B1 (lesson 142): built-in Maple Mono monospace variants for RichEdit tests.
    target_compile_definitions(test_bridge PRIVATE
        LVJB_TEST_MAPLE_PATH="${CMAKE_CURRENT_SOURCE_DIR}/assets/fonts/MapleMono-Regular.ttf"
        LVJB_TEST_MAPLE_BOLD_PATH="${CMAKE_CURRENT_SOURCE_DIR}/assets/fonts/MapleMono-Bold.ttf"
        LVJB_TEST_MAPLE_ITALIC_PATH="${CMAKE_CURRENT_SOURCE_DIR}/assets/fonts/MapleMono-Italic.ttf"
        LVJB_TEST_MAPLE_BOLDITALIC_PATH="${CMAKE_CURRENT_SOURCE_DIR}/assets/fonts/MapleMono-BoldItalic.ttf")
    target_compile_definitions(test_bridge PRIVATE
        LVJB_TEST_PNG_PATH="${lvgl_SOURCE_DIR}/tests/micropy_test/test_img_lvgl_logo.png"
        LVJB_TEST_GIF_PATH="${lvgl_SOURCE_DIR}/examples/libs/gif/bulb.gif"
        LVJB_TEST_LOTTIE_PATH="${lvgl_SOURCE_DIR}/examples/widgets/lottie/lv_example_lottie_approve.json")
    # cross-language fixture: Java test writes build/wire-fixture.bin;
    # run tools/run-java-tests.sh first, then ctest picks it up.
    add_test(NAME bridge_and_wire
             COMMAND test_bridge ${CMAKE_CURRENT_SOURCE_DIR}/build/wire-fixture.bin)

    # Phase 3 (A3b): declarative lv_group lifecycle
    add_executable(test_focus native/test/test_focus.c)
    target_link_libraries(test_focus PRIVATE lvjb_port)
    if(LVJB_HEADLESS_NANOVG)
        target_link_libraries(test_focus PRIVATE /system/lib64/libEGL.so /system/lib64/libGLESv2.so)
    endif()
    add_test(NAME focus_group COMMAND test_focus)
endif()