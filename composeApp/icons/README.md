# App icons

| File | Used by |
|---|---|
| `iagallery.svg` | the mark on a full square: Android's adaptive icon and iOS's `AppIcon` (1024 px) were drawn from it |
| `iagallery.png` | 512 px render of `iagallery.svg` |
| `iagallery-desktop.svg` | the same mark on a rounded tile with the margin macOS expects (824 px tile on 1024 px) |
| `iagallery.icns` | macOS bundle icon (`nativeDistributions.macOS`) |
| `iagallery.ico` | Windows installer and executable (16–256 px) |
| `iagallery-desktop.png` | Linux package icon (512 px) |
| `../src/desktopMain/resources/iagallery-icon.png` | window, Dock and taskbar icon at run time (`main.kt`) |

To regenerate the desktop files after changing `iagallery-desktop.svg` (ImageMagick and
macOS's `iconutil`):

```sh
cd composeApp/icons
out=$(mktemp -d); mkdir "$out/iagallery.iconset"
magick -background none -density 288 iagallery-desktop.svg -resize 1024x1024 "$out/1024.png"
for s in 16 32 128 256 512; do
  magick "$out/1024.png" -resize ${s}x${s} "$out/iagallery.iconset/icon_${s}x${s}.png"
  magick "$out/1024.png" -resize $((s*2))x$((s*2)) "$out/iagallery.iconset/icon_${s}x${s}@2x.png"
done
iconutil -c icns "$out/iagallery.iconset" -o iagallery.icns
magick "$out/1024.png" -define icon:auto-resize=256,128,64,48,32,24,16 iagallery.ico
magick "$out/1024.png" -resize 512x512 iagallery-desktop.png
magick "$out/1024.png" -resize 512x512 ../src/desktopMain/resources/iagallery-icon.png
```
