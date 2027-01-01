# Releasing

There are two release lines, so one platform can be updated without touching the other.

| Line | Tag | Title | Files |
|---|---|---|---|
| Desktop (Windows) | `desktop-vX.Y.Z` | QuackTV Desktop X.Y.Z | setup.exe, win-x64.zip, SHA256SUMS.txt |
| Android | `android-vX.Y.Z` | QuackTV Android X.Y.Z | the universal APK, SHA256SUMS.txt, QuackTV-android-library-sources.tar |

The Android app's **Update now** button builds its download from the tag `android-vX.Y.Z` and looks for the files
`QuackTV-X.Y.Z-android-universal.apk` and `SHA256SUMS.txt`. Renaming any of them breaks updating.

The README links to each line by searching the release page for "desktop" or "android". So never write "android"
in the title or notes of a desktop release, or "desktop" in those of an Android release. Check both links after publishing.

## Version numbers

- Desktop: `<Version>` in `windows/QuackTV.App/QuackTV.App.csproj`.
- Android: `versionName` in `android/app/build.gradle.kts`. `versionCode` is 1000 plus the commit count.
  Release from a full clone: the build stops if the number is below 1011, because phones would refuse the update.

## Desktop

1. `windows\tools\fetch-libmpv.ps1`, then `windows\build\publish.ps1`. Both stop if the video engine is not the expected one.
   To move to a new engine version, change the archive's address and checksum in `fetch-libmpv.ps1`, and put the SHA-256 of the
   new `libmpv-2.dll` in `windows/tools/libmpv-2.dll.sha256`. Update the versions in `windows/THIRD-PARTY-NOTICES.md` too.
2. Make `SHA256SUMS.txt` for the two downloads (`sha256sum`; the build script's own step needs PowerShell's `Get-FileHash`).
3. For every new engine version, add its files to the `desktop-v1.0.0` release: the `mpv-dev-lgpl-…7z` that
   `fetch-libmpv.ps1` names, and the matching mpv and FFmpeg source archives. Never delete that release, because the build script
   and the third-party notices point to it. Link to it from the new release's notes, and explain there that the files are the
   video engine and its source, which users do not need to download.
4. `gh release create desktop-vX.Y.Z --draft --title "QuackTV Desktop X.Y.Z" --notes-file notes.md <files>`

## Android

1. The signing key must be set up (`android/docs/BUILD.md`). Never commit it.
2. From `android/`: `./gradlew :core:test :app:assembleRelease`, then `bash tools/engine-sources.sh`.
3. Rename `app-universal-release.apk` to `QuackTV-X.Y.Z-android-universal.apk` and make `SHA256SUMS.txt` for it. The build also
   makes one APK per processor type; do not release those.
4. `gh release create android-vX.Y.Z --draft --title "QuackTV Android X.Y.Z" --notes-file notes.md <files>`

Before you publish a draft, download its files once and check them.
