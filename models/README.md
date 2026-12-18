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
| `tools/` | the scripts' helpers: `fetch.py` (download and check), `catalog.py`, `bins.sh` (builds `cavsdb` and `cavs-mesh`), `gguf_sizes.py` and `litertlm_sizes.py` (bytes by type and tensor group) |

Nothing here writes model files, keys or tokens into this repository. Everything goes under
`$IAG_DATA` (default `/Volumes/Data/iagallery`):

| path | what |
|---|---|
| `hf/<org>__<name>/` | originals from Hugging Face (about 64 GB) |
| `litertlm/<id>@<rev7>/` | Google's files, for the comparison (about 15 GB) |
| `pypi/misaki-0.9.4/` | the `misaki` wheel, for Kokoro's English lexicons |
| `hub/` | the CAVS DB repository (about 32 GB) |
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
| `runtime-pending` | stored, signed and served; no CAVS Mesh engine runs it yet (no entry now) |
| `system` | the platform's own service (Gallery's ML Kit TTS and ASR); nothing to download |

`tasks`, `defaults` and `minRamGb` are Gallery's, except where the runtime cannot yet do what
Gallery's entry asks (Gemma 3n's images and sounds; the GPU for Gemma 3n and for the speech
models, which run on the CPU). Gallery's speech models list no tasks; here they have `tts`.
Capabilities use the app's names. `bytes` is
what the repository holds for the entry's model (its stored objects; a device that has none of
it pulls about that much, less the transport's compression). `origin` is the repository and revision the weights
come from; `license.mustAccept` is true for the Gemma Terms of Use.

