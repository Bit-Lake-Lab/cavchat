# CavChat

On-device AI chat for Android, iOS and desktop, built on BitLake Lab's stack: models stored and delivered by CAVS DB, run by the CAVS Mesh runtime,
reached through the cavs-kmp SDK. Everything runs on the device: conversations, models and
inference never leave it. (The app was called IA Gallery until December 2026.)

Status: in development. The plan, the feature map and the comparison method are in
[docs/PLAN.md](docs/PLAN.md); how the app is put together is in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md); how it compares with Google's stack is in
[docs/COMPARISON.md](docs/COMPARISON.md).

## Interface

Chat is the home screen, as in the big chat apps: the chat has no separate tools (no
Prompt Lab or Ask Image beside it). On a computer a Tools section sits beside it for what is not a
chat: converting a model, and putting a tiny model on an ESP32. A sidebar (a drawer on phones) holds new chat, search, CavCode, Tools
(desktop), the chat history grouped by date with pin, rename and delete, and the account at its foot: signed out, "Sign in" opens a menu with sign in
(Google or Apple) and Settings; signed in, the user's picture (or initial) and name open a menu
with Settings, the account's devices and sign out. The model's name in the top bar opens the
model picker. Answers render Markdown (code with a copy button, tables, lists) with copy, regenerate,
read aloud and stats under each one. On a physical keyboard Enter sends and Shift+Enter adds a
line; Cmd/Ctrl+N starts a chat, Cmd/Ctrl+K searches chats, Esc stops an answer. Screenshots of
the current interface are the `00-ui-*` files in [docs/screenshots](docs/screenshots).

## Features

