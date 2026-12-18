#!/usr/bin/env bash
# Build litert_bench against Google's prebuilt LiteRT-LM v0.21.0 (C API 1.2.0) for
#   android  -> $IAG_DATA/google/bin/android/{litert_bench,liblitert-lm.so,libhwcap_mask.so}
#   macos    -> $IAG_DATA/google/bin/macos/{litert_bench,liblitert-lm.so}
#   iossim   -> $IAG_DATA/google/bin/iossim/{litert_bench,Frameworks/CLiteRTLM.framework}
# Usage: build.sh [android] [macos] [iossim]   (default: all three)
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
LRT="$IAG_DATA/google/litert-lm/v0.21.0"
OUT="${IAG_BIN:-$IAG_DATA/google/bin}"
SRC="$HERE/litert_bench.c"
[ -f "$LRT/c_api/include/engine.h" ] || { echo "run benchmarks/google/fetch-google.sh first" >&2; exit 1; }

targets=("$@")
[ ${#targets[@]} -eq 0 ] && targets=(android macos iossim)

for t in "${targets[@]}"; do
  case "$t" in
    android)
      NDK="${ANDROID_NDK_HOME:-$(ls -d "$HOME"/Library/Android/sdk/ndk/* | sort -V | tail -1)}"
      CC="$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android31-clang"
      mkdir -p "$OUT/android"
      install -m 0644 "$LRT/c_api/lib/android_arm64/liblitert-lm.so" "$OUT/android/liblitert-lm.so"
      "$CC" -O2 -Wall -Wno-unused-function -I "$LRT/c_api/include" "$SRC" \
        -L "$OUT/android" -llitert-lm -o "$OUT/android/litert_bench"
      "$CC" -O2 -Wall -shared -fPIC "$HERE/hwcap_mask.c" -ldl -o "$OUT/android/libhwcap_mask.so"
      echo "built $OUT/android/litert_bench"
      ;;
    macos)
      mkdir -p "$OUT/macos"
      # The dylib's install name is @rpath/liblitert-lm.so.
      install -m 0755 "$LRT/c_api/lib/macos_arm64/liblitert-lm.dylib" "$OUT/macos/liblitert-lm.so"
      xcrun clang -O2 -Wall -arch arm64 -mmacosx-version-min=13.0 -I "$LRT/c_api/include" "$SRC" \
        "$OUT/macos/liblitert-lm.so" -Wl,-rpath,@executable_path -o "$OUT/macos/litert_bench"
      echo "built $OUT/macos/litert_bench"
      ;;
    iossim)
      FW="$LRT/ios/CLiteRTLM.xcframework/ios-arm64-simulator"
      mkdir -p "$OUT/iossim/Frameworks"
      rm -rf "$OUT/iossim/Frameworks/CLiteRTLM.framework"
      cp -R "$FW/CLiteRTLM.framework" "$OUT/iossim/Frameworks/"
      xcrun -sdk iphonesimulator clang -O2 -Wall -target arm64-apple-ios17.0-simulator \
        -I "$FW/CLiteRTLM.framework/Headers" "$SRC" \
        -F "$OUT/iossim/Frameworks" -framework CLiteRTLM \
        -Wl,-rpath,@executable_path/Frameworks -o "$OUT/iossim/litert_bench"
      codesign -f -s - "$OUT/iossim/Frameworks/CLiteRTLM.framework" >/dev/null 2>&1 || true
      codesign -f -s - "$OUT/iossim/litert_bench"
      echo "built $OUT/iossim/litert_bench"
      ;;
    *) echo "unknown target $t" >&2; exit 2 ;;
  esac
done
