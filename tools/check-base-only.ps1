# Gate: shipped Java classes must depend on java.base ONLY (design.md §7.1).
# Usage: tools/check-base-only.ps1 <classes-dir>
param(
    [Parameter(Mandatory = $true)]
    [string]$ClassesDir
)
$ErrorActionPreference = 'Stop'

$out = & jdeps --multi-release 11 -s $ClassesDir
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$out | ForEach-Object { Write-Host $_ }

$bad = $out | Where-Object { $_ -match '^\S+ ->' -and $_ -notmatch '-> java\.base$' }
if ($bad) {
    Write-Error "FAIL: non-java.base dependencies found:`n$($bad -join "`n")"
    exit 1
}
Write-Host "OK: java.base only"
