# CavChat — architecture

## Layers

```
 Compose UI (commonMain/ui)          one screen per feature, Material 3, Navigation 3
        │ ViewModels (Koin)
 Features (commonMain/feature/…)     chat sessions, tool loops, games, search indexes
        │
 MeshClient (commonMain/engine)      every model call: the cavs-kmp SDK's CavsMesh API
   ├── SdkMeshClient                 → cavs-kmp → CAVS Mesh runtime (C ABI) → CAVS DB source
   └── DemoMeshClient                → canned answers, for UI work, tests and shim builds
 Catalog (commonMain/catalog)        API.md §3 JSON: bundled, refreshed from the source
 Platform (android/ios/desktopMain)  files dir, RAM, pickers, recorder, speech, device actions
```

- **One door to models.** Screens never touch the SDK directly; they get a `MeshClient` from
  `EngineManager`, which opens `CavsMesh` on the configured source and falls back to the demo
  engine (with the reason shown on the home screen) when the runtime is missing or fails.
- **The SDK switch is one place.** `cavchat.sdk` in `gradle.properties` selects the shim, a
  composite build of `../cavs/cavs-kmp`, or the published artifacts (`composeApp/build.gradle.kts`);
  the published cavs-kmp 0.1.7 is the default. Model references are bare names (`gemma-3-1b-it`):
  the source has no `latest` tag. Models are always ensured with the `native` engine (with
  `llama-server` on PATH, auto would pick llama.cpp, which does not run Gemma 4 with its towers).
  A catalog that changes an entry's model reference (a new version) makes the open screens load
  that one.
- **The catalog lives on the source.** It is bundled (`models/catalog.json`) and refreshed from the
  CAVS DB server, where it is the object `catalog.json` in namespace `files`
  (`<source>/v1/objects/data?ns=files&key=catalog.json`).
- **Capabilities gate features.** A catalog entry lists `tasks` and `capabilities` (`text`,
  `image`, `audio`, `tools`, `thinking`, `embed`, `embed_image`, `transcribe`, `speak`,
  `segment`). A feature shows its full UI and says "not supported by this model yet" until a
  model with the capability is in the catalog.
- **State on disk.** Settings, conversations and indexes are JSON files in the platform's data
  directory (Android `filesDir`, iOS `Documents`, desktop `~/Library/Application Support/CavChat`).
  The runtime keeps its CAVS DB store under `<data>/mesh`.
- **The account is optional and apart.** Signing in is KMPAuth (Google and Apple through
  Firebase), behind `FirebaseSession`; `commonMain/account` holds what follows: the session
  opened with CavChat Cloud, its heartbeat, revocation and sign-out (`AccountManager`, over the
  app's Ktor client). Each platform gives its client name, KMPAuth setup, secure store and
  device description (`AccountPlatform`, `SignInSetup`). Signed out it makes no call at all, and
  nothing else in the app depends on it. See the README's Account section.

## Features

### AI Chat (and the chat-shaped features)

`ui/chat/ChatScreen` + `ChatViewModel` serve AI Chat, Ask Image and Audio Scribe; a
`feature/chat/ChatFeature` says what each one offers (attachments, the capability it needs,
starter prompts). Agent Skills extends `ChatViewModel.respond` with its tool loop.

- **Streaming and stop.** `MeshClient.run(model, request)` (`feature/chat/ChatRunner.kt`) wraps
  `chatStream` and yields the text so far, then the final response with `MessageStats`:
  time to first token and latency measured in the app, prefill / decode tokens per second and
  token counts from the runtime's `Timings`. Stop cancels the collecting coroutine, which
  cancels the native call.
- **Multi-turn.** Every request carries the whole conversation; `session` is
  `<task>:<conversation>:<model>` so the runtime can reuse its KV cache, and a new chat calls
  `resetSession`.
- **History.** `ConversationStore` keeps each conversation as
  `<data>/conversations/<task>/<id>/conversation.json`, with its images and audio in `media/`.
- **Per-model settings.** The configuration dialog (max tokens, top-K, top-P, temperature,
  accelerator, thinking when the model has the `thinking` capability, system prompt) writes
  `ModelConfig` per model id into the settings; changing the accelerator reloads the model.
- **Messages.** The app's own Markdown parser and renderer (`ui/markdown`: headings, lists,
  emphasis, links, inline and fenced code with a copy button, tables, quotes; an unclosed marker
  in a streaming answer styles the rest instead of showing), collapsible thinking, tool calls as
  expandable chips, and under each answer copy, regenerate, read aloud, share (Android share
  sheet, iOS activity sheet) and a stats popover. The last user message can be edited and sent
  again; an error offers Retry and, off the CPU, Switch to CPU.