| feature | state |
|---|---|
| Chat | streaming, stop, multi-turn sessions, history (search, pin, rename), regenerate, edit and resend, stats. The input bar shows what the model takes: images (or a photo), videos (sent as stills, with their sound for a model that hears), a voice message or an audio file, text files for any model, a Think toggle for a model that reasons, and dictation when something can listen; answers get read-aloud when a voice is available. Attachments a newly picked model does not take are greyed and not sent |
| Models | one picker, opened from the chat's model name: search, filters by what a model does (text, images, video, audio, tools, reasoning, dictation, read aloud), favourites first, whether it fits this device, download with progress, cancel, update (with what it downloads), remove (warning when CavCode shares it), dictation and read-aloud voices; per-model settings |
| Files | Any chat model can make files: web pages, Excel, Word, PowerPoint, PDF, CSV, code. Each is a card in the answer and opens in a panel (beside the chat where there is room): pages run in a preview served by the app on this device, with no internet unless allowed; errors in a page can go back to the model with "Ask to fix"; versions, download, share, all of them as a zip. Any code block or table can be saved too. Settings › Files turns it off. |
| Skills | Settings › Skills: the built-in skills and added ones (a SKILL.md, a folder on a computer, a zip, a link), on or off, removed. A model that calls tools uses the enabled skills by itself (the tool loop); `/` in the chat, or the skills button, picks one for a message, with any model for a skill that is only instructions. Skills with scripts run on Android and iOS, and on a computer when the app runs them itself |
| Settings | account, appearance, the model new chats start with, skills, voice, storage (the models folder, shared with CavCode on a computer, and freeing the previous version's copies), about and the models' licences. The runtime is always CAVS Mesh: there is no engine to pick |
| Voice | dictation into the chat and read-aloud of answers: the platform's engines (Android's recognizer and TextToSpeech, iOS's Speech framework and AVSpeechSynthesizer, macOS `say`) or the catalog's speech models |
| CavCode | the account's computers running [CavCode](https://cavchat.bitlakelab.com) with remote on: their projects and sessions, followed live and steered from this device (prompts, permissions, questions, stop); end-to-end encrypted: [CavCode](#cavcode) |
| Tools (desktop) | a page of tools beside the chat, one card each; not on phones |
| ESP32 board | Tools › ESP32: an ESP32 on USB, drawn as it is (unplugged, connected, working, ready), and four steps with one button each: connect (found by itself; hints for a cable that only charges, a port another program holds, drivers on Windows, `dialout` on Linux), install or update CavChat's system, add a model from the ESP32 catalog the app carries (progress, resumes after a cut), try it (a story written token by token, Stop, tokens per second). The board's details (firmware, model, memory, store, Wi-Fi with its network's password hidden until asked), Wi-Fi (networks gathered over every look while the sheet is open, or a name typed by hand; the password goes to the tool's stdin), restart and erase models. Through the `cav-esp32` tool the app ships (cav-esp32 `docs/APP.md`) |
| Model converter | Tools › Model converter: a Hugging Face or MLX folder, a GGUF, a PyTorch folder, a nanoGPT `ckpt.pt` or a llama2.c `.bin` (picked or dropped) made a CAVS DB model by the `cavs-mesh` the app ships: what it is at a glance (format, size, architecture, precision), a name, the precision in plain words (same, 4-bit, 8-bit, 16-bit, or any llama.cpp type), where to keep it (a CAVS DB repository, `Documents/CavChat/Converted` by default, remembered), progress by phase with cancel, then the size before and after, where it is and the command that runs it |

The tools ported from Google AI Edge Gallery (Prompt Lab, Ask Image, Audio Scribe, Agent Skills,
Mobile Actions, Tiny Garden, Instant Media Search, Video Moment Finder, Decision Lab, Biosafety
Docs, Scrapbook, the Benchmark screen) were removed in December 2026: what they did that a chat
can do goes through the chat, and Agent Skills became the chat's skills. Conversations kept from Ask Image, Audio Scribe, Agent Skills,
Mobile Actions and Tiny Garden still show in the history and open in the chat.

## Layout

| path | what |
|---|---|
| `composeApp/` | the Compose Multiplatform app: `commonMain` (the app), `androidMain`, `iosMain`, `desktopMain` (thin platform code) |
| `composeApp/src/sdkShim/` | the SDK's types without a runtime, compiled in when `cavchat.sdk=shim` |
| `composeApp/mesh.json` | the `cavs-mesh` binary the desktop app ships, pinned per target (version, commit, API level, sha256; darwin-arm64 is a signed copy, see Desktop releases) |
| `composeApp/esp32.json` | the ESP32 tool, firmware and models Tools › ESP32 ships, pinned with sha256 (copied from the tool's dist, but for the darwin-arm64 tool: its signed copy, see Desktop releases); without it the build has no ESP32 tool |
| `composeApp/p2p.json` | the `cavchat-p2p` engine the apps ship (desktop sidecar per target, Android `.so` per ABI, iOS static library and header), pinned with sha256 |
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
A Tools route takes a scene after `@`, the tool on a stand-in stopped in that state:
`tools@home`, `tools:converter@empty|options|progress|result|error`,
`tools:esp32@noboard|busy|blank|flashing|models|installing|story|wifi` (a simulated board).
With launch options and `--wait=<seconds>` it runs the chat first, with the real runtime:

```sh
CAVCHAT_DATA_DIR=/tmp/cavchat ./gradlew :composeApp:snapshot --args="/tmp/shots 1100x820 home --cavchat-model=gemma-3-1b-it \
  --cavchat-download=1 --cavchat-accept-license=1 '--cavchat-prompt=Explain how a rainbow forms.' --wait=120"
```

### App Store builds (fastlane)

fastlane (`fastlane/`) builds, signs and uploads the iOS app. The Apple account, signing and uploads are
shared by BitLake Lab's apps and live outside this repo, in BitLake Lab's `stores` folder (its README),
with the credentials in BitLake Lab's `.env`; nothing secret is in here.

```sh
bundle config set --local path vendor/bundle && bundle install   # once per checkout
bundle exec fastlane ios build     # signed App Store .ipa in build/fastlane/ios
bundle exec fastlane ios beta      # build and upload to TestFlight
bundle exec fastlane ios release   # build and upload for an App Store version (submit:true sends it to review)
```

- The build number is the next one App Store Connect takes (or `build_number:N`); the version is
  `appVersion` in `composeApp/build.gradle.kts` (or `version:X.Y.Z`). `ios beta` and `ios release` take
  `ipa:<path>` to upload an .ipa already built instead.
- fastlane registers the App ID `com.bitlakelab.cavchat` with Sign in with Apple, makes the
  certificate and the profile when they are missing, and signs manually for the build only: the Xcode
  project keeps automatic signing for development.
- The App Store Connect API cannot turn on the **Increased Memory Limit** capability that
  `iosApp.entitlements` asks for: it is turned on once by hand, at developer.apple.com → Identifiers →
  `com.bitlakelab.cavchat`. The app record in App Store Connect (My Apps → +) is made by hand too.
- No Mac App Store build: the store only takes sandboxed apps, and the desktop app shares its model
  runtime with CavCode outside any sandbox (below).

### Desktop releases

The desktop app is downloaded from our website, one installer per platform. Compose packages for
the computer it runs on, so each installer is made on its own OS, with `-Pcavchat.mesh.dist`,
`-Pcavchat.p2p.dist` and `-Pcavchat.esp32.dist` naming folders that hold that OS's pinned files:

| Platform | Command | Installer |
| --- | --- | --- |
| macOS, Apple silicon | `scripts/release-macos.sh` | DMG signed with the Developer ID, notarized and stapled |
| Windows x64 | `.\gradlew :composeApp:packageMsi` | MSI, unsigned (there is no Windows code-signing certificate yet): SmartScreen warns before the first run; installs into Program Files with a Start menu and a desktop shortcut |
| Linux x64 | `./gradlew :composeApp:packageDeb` | .deb |

Package with a JDK 21 that is not Homebrew's (Compose refuses it for packaging; Temurin works).
The installer carries that JDK's runtime, so use its latest update.

Web pages (a chat's preview, skill cards, maps) show inside the app in the system's web engine:
WKWebView on macOS, the WebView2 runtime on Windows (part of Windows 11), and WebKitGTK on Linux when
`libwebkit2gtk-4.1-0` is installed. Without it they open in the browser. To try the engine of the
computer you are at (a window opens and is clicked by itself):

```sh
CAVCHAT_WEBVIEW_TEST=1 ./gradlew :composeApp:desktopTest --tests '*LiveTest'
```

On macOS, notarization needs every executable in the app signed with the Developer ID, the hardened
runtime and a secure timestamp. With `-Pcavchat.macos.signIdentity` (and `-Pcavchat.macos.keychain`)
the build signs the app, its Java runtime and the native libraries inside its jars, with the
runtime's exceptions in `composeApp/macos/entitlements.plist` (what the JVM needs, and the
microphone). The binaries the app checks against their pins before it runs them (cavs-mesh,
cavchat-p2p, cav-esp32) are signed before they are pinned, since signing changes their bytes: the
darwin-arm64 entries of `mesh.json`, `p2p.json` and `esp32.json` name `darwin-arm64-devid/`, a
signed copy of the dist's `darwin-arm64/` binary, which stays as published (CavCode pins those
bytes). CAVS Mesh 0.14.0 is pinned as published, unsigned: before the next macOS release, sign its
copy as below and pin that, or notarization refuses the app. The build's signing does not sign them again, and the build fails if packaging changes a
pinned binary. When an engine is bumped, sign its copy and pin the copy's file, sha256 and size:

```sh
mkdir <dist>/<commit>/darwin-arm64-devid
cp <dist>/<commit>/darwin-arm64/<binary> <dist>/<commit>/darwin-arm64-devid/
codesign --force --sign "Developer ID Application: BIT LAKE LAB LLC (PG4M46AS57)" --options runtime \
  --timestamp --identifier com.bitlakelab.cavchat.<binary> <dist>/<commit>/darwin-arm64-devid/<binary>
```

`scripts/release-macos.sh` builds the signed app, notarizes and staples it, puts it in a DMG with a
link to Applications, and signs, notarizes and staples the DMG. It takes the identity and an App
Store Connect API key from the environment (see the script). An Intel Mac release would need
`darwin-x64-devid` copies the same way.

### Desktop updates

The installed desktop app reads the public downloads manifest (`GET https://cavchat-api.bitlakelab.com/v1/downloads`,
the one the website reads) 15 s after start-up and then every 6 h. When its platform's entry is `available` with a
newer version (semver) than the app's, it shows a dialog: **Update and restart** or **Later** (hidden until the next
start-up, or for 24 h in an app left open; a newer version is offered at once). Network trouble while checking is
silent. Only release builds that run installed check (`jpackage.app-path` is set); a debug build checks only a test
manifest named by `--cavchat-update-manifest`, never ours (code in `composeApp/src/desktopMain/.../update/`).

