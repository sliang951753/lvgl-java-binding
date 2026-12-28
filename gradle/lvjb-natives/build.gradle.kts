plugins {
    base
}

val repoRoot = rootProject.layout.projectDirectory
val nativeDistRoot = repoRoot.dir("dist/native").asFile
val javaDistOut = repoRoot.dir("dist/java")

val nativeJarTasks = mutableListOf<TaskProvider<Jar>>()

if (nativeDistRoot.isDirectory) {
    nativeDistRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { platformDir ->
        val platform = platformDir.name
        val taskName = "nativesJar_" + platform.replace("-", "_")
        val t = tasks.register<Jar>(taskName) {
            group = "distribution"
            description = "Package native libraries for $platform into a classifier JAR (META-INF/native/$platform/)"
            archiveBaseName.set("lvjb-natives")
            archiveClassifier.set(platform)
            destinationDirectory.set(javaDistOut)
            from(platformDir) {
                include("*.dll", "*.so", "*.dylib")
                into("META-INF/native/$platform")
            }
        }
        nativeJarTasks.add(t)
    }
}

tasks.register("assembleDist") {
    group = "distribution"
    description = "Package all available dist/native/<platform> binaries into classifier JARs"
    dependsOn(nativeJarTasks)
}
