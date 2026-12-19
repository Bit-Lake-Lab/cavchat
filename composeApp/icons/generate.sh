#!/usr/bin/env bash
# Derives every platform icon from the masters in this folder (see README.md).
# Needs ImageMagick 7 (`magick`) and macOS's `iconutil` (for the .icns).
#
#   composeApp/icons/generate.sh
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
app="$here/.."
res="$app/src/androidMain/res"
ios="$app/../iosApp/iosApp/Assets.xcassets/AppIcon.appiconset"
icon="$here/cavchat-icon.png"              # the app icon: full-bleed on white, opaque, 1024 px
graphite="$here/cavchat-icon-graphite.png" # the same on graphite: only the in-app logo, 1024 px
mark="$here/cavchat-mark.png"              # the symbol on transparency, 1024 px
mono="$here/cavchat-mark-mono.png"         # white silhouette on transparency, 1024 px
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT

# A shape mask of size $1: "round" (circle) or "rounded" (radius $2 % of the side).
mask() {
  local s=$1 kind=$2 r=${3:-0}
  if [ "$kind" = round ]; then
    magick -size "${s}x${s}" xc:black -fill white -draw "circle $((s / 2)),$((s / 2)) $((s / 2)),0" "$out/mask.png"
  else
    local rad=$((s * r / 100))
    magick -size "${s}x${s}" xc:black -fill white -draw "roundrectangle 0,0 $((s - 1)),$((s - 1)) $rad,$rad" "$out/mask.png"
  fi
}

# $1 icon-size, $2 shape size within it, $3 mask kind, $4 radius %, $5 output
masked() {
  local size=$1 shape=$2 kind=$3 r=$4 dest=$5
  mask "$shape" "$kind" "$r"
  magick "$icon" -resize "${shape}x${shape}" "$out/mask.png" -alpha off -compose CopyAlpha -composite -compose over \
    -background none -gravity center -extent "${size}x${size}" "$dest"
}

# --- desktop: the tile macOS expects (824 px rounded square on a 1024 px canvas) ------------
masked 1024 824 rounded 22 "$out/desktop-1024.png"
mkdir "$out/cavchat.iconset"
for s in 16 32 128 256 512; do
  magick "$out/desktop-1024.png" -resize "${s}x${s}" "$out/cavchat.iconset/icon_${s}x${s}.png"
  magick "$out/desktop-1024.png" -resize "$((s * 2))x$((s * 2))" "$out/cavchat.iconset/icon_${s}x${s}@2x.png"
done
iconutil -c icns "$out/cavchat.iconset" -o "$here/cavchat.icns"
magick "$out/desktop-1024.png" -define icon:auto-resize=256,128,64,48,32,24,16 "$here/cavchat.ico"
magick "$out/desktop-1024.png" -resize 512x512 "$here/cavchat-desktop.png"
magick "$out/desktop-1024.png" -resize 512x512 "$app/src/desktopMain/resources/cavchat-icon.png"

# --- iOS: one 1024 px icon, opaque (the system applies its mask) -----------------------------
magick "$icon" -resize 1024x1024 -background white -alpha remove -alpha off "PNG24:$ios/app-icon-1024.png"

# --- Play Store listing: 512 px, full square (Play applies its mask) -------------------------
magick "$icon" -resize 512x512 -alpha off "PNG24:$here/cavchat-play-store-512.png"

# --- in-app: the logo in the sidebar and the sign-in dialog (`AppMark`), still the graphite tile -
magick "$graphite" -resize 128x128 -alpha off "PNG24:$app/src/commonMain/composeResources/drawable/app_icon.png"

# --- Android -----------------------------------------------------------------------------------
# Adaptive icon (API 26+): foreground and monochrome are the 108 dp canvas with the mark master
# at 66 % of it, so the farthest points of the symbol (the star's tips, on the axes; the top one
# is 360 px from the centre of the 1024 px master) stay inside the 66 dp safe circle, at 25 dp; the
# background is drawable/ic_launcher_background.xml (plain white, as the icon's background).
# Legacy and round icons (launchers that ignore adaptive icons): the full icon, masked to a rounded
# square and to a circle (white with the symbol).
for d in mdpi:1 hdpi:1.5 xhdpi:2 xxhdpi:3 xxxhdpi:4; do
  name=${d%%:*}; scale=${d##*:}
  fg=$(awk "BEGIN { printf \"%d\", 108 * $scale }")
  sym=$(awk "BEGIN { printf \"%d\", 108 * $scale * 0.66 }")
  legacy=$(awk "BEGIN { printf \"%d\", 48 * $scale }")
  shape=$(awk "BEGIN { printf \"%d\", 44 * $scale }")
  dir="$res/mipmap-$name"
  mkdir -p "$dir"
  magick "$mark" -resize "${sym}x${sym}" -background none -gravity center -extent "${fg}x${fg}" "$dir/ic_launcher_foreground.png"
  magick "$mono" -resize "${sym}x${sym}" -background none -gravity center -extent "${fg}x${fg}" "$dir/ic_launcher_monochrome.png"
  masked "$legacy" "$shape" rounded 18 "$dir/ic_launcher.png"
  masked "$legacy" "$shape" round 0 "$dir/ic_launcher_round.png"
done

echo "icons regenerated"
