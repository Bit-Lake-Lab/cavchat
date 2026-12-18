#!/usr/bin/env bash
# Download Google's official binaries used on the Google side of the comparison into
# $IAG_DATA/google/ (never into git):
#   - AI Edge Gallery 1.0.25 generic APK (github.com/google-ai-edge/gallery releases);
#   - LiteRT-LM v0.21.0 (the version Gallery 1.0.25 links): the C API package (prebuilt
#     liblitert-lm for android_arm64 and macos_arm64 + headers) and the iOS xcframework;
#   - AI Edge Gallery for macOS 0.1.0 (dmg).
# Everything is pinned by sha256 (recorded on the first download, 2026-12-17).
set -euo pipefail

IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
G="$IAG_DATA/google"
LRT="$G/litert-lm/v0.21.0"
mkdir -p "$G" "$LRT"

sha_ok() { [ -f "$1" ] && [ "$(shasum -a 256 "$1" | cut -d' ' -f1)" = "$2" ]; }

fetch_gh() { # repo tag asset dir sha
  local repo=$1 tag=$2 asset=$3 dir=$4 sha=$5
  if sha_ok "$dir/$asset" "$sha"; then echo "ok   $asset"; return; fi
  echo "get  $repo@$tag $asset"
  gh release download "$tag" -R "$repo" -p "$asset" -D "$dir" --clobber
  sha_ok "$dir/$asset" "$sha" || { echo "sha256 mismatch: $dir/$asset" >&2; exit 1; }
}

fetch_gh google-ai-edge/gallery 1.0.25 ai_edge_gallery_app.apk "$G" \
  3973d6abc44396e7c629fee2300a7e7c0a69e9a21818be5cc805160e20823b6a
fetch_gh google-ai-edge/LiteRT-LM v0.21.0 litert_lm_c_api-1.2.0.zip "$LRT" \
  798d425d570e70a2d505e64e22658cd7791cbc449259e2b40b15c0268faf03b7
fetch_gh google-ai-edge/LiteRT-LM v0.21.0 CLiteRTLM.xcframework.zip "$LRT" \
  1bc82b9f478bd4dff4435adf8c23ebf499aa1891c44240a79476b916c7fa5ec5

# Unpack (idempotent).
if [ ! -f "$LRT/c_api/include/engine.h" ]; then
  mkdir -p "$LRT/c_api"
  (cd "$LRT/c_api" && unzip -q -o ../litert_lm_c_api-1.2.0.zip 'include/*' 'lib/android_arm64/*' 'lib/macos_arm64/*' LICENSE)
fi
if [ ! -d "$LRT/ios/CLiteRTLM.xcframework" ]; then
  mkdir -p "$LRT/ios"
  (cd "$LRT/ios" && unzip -q -o ../CLiteRTLM.xcframework.zip)
fi

if [ "${WITH_MAC_GALLERY:-0}" = 1 ]; then
  dmg="$G/GoogleAIEdgeGallery-0.1.0.dmg"
  if [ ! -f "$dmg" ]; then
    echo "get  GoogleAIEdgeGallery-0.1.0.dmg"
    curl -fL --retry 5 -C - -o "$dmg.part" \
      https://dl.google.com/google-ai-edge-gallery/macos/dmg/GoogleAIEdgeGallery-0.1.0.dmg
    mv "$dmg.part" "$dmg"
  fi
  echo "ok   GoogleAIEdgeGallery-0.1.0.dmg ($(shasum -a 256 "$dmg" | cut -d' ' -f1))"
fi
