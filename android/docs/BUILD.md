# Building and installing

Run the commands on this page from the `android` folder.

Device tests also need the fake Xtream server: `python ../tools/fake_xtream.py --port 8795`, with `adb reverse tcp:8795 tcp:8795`.

## Tools

You need Android Studio (the build uses its bundled Java), SDK Platform 37.2, build-tools 36 and platform-tools. Point `JAVA_HOME` at
`C:\Program Files\Android\Android Studio\jbr` and create `local.properties` with `sdk.dir=...` if Android Studio has not created it.

## Build

```
./gradlew check                 # unit tests and lint
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/
./gradlew :app:assembleRelease  # one APK per CPU type plus a universal one
./gradlew :app:bundleRelease    # .aab for Google Play (run it on its own, not together with assemble)
```

NextLib, which holds FFmpeg and the other native decoder libraries, is committed as a built file in `app/libs`, so a normal
build does not rebuild it. To rebuild it, run `tools/build-nextlib.sh` in an Ubuntu 24.04 container; the top of the script has
the commands. If you change the version of Media3, NextLib or one of those libraries, also update the script, the file in
`app/libs` and its name in `app/build.gradle.kts`, `tools/engine-sources.sh` and `THIRD-PARTY-NOTICES.md`.

## Signing a release

Make a key once and keep it somewhere safe outside the repository. If you lose it, you cannot update existing installs.

```
keytool -genkeypair -v -keystore C:\keys\quacktv.jks -alias quacktv -keyalg RSA -keysize 4096 -validity 10000
```

Then create `keystore.properties` in the `android` folder (git ignores it):

```
storeFile=C:/keys/quacktv.jks
storePassword=...
keyAlias=quacktv
keyPassword=...
```

Without that file, release APKs are built unsigned and will not install.

## Version

`versionName` is set in `app/build.gradle.kts`; `versionCode` is 1000 plus the git commit count.
A release build stops if that is below 1011, which happens in a shallow clone or without git.

## Install on a TV box, phone or tablet

1. Enable Developer options (tap the build number 7 times) and USB or wireless debugging.
2. `adb connect <ip>:<port>` (wireless debugging may ask for `adb pair` first).
3. `adb install app-arm64-v8a-release.apk` (for older boxes, `armeabi-v7a`; if unsure, `universal`).

TV boxes also accept the APK through "Send files to TV" or a downloader app.

## Tests on a device or emulator

```
python tools/make-fixtures.py                 # emulator
.\tools\test-streams.ps1                      # keep running
adb reverse tcp:8780 tcp:8780
./gradlew :app:connectedDebugAndroidTest
adb logcat -d -s MATRIX:I TIMING:I            # codec matrix and timings
```

For a real device, generate the fixtures with `--host <PC address>:8780`, start the streams with
`-Bind 0.0.0.0 -Udp 239.1.1.1:1234 -Rtp 239.1.1.2:5000`, allow TCP 8780 through the firewall, and pass
`-Pandroid.testInstrumentationRunnerArguments.host=<PC address>:8780`.

Note that `connectedDebugAndroidTest` uninstalls the debug app afterwards.

## Google Play, if wanted later

The target API (36), the TV banner and the leanback launcher entry are in place. Still needed: a privacy policy ("no data collected"),
a store listing that says the app contains no content, TV screenshots, and the source offer the GPL requires.
