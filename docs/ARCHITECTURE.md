# CavChat — architecture

## Layers

```
 Compose UI (commonMain/ui)          one screen per feature, Material 3, Navigation 3
        │ ViewModels (Koin)
 Features (commonMain/feature/…)     chat sessions, tool loops, games, search indexes
        │
 MeshClient (commonMain/engine)      every model call: the cavs-kmp SDK's CavsMesh API
   ├── SdkMeshClient                 → phones: cavs-kmp → CAVS Mesh runtime (C ABI) → CAVS DB source
   ├── ServeMeshClient (desktopMain) → desktop: HTTP → the computer's shared `cavs-mesh serve`
   └── UnavailableMeshClient         → while the runtime cannot be opened: every call says why
 Catalog (commonMain/catalog)        catalog v5 from our backend (or the hub's v4 catalog), cached
 Platform (android/ios/desktopMain)  files dir, RAM, pickers, recorder, speech, device actions
```

- **One door to models.** Screens never touch the SDK directly; they get a `MeshClient` from
  `EngineManager`, which opens the platform's runtime (`RuntimeOpener`) on the configured source.
  When it cannot be opened, every call fails with the reason (`EngineManager.State.failure`);
  nothing answers in place of a model. Tests give the app a fake runtime (`fakeEngine()` in
  commonTest, passed to `initKoin`).
- **The SDK switch is one place.** `cavchat.sdk` in `gradle.properties` selects the shim, a
  composite build of `../cavs/cavs-kmp`, or the published artifacts (`composeApp/build.gradle.kts`);
  the published cavs-kmp 0.1.29 is the default. Model references are bare names (`gemma-3-1b-it`):
  the source has no `latest` tag. Models are always ensured with the `native` engine (with
  `llama-server` on PATH, auto would pick llama.cpp, which does not run Gemma 4 with its towers).
  A catalog that changes an entry's model reference (a new version) makes the open screens use
  that one.
- **The desktop shares its models with CavCode.** `engine/serve` (desktopMain) finds the
  computer's `cavs-mesh serve` through `<runtime folder>/serve.json` or starts the binary the app
  ships (`ServeLocator`: the API-level rule, plus replacing an idle serve of the same level that lacks a
  feature of the app's binary or is an older `version` of it; idle = no pull, nothing loading, no
  stream), and
  `ServeMeshClient` does every model call over its HTTP API: catalog, pulls (SSE, cancel =
  `DELETE`), removal, chat (text, images, `input_audio`), transcription, speech, status.
  `/v1/events` feeds `ModelManager`, so downloads and removals made by CavCode show at once. The
  old store of the previous version (`<data>/mesh`) is moved by `models/PreviousStore`.
- **The catalog comes from our backend.** Nothing is bundled. A runtime with model sources
  (serve's `/v1/status` `features` has `sources`) reads catalog v5, signed, from
  `cavchat-api.bitlakelab.com/v1/models/catalog` (cavchat-cloud `docs/SOURCES.md`): its models are
  downloaded from their publishers (Ollama, Hugging Face), checked against the catalog's digests,
  converted into the runtime's CAVS DB store and the download deleted. An older runtime reads the
  hub's unified catalog `cavchat/catalog.json` (version 4). Either way the app reads it through the
  runtime (`MeshClient.hubCatalog`): through serve on the desktop, by the embedded SDK on phones;
  the copy fetched last is kept in `<data>/catalog.json`. With no model installed, the chat starts
  on the catalog's `recommended` tier that fits the device (`FirstPick`).
- **Installs in steps.** `engine/Install.kt` names the steps every runtime reports
  (`InstallPhase`: download, verify, convert, check, cleanup; the older `fetch`, `materialize`)
  and turns SOURCES.md §10's error codes into plain words and an action (`InstallErrors`: retry,
  update CavChat, nothing). The model picker shows the step, the publisher and the bytes; the
  licence text the publisher ships is read through the runtime (`MeshClient.licenseText`).
  A retired model is listed only while it is on the device, to use or remove. An install this
  app started and that had not ended is resumed when the app starts again
  (`AppSettings.pendingInstalls`, `ModelManager.resumeInstalls`): the runtime goes on from the
  partial download it kept.
