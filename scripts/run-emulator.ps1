<#
.SYNOPSIS
Boots the SunSteel emulator, installs the debug build, and launches the app.

.DESCRIPTION
Reads sdk.dir from local.properties and uses JAVA_HOME for Gradle. Creates the
AVD on first run. Reuses an emulator that is already running.

.EXAMPLE
.\scripts\run-emulator.ps1
.\scripts\run-emulator.ps1 -NoBuild
#>
param(
    [string]$Avd = "SunSteel_API_36",
    [string]$Image = "system-images;android-36;google_apis;x86_64",
    [string]$Device = "pixel_8",
    [switch]$NoBuild
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

$properties = Join-Path $root "local.properties"
if (-not (Test-Path $properties)) { throw "local.properties is missing. Add sdk.dir=<path to Android SDK>." }
$sdkLine = Get-Content $properties | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
if (-not $sdkLine) { throw "local.properties has no sdk.dir entry." }
$sdk = ($sdkLine -replace '^\s*sdk\.dir\s*=\s*', '') -replace '\\:', ':' -replace '\\\\', '\'

# Terminals opened before JAVA_HOME was saved do not inherit it, so read the saved value too.
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = [Environment]::GetEnvironmentVariable("JAVA_HOME", "User") }
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    throw "Set JAVA_HOME to a JDK 17 installation."
}

$adb = Join-Path $sdk "platform-tools\adb.exe"
$emulator = Join-Path $sdk "emulator\emulator.exe"
$avdManager = Join-Path $sdk "cmdline-tools\latest\bin\avdmanager.bat"
foreach ($tool in $adb, $emulator, $avdManager) {
    if (-not (Test-Path $tool)) { throw "Missing $tool. Install it with sdkmanager." }
}

$imageDir = Join-Path $sdk ($Image -replace ';', '\')
if (-not (Test-Path (Join-Path $imageDir "system.img"))) {
    throw "The system image is not installed. Run: & `"$sdk\cmdline-tools\latest\bin\sdkmanager.bat`" `"$Image`""
}

if (-not ((& $emulator -list-avds) -contains $Avd)) {
    Write-Host "Creating AVD $Avd ($Device, $Image)"
    "no" | & $avdManager create avd --name $Avd --package $Image --device $Device
    if ($LASTEXITCODE -ne 0) { throw "avdmanager could not create $Avd." }
}

$running = & $adb devices | Select-String '^emulator-\d+\s+device$'
if (-not $running) {
    Write-Host "Starting $Avd"
    Start-Process -FilePath $emulator -ArgumentList "-avd", $Avd
    & $adb wait-for-device
    $deadline = (Get-Date).AddMinutes(4)
    while (((& $adb shell getprop sys.boot_completed) -join "").Trim() -ne "1") {
        if ((Get-Date) -gt $deadline) { throw "The emulator did not finish booting within 4 minutes." }
        Start-Sleep -Seconds 2
    }
}

if (-not $NoBuild) {
    Push-Location $root
    try {
        & .\gradlew.bat :app:installDebug
        if ($LASTEXITCODE -ne 0) { throw "Gradle installDebug failed." }
    } finally {
        Pop-Location
    }
}

& $adb shell am start -n com.sunsteel.app/.MainActivity | Out-Null
Write-Host "SunSteel is running on $Avd."
