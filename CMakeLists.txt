cmake_minimum_required(VERSION 3.20)
project(lvgl_java_binding C CXX)  # CXX: ThorVG internal (vector backend)

set(CMAKE_C_STANDARD 99)
set(CMAKE_CXX_STANDARD 14)
# static libs (lvgl, lvjb_*) link into liblvjb_native.so
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# ---- Options ---------------------------------------------------------------
set(LVJB_PORT "headless" CACHE STRING "Platform backend: headless | sdl | egl | fb")
if(LVJB_PORT STREQUAL "sdl")
    # LVGL's built-in SDL2 driver + pkg-config resolution (Termux ships sdl2)
    add_compile_definitions(LVJB_PORT_SDL=1)
    set(LV_USE_PKG_CONFIG_SDL2 ON CACHE BOOL "" FORCE)
    # LVGL links SDL2 PRIVATE into its static lib; the final shared link
    # must carry -lSDL2 itself.
    find_package(PkgConfig REQUIRED)
    pkg_check_modules(SDL2 REQUIRED IMPORTED_TARGET sdl2)
endif()
option(LVJB_BUILD_JNI "Build JNI bridge into lvjb_native" OFF)
option(LVJB_BUILD_TESTS "Build native unit tests" ON)

# ---- FreeType (M4d TTF fonts; engine is a platform decision) ----------------
# LVGL links freetype PRIVATE into its static lib, so every final binary
# (shared lib AND test executables) must carry -lfreetype itself. Same rule
# as SDL2 (design.md lesson 15).
find_package(PkgConfig REQUIRED)
pkg_check_modules(FREETYPE REQUIRED IMPORTED_TARGET freetype2)
set(LV_USE_PKG_CONFIG_FREETYPE ON CACHE BOOL "" FORCE)
# LVGL's dependencies.cmake gates on CONFIG_LV_USE_FREETYPE, which is only
# auto-derived when LV_BUILD_SET_CONFIG_OPTS parses lv_conf.h. Set it
# explicitly so LVGL's own cmake adds the freetype include dirs.
set(CONFIG_LV_USE_FREETYPE ON CACHE BOOL "" FORCE)
# freetype includes are PRIVATE to the lvgl target, but lvgl_examples /
# lvgl_demos include lv_freetype_private.h without them -> keep them off
# (the binding never uses LVGL's example/demo code). The gates are the
# CONFIG_LV_BUILD_* options, not LV_BUILD_*.
set(CONFIG_LV_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(CONFIG_LV_BUILD_DEMOS OFF CACHE BOOL "" FORCE)

# ---- LVGL via FetchContent (no system packages) ----------------------------
include(FetchContent)
set(LV_BUILD_CONF_PATH ${CMAKE_CURRENT_SOURCE_DIR}/native/lv_conf.h CACHE STRING "" FORCE)
FetchContent_Declare(
    lvgl
    GIT_REPOSITORY https://github.com/lvgl/lvgl.git
    GIT_TAG        v9.6.1   # pinned; bump deliberately + re-run codegen
    GIT_SHALLOW    TRUE
    SOURCE_DIR     ${CMAKE_CURRENT_SOURCE_DIR}/build/lvgl-961  # reuse local checkout if present
)
FetchContent_MakeAvailable(lvgl)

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
    native/src/core/lvjb_display.c
    native/src/core/lvjb_assets.c
    native/src/core/lvjb_media2.c
    native/src/core/lvjb_canvas.c
    native/src/core/lvjb_anim.c
)
target_include_directories(lvjb_core PUBLIC native/include)
# H1: NO ${lvgl_SOURCE_DIR}/src include — the public-API-only red line is
# now compiler-enforced (lesson 35 removed all *_private.h includes; the
# D1-era include path was stale and would silently re-allow them).
target_link_libraries(lvjb_core PUBLIC lvgl)
find_package(Threads REQUIRED)
target_link_libraries(lvjb_core PUBLIC Threads::Threads)

