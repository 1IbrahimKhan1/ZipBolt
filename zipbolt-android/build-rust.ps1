$ErrorActionPreference = "Stop"

Write-Host "Building zipbolt-core for Android..." -ForegroundColor Cyan

if (-not $env:ANDROID_NDK_HOME) {
    $sdkNdkDir = Join-Path $env:LOCALAPPDATA "Android\Sdk\ndk"
    if (Test-Path $sdkNdkDir) {
        $latest = Get-ChildItem $sdkNdkDir | Sort-Object Name -Descending | Select-Object -First 1
        if ($latest) {
            $env:ANDROID_NDK_HOME = $latest.FullName
            Write-Host "Auto-detected ANDROID_NDK_HOME: $env:ANDROID_NDK_HOME" -ForegroundColor Green
        }
    }
}

if (-not $env:ANDROID_NDK_HOME) {
    throw "ANDROID_NDK_HOME is not set. Install NDK in Android Studio SDK Manager first."
}

$outDir = Join-Path $PSScriptRoot "app\src\main\jniLibs"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

Push-Location (Join-Path $PSScriptRoot "zipbolt-core")
try {
    cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o $outDir build --release
} finally {
    Pop-Location
}

Write-Host "Done! Native libraries written to $outDir" -ForegroundColor Green
