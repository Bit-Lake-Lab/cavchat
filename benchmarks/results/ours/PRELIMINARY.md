# Our side: first preliminary run (2026-12-18)

**Preliminary.** Other jobs (Rust and Gradle builds, other agents) kept the host's load
average between 26 and 82 the whole time. For part of the time Google's side ran
alongside ours (tool, image and audio cases on macOS and the simulator). Speeds
changed by up to 10x between neighbouring rows. These numbers show what works and
roughly where each side stands; they do not rank them. The tables with both sides are in
[../REPORT.md](../REPORT.md) (`python3 benchmarks/report.py`).

| file | platform | CAVS Mesh | what |
|---|---|---|---|
| `macos/20261218T015820.json` | macOS | b193f57 | everything: pulls, CPU and GPU (Metal), all prompts, quality, tools, media |
| `ios-simulator/20261218T022057.json` | iOS simulator | b193f57 | the same |
| `android-emulator/20261218T023900.json` | Android emulator | 0ca0b8c | the same, GPU through wgpu (Vulkan) |
| `macos/20261218T025809.json`, `ios-simulator/20261218T025847.json` | macOS, simulator | 0ca0b8c | pulls only, after #214 brought the data directory down to 1x |

Models from the CAVS DB server at `127.0.0.1:8787`, as re-imported by track D with their
towers: `gemma-4-e4b-it` (manifest `52c80871…`), `gemma-4-e2b-it` (`2cfa2611…`),
`functiongemma-270m-mobile-actions` (`b49d2c8c…`). Every pull required the
`signed-by` key of `keys/iagallery.key.pub`. Settings: greedy, 128 tokens, 1 warm-up
and 3 runs, median; prompt reuse off.

## What works where

| | macOS | iOS simulator | Android emulator |
|---|---|---|---|
| CPU | works | works | works, **without** the SVE workaround |
| GPU | works (Metal) | E2B works; **E4B fails** | works (wgpu over Vulkan) |
| images, audio (Gemma 4) | 5/5 both models, both devices | 5/5 where the model loads | 5/5 both models, both devices |
| Google's side, GPU | works | works | fails (no OpenCL; OpenGL not implemented) |

- **SVE2 on the emulator**: CAVS Mesh's native engine did not crash. It reports
  `neon, dotprod` there, has no SVE code, and every Android entry ran without the hwcap
  shim (`hwcap_shim: false`, no `sigill` entries). LiteRT-LM needs the shim on the
  same emulator.
