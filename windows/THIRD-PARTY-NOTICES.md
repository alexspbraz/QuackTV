# Third-party components (Windows)

The Android app has [its own list](../android/THIRD-PARTY-NOTICES.md).

| Component | License | Source |
|---|---|---|
| libmpv (`libmpv-2.dll`, LGPL build, pinned in `windows/tools/fetch-libmpv.ps1`) | LGPL-2.1-or-later | https://github.com/mpv-player/mpv, build: https://github.com/zhongfly/mpv-winbuild |
| FFmpeg (statically linked into libmpv) | LGPL-3.0 | https://ffmpeg.org |
| .NET 10 runtime and WPF | MIT | https://github.com/dotnet |
| Microsoft.Data.Sqlite, System.Security.Cryptography.ProtectedData | MIT | https://github.com/dotnet |
| Shaka Player 5.3.10 (`Drm/shaka-player.compiled.js`, licence beside it), for licensed protected streams | Apache-2.0 | https://github.com/shaka-project/shaka-player |
| Microsoft.Web.WebView2 SDK; the WebView2 Runtime itself comes with Windows or from Microsoft | BSD-3-Clause | https://www.nuget.org/packages/Microsoft.Web.WebView2 |
| QRCoder (the "Add from phone" QR code) | MIT | https://github.com/codebude/QRCoder |
| SharpCompress (XZ compressed guides) | MIT | https://github.com/adamhathcock/sharpcompress |
| SQLitePCLRaw (SQLite itself is public domain) | Apache-2.0 | https://github.com/ericsink/SQLitePCL.raw |
| xUnit (tests only) | Apache-2.0 | https://github.com/xunit |

QuackTV loads `libmpv-2.dll` at run time, so you can replace it with any compatible build.

The license texts for libmpv and FFmpeg are in `shared/licenses/` (`licenses/` in the downloads). Each of this project's [desktop releases](https://github.com/alexspbraz/QuackTV/releases?q=desktop&expanded=true) holds a copy
of the exact binary, with the mpv (`26d96d4092`) and FFmpeg (`bb18a56c4`) source it was built from. The build scripts, and the
sources of the other libraries linked into it, are at https://github.com/zhongfly/mpv-winbuild (release `2026-12-31-26d96d4092`).

The person who maintains that build does not guarantee that every part incompatible with the LGPL is switched off. Check this
before you redistribute it in anything other than a personal or open-source project.

Both downloads include the .NET runtime (MIT).
