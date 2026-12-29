# QuackTV for Android

An IPTV player for Android phones, tablets, Android TV and Google TV. It plays your own M3U playlists. It
contains no channels, needs no account and sends no telemetry. A check for new versions is off by default; if you
switch it on in Settings, it asks GitHub once a day.

The [Windows](../windows/README.md) app is in the same repository.

## Download

QuackTV needs Android 7.0 or newer, which includes Android TV 7 and later. Picture-in-picture needs Android 8.

Get the APK from the [Android releases](https://github.com/alexspbraz/QuackTV/releases?q=android&expanded=true). The `universal` APK works on any device.

## Features

**Playlists and channels**

- M3U and extended M3U from a web address or a file, or an Xtream Codes login. You can add several, and they are refreshed automatically
- Categories you can hide, rename and move, with a search box and tick boxes to change several at once. Single channels can be hidden and moved too
- Favourites you can reorder, recently watched, search, hidden channels, channel numbers
- Separate Live TV, Films & series and Radio & Music sections
- Films and series as a poster grid or a list. Series are grouped into shows, seasons and episodes (from Xtream, or from names like `Show S01E02`). Films of 2 minutes or more resume where you stopped

**TV guide**

- XMLTV guides (plain, gzip or xz), up to five per playlist. If a channel is in more than one, the first guide is used
- Automatic and manual channel matching, now and next, timeline, programme search
- Reminders: a notification a minute or two before the programme starts and, if the app is open, a prompt to watch it. TVs show only the prompt. On a sleeping device the notification can be late

**Playback**

- AndroidX Media3 with FFmpeg decoders: HLS, DASH, MPEG-TS, RTSP, RTMP, UDP/RTP and common files
- Audio and subtitle tracks, preferred languages, external subtitles, picture shape, playback speed, buffer size
- Automatic reconnection. A stream that never opens is retried once. If a stream keeps dropping, QuackTV gives up after five tries. A live channel whose picture freezes while the sound goes on is reloaded
- Options to reload the channel, go back to the last channel, set a sleep timer (30, 60 or 90 minutes), show stream information over the picture, or change the video surface if the picture freezes on your device

**App**

- An interface for phones and tablets with picture-in-picture and gestures, and a separate one for TVs that needs only the remote. On a TV, picture-in-picture is off unless you switch it on in Settings
- Report to your server (Settings, off by default): sends the device name, a random ID, the app version, the time, the channel and its group, the programme, the playback state and any problem to an address you enter. It does this every minute and whenever something changes. Playlist and stream addresses are never sent. QuackTV does not tell the person watching that it is reporting
- Play on a TV from your phone, either with QuackTV on an Android TV or with Google Cast. For QuackTV on a TV, switch on "Let phones play on this TV" in the TV's QuackTV Settings and type its code on the phone once; QuackTV must be open on the TV. Some IPTV streams do not play on Google Cast. Other devices on your network can ask a Google Cast device what it is playing, including the stream address and any login in it
- A dark theme, a light theme or the same as the device, on TVs too, and six accent colours
- English and European Portuguese (Settings → Language); [add your language](TRANSLATING.md) with one file
- Encrypted playlist addresses, a local log with passwords removed, and backup and restore (the same file works with the Windows app)

See [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) for what has been tested, [docs/BUILD.md](docs/BUILD.md)
to build and install the app, and [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) if something does not work.

## Protected channels

QuackTV can play DRM-protected channels only with the license your provider gives you. In the playlist's form, open **More options**, set **Protected channels (licensed playback)** to **Widevine** or **PlayReady**, and enter the license server address and any headers it needs. They are stored encrypted and are not included in backups. QuackTV does not accept content keys and ignores keys and license addresses written in a playlist.

QuackTV uses the device's own protection modules, so what works depends on the device. The same form and **Settings, Diagnostics** show what yours has. Only some Android TV devices have PlayReady. A provider may refuse or limit a device that has only software-level Widevine (L3). Licensed playback has been tried with public Widevine test streams on emulators, not on real devices or with a commercial provider.

## Phones, tablets and TV boxes

QuackTV uses the device's own hardware video decoders, so it is not tied to any one make of graphics chip, whether Qualcomm Adreno, Arm Mali (in MediaTek, Exynos and Tensor chips), Samsung Xclipse or PowerVR. If a decoder can't handle a stream, QuackTV falls back to software decoding. The real devices tried so far are one with a Qualcomm chip and one with a MediaTek chip. **Settings, Diagnostics** lists what yours can decode.

## Remote control (live TV)

| Button | Does |
|---|---|
| OK | Show the banner; OK again opens the channel list |
| Left / Menu / Guide | Open the channel list. In the list, Left / Right change the category, and holding OK on a channel opens its menu |
| Right | Playback options: picture, volume, audio, subtitles, speed |
| In a film: Left / Right, rewind / forward | Skip 10 seconds. In a film, Down opens the playback options, and pressing OK twice opens the channel list |
| Up / Down, CH+ / CH- | Next / previous channel |
| 0-9 | Channel number |
| Last channel (if the remote has it) | Back to the channel watched before |
| Play/Pause, Stop | As labelled |
| Back | Close what is open, then leave live TV |

In the TV guide: the arrows move around, OK plays the channel, holding OK shows the programme's details, and CH+ / CH- jump several channels at a time.

## Phone gestures (fullscreen)

Tap to show the controls. Swipe up or down on the left of the screen for brightness, on the right for volume, or in the middle to change channel.

## License

GPL-3.0 (the FFmpeg decoder package is GPL). See [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