- **E4B on the simulator's GPU**: `ensure` fails with `MESH-E-ENGINE: engine: native:
  unsupported: token_embd.weight is 377487360 bytes; a buffer on Apple iOS simulator
  GPU holds at most 268435456`. E2B fits. LiteRT-LM runs E4B on the same simulator GPU.
- **The emulator's GPU** works for us, for both models. LiteRT-LM's GPU backend fails
  there (see Google's side), so there is no Google pair for these rows.

## Download and storage

Bytes fetched from CAVS DB into an empty data directory, and the directory's size once
the model is ready (GB = 10^9 bytes):

| model | catalog | fetched | data dir, b193f57 | data dir, 0ca0b8c (#214) | Google: `.litertlm` | Google: LiteRT-LM cache |
|---|---|---|---|---|---|---|
| E4B | 4.30 | 4.06 | 8.37 | 4.31 (emulator 4.32) | 3.66 | 2.21 to 2.25 |
| E2B | 2.69 | 2.46 | 5.16 | 2.70 (emulator 2.71) | 2.59 | 0.79 to 0.82 |
| Mobile Actions 270M | 0.29 | 0.29 | 0.58 | 0.29 to 0.30 | gated | – |

- With #214, the data directory is the model once (1.06x to 1.10x the bytes fetched).
  Before, it was about 2x.
- Google's side stores the `.litertlm` plus LiteRT-LM's cache (the XNNPACK weight cache
  on CPU, compiled programs on GPU). After CPU and GPU runs that came to 5.9 GB for E4B
  and 3.4 GB for E2B.
- The fetched bytes are below the catalog's figure (4.06 against 4.30 GB for E4B). We
  did not look into why.
- Pull time from the local server, empty directory to loaded model, with 0ca0b8c:
  14.8 s (E4B) and 11.7 s (E2B) on macOS, 45.9 s and 19.2 s on the emulator. The
  phases `verify` and `materialize` now take no time of their own (0.0 s); with
  b193f57 they took 22 s and 13.5 s for E4B on macOS.

## Speed and memory (what stands out, all preliminary)

- **Prompt reuse**: by default, CAVS Mesh's native engine keeps 4 conversations and
  reuses a shared prefix even without a `session`. A first macOS run with the default
  read 1 of 137 prompt tokens on warm runs: TTFT was 0.2 s instead of 2.8 s. The harness
  now loads with `engine_args.sessions = 0`, and every run records `reused_tokens: 0`.
  We discarded the run made with reuse on.
- **Prefill**: ours reports more tokens per second than LiteRT-LM on the GPU in most
  rows. For example, macOS E2B GPU p128: 4357 against 1750 tok/s; macOS E4B GPU p512:
  2379 against 552 tok/s.
- **Decode on macOS GPU**: LiteRT-LM was ahead. E2B: 94 against 52 to 71 tok/s. E4B:
  56 against 31 to 43 tok/s.
- **Decode on the simulator's GPU (E2B)**: ours was ahead, 34 to 44 against 14 to
  16 tok/s.
- **Decode on the emulator's CPU** (Google with the shim): ours was ahead. E2B: 55 to
  66 against 9 to 22 tok/s. E4B p128: 25 against 13 tok/s.
- **Warm load**: ours is slower. LiteRT-LM's warm loads took 0.2 to 1.9 s on macOS,
  from its filled cache directory. Ours took 1.5 to 11 s for E2B and 2.4 to 29 s for E4B
  (the longest on the CPU while the host was at its busiest).
- **Memory**: ours uses more. On macOS the peak footprint was 1.9 GiB (E2B CPU) and
  3.2 to 3.4 GiB (E4B) for ours, against 0.3 to 0.8 GiB for LiteRT-LM, which maps its
  weights from the file. Peak RSS was 2.3 to 6.5 GiB for ours against 0.5 to 4.8 GiB.
  On an iPhone the footprint is what counts against the app's memory limit.
- **Images**: ours is slower. Our image turns took 2.2 to 21 s, of which `image_ms`
  (the vision tower alone) was 1.6 to 10.4 s. On macOS's GPU, our turns took 3.4 to
  9.5 s, and LiteRT-LM answered the same questions in 0.35 to 3.5 s. Audio turns were
  0.3 to 8 s for ours and 0.7 to 10 s for LiteRT-LM.

## Answers (greedy)

- Quality, 8 questions with one right answer: ours 7 or 8 of 8, Google 6 or 7 of 8.
  The answers differ between the sides because the weights differ (Google's `.litertlm`
  quantization against our conversion). E2B: ours got q02 (arithmetic, except on the
  emulator's CPU) and q11 (the weekday), and Google's E2B missed both. E4B: both sides
  missed q02.
- Gemma 4 tool calls: 5 of 6 fully right on both sides. On t06 ("next Tuesday", with
  today's date in the system message), Google's E2B and E4B and our E4B asked for the
  date. Our E2B called `create_event` with 2026-12-21, a Monday. We checked that
  LiteRT-LM's system message does reach the model: the same case with "answer in
  French" was answered in French, and with the date of next Tuesday spelled out it
  called the tool.
- Mobile Actions (FunctionGemma 270M, ours only): the right function in 8 of 8 cases,
  every argument right in 6. On m07 the title included the time; on m08 the location
  was "nearest pharmacy".
- Images and audio: 5 of 5 on every row that ran, on both sides.

## Not done here

- Google's Mobile Actions and Tiny Garden models are gated, so they have no rows.
- IA Gallery's own Benchmark screen is not on `main` yet; see
  [../../ours/README.md](../../ours/README.md#the-apps-benchmark-screen).
- A quiet-machine run of both sides (`benchmarks/run-all.sh --quiet-machine`).
