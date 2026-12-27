# Run every feature example on Windows and require "EXAMPLE OK" from each.
# Requires tools/run-java-tests.ps1 first; JNI examples also need lvjb_native.dll
# in -NativeDir (default: build/win-headless).
param(
    [string]$NativeDir = "build/win-headless"
)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot "..")
try {
    if (!(Test-Path build/example-classes)) {
        Write-Error "run tools/run-java-tests.ps1 first"
        exit 1
    }

    $cp = "build/classes;build/example-classes"
    $pureJava = @(
        "CodegenConstantsExample", "StateTreeExample",
        "EventPipelineExample", "VectorDisplayListExample"
    )

    foreach ($ex in $pureJava) {
        Write-Host "== $ex =="
        $out = & java -cp $cp "io.lvjb.examples.$ex" 2>&1
        $rc = $LASTEXITCODE
        $out | ForEach-Object { Write-Host $_ }
        if ($rc -ne 0 -or -not ($out -match "EXAMPLE OK")) {
            Write-Error "FAILED: $ex (exit=$rc)"
            exit 1
        }
    }

    $dll = Join-Path $NativeDir "lvjb_native.dll"
    if (Test-Path $dll) {
        $jniExamples = @(
            "JniBridgeExample", "NativeEventsExample", "VectorRenderExample",
            "StyleLayoutExample", "FontTtfExample", "ImageLineExample",
            "FormExample", "NavigationExample", "DataDisplayExample",
            "MediaExample", "ShowcaseExample", "NativeDrawExample",
            "CustomWidgetExample", "DrawFamilyExample", "ClipShowcaseExample",
            "CanvasExample", "VectorExtExample", "TransitionExample",
            "AnimTimelineExample", "DeclarativeFoundationExample",
            "DeclarativeCounterExample", "KeyedShuffleExample",
            "CanvasDialExample", "DashboardDemoExample",
            "ExitTransitionExample", "SharedStyleExample",
            "RememberExample", "ThemeScopeExample",
            "DslExample", "EffectsExample",
            "DeclarativeV2Example"
        )
        foreach ($ex in $jniExamples) {
            Write-Host "== $ex =="
            $out = & java "-Djava.library.path=$NativeDir" -cp $cp "io.lvjb.examples.$ex" 2>&1
            $rc = $LASTEXITCODE
            $out | ForEach-Object { Write-Host $_ }
            if ($rc -ne 0 -or -not ($out -match "EXAMPLE OK")) {
                Write-Error "FAILED: $ex (exit=$rc)"
                exit 1
            }
        }
    } else {
        Write-Warning "SKIP JNI examples ($dll missing)"
    }

    if ((Test-Path $dll) -and (Test-Path build/demo-classes)) {
        Write-Host "== WidgetsDemo =="
        $prevSelfTest = $env:DEMO_SELFTEST
        $env:DEMO_SELFTEST = "1"
        try {
            $out = & java "-Dlvjb.demo.frames=3" "-Djava.library.path=$NativeDir" `
                -cp "build/classes;build/demo-classes" io.lvjb.demo.WidgetsDemo 2>&1
            $rc = $LASTEXITCODE
        } finally {
            $env:DEMO_SELFTEST = $prevSelfTest
        }
        $out | ForEach-Object { Write-Host $_ }
        if ($rc -ne 0 -or -not ($out -match "EXAMPLE OK")) {
            Write-Error "FAILED: WidgetsDemo (exit=$rc)"
            exit 1
        }

        Write-Host "== SmartHomeApp =="
        $env:DEMO_SELFTEST = "1"
        try {
            $out = & java "-Dlvjb.demo.frames=3" "-Djava.library.path=$NativeDir" `
                -cp "build/classes;build/demo-classes" io.lvjb.demo.SmartHomeApp 2>&1
            $rc = $LASTEXITCODE
        } finally {
            $env:DEMO_SELFTEST = $prevSelfTest
        }
        $out | ForEach-Object { Write-Host $_ }
        if ($rc -ne 0 -or -not ($out -match "EXAMPLE OK")) {
            Write-Error "FAILED: SmartHomeApp (exit=$rc)"
            exit 1
        }

        Write-Host "== Win11SettingsApp =="
        $env:DEMO_SELFTEST = "1"
        try {
            $out = & java "-Dlvjb.demo.frames=3" "-Djava.library.path=$NativeDir" `
                -cp "build/classes;build/demo-classes" io.lvjb.demo.Win11SettingsApp 2>&1
            $rc = $LASTEXITCODE
        } finally {
            $env:DEMO_SELFTEST = $prevSelfTest
        }
        $out | ForEach-Object { Write-Host $_ }
        if ($rc -ne 0 -or -not ($out -match "EXAMPLE OK")) {
            Write-Error "FAILED: Win11SettingsApp (exit=$rc)"
            exit 1
        }

        Write-Host "== Win11ExplorerApp =="
        $env:DEMO_SELFTEST = "1"
        try {
            $out = & java "-Dlvjb.demo.frames=3" "-Djava.library.path=$NativeDir" `
                -cp "build/classes;build/demo-classes" io.lvjb.demo.Win11ExplorerApp 2>&1
            $rc = $LASTEXITCODE
        } finally {
            $env:DEMO_SELFTEST = $prevSelfTest
        }
        $out | ForEach-Object { Write-Host $_ }
        if ($rc -ne 0 -or -not ($out -match "EXAMPLE OK")) {
            Write-Error "FAILED: Win11ExplorerApp (exit=$rc)"
            exit 1
        }
    }

    Write-Host "ALL EXAMPLES OK"
} finally {
    Pop-Location
}
