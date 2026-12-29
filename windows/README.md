<div align="center">

<img src="../.github/images/icon.png" width="128" alt="QuackTV icon: a duck on a little TV">

# QuackTV for Windows

An IPTV player for Windows with a TV guide. You bring the playlist.

[![Desktop download](https://img.shields.io/github/v/release/alexspbraz/QuackTV?filter=desktop-v*&label=desktop&color=2563C9)](https://github.com/alexspbraz/QuackTV/releases?q=desktop&expanded=true)
![Windows 10 and 11](https://img.shields.io/badge/Windows-10%20%7C%2011-2563C9)
[![Desktop: GPL-3.0 license](https://img.shields.io/badge/desktop-GPL--3.0-FFD23F)](../LICENSE)

<img src="../.github/images/main.png" width="900" alt="QuackTV main window with channel groups, a channel list showing programme progress, video and programme details">

</div>

QuackTV for Windows is a native app that uses about 85 to 120 MB of memory while idle, opens in about a second and copes with playlists of 50,000 channels.

## What it does

| | |
|---|---|
| Playlists | M3U and M3U8 from a web address or a file, or an Xtream Codes login. You can add several, and they refresh automatically |
| Films and series | a poster grid or a list; series grouped into shows, seasons and episodes |
| Organising | separate tabs for live TV, films and series, and radio; categories you can rename, move or hide; favourites in your own order; search, recently watched, continue watching and sorting by name |
| TV guide | XMLTV (plain, `.gz` or `.xz`), up to five guides per playlist; what's on now and next, a timeline and programme search; automatic channel matching that you can correct; time correction |
| Playback | HLS, MPEG-TS, UDP and video files; H.264, HEVC, AV1 and more, decoded on your graphics card; audio tracks and subtitles; automatic reconnect; seek and resume for films; stream information over the picture |
| Reminders | a message one minute before a programme starts, if QuackTV is running |
| Window | fullscreen, mini player and keep on top; channel up/down and number keys; a dark theme, a light theme or the same as Windows; six accent colours |
| Backup | save your setup to a file and restore it here or on Android |
| Languages | English and Portuguese (Portugal) |

Playback uses [mpv](https://mpv.io) and FFmpeg. RTP, RTSP and RTMP addresses are accepted, but I haven't tested them.

<div align="center">
<img src="../.github/images/guide.png" width="900" alt="Timeline TV guide showing programmes for several channels">

<sub>Screenshots use made-up channels and programmes.</sub>
</div>

## Graphics cards

Video is decoded on the graphics card through Direct3D 11, which NVIDIA, AMD and Intel drivers provide. If you have more than one card, choose which to use under **Settings**, **Graphics card**. When the card can't decode a stream, the processor does it instead, and the control bar says **Software decoding**. This was tried on an NVIDIA GeForce RTX 4060 Ti, on AMD Radeon integrated graphics and on Intel Iris Xe (H.264, HEVC and AV1 files, HLS and UDP streams).

## Which Windows

Windows 10 or 11, 64-bit (Intel or AMD processors). It has been tried on Windows 11; Windows 10 has not been tried. It does not run on Windows 7, 8.1 or any 32-bit Windows.

## Install

Download one of these from the [desktop releases](https://github.com/alexspbraz/QuackTV/releases?q=desktop&expanded=true). Both include everything they need.

| File | Choose it if |
|---|---|
| `QuackTV-x.y.z-setup.exe` | you want it installed, with a Start menu shortcut (no administrator rights needed) |
| `QuackTV-x.y.z-win-x64.zip` | you want a portable copy that runs from any folder |

With the installer:

1. Run `QuackTV-x.y.z-setup.exe`.
2. Open QuackTV from the Start menu.

With the zip:

1. Right-click it, choose **Extract All**, and pick a folder you can write to (not `Program Files`).
2. Run `QuackTV.exe`. Your settings and playlists are kept in the `data` folder beside it.

Windows may say "Windows protected your PC" because QuackTV is not code-signed. If you got the file from this page, choose **More info**, then **Run anyway**. To check the file first, run this command and compare its result with `SHA256SUMS.txt` from the release:

```powershell
Get-FileHash .\QuackTV-x.y.z-setup.exe
```

## First steps

1. Click **+** and paste your M3U playlist address, or choose a file. With an Xtream Codes account, choose **Xtream login** and enter the server, username and password.
2. For a TV guide, open **More options** and paste its XMLTV address into **Guide addresses or files**. You can enter up to five, one per line; if a channel is in more than one, the first is used. If you leave the box empty, QuackTV uses the guide your playlist names, if it can read it.
3. Double-click a channel.

Right-click a channel to add it to your favourites, hide it, move it or fix its guide match. Press **Ctrl+G** for the TV guide.

Click the options button (the sliders) or right-click the video for **Last channel**, a **Sleep timer** (30, 60 or 90 minutes), the audio and subtitle tracks, the picture shape and **Stream information**. Stream information appears over the picture and keeps updating. It shows the format, codecs, resolution, frame rate, dropped and late frames, audio/video offset and buffered seconds.

The tabs above the categories are **Live TV**, **Films**, **Radio** and **All**. Films and Radio appear only if the playlist has any. In **Edit categories** you can untick what you don't want to see, rename categories and move them between tabs. **Select all** and **Unselect all** act only on the categories listed, so search first to change just some of them. If you give two categories the same name, they merge. Your changes stay after a playlist refresh. QuackTV works out from the playlist which tab each entry belongs in; if it gets one wrong, move it.

The **Films** tab shows posters. **Grid** and **List** switch the view, and if logos are turned off you see titles instead of posters. If the playlist has series, the tab also has **Films** and **Series** buttons. In Series, open a show, then a season, then an episode; the arrow button (or Backspace) goes back. In an M3U playlist, entries named like `Show S01E02` are grouped into that show. An Xtream show's episodes are downloaded when you first open it. They are downloaded again at each refresh if you have a favourite, a watched episode or a saved position in that show. Search only finds episodes that have been downloaded.

To be told when a programme starts, choose it in the guide below the video, or in the TV guide, and press **Remind me**. One minute before, QuackTV asks whether to watch it and flashes its taskbar button. Reminders only appear while QuackTV is running; use the bell button to see or cancel them. They are not part of a backup, and changing the guide time correction does not move reminders already set.

<details>
<summary>Keyboard and mouse</summary>

Main window, when not typing in a box:

| Key | Action |
|---|---|
| Space | Play or pause |
| S | Stop |
| L | Go back to the channel you watched before this one |
| M | Mute |
| + / - | Volume |
| Left / Right | Back or forward 10 seconds (films and files) |
| Home | Start the film again (when not in a list) |
| Arrows, Page Up / Down, Home, End, Enter | In the poster grid: move between posters and open one |
| Backspace | In a show or season list: go back |
| Up / Down | Previous or next channel (inside a list they move the selection) |
| Page Up / Page Down | Previous or next channel |
| 0-9 | Go to a channel number: the playlist's number, otherwise the position in the list |
| F, F11 | Fullscreen |
| Ctrl+M | Mini player |
| Ctrl+T | Turn keep on top on or off |
| Esc | Leave fullscreen or the mini player |
| Ctrl+O | Open a file or playlist |
| Ctrl+F | Search channels |
| Ctrl+G | TV guide |
| Ctrl+, | Settings |
| Ctrl+D | Favourite the selected channel |
| Enter | Play the selected channel, first search result or typed address |

On the video, double-click for fullscreen, use the wheel for volume and right-click for the options.

TV guide window:

| Key | Action |
|---|---|
| Left / Right | Previous or next programme |
| Up / Down | Previous or next channel |
| Shift+wheel | Move through time |
| Home | Back to now |
| Enter | Play the channel, or open the search result |
| Ctrl+F | Search programmes |
| Esc | Clear the search, or close |

</details>

## Protected channels

QuackTV can play DRM-protected channels only with the license your provider gives you. In the playlist's settings, open **More options**, then **Protected channels (licensed playback)**, choose **Widevine** or **PlayReady**, and enter the license server address and any headers it needs (for example `Authorization: Bearer …`). They are stored encrypted and are not included in backups.

Channels of that playlist that are marked as protected, and DASH (`.mpd`) channels, then play in a second player built on the Microsoft Edge WebView2 Runtime (part of Windows 11) and [Shaka Player](https://github.com/shaka-project/shaka-player). Everything else plays as before. QuackTV does not accept content keys and ignores keys and license addresses written in a playlist.

Limits of this player:

- The license server and the stream must use https, and the stream's server must allow web players (CORS). Some providers do not.
- It has software-level protection only, so a provider may refuse it or send a lower picture quality.
- It has no audio or subtitle track menu, picture shapes or speed control, and it does not reconnect. Films do resume.
- It has been tried with public Widevine test streams, not with a commercial provider; PlayReady has not been tried.

## Limits

- Only one QuackTV runs for each data folder. Opening a file or address while it runs sends it to the open window.
- QuackTV comes with no channels or content. Use playlists and streams you have the right to watch.
- Without a license entered for the playlist, DRM-protected channels don't play. They show a lock.
- A live stream that was playing and then fails or goes silent for 15 seconds (plus the network buffer you chose) is reconnected up to five times. If it keeps dropping within two minutes, QuackTV gives up after those five. A stream that never opens is retried once and then reported as unreachable. A film whose connection breaks goes on from the same place. A live channel whose picture freezes while the sound goes on is reloaded.
- Seeking and speed control work for films, episodes and local files, not live channels.
- The reload after a frozen picture has been tried with test streams on Windows 11, not with a real provider. QuackTV cannot detect a freeze that happens after the playback engine has drawn the picture.
- In the author's tests, memory during 1080p playback was about 310 to 330 MB.

## Privacy

QuackTV connects to the addresses in your playlists and guides, including the logo addresses they contain. You can turn logos off in Settings. If you switch on **Check for new versions on start**, it also asks GitHub for the list of releases, at most once a day. This is off by default.

Data is stored in `%LOCALAPPDATA%\QuackTV`, or in `data\` beside the program for the portable zip. Playlist and guide addresses are encrypted for your Windows account. Individual stream addresses are not encrypted, and with many providers they contain your password, so treat the database file as private. Resume positions are saved with a fingerprint of the stream address, not the address itself.

A stream from an `https` address whose security certificate is not valid is refused. If your provider's certificate is broken, you can switch **Check stream security certificates** off in Settings, but someone on your network could then pose as the server and read your login.

Logs are kept for a week. Every address in them is shortened to the server name and file type.

Playlists are treated as untrusted. A playlist from the web can only point at network streams, and no playlist can point at a network share. Local files that lead to a network share, such as a saved stream list or a cue sheet, are refused too; a video on a share plays if you open it yourself. The only request headers taken from a playlist are User-Agent, Referer, Origin and Cookie.

More: [configuration](docs/CONFIGURATION.md), [troubleshooting](docs/TROUBLESHOOTING.md), [third-party notices](THIRD-PARTY-NOTICES.md).

## Translations

Adding a language takes one file and no programming. See [translating the Windows app](docs/TRANSLATING.md).

## Build from source

You need Windows 10 or 11 (x64) and the .NET 10 SDK. Visual Studio is not required.

```powershell
git clone https://github.com/alexspbraz/QuackTV
cd QuackTV                    # run everything from the repository root
.\windows\tools\fetch-libmpv.ps1      # once: downloads and checks the playback engine
dotnet test
dotnet run --project windows\QuackTV.App -c Release
.\windows\build\publish.ps1           # portable zip, and the installer if Inno Setup 6 is installed
```

`.\windows\tools\test-streams.ps1` serves local test streams (needs ffmpeg and Python), and `python windows\tools\gen-testdata.py` writes test playlists, including one with 50,000 channels. `QuackTV.exe <address>` opens a file, playlist or stream on start.

## License

QuackTV for Windows is under [GPL-3.0](../LICENSE). The playback engine (libmpv with FFmpeg) is LGPL and ships as a separate `libmpv-2.dll` that you can replace. See [third-party notices](THIRD-PARTY-NOTICES.md).
