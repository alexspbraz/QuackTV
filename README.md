<div align="center">

<img src=".github/images/icon.png" width="128" alt="QuackTV icon: a duck on a little TV">

# QuackTV

An IPTV player with a TV guide. You bring the playlist.

[![Desktop download](https://img.shields.io/github/v/release/alexspbraz/QuackTV?filter=desktop-v*&label=desktop&color=2563C9)](https://github.com/alexspbraz/QuackTV/releases?q=desktop&expanded=true)
[![Android download](https://img.shields.io/github/v/release/alexspbraz/QuackTV?filter=android-v*&label=android&color=2563C9)](https://github.com/alexspbraz/QuackTV/releases?q=android&expanded=true)
[![Desktop: GPL-3.0 license](https://img.shields.io/badge/desktop-GPL--3.0-FFD23F)](LICENSE)
[![Android: GPL-3.0 license](https://img.shields.io/badge/android-GPL--3.0-FFD23F)](android/LICENSE)

<img src=".github/images/main.png" width="900" alt="QuackTV for Windows with channel groups, a channel list showing programme progress, video and programme details">

</div>

QuackTV is free, needs no account and sends no telemetry. It can tell you about a newer version if you switch that on, which asks GitHub once a day. It comes with no channels or content. It reads M3U playlists and Xtream Codes logins, which you can also send from your phone by scanning a code, shows a TV guide with programme reminders, and groups films and series with their posters. While something plays you can lay its stream information over the picture, go back to the last channel and set a sleep timer. On Android, a phone can send what it plays to QuackTV on a TV or to Google Cast. A live channel whose picture freezes while the sound goes on is loaded again. A stream that cannot be reached says so. It has dark and light themes, six accent colours, and speaks English and European Portuguese.

| Platform | Folder | State |
|---|---|---|
| Windows 10 and 11 | [`windows/`](windows/README.md) | ready, download from the [desktop releases](https://github.com/alexspbraz/QuackTV/releases?q=desktop&expanded=true) |
| Android, Android TV and Google TV | [`android/`](android/README.md) | new, download from the [Android releases](https://github.com/alexspbraz/QuackTV/releases?q=android&expanded=true) |

## Where it runs

| | Needs | Tried on | Doesn't run on |
|---|---|---|---|
| Windows | Windows 10 or 11, 64-bit (Intel or AMD) | Windows 11 | Windows 7 and 8.1, 32-bit Windows |
| Android | Android 7.0 or newer; ARM or x86, 32-bit or 64-bit. Picture-in-picture needs 8.0 | emulators with 7.0, 8.0, 9 (TV) and 16; an Android handheld; a tablet with 14 and a phone with 15, on earlier builds | Android 6 and older |

There is no version for macOS or iOS. "Tried on" lists where it has been run; other versions that meet the needs should work.

The Windows app keeps its core code in [`shared/`](shared). The [feature table](docs/FEATURES.md) shows what each app has.

## Translations

Adding a language takes one file and no programming. See [translating the Windows app](windows/docs/TRANSLATING.md) or [translating the Android app](android/TRANSLATING.md).

## License

The desktop code is under [GPL-3.0](LICENSE), and so is the Android app in `android/` ([licence](android/LICENSE)). Releases published earlier keep the licence they shipped with. See the third-party notices for [Windows](windows/THIRD-PARTY-NOTICES.md) and [Android](android/THIRD-PARTY-NOTICES.md).
