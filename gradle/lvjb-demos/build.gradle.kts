plugins {
    java
}

val repoRoot = rootProject.layout.projectDirectory

sourceSets {
    main {
        java.setSrcDirs(listOf(repoRoot.dir("java/src/demo")))
    }
}

dependencies {
    implementation(project(":lvjb-core"))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(11)
    options.compilerArgs.addAll(listOf("-Xlint:unchecked", "-Xlint:rawtypes"))
}

val demoNames = listOf(
    "SchneiderConfigApp",
    "Win11SettingsApp",
    "Win11ExplorerApp",
    "Win11PaintApp",
    "SmartHomeApp",
    "WidgetsDemo"
)

val demoJarTasks = demoNames.map { demoName ->
    tasks.register<Jar>("jar$demoName") {
        group = "distribution"
        description = "Build runnable self-extracting fat-JAR for $demoName (includes lvjb-core, assets/, and bundled natives)"
        archiveFileName.set("$demoName.jar")
        destinationDirectory.set(repoRoot.dir("dist/demos"))
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE

        manifest {
            attributes("Main-Class" to "io.lvjb.demo.$demoName")
        }

        // Demo classes + lvjb-core classes
        from(sourceSets.main.get().output)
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
