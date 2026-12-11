param(
    [string]$JdkHome = "",
    [string]$SdkRoot = "",
    [string]$Task = "assembleDebug"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

function Find-Jdk {
    param([string]$Candidate)
    if ($Candidate -and (Test-Path (Join-Path $Candidate "bin\javac.exe"))) { return (Resolve-Path $Candidate).Path }
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) { return (Resolve-Path $env:JAVA_HOME).Path }
    $common = @(
        "C:\Program Files\Android\Android Studio\jbr",
        "C:\Program Files\Java\jdk-17",
        "C:\Program Files\Eclipse Adoptium\jdk-17*"
    )
    foreach ($pattern in $common) {
        $items = Get-ChildItem $pattern -ErrorAction SilentlyContinue | Sort-Object Name -Descending
        foreach ($item in $items) {
            $path = if ($item.PSIsContainer) { $item.FullName } else { Split-Path $item.FullName }
            if (Test-Path (Join-Path $path "bin\javac.exe")) { return $path }
        }
    }
    return $null
}

function Find-Sdk {
    param([string]$Candidate)
    $candidates = @()
    if ($Candidate) { $candidates += $Candidate }
    if ($env:ANDROID_HOME) { $candidates += $env:ANDROID_HOME }
    if ($env:ANDROID_SDK_ROOT) { $candidates += $env:ANDROID_SDK_ROOT }
    $candidates += (Join-Path $env:LOCALAPPDATA "Android\Sdk")
    $candidates += "C:\Android\Sdk"
    $candidates += (Join-Path $root ".android-sdk")
    foreach ($path in $candidates) {
        if ($path -and (Test-Path (Join-Path $path "platforms\android-35"))) {
            return (Resolve-Path $path).Path
        }
    }
    return $null
}

$jdk = Find-Jdk $JdkHome
if (-not $jdk) { throw "找不到 JDK 17。请安装 Android Studio，或传 -JdkHome <jdk 目录>。" }
$sdk = Find-Sdk $SdkRoot
if (-not $sdk) { throw "找不到 Android SDK Platform 35。请安装 SDK，或传 -SdkRoot <sdk 目录>。" }

$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;" + $env:PATH
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:ANDROID_USER_HOME = Join-Path $root ".android-home"
Remove-Item Env:ANDROID_PREFS_ROOT -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $env:ANDROID_USER_HOME | Out-Null

$sdkEscaped = $sdk.Replace('\', '\\')
Set-Content (Join-Path $root "android\local.properties") "sdk.dir=$sdkEscaped" -Encoding ascii

Write-Host "JDK: $jdk"
Write-Host "SDK: $sdk"
Write-Host "Task: $Task"

& (Join-Path $root "android\gradlew.bat") -p (Join-Path $root "android") --no-daemon --no-watch-fs $Task
if ($LASTEXITCODE -ne 0) { throw "Gradle 构建失败，退出码 $LASTEXITCODE" }

$apk = Join-Path $root "android\app\build\outputs\apk\debug\app-debug.apk"
if (Test-Path $apk) {
    $dist = Join-Path $root "dist"
    New-Item -ItemType Directory -Force -Path $dist | Out-Null
    Copy-Item $apk (Join-Path $dist "lancast-debug.apk") -Force
    Write-Host "APK: $(Join-Path $dist 'lancast-debug.apk')"
}
