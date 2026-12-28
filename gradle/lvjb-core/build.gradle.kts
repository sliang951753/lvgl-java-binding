plugins {
    `java-library`
}

val repoRoot = rootProject.layout.projectDirectory

sourceSets {
    main {
        java.setSrcDirs(listOf(repoRoot.dir("java/src/main/java")))
        resources.setSrcDirs(listOf(repoRoot.dir("java/src/main/resources")))
    }
    test {
        java.setSrcDirs(listOf(repoRoot.dir("java/src/test/java")))
    }
}

dependencies {
    // Core library has ZERO external runtime dependencies (java.base only).
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(11)
    options.compilerArgs.addAll(listOf("-Xlint:unchecked", "-Xlint:rawtypes"))
}

tasks.named<Test>("test") {
    useJUnitPlatform()
    // Allow tests that optionally load lvjb_native to find dist/native/<platform> or bin/
    val winNative = repoRoot.dir("dist/native/windows-x86_64").asFile
    val binDir = repoRoot.dir("bin").asFile
    systemProperty("java.library.path", listOf(winNative, binDir).joinToString(File.pathSeparator))
}

/** Generate JNI C header io_lvjb_runtime_NativeBridge.h via javac -h for ABI verification. */
tasks.register<JavaCompile>("generateJniHeaders") {
    group = "build"
    description = "Generate io_lvjb_runtime_NativeBridge.h via javac -h into native/src/jni/"
    source(repoRoot.file("java/src/main/java/io/lvjb/runtime/NativeBridge.java"))
    classpath = files()
    destinationDirectory.set(layout.buildDirectory.dir("jni-classes"))
    options.encoding = "UTF-8"
    options.release.set(11)
    options.headerOutputDirectory.set(repoRoot.dir("native/src/jni"))
}

tasks.register<Copy>("assembleDist") {
    group = "distribution"
    dependsOn(tasks.named("jar"))
    from(tasks.named<Jar>("jar").flatMap { it.archiveFile })
    into(repoRoot.dir("dist/java"))
    rename { "lvjb.jar" }
}
