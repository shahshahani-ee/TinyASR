# Puts libmpv-2.dll into player/bin. mpv-winbuild keeps its builds for about a month only, so the release workflow
# keeps a copy of the archive as a release of this repository, and that is tried first.
param([string]$Repository = "shahshahani-ee/TinyASR", [string]$Archive = "$([IO.Path]::GetTempPath())libmpv.7z")
$ErrorActionPreference = "Stop"

$name = "mpv-dev-x86_64-20261228-git-ec8b33a694.7z"
$hash = "dc3d2b71e8e854aa7f9b63f773145100dc62270824e915bda7300ef4e148f643"
$places = @(
    "https://github.com/$Repository/releases/download/libmpv-20261228/$name",
    "https://github.com/zhongfly/mpv-winbuild/releases/download/2026-12-28-ec8b33a694/$name"
)

$found = $false
foreach ($place in $places) {
    try {
        Invoke-WebRequest $place -OutFile $Archive -UseBasicParsing
        $found = $true
        Write-Host "From $place"
        break
    } catch {
        Write-Host "Not at ${place}: $($_.Exception.Message)"
    }
}
if (-not $found) { throw "libmpv could not be downloaded." }
if ((Get-FileHash $Archive -Algorithm SHA256).Hash -ne $hash) { throw "The archive is not the expected one." }

$bin = Join-Path $PSScriptRoot "../../player/bin"
New-Item -ItemType Directory -Force $bin | Out-Null
& 7z e $Archive "-o$bin" libmpv-2.dll -y | Out-Null
if ($LASTEXITCODE -ne 0 -or -not (Test-Path "$bin/libmpv-2.dll")) { throw "The archive could not be unpacked." }
