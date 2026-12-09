<#
.SYNOPSIS
  Builds a SIGNED Daak release APK on this laptop, with the same signing key and version scheme
  as the GitHub builds (so either one installs over the other).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File G:\Antigravity\bd-lookup-app\android-dialer\tools\build-release.ps1
  ... -Install      also installs it on the phone connected by USB (adb)
  ... -WithChecks   runs unit tests + lint first (the full quality gate)

  The APK is copied to android-dialer\dist\Daak-<date-time>-laptop.apk
#>
param(
  [switch]$Install,
  [switch]$WithChecks
)
$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot   # ...\android-dialer
$signing = Join-Path $env:USERPROFILE ".daak-keys\signing.properties"
if (-not (Test-Path -LiteralPath $signing) -and -not $env:BD_RELEASE_STORE_FILE) {
  throw "No signing key on this laptop yet. Run tools\setup-release-signing.ps1 once (see MOBILE_AND_LAPTOP_GUIDE.md)."
}

# versionCode = minutes since 2025-01-01 UTC (same formula as GitHub Actions)
$utcBase = New-Object DateTime 2025, 1, 1, 0, 0, 0, ([DateTimeKind]::Utc)
$code = [int][Math]::Floor(([DateTime]::UtcNow - $utcBase).TotalMinutes)
$name = (Get-Date).ToString("yyyy.MM.dd-HHmm") + "-laptop"
$env:BD_VERSION_CODE = "$code"
$env:BD_VERSION_NAME = $name
Write-Host "Building Daak $name (versionCode $code)" -ForegroundColor Cyan

$tasks = @()
if ($WithChecks) { $tasks += @("testDebugUnitTest", "lint") }
$tasks += "assembleRelease"

Push-Location $root
try {
  & .\gradlew.bat @tasks
  if ($LASTEXITCODE -ne 0) { throw "Gradle build failed (see the output above)" }
}
finally {
  Pop-Location
}

$apk = Get-ChildItem (Join-Path $root "app\build\outputs\apk\release") -Filter *.apk |
  Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $apk) { throw "No APK found in app\build\outputs\apk\release" }
if ($apk.Name -like "*unsigned*") { throw "The APK came out UNSIGNED. Check $signing" }

$dist = Join-Path $root "dist"
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$out = Join-Path $dist "Daak-$name.apk"
Copy-Item -LiteralPath $apk.FullName -Destination $out -Force
Write-Host ""
Write-Host "APK ready: $out" -ForegroundColor Green

if ($Install) {
  $adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
  if (-not (Test-Path -LiteralPath $adb)) { $adb = "adb" }
  & $adb install -r $out
  if ($LASTEXITCODE -ne 0) {
    Write-Host "Install failed. If the phone has an APK signed with a different key, uninstall Daak once and try again." -ForegroundColor Yellow
  }
}
else {
  Start-Process explorer.exe "/select,`"$out`""
}
