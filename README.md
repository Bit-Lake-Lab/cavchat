# CavChat

On-device AI for Android, iOS and desktop, with the features of Google AI Edge Gallery, built
on BitLake Lab's stack: models stored and delivered by CAVS DB, run by the CAVS Mesh runtime,
reached through the cavs-kmp SDK. Everything runs on the device: conversations, models and
inference never leave it. (The app was called IA Gallery until December 2026.)

Status: in development. The plan, the feature map and the comparison method are in
[docs/PLAN.md](docs/PLAN.md); how the app is put together is in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md); how it compares with Google's stack is in
[docs/COMPARISON.md](docs/COMPARISON.md).

## Interface

Chat is the home screen. A sidebar (a drawer on phones) holds new chat, search, the chat history
grouped by date with pin, rename and delete, the tools, Models and Settings; the top bar picks the
model. Answers render Markdown (code with a copy button, tables, lists) with copy, regenerate,
read aloud and stats under each one. On a physical keyboard Enter sends and Shift+Enter adds a
line; Cmd/Ctrl+N starts a chat, Cmd/Ctrl+K searches chats, Esc stops an answer. Screenshots of
the current interface are the `00-ui-*` files in [docs/screenshots](docs/screenshots).

## Features

| feature | state |
|---|---|
| Model manager | catalog from the CAVS DB server, download with progress, licences, per-model settings |
| AI Chat | streaming, stop, multi-turn sessions, history (search, pin, rename), regenerate, edit and resend, thinking, stats |
| Prompt Lab | Gallery's templates, one-turn runs, history |
| Ask Image, Audio Scribe | photos, camera, files, microphone; gated on what the runtime runs |
| Mobile Actions | FunctionGemma's calls done by the platform: flashlight, contact, email, calendar event, map, Wi-Fi settings |
| Tiny Garden | Gallery's garden game in Compose, played by FunctionGemma's calls or by hand |
| Agent Skills | Gallery's eight skills, tool loop (`load_skill`, `run_js`, `run_intent`), skills from a URL; scripts in a web view on Android and iOS |
| Instant Media Search | photos embedded once with EmbeddingGemma 2 and kept on the device; ranked by a text query |
| Video Moment Finder | a still a second from a video, embedded; a text query finds the moments |
| Decision Lab | choice, yes/no and score schemas decided by embeddings alone, no token generated |
| Biosafety Docs | retrieval over bundled biosafety documents (and added text files) with EmbeddingGemma, answered by a chat model citing the passages |
| Scrapbook | Magic touch (the interactive segmenter) cuts an object out of a photo where it is tapped or brushed (include, exclude, lasso); the cutouts are arranged on a page |
| Voice | Dictation into every chat and read-aloud of answers: the platform's engines (Android's recognizer and TextToSpeech, iOS's Speech framework and AVSpeechSynthesizer, macOS `say`) or the catalog's speech models: Parakeet TDT for dictation; Kokoro, Pocket TTS (seven languages) and Phonon for reading aloud |
| XR Language Teacher | not built: Gallery's runs on Android XR headsets, a target this app does not have (its tile says so) |
| CavCode | the account's computers running [CavCode](https://cavchat.bitlakelab.com) with remote on: their projects and sessions, followed live and steered from this device (prompts, permissions, questions, stop); end-to-end encrypted: [CavCode](#cavcode) |
| Benchmark | Gallery's screen (accelerator, prefill and decode tokens, runs; prefill and decode speed, time to first token, load time), scriptable on every platform with JSON results: [docs/BENCHMARK.md](docs/BENCHMARK.md) |

## Layout

