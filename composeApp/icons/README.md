# App icons

The CavChat icon ("Cave Spark": a chat bubble whose hollow is a small cave holding a warm
four-point spark). Three masters, 1024 px; everything else is derived from them by
`generate.sh` (ImageMagick 7 and macOS's `iconutil`).

| File | What |
|---|---|
| `cavchat-icon.png` | master: the full-bleed icon on its night-indigo background, opaque |
| `cavchat-mark.png` | master: the symbol alone on transparency (~22 % padding) |
| `cavchat-mark-mono.png` | master: the symbol as a white silhouette on transparency |
| `cavchat.icns` | macOS bundle icon (`nativeDistributions.macOS`): the icon on a rounded 824 px tile in a 1024 px canvas, the margin macOS expects |
| `cavchat.ico` | Windows installer and executable (16–256 px), the same tile |
| `cavchat-desktop.png` | Linux package icon (512 px), the same tile |
| `cavchat-play-store-512.png` | Play Store listing icon (512 px, full square: Play applies its mask) |
| `../src/desktopMain/resources/cavchat-icon.png` | window, Dock and taskbar icon at run time (`main.kt`) |
| `../src/commonMain/composeResources/drawable/app_icon.png` | the logo in the app's sidebar (128 px) |
| `../src/androidMain/res/mipmap-*/ic_launcher_foreground.png` | adaptive icon foreground: the mark at 76 % of the 108 dp canvas, inside the 66 dp safe circle |
| `../src/androidMain/res/mipmap-*/ic_launcher_monochrome.png` | adaptive icon monochrome layer (Android 13+ themed icons) |
| `../src/androidMain/res/drawable/ic_launcher_background.xml` | adaptive icon background: the gradient `#090132` → `#0A0643` |
| `../src/androidMain/res/mipmap-*/ic_launcher.png`, `ic_launcher_round.png` | legacy launchers: the icon masked to a rounded square and a circle |
| `../../iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png` | iOS `AppIcon` (1024 px, opaque) |

After changing a master:

```sh
composeApp/icons/generate.sh
```