### Ask Image and Audio Scribe

Both are the chat screen with attachments. Ask Image takes photos from the gallery (Android
photo picker, iOS PHPicker), the camera (Android and iOS) or a file (desktop), normalized to
JPEG/PNG of at most 2048 px. Audio Scribe takes an audio file (decoded to 16-bit mono WAV:
MediaCodec, AVAudioFile, Java Sound) or a recording from the microphone (`media/Audio.kt`:
AudioRecord, AVAudioRecorder, a Java Sound line; 16 kHz mono, at most 30 s), with starter
prompts to transcribe, translate or summarize. Clips play back in the conversation.

**Gating.** A feature needs the model's catalog capability (`image`, `audio`); without it the
screen says "not supported by this model yet". Images go to the runtime as PNG or JPEG
(`image_url` data URIs), clips as WAV (`input_audio`); since cavs-kmp 0.1.1 Gemma 4 E2B and E4B
answer both, and the stats card shows the image and audio encoding time. The catalog can still
list a capability a runtime does not run: `engine/RuntimeSupport` learns that from the runtime's answer to the first
request with an image or a clip (`MESH-E-UNSUPPORTED`, or cavs-mesh 650b48c's
`MESH-E-INVALID` "sequence, expected a string"), marks the model, shows the same banner and
leaves the refused attachments out of the following requests.

### Prompt Lab

`ui/promptlab` with the templates in `feature/promptlab/PromptTemplates.kt`: free form, rewrite
tone, summarize text and code snippet, each with its option (tone, style, language) and example
inputs. Each run is one turn with no session, so nothing of an earlier run is reused; the
answer streams with stop, copy, share and the same stats card as the chat. Inputs run before
are kept in `<data>/prompt-lab/history.json`. Wide windows put the prompt and the answer side
by side.

### Agent Skills

Gallery's skills, copied unchanged into `composeResources/files/skills/` (each a `SKILL.md` with
front matter and instructions, most with `scripts/index.html`; `index.json` lists the files so
they can be read from resources). `feature/agent/SkillRepository` loads them, writes their
files to `<data>/skills/builtin/<name>/` for the web view, keeps the on/off switches in
`<data>/skills/state.json`, and adds skills from a URL (the directory holding `SKILL.md`; its
`scripts/index.html` and the scripts the instructions name are fetched into
`<data>/skills/custom/<name>/`).

`ui/agent/AgentViewModel` overrides `ChatViewModel.respond` with the tool loop: each step sends
the conversation with three tools (`feature/agent/AgentTools.kt`) and a system prompt listing
the enabled skills; when the answer has tool calls, each runs and its result goes back as a
`tool` message with its call id, for up to 6 steps.

- `load_skill(skill_name)` returns the skill's instructions.
- `run_js(skill_name, script_name, data)` runs the skill: natively when the app has its own
  version (query-wikipedia over Ktor with the script's API calls, interactive-map as a Google
  Maps card, calculate-hash with SHA-1 in Kotlin, mood-tracker as a JSON log where there is no
  web view), otherwise in a hidden web view (`platform/JsEngine`: Android `WebView` with a
  JavaScript bridge, iOS `WKWebView.callAsyncJavaScript`) that loads the page and awaits
  `window.ai_edge_gallery_get_result(data)`. The answer's `result`, `error`, `image.base64`
  and `webview.url` become the tool text and a card.
- `run_intent(intent, parameters)`: `send_email` opens the mail app (`platform/PlatformActions`:
  an `ACTION_SENDTO` intent, a `mailto:` URL on iOS and desktop).
- A call that names a skill instead of a tool (Gemma 4 E2B often skips `load_skill`) runs the
  skill with those arguments; when that fails, the answer says nothing was done and carries the
  skill's instructions, and the model retries with `run_js` (seen on Android with the mood
  tracker). Names match with `-`, `_` or spaces.

