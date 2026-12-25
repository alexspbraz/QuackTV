# What each app has

In these tables, "not for this platform" means the feature would make no sense there.
They list what each app can do, not what has been tested. For that, see the [Windows](../windows/README.md) and [Android](../android/docs/COMPATIBILITY.md) notes.

## Playlists

| Feature | Windows | Android |
|---|---|---|
| Several M3U playlists, from an address or a file, refreshed automatically | yes | yes |
| Play a single stream or video address without a playlist | yes | yes |
| A login inside a playlist or guide address (`user:password@`) | yes, never passed on to another host | yes |
| Xtream Codes login (server, username, password) | yes | yes |
| Add a playlist from a phone on the same home network: scan a code, then type or paste on the phone | yes | yes |
| Live TV, films and series, and radio in separate sections | yes | yes |
| Series grouped into shows, seasons and episodes | yes | yes |
| Films and series as a poster grid, or a list | yes | yes |
| Search, favourites, recently watched, hidden channels | yes | yes |
| Put favourites in your own order | yes | yes |
| Sort channels by name | yes | yes |
| Continue watching | a list of unfinished films | the last channel or film |
| Hide, rename, merge and move categories; move single channels; undo | yes | yes |
| Edit many categories in one go | yes | yes |
| Select or unselect all listed categories | yes | yes |

## TV guide

| Feature | Windows | Android |
|---|---|---|
| XMLTV guide, now and next, timeline, programme search | yes | yes |
| Jump to now, or a day back or forward, in the guide | yes | yes |
| Pick the category shown in the guide | follows the channel list | yes |
| Choose a channel's guide match by hand | yes | yes |
| Guide time correction | yes | yes |
| Compressed guides (`.gz`, `.xz`), up to five guides per playlist | yes | yes |
| Programme reminders | while the app runs | yes (can be a little late while the device sleeps) |

## Playback

| Feature | Windows | Android |
|---|---|---|
| Audio and subtitle tracks, load a subtitle file | yes | yes |
| Preferred audio and subtitle languages | yes | yes |
| Subtitle size | yes | yes |
| Picture shape: original, 16:9, 4:3, 21:9, stretch, zoom | yes | yes |
| Speed, seek and resume for films, network buffer | yes | yes |
| The playing channel is marked in the list | yes | yes |
| Automatic reconnect, which you can turn off; it gives up after five tries if the stream keeps dropping within two minutes | yes | yes |
| If a live channel fails for good, QuackTV plays the same channel in another quality from the same playlist (such as "TVI HD" or "TVI SD"). It tries each one once, HD first and 4K last. If none plays, it refreshes the playlist and tries the channel again, at most once in 15 minutes. You can turn this off | yes | yes |
| Start when the computer or device starts; off by default (Android 10 and later also needs the "draw over other apps" permission) | yes | yes |
| Close after 2 to 30 minutes with nothing playing and no key pressed, which returns the TV to its home screen; off by default | no | on TV |
| A stream that never opens is reported as unreachable after one retry | yes | yes |
| A live channel whose picture freezes while the sound goes on is loaded again | yes, with automatic reconnect on | yes, with automatic reconnect on |
| Reload channel button; choice of video surface | not for this platform | yes |
| Streams with a bad security certificate are refused | yes, after one more try in case Windows had not fetched the root certificate yet; you can switch the check off | yes, always |
| Stream information over the picture (format, codecs, resolution, frame rate, dropped frames, buffer) | yes, with audio/video offset | yes, with audio interruptions |
| A message explains why a protected (DRM) channel cannot play | yes, and the channel has a lock in the list | yes |
| Licensed protected playback, with your provider's license server (Widevine, PlayReady) | yes | yes, if the device supports that system |
| Last channel: go back to the one watched before | yes (L) | yes (playback options; the remote's last-channel button) |
| Sleep timer: 30, 60 or 90 minutes | yes | yes |
| Small floating player | mini player | picture-in-picture (on a TV, off until switched on) |
| Report to your own server: what is playing, playback problems, device name, a random ID and app version, sent to an address you enter; off by default | no | yes |
| Play on a TV from a phone, with QuackTV on an Android TV (switch it on there and type its code once) or with Google Cast | no | yes; Google Cast only plays streams that Google's player can handle (HLS and MP4, not plain .ts) |

## App

| Feature | Windows | Android |
|---|---|---|
| Dark, light or follow-the-system theme | yes | yes, TV included |
| Accent colour: gold, blue, green, teal, purple or pink | yes | yes |
| Channel logos on or off; initials when a channel has none | yes | yes |
| First-start screen: add a playlist or restore a backup | yes | yes |
| Channel search and category picker with a remote | not for this platform | yes, on TV |
| English and Portuguese (Portugal); you can add a language with one file | yes | yes |
| Start with the last channel | yes | yes |
| Notice of a newer version (off until switched on) | yes | yes |
| Backup and restore, shared by both apps | yes | yes |
| Diagnostics and a log with passwords removed | yes | yes |
| Keep on top, start in fullscreen | yes | not for this platform |
| Remote control interface for TVs, touch gestures, background audio, audio passthrough, screen edge margin | not for this platform | yes |
| Choice of decoder | Direct3D, NVDEC or off; graphics card | device or FFmpeg first |
