param(
    [string]$NAudioDll = "",
    [string]$FfmpegExe = "",
    [switch]$NoZip
)

$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$project = Split-Path -Parent $root

$cscCandidates = @(
    (Join-Path $env:WINDIR "Microsoft.NET\Framework64\v4.0.30319\csc.exe"),
    (Join-Path $env:WINDIR "Microsoft.NET\Framework\v4.0.30319\csc.exe")
)
$csc = $cscCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $csc) { throw "找不到 .NET Framework csc.exe；請安裝 .NET Framework 4.x。" }

if (-not $NAudioDll) {
    $NAudioDll = Join-Path $root "lib\NAudio.dll"
    if (-not (Test-Path $NAudioDll)) {
        $cache = Join-Path $root ".cache"
        New-Item -ItemType Directory -Force -Path $cache | Out-Null
        $nupkg = Join-Path $cache "naudio.nupkg"
        $zip = Join-Path $cache "naudio.zip"
        Write-Host "Downloading NAudio 1.10..."
        Invoke-WebRequest "https://api.nuget.org/v3-flatcontainer/naudio/1.10.0/naudio.1.10.0.nupkg" -OutFile $nupkg
        Copy-Item $nupkg $zip -Force
        $extract = Join-Path $cache "naudio"
        if (Test-Path $extract) { Remove-Item $extract -Recurse -Force }
        Expand-Archive $zip -DestinationPath $extract -Force
        New-Item -ItemType Directory -Force -Path (Join-Path $root "lib") | Out-Null
        Copy-Item (Join-Path $extract "lib\net35\NAudio.dll") $NAudioDll -Force
    }
}

if (-not $FfmpegExe) {
    $FfmpegExe = Join-Path $root "tools\ffmpeg.exe"
    if (-not (Test-Path $FfmpegExe)) {
        $cache = Join-Path $root ".cache"
        New-Item -ItemType Directory -Force -Path $cache | Out-Null
        $zip = Join-Path $cache "ffmpeg.zip"
        Write-Host "Downloading FFmpeg essentials..."
        Invoke-WebRequest "https://github.com/GyanD/codexffmpeg/releases/download/7.1.1/ffmpeg-7.1.1-essentials_build.zip" -OutFile $zip
        $extract = Join-Path $cache "ffmpeg"
        if (Test-Path $extract) { Remove-Item $extract -Recurse -Force }
        Expand-Archive $zip -DestinationPath $extract -Force
        $found = Get-ChildItem $extract -Recurse -Filter "ffmpeg.exe" | Select-Object -First 1
        if (-not $found) { throw "FFmpeg zip 中找不到 ffmpeg.exe" }
        New-Item -ItemType Directory -Force -Path (Join-Path $root "tools") | Out-Null
        Copy-Item $found.FullName $FfmpegExe -Force
    }
}

$out = Join-Path $root "build"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$exePath = Join-Path $out "LanCastSender.exe"
$sources = Get-ChildItem (Join-Path $root "src\*.cs") | ForEach-Object { $_.FullName }
& $csc /nologo /target:winexe /platform:anycpu /optimize+ `
    /out:$exePath `
    /reference:System.dll /reference:System.Core.dll `
    /reference:System.Drawing.dll /reference:System.Windows.Forms.dll `
    /reference:$NAudioDll $sources
if ($LASTEXITCODE -ne 0) { throw "C# 編譯失敗" }

Copy-Item $NAudioDll (Join-Path $out "NAudio.dll") -Force
Copy-Item $FfmpegExe (Join-Path $out "ffmpeg.exe") -Force
Copy-Item (Join-Path $root "README.md") (Join-Path $out "README.md") -Force
Copy-Item (Join-Path $root "THIRD_PARTY_NOTICES.md") (Join-Path $out "THIRD_PARTY_NOTICES.md") -Force

if (-not $NoZip) {
    $dist = Join-Path $project "dist"
    New-Item -ItemType Directory -Force -Path $dist | Out-Null
    $zipOut = Join-Path $dist "LanCastSender-win64.zip"
    if (Test-Path $zipOut) { Remove-Item $zipOut -Force }
    Compress-Archive -Path (Join-Path $out "*") -DestinationPath $zipOut -Force
    Write-Host "ZIP: $zipOut"
}
Write-Host "EXE: $(Join-Path $out 'LanCastSender.exe')"