Tool results show as cards: title, text, image, the skill's page inline in a web view
(Android, iOS; pages that only work framed, like Google Maps' embed, go in an iframe), and an
Open button for links. The desktop app has no web view, so the two
skills that only exist as scripts (qr-code, text-spinner) answer that they cannot run there,
and pages open in the browser.

Not ported: Gallery's featured-skills list (a network catalog) and MCP. Gallery 1.0.25 has no
MCP client to match, and the runtime's tool calls are plain OpenAI tool calls, so an MCP
server could be added as another tool source later.

### Mobile Actions

`feature/actions/MobileActions.kt` declares the seven functions of the `google/mobile-actions`
dataset the model was tuned on (`turn_on_flashlight`, `create_contact`, `send_email`,
`create_calendar_event`, `show_map`, `open_wifi_settings`, ...), with Gallery's system prompt
(the instruction, then the current date and time and the day of the week, which the model uses
to resolve "tomorrow at 2:30pm"). Each command goes alone (`stream(lastTurnOnly = true)`), as
Gallery resets the conversation each time, and the calls are done by `platform/PlatformActions`:

| function | Android | iOS | desktop |
|---|---|---|---|
| flashlight | `CameraManager.setTorchMode` | `AVCaptureDevice` torch | none (says so) |
| contact | contacts insert intent | `CNContactViewController` for a new contact | a vCard opened with the contacts app |
| email | `ACTION_SENDTO` | `mailto:` | `mailto:` |
| calendar event | calendar insert intent | `EKEventEditViewController` | an `.ics` opened with the calendar app |
| map | `geo:` intent | Apple Maps URL | Google Maps in the browser |
| Wi-Fi settings | `ACTION_WIFI_SETTINGS` | the app's Settings page (iOS opens no other) | macOS network settings |

What a platform cannot do comes back as an error card that says why.

### Tiny Garden

`feature/garden/TinyGarden.kt` ports the game's rules from Gallery's web game: a 3x3 garden,
six inventory items, two waterings to bloom, harvest goals (5 sunflowers unlock daisies, 6
daisies roses, 8 roses the secret seed). The board is drawn in Compose (`ui/garden`), so the
game runs on desktop too; tapping a plot uses the selected item. `GardenTools` declares
Gallery's three functions (`water_plots`, `plant_seed`, `harvest_plots`) with its system prompt
and the last action appended, and plays each call on the board. Seed names are matched
loosely and a call without a seed plants the selected one, since FunctionGemma 270M on this
runtime sometimes writes "da daisy" or leaves the seed out.

### Scrapbook

`feature/scrapbook/Scrapbook.kt`: a photo is decoded, scaled to at most 768 px a side and read as
ARGB pixels (`ScrapPhoto`); it goes to the runtime as PNG (`media/Png.kt`, a small RGBA writer).
Taps alone use `segment(points)`; brushes (include, exclude) and lassos use
`segment(strokes)` (`MeshClient.segmentStrokes`). The mask (the model's probability for each
pixel, scaled to the photo) becomes a tinted overlay and, on "Cut out", a PNG of the masked
pixels cropped to them with a soft edge (`Cutouts`). The page (`ScrapbookStore`,
`<data dir>/scrapbook/`) keeps each cutout's file, centre, width and order; cutouts are dragged,
pinched or resized with + and −. Magic touch runs on the CPU, as the catalog says.

### Voice

`feature/voice/Voice.kt`'s `VoiceService` does dictation and read-aloud, with the engines
chosen in Settings › Speech (`asrEngine`, `ttsEngine`, `ttsVoice`, `ttsSpeed`, `language`):

| | platform engine (`system`) | model |
|---|---|---|
| dictation | Android: `RecognizerIntent` (the recognizer listens itself); iOS: the Speech framework on the recorded clip; desktop: none, so the first downloaded speech-to-text model | the runtime's `transcribe` on the recorded clip (Parakeet TDT 0.6B v3) |
| read aloud | Android `TextToSpeech`, iOS `AVSpeechSynthesizer`, `say` on macOS, PowerShell's System.Speech on Windows, `spd-say`/`espeak` on Linux | the runtime's `speak`, sentence groups of up to 300 characters played one after another |

Models are the catalog's `asr` and `tts` entries that are neither `system` nor marked
pending (those are listed greyed out with their `status`); they are loaded on the CPU, the
only device the runtime runs speech models on. Only Kokoro takes a speed (Pocket TTS and
Phonon refuse any but 1, so the slider is hidden for them), and Kokoro reads English text:
its voices are narrowed to the English ones (`a*_`, `b*_`); its others read phonemes. The
chat screen puts a dictation button in the composer, a read-aloud action under each answer,
and reads a finished answer when "Read answers aloud" is on. Markdown is stripped before
speaking. `--cavchat-dictate=<wav>` feeds a file to the dictation button for scripts.

### Benchmark

`feature/benchmark/Benchmark.kt` holds the run: `BenchmarkSettings` (also parsed from the
`bench-*` launch keys), `BenchmarkPrompts` (the shared 128/512/1024-token prompts of
`benchmarks/prompts`, bundled; other lengths from the same passage), `BenchmarkRunner` (one
`ensure`, then per length the warm-up and measured runs, each after a fresh load when `reload`
is on; greedy, no session, the model loaded with `engine_args.sessions = 0`) and
`BenchmarkStore` (`<data dir>/benchmarks/<id>.json` and `latest.json`, moved into place whole;
on Android also the external files folder, readable over adb on any build). `ui/benchmark` is
the screen; with `bench-run=1` its view model starts the run once the launch catalog is loaded,
and `bench-exit=1` calls `Platform.exit()` after the last write. The method, the keys and the
file format are in [BENCHMARK.md](BENCHMARK.md).

### Embeddings: Instant Media Search, Video Moment Finder, Decision Lab, Biosafety Docs

`feature/embed/Embeddings.kt`: `Embedder` calls the runtime's `embed` (texts) and
`embedParts` (pictures); `EmbeddingIndex` keeps items and their vectors as JSON in
`<data dir>/<feature>/index.json`, with the files they came from, and ranks them by cosine
similarity. Vectors of different models do not compare: when the model changes, what is kept
is embedded again (`ensureModel`). Queries and documents get EmbeddingGemma's prompts
(`task: search result | query: …`, `title: … | text: …`). Encoders run on the CPU (the
runtime refuses them on the GPU), whatever the catalog's `devices` say.

| feature | model | what is embedded | the query |
|---|---|---|---|
| Instant Media Search | EmbeddingGemma 2 (`smart_album`) | each photo, once, as a picture | text; photos ranked |
| Video Moment Finder | EmbeddingGemma 2 (`video_moment_finder`) | a still a second (at most 120, spread over longer videos), `detail: low` | text; the closest stills, neighbours of a scene joined into one moment with its time range |
| Decision Lab | an embedder listed for `decision_lab` | each option's description | the input; options ranked, shares by a softmax of the similarities (temperature 0.02), and for a score schema the expected score |
| Biosafety Docs | any model with the `embed` capability, plus a chat model | passages of about 700 characters under their headings, from four bundled documents and added text or Markdown files | the question; the top four passages go to the chat model, which answers citing them |

Video stills come from `VideoFrames`: `MediaMetadataRetriever` on Android,
`AVAssetImageGenerator` on iOS, `ffmpeg` on a desktop that has it.

### Launch options

`Launch.kt`: `--cavchat-route`, `--cavchat-prompt`, `--cavchat-download`, `--cavchat-engine`, `--cavchat-source`
as launch arguments (desktop, iOS) or intent extras / `cavchat://open?...` (Android). They
set the first back stack and hand the prompt, once, to the screen the route opened. With
`--cavchat-catalog`, a launch download waits until that catalog is loaded
(`LaunchRequests.catalogReady`), so it fetches the model that catalog names.

## Platforms

| | Android | iOS | desktop |
|---|---|---|---|
| entry | `MainActivity` / `CavChatApplication` | `iosApp` (SwiftUI) → `MainViewController()` | `main.kt` |
| default source | `http://10.0.2.2:8787` | `http://127.0.0.1:8787` | `http://127.0.0.1:8787` |
| data dir | `filesDir` | `Documents` | `CAVCHAT_DATA_DIR` (or `IAG_DATA_DIR`) or the OS app-data folder, `CavChat` |
| account tokens | file in `noBackupFilesDir`, AES-GCM key in the Android Keystore | Keychain, this device only | `<data>/account.json`, mode 600 |
