# Benchmarks: Google's stack against ours

Same model, same device, same prompts, same settings, run back to back. This folder holds
the shared prompt set, the runner for each side, the raw results and the tool that puts
them side by side.

| side | storage and delivery | runtime | SDK | app |
|---|---|---|---|---|
| Google | `.litertlm` files on Hugging Face | LiteRT-LM v0.21.0 | LiteRT-LM C API 1.2.0 (what the Kotlin and Swift SDKs wrap) | AI Edge Gallery 1.0.25 (Android) |
| ours | CAVS DB (the repository `models/serve.sh` serves) | CAVS Mesh native engine | CAVS Mesh C ABI (what cavs-kmp wraps) | CavChat |

Models: Gemma 4 E4B and E2B. Google's files are the ones Gallery 1.0.25 downloads
(`litert-community/gemma-4-E{4,2}B-it-litert-lm` at the commits of its allowlist);
ours are converted from the same Gemma 4 release by track D. On our side only, also
FunctionGemma 270M Mobile Actions (Google's is gated; see `prompts/tools/README.md`).

Both sides drive their runtime through its C API from a small C harness
(`google/harness/litert_bench.c`, `ours/harness/mesh_bench.c`), the same way on every
platform: a host process on macOS, `simctl spawn` on the iOS simulator, `adb shell` on
the Android emulator. Each side also drives its app's own Benchmark screen: Gallery's
on Android (Gallery has no Benchmark screen on the iOS simulator or macOS), CavChat's
on all three platforms.

## Layout

```
benchmarks/
  README.md            this file: method, layout, final run
  run-all.sh           both sides, one platform at a time, then results/REPORT.md
  report.py            Markdown tables from result files, both sides side by side
  common/minijson.h    the small JSON helpers both harnesses share
  common/memsample.h   memory split (anon / file-backed / footprint) and its sampler, both harnesses
  common/procmem.py    an Android app's memory, sampled on the device (both app drivers)
  prompts/             the shared prompt set (both sides use these files, unchanged)
    perf/p128.txt  p512.txt  p1024.txt   user turns of exactly 128/512/1024 tokens
    quality/questions.jsonl              12 fixed questions (answers compared, not timed)
    tools/gemma4.jsonl                   6 tool-calling cases (both sides)
    tools/mobile_actions.jsonl           8 Mobile Actions cases (ours: FunctionGemma)
    media/cases.jsonl + PNG, WAV         3 image and 2 audio questions
    manifest.json      token counts (Gemma 4 tokenizer), sha256 of every prompt
    make_prompts.py    how the perf prompts were cut from source/passage.txt
  google/              Google's side: scripts, harness, Gallery driver, README
  ours/                our side: scripts, harness, README
    app/               CavChat: build-app.sh (build, install), iag_bench.py (its Benchmark screen)
  results/
    REPORT.md                            the side-by-side report (report.py)
    google/<platform>/<timestamp>.json   raw results, one file per platform run
    ours/<platform>/<timestamp>.json     same layout, written by our runner
    preliminary/                         the busy-machine runs before the final run (not in REPORT.md)
```

Platforms (directory names): `android-emulator` (AVD `iag_api35`, emulator-5554),
`ios-simulator` (`iag-iPhone`), `macos` (the host Mac).

## Method

These rules hold for both sides.

- **Prompts**: `prompts/perf/p128.txt`, `p512.txt`, `p1024.txt`, sent as one user turn
  through the model's own chat template (thinking off). The counts are Gemma 4 tokens of
  the text alone; the template adds the same 9 tokens on both sides (LiteRT-LM reports
  137, 521 and 1033 prefill tokens).
- **Decoding**: greedy, at most 128 generated tokens. The prompts ask for a long report,
  so every run so far produced the full 128; the result files record the real count.
- **Runs**: one process per model, backend and prompt; the model is loaded once, 1
  warm-up run, then 3 measured runs, each in a fresh conversation; the median is
  reported.
- **Metrics** (names in the result files):
  - `ttft_s`: time from sending the message to the first streamed text, wall clock;
  - `prefill_tps`: prompt tokens (template included) per second of prefill;
  - `decode_tps`: (generated tokens - 1) / time from the first to the last streamed token;
  - `load_s`: engine creation. `cold_load` entries use an empty runtime cache directory
    (and the OS page cache dropped where the platform allows it); `prompt` entries load
    with the cache already filled (warm);
  - `peak_rss_bytes`: peak resident memory of the process (`VmHWM` on Android,
    `ru_maxrss` / `/usr/bin/time -l` on macOS and the iOS simulator), and
    `peak_footprint_bytes` on Apple platforms (the figure iOS uses for its memory limit);
  - `peak_anon_bytes`, `peak_file_bytes`: the resident peak split into pages the process
    owns and pages of mapped files (`memory_split` in the raw output,
    `common/memsample.h`). Both runtimes map the weights, so RSS alone mixes the two;
  - sizes: model download size, size on disk (model plus runtime caches), app size.
- **Engine-reported numbers**: Google's side also stores what LiteRT-LM's BenchmarkInfo
  says (`engine.*` in the raw runs) and runs LiteRT-LM's own benchmark mode
  (`synthetic` entries: N synthetic prefill tokens, 128 decoded), which is what the
  Gallery app's Benchmark screen measures.
- **Quality**: the 12 questions of `prompts/quality/questions.jsonl`, greedy, up to 256
  tokens, answers stored verbatim (`quality` entries). `report.py` marks the eight
  questions that have one right answer.
- **Tool calls** (`tools` entries): `prompts/tools/*.jsonl`, one greedy turn per case
  with OpenAI-format tools; the whole assistant message is stored, and `report.py`
  scores the function name and the expected arguments
  ([prompts/tools/README.md](prompts/tools/README.md)).
- **Images and audio** (`media` entries): `prompts/media/cases.jsonl`, one greedy turn
  per case with the file and a question. Ours sends OpenAI content parts (`image_url`
  as a data URI, `input_audio` as base64 WAV); LiteRT-LM takes the file's path in the
  Conversation message, with its vision encoder on the row's backend and audio on the
  CPU. The PNGs and WAVs are made by `prompts/media/make_media.py`. The first image case
  and the first sound case run once before the rest, as `first:<id>`. These turns
  include the first use of the vision or audio encoder, which both runtimes prepare
  lazily. The report shows them apart from the warm turns.
- **App level** (`gallery_app`, `iag_app` entries): each app's own Benchmark screen,
  driven by a script. Both load the model again before every run, no warm-up, 3 runs,
  prefill 128/512/1024, decode 128. Gallery feeds synthetic tokens without a template;
  CavChat sends the real prompt through the template (N + 9 tokens). App memory on
  Android comes from the same on-device sampler for both apps. App sizes are in
  `app_size` entries.
- **Download and storage** (ours, `pull` and `data_dir` entries): bytes fetched from
  CAVS DB, time per phase (resolve, fetch, verify, materialize, load), the data
  directory's size after the pull and after the runs. Google's side records the
  `.litertlm` size (what Gallery downloads) and LiteRT-LM's cache directory.
- **Machine state**: every result file records the host's load average and busiest
  processes at start and end, and a `load_note`. Every harness and app run also stores
  `host_load` before and after: the load average, and the CPU of programs other than the
  benchmark (`others_pcpu`). Not counted: this runner's children, the emulator, the
  simulator and the apps under test. `report.py` shows the highest of each per block.
  Numbers taken while other jobs ran are marked PRELIMINARY and must not be compared with
  a quiet run.

## Final run

On a quiet machine (no builds, no other agents; the emulator and the simulator booted,
nothing else running on them), one side right after the other:

```sh
models/serve.sh &                                 # the CAVS DB server our side pulls from
benchmarks/run-all.sh --quiet-machine             # both sides, then results/REPORT.md
```

`run-all.sh` fetches Google's files, builds both harnesses and CAVS Mesh's library, and
builds and installs CavChat (`ours/app/build-app.sh`; `NO_APP=1` skips both apps).
Then it runs Google's side and ours on macOS, then on the iOS simulator, then on the
Android emulator (with the Gallery app). Each side also runs alone
(`benchmarks/google/run-all.sh`, `benchmarks/ours/run-all.sh`), and
`python3 benchmarks/report.py` prints every result file, the newest entry winning
where two files measured the same thing.

Details, flags and known limits are in [google/README.md](google/README.md) and
[ours/README.md](ours/README.md). The final numbers are in
[results/REPORT.md](results/REPORT.md), and what they mean is in
[../docs/COMPARISON.md](../docs/COMPARISON.md). The earlier busy-machine runs, and their
report and notes, are kept in [results/preliminary/](results/preliminary/). `report.py`
does not read them.

The final run of 2026-12-18 had two passes:

- **First pass, 11:45–13:04.** `run-all.sh --quiet-machine`. Google's E4B on the macOS GPU
  decoded at half the speed it reached later, with no CPU load to explain it: something
  else was using the GPU.
- **Second pass, 13:08–15:20.** Every block was run again with the same scripts, block by
  block, and some a third time where another job's build showed up in `host_load`.

Every row of the report comes from the second pass: the first pass's files are still in
`results/`, listed as "every entry replaced by a newer file". The blocks where a build
still ran at some point are named in the report's host-load table.

## Result files

The runs of 2026-12-18 and before were made when the app was called IA Gallery: their
files name it that way, with the package `com.bitlakelab.iagallery`, launch keys
`--iag-*` and the result format `iagallery-benchmark/1`. The app is now CavChat
(`com.bitlakelab.cavchat`, `--cavchat-*`, `cavchat-benchmark/1`); the scripts drive the new
names, and the `iag_app` entry kind and the `IAG_*` variables of the scripts keep theirs.

Both runners write the same top-level keys (`side`, `platform`, `started_at`,
`runtime`, `models`, `method`, `host`, `host_at_end`, `load_note`, `entries`). Entries
carry `model`, `backend` and `kind`:

| kind | side | what |
|---|---|---|
| `cold_load` | both | first load (empty runtime cache / page cache dropped), one 128-token run |
| `prompt` | both | warm load, 1 warm-up + 3 runs of one prompt, median |
| `synthetic` | Google | LiteRT-LM's benchmark mode (what Gallery's Benchmark screen runs) |
| `gallery_app` | Google | Gallery's Benchmark screen, driven over adb |
| `iag_app` | ours | CavChat's Benchmark screen, driven by launch keys (`ours/app/iag_bench.py`) |
| `app_size` | both | the app's package size, native libraries per ABI, installed size |
| `quality`, `tools`, `media` | both | `answers[]` with each output (and the tool-call message) |
| `cache_dir` | Google | LiteRT-LM's cache directory after the runs |
| `pull`, `data_dir` | ours | download and storage |
| `sigill` | ours | a run that died of SIGILL before the retry with the hwcap shim |

`cold_load` and `prompt` entries have a `summary` with the same fields on both sides
(`status`, `load_s`, `ttft_s`, `prefill_tps`, `decode_tps`, `prefill_tokens`,
`decode_tokens`, `peak_rss_bytes`, `peak_footprint_bytes`, `peak_anon_bytes`,
`peak_file_bytes`, `error`) and the harness's
whole output in `raw`. Local paths, user names and the host name are removed before a
file is written.