Accepting downloads the installer into `updates/` in the app's data folder, keeps it only when its size and sha256
are the manifest's, then:

| Platform | What happens |
| --- | --- |
| macOS | The DMG is mounted out of sight (`hdiutil attach -nobrowse -readonly`), its app copied with `ditto` next to the installed bundle (`.CavChat.app.update`) and checked with `codesign --verify --deep --strict` against our bundle id and a Developer ID certificate of team `PG4M46AS57`. After the app quits, a helper swaps the two bundles (the old one comes back if the swap fails) and opens the app with `open -n`. A bundle the user can't replace (another user's, a read-only or translocated place) gets the DMG opened in Finder with an explanation instead. |
| Windows | After the app quits, a helper (PowerShell) runs `msiexec /i <msi> /passive /norestart`, which upgrades the installation in place (the fixed `upgradeUuid`); Windows asks for permission for the per-machine install. The helper starts the app again either way; a cancelled (1602) or failed install is reported by the restarted app with "Try again". |
| Linux (.deb) | The app runs `pkexec apt-get install -y <deb>` (or `pkexec dpkg -i` without apt; directly as root), the desktop asking for the password, then starts `/opt/cavchat/bin/CavChat` again once it has quit. A closed password window is a cancel; without pkexec, or when it may not ask, the .deb opens in the desktop's package installer (`xdg-open`) with an explanation. |