# ---- Port backend (all platform code lives here) ----------------------------
add_library(lvjb_port STATIC native/src/port/lvjb_port_${LVJB_PORT}.c)
target_link_libraries(lvjb_port PUBLIC lvjb_core)
if(LVJB_PORT STREQUAL "sdl")
    target_link_libraries(lvjb_port PUBLIC PkgConfig::SDL2)
endif()

# ---- Shared lib + JNI ---------------------------------------------------------
add_library(lvjb_native SHARED native/src/lvjb_native.c)
target_link_libraries(lvjb_native PRIVATE lvjb_port)
target_link_libraries(lvjb_native PRIVATE PkgConfig::FREETYPE)
if(LVJB_BUILD_JNI)
    # FindJNI fails on Termux/Android (no AWT native helper); we only need
    # the headers. Locate jni.h under JAVA_HOME or the system include dir.
    find_path(LVJB_JNI_INCLUDE_DIR jni.h
        HINTS $ENV{JAVA_HOME}/include /usr/include
              $ENV{PREFIX}/include)
    if(NOT LVJB_JNI_INCLUDE_DIR)
        message(FATAL_ERROR "jni.h not found; set JAVA_HOME")
    endif()
    # platform subdir (linux/darwin/win32); Android/Termux uses linux md
    file(GLOB _jni_md_dirs "${LVJB_JNI_INCLUDE_DIR}/*")
    set(_jni_md "")
    foreach(d ${_jni_md_dirs})
        if(IS_DIRECTORY ${d} AND EXISTS ${d}/jni_md.h)
            list(APPEND _jni_md ${d})
        endif()
    endforeach()
    target_sources(lvjb_native PRIVATE native/src/jni/lvjb_jni.c)
    target_include_directories(lvjb_native PRIVATE ${LVJB_JNI_INCLUDE_DIR} ${_jni_md})
    target_compile_definitions(lvjb_native PRIVATE LVJB_WITH_JNI=1)
endif()

# ---- Codegen target -----------------------------------------------------------
find_package(Python3 COMPONENTS Interpreter REQUIRED)
add_custom_target(lvjb_codegen
    COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/codegen/run.py
            --lvgl-dir ${lvgl_SOURCE_DIR}
            --out ${CMAKE_CURRENT_SOURCE_DIR}/java/src/main/java
            --model-json ${CMAKE_CURRENT_BINARY_DIR}/codegen/lvgl-api.json
    COMMENT "Generating Java types from LVGL public headers"
)

# ---- Tests ---------------------------------------------------------------------
if(LVJB_BUILD_TESTS)
    enable_testing()
    add_executable(test_batch native/test/test_batch.c)
    target_link_libraries(test_batch PRIVATE lvjb_port)
    target_link_libraries(test_batch PRIVATE PkgConfig::FREETYPE)
    add_test(NAME batch_applier COMMAND test_batch)

    add_executable(test_bridge native/test/test_bridge.c)
    target_link_libraries(test_bridge PRIVATE lvjb_port)
    target_link_libraries(test_bridge PRIVATE PkgConfig::FREETYPE)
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
    target_compile_definitions(test_bridge PRIVATE
        LVJB_TEST_PNG_PATH="${lvgl_SOURCE_DIR}/tests/micropy_test/test_img_lvgl_logo.png"
        LVJB_TEST_GIF_PATH="${lvgl_SOURCE_DIR}/examples/libs/gif/bulb.gif"
        LVJB_TEST_LOTTIE_PATH="${lvgl_SOURCE_DIR}/examples/widgets/lottie/lv_example_lottie_approve.json")
    # cross-language fixture: Java test writes build/wire-fixture.bin;
    # run tools/run-java-tests.sh first, then ctest picks it up.
    add_test(NAME bridge_and_wire
             COMMAND test_bridge ${CMAKE_CURRENT_SOURCE_DIR}/build/wire-fixture.bin)
endif()