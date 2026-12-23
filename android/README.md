# QuackTV for Android

An IPTV player for Android phones, tablets, Android TV and Google TV. It plays your own M3U playlists; it
contains no channels, has no accounts and sends no telemetry. A check for new versions can be switched on in Settings;
it asks GitHub once a day and is off otherwise.

The [Windows](../windows/README.md) app is in the same repository.

## Download

QuackTV needs Android 7.0 or newer, which includes Android TV 7 and later. Picture-in-picture needs Android 8.

Get the APK from the [Android releases](https://github.com/alexspbraz/QuackTV/releases?q=android&expanded=true). The `universal` APK works on any device.

## Features

**Playlists and channels**

- M3U and extended M3U from a web address or a file, or an Xtream Codes login; several at once, refreshed automatically
- Categories you can hide, rename and move, single channels too, with a search box and tick boxes
- Favourites you can reorder, recently watched, search, hidden channels, channel numbers
- Separate Live TV, Films & series and Radio & Music sections
- Films and series as a poster grid or a list, series grouped into shows, seasons and episodes (from Xtream, or from names like `Show S01E02`); films resume where you stopped

**TV guide**

- XMLTV guides (plain, gzip or xz), up to five per playlist, the first one winning for a channel
- Automatic and manual channel matching, now and next, timeline, programme search
- Reminders: a notification a minute or two before the programme and, with the app open, a prompt to watch it. Televisions show only the prompt. On a sleeping device the notification can be late

**Playback**

- AndroidX Media3 with FFmpeg decoders: HLS, DASH, MPEG-TS, RTSP, RTMP, UDP/RTP and common files
- Audio and subtitle tracks, preferred languages, external subtitles, picture shapes, speed, buffer size
- Automatic reconnection: a stream that never opens is retried once, one that keeps dying is given up after five tries, and a live channel whose picture freezes while the sound goes on is loaded again
- Reload channel, last channel, a sleep timer (30, 60 or 90 minutes), stream information over the picture, and a choice of video surface for devices whose picture sticks

**App**

- Phone and tablet interface with picture-in-picture and gestures; a separate remote-only TV interface, where picture-in-picture is off unless you switch it on in Settings
- Report to your server (Settings, off by default): sends the channel, programme and playback problems to an address you enter, at each change and every minute. Playlist addresses are never sent. Whoever watches is not told
- Play on TV from a phone: to QuackTV on an Android TV (switch on "Let phones play on this TV" in its Settings and type the code once), or to Google Cast. QuackTV must be open on the TV; some IPTV streams do not play on Google Cast. Other devices on your network can ask a Google Cast device what it is playing, including the stream address and any login in it
- Dark, light or follow-the-device theme, on TV too, and six accent colours
- English and European Portuguese (Settings → Language); [add your language](TRANSLATING.md) with one file
- Encrypted playlist addresses, redacted local log, backup and restore (the same file works with the Windows app)

See [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) for what has actually been tested, [docs/BUILD.md](docs/BUILD.md)
to build and install, and [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md).

## Protected channels

QuackTV can play DRM-protected channels only with the license your provider gives you. In the playlist's form, open **More options** and set **Protected channels (licensed playback)** to **Widevine** or **PlayReady** and enter the license server address and any headers it needs. They are stored encrypted and are not included in backups. QuackTV does not accept content keys and ignores keys and license addresses written in a playlist.

The device's own protection modules are used, so what works depends on the device: the same screen and **Settings, Diagnostics** show what yours has. PlayReady is found on some Android TV devices only. A device with software-level Widevine (L3) may be refused or limited by a provider. It has been tried with public Widevine test streams on emulators, not on real devices or with a commercial provider.

## Phones, tablets and TV boxes

QuackTV uses the device's own hardware video decoders, so it needs nothing specific to a graphics chip, whether Qualcomm Adreno, Arm Mali (in MediaTek, Exynos and Tensor chips), Samsung Xclipse or PowerVR. If a decoder can't handle a stream, it falls back to software. Real devices tried so far are one with a Qualcomm chip and one with a MediaTek chip; **Settings, Diagnostics** lists what yours can decode.

## Remote control (live TV)

| Button | Does |
|---|---|
| OK | Show the banner; OK again opens the channel list |
| Left / Menu / Guide | Channel list (Left/Right there change category; hold OK on a channel for its menu) |
| Right | Playback options: picture, volume, audio, subtitles, speed |
| In a film: Left / Right, rewind / forward | Skip 10 seconds (options move to Down, the list opens with OK twice) |
| Up / Down, CH+ / CH- | Next / previous channel |
| 0-9 | Channel number |
| Last channel (if the remote has it) | Back to the channel watched before |
| Play/Pause, Stop | As labelled |
| Back | Close what is open, then leave live TV |

In the TV guide: arrows move, OK watches the channel, holding OK shows the programme, CH+/- pages.

## Phone gestures (fullscreen)

Tap for controls. Swipe vertically on the left for brightness, on the right for volume, in the middle to change channel.

## License

GPL-3.0 (the FFmpeg decoder package is GPL). See [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
