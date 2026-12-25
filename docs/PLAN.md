# CavChat — plan

CavChat (formerly IA Gallery) is a Compose Multiplatform app (Android, iOS, desktop) with the features of
Google AI Edge Gallery (1.0.25, 2026-12-17), running every model on BitLake Lab's own stack:

| layer | ours | Google's |
|---|---|---|
| storage and delivery of models | CAVS DB (content-addressed, deduplicated, signed, delta updates) | files on Hugging Face |
| runtime | CAVS Mesh native engine (pure Rust; CPU, GPU through wgpu: Metal/Vulkan) | LiteRT-LM (CPU/GPU/NPU) |
| SDK | cavs-kmp (Kotlin Multiplatform: Android, iOS, desktop) | LiteRT-LM Kotlin (Android) / Swift (iOS) |
| app | iagallery (Compose Multiplatform: Android, iOS, desktop) | Android (Compose) / iOS / macOS apps |

The SDK contract is `Bit-Lake-Lab/cavs-kmp` `docs/API.md`.

## Features (Gallery 1.0.25 → CavChat)

| Gallery feature | task id | models | what our stack needs |
|---|---|---|---|
| AI Chat (+ mic dictation, read aloud) | `llm_chat` | Gemma 4 E2B/E4B, Gemma 3n, Gemma 3 1B | streaming chat, sessions; ASR/TTS |
| Prompt Lab | `llm_prompt_lab` | same | sampling controls |
| Ask Image | `llm_ask_image` | Gemma 4, Gemma 3n | vision tower |
| Audio Scribe | `llm_ask_audio` | Gemma 4, Gemma 3n | audio tower |
| Agent Skills (skills, tools, JS, MCP) | `llm_agent_chat` | Gemma 4 | tool calling |
| Mobile Actions | `llm_mobile_actions` | FunctionGemma 270M (fine-tune) | function calling |
| Tiny Garden | `llm_tiny_garden` | FunctionGemma 270M (fine-tune) | function calling |
| Instant Media Search | `smart_album` | EmbeddingGemma-2 740M | embeddings |
| Video Moment Finder | `video_moment_finder` | EmbeddingGemma-2 | embeddings |
| Decision Lab (Dino Run, photo check) | `decision_lab` | EmbeddingGemma-2 | embeddings |
| Biosafety Docs (RAG) | — | EmbeddingGemma-2 + an LLM | embeddings + chat |
| XR Language Teacher | — | Gemma 4 | image + audio + TTS |
| Scrapbook (Magic touch) | `mp_scrapbook` | interactive segmenter | segmentation |
| TTS voices | `tts` | Kokoro 82M, PocketTTS 100M, Phonon 31M (+ system TTS) | TTS engine |
| ASR | `asr` | Parakeet TDT 0.6B (+ system ASR) | ASR engine |
| Model management, import, benchmark | — | all | catalog, progress, remove, timings |

## Tracks

| track | where | what |
|---|---|---|
| A. multimodal engine | cavs-mesh | Gemma 4 vision and audio towers in the native engine, exact against PyTorch |
| B. apps API + SDK | cavs-mesh `mesh-ffi`, cavs-kmp | the C ABI of `docs/API.md`, then the KMP SDK, published |
| C. app | iagallery | the Compose Multiplatform app, every feature above |
| D. models | iagallery `models/` | Gallery's models from their originals into a CAVS DB repository, signed, served; the catalog |
| E. engines beyond Gemma 4 | cavs-mesh | EmbeddingGemma-2, TTS, ASR, segmentation, Gemma 3n |
| F. comparison | iagallery `benchmarks/` | Google's stack against ours on the Android emulator, the iOS simulator and macOS |

## Conventions

- Every repo is private (`orelvis15/*`). Nothing about the model layer or Mesh is published
  until the patent filings say so.
- Work on branches, one PR per change, merged once its tests pass.
- Commits, PRs, branches, code and docs carry no attribution to tools or assistants.
- Devices: the Android emulator is the AVD `iag_api35` (arm64, 16 GB, 8 cores); the iOS
  simulator is `iag-iPhone` (iPhone 18 Pro, iOS 27.0). Always address them explicitly
  (`adb -s emulator-5554`, `xcrun simctl ... iag-iPhone`); never touch any other device.
- Model files and CAVS DB repositories live under `/Volumes/Data/iagallery/`, never in git.

## Comparison method (track F)

Same model (Gemma 4 E4B, and E2B), same device, same prompts, same settings:

- greedy decoding; prompts of 128, 512 and 1024 tokens; 128 tokens generated; 3 runs, median;
- time to first token, prefill tokens/s, decode tokens/s, load time (cold and warm), peak
  memory, download size, size on disk, app size, size of an update between model versions;
- quality: the same answers to a fixed question set, function-calling accuracy on Mobile
  Actions' cases, image and audio prompts;
- measured on a quiet machine (no builds running), each side run back to back.

Google's side: the Gallery 1.0.25 APK and LiteRT-LM on the Android emulator, LiteRT-LM on the iOS
simulator (through NeoMambi IA Chat's LiteRT-LM bridge), the Gallery for macOS on the desktop.