- **Updates.** An installed model is loaded at its version; the runtime's catalog marks one the
  catalog has moved on from (`update_available`) and says what the update downloads
  (`update_bytes`, SOURCES.md §9: with an index, only the files and tensors the device lacks).
  The picker shows "Update · downloads <size>" beside its Update button, falling back to the
  version's `download_bytes` when the runtime does not count it (offline, or a runtime before
  CAVS Mesh 0.9.2).
- **A version the runtime is too old for** (SOURCES.md §3, §6): an importer older than its
  `importer_min`, or features of its `requires` the runtime lacks, as the runtime marks them in
  the catalog it passes on (`missing_features`, desktop and phones alike;
  `CatalogEntry.needsNewerRuntime`). The picker and the chat's download card say it needs a
  newer CavChat and offer no download; `ModelManager.updates` leaves it out; `prepare` never
  asks the runtime for it, loading an installed model at its version. A runtime that refuses it
  itself (`MESH-E-ENGINE-TOO-OLD`) is said the same way, and is not taken for a GPU failure.
  The phones' runtime names its `features` and `importer` in that catalog too.
- **A copy converted by an older importer** (SOURCES.md §6). A copy older than the catalog's
  `importer_latest` that meets its entry's `importer_min` loads as it is. One below
  `importer_min` is marked `reconvert` by the shared runtime in the catalog it passes on, with
  what converting it again downloads on this device (`reconvert_bytes`;
  `CatalogRepository.runtimeReconverts`). At `0` (a GGUF kept as it is, converted again from the
  store) it is converted again when it is opened: `prepare` asks for it (`EnsureArgs.RECONVERT`),
  serve pulls it with `"reconvert": true` at the version installed, nothing is downloaded, and
  the screen shows its progress like an install's. Anything else downloads first, so CavChat
  never starts it by itself: the picker and the chat offer "Convert again · downloads X", like an
  update (`ModelHost.Readiness.NeedsReconvert`, `ModelManager.reconvert`), X being the
  runtime's count; with none (`reconvert_bytes` missing) no size is shown. `prepare` refuses to
  start such a conversion unless the user asked for it. A pull that kept the installed version
  keeps that version's update offered.
  The app's copy of the catalog may be older than the runtime's. A load the runtime refuses
  until the copy is converted again (`MESH-E-RECONVERT`: serve's 409 on the desktop) makes the
  app read the runtime's catalog again (`CatalogRepository.mustReconvert`): at `0` it converts
  and goes on, once; otherwise it asks. On phones the SDK's `ensure` would convert again by
  itself, downloading first, so `SdkMeshClient` reads the runtime's catalog just before it for a
  model already installed and refuses the same way when that downloads; at `0` the SDK converts
  it and the app reports it as keeping its version.
- **Capabilities gate features.** A catalog entry lists `tasks` and `capabilities` (`text`,
  `image`, `audio`, `tools`, `thinking`, `embed`, `embed_image`, `transcribe`, `speak`,
  `segment`). A feature shows its full UI and says "not supported by this model yet" until a
  model with the capability is in the catalog.
- **State on disk.** Settings, conversations and indexes are JSON files in the platform's data
  directory (Android `filesDir`, iOS `Documents`, desktop `~/Library/Application Support/CavChat`).
  On phones the runtime keeps its CAVS DB store under `<data>/mesh`; on the desktop the models are
  in the shared runtime folder.
- **The account is optional and apart.** Signing in is KMPAuth (Google and Apple through
  Firebase), behind `FirebaseSession`; `commonMain/account` holds what follows: the session
  opened with CavChat Cloud, its heartbeat, revocation and sign-out (`AccountManager`, over the
  app's Ktor client). Each platform gives its client name, KMPAuth setup, secure store and
  device description (`AccountPlatform`, `SignInSetup`). Signed out it makes no call at all, and
  nothing else in the app depends on it. See the README's Account section.

## Features

### Chat

`ui/chat/ChatScreen` + `ChatViewModel` are the app's one chat; `feature/chat/ChatFeature` holds
its empty state and starter prompts. What a message can carry follows the model: there is no
separate screen per input kind. Conversations kept by the former chat-shaped tools (Ask Image,
Audio Scribe, Agent Skills, Mobile Actions, Tiny Garden) stay in their folders under
`conversations/` and open in the chat.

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
- **Models load on use** (`ModelHost`). On phones, where the runtime lives in the app
  (`MeshClient.ensureLoads`), opening the app loads nothing: an installed model is `Idle` until
  something is written, sent or picked. With several installed and none picked (in the picker, as the
  default model or by the chat opened), sending asks which one answers (`ChooseModelDialog`). Cancel
  stops a load (the runtime ends the one it began, and the model then leaves memory), gives the
  message back to the composer, and only sending or picking loads again. A chat model loads after the
  others have left memory. The desktop's shared serve loads with the first message, as before.
- **Android computes on the CPU** unless a model's settings say GPU: on `auto`, runtimes up to
  0.14.0 put the whole model on the phone's GPU only to drop it for the CPU, twice the memory.
- **Per-model settings.** The configuration dialog (max tokens, top-K, top-P, temperature,
  accelerator, thinking when the model has the `thinking` capability, system prompt) writes
  `ModelConfig` per model id into the settings; changing the accelerator reloads the model.
- **GPU fallback** (phones, where the app picks the device). A model the GPU fails under, while
  loading or answering, is loaded again on the CPU and stays there until the app restarts
  ("Switched to the CPU"). These count as the GPU failing: the native engine's "the GPU failed: …",
  an error naming the GPU, or a panic in the runtime (MESH-E-INTERNAL) that isn't an I/O error.
  A failure of the install (resolve, download, verify, convert, check, cleanup) is reported as the
  install's. `ModelManager.prepare` readies a model once at a time: an update asked for while the
  chat readies the same model starts when that ends, so two installs never write one download.
- **Messages.** The app's own Markdown parser and renderer (`ui/markdown`: headings, lists,
  emphasis, links, inline and fenced code with a copy button, tables, quotes; an unclosed marker
  in a streaming answer styles the rest instead of showing), collapsible thinking, tool calls as
  expandable chips, and under each answer copy, regenerate, read aloud, share (Android share
  sheet, iOS activity sheet) and a stats popover. The last user message can be edited and sent
  again; an error offers Retry and, off the CPU, Switch to CPU.

### Attachments

Photos come from the gallery (Android photo picker, iOS PHPicker), the camera (Android and iOS)
or a file (desktop), normalized to JPEG/PNG of at most 2048 px. Audio comes from a file (decoded
to 16-bit mono WAV: MediaCodec, AVAudioFile, Java Sound) or a recording from the microphone
(`media/Audio.kt`: AudioRecord, AVAudioRecorder, a Java Sound line; 16 kHz mono, at most 30 s).
Clips play back in the conversation.

**Gating.** The composer offers an attachment only when the model's catalog capability (`image`,
`audio`) says it takes it. Images go to the runtime as PNG or JPEG
(`image_url` data URIs), clips as WAV (`input_audio`); since cavs-kmp 0.1.1 Gemma 4 E2B and E4B
answer both, and the stats card shows the image and audio encoding time. The catalog can still
list a capability a runtime does not run: `engine/RuntimeSupport` learns that from the runtime's answer to the first
request with an image or a clip (`MESH-E-UNSUPPORTED`, or cavs-mesh 650b48c's
`MESH-E-INVALID` "sequence, expected a string"), marks the model, shows the same banner and
leaves the refused attachments out of the following requests.

