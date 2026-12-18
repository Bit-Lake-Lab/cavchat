# Models

The models of Google AI Edge Gallery 1.0.25 (`model_allowlists/1_0_25.json`), rebuilt from the
weights Google converted them from, stored in a CAVS DB repository, signed, and served to the
app by `cavsdb serve`. The app reads `catalog.json`.

| file | what |
|---|---|
| `download.sh` | downloads the originals and Google's `.litertlm`/`.task` files at pinned revisions, checking every byte |
| `import.sh` | converts and imports them into the repository, signs every model, writes `catalog.json` |
| `serve.sh` | serves the repository (foreground) |
| `catalog.json` | the catalog the app reads: cavs-kmp `docs/API.md` §3 plus `status` |
| `sources.json` | every repository, revision and file `download.sh` fetches |
| `tools/` | the scripts' helpers: `fetch.py` (download and check), `catalog.py`, `bins.sh` (builds `cavsdb` and `cavs-mesh`), `st.py` (PyTorch checkpoints to safetensors), `gguf_sizes.py` and `litertlm_sizes.py` (bytes by type and tensor group) |

Nothing here writes model files, keys or tokens into this repository. Everything goes under
`$IAG_DATA` (default `/Volumes/Data/iagallery`):

| path | what |
|---|---|
| `hf/<org>__<name>/` | originals from Hugging Face (about 64 GB) |
| `litertlm/<id>@<rev7>/` | Google's files, for the comparison (about 15 GB) |
| `hub/` | the CAVS DB repository (about 25 GB) |
| `keys/iagallery.key` | the signing key (mode 600); `iagallery.key.pub` is its public half |
| `bin/` | `cavsdb` 0.18.0 and `cavs-mesh` at the commit `tools/bins.sh` pins, built on first use |
| `work/`, `state/`, `logs/` | intermediate files, import stamps, logs |

## Quick start

```sh
models/download.sh      # about 79 GB; idempotent, files already checked are kept
models/import.sh        # about 15 min on an M5 Pro; idempotent, unchanged imports are skipped
models/serve.sh         # http://127.0.0.1:8787, foreground
```

Requirements: Python 3 (standard library only), the `hf` CLI (`pip install huggingface_hub`;
curl is the fallback), a Rust toolchain (`~/.cargo/bin`), and git checkouts of cavs-db and
cavs-mesh (`CAVS_DB_SRC`, `CAVS_MESH_SRC`; the defaults are the ones under
`/Volumes/Data/repository/bitlakelab/cavs`). Gated repositories need `HF_TOKEN` from an
account that accepted their licence; without it `download.sh` skips them and says so. None of
the originals the import uses is gated (see "Sources").

`import.sh` refuses to run while `serve.sh` holds the repository: stop the server, import,
serve again.

## Serving

`models/serve.sh` runs `cavsdb serve` on the repository, in the foreground.

| variable | default | |
|---|---|---|
| `IAG_ADDR` | `127.0.0.1:8787` | where to listen |
| `IAG_TOKEN` | none | a bearer token; required for an address other than loopback |
| `IAG_OPEN` | | `1` allows a non-loopback address without a token (anyone on the network can then write to the repository too: `cavsdb serve` without a token serves every route, push and admin included) |

Reaching it:

| client | URL |
|---|---|
| desktop, iOS simulator | `http://127.0.0.1:8787` |
| Android emulator | `http://10.0.2.2:8787` (the emulator's alias for the host's loopback, so the default address works) |
| a phone on the LAN | `IAG_ADDR=0.0.0.0:8787 IAG_TOKEN=<token> models/serve.sh`, then `http://<host's LAN address>:8787` with the token (`--cavs-token` / `CAVSDB_TOKEN`, the SDK's token setting) |

**The source URL.** CAVS Mesh's `source` for `cavsdb serve` is the server's base URL, as above,
with nothing after it: the client calls `<source>/v1/...`. A CAVS DB Server (`cavsdb-server`,
several repositories) is reached at `https://<host>/r/<repo>` instead; that whole URL is the
source. A path is a local repository.

**Model references.** A model is named as the catalog's `model` says: `gemma-4-e4b-it`. A bare
name is its latest version; `name@v3` pins a version. `name@latest` is not "the latest": CAVS
Mesh reads it as a branch or tag named `latest`, which this repository does not have.

**Files.** Objects that are not models (the catalog, and Magic touch's `.task` as Google
publishes it) are file objects in the namespace `files`, served at `<source>/v1/objects/data?ns=files&key=<key>` with
byte ranges. The catalog is `<source>/v1/objects/data?ns=files&key=catalog.json`; `cavsdb
serve` does not serve `<source>/catalog.json`.

**Checking signatures.** Every model and representation is signed with `keys/iagallery.key`.
The public key is `keys/iagallery.key.pub`; a client checks it with
`--require "signed-by <public key>"` (CAVS Mesh) or the SDK's `requires`.

## The catalog

`catalog.json` follows cavs-kmp `docs/API.md` §3 field for field, plus `status`:

| status | meaning |
|---|---|
| `ready` | runs on the CAVS Mesh native engine from this repository (checked as below) |
| `runtime-pending` | stored, signed and served; no CAVS Mesh engine runs it yet |
| `system` | the platform's own service (Gallery's ML Kit TTS and ASR); nothing to download |

