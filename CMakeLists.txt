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
)
target_include_directories(lvjb_core PUBLIC native/include)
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
    add_test(NAME batch_applier COMMAND test_batch)

    add_executable(test_bridge native/test/test_bridge.c)
    target_link_libraries(test_bridge PRIVATE lvjb_port)
    # cross-language fixture: Java test writes build/wire-fixture.bin;
    # run tools/run-java-tests.sh first, then ctest picks it up.
    add_test(NAME bridge_and_wire
             COMMAND test_bridge ${CMAKE_CURRENT_SOURCE_DIR}/build/wire-fixture.bin)
endif()