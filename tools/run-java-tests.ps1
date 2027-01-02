# Full Java-side verification on Windows: codegen -> compile (--release 11) ->
# java.base-only gate -> JUnit 5 -> codegen parser tests.
# Prereq: build/lvgl-961 checkout (cmake FetchContent or manual clone).
param(
    [string]$LvglDir = $(if ($env:LVGL_DIR) { $env:LVGL_DIR } else { "build/lvgl-961" }),
    [string]$JunitJar = $(if ($env:JUNIT_JAR) { $env:JUNIT_JAR } else { "build/test-deps/junit-console.jar" })
)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot "..")
try {
    if (!(Test-Path (Join-Path $LvglDir "include/lvgl"))) {
        Write-Error "LVGL checkout missing at $LvglDir`n  git clone --depth 1 --branch v9.6.1 https://github.com/lvgl/lvgl.git $LvglDir"
        exit 1
    }
    if (!(Test-Path $JunitJar)) {
        New-Item -ItemType Directory -Force -Path (Split-Path $JunitJar) | Out-Null
        Invoke-WebRequest -Uri "https://repo1.maven.org/maven2/org/junit/platform/junit-platform-console-standalone/1.10.2/junit-platform-console-standalone-1.10.2.jar" -OutFile $JunitJar
    }

    Write-Host "== codegen =="
    & python tools/codegen/run.py --lvgl-dir $LvglDir --out java/src/main/java --model-json build/codegen/lvgl-api.json
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "== compile (release 11) =="
    New-Item -ItemType Directory -Force -Path build/classes, build/example-classes, build/demo-classes, build/benchmark-classes, build/test-classes | Out-Null

    $mainSrc = @(Get-ChildItem java/src/main/java -Recurse -Filter *.java | ForEach-Object { $_.FullName })
    & javac --release 11 -encoding UTF-8 -d build/classes $mainSrc
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    if (Test-Path java/src/main/resources) {
        Copy-Item -Recurse -Force java/src/main/resources/* build/classes/
    }

    $exSrc = @(Get-ChildItem java/src/examples -Recurse -Filter *.java | ForEach-Object { $_.FullName })
    & javac --release 11 -encoding UTF-8 -cp build/classes -d build/example-classes $exSrc
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    if (Test-Path java/src/demo) {
        $demoSrc = @(Get-ChildItem java/src/demo -Recurse -Filter *.java | ForEach-Object { $_.FullName })
        & javac --release 11 -encoding UTF-8 -cp build/classes -d build/demo-classes $demoSrc
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    }

    if (Test-Path java/src/benchmark) {
        $benchSrc = @(Get-ChildItem java/src/benchmark -Recurse -Filter *.java | ForEach-Object { $_.FullName })
        & javac --release 11 -encoding UTF-8 -cp build/classes -d build/benchmark-classes $benchSrc
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    }

    $testSrc = @(Get-ChildItem java/src/test/java -Recurse -Filter *.java | ForEach-Object { $_.FullName })
    & javac --release 11 -encoding UTF-8 -cp "build/classes;build/demo-classes;build/benchmark-classes;$JunitJar" -d build/test-classes $testSrc
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "== java.base-only gate =="
    & (Join-Path $PSScriptRoot "check-base-only.ps1") build/classes
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "== JUnit =="
    & java -jar $JunitJar execute -cp "build/classes;build/demo-classes;build/benchmark-classes;build/test-classes" --scan-classpath=build/test-classes --fail-if-no-tests
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "== codegen parser tests =="
    & python tools/codegen/test_codegen.py
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    Write-Host "ALL GREEN"
} finally {
    Pop-Location
}