Before handing over, the app stops the shared model runtime when it runs this installation's `cavs-mesh` (one
started from the app's resources; never CavCode's), so Windows can replace the binary and the new version runs; either
app starts the runtime again when it needs it. The p2p sidecar and the tools run from copies in the data folder and
stop with the app. The data folder and settings are not touched, and the variables the app was started with
(`CAVCHAT_*`) go to the restarted app. Every failure shows a message with **Download from the website**
(https://cavchat.bitlakelab.com). Installs that can't update themselves (run from Gradle, an app image elsewhere)
offer the website instead of **Update and restart**. Versions before 0.1.2 have no updater: they are updated by
hand once.

A release that installed apps should pick up needs, as today: the installers published with `cavchatctl downloads
publish` (the manifest's version, size and sha256); the macOS DMG with `CavChat.app` at its root, signed with the
Developer ID of team `PG4M46AS57` (notarized for first installs); the MSI with the same `upgradeUuid` and a higher
version; the .deb as package `cavchat` in `/opt/cavchat`.

To try it end to end, package two versions as debug builds (`-Pcavchat.desktop.debug=true`, a higher `appVersion`
for the second), serve the second one's installer and a manifest that lists it from this computer, and start the
first with `--cavchat-update-manifest=http://127.0.0.1:<port>/<manifest>.json` (and scratch `CAVCHAT_DATA_DIR` and
`CAVCHAT_RUNTIME_DIR`).

### Launch options

Scripts open a screen, send a prompt and pick the engine without touching the UI. The keys are
the same everywhere:

| key | value |
|---|---|
| `route` | `home` (the chat), `settings`, `cavcode[:<host>[:<session>]]`, `tools[:converter|:esp32]` (desktop); `task:llm_chat[:<model>]`, the former feature route, opens the chat with that model |
| `model` | the chat's model (a catalog id) |
| `prompt` | sent once to the chat, when its model is ready |
| `download` | `1`: download the chat's model first |
| `update` | `1`: when the catalog has a newer version of the chat's model, update it first (what the picker's Update does); the prompt goes to the new version |
| `accept-license` | `1`: whoever runs the script accepts the licence of that model (Gemma's terms); without it a model that asks for acceptance is not downloaded |
| `source` | the CAVS DB server URL (kept in the settings) |
| `token`, `token-file` | the server's bearer token, or a file on this machine holding it (kept in the settings) |
| `catalog` | a catalog URL, or a file path on this machine (desktop, iOS simulator), loaded at start; `download` waits for it |
| `attach` | files on this machine (desktop, iOS simulator) attached to the launch prompt, comma-separated: images, or audio |
| `dictate` | a WAV on this machine fed to the chat's dictation button instead of the microphone, once (with `download=1` the speech model is fetched if missing) |
| `account-api`, `account-web` | the account's API and web base URLs instead of CavChat's (desktop; debug builds on Android and iOS): see [Account](#account-optional) |
| `account-test-token` | a Firebase custom token to sign in with instead of Google or Apple, for test runs (desktop; debug builds on Android and iOS); minting one takes the project's service account |
| `report` | opens "Report a problem" at start; the value is sent as the screen it was opened from |
| `support-url`, `support-key` | where reports go instead of Bit Lake Lab Support, and with which public key (desktop; debug builds on Android and iOS): see [Report a problem](#report-a-problem) |
| `update-manifest` | a downloads manifest URL to check for desktop updates instead of none (desktop debug builds only; release builds always read ours): see [Desktop updates](#desktop-updates) |
| `update-accept` | `<seconds>`: accept an update offer by itself after that long, for scripted end-to-end runs (desktop debug builds only) |

```sh
# desktop
./gradlew :composeApp:run --args="--cavchat-prompt='Hello'"
# iOS simulator
xcrun simctl launch <udid> com.bitlakelab.cavchat --cavchat-model=gemma-3-1b-it --cavchat-download=1 --cavchat-prompt="Hello"
# Android: intent extras, or a deep link
adb -s <device> shell "am start -n com.bitlakelab.cavchat/.MainActivity --es cavchat-prompt 'Hello'"
adb -s <device> shell "am start -a android.intent.action.VIEW -d 'cavchat://open?route=settings'"
```

### SDK modes

`gradle.properties` `cavchat.sdk` says where the cavs-kmp SDK comes from (override with `-Pcavchat.sdk=…`).
The default is `maven`: `com.bitlakelab:cav-runtime:0.2.4` (CAVS Mesh
0.13.0, c7aa4f3: models from the backend's catalog, downloaded from their publishers and converted
on the device, an installed model loaded at its version until the app asks for an update, an
update fetching only what the device lacks (the catalog's index) and saying how much beforehand
(`update_bytes`), one install of a model at a time, the runtime's features and what a catalog
version lacks of them (`missing_features`), Ollama's per-tensor and MLX-quantized models, LLaVA
and moondream images, Mistral 3's text, Molmo 3 and granite3.2-vision with images, gpt-oss
and Command R, LFM2, DeepSeek V2 and EXAONE, Falcon, GLM-4 and CodeGeeX4, Qwen3-Next,
Nemotron (Nemotron-Mini's `<toolcall>` tools) and InternLM2, Laguna and its tool calls, DeepSeek-OCR with its
images, Nemotron 3 Omni's text and Nemotron 3's puzzle models, LFM3 and LFM3-VL with images, Muse Glimmer, Granite 3's tool calls (3.1's and 3.2's with their arguments first), importer 2 (Ollama's NVFP4 kept as NVFP4, its NVFP4 versions installed), a model
converted by an older importer than its catalog entry needs converted again at its version
(`reconvert`, and what that downloads: `reconvert_bytes`), the catalog entry's repetition,
presence and frequency penalties applied unless a request sets them, the answer of a model that
closes its thoughts twice being only what follows the last close, a thinking model's thoughts
ended in time for an answer (a reasoning budget: the entry's, else a share of the answer
length); tool calls in the formats of Gemma,
Qwen, Llama, Mistral and DeepSeek, their schemas in the client's key order; Gemma 3 and Gemma 3n vision; Gemma 4 with its vision and audio towers, the vision tower on the GPU, Metal weights
read from the model files rather than copied, Android GPUs whose faults no longer bring the
app down (a Pixel 10 Pro's PowerVR runs Gemma 4), Gemma 3n text,
speech to text (Parakeet), text to speech (Kokoro, Pocket TTS, Phonon), Magic touch, media
embeddings (EmbeddingGemma 2), and a pulled model kept on the device once), with the CAVS Mesh runtime's binaries inside (Android `.so` in the AAR, iOS static
library in the klib). The desktop app uses only the SDK's types: the build strips the runtime
library from the jar, since models run in the computer's shared runtime (below).

| mode | SDK | engine at run time |
|---|---|---|
| `shim` | the API types compiled into the app (`composeApp/src/sdkShim`) | none: model calls fail saying so |
| `composite` | built from source: `includeBuild(cavchat.sdk.path)`, default `../cavs/cavs-kmp` | CAVS Mesh |
| `maven` | `com.bitlakelab:cav-runtime:<cavchat.sdk.version>` from Maven Central, or mavenLocal | CAVS Mesh |

Maven Central needs no token. Up to 0.1.30 the SDK was `com.bitlakelab.cavs:mesh`; 0.2.0 renamed
the artifacts only (the Kotlin packages are the same), and its runtime is 0.1.29's.

### Models on the desktop: the shared runtime

On the desktop, CavChat and CavCode share one model store per computer, kept by one
`cavs-mesh serve` (cavchat-cloud `docs/MODELS.md`): a model downloaded or removed in either app
is downloaded or removed for both, and each app shows the other's downloads as they happen.

- The folder is `~/.local/share/cavchat/runtime` (`$XDG_DATA_HOME/cavchat/runtime` when set,
  `%USERPROFILE%\.local\share\cavchat\runtime` on Windows; `CAVCHAT_RUNTIME_DIR` overrides it).
  Its `config.json` may name the hub (`{"source": "http://127.0.0.1:8787"}`); without it, the
  built-in one. serve keeps `serve.json` (its address and token) and `serve.log` there.
- The app finds serve through `serve.json`, or starts the `cavs-mesh` it ships. A serve below the
  API level the app needs is replaced when it is idle and used meanwhile, and so is one at the
  same level that lacks a feature of the app's binary (`sources`, in `/v1/status` `features`) or
  has every feature but an older `version` (semver; one that does not parse is kept). This is
  checked at start and on every reconnect. A newer one is never replaced.
- The packaged app carries the binary for its OS, pinned in `composeApp/mesh.json`; the build
  (`prepareMeshBinary`) takes it from `-Pcavchat.mesh.dist` (default
  `/Volumes/Data/cavcode-dist/mesh`, `<commit>/<file>` as pinned), checks its sha256 and puts it
  in the app's resources (pinned now: CAVS Mesh 0.14.0, `9429acd`, importer 2, features `sources`,
  `range-install`, `ollama-tensors`, `ollama-quant`, `repetition-penalty`, `reasoning-budget`, `delta-v2`,
  `structured-output`, `parallel-answers`, `links`). `gradle run` has no resources: set `CAVCHAT_MESH_BIN` to a
  binary (and `CAVCHAT_MESH_API` to its API level).
- **Models from a link**: Models › Add from a link takes a model's page on GitHub, Hugging Face or
  Ollama, or the address of a file. serve checks it first (`POST /v1/models/resolve`, downloading
  nothing): a model it cannot run is refused with the reason, a link with several models asks
  which one, and only Install downloads and converts it. From then on it is a model like the
  others, in CavCode too. It shows when the runtime's features include `links` (0.14.0); the
  phones' SDK does not have it yet. `ServeLinksTest` checks a real link with `CAVCHAT_MESH_BIN` and
  `CAVCHAT_TEST_LINK=<url>`.
- Tools › ESP32 carries `cav-esp32`, the firmware it installs and the ESP32 models, pinned in
  `composeApp/esp32.json`; the build (`prepareEsp32Desktop`) takes them from
  `-Pcavchat.esp32.dist` (default `/Volumes/Data/cavcode-dist/esp32`, `<commit>/<file>`) and
  checks their sha256 (pinned now: cav-esp32 0.2.3, `91359db`, firmware 0.2.3). Under
  `gradle run`, `CAVCHAT_ESP32_DIR` names a bundle or a dist folder. A real board: set
  `CAVCHAT_ESP32_PORT` and `CAVCHAT_ESP32_DIR` and run `Esp32RealBoardTest` (the wizard) or
  `Esp32RealUiTest` (the screens); `CAVCHAT_ESP32_BLANK=1` empties the board first. On a blank
  board it takes about 15 s to look at it, 35 s to install the system and 25 s to add a model.
- The catalog comes from our backend (`https://cavchat-api.bitlakelab.com/v1/models/catalog`,
  signed; cavchat-cloud `docs/SOURCES.md`) when the serve the app ships has model sources (its
  `mesh.json` pin lists `features: ["sources"]`): models are downloaded from their publishers
  (Ollama, Hugging Face), converted on this computer, and the download deleted. `config.json`
  `{"catalog": "<url>"}` names another catalog (passed to serve as `--catalog`). An older serve
  reads the hub's `cavchat/catalog.json`. It is read through serve; nothing is bundled, and the
  copy fetched last is kept for offline starts.
- A catalog version may name the runtime features it needs (`requires`, such as `ollama-tensors`
  for a model Ollama keeps a tensor a blob); the runtime marks what it lacks of them
  (`missing_features`). Such a version is shown as needing a newer CavChat and never asked of the
  runtime; an installed model stays at its version, with no update offered.
- Models the previous version kept in its own store (`<app data>/mesh`) and that the catalog has
  are downloaded into the shared runtime on first run (from a local hub, a copy). The old folder
  stays until Settings frees it.

### Model source on phones

Phones keep the embedded runtime and their own store. Models come from a CAVS DB server
(`cavsdb serve`). Defaults: `http://10.0.2.2:8787` on the Android emulator (the host's loopback),
`http://127.0.0.1:8787` on the iOS simulator. Set another with the `source` launch option (and
`token` when the server asks for one); both are kept in the settings.

The embedded runtime is given our backend's signed model catalog (catalog v5, cavchat-cloud
`docs/SOURCES.md`; `gradle.properties` `cavchat.models.catalog`, default
`https://cavchat-api.bitlakelab.com/v1/models/catalog`). Its models are downloaded from their
publishers (Ollama, Hugging Face), converted on the device and the download deleted, as on the
desktop. The `models-catalog` launch option names another (a URL, or a path on the device) or
`hub` for none; it is kept in the settings. While the runtime has no copy of that catalog (the
backend has none yet, or the device was never online), the catalog refreshes from the source,
where it is the object `cavchat/catalog.json` in namespace `files`
(`<source>/v1/objects/data?ns=files&key=cavchat/catalog.json`), read by the embedded runtime,
unless a catalog URL is set. Offline, the copy fetched last stays.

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

Direct connections (Settings → "Direct connections", on by default; cavchat-cloud
`docs/DIRECT.md`) move a session off the relay when they can: to the computer's LAN listener
(§3), then, 300 ms later, over iroh (§4), QUIC between the two devices' keys, hole-punched on the
network or across the internet and used only while the path is direct. iroh runs in the
`cavchat-p2p` engine (`p2p/`): the desktop app starts the sidecar it ships, checked against the
sha256 compiled in, with an empty environment (`CAVCHAT_P2P_BIN`, and `CAVCHAT_P2P_SHA256` to
check it, name another one for development); Android loads `libccp_ffi.so` through JNI; iOS
links `libccp_ffi.a` through cinterop. The build (`prepareP2pDesktop`, `prepareP2pAndroid`,
`prepareP2pIos`) takes the files `composeApp/p2p.json` pins from `-Pcavchat.p2p.dist` (default
`/Volumes/Data/cavcode-dist/p2p`, `<commit>/<file>`) and checks their sha256; packaging fails if
it changes the sidecar's bytes. One engine per app, started by the first iroh attempt and stopped
on sign-out, when this device's key (kept with the account's session) is deleted.

Tests: the encryption against the shared vectors (`src/remoteVectorsTest`, also run on an
Android device as an instrumented test), the tunnel, the connection and the session's state
against a fake CavCode on an in-memory relay (with a scripted engine for iroh), the real sidecar
when the dist is on the computer (`SidecarBackendTest`), and the screens in the app shell
(`CavCodeUiTest`).
`./gradlew :composeApp:fakeCavCodeHost` runs that fake CavCode on the real relay with a throwaway
user, to try the screens on any platform (see `LiveFakeHost.kt`).

## Report a problem

Settings › Help, the chat's ⋮ menu and the account menu open "Report a problem": a type (bug,
problem, idea, question, feedback), a title, what happened, up to five images (shrunk to at most
1600 px and sent as JPEG), and a name and email. It becomes a ticket in
[Bit Lake Lab Support](https://support.bitlakelab.com), product CavChat, through its widget API
(`/api/widget/v1/tickets` with the product's public key, `X-Support-Key`); the app shows the
ticket's number and opens its private page. Signed in, the request carries the account's Firebase
ID token (`X-Firebase-Token`) and the name and email are the account's; signed out, the report is
anonymous and the name and email typed are kept on the device for the next one.

"Details we include" lists exactly what goes with the report: the app's version, a user agent,
the platform, OS, device model, language, model runtime, the model picked last and where it runs,
memory, whether signed in, the screen it was opened from and how many CavCode computers the
account has. Never chats, prompts or files, only the images attached by hand.

The address and the public key are `cavchat.support.url` and `cavchat.support.key` in
`gradle.properties`, built into `BuildConfig`; an empty key hides every entry. The code is in
`composeApp/src/commonMain/kotlin/com/bitlakelab/cavchat/support` and `ui/support`; tests against
a fake client and a mock server (`ReportProblemUiTest` in the app shell), and
`CAVCHAT_SUPPORT_LIVE="[TEST] …" ./gradlew :composeApp:desktopTest --tests '*ReportProblemLiveTest'`
sends one real ticket through the form.

## Licences

CavChat is free software under the Apache License 2.0: see [LICENSE](LICENSE). Code and assets ported
from Google AI Edge Gallery are Apache-2.0 too; see [NOTICE](NOTICE).
