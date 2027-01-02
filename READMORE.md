# QuackTV in detail

[← Back to the README](README.md)

## Playlists

QuackTV reads M3U playlists (an address or a file) and Xtream Codes logins. You can send either one from your phone by scanning a code on the same home network, so you don't have to type it on a TV.

## Watching

- TV guide with programme reminders.
- Films and series are shown with their posters, and series are grouped into shows, seasons and episodes.
- Go back to the last channel, set a sleep timer, or show the stream information over the picture.
- If a live channel fails, QuackTV tries the same channel in another quality, if the playlist has one. If none of them plays, it refreshes the playlist and tries again. You can turn off trying other qualities in Settings.
- If a live channel's picture freezes while the sound goes on, QuackTV reloads the channel. This is part of automatic reconnect, which is on by default. If a stream cannot be reached, QuackTV tells you.
- On Android, you can send what is playing on your phone to a TV. This works with QuackTV on an Android TV (switch it on in QuackTV's Settings on the TV, then type the TV's code on the phone once) and with Google Cast. Some IPTV streams do not play on a Chromecast.

## Look and language

Dark and light themes, six accent colours, English and European Portuguese.

## Privacy

QuackTV needs no account and sends no telemetry. You can switch on a check for new versions, which asks GitHub once a day. On Android, QuackTV can also tell your own server what is playing, along with the device name, a random ID and the app version. This is off by default.

## Where it runs

| | Needs | Tried on | Doesn't run on |
|---|---|---|---|
| Windows | Windows 10 or 11, 64-bit (Intel or AMD) | Windows 11 | Windows 7 and 8.1, 32-bit Windows |
| Android | Android 7.0 or newer; ARM or x86, 32-bit or 64-bit. Picture-in-picture needs 8.0 | emulators with Android 7.0, 8.0, 9 (TV) and 16; an Android handheld; and, with earlier builds, a tablet with Android 14 and a phone with Android 15 | Android 6 and older |

There is no version for macOS or iOS. "Tried on" lists the systems QuackTV has been run on. Other versions that meet the requirements should also work.

## Guides and source code

| Folder | What is in it |
|---|---|
| [`windows/`](windows/README.md) | the Windows app |
| [`android/`](android/README.md) | the Android, Android TV and Google TV app |
| [`shared/`](shared) | the Windows app's core code |

The [feature table](docs/FEATURES.md) compares the two apps.

## Translations

Adding a language takes one file and no programming. See [translating the Windows app](windows/docs/TRANSLATING.md) or [translating the Android app](android/TRANSLATING.md).

## License

The desktop code is under [GPL-3.0](LICENSE), and so is the Android app in `android/` ([licence](android/LICENSE)). Releases published earlier keep the licence they shipped with. See the third-party notices for [Windows](windows/THIRD-PARTY-NOTICES.md) and [Android](android/THIRD-PARTY-NOTICES.md).
