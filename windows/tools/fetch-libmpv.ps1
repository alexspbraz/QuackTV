# Downloads the pinned LGPL libmpv build into native\libmpv-2.dll.
# A copy attached to one of this project's releases comes first: the upstream maintainer deletes old builds.
# -Release also puts the archive and the sources it was built from into native\release; every desktop release carries them.
# To update: bump $tag/$name/$sha from https://github.com/zhongfly/mpv-winbuild and the two source lines, put the SHA-256
# of the DLL inside the archive in libmpv-2.dll.sha256 (build\publish.ps1 checks what it packs against that), and place the
# new source archives in native\release by hand: no release has them yet.
param([switch]$Release)
$ErrorActionPreference = 'Stop'
$tag  = '2026-12-31-26d96d4092'
$name = 'mpv-dev-lgpl-x86_64-20261231-git-26d96d4092.7z'
$sha  = '701a6a094c39c90fb9d85b6a5c01bf43f2f0b01529b8c5fc6e27ea8ceeaffbe7'
$sources = @{
    'mpv-source-26d96d4092.tar.gz'    = '86f8c3297cd898179568547c8b334b8e71856fec51325b37880f1d90bb6f0f75'
    'ffmpeg-source-bb18a56c4.tar.gz' = '18e25fe102fd0ffcd93e0ed07b9467d0b304ca95356bede2652fa9f766deb29d'
}

$native = Join-Path $PSScriptRoot '..\native'
$keep = Join-Path $native 'release'
$work = Join-Path ([IO.Path]::GetTempPath()) "quacktv-libmpv-$([guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory $work, "$work\out", $native, $keep -Force | Out-Null

# Whichever release of this project has it: old releases are removed, so no tag is named.
# With a token, where there is one: without it the limit is per address, which build runners share.
$headers = if ($env:GITHUB_TOKEN) { @{ Authorization = "Bearer $env:GITHUB_TOKEN" } } else { @{} }
try { $assets = (Invoke-RestMethod 'https://api.github.com/repos/alexspbraz/QuackTV/releases?per_page=30' -Headers $headers).assets }
catch { $assets = @(); Write-Warning "This project's releases could not be listed: $_" }

# The file in native\release, downloaded first if it is not there. Checked wherever it came from.
function Get-Pinned([string]$File, [string]$Hash, [string]$Upstream) {
    $path = Join-Path $keep $File
    if ((Test-Path $path) -and (Get-FileHash $path -Algorithm SHA256).Hash -eq $Hash) { return $path }
    $from = @($assets | Where-Object name -EQ $File | Select-Object -First 1 -ExpandProperty browser_download_url) + $Upstream
    foreach ($url in $from | Where-Object { $_ }) {
        try { Invoke-WebRequest $url -OutFile $path }
        catch { Write-Warning "Not available: $url"; continue }
        $actual = (Get-FileHash $path -Algorithm SHA256).Hash
        if ($actual -ne $Hash) { throw "SHA256 mismatch for ${File}: expected $Hash, got $actual" }
        return $path
    }
    throw "$File could not be downloaded from any source."
}

try {
    $archive = Get-Pinned $name $sha "https://github.com/zhongfly/mpv-winbuild/releases/download/$tag/$name"
    if ($Release) { foreach ($file in $sources.Keys) { Get-Pinned $file $sources[$file] | Out-Null } }
    # Windows' own tar: the GNU one that Git brings cannot open .7z.
    & "$env:SystemRoot\System32\tar.exe" -xf $archive -C "$work\out" libmpv-2.dll
    if ($LASTEXITCODE) { throw 'Extracting libmpv-2.dll failed' }
    $wanted = (Get-Content "$PSScriptRoot\libmpv-2.dll.sha256" -Raw).Trim()
    $actual = (Get-FileHash "$work\out\libmpv-2.dll" -Algorithm SHA256).Hash
    if ($actual -ne $wanted) { throw "libmpv-2.dll.sha256 is not the one of this archive's DLL: $actual" }
    Copy-Item "$work\out\libmpv-2.dll" $native -Force
    Write-Host "libmpv-2.dll ($tag) verified and placed in $native"
}
finally { Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue }
