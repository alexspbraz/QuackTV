# Troubleshooting (Windows)

For the Android app, see [its troubleshooting page](../../android/docs/TROUBLESHOOTING.md).

Look at the log first (**Settings**, then **Open log folder**). **Copy diagnostics** on the same screen collects the version and graphics details. Logs shorten addresses to the server name and file type, but read them before you share them.

## QuackTV does not start

- "Playback engine unavailable": `libmpv-2.dll` is missing from the program folder. Extract the whole zip. From source, run `windows\tools\fetch-libmpv.ps1`.
- Windows warns about an unknown publisher: the program is not code-signed. Compare your download with `SHA256SUMS.txt`.

## A channel does not play

| What you see | Likely cause |
|---|---|
| "Can't reach this stream." | the server is down, the address has expired, or the server refuses your region or app. Press **Try again**, or try the address in a browser or VLC. |
| "Reconnecting in … (attempt n of 5)" | a stream that was playing broke or went silent for 15 seconds plus the network buffer you chose. The count starts over only after two minutes of steady playback |
| "Reconnecting in … (attempt 1 of 1)" | the stream did not open; it is tried once more |
| "… is protected (DRM)" and a lock in the list | the channel is encrypted. It plays only with a license your provider gives you, entered under **More options**, **Protected channels** in the playlist's settings. Otherwise use the broadcaster's website or app. |
| "Can't play this stream." | the stream arrived, but could not be played. Try turning hardware decoding off in Settings |
| A black picture and no lock | the channel may be encrypted without the playlist saying so |
| "That address is not a supported stream or file." | the address uses a protocol QuackTV does not accept |

## Picture or sound

- To see what is happening, click the options button (the sliders) and turn on **Stream information**. It shows dropped and late frames and the audio/video offset.
- Stutter or a black picture: set **Settings**, **Hardware decoding** to "Off". If that helps, try another decoding method or another graphics card.
- Frequent buffering: raise the network buffer to 5 or 10 seconds.
- No sound: check the mute button, then **Settings**, **Audio output**.
- Wrong shape: open the options button (the sliders) and choose **Picture**.

## Playlist or guide

| Message | Meaning |
|---|---|
| "This is a web page, not a playlist." | the address returns an error or login page |
| "The server refused the login. Check the username and password." | the Xtream provider did not accept the account |
| "This account has expired." | renew it with your provider, then refresh |
| "This server does not answer like an Xtream server." | check the server address; if you have an M3U link, add it as one |
| "This is a single stream, not a channel list." | paste it into the address box instead |
| "… unsafe addresses skipped" | some entries used protocols or paths a playlist may not use |
| "This XZ guide needs more than 64 MB of memory to unpack." | use the `.gz` or plain XML address |
| "The guide has an error: only the part before it was read." | the guide file is damaged. QuackTV uses the good part and downloads the whole file again next time |
| "Could not update: Films" (or Series) | the Xtream server did not send that list. Live TV is updated, and the old films or series stay |
| "The guide has no programmes for the coming days." | the guide is out of date; the old one is kept |
| Few channels have a guide | the guide may not cover them. Right-click a channel and choose **Choose guide channel**. |
| Times are off by whole hours | the playlist sets a wrong `tvg-shift`, or the guide has no time zones (its times are then read as UTC) |
| A channel is in the wrong tab, or changed tab after an update | QuackTV follows what the playlist says (`tvg-type`), then the address. Right-click the channel and move it to Live TV, Films & series or Radio |

## Adding a playlist from the phone

The page opens only on the home network address shown under the code. If the phone cannot open it, check that both are on the same network and that Windows Firewall lets QuackTV through.

## Starting over

Close QuackTV and rename or delete its data folder. [Configuration](CONFIGURATION.md) says where that is.
