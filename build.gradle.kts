plugins {
    base
}

allprojects {
    group = "io.lvjb"
    version = "0.2.0"

    repositories {
        mavenCentral()
    }
}

val distDir = layout.projectDirectory.dir("dist")

tasks.register<Exec>("buildNativeWin32") {
    group = "native"
    description = "Configure and build lvjb_native.dll for Windows x64 via CMake preset"
    commandLine("cmake", "--workflow", "--preset", "win-win32")
}

tasks.register<Exec>("installNativeWin32") {
    group = "native"
    description = "Install lvjb_native.dll into dist/native/windows-x86_64"
    dependsOn("buildNativeWin32")
    commandLine("cmake", "--install", "build/win-win32", "--config", "Release")
}

tasks.register<Exec>("buildNativeLinuxSdl") {
    group = "native"
    description = "Configure and build liblvjb_native.so for Linux x64 SDL2 via CMake preset"
    commandLine("cmake", "--workflow", "--preset", "unix-sdl")
}

tasks.register<Exec>("installNativeLinuxSdl") {
    group = "native"
    description = "Install liblvjb_native.so into dist/native/linux-x86_64"
    dependsOn("buildNativeLinuxSdl")
    commandLine("cmake", "--install", "build/cm-sdl")
}

tasks.register<Exec>("buildNativeAarch64") {
    group = "native"
    description = "Cross-compile liblvjb_native.so for aarch64 Hanguang via CMake preset (run inside WSL1)"
    commandLine("cmake", "--workflow", "--preset", "wsl-aarch64-hanguang-sdl")
}

tasks.register<Exec>("installNativeAarch64") {
    group = "native"
    description = "Install aarch64 liblvjb_native.so into dist/native/linux-aarch64"
    dependsOn("buildNativeAarch64")
    commandLine("cmake", "--install", "build/wsl-aarch64-hanguang-sdl-release")
}

tasks.register("assembleDist") {
    group = "distribution"
    description = "Build lvjb.jar, all platform native classifier JARs, and runnable self-extracting demo JARs into dist/"
    dependsOn(
        ":lvjb-core:assembleDist",
        ":lvjb-natives:assembleDist",
        ":lvjb-demos:assembleDist"
    )
}
