#!/usr/bin/env bash
# CAVS Mesh's native library for the three benchmark targets, built from a cavs-mesh
# checkout with the flags of its scripts/build-sdk.sh (mesh-ffi, the native engine on the
# CPU and on the GPU through wgpu), into $IAG_DATA/ours/mesh-sdk/ (never into git):
#
#   include/cavs_mesh.h
#   android-arm64/libmesh_ffi.so          (+ JNI entry points, unused here)
#   darwin-aarch64/libmesh_ffi.dylib
#   ios-simulator-arm64/libmesh_ffi.a     + link.txt (system libraries it needs)
#   COMMIT                                commit built, clean or dirty
#
# CAVS_MESH_DIR: the checkout (default: a detached worktree of cavs-mesh at origin/main,
# /Volumes/Data/repository/bitlakelab/cavs/cavs-mesh-bench). It is only read and built in.
# A build of the same commit is reused; FORCE=1 rebuilds.
set -euo pipefail
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
MESH="${CAVS_MESH_DIR:-/Volumes/Data/repository/bitlakelab/cavs/cavs-mesh-bench}"
OUT="$IAG_DATA/ours/mesh-sdk"
export PATH="$HOME/.cargo/bin:$PATH" RUSTUP_TOOLCHAIN="${RUSTUP_TOOLCHAIN:-stable}"
export IPHONEOS_DEPLOYMENT_TARGET=15.0 MACOSX_DEPLOYMENT_TARGET=13.0

commit="$(git -C "$MESH" rev-parse HEAD)"
state="$(git -C "$MESH" diff --quiet HEAD -- && echo clean || echo dirty)"
if [ "${FORCE:-0}" != 1 ] && [ "$(head -1 "$OUT/COMMIT" 2>/dev/null)" = "$commit" ] \
   && [ -f "$OUT/android-arm64/libmesh_ffi.so" ] && [ -f "$OUT/darwin-aarch64/libmesh_ffi.dylib" ] \
   && [ -f "$OUT/ios-simulator-arm64/libmesh_ffi.a" ]; then
  echo "ok   mesh-sdk at cavs-mesh ${commit:0:9} (built before)"
  exit 0
fi

cd "$MESH"
mkdir -p "$OUT"/{include,android-arm64,darwin-aarch64,ios-simulator-arm64}
# No COMMIT while the libraries are being replaced: harness/build.sh refuses to link a
# half-built set.
rm -f "$OUT/COMMIT"
cp crates/mesh-ffi/include/cavs_mesh.h "$OUT/include/"

echo "build cavs-mesh ${commit:0:9}: android arm64"
( . scripts/env-android.sh
  cargo build -q -p mesh-ffi --features jni,native-gpu --release --target aarch64-linux-android
  cp target/aarch64-linux-android/release/libmesh_ffi.so "$OUT/android-arm64/"
  "$BIN/llvm-strip" --strip-debug "$OUT/android-arm64/libmesh_ffi.so" )

echo "build cavs-mesh ${commit:0:9}: macOS arm64"
cargo build -q -p mesh-ffi --features jni,native-gpu --release --target aarch64-apple-darwin
cp target/aarch64-apple-darwin/release/libmesh_ffi.dylib "$OUT/darwin-aarch64/"
install_name_tool -id @rpath/libmesh_ffi.dylib "$OUT/darwin-aarch64/libmesh_ffi.dylib"

echo "build cavs-mesh ${commit:0:9}: iOS simulator arm64"
log="$(mktemp)"
touch crates/mesh-ffi/src/lib.rs
cargo rustc -q -p mesh-ffi --features native-gpu --release --target aarch64-apple-ios-sim \
  --crate-type staticlib -- --print native-static-libs 2> "$log" || { cat "$log" >&2; exit 1; }
grep 'native-static-libs:' "$log" | tail -1 | sed 's/.*native-static-libs: //' > "$OUT/ios-simulator-arm64/link.txt"
rm -f "$log"
cp target/aarch64-apple-ios-sim/release/libmesh_ffi.a "$OUT/ios-simulator-arm64/"

printf '%s\n%s\n' "$commit" "$state" > "$OUT/COMMIT"
echo "ok   mesh-sdk at cavs-mesh ${commit:0:9} ($state) in $OUT"