| path | what |
|---|---|
| `composeApp/` | the Compose Multiplatform app: `commonMain` (all features), `androidMain`, `iosMain`, `desktopMain` (thin platform code) |
| `composeApp/src/sdkShim/` | the SDK's types without a runtime, compiled in when `cavchat.sdk=shim` |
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
xcrun simctl install <udid> build/ios/Build/Products/Debug-iphonesimulator/CavChat.app
xcrun simctl launch <udid> com.bitlakelab.cavchat
```

The desktop app keeps its data in `~/Library/Application Support/CavChat` (macOS),
`%APPDATA%\CavChat` (Windows) or `~/.local/share/cavchat` (Linux), or in `CAVCHAT_DATA_DIR`
(`IAG_DATA_DIR`, the former name, still works). On the first start, a folder left there by
IA Gallery is renamed to CavChat's (one rename on the same volume, nothing copied); if that
fails, the old folder stays in use.

Desktop screens can be rendered without a window:
`CAVCHAT_DATA_DIR=/tmp/cavchat ./gradlew :composeApp:snapshot --args="/tmp/shots 1100x820 home settings"`
(`--open=<conversation id>` opens a saved chat; below 1260 px wide, 840 dp at the tool's density of 1.5, it renders the phone layout).
With launch options and `--wait=<seconds>` it runs a feature first, with the real runtime:

```sh
CAVCHAT_DATA_DIR=/tmp/cavchat ./gradlew :composeApp:snapshot --args="/tmp/shots 1100x820 task:llm_chat:gemma-3-1b-it \
  --cavchat-download=1 --cavchat-accept-license=1 '--cavchat-prompt=Explain how a rainbow forms.' --wait=120"