| entry | `model` | status |
|---|---|---|
| Gemma 4 E2B | `gemma-4-e2b-it` | ready: text, images and sounds (the towers, cavs-mesh #206 and #210) |
| Gemma 4 E4B | `gemma-4-e4b-it` | ready: text, images and sounds |
| EmbeddingGemma 2 | `embeddinggemma-2` | ready: text, images and sounds (cavs-mesh #202, #211); no video input as such (a video's frames are images) |
| EmbeddingGemma 300M | `embeddinggemma-300m` | ready: text (cavs-mesh #213). Not in Gallery 1.0.25; listed for the features that embed text (Decision Lab, Biosafety Docs) |
| Gemma 3n E2B, E4B | `gemma-3n-e2b-it`, `gemma-3n-e4b-it` | ready, text only (cavs-mesh #216): `llm_chat` and `llm_prompt_lab`. The runtime reads no towers of Gemma 3n yet, nor runs it on the GPU, so the entries list neither images nor sounds, and the CPU |
| Gemma 3 1B | `gemma-3-1b-it` | ready |
| Tiny Garden | `functiongemma-270m-it` | ready: the base FunctionGemma (Google's fine-tune is published only as a gated `.litertlm`) |
| Mobile Actions | `functiongemma-270m-mobile-actions` | ready |
| Magic touch | `magic-touch` | ready: the segment engine (cavs-mesh #207) |
| System TTS, System ASR | | system |
| Kokoro 82M | `kokoro-82m` | ready (cavs-mesh #212): English text, 54 voices; the other languages' voices take phonemes |
| PocketTTS 100M | `pocket-tts-en`, `-fr`, `-de`, `-es`, `-it`, `-pt`, `-nl` | ready (cavs-mesh #217): an entry for each language (Gallery has one for all seven); the English one keeps Gallery's id, `pocket-tts-100m` |
| Phonon 31M | `phonon-31m-en` | ready (cavs-mesh #217) |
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
| EmbeddingGemma 300M | `google/embeddinggemma-300m` (`57c266a`, gated) | `unsloth/embeddinggemma-300m` (`bfa3c84`), same weights (in `hf/unsloth__embeddinggemma-300m@bfa3c84`) | Gemma |
| Gemma 3n E2B | `google/gemma-3n-E2B-it` (`5e092eb`, gated) | `unsloth/gemma-3n-E2B-it` (`c4291af`), same weights | [Gemma Terms of Use](https://ai.google.dev/gemma/terms) |
| Gemma 3n E4B | `google/gemma-3n-E4B-it` (`c1221e9`, gated) | `unsloth/gemma-3n-E4B-it` (`45e9fb1`), same weights | Gemma |
| Gemma 3 1B | `google/gemma-3-1b-it` (`dcc83ea`, gated) | `unsloth/gemma-3-1b-it` (`5b11413`), same weights | Gemma |
| FunctionGemma 270M | `google/functiongemma-270m-it` (`39eccb0`, gated) | `unsloth/functiongemma-270m-it` (`79eaaa8`), same weights | Gemma |
| Mobile Actions | `litert-community/FunctionGemma_270M_Mobile_Actions` (`e2226c1`): FunctionGemma 270M fine-tuned on `google/mobile-actions`, F32 | itself | Gemma |
| Tiny Garden | published only as `litert-community/functiongemma-270m-ft-tiny-garden` (`.litertlm`, gated) | the base FunctionGemma | Gemma |
| Magic touch | `litert-community/MediaPipe-InteractiveSegmenter-MagicTouch` (`61de3ef`); the same bytes as Gallery's URL (`storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/magic_touch/int8/latest/…`, sha256 `38431bc6…`) | the `.task` itself | Apache 2.0 |
| Kokoro 82M | `hexgrad/Kokoro-82M` (`f3ff357`) | itself, with misaki's English lexicons: `data/{us,gb}_{gold,silver}.json` of the `misaki` 0.9.4 wheel on PyPI (sha256 `90e2eeb1…`, checked by `download.sh`) | Apache 2.0 (both) |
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
# Gemma 3n: its language model (cavs-mesh #216), the same recipe as Gemma 4 (below); the
# directory as published, vision and audio towers included, as #hf
cavs-mesh import hf/unsloth__gemma-3n-E2B-it --type Q4_K_M (same overrides) --name gemma-3n-e2b-it
cavsdb model import hub hf/unsloth__gemma-3n-E2B-it --name gemma-3n-e2b-it --representation hf
#   (and the same for gemma-3n-e4b-it)
# Gemma 3 1B: Q4_0, the token embedding in Q4_0 too (Google's file is int4 throughout)
cavs-mesh import hf/unsloth__gemma-3-1b-it --type Q4_0 --tensor-type token_embd=Q4_0 --name gemma-3-1b-it
# FunctionGemma and its Mobile Actions fine-tune: Q8_0, as Google's (q8) files
cavs-mesh import hf/unsloth__functiongemma-270m-it --type Q8_0 --name functiongemma-270m-it
cavs-mesh import hf/litert-community__FunctionGemma_270M_Mobile_Actions --type Q8_0 --name functiongemma-270m-mobile-actions
# EmbeddingGemma 2: Q8_0, its vision and audio towers kept (cavs-mesh #211); the whole
# directory as the representation #hf
cavs-mesh import hf/google__embeddinggemma-2 --type Q8_0 --name embeddinggemma-2
cavsdb model import hub hf/google__embeddinggemma-2 --name embeddinggemma-2 --representation hf
# EmbeddingGemma 300M: Q8_0, its Dense projections kept (cavs-mesh #213)
cavs-mesh import hf/unsloth__embeddinggemma-300m@bfa3c84 --type Q8_0 --name embeddinggemma-300m
# Parakeet: a container GGUF (cavs-mesh #205, #208) in Q8_0; the directory as published as #hf
cavs-mesh import hf/nvidia__parakeet-tdt-0.6b-v3 --type Q8_0 --name parakeet-tdt-0.6b-v3
cavsdb model import hub hf/nvidia__parakeet-tdt-0.6b-v3 --name parakeet-tdt-0.6b-v3 --representation hf
# Speech: container GGUFs (cavs-mesh #212, #217) in Q8_0, the precision cavs-mesh's tests
# check them in. Kokoro: its directory (config.json, kokoro-v1_0.pth, voices/) with misaki's
# English lexicons beside it (us_gold, us_silver, gb_gold, gb_silver .json, from the misaki
# 0.9.4 wheel), assembled in work/built/kokoro-82m
cavs-mesh import work/built/kokoro-82m --type Q8_0 --name kokoro-82m
# Pocket TTS: a model for each language, its voices in it
cavs-mesh import hf/kyutai__pocket-tts-without-voice-cloning/languages/english --type Q8_0 --name pocket-tts-en
#   (french fr, german de, spanish es, italian it, portuguese pt, dutch nl the same way)
cavs-mesh import hf/gradium__phonon-31m-en --type Q8_0 --name phonon-31m-en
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

### Choosing the quantization for Gemma 3n

cavs-mesh checked Gemma 3n's language model against `transformers` in Q8_0 (cavs-mesh #216:
the ten likeliest next tokens within 0.55 nats for E2B and 0.24 for E4B). In Q8_0, E2B is
4.78 GB and E4B 7.34 GB, larger than Google's int4 files with their towers (3.66 and 4.92 GB).
Measured as above (wikitext-2 test, 6 windows of 512 tokens, the same windows for every row),
the language model alone:

| model | file | size | perplexity |
|---|---|---|---|
| E2B | Q8_0 | 4.78 GB | 35.0 ± 4.0 |
| | Q4_K_M | 3.31 GB | 35.4 ± 4.0 |
| | **Q4_K_M, per-layer Q2_K, token Q4_K** | **2.18 GB** | **36.0 ± 4.1** |
| E4B | Q8_0 | 7.34 GB | 31.2 ± 3.6 |
| | Q4_K_M | 4.84 GB | 33.8 ± 4.0 |
| | **Q4_K_M, per-layer Q2_K, token Q4_K** | **3.55 GB** | **34.8 ± 4.2** |

Gemma 4's recipe is within the error of Q8_0 (3 % higher for E2B, 11 % for E4B) at 46 % and
48 % of its size, so it is the one imported. The towers are not converted yet (the runtime
does not read them); they are in each model's `#hf`, as published.

## Sizes: Google's files and ours

Ours is the model's stored bytes in the repository (`bytes` in the catalog).

| model | Google's file | bytes | ours | bytes |
|---|---|---|---|---|
| Gemma 4 E2B | `gemma-4-E2B-it.litertlm` (text, vision, audio, MTP) | 2,588,147,712 | text Q4_K_M + Q2_K/Q4_K, towers Q8_0 (v2) | 2,687,580,471 |
| Gemma 4 E4B | `gemma-4-E4B-it.litertlm` (text, vision, audio, MTP) | 3,659,530,240 | text Q4_K_M + Q2_K/Q4_K, towers Q8_0 (v2) | 4,295,293,727 |
| Gemma 3 1B | `gemma3-1b-it-int4.litertlm` | 584,417,280 | Q4_0 | 569,446,780 |
| Tiny Garden | `tiny_garden_q8_ekv1024.litertlm` | 288,964,608 | FunctionGemma Q8_0 | 291,569,680 |
| Mobile Actions | `mobile_actions_q8_ekv1024.litertlm` | 288,964,608 | Q8_0 | 291,569,526 |
| EmbeddingGemma 2 | `embeddinggemma-2-740m.litertlm` (text, image, audio) | 484,622,336 | Q8_0 with its towers (v4) / whole model as published (`#hf`) | 827,768,353 / 1,525,879,763 |
| EmbeddingGemma 300M | not in Gallery; `litert-community/embeddinggemma-300m` (`459f1d3`, gated) has mixed-precision `.tflite` files of 179,131,736 (256 tokens) to 195,912,440 bytes (2,048 tokens) | | Q8_0 | 333,608,863 |
| Gemma 3n E2B | `gemma-3n-E2B-it-int4.litertlm` (text, vision, audio) | 3,655,827,456 | text Q4_K_M + Q2_K/Q4_K (v3) / as published, BF16 with towers (`#hf`) | 2,165,039,187 / 10,918,654,022 |
| Gemma 3n E4B | `gemma-3n-E4B-it-int4.litertlm` (text, vision, audio) | 4,919,541,760 | text Q4_K_M + Q2_K/Q4_K (v3) / as published (`#hf`) | 3,529,219,492 / 15,739,789,619 |
| Kokoro 82M | `kokoro_int8_gpu_fp16.litertlm` | 294,750,530 | container GGUF Q8_0, 54 voices and misaki's lexicons | 296,862,747 |
| PocketTTS | `pocket_tts_int8.litertlm` (7 languages) | 760,061,960 | container GGUF Q8_0, English / all 7 | 169,543,001 / 948,567,718 |
| Phonon 31M | `phonon_int8.litertlm` | 87,205,888 | container GGUF Q8_0 / Gradium's own `model.q8.gguf` (`#q8_0`) | 56,298,444 / 64,517,563 |
| Parakeet TDT 0.6B v3 | `parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm` | 614,588,752 | container GGUF Q8_0 / as published (`#hf`) | 669,229,675 / 2,509,540,276 |
| Magic touch | `interactive_segmentation.task` | 30,525,312 | container GGUF / the `.task` as a file | 34,395,983 / 30,525,312 |

The text models alone (version 1 of each Gemma 4, before the towers) were 2,165,771,453 and
3,770,268,888 bytes. In E2B's GGUF (measured on the file) the text model is 2,151.3 MB, the
vision tower 194.5 MB (161.7 of it Q8_0, 32.6 BF16) and the audio tower 326.8 MB (326.2 Q8_0).
Google's file holds 221.2 MB of vision and 100.0 MB of audio: its audio encoder is about a
third of ours, so the towers are where our Gemma 4 is now larger than Google's. Gemma 3n's
are smaller than Google's files because they hold the language model alone (Google's has the
vision and audio encoders too); its towers are stored as published in `#hf` until the runtime
reads them. Of Kokoro's 296.9 MB, misaki's lexicons are 12.6 MB and the voices 28.2 MB; of
EmbeddingGemma 300M's 333.6 MB, the token embedding (262,144 × 768, Q8_0) is 213.9 MB. Each Pocket TTS language is a
separate model of its own weights (English 8 voices, the others 2); PocketTTS in all seven
languages is 948.6 MB against Google's 760.1 MB.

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
| `gemma-3n-e2b-it` (v3, cavs-mesh `c77005e`) | 2,129.8 MB | 2.17 GB | The capital of France is Paris. |
| `gemma-3n-e4b-it` (v3) | 3,491.5 MB | 3.56 GB | The capital of France is Paris. |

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

The data directory held the pulled repository objects and the tensors materialized from them,
so it was about twice the model; since cavs-mesh #214 (Gemma 3n's rows above, and the speech
and embedding models below) it is about the model's size. The two FunctionGemma models answer with a function call, which
CAVS Mesh returns as a tool call (cavs-mesh #204), not as text: `cavs-mesh run` prints an empty
answer for them. Their tokens, from the same GGUF with mesh-native's `run` example:
`<start_function_call>call:turn_on_flashlight{}<end_function_call>` for "Turn on the
flashlight" with that function declared, from both.

Gemma 3n asked for a haiku about the sea (greedy, 120 tokens at most):

| model | answer |
|---|---|
| `gemma-3n-e2b-it` | Blue waves crash and roar, / Salty air, a timeless peace, / Deep secrets reside. |
| `gemma-3n-e4b-it` | Blue waves crash and roar, / Salty air and sun-kissed skin, / Peaceful, vast ocean. |

The speech models, each from the served repository into an empty data directory
(`cavs-mesh run <model> "<text>" --out x.wav [--voice <voice>]`, `signed-by` required), each WAV
then transcribed by `parakeet-tdt-0.6b-v3` from the same server. Every file is 24 kHz, mono,
16-bit:

| model | voice | text | speech | Parakeet hears | pulled |
|---|---|---|---|---|---|
| `kokoro-82m` | `af_heart` (default) | Hello! This is Kokoro, speaking from the CAVS Mesh runtime on this computer. | 5.55 s | Hello, this is Kakoro, speaking from the CAVS mesh runtime on this computer. | 261.2 MB |
| | `bf_emma` | Good morning. The weather today is cloudy, with a chance of rain. | 4.08 s | Good morning, the weather today is cloudy with a chance of rain. | |
| `pocket-tts-en` | `alba` (default) | Hello! This is Pocket TTS, speaking from the CAVS Mesh runtime on this computer. | 5.04 s | Hello, this is Pocket TTS, speaking from the Cavs mesh runtime on this computer. | 153.1 MB |
| | `marius` | The quick brown fox jumps over the lazy dog. | 3.28 s | the same | |
| `pocket-tts-fr` | `estelle` (default) | Bonjour, ceci est un essai de synthèse vocale sur cet ordinateur. | 3.36 s | the same | 118.7 MB |
| `pocket-tts-de` | `juergen` (default) | Guten Tag, dies ist ein Test der Sprachausgabe auf diesem Computer. | 4.24 s | the same | 117.2 MB |
| `pocket-tts-es` | `lola` (default) | Hola, esta es una prueba de síntesis de voz en este ordenador. | 4.40 s | the same | 116.5 MB |
| `pocket-tts-it` | `giovanni` (default) | Ciao, questa è una prova di sintesi vocale su questo computer. | 4.00 s | the same | 115.0 MB |
| `pocket-tts-pt` | `rafael` (default) | Olá, este é um teste de síntese de voz neste computador. | 3.52 s | … nesse computador. | 117.0 MB |
| `pocket-tts-nl` | `daan` (default) | Hallo, dit is een test van spraaksynthese op deze computer. | 3.84 s | the same | 115.0 MB |
| `phonon-31m-en` | `default` | Hello! This is Phonon, speaking from the CAVS Mesh runtime on this computer. | 5.44 s | Hello, this is Phonon, speaking from the CAS mesh runtime on this computer. | 53.3 MB |

On the CPU of a busy M5 Pro, Kokoro spoke at 0.20–0.22 of real time, Pocket TTS at
0.06–0.10 and Phonon at 0.08. Pocket TTS and Phonon refuse a speed other than 1.

The embedding models through mesh-embedded (`Mesh::embed`), `signed-by` required:

| model | inputs | cosine | pulled | data directory |
|---|---|---|---|---|
| `embeddinggemma-300m` | "The cat sits on the mat.", "A kitten is resting on a rug.", "Stock markets fell sharply today." | cat–kitten 0.695, cat–markets 0.159, kitten–markets 0.125 (768 dimensions, unit length) | 326,882,495 bytes | 0.34 GB |
| `embeddinggemma-2` v4 | `shapes.png`; "a red circle, a blue square and a green triangle"; "a photo of a dog on a beach" | the image and the shapes 0.789, the image and the dog 0.510 | 605,301,394 bytes | 0.84 GB |
| | `speech.wav`; "The quick brown fox jumps over the lazy dog."; the dog | the sound and its words 0.886, the sound and the dog 0.633 | 0 | |

## Deduplication

Measured with `cavsdb model stats` and `cavsdb stats` on the repository:

| models | shared | note |
|---|---|---|
| FunctionGemma 270M and its Mobile Actions fine-tune (Q8_0) | 2,560 bytes (1 of 21 components) | the fine-tune changed every weight tensor. With `--delta-against functiongemma-270m-it` (a scratch repository, tensors stored whole) 67 small tensors became deltas (122.5 KiB to 2.2 KiB) and 42 were unchanged; the large ones were not worth a delta: 529 MiB stored either way |
| Gemma 4 E2B and E4B, with towers (v2) | 482,077,312 bytes (29 components; 17.9 % of E2B, 11.2 % of E4B) | the towers. The text models share nothing (1,024 bytes as v1); the towers are the same in both originals (751 of 752 audio tensors, 609.7 MB in BF16, and 658 of 659 vision tensors, 334.7 MB, with the same sha256). Importing E4B v2 after E2B v2 wrote 6 new objects; the other 584 were there already (its text model from v1, its towers from E2B). On a device that has E2B v2, pulling E4B v2 fetched 3,744,822,358 bytes instead of 4,061,324,200: 316.5 MB less |
| Gemma 3n E2B and E4B (text GGUFs, v3) | 359,144,586 bytes in 6 whole components (16.5 % of E2B, 10.1 % of E4B); 1.01 GiB counting the chunks inside tensors | the whole components: the token embedding (302.3 MB), the two AltUp projections (25.2 MB each), the tokenizer and two norms. E2B is nested in E4B (MatFormer), so many of E4B's other tensors hold E2B's rows too: in a scratch repository, E4B's 3.30 GiB added 2.29 GiB of unique data to E2B's 2.02 GiB. On a device that has E2B, pulling E4B fetched 2,449.9 MB instead of 3,491.5 MB (1,041.6 MB less); the two in one data directory take 5.15 GB |
| Gemma 3n E2B and E4B (as published, `#hf`) | 1,671,895,396 bytes (6 components) | 15.3 % of E2B, 10.6 % of E4B |
| EmbeddingGemma 2 and Gemma 4 (E2B, E4B) | 321,437,568 bytes (12 components) | EmbeddingGemma 2's audio tower is Gemma 4's (its 12 blocks, the same bytes in Q8_0) |
| EmbeddingGemma 300M and Gemma 3 1B | 6,510,696 bytes | the tokenizer |
| Gemma 3 1B and the rest | 0 | |
| PocketTTS, 7 languages | 22,565,636 bytes (9 components) that every language shares | 7 models, 948.6 MB of stored objects |
| Phonon's container and Gradium's own `#q8_0` | 0 | two quantizations of the same weights |
| Parakeet container and its `#hf` | 30,720 bytes | |
| the whole repository | 39.39 GiB logical, 36.97 GiB unique (dedup 1.07x), 29.46 GiB on disk (compression 1.25x, 1.34x in all) | |

The first versions of Kokoro and of the Pocket TTS languages (their checkpoints repacked as
safetensors, which no engine reads) were pruned once the container GGUFs replaced them
(`cavsdb model prune --keep 1 --gc`): the store went from 30.46 to 29.46 GiB.

Little is shared because Gallery's models are mostly unrelated weights; where they are related
(fine-tunes), the fine-tune touched every tensor.

Google's own update of Gemma 4, the new revisions of the same files that add MTP, stored in a
scratch CAVS DB repository with `cavsdb put-file` after the old ones: the E2B update added
57.7 MB of unique data (4.4 MB stored), the E4B update 11.6 MB (1.6 MB stored). Gallery
downloads the whole file again (2.58 GB, 3.65 GB).
