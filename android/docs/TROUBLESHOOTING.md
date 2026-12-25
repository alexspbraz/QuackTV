# Troubleshooting (Android)

**"This channel is protected (DRM)"** The stream is encrypted. It plays only with a license your provider gives you:
see [Protected channels](../README.md#protected-channels).

**"This stream's format is not supported"** WMV/ASF and MMS are not supported. Other formats depend on the device:
see Settings → Diagnostics.

**"Can't reach this stream" / "The server refused the stream"** The server is down, the address is blocked in your country, or it
needs headers the playlist does not provide. A stream that never opened is retried once. One that was playing and
dropped is retried 5 times (1, 2, 4, 8, 8 s). The count starts over only after two minutes of steady playback.

**Picture but no sound with a receiver** Turn off Settings → Audio passthrough.

**Guide is empty** The playlist may not name a guide. Add one or more XMLTV addresses (one per line, up to five)
under Playlists → your playlist → Edit → More options, then "Refresh guide now". To match a single channel, long-press it
and select Choose guide channel.

**Guide times are shifted** Adjust Settings → Guide time correction.

**Multicast does not play** Your network must carry multicast; many Wi-Fi routers filter it.

**Pressing Home on a TV stops the video instead of shrinking it** Picture-in-picture is off on TVs by default.
Switch on Settings → Picture-in-picture on TV. It does not work well on every TV.

**"Pick a file" does nothing useful on TV** Many boxes have no file picker. Use a web address.

**Reporting a problem** Export the log with Settings → Export log and attach it. Addresses and passwords are removed from it.

## Developers

**"adb server version doesn't match", emulators go offline** Another old `adb.exe` is on PATH (Intel Platform Flash
Tool ships one). The emulator calls whichever comes first. Windows puts the **system** PATH before the user PATH, so
adding `platform-tools` to the user PATH does not help: reorder the system PATH, remove the other tool (both need admin),
or start the emulator from a shell whose PATH has `platform-tools` first.

**Random playback or parse errors against a local test server in the emulator** Use `adb reverse`, not `10.0.2.2`.
