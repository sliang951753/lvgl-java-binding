# Cross-compilation toolchain for aarch64 Linux (/opt/hanguang/toolchain) in WSL 1

# the name of the target operating system
set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR aarch64)

set(SDKTARGETSYSROOT /opt/hanguang/toolchain)
set(OECORE_NATIVE_SYSROOT /opt/hanguang/toolchain)
set(OECORE_TARGET_SYSROOT ${SDKTARGETSYSROOT})

# which compilers to use for C and C++
set(CMAKE_C_COMPILER ${OECORE_NATIVE_SYSROOT}/usr/bin/aarch64-timesys-linux-gnu-gcc)
set(CMAKE_CXX_COMPILER ${OECORE_NATIVE_SYSROOT}/usr/bin/aarch64-timesys-linux-gnu-g++)
set(PKG_CONFIG_EXECUTABLE ${OECORE_NATIVE_SYSROOT}/usr/bin/aarch64-timesys-linux-gnu-pkg-config)

# Set initial C/linker flags
set(CMAKE_EXE_LINKER_FLAGS_INIT "-Wl,-O1 -Wl,--hash-style=gnu -Wl,--as-needed -Wl,--no-wchar-size-warning")
set(CMAKE_SHARED_LINKER_FLAGS_INIT "-Wl,-O1 -Wl,--hash-style=gnu -Wl,--as-needed -Wl,--no-wchar-size-warning")

set(CMAKE_SYSROOT ${OECORE_NATIVE_SYSROOT})

# where is the target environment located
set(CMAKE_FIND_ROOT_PATH ${OECORE_NATIVE_SYSROOT})

# adjust the default behavior of the FIND_XXX() commands:
# search programs in the host environment
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)

# search headers and libraries in the target environment
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)

set(ENV{PKG_CONFIG_PATH} "")
set(ENV{PKG_CONFIG_DIR} "")
set(ENV{PKG_CONFIG_LIBDIR} "${OECORE_TARGET_SYSROOT}/usr/lib/pkgconfig:${OECORE_TARGET_SYSROOT}/usr/share/pkgconfig")
set(ENV{PKG_CONFIG_SYSROOT_DIR} ${OECORE_TARGET_SYSROOT})

# SDL2 Wayland dynamic loading for Hanguang target
set(SDL_WAYLAND        ON CACHE BOOL "" FORCE)
set(SDL_WAYLAND_SHARED ON CACHE BOOL "" FORCE)

#set(CMAKE_INSTALL_PREFIX ${OECORE_NATIVE_SYSROOT})
