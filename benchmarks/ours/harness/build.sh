#!/usr/bin/env bash
# Builds mesh_bench against CAVS Mesh's C ABI (from ours/fetch-natives.sh):
#   android  -> $IAG_DATA/ours/bin/android/{mesh_bench,libmesh_ffi.so}
#   macos    -> $IAG_DATA/ours/bin/macos/{mesh_bench,libmesh_ffi.dylib}
#   iossim   -> $IAG_DATA/ours/bin/iossim/mesh_bench   (the static library linked in)
# Usage: build.sh [android] [macos] [iossim]   (all three by default)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
SDK="${MESH_SDK:-$IAG_DATA/ours/mesh-sdk}"
OUT="${IAG_BIN_OURS:-$IAG_DATA/ours/bin}"
SRC="$HERE/mesh_bench.c"
[ -f "$SDK/COMMIT" ] || { echo "no complete library set in $SDK: run benchmarks/ours/fetch-natives.sh" >&2; exit 1; }
CFLAGS=(-O2 -Wall -Wextra -Wno-unused-parameter -Wno-unused-function -I "$SDK/include")
targets=("$@")
[ ${#targets[@]} -eq 0 ] && targets=(android macos iossim)

for t in "${targets[@]}"; do
  mkdir -p "$OUT/$t"
  case "$t" in
    android)
      NDK="${ANDROID_NDK_HOME:-$(ls -d "$HOME"/Library/Android/sdk/ndk/* | sort -V | tail -1)}"
      CC="$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android31-clang"
      install -m 0644 "$SDK/android-arm64/libmesh_ffi.so" "$OUT/android/libmesh_ffi.so"
      "$CC" "${CFLAGS[@]}" -o "$OUT/android/mesh_bench" "$SRC" -L "$OUT/android" -lmesh_ffi -Wl,-rpath,'$ORIGIN'
      ;;
    macos)
      install -m 0755 "$SDK/darwin-aarch64/libmesh_ffi.dylib" "$OUT/macos/libmesh_ffi.dylib"
      xcrun clang -arch arm64 -mmacosx-version-min=13.0 "${CFLAGS[@]}" -o "$OUT/macos/mesh_bench" "$SRC" \
        -L "$OUT/macos" -lmesh_ffi -Wl,-rpath,@executable_path
      ;;
    iossim)
      # The static library plus what rustc says it needs (link.txt), as the SDK links it.
      read -r -a LIBS < "$SDK/ios-simulator-arm64/link.txt"
      xcrun -sdk iphonesimulator clang -target arm64-apple-ios17.0-simulator "${CFLAGS[@]}" \
        -o "$OUT/iossim/mesh_bench" "$SRC" "$SDK/ios-simulator-arm64/libmesh_ffi.a" "${LIBS[@]}" \
        -Wl,-no_warn_duplicate_libraries
      codesign -s - -f "$OUT/iossim/mesh_bench"
      ;;
    *) echo "unknown target $t" >&2; exit 2 ;;
  esac
  echo "built $OUT/$t/mesh_bench"
done
