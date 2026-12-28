rootProject.name = "lvgl-java-binding"

include(":lvjb-core", ":lvjb-natives", ":lvjb-demos")

project(":lvjb-core").projectDir    = file("gradle/lvjb-core")
project(":lvjb-natives").projectDir = file("gradle/lvjb-natives")
project(":lvjb-demos").projectDir   = file("gradle/lvjb-demos")
