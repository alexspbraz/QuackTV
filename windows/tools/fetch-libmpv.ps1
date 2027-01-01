# Downloads the pinned LGPL libmpv build into native\libmpv-2.dll.
# The copy attached to this project's desktop release comes first: the upstream maintainer deletes old builds.
# To update: bump $tag/$name/$sha from https://github.com/zhongfly/mpv-winbuild, put the SHA-256 of the DLL inside it in
# libmpv-2.dll.sha256 (build\publish.ps1 checks what it packs against that), and follow docs/RELEASING.md,
# which attaches the new archive and its source to the next desktop release; then point the first address there.
$ErrorActionPreference = 'Stop'
$tag  = '2026-12-31-26d96d4092'
$name = 'mpv-dev-lgpl-x86_64-20261231-git-26d96d4092.7z'
$sha  = '701a6a094c39c90fb9d85b6a5c01bf43f2f0b01529b8c5fc6e27ea8ceeaffbe7'
$sources = @(
    "https://github.com/alexspbraz/QuackTV/releases/download/desktop-v1.0.0/$name"
    "https://github.com/zhongfly/mpv-winbuild/releases/download/$tag/$name"
)

$native = Join-Path $PSScriptRoot '..\native'
$work = Join-Path ([IO.Path]::GetTempPath()) "quacktv-libmpv-$([guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory $work, "$work\out", $native -Force | Out-Null
try {
    $archive = Join-Path $work $name
    $downloaded = $false
    foreach ($url in $sources) {
        try {
            Invoke-WebRequest $url -OutFile $archive
            $downloaded = $true
            break
        }
        catch { Write-Warning "Not available: $url" }
    }
    if (-not $downloaded) { throw 'libmpv could not be downloaded from any source.' }
    # Checked whichever source it came from.
    $actual = (Get-FileHash $archive -Algorithm SHA256).Hash
    if ($actual -ne $sha) { throw "SHA256 mismatch: expected $sha, got $actual" }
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
