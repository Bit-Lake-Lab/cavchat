# IA Gallery — architecture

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
- **The SDK switch is one place.** `iag.sdk` in `gradle.properties` selects the shim, a
  composite build of `../cavs/cavs-kmp`, or the published artifacts (`composeApp/build.gradle.kts`);
  the published cavs-kmp 0.1.0 is the default. Model references are bare names (`gemma-3-1b-it`):
  the source has no `latest` tag.
- **The catalog lives on the source.** It is bundled (`models/catalog.json`) and refreshed from the
  CAVS DB server, where it is the object `catalog.json` in namespace `files`
  (`<source>/v1/objects/data?ns=files&key=catalog.json`).
- **Capabilities gate features.** A catalog entry lists `tasks` and `capabilities` (`text`,
  `image`, `audio`, `tools`, `thinking`, `embed`, `embed_image`, `transcribe`, `speak`,
  `segment`). A feature shows its full UI and says "not supported by this model yet" until a
  model with the capability is in the catalog.
- **State on disk.** Settings, conversations and indexes are JSON files in the platform's data
  directory (Android `filesDir`, iOS `Documents`, desktop `~/Library/Application Support/IA
  Gallery`). The runtime keeps its CAVS DB store under `<data>/mesh`.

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
- **Messages.** Markdown (multiplatform-markdown-renderer), collapsible thinking, copy, share
  (Android share sheet, iOS activity sheet, desktop clipboard) and a stats card per answer.

### Ask Image and Audio Scribe

Both are the chat screen with attachments. Ask Image takes photos from the gallery (Android
photo picker, iOS PHPicker), the camera (Android and iOS) or a file (desktop), normalized to
JPEG/PNG of at most 2048 px. Audio Scribe takes an audio file (decoded to 16-bit mono WAV:
MediaCodec, AVAudioFile, Java Sound) or a recording from the microphone (`media/Audio.kt`:
AudioRecord, AVAudioRecorder, a Java Sound line; 16 kHz mono, at most 30 s), with starter
prompts to transcribe, translate or summarize. Clips play back in the conversation.

**Gating.** A feature needs the model's catalog capability (`image`, `audio`); without it the
screen says "not supported by this model yet". The catalog can list a capability the runtime
does not run yet: `engine/RuntimeSupport` learns that from the runtime's answer to the first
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

### Launch options

`Launch.kt`: `--iag-route`, `--iag-prompt`, `--iag-download`, `--iag-engine`, `--iag-source`
as launch arguments (desktop, iOS) or intent extras / `iagallery://open?...` (Android). They
set the first back stack and hand the prompt, once, to the screen the route opened.

## Platforms

| | Android | iOS | desktop |
|---|---|---|---|
| entry | `MainActivity` / `IaGalleryApplication` | `iosApp` (SwiftUI) → `MainViewController()` | `main.kt` |
| default source | `http://10.0.2.2:8787` | `http://127.0.0.1:8787` | `http://127.0.0.1:8787` |
| data dir | `filesDir` | `Documents` | `IAG_DATA_DIR` or the OS app-data folder |
