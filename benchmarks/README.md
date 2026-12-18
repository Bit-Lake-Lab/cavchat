# Benchmarks: Google's stack against ours

Same model, same device, same prompts, same settings, run back to back. This folder holds
the shared prompt set, the runner for each side, the raw results and the tool that puts
them side by side.

| side | storage and delivery | runtime | SDK | app |
|---|---|---|---|---|
| Google | `.litertlm` files on Hugging Face | LiteRT-LM v0.21.0 | LiteRT-LM C API 1.2.0 (what the Kotlin and Swift SDKs wrap) | AI Edge Gallery 1.0.25 (Android) |
| ours | CAVS DB | CAVS Mesh native engine | cavs-kmp | IA Gallery |

Models: Gemma 4 E4B and E2B. Google's files are the ones Gallery 1.0.25 downloads
(`litert-community/gemma-4-E{4,2}B-it-litert-lm` at the commits of its allowlist);
ours are converted from the same Gemma 4 release by track D.

## Layout

```
benchmarks/
  README.md            this file: method, layout, final run
  report.py            Markdown tables from result files (both sides)
  prompts/             the shared prompt set (both sides use these files, unchanged)
    perf/p128.txt  p512.txt  p1024.txt   user turns of exactly 128/512/1024 tokens
    quality/questions.jsonl              12 fixed questions (answers compared, not timed)
    manifest.json      token counts (Gemma 4 tokenizer), sha256 of every prompt
    make_prompts.py    how the perf prompts were cut from source/passage.txt
  google/              Google's side: scripts, harness, README with every step
  ours/                our side: slot for the IA Gallery / cavs-kmp runner (see below)
  results/
    google/<platform>/<timestamp>.json   raw results, one file per platform run
    ours/<platform>/<timestamp>.json     same layout, written by our runner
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
    `peak_footprint_bytes` on macOS (the figure iOS uses for its memory limit);
  - sizes: model download size, size on disk (model plus runtime caches), app size.
- **Engine-reported numbers**: Google's side also stores what LiteRT-LM's BenchmarkInfo
  says (`engine.*` in the raw runs) and runs LiteRT-LM's own benchmark mode
  (`synthetic` entries: N synthetic prefill tokens, 128 decoded), which is what the
  Gallery app's Benchmark screen measures.
- **Quality**: the 12 questions of `prompts/quality/questions.jsonl`, greedy, up to 256
  tokens, answers stored verbatim (`quality` entries). Function calling (Mobile
  Actions' cases), image and audio prompts are not in this set yet.
- **Machine state**: every result file records the host's load average and busiest
  processes at start and end, and a `load_note`. Numbers taken while other jobs ran are
  marked PRELIMINARY and must not be compared with a quiet run.

## Final run

On a quiet machine (no builds, no other agents; the emulator and the simulator booted,
nothing else running on them), one side right after the other:

```sh
# Google's side: fetch, build, macOS, iOS simulator, Android emulator + Gallery app
benchmarks/google/run-all.sh --quiet-machine

# our side (slot): the same prompts, models and settings through IA Gallery / cavs-kmp
benchmarks/ours/run-all.sh --quiet-machine      # to be added by the app/SDK tracks

python3 benchmarks/report.py > benchmarks/results/REPORT.md
```

The preliminary run took about 50 minutes on the busy machine, with 2 runs and without
some entries. The full matrix takes longer. Details, flags and known limits are in
[google/README.md](google/README.md). The first preliminary numbers are in
[results/google/PRELIMINARY.md](results/google/PRELIMINARY.md).

## Our side: the slot

`benchmarks/ours/` is reserved for the runner of the app/SDK tracks. To be comparable it
must:

1. read the prompts from `benchmarks/prompts/` unchanged (perf and quality);
2. use greedy decoding, 128 generated tokens (256 for quality), 1 warm-up + 3 runs,
   median, one process per model, backend and prompt, a fresh conversation per run;
3. write `benchmarks/results/ours/<platform>/<timestamp>.json` with the same top-level
   keys as Google's files (`side`, `platform`, `host`, `host_at_end`, `load_note`,
   `models`, `method`, `entries`), and entries of the same `kind` (`cold_load`, `prompt`,
   `quality`, `cache_dir`) whose `summary` has the same fields: `status`, `load_s`,
   `ttft_s`, `prefill_tps`, `decode_tps`, `prefill_tokens`, `decode_tokens`,
   `peak_rss_bytes`, `peak_footprint_bytes`, `error`;
4. add what only our side has: download size through CAVS DB, size on disk of the
   repository, size of an update between model versions.

`report.py` then prints both sides in one table.
