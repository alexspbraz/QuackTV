# QuackTV in detail

[← Back to the README](README.md)

## Playlists

QuackTV reads M3U playlists (an address or a file) and Xtream Codes logins. You can send either one from your phone by scanning a code on the same home network, so you don't have to type it on a TV.

## Watching

- TV guide with programme reminders.
- Films and series are grouped, with their posters.
- Go back to the last channel, set a sleep timer, or lay the stream information over the picture.
- If a live channel fails, QuackTV tries another quality of it from the same playlist. If none plays, it refreshes the playlist and tries again. You can turn this off in Settings.
- A live channel whose picture freezes while the sound goes on is loaded again while automatic reconnect is on (it is by default). A stream that cannot be reached says so.
- On Android, a phone can send what it plays to QuackTV on an Android TV (switch it on in that TV's Settings and type its code once), or to Google Cast. Some IPTV streams do not play on a Chromecast.

## Look and language

Dark and light themes, six accent colours, English and European Portuguese.

## Privacy

QuackTV needs no account and sends no telemetry. It can tell you about a newer version if you switch that on, which asks GitHub once a day. On Android you can also switch on a report of the channel, programme and playback problems to your own server; it is off by default.

## Where it runs

| | Needs | Tried on | Doesn't run on |
|---|---|---|---|
| Windows | Windows 10 or 11, 64-bit (Intel or AMD) | Windows 11 | Windows 7 and 8.1, 32-bit Windows |
| Android | Android 7.0 or newer; ARM or x86, 32-bit or 64-bit. Picture-in-picture needs 8.0 | emulators with 7.0, 8.0, 9 (TV) and 16; an Android handheld; a tablet with 14 and a phone with 15, on earlier builds | Android 6 and older |

There is no version for macOS or iOS. "Tried on" lists where it has been run; other versions that meet the needs should work.

## Guides and source code

| Folder | What is in it |
|---|---|
| [`windows/`](windows/README.md) | the Windows app |
| [`android/`](android/README.md) | the Android, Android TV and Google TV app |
| [`shared/`](shared) | the Windows app's core code |

The [feature table](docs/FEATURES.md) shows what each app has.

## Translations

Adding a language takes one file and no programming. See [translating the Windows app](windows/docs/TRANSLATING.md) or [translating the Android app](android/TRANSLATING.md).

## License

The desktop code is under [GPL-3.0](LICENSE), and so is the Android app in `android/` ([licence](android/LICENSE)). Releases published earlier keep the licence they shipped with. See the third-party notices for [Windows](windows/THIRD-PARTY-NOTICES.md) and [Android](android/THIRD-PARTY-NOTICES.md).