### Files

A conversation has a folder of files its model writes (`feature/workspace`), kept in
`<conversation>/workspace`: the text the model wrote, with its last 30 versions, and the file made
from it. Deleting the conversation deletes them.

- **How a model writes one.** A fenced block that starts with a type and a name
  (`FileBlocks`), not a tool call: any model can, it shows while it is written, and nothing has to
  be escaped in JSON. `xlsx` is CSV with `# Sheet: Name` lines and formulas; `docx`, `pdf` and `pptx`
  are Markdown. Blocks that can only be a file get a name (a whole page, its style and script), and a
  document a small model writes in the open becomes the file the user asked for (`adopt`).
- **What it is told** (`WorkspacePrompts`): `system` only when a message may want a file or the chat
  has some, and a one-line reminder after a message that names one type. While a message is about
  files, the app's own skills are offered only when it names them (`AgentToolbox.offered`): small
  models call one instead of writing the file. Models with `tools` also get `list_files`, `read_file`
  and `edit_file` once there are files.
- **Making the bytes.** `Xlsx`, `Docx`, `Pptx` and `Pdf` are plain Kotlin over `ZipWriter`, the same on
  every platform. Formulas are worked out too (`Calculator`), so the values show before a program
  recalculates. The PDF uses the standard fonts: only Western European letters.
