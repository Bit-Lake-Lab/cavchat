# IA Gallery

On-device AI for Android, iOS and desktop, with the features of Google AI Edge Gallery, built
on BitLake Lab's stack: models stored and delivered by CAVS DB, run by the CAVS Mesh runtime,
reached through the cavs-kmp SDK.

Status: in development. The plan, the feature map and the comparison method are in
[docs/PLAN.md](docs/PLAN.md); how the app is put together is in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Layout

| path | what |
|---|---|
| `composeApp/` | the Compose Multiplatform app: `commonMain` (all features), `androidMain`, `iosMain`, `desktopMain` (thin platform code) |
| `composeApp/src/sdkShim/` | the SDK's types without a runtime, compiled in when `iag.sdk=shim` |
| `composeApp/catalog/dev-catalog.json` | the catalog bundled when `models/catalog.json` is absent |
| `iosApp/` | the Xcode project that hosts the Compose framework |
| `models/` | the model catalog and the CAVS DB repository scripts (models track) |
| `benchmarks/` | the comparison with Google's stack (comparison track) |

## Build and run

Requirements: JDK 21, Android SDK (API 37.1), Xcode 27 for iOS.

```sh
./gradlew :composeApp:desktopTest            # unit tests (commonTest on the JVM)
./gradlew :composeApp:run                    # desktop
./gradlew :composeApp:installDebug           # Android (adb -s <device> ...)
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -destination 'id=<simulator udid>' -derivedDataPath build/ios CODE_SIGNING_ALLOWED=NO build
xcrun simctl install <udid> build/ios/Build/Products/Debug-iphonesimulator/IAGallery.app
xcrun simctl launch <udid> com.bitlakelab.iagallery
```

Desktop screens can be rendered without a window:
`IAG_DATA_DIR=/tmp/iag ./gradlew :composeApp:snapshot --args="/tmp/shots 1100x820 home settings"`.

### Launch options

Scripts open a screen, send a prompt and pick the engine without touching the UI. The keys are
the same everywhere:

| key | value |
|---|---|
| `route` | `home`, `settings`, `models[:<task>]`, `info:<model>`, `task:<task>[:<model>]`, `benchmark[:<model>]` |
| `prompt` | sent once to the chat-shaped screen `route` opens, when its model is ready |
| `download` | `1`: download the model of that screen first (only models that need no licence acceptance) |
| `engine` | `mesh` or `demo` (kept in the settings) |
| `source` | the CAVS DB server URL (kept in the settings) |

```sh
# desktop
./gradlew :composeApp:run --args="--iag-route=task:llm_chat --iag-prompt='Hello'"
# iOS simulator
xcrun simctl launch <udid> com.bitlakelab.iagallery --iag-route=task:llm_chat:smollm2-135m-instruct --iag-download=1 --iag-prompt="Hello"
# Android: intent extras, or a deep link
adb -s <device> shell "am start -n com.bitlakelab.iagallery/.MainActivity --es iag-route task:llm_chat --es iag-prompt 'Hello'"
adb -s <device> shell "am start -a android.intent.action.VIEW -d 'iagallery://open?route=settings'"
```

### SDK modes

`gradle.properties` `iag.sdk` says where the cavs-kmp SDK comes from (override with `-Piag.sdk=…`):

| mode | SDK | engine at run time |
|---|---|---|
| `shim` | the API types compiled into the app (`composeApp/src/sdkShim`) | demo engine only |
| `composite` | built from source: `includeBuild(iag.sdk.path)`, default `../cavs/cavs-kmp` | CAVS Mesh |
| `maven` | `com.bitlakelab.cavs:*:<iag.sdk.version>` from mavenLocal or GitHub Packages | CAVS Mesh |

GitHub Packages needs `gpr.user` / `gpr.key` in `~/.gradle/gradle.properties` (a token with
`read:packages`), or `GITHUB_ACTOR` / `GITHUB_TOKEN`.

### Model source

Models come from a CAVS DB server (`cavsdb serve`). Defaults: `http://10.0.2.2:8787` on the
Android emulator (the host's loopback), `http://127.0.0.1:8787` on the iOS simulator and the
desktop. Change it in Settings; the catalog refreshes from `<source>/catalog.json` unless a
catalog URL is set.

## Licences

Code and assets ported from Google AI Edge Gallery are Apache-2.0; see [NOTICE](NOTICE).