```

### Launch options

Scripts open a screen, send a prompt and pick the engine without touching the UI. The keys are
the same everywhere:

| key | value |
|---|---|
| `route` | `home` (AI Chat), `explore` (all tools), `settings`, `models[:<task>]`, `info:<model>`, `task:<task>[:<model>]`, `benchmark[:<model>]`, `cavcode[:<host>[:<session>]]` |
| `prompt` | sent once to the chat-shaped screen `route` opens, when its model is ready; for Instant Media Search, Video Moment Finder and Decision Lab it is the query or input, for Biosafety Docs the question |
| `download` | `1`: download the model of that screen first |
| `accept-license` | `1`: whoever runs the script accepts the licence of that model (Gemma's terms); without it a model that asks for acceptance is not downloaded |
| `engine` | `mesh` or `demo` (kept in the settings) |
| `source` | the CAVS DB server URL (kept in the settings) |
| `token`, `token-file` | the server's bearer token, or a file on this machine holding it (kept in the settings) |
| `catalog` | a catalog URL, or a file path on this machine (desktop, iOS simulator), loaded at start; `download` waits for it |
| `attach` | files on this machine (desktop, iOS simulator) attached to the launch prompt, comma-separated: images, or audio; Instant Media Search adds the photos and Video Moment Finder the video |
| `points`, `cutout` | Scrapbook: with `attach=<photo>`, taps at `x,y[;x,y]` (0..1 from the top left), and `cutout=1` puts the result on the page |
| `dictate` | a WAV on this machine fed to the chat's dictation button instead of the microphone, once (with `download=1` the speech model is fetched if missing) |
| `account-api`, `account-web` | the account's API and web base URLs instead of CavChat's (desktop; debug builds on Android and iOS): see [Account](#account-optional) |
| `account-test-token` | a Firebase custom token to sign in with instead of Google or Apple, for test runs (desktop; debug builds on Android and iOS); minting one takes the project's service account |
| `bench-*` | the Benchmark screen's run: `bench-run=1` starts it, `bench-exit=1` closes the app when the result is written; all keys in [docs/BENCHMARK.md](docs/BENCHMARK.md) |

```sh
# desktop
./gradlew :composeApp:run --args="--cavchat-route=task:llm_chat --cavchat-prompt='Hello'"
# iOS simulator
xcrun simctl launch <udid> com.bitlakelab.cavchat --cavchat-route=task:llm_chat:smollm2-135m-instruct --cavchat-download=1 --cavchat-prompt="Hello"
# Android: intent extras, or a deep link
adb -s <device> shell "am start -n com.bitlakelab.cavchat/.MainActivity --es cavchat-route task:llm_chat --es cavchat-prompt 'Hello'"
adb -s <device> shell "am start -a android.intent.action.VIEW -d 'cavchat://open?route=settings'"
```

### SDK modes

`gradle.properties` `cavchat.sdk` says where the cavs-kmp SDK comes from (override with `-Pcavchat.sdk=…`).
The default is `maven`: `com.bitlakelab.cavs:mesh:0.1.7` and `:models:0.1.7` (CAVS Mesh
838b588: Gemma 4 with its vision and audio towers, the vision tower on the GPU, Metal weights
read from the model files rather than copied, Android GPUs whose faults no longer bring the
app down (a Pixel 10 Pro's PowerVR runs Gemma 4), Gemma 3n text,
speech to text (Parakeet), text to speech (Kokoro, Pocket TTS, Phonon), Magic touch, media
embeddings (EmbeddingGemma 2), and a pulled model kept on the device once), with the CAVS Mesh runtime's binaries inside (Android `.so` in the AAR, desktop library in the jar, iOS static
library in the klib).

| mode | SDK | engine at run time |
|---|---|---|
| `shim` | the API types compiled into the app (`composeApp/src/sdkShim`) | demo engine only |
| `composite` | built from source: `includeBuild(cavchat.sdk.path)`, default `../cavs/cavs-kmp` | CAVS Mesh |
| `maven` | `com.bitlakelab.cavs:*:<cavchat.sdk.version>` from mavenLocal or GitHub Packages | CAVS Mesh |

GitHub Packages needs `gpr.user` / `gpr.key` in `~/.gradle/gradle.properties` (a token with
`read:packages`), or `GITHUB_ACTOR` / `GITHUB_TOKEN`.

### Model source

Models come from a CAVS DB server (`cavsdb serve`). Defaults: `http://10.0.2.2:8787` on the
Android emulator (the host's loopback), `http://127.0.0.1:8787` on the iOS simulator and the
desktop. Change it in Settings, with a token when the server asks for one. The catalog refreshes
from the source, where it is the object `catalog.json` in namespace `files`
(`<source>/v1/objects/data?ns=files&key=catalog.json`), unless a catalog URL is set.

## Account (optional)

The app needs no account and works the same signed out and offline: nothing in it reaches the
network for an account until the user signs in. Signing in (Settings → Account → "Continue with
Google" or "Continue with Apple") lets
[cavchat.bitlakelab.com/account](https://cavchat.bitlakelab.com/account) list the devices and
sessions where the user has the app; conversations, models and inference stay on the device.

Signing in is [KMPAuth](https://github.com/mirzemehdi/KMPAuth) (Apache-2.0) with its Firebase
backend, on project `cavchat-2a2ed`:

| | Google | Apple |
| --- | --- | --- |
| Android | Credential Manager (the system's account picker) | Firebase's web flow (a Custom Tab) |
| iOS | Google Sign-In's sheet | Sign in with Apple (native) |
| Desktop | Firebase's page in the browser, from a page on `localhost` | the same, for `apple.com` |

Android and iOS use the Firebase SDKs (`composeApp/google-services.json`,
`iosApp/iosApp/GoogleService-Info.plist`); the desktop uses Firebase's REST API with the web
app's public config. Once the provider is done the app opens this device's session as the web
does, `POST /v1/sessions` with the Firebase ID token (`client` = the platform, `product` =
`cavchat`, the device object), and keeps only that session and who it is. Every API call carries
an ID token from KMPAuth, `X-CavChat-Session`, `X-CavChat-Client` and `X-CavChat-Version`; the
session's heartbeat goes on start and on return to the foreground, at most every ten minutes. A
session ended on the web, "sign out everywhere" or a Firebase user that is gone sign the device
out with a notice; "Sign out" ends the session on the server when it can, then signs out of
Firebase. The code is in `composeApp/src/commonMain/kotlin/com/bitlakelab/cavchat/account` and
`ui/account`.

Where things are kept: the session in the Android Keystore (an AES-GCM key that never leaves
it, the file out of backups), the iOS Keychain (this device only, after first unlock) and, on
the desktop, `account.json` in the data folder (mode 600). The Firebase tokens are the SDKs' on
Android and iOS. On the desktop KMPAuth keeps them in `~/.kmpauth/firebase-session-<key>.json`;
it does not let the app choose that place, so the app makes the folder its owner's alone (mode
700, files 600, an owner-only ACL on Windows) before KMPAuth writes there. iOS simulator builds
made with `CODE_SIGNING_ALLOWED=NO` have no Keychain; sign them ad hoc
(`CODE_SIGN_IDENTITY=- CODE_SIGN_STYLE=Manual DEVELOPMENT_TEAM=`).

An earlier version signed in through CavChat Cloud's device link and kept its own tokens: on its
first start this one ends that session and asks to sign in again.

Setting up, per platform:

- **Android**: Google needs the SHA-1 of the signing certificate on the Firebase Android app
  (the debug key of the machine that made `google-services.json` is there; add the release and
  Play App Signing ones, then download the file again). Credential Manager needs Google Play
  services: an emulator needs a "Google Play" system image with an account on it.
- **iOS**: Firebase and Google Sign-In come through Swift Package Manager, from KMPAuth's own
  declarations (Kotlin's SwiftPM import): `iosApp/KotlinMultiplatformLinkedPackage` is the
  package Gradle writes and the Xcode project links. After a change to KMPAuth or GitLive
  versions run `XCODEPROJ_PATH=$PWD/iosApp/iosApp.xcodeproj ./gradlew :composeApp:integrateLinkagePackage`.
  `Info.plist` has the iOS client (`GIDClientID`, its reversed id as a URL scheme) and the web
  client (`GIDServerClientID`); `iOSApp.swift` calls `FirebaseApp.configure()` and hands the
  URL back to Google Sign-In. Apple needs the Sign in with Apple capability on the App ID
  (the entitlement is in `iosApp.entitlements`) and the Apple provider set up in Firebase.
- **Desktop**: the packaged app includes `jdk.httpserver` (the sign-in page's local server).
  Apple through Firebase's page needs the provider's Services ID, key and return URL
  (`https://cavchat-2a2ed.firebaseapp.com/__/auth/handler`) in Firebase.

The tests stand in for Google and Apple with a Firebase custom token (`CustomTokenSession`)
against `MockCloudServer`, an in-memory API and Firebase; a test run of the app does the same
with the launch option `account-test-token`.

## CavCode

[CavCode](https://cavchat.bitlakelab.com) is the coding agent that runs on your computer with
local models (a fork of [opencode](https://opencode.ai)). With remote on, it registers the
computer with the account, and the CavCode screen here (signed in with the same account) lists
those computers, their projects and sessions, and follows a session live: messages, tool runs,
permission requests and questions, with new prompts, answers and stop sent back. The app talks to
CavCode through CavChat Cloud's relay with end-to-end encryption (ECDH P-256, HKDF-SHA256 and
AES-256-GCM, the computer's key pinned from the account's host list; a host's fingerprint is in
its details), so the relay sees neither code nor conversation. The contract is
`docs/CAVCODE.md` of cavchat-cloud and `docs/remote-api.md` of CavCode; the code is in
`composeApp/src/commonMain/kotlin/com/bitlakelab/cavchat/cavcode` and `ui/cavcode`.

Tests: the encryption against the shared vectors (`src/remoteVectorsTest`, also run on an
Android device as an instrumented test), the tunnel, the connection and the session's state
against a fake CavCode on an in-memory relay, and the screens in the app shell (`CavCodeUiTest`).
`./gradlew :composeApp:fakeCavCodeHost` runs that fake CavCode on the real relay with a throwaway
user, to try the screens on any platform (see `LiveFakeHost.kt`).

## Licences

Code and assets ported from Google AI Edge Gallery are Apache-2.0; see [NOTICE](NOTICE).