- **Preview.** `PreviewServer` answers on 127.0.0.1, a random port and a secret folder per
  conversation, with a Content-Security-Policy that leaves the internet out until the user allows it.
  A script it adds reloads the page when its files change and reports its errors.
- **On screen** (`ui/chat/FilesUi.kt`): a card per file, and a panel beside the chat from 760 dp, over
  it below.
- **Limits**: 200 files, 4 million characters a file and 100 MB a conversation; models need 4096
  tokens of context. A file cut before its end is not saved.

Tests: `WorkspaceTest`, `FilesChatTest`, `workspace/*` (desktop). `CAVCHAT_OFFICE_SAMPLES=<folder>` makes
`OfficeFilesTest` leave its Office and PDF files there, to open them in other programs.

### Skills

Gallery's skills, copied unchanged into `composeResources/files/skills/` (each a `SKILL.md` with
front matter and instructions, most with `scripts/index.html`; `index.json` lists the files so
they can be read from resources). `feature/agent/SkillRepository` loads them, writes their
files to `<data>/skills/builtin/<name>/` for the web view, keeps the on/off switches in
`<data>/skills/state.json`, and adds skills from a URL (the directory holding `SKILL.md`; its
`scripts/index.html` and the scripts the instructions name are fetched into
`<data>/skills/custom/<name>/`) or from their files (`addFromFiles`: a SKILL.md alone, a folder
picked on a computer, or a zip read by `feature/agent/SkillArchive`, stored and deflated entries,
with `inflateRaw` from `java.util.zip` on the JVM and zlib on iOS). The folder holding
`SKILL.md` is the skill; paths that would leave it, and hidden files, are dropped.

