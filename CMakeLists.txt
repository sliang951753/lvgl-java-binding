cmake_minimum_required(VERSION 3.20)
project(lvgl_java_binding C)

set(CMAKE_C_STANDARD 99)

# ---- Options ---------------------------------------------------------------
set(LVJB_PORT "sdl" CACHE STRING "Platform backend: sdl | egl | fb")
option(LVJB_BUILD_JNI "Build JNI bridge into lvjb_native" ON)

# ---- LVGL via FetchContent (no system packages) ----------------------------
include(FetchContent)
FetchContent_Declare(
    lvgl
    GIT_REPOSITORY https://github.com/lvgl/lvgl.git
    GIT_TAG        v9.2.2   # pinned; bump deliberately + re-run codegen
    GIT_SHALLOW    TRUE
)
# LVGL config: use our project-local lv_conf.h
set(LV_BUILD_CONF_PATH ${CMAKE_CURRENT_SOURCE_DIR}/native/lv_conf.h CACHE STRING "" FORCE)
FetchContent_MakeAvailable(lvgl)

# ---- Binding native library -------------------------------------------------
add_library(lvjb_native SHARED
    native/src/core/lvjb_core.c
)
target_include_directories(lvjb_native PUBLIC native/include)
target_link_libraries(lvjb_native PRIVATE lvgl)

if(LVJB_PORT STREQUAL "sdl")
    target_sources(lvjb_native PRIVATE native/src/port/lvjb_port_sdl.c)
    target_compile_definitions(lvjb_native PRIVATE LVJB_PORT_SDL=1)
    # SDL comes from source too when cross-building; on-host dev may use
    # FetchContent as well. Wiring lands in M2.
endif()

if(LVJB_BUILD_JNI)
    find_package(JNI REQUIRED)
    target_include_directories(lvjb_native PRIVATE ${JNI_INCLUDE_DIRS})
    target_compile_definitions(lvjb_native PRIVATE LVJB_WITH_JNI=1)
endif()

# ---- Codegen target (M1) ----------------------------------------------------
find_package(Python3 COMPONENTS Interpreter REQUIRED)
add_custom_target(lvjb_codegen
    COMMAND ${Python3_EXECUTABLE} ${CMAKE_CURRENT_SOURCE_DIR}/tools/codegen/run.py
            --lvgl-dir ${lvgl_SOURCE_DIR}
            --out ${CMAKE_CURRENT_SOURCE_DIR}/java/src/main/java
    COMMENT "Generating Java types from LVGL public headers"
)