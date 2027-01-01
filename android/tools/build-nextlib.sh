#!/bin/bash
# Builds app/libs/nextlib-media3ext-*.aar: NextLib with newer native libraries than upstream pins.
# Run in a throwaway ubuntu:24.04 container with this file and your Android SDK licenses/ folder in /work:
#   docker create --name nl ubuntu:24.04 bash /work/build-nextlib.sh; docker cp work nl:/; docker start -a nl
# The .aar is left in /work.
set -euxo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq openjdk-21-jdk-headless git curl unzip xz-utils bzip2 make ninja-build nasm gperf pkg-config python3-pip python3-venv gettext autopoint >/dev/null
python3 -m venv /venv && /venv/bin/pip install -q meson && export PATH=/venv/bin:$PATH
export ANDROID_HOME=/opt/sdk
mkdir -p $ANDROID_HOME/cmdline-tools && cp -r /work/licenses $ANDROID_HOME/
curl -fsSL https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip -o /tmp/ct.zip
unzip -q /tmp/ct.zip -d $ANDROID_HOME/cmdline-tools && mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "ndk;25.2.9519653" "cmake;3.22.1" "platforms;android-36" >/dev/null
git clone -q --depth 1 -b v1.11.1-0.19.0 https://github.com/anilbeesetti/nextlib.git /src && cd /src
sed -i 's/^FFMPEG_VERSION=.*/FFMPEG_VERSION=9.0.3/; s/^FREETYPE_VERSION=.*/FREETYPE_VERSION=2.15.0/; s/^DAV1D_VERSION=.*/DAV1D_VERSION=1.6.0/; s/^MBEDTLS_VERSION=.*/MBEDTLS_VERSION=3.6.8/; s/^EXPAT_VERSION=.*/EXPAT_VERSION=2.11.0/' ffmpeg/setup.sh
sed -i 's/^androidxMedia3 = .*/androidxMedia3 = "1.11.2"/' gradle/libs.versions.toml
./gradlew --no-daemon :media3ext:assembleRelease
cp media3ext/build/outputs/aar/*release*.aar /work/nextlib-media3ext-1.11.2-0.19.0-quack.aar
cd /work && sha256sum *.aar