Skills live in the chat (`ui/chat/ChatViewModel.respond`). A model with the `tools` capability
gets the tool loop when a skill that runs on this device is on. A skill picked for a message
(typing `/` and its name, or the composer's skills button) is kept on the message (`skill`) and
its instructions go in the system prompt (`feature/agent/SkillPrompts`), for any model; a skill
with scripts or `run_intent` needs a model that calls tools, and a script skill needs a web view
unless the app runs it itself (`AgentToolbox.runsHere`). Settings › Skills (`ui/settings/SkillsScreen`)
turns them on and off, adds and removes them.

The tool loop: each step sends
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
(pages that only work framed, like Google Maps' embed, go in an iframe), and an Open button for
links. The desktop app runs no skill scripts, so the two skills that only exist as scripts
(qr-code, text-spinner) answer that they cannot run there.

### Web pages in the app

`platform/Web.kt`: `WebPage(url, stayOn)` shows a page, and `inlineWebViews` says whether this
device can; where it cannot, pages open in the browser. `pageNavigation` decides where a page may
go: with `stayOn` it stays under that address, links the user clicks elsewhere and new windows open
in the browser, and nothing goes from a web page to a file. The page gets no bridge to the app.

Android and iOS use their own web views. The desktop app (`platform/webview`) uses the system's
engine through JNA, with no native code of ours to build or sign:

| | Engine | On when |
| --- | --- | --- |
| macOS | WKWebView | always |
| Linux | WebKitGTK, in an X11 window inside the app's | `libwebkit2gtk-4.1` is installed |
| Windows | WebView2, loaded by Microsoft's `WebView2Loader.dll` | the WebView2 runtime is installed (part of Windows 11) |

The engine is looked for the first time a page could show, never without a window (tests,
`snapshot`). Each page is a native view in the app's window: `PageView` keeps it where Compose
places it, cut to its visible part, and removes it with its composable. What follows from that:

- The app cannot draw over a page. It hides (its page keeps running) while a dialog is open or a
  popup reaches it, which `Overlays` finds in the window's semantics. Anything else drawn over
  pages says so with `LocalWebPagesCovered`, as the narrow window's drawer does. Rounded corners do
  not cut a page.
- While the page has the keyboard, the app's shortcuts do not work; a click outside gives it back.
- Pages keep nothing on disk once the app quits, and a card scrolled away far enough loads again.
- On Linux and Windows `stayOn` holds the page's frames too, and one from another site stays empty:
  before a request goes out, the engines do not say whether the page or a frame in it asks.

`WebPageLiveTest` and `FilesPanelLiveTest` try all this on a real window (README, "Desktop releases").

Not ported: Gallery's featured-skills list (a network catalog) and MCP. Gallery 1.0.25 has no
MCP client to match, and the runtime's tool calls are plain OpenAI tool calls, so an MCP
server could be added as another tool source later.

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

### Tools (desktop)

`Route.Tools` is a page of cards, one per tool (`ui/tools/ToolsScreen.kt`): the model converter
and the ESP32 board, with room for more.
Only the desktop module provides `tools/ToolsSupport`; without it (Android, iOS) the sidebar has
no Tools and the routes say the tools are on the computer. The tools live as long as the app,
not as long as a screen: a conversion goes on while the user is in the chat.

**Model converter** (`tools/converter`). `ModelConverter` is the state machine (pick → look →
options → convert → result or error) over a `ConverterBackend`; `DesktopConverter` is the
computer's side:

- *What it is*: `ModelInspector` looks without loading: a folder's `config.json` and weights
  (Hugging Face, MLX when it has `quantization`, PyTorch), a file's first bytes (GGUF, with the
  architecture and `general.file_type` read from its header; a PyTorch zip, nanoGPT when its
  pickle has `model_args`; llama2.c by its header and size). A `.safetensors` file means its
  folder; a folder around one model file means that file. nanoGPT and llama2.c take a tokenizer
  (`tokenizer.bin` beside a llama2.c model is offered; nanoGPT needs none with a `meta.pkl`).
- *Converting*: `cavs-mesh import <input> --into <repository> --name <name> --type <type>
  [--tokenizer <file>]`, from the binary the app ships (`BundledMesh`). `import` writes phases on
  stderr and the command that runs the model on stdout; its percentage only goes to a terminal,
  so progress is measured: the GGUF it writes in `.cavs-mesh-import-*` beside the repository
  against the size it announced, then the repository growing by that much. Cancel stops the
  process tree (`tools/process/LineProcess`: SIGTERM, then forced) and removes this run's
  scratch folder, and the repository when this run made it.
- *Where*: a CAVS DB repository, `~/Documents/CavChat/Converted` unless the user picked another
  folder (kept in `<data>/tools.json`). A picked folder that holds other files gets a
  `CAVS DB models` repository inside it, since `import` would otherwise make the folder itself a
  repository among the user's files.
- Names are what CAVS DB takes (ASCII letters, digits, `. _ - +`); errors are put in plain words
  (`ImportCommand.explain`) with `import`'s stderr behind "Show details". Converted models are
  not added to the chat's model list.

**ESP32** (`tools/esp32`). The board is driven through `cav-esp32 --json`, the tool the app ships,
exactly as its contract says (cav-esp32
[`docs/APP.md`](https://github.com/Bit-Lake-Lab/cav-esp32/blob/main/docs/APP.md), contract 1):
NDJSON events on stdout (`Esp32Json`; unknown fields and events are ignored), stderr kept for
"Show details", an `error` event and a non-zero exit when a command fails.

- `Esp32Wizard` is the state machine behind the four steps (connect, system, model, try): the
  step and the board's look follow from what the board said (`probe`, `models`, `status`), not
  from a history. One command at a time runs on the port (a mutex); only `ports --json`, which
  opens nothing, runs beside it, every 1.5 s while the screen is shown. A port missing from two
  looks in a row is an unplugged board: the command that ran is stopped and the wizard waits for
  it. Every command can be cancelled; a story and an install are asked to stop with a `stop` line
  on stdin, as the contract asks (an install ends between two pieces, the board back on its old
  model, and is stopped as any other command when it has not ended 20 s later). A Wi-Fi password is the first line of `wifi --ssid … --password-stdin`'s stdin,
  never an argument.
- Commands: `probe`; `flash --firmware <bundle> [--erase-all]` (all of it erased when the board
  ran something else, an update otherwise); `models --hub <bundle>`; `install <id> --hub <bundle>
  [--erase]` (`--erase` on an empty store), or `use <id>` for a model the store holds whole;
  `ask -- <prompt>`; `wifi --scan|--ssid|--off|--ap`; `reboot`; `erase`. Error codes become a
  title and what to do (`Esp32Wizard.explain`), with hints for the computer's OS.
- Wi-Fi: the firmware's `wifi.mode` (`sta`, `sta+ap`, `ap`, `off`; `station` read as `sta`) is
  read into `WifiMode`. `sta` and `sta+ap` mean a saved network, joined or still tried (`sta+ap`
  once its own network came up after three failed tries): `WifiInfo.onNetwork` is a saved network
  with an address (only that network gives one), `WifiInfo.trying` one without, and the screen
  says which. A scan misses networks
  now and then, so the sheet gathers every look while it is open (`WifiSheet.merge`: nameless
  networks left out, one row a name at its strongest, the ones the last look missed kept and
  marked), and "Other network…" joins a name typed by hand.
- `SimulatedBoard` answers as the tool and a board do; the wizard's tests (fresh board, update,
  no board, port busy, unplugged mid-flash, cancel, a story and its stop, Wi-Fi) and the snapshot
  scenes run on it. `Esp32ProcessTest` runs the process side on a stand-in script.
  `Esp32RealBoardTest` (the wizard and the runner) and `Esp32RealUiTest` (the screens) run a real
  board with `CAVCHAT_ESP32_PORT` and `CAVCHAT_ESP32_DIR`; `CAVCHAT_ESP32_BLANK=1` empties its
  flash first (`erase-flash --yes`), `CAVCHAT_ESP32_SHOTS=<dir>` keeps a picture of each state, and
  `CAVCHAT_ESP32_WIFI_SSID` / `CAVCHAT_ESP32_WIFI_PASSWORD` make the UI test join that network
  through the Wi-Fi sheet.
- Bundling: `composeApp/esp32.json` (cav-esp32 0.2.3, `91359db`) pins the tool per target, the firmware files and the ESP32
  hub's static copy, with sha256 and size (copied verbatim from `<dist>/<commit>/esp32.json`).
  `prepareEsp32Desktop` takes them from `-Pcavchat.esp32.dist` (default
  `/Volumes/Data/cavcode-dist/esp32`), checks them and lays them out in the app's resources as
  the contract's `esp32/` (`cav-esp32`, `firmware/`, `models/`); without a pin it lays out
  nothing and the ESP32 card says the tool isn't in this build. `BuildConfig.ESP32_SHA256` is
  the tool's hash for this OS: `BundledEsp32` runs a private copy that hashes to it (as
  `BundledP2p` does), and packaging fails if it changes the tool's bytes. A debug build can use
  another bundle or dist folder named by `CAVCHAT_ESP32_DIR`.

### Launch options

`Launch.kt`: `--cavchat-route` (`tools`, `tools:converter`, `tools:esp32` among the routes), `--cavchat-model`, `--cavchat-prompt`, `--cavchat-download`,
`--cavchat-source` as launch arguments (desktop, iOS) or intent extras / `cavchat://open?...`
(Android). They set the first back stack and hand the prompt, once, to the chat. With
`--cavchat-catalog`, a launch download waits until that catalog is loaded
(`LaunchRequests.catalogReady`), so it fetches the model that catalog names.

## Platforms

| | Android | iOS | desktop |
|---|---|---|---|
| entry | `MainActivity` / `CavChatApplication` | `iosApp` (SwiftUI) → `MainViewController()` | `main.kt` |
| default source | `http://10.0.2.2:8787` | `http://127.0.0.1:8787` | `http://127.0.0.1:8787` |
| data dir | `filesDir` | `Documents` | `CAVCHAT_DATA_DIR` (or `IAG_DATA_DIR`) or the OS app-data folder, `CavChat` |
| account tokens | file in `noBackupFilesDir`, AES-GCM key in the Android Keystore | Keychain, this device only | `<data>/account.json`, mode 600 |