`tasks`, `defaults` and `minRamGb` are Gallery's; capabilities use the app's names. `bytes` is
what the repository holds for the entry's model (its stored objects; a device that has none of
it pulls about that much, less the transport's compression). `origin` is the repository and revision the weights
come from; `license.mustAccept` is true for the Gemma Terms of Use.

| entry | `model` | status |
|---|---|---|
| Gemma 4 E2B | `gemma-4-e2b-it` | ready: text, images and sounds (the towers, cavs-mesh #206 and #210) |
| Gemma 4 E4B | `gemma-4-e4b-it` | ready: text, images and sounds |
| EmbeddingGemma 2 | `embeddinggemma-2` | runtime-pending: CAVS Mesh embeds text with it (cavs-mesh #202), not yet images, audio or video, which Gallery's tasks need |
| Gemma 3n E2B, E4B | `gemma-3n-e2b-it`, `gemma-3n-e4b-it` | runtime-pending (no Gemma 3n engine yet) |
| Gemma 3 1B | `gemma-3-1b-it` | ready |
| Tiny Garden | `functiongemma-270m-it` | ready: the base FunctionGemma (Google's fine-tune is published only as a gated `.litertlm`) |
| Mobile Actions | `functiongemma-270m-mobile-actions` | ready |
| Magic touch | `magic-touch` | ready: the segment engine (cavs-mesh #207) |
| System TTS, System ASR | | system |
| Kokoro 82M | `kokoro-82m` | runtime-pending |
| PocketTTS 100M | `pocket-tts-en` (and `-fr`, `-de`, `-es`, `-it`, `-pt`, `-nl`) | runtime-pending |
| Phonon 31M | `phonon-31m-en` | runtime-pending |
| Parakeet TDT 0.6B v3 | `parakeet-tdt-0.6b-v3` | ready: the speech engine (cavs-mesh #209) |

`catalog.json` says `"source": "http://127.0.0.1:8787"`; a client on the Android emulator uses
`http://10.0.2.2:8787` for the same server.

## Sources and licences

The originals are the checkpoints Google converted Gallery's files from. Where Google's own
repository is gated, an ungated copy with the same weights is used; `download.sh` checks the
sha256 of every weight file against Google's (`same_weights_as` in `sources.json`; the HF API
gives LFS hashes of gated repositories too). Their configuration and tokenizer files differ
(the mirrors edit `tokenizer_config.json` and sometimes `tokenizer.json`); the converter reads
the mirror's.

| model | original (revision) | used | licence |
|---|---|---|---|
| Gemma 4 E2B | `google/gemma-4-E2B-it` (`4adf157`) | itself | Apache 2.0, [Gemma 4 licence](https://ai.google.dev/gemma/docs/gemma_4_license) |
| Gemma 4 E4B | `google/gemma-4-E4B-it` (`4ecc2ba`) | itself | Apache 2.0 |
| EmbeddingGemma 2 | `google/embeddinggemma-2` (`f9972ac`) | itself | Apache 2.0 |
| Gemma 3n E2B | `google/gemma-3n-E2B-it` (`5e092eb`, gated) | `unsloth/gemma-3n-E2B-it` (`c4291af`), same weights | [Gemma Terms of Use](https://ai.google.dev/gemma/terms) |
| Gemma 3n E4B | `google/gemma-3n-E4B-it` (`c1221e9`, gated) | `unsloth/gemma-3n-E4B-it` (`45e9fb1`), same weights | Gemma |
| Gemma 3 1B | `google/gemma-3-1b-it` (`dcc83ea`, gated) | `unsloth/gemma-3-1b-it` (`5b11413`), same weights | Gemma |
| FunctionGemma 270M | `google/functiongemma-270m-it` (`39eccb0`, gated) | `unsloth/functiongemma-270m-it` (`79eaaa8`), same weights | Gemma |
| Mobile Actions | `litert-community/FunctionGemma_270M_Mobile_Actions` (`e2226c1`): FunctionGemma 270M fine-tuned on `google/mobile-actions`, F32 | itself | Gemma |
| Tiny Garden | published only as `litert-community/functiongemma-270m-ft-tiny-garden` (`.litertlm`, gated) | the base FunctionGemma | Gemma |
| Magic touch | `litert-community/MediaPipe-InteractiveSegmenter-MagicTouch` (`61de3ef`); the same bytes as Gallery's URL (`storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/magic_touch/int8/latest/…`, sha256 `38431bc6…`) | the `.task` itself | Apache 2.0 |
| Kokoro 82M | `hexgrad/Kokoro-82M` (`f3ff357`) | itself | Apache 2.0 |
| PocketTTS | `kyutai/pocket-tts` (gated; different weights) | `kyutai/pocket-tts-without-voice-cloning` (`0fc1853`), Kyutai's own ungated release, with the voices Google's bundle carries | CC BY 4.0 |
| Phonon 31M | `gradium/phonon-31m-en` (`0a16041`) | itself | Apache 2.0 |
| Parakeet TDT 0.6B v3 | `nvidia/parakeet-tdt-0.6b-v3` (`541d1f9`) | itself | CC BY 4.0 |

Google's files, downloaded for the comparison, at the allowlist's revisions:
`litert-community/gemma-4-E2B-it-litert-lm` (`6e5c4f1`; `main` has since moved to `7fa1d78`,
which adds MTP), `litert-community/gemma-4-E4B-it-litert-lm` (`28299f3`; `main` is `9695417`),
`litert-community/embeddinggemma-2-740m-litert-lm`, `litert-community/Kokoro-82M`,
`litert-community/pocket-tts`, `litert-community/phonon-31m-en`,
`litert-community/parakeet-tdt-0.6b-v3` and Magic touch. Gated, not downloaded without a
token: `google/gemma-3n-E2B-it-litert-lm` and `google/gemma-3n-E4B-it-litert-lm` (manual
approval), `litert-community/Gemma3-1B-IT`, `litert-community/functiongemma-270m-ft-tiny-garden`
and `litert-community/functiongemma-270m-ft-mobile-actions` (automatic approval).

## Conversion

`import.sh` runs, per model:

```sh
# Gemma 4: Q4_K_M, the per-layer embedding table in Q2_K and the token embedding in Q4_K;
# the vision and audio towers kept, their matrices in Q8_0
cavs-mesh import hf/google__gemma-4-E2B-it --type Q4_K_M \
  --tensor-type per_layer_token_embd=Q2_K --tensor-type token_embd=Q4_K \
  --into hub --name gemma-4-e2b-it
cavs-mesh import hf/google__gemma-4-E4B-it --type Q4_K_M (same overrides) --name gemma-4-e4b-it
# Gemma 3 1B: Q4_0, the token embedding in Q4_0 too (Google's file is int4 throughout)
cavs-mesh import hf/unsloth__gemma-3-1b-it --type Q4_0 --tensor-type token_embd=Q4_0 --name gemma-3-1b-it
# FunctionGemma and its Mobile Actions fine-tune: Q8_0, as Google's (q8) files
cavs-mesh import hf/unsloth__functiongemma-270m-it --type Q8_0 --name functiongemma-270m-it
cavs-mesh import hf/litert-community__FunctionGemma_270M_Mobile_Actions --type Q8_0 --name functiongemma-270m-mobile-actions
# EmbeddingGemma 2: the text model in Q8_0; the whole directory as the representation #hf
cavs-mesh import hf/google__embeddinggemma-2 --type Q8_0 --name embeddinggemma-2
cavsdb model import hub hf/google__embeddinggemma-2 --name embeddinggemma-2 --representation hf
# Parakeet: a container GGUF (cavs-mesh #205, #208) in Q8_0; the directory as published as #hf
cavs-mesh import hf/nvidia__parakeet-tdt-0.6b-v3 --type Q8_0 --name parakeet-tdt-0.6b-v3
cavsdb model import hub hf/nvidia__parakeet-tdt-0.6b-v3 --name parakeet-tdt-0.6b-v3 --representation hf
# As published (safetensors): Gemma 3n, Phonon (with its own model.q8.gguf as #q8_0)
cavsdb model import hub hf/unsloth__gemma-3n-E2B-it --name gemma-3n-e2b-it
# Kokoro and PocketTTS: PyTorch checkpoints and voice files made safetensors first
#   (tools/st.py reads torch.save archives without PyTorch, refusing anything but tensors);
#   PocketTTS one model per language, its voices beside it as voices.<name>
cavsdb model import hub work/built/kokoro-82m --name kokoro-82m
# Magic touch: a container GGUF of both TFLite graphs (cavs-mesh #207), int8 kept as Q8_0;
# the .task itself as a file object too
cavs-mesh import litertlm/magic-touch@20260810/interactive_segmentation.task --type keep --name magic-touch
cavsdb put-file hub litertlm/magic-touch@20260810/interactive_segmentation.task \
  --ns files --key magic-touch/interactive_segmentation.task
# then: cavsdb model sign hub <every model and representation> --key keys/iagallery.key
```

`cavs-mesh import --tensor-type` was added for this (cavs-mesh #203). `tools/bins.sh` pins the
cavs-mesh commit the recipes need; the commit is part of each conversion's import stamp, so a
new converter converts again, and a model it writes the same stays at its version.

### Choosing the quantization for Gemma 4

Google's Gemma 4 files are mostly 2- and 4-bit. Parsed with `tools/litertlm_sizes.py` (MB):

| part | E2B (`6e5c4f1`) | E4B (`28299f3`) |
|---|---|---|
| token embedding | 100.7 (INT2) | 167.8 (INT2) |
| per-layer embeddings | 1,174.4 (INT4) | 704.6 (INT2) |
| decoder | 778.0 (INT2 383.8, INT4 351.5, INT8 41.3) | 2,197.9 (INT4 1,945.1, INT2 167.8, INT8 82.6) |
| text model | about 2,053 | about 3,070 |
| vision encoder + adapter | 216.5 + 4.7 | 216.5 + 7.9 |
| audio encoder + adapter | 90.6 + 9.4 | 90.6 + 15.7 |
| MTP drafter | 40.8 | 41.6 |
| file | 2,588.1 | 3,659.5 |

Plain llama-quantize rules keep the 2.35B (E2B) / 2.82B (E4B) parameter per-layer table in
Q6_K, so a "4-bit" Gemma 4 GGUF is far larger than Google's file. The candidates, measured
with the `perplexity` example of mesh-native (wikitext-2 test, 6 windows of 512 tokens,
the same windows for every row; ± is the standard error):

| model | file | size | perplexity |
|---|---|---|---|
| E2B | BF16 (the original) | 10.25 GB | 153.6 ± 21.6 |
| | Q4_K_M | 3.43 GB | 162.4 ± 22.9 |
| | Q4_0 | 3.36 GB | 173.0 ± 23.7 |
| | Q4_0, per-layer Q4_0 | 2.75 GB | 167.8 ± 22.8 |
| | Q4_0, per-layer Q2_K, token Q4_0 | 2.10 GB | 181.8 ± 24.8 |
| | **Q4_K_M, per-layer Q2_K, token Q4_K** | **2.17 GB** | **170.9 ± 24.1** |
| E4B | Q4_K_M | 5.33 GB | 59.8 ± 7.6 |
| | Q4_0 | 5.18 GB | 75.8 ± 9.9 |
| | Q4_0, per-layer Q4_0 | 4.46 GB | 77.1 ± 10.1 |
| | Q4_0, per-layer Q2_K, token Q4_0 | 3.62 GB | 83.3 ± 11.0 |
| | **Q4_K_M, per-layer Q2_K, token Q4_K** | **3.77 GB** | **64.3 ± 8.2** |

The chosen files are about the size of Google's (E2B 2.17 GB against 2.05 GB of text model in
Google's file; E4B 3.77 GB against 3.07 GB), and within the error of plain Q4_K_M at 63 % and
71 % of its size. The perplexities are high in absolute terms because the instruction-tuned
models read raw wikitext; they compare files, not models.

## Sizes: Google's files and ours

Ours is the model's stored bytes in the repository (`bytes` in the catalog).

| model | Google's file | bytes | ours | bytes |
|---|---|---|---|---|
| Gemma 4 E2B | `gemma-4-E2B-it.litertlm` (text, vision, audio, MTP) | 2,588,147,712 | text Q4_K_M + Q2_K/Q4_K, towers Q8_0 (v2) | 2,687,580,471 |
| Gemma 4 E4B | `gemma-4-E4B-it.litertlm` (text, vision, audio, MTP) | 3,659,530,240 | text Q4_K_M + Q2_K/Q4_K, towers Q8_0 (v2) | 4,295,293,727 |
| Gemma 3 1B | `gemma3-1b-it-int4.litertlm` | 584,417,280 | Q4_0 | 569,446,780 |
| Tiny Garden | `tiny_garden_q8_ekv1024.litertlm` | 288,964,608 | FunctionGemma Q8_0 | 291,569,680 |
| Mobile Actions | `mobile_actions_q8_ekv1024.litertlm` | 288,964,608 | Q8_0 | 291,569,526 |
| EmbeddingGemma 2 | `embeddinggemma-2-740m.litertlm` (text, image, audio) | 484,622,336 | text model Q8_0 / whole model as published (`#hf`) | 308,825,804 / 1,525,879,763 |
| Gemma 3n E2B | `gemma-3n-E2B-it-int4.litertlm` | 3,655,827,456 | as published (BF16) | 10,918,654,022 |
| Gemma 3n E4B | `gemma-3n-E4B-it-int4.litertlm` | 4,919,541,760 | as published (BF16) | 15,739,789,619 |
| Kokoro 82M | `kokoro_int8_gpu_fp16.litertlm` | 294,750,530 | as published (F32), 54 voices | 355,411,164 |
| PocketTTS | `pocket_tts_int8.litertlm` (7 languages) | 760,061,960 | as published (BF16), English / all 7 | 260,932,433 / 1,588,136,836 |
| Phonon 31M | `phonon_int8.litertlm` | 87,205,888 | as published / its `model.q8.gguf` (`#q8_0`) | 103,761,120 / 64,517,563 |
| Parakeet TDT 0.6B v3 | `parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm` | 614,588,752 | container GGUF Q8_0 / as published (`#hf`) | 669,229,675 / 2,509,540,276 |
| Magic touch | `interactive_segmentation.task` | 30,525,312 | container GGUF / the `.task` as a file | 34,395,983 / 30,525,312 |

The text models alone (version 1 of each Gemma 4, before the towers) were 2,165,771,453 and
3,770,268,888 bytes. In E2B's GGUF (measured on the file) the text model is 2,151.3 MB, the
vision tower 194.5 MB (161.7 of it Q8_0, 32.6 BF16) and the audio tower 326.8 MB (326.2 Q8_0).
Google's file holds 221.2 MB of vision and 100.0 MB of audio: its audio encoder is about a
third of ours, so the towers are where our Gemma 4 is now larger than Google's. The
runtime-pending models are stored as published; each will be converted to the precision its
engine runs when there is one.

## Checked on the native engine

Each `ready` LLM, from the served repository into an empty data directory, then one greedy
answer (`cavs-mesh run <model> --source http://127.0.0.1:8787 --data-dir <empty>
--require "signed-by <key>" --temperature 0 "What is the capital of France? Answer in one short
sentence."`), on an M5 Pro, CPU:

| model | pulled | data directory after | answer |
|---|---|---|---|
| `gemma-4-e2b-it` | 2,146.6 MB | 4.32 GB | The capital of France is Paris. |
| `gemma-4-e4b-it` | 3,741.6 MB | 7.52 GB | The capital of France is Paris. |
| `gemma-3-1b-it` | 557.1 MB | 1.13 GB | The capital of France is Paris. |
| `functiongemma-270m-it` | 285.0 MB | 0.58 GB | The capital of France is Paris. |
| `functiongemma-270m-mobile-actions` | 285.0 MB | 0.58 GB | a tool call (below) |

The signature was required and checked each time; a second run pulled nothing. (These are
version 1 of each Gemma 4, the text model; version 2, with the towers, is checked below.)

Gemma 4 with its towers, Parakeet and Magic touch, from the served repository through
mesh-embedded (`Mesh::ensure_with` on the native engine, then `chat` with OpenAI-style image
and audio parts, `transcribe` or `segment`), with `signed-by` required. The inputs are
cavs-mesh's test media: `shapes.png` (a red circle, a blue square and a green triangle) and
`speech.wav` ("The quick brown fox jumps over the lazy dog.", 2.7 s):

| model | asked | answer | pulled |
|---|---|---|---|
| `gemma-4-e2b-it` v2 | the image: "What shapes do you see in this image? Answer in one sentence." | I see a red circle, a blue square, and a green triangle in this image. | 318,792,793 bytes: the upgrade from v1 (text only) already on the device |
| | the sound: "Transcribe this audio." | The quick brown fox jumps over the lazy dog. | 0 |
| `gemma-4-e4b-it` v2 | the image | I see a red circle, a blue square, and a green triangle. | 323,488,926 bytes: the upgrade from v1 |
| | the sound | The quick brown fox jumps over the lazy dog. | 0 |
| `parakeet-tdt-0.6b-v3` | `speech.wav` | The quick brown fox jumps over the lazy dog. | 667,405,578 bytes |
| `magic-touch` | `shapes.png`, a tap on the circle | a mask covering 10.5 % of the picture (the circle is 10.2 %) | 30,715,285 bytes |

An upgrade pulls the towers alone: the text model did not change, so its objects are already
on the device. The data directories after: E2B 5.19 GB (v1 and v2 together; the text tensors are
the same), E4B 8.40 GB, Parakeet 1.34 GB, Magic touch 66 MB.

The data directory holds the pulled repository objects and the tensors materialized from them,
so it is about twice the model. The two FunctionGemma models answer with a function call, which
CAVS Mesh returns as a tool call (cavs-mesh #204), not as text: `cavs-mesh run` prints an empty
answer for them. Their tokens, from the same GGUF with mesh-native's `run` example:
`<start_function_call>call:turn_on_flashlight{}<end_function_call>` for "Turn on the
flashlight" with that function declared, from both.

## Deduplication

Measured with `cavsdb model stats` and `cavsdb stats` on the repository:

| models | shared | note |
|---|---|---|
| FunctionGemma 270M and its Mobile Actions fine-tune (Q8_0) | 2,560 bytes (1 of 21 components) | the fine-tune changed every weight tensor. With `--delta-against functiongemma-270m-it` (a scratch repository, tensors stored whole) 67 small tensors became deltas (122.5 KiB to 2.2 KiB) and 42 were unchanged; the large ones were not worth a delta: 529 MiB stored either way |
| Gemma 4 E2B and E4B, with towers (v2) | 482,077,312 bytes (29 components; 17.9 % of E2B, 11.2 % of E4B) | the towers. The text models share nothing (1,024 bytes as v1); the towers are the same in both originals (751 of 752 audio tensors, 609.7 MB in BF16, and 658 of 659 vision tensors, 334.7 MB, with the same sha256). Importing E4B v2 after E2B v2 wrote 6 new objects; the other 584 were there already (its text model from v1, its towers from E2B). On a device that has E2B v2, pulling E4B v2 fetched 3,744,822,358 bytes instead of 4,061,324,200: 316.5 MB less |
| Gemma 3n E2B and E4B (as published) | 1,671,895,396 bytes (6 components) | 15.3 % of E2B, 10.6 % of E4B |
| Gemma 3 1B and the rest | 0 | |
| PocketTTS, 7 languages | 40,108,674 bytes (17 components) that every language shares | 7 models, 1,588 MB of stored objects, 1,090 MB on disk |
| Phonon and its `#q8_0` | 23,808,132 bytes | 36.9 % of the q8_0 |
| Parakeet container and its `#hf` | 30,720 bytes | |
| the whole repository | 34.83 GiB logical, 32.88 GiB unique (dedup 1.06x), 25.04 GiB on disk (compression 1.31x, 1.39x in all) | |

Little is shared because Gallery's models are mostly unrelated weights; where they are related
(fine-tunes), the fine-tune touched every tensor.

Google's own update of Gemma 4, the new revisions of the same files that add MTP, stored in a
scratch CAVS DB repository with `cavsdb put-file` after the old ones: the E2B update added
57.7 MB of unique data (4.4 MB stored), the E4B update 11.6 MB (1.6 MB stored). Gallery
downloads the whole file again (2.58 GB, 3.65 GB).
