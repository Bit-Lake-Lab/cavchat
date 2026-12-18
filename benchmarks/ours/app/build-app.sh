#!/usr/bin/env bash
# Builds IA Gallery from this repository (the app the benchmarks sit in) and installs it
# where the app-level benchmark runs: the debug APK on emulator-5554, the debug simulator
# app on iag-iPhone, and the desktop app's classes for macOS. The release APK is built
# too, unsigned, only to measure its size.
#
#   benchmarks/ours/app/build-app.sh [android] [iossim] [macos]     (default: all three)
#
# Installing replaces whatever build of the app is on the device (`adb install -r`,
# `simctl install`); the app's data stays. Uses the SDK mode of gradle.properties (maven:
# the published cavs-kmp, with CAVS Mesh inside).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../../.." && pwd)"
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
SERIAL="${ANDROID_SERIAL:-emulator-5554}"
SIM="${IAG_SIM_UDID:-A72E8643-60BE-4FA1-B9F0-C88C9B6551A5}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
targets=("$@")
[ ${#targets[@]} -gt 0 ] || targets=(android iossim macos)
cd "$REPO"

for t in "${targets[@]}"; do
  case "$t" in
    android)
      ./gradlew -q :composeApp:assembleDebug :composeApp:assembleRelease
      "$ADB" -s "$SERIAL" install -r composeApp/build/outputs/apk/debug/composeApp-debug.apk >/dev/null
      echo "ok   IA Gallery debug installed on $SERIAL"
      ;;
    iossim)
      xcodebuild -quiet -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
        -destination "id=$SIM" -derivedDataPath build/ios CODE_SIGNING_ALLOWED=NO build
      xcrun simctl install "$SIM" build/ios/Build/Products/Debug-iphonesimulator/IAGallery.app
      echo "ok   IA Gallery debug installed on the simulator $SIM"
      ;;
    macos)
      # The benchmark runs the desktop app through `:composeApp:run`: createDistributable
      # does not package on macOS while the app's version is 0.x (jpackage refuses it).
      ./gradlew -q :composeApp:desktopJar
      echo "ok   IA Gallery desktop classes built (run with :composeApp:run)"
      ;;
    *) echo "unknown target $t" >&2; exit 2 ;;
  esac
done
