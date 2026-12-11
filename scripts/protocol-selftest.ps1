param(
    [string]$JdkHome = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$android = Join-Path $root "android"
$protocol = Join-Path $android "app\src\main\java\com\lancast\screenlink\protocol"
$build = Join-Path $root "build\protocol-test"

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

$jdk = Find-Jdk $JdkHome
if (-not $jdk) { throw "找不到 JDK。请安装 JDK 17 或传 -JdkHome。" }

New-Item -ItemType Directory -Force -Path $build | Out-Null
$sources = @(
    (Join-Path $protocol "AudioConfig.java"),
    (Join-Path $protocol "AudioFrame.java"),
    (Join-Path $protocol "Protocol.java"),
    (Join-Path $protocol "VideoConfig.java"),
    (Join-Path $protocol "VideoFrame.java"),
    (Join-Path $root "tools\ProtocolSelfTest.java")
)
& (Join-Path $jdk "bin\javac.exe") -encoding UTF-8 -d $build $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }
& (Join-Path $jdk "bin\java.exe") -cp $build ProtocolSelfTest
if ($LASTEXITCODE -ne 0) { throw "protocol self-test failed" }
