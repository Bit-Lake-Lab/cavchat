# Google's side: preliminary results (2026-12-18)

PRELIMINARY. These were taken on a busy Mac (Rust and Gradle builds and other agents were
running, with a load average between 25 and 87). Some decode speeds vary by 2x from one
run to the next. They show which backends work and the rough size of each number. Do
not compare them with our side's numbers or with a quiet-machine run. The final run is
`benchmarks/google/run-all.sh --quiet-machine`.

Settings: 1 warm-up and 2 measured runs on macOS and the iOS simulator; no warm-up and
2 runs on Android; median; greedy; 128 tokens generated. The final run uses 1 warm-up
and 3 runs everywhere.

- `prompt` rows: the real prompts, with the chat template, through the harness.
- `synthetic` rows: LiteRT-LM's benchmark mode.
- `gallery app` rows: Gallery 1.0.25's Benchmark screen, which also uses synthetic
  tokens. The load column there is the engine's first init.

Generated with:

```
python3 benchmarks/report.py results/google/macos/20261217T235532.json results/google/ios-simulator/20261218T000546.json results/google/android-emulator/*.json
```

| side | platform | model | backend | kind | prompt tok | load s | TTFT s | prefill tok/s | decode tok/s | peak RSS GiB | status |
|---|---|---|---|---|---|---|---|---|---|---|---|
| google | macos | E4B | cpu | cold_load | 128 | 8.41 | 7.67 | 24.4 | 6.2 | 4.58 | ok |
| google | macos | E4B | cpu | prompt | 128 | 1.92 | 1.99 | 86.7 | 4.6 | 2.58 | ok |
| google | macos | E4B | cpu | prompt | 512 | 0.58 | 4.19 | 147.4 | 6.4 | 2.79 | ok |
| google | macos | E4B | cpu | prompt | 1024 | 0.25 | 8.08 | 135.9 | 4.9 | 3.31 | ok |
| google | macos | E4B | gpu | cold_load | 128 | 9.25 | 0.50 | 447.5 | 58.4 | 2.52 | ok |
| google | macos | E4B | gpu | prompt | 128 | 1.04 | 0.34 | 474.9 | 55.8 | 0.67 | ok |
| google | macos | E4B | gpu | prompt | 512 | 0.94 | 0.98 | 552.4 | 55.8 | 0.84 | ok |
| google | macos | E4B | gpu | prompt | 1024 | 1.21 | 1.14 | 958.3 | 56.9 | 0.85 | ok |
| google | macos | E2B | cpu | cold_load | 128 | 3.67 | 1.21 | 142.5 | 9.7 | 2.05 | ok |
| google | macos | E2B | cpu | prompt | 128 | 0.22 | 0.58 | 280.4 | 24.4 | 1.26 | ok |
| google | macos | E2B | cpu | prompt | 512 | 0.19 | 2.11 | 276.8 | 9.3 | 1.30 | ok |
| google | macos | E2B | cpu | prompt | 1024 | 0.22 | 4.29 | 259.7 | 14.2 | 1.83 | ok |
| google | macos | E2B | gpu | cold_load | 128 | 3.43 | 0.13 | 1560.1 | 91.4 | 1.39 | ok |
| google | macos | E2B | gpu | prompt | 128 | 0.88 | 0.11 | 1749.6 | 94.4 | 0.56 | ok |
| google | macos | E2B | gpu | prompt | 512 | 0.87 | 0.29 | 2030.8 | 92.8 | 0.68 | ok |
| google | macos | E2B | gpu | prompt | 1024 | 0.83 | 0.32 | 3430.9 | 93.3 | 0.72 | ok |
| google | ios-simulator | E4B | cpu | cold_load | 128 | 4.95 | 2.12 | 79.6 | 7.7 | 4.84 | ok |
| google | ios-simulator | E4B | cpu | prompt | 128 | 0.39 | 0.89 | 184.7 | 13.8 | 2.79 | ok |
| google | ios-simulator | E4B | cpu | prompt | 512 | 0.42 | 4.07 | 143.6 | 4.6 | 2.78 | ok |
| google | ios-simulator | E4B | cpu | prompt | 1024 | 0.38 | 4.62 | 244.2 | 8.4 | 3.36 | ok |
| google | ios-simulator | E4B | gpu | cold_load | 128 | 8.08 | 0.53 | 366.9 | 14.6 | 2.71 | ok |
| google | ios-simulator | E4B | gpu | prompt | 128 | 1.94 | 0.50 | 381.5 | 14.0 | 0.62 | ok |
| google | ios-simulator | E4B | gpu | prompt | 512 | 2.02 | 1.09 | 547.0 | 15.0 | 0.71 | ok |
| google | ios-simulator | E4B | gpu | prompt | 1024 | 2.26 | 1.72 | 752.2 | 10.3 | 0.74 | ok |
| google | ios-simulator | E2B | cpu | cold_load | 128 | 3.36 | 1.13 | 143.7 | 16.4 | 1.94 | ok |
| google | ios-simulator | E2B | cpu | prompt | 128 | 0.23 | 0.84 | 204.3 | 12.8 | 1.30 | ok |
| google | ios-simulator | E2B | cpu | prompt | 512 | 0.24 | 2.00 | 284.2 | 12.9 | 1.34 | ok |
| google | ios-simulator | E2B | cpu | prompt | 1024 | 0.23 | 3.24 | 337.9 | 14.6 | 1.88 | ok |
| google | ios-simulator | E2B | gpu | cold_load | 128 | 4.93 | 0.28 | 922.6 | 16.6 | 1.28 | ok |
| google | ios-simulator | E2B | gpu | prompt | 128 | 3.67 | 0.29 | 877.1 | 16.1 | 0.51 | ok |
| google | ios-simulator | E2B | gpu | prompt | 512 | 3.26 | 0.45 | 1675.1 | 15.0 | 0.57 | ok |
| google | ios-simulator | E2B | gpu | prompt | 1024 | 3.28 | 0.58 | 2465.2 | 14.3 | 0.63 | ok |
| google | android-emulator | E4B | cpu | cold_load | 128 | 31.31 | 9.59 | 20.7 | 5.7 | 2.85 | ok |
| google | android-emulator | E4B | cpu | prompt | 128 | 0.78 | 3.34 | 44.6 | 13.4 | 2.85 | ok |
| google | android-emulator | E4B | cpu | prompt | 512 | 0.73 | 10.35 | 63.9 | 10.7 | 2.91 | ok |
| google | android-emulator | E4B | cpu | prompt | 1024 | 2.67 | 33.56 | 37.9 | 8.8 | 3.46 | ok |
| google | android-emulator | E4B | cpu | synthetic | 128 | 0.76 | 1.40 | 97.3 | 13.0 | 2.75 | ok |
| google | android-emulator | E4B | cpu | synthetic | 512 | 0.53 | 4.62 | 120.5 | 12.0 | 2.75 | ok |
| google | android-emulator | E4B | cpu | synthetic | 1024 | 0.48 | 9.12 | 113.2 | 15.2 | 3.20 | ok |
| google | android-emulator | E4B | gpu | cold_load | 128 | 0.05 | – | – | – | 0.36 | error: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/execu |
| google | android-emulator | E2B | cpu | cold_load | 128 | 4.62 | 1.48 | 105.6 | 22.9 | 1.36 | ok |
| google | android-emulator | E2B | cpu | prompt | 128 | 0.46 | 1.54 | 112.0 | 11.8 | 1.37 | ok |
| google | android-emulator | E2B | cpu | prompt | 512 | 1.28 | 3.54 | 154.0 | 21.8 | 1.45 | ok |
| google | android-emulator | E2B | cpu | prompt | 1024 | 0.33 | 6.19 | 178.9 | 19.9 | 2.01 | ok |
| google | android-emulator | E2B | cpu | synthetic | 128 | 0.40 | 0.34 | 407.6 | 38.9 | 1.25 | ok |
| google | android-emulator | E2B | cpu | synthetic | 512 | 0.19 | 1.08 | 491.0 | 40.9 | 1.25 | ok |
| google | android-emulator | E2B | cpu | synthetic | 1024 | 0.18 | 4.24 | 302.4 | 25.1 | 1.71 | ok |
| google | android-emulator | E2B | gpu | cold_load | 128 | 0.01 | – | – | – | 0.28 | error: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/execu |
| google | android-emulator | E4B | cpu | gallery app | 128 | – | – | – | – | – | crashed: Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC), fault addr 0x75ae271470 in tid 14434 (execut |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 128 | 20.06 | 1.39 | 99.0 | 11.9 | – | ok |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 512 | 9.07 | 6.15 | 97.4 | 9.5 | – | ok |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 1024 | 15.09 | 12.22 | 84.6 | 11.6 | – | ok |
| google | android-emulator | E4B | gpu | gallery app | | – | – | – | – | – | error: RuntimeError: fields are [], wanted [128, 128, 2] |
| google | android-emulator | E2B | cpu | gallery app | 128 | – | – | – | – | – | crashed: Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC), fault addr 0x75b2271470 in tid 16982 (execut |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 128 | 2.38 | 0.28 | 492.7 | 45.2 | – | ok |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 512 | 2.38 | 2.02 | 288.8 | 27.8 | – | ok |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 1024 | 5.92 | 9.38 | 134.7 | 10.3 | – | ok |
| google | android-emulator | E2B | gpu | gallery app | 128 | – | – | – | – | – | crashed: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex |
| google | android-emulator | E4B | gpu | gallery app | 128 | – | – | – | – | – | crashed: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex |

- `results/google/macos/20261217T235532.json`: PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 44.85 at start, 57.52 at end. Do not compare these numbers with a quiet-machine run.
- `results/google/ios-simulator/20261218T000546.json`: PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 57.52 at start, 34.81 at end. Do not compare these numbers with a quiet-machine run.
- `results/google/android-emulator/20261218T001840.json`: PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 34.81 at start, 26.75 at end. Do not compare these numbers with a quiet-machine run. Gallery app entries removed from this file: during this run another app on the shared emulator took the screen, the driver's taps went to it, and its crash logs mixed in earlier crashes. The driver was fixed (focus guard, crash log since run start) and the Gallery part re-run: see 20261218T004858.json and 20261218T010125.json (E4B GPU).
- `results/google/android-emulator/20261218T004858.json`: PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 25.36 at start, 86.92 at end. Do not compare these numbers with a quiet-machine run. Gallery-only pass (--gallery-only). The E4B GPU entry failed in the driver (BACK pressed with no keyboard up, fixed since); it was re-run in 20261218T010125.json.
- `results/google/android-emulator/20261218T010125.json`: PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 63.26 at start, 31.4 at end. Do not compare these numbers with a quiet-machine run.

## Second pass: answers, tools, images and audio (2026-12-18, 01:41 to 02:15)

`bench_google.py --platform <p> --no-prompts --no-synthetic` on each platform ran the
quality questions, the Gemma 4 tool cases (`prompts/tools/gemma4.jsonl`) and the image
and audio cases (`prompts/media/cases.jsonl`) for each model and backend. The cold load
ran first as the gate, as usual. Files: `macos/20261218T014142.json`,
`ios-simulator/20261218T015728.json`, `android-emulator/20261218T020622.json`.

- Their cold loads replace the first pass's in `../REPORT.md` (`report.py` keeps the
  newest entry). They were measured while our side ran on macOS too, so they are
  noisier still.
- Tools: 5 of 6 on every row that ran. On t06 the model asked for the date instead of
  working out "next Tuesday" from the system message. We checked that the system
  message reaches the model; see `../ours/PRELIMINARY.md`.
- Images and audio: 5 of 5 on every row that ran. Vision ran on the row's backend and
  audio on the CPU. On the emulator the GPU rows fail at engine creation, as in the
  first pass.
