plugins {
    java
}

val repoRoot = rootProject.layout.projectDirectory
val demoRoot = repoRoot.dir("java/src/demo")

data class DemoSpec(
    val dir: String,
    val sourceSetName: String,
    val jarName: String,
    val mainClass: String
)

val demos = listOf(
    DemoSpec("schneider-config", "schneiderConfig", "SchneiderConfigApp", "io.lvjb.demo.SchneiderConfigApp"),
    DemoSpec("win11-settings",   "win11Settings",   "Win11SettingsApp",   "io.lvjb.demo.Win11SettingsApp"),
    DemoSpec("win11-explorer",   "win11Explorer",   "Win11ExplorerApp",   "io.lvjb.demo.Win11ExplorerApp"),
    DemoSpec("win11-paint",      "win11Paint",      "Win11PaintApp",      "io.lvjb.demo.Win11PaintApp"),
    DemoSpec("smart-home",       "smartHome",       "SmartHomeApp",       "io.lvjb.demo.SmartHomeApp"),
    DemoSpec("widgets",          "widgets",         "WidgetsDemo",        "io.lvjb.demo.WidgetsDemo"),
    DemoSpec("code-editor",      "codeEditor",      "CodeEditorApp",      "io.lvjb.demo.editor.CodeEditorApp"),
    DemoSpec("hmi-console",      "hmiConsole",      "HmiConsoleApp",      "io.lvjb.demo.HmiConsoleApp"),
    DemoSpec("trend",            "trend",           "TrendApp",           "io.lvjb.demo.TrendApp"),
    DemoSpec("render-bench",     "renderBench",     "RenderBenchApp",     "io.lvjb.demo.bench.RenderBenchApp")
)

// Keep default main sourceSet empty; every demo compiles in its own isolated SourceSet
sourceSets {
    named("main") {
        java.setSrcDirs(emptyList<Any>())
    }
}

val demoSourceSets = demos.associateWith { spec ->
    sourceSets.create(spec.sourceSetName) {
        java.setSrcDirs(listOf(demoRoot.dir(spec.dir)))
    }.also { ss ->
        dependencies.add(ss.implementationConfigurationName, project(":lvjb-core"))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(11)
    options.compilerArgs.addAll(listOf("-Xlint:unchecked", "-Xlint:rawtypes"))
}

// `gradle :lvjb-demos:classes` / `gradle :lvjb-demos:build` compiles every demo
tasks.named("classes") {
    dependsOn(demoSourceSets.values.map { it.classesTaskName })
}

val demoJarTasks = demos.map { spec ->
    val ss = demoSourceSets.getValue(spec)
    tasks.register<Jar>("jar${spec.jarName}") {
        group = "distribution"
        description = "Build runnable self-extracting fat-JAR for ${spec.jarName} (from java/src/demo/${spec.dir})"
        archiveFileName.set("${spec.jarName}.jar")
        destinationDirectory.set(repoRoot.dir("dist/demos"))
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE

        manifest {
            attributes("Main-Class" to spec.mainClass)
        }

        // Only this demo's classes + lvjb-core classes (zero cross-demo leakage)
        from(ss.output)
        from(project(":lvjb-core").the<SourceSetContainer>()["main"].output)

        // Embedded assets (TTF fonts, FontAwesome icons, images)
        from(repoRoot.dir("assets")) {
            into("assets")
        }

        // Bundle any built platform native libraries under META-INF/native/<platform>/
        val nativeRoot = repoRoot.dir("dist/native").asFile
        if (nativeRoot.isDirectory) {
            nativeRoot.listFiles()?.filter { it.isDirectory }?.forEach { platformDir ->
                from(platformDir) {
                    include("*.dll", "*.so", "*.dylib")
                    into("META-INF/native/${platformDir.name}")
                }
            }
        }
    }
}

tasks.register("assembleDist") {
    group = "distribution"
    description = "Build all runnable self-extracting demo JARs into dist/demos/"
    dependsOn(demoJarTasks)
}
